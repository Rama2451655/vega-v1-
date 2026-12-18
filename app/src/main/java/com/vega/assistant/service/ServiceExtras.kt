package com.vega.assistant.service

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.ContactsContract
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.telecom.Call
import android.telecom.InCallService
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.vega.assistant.core.AppName
import com.vega.assistant.core.model.AssistantState
import com.vega.assistant.core.security.KeystoreCryptoManager
import com.vega.assistant.core.storage.SettingsDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// ---- from MeghanaPauseTileService.kt ----
/** Quick Settings tile: tap to turn Meghana off for a payment, tap again to turn it back on. */
class MeghanaPauseTileService : TileService() {
    override fun onStartListening() = refresh()

    override fun onClick() {
        val action = if (PaymentPause.isActive(this)) VegaVoiceForegroundService.ACTION_RESUME_PAYMENT
        else VegaVoiceForegroundService.ACTION_PAUSE_PAYMENT
        runCatching { startService(Intent(this, VegaVoiceForegroundService::class.java).setAction(action)) }
        qsTile?.let {
            it.state = if (action == VegaVoiceForegroundService.ACTION_PAUSE_PAYMENT) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            it.updateTile()
        }
    }

    private fun refresh() {
        val t = qsTile ?: return
        val active = PaymentPause.isActive(this)
        t.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "${AppName.current} pause"
        t.icon = Icon.createWithResource(this, android.R.drawable.ic_media_pause)
        t.updateTile()
    }
}

// ---- from DrawAskTileService.kt ----
/** Quick Settings tile "Draw and Ask": swipe down, tap it, then circle or draw on whatever you were looking at. */
class DrawAskTileService : TileService() {
    override fun onStartListening() {
        val t = qsTile ?: return
        t.state = Tile.STATE_INACTIVE
        t.label = "Draw and Ask"
        t.icon = Icon.createWithResource(this, android.R.drawable.ic_menu_edit)
        t.updateTile()
    }

    override fun onClick() {
        // The service closes the shade and waits, so the screenshot shows the app underneath.
        DrawAskOverlayService.start(this, "")
    }
}

// ---- from NexaBootReceiver.kt ----
class NexaBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        AutoWish.schedule(context)
        AutoWish.armLater(context)
        runCatching { CompanionCheckIn.sync(context.applicationContext) }
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val micOk = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    // v15: system alarms are wiped on reboot, so put pending reminders back.
                    runCatching { ReminderScheduler.rescheduleAll(context.applicationContext) }
                    val s = SettingsDataStore(context.applicationContext, KeystoreCryptoManager()).settingsFlow.first()
                    if (micOk && s.wakeWordEnabled) {
                        ContextCompat.startForegroundService(
                            context.applicationContext,
                            Intent(context.applicationContext, VegaVoiceForegroundService::class.java)
                        )
                    }
                } catch (_: Exception) {
                } finally {
                    pending.finish()
                }
            }
        }
    }
}

// ---- from InactiveMode.kt ----
/**
 * "Inactive" mode. After you say "inactive" the assistant keeps the microphone open for the wake name only:
 * it hears everything, answers nothing, and stays inactive (even after the app or phone restarts)
 * until you say her name. The name is whatever is typed in Settings (AppName.current).
 */
object InactiveMode {
    private const val PREFS = "nexa_inactive_mode"
    private const val KEY = "inactive"
    @Volatile private var cached: Boolean? = null

    fun isInactive(context: Context): Boolean {
        cached?.let { return it }
        val v = runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
        }.getOrDefault(false)
        cached = v
        return v
    }

    fun set(context: Context, inactive: Boolean) {
        cached = inactive
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, inactive).apply()
        }
    }
}

// ---- from WakeBridge.kt ----
/**
 * Small process-wide bridge between the wake-word service and the ViewModel.
 * The service only listens for the wake name; everything after that is handled by the app.
 */
object WakeBridge {
    /** Set by the ViewModel while it is alive. Receives the full heard text (e.g. "Meghana open YouTube"). */
    @Volatile
    var handler: ((String) -> Unit)? = null

    /** Set by the ViewModel: true while the assistant is listening, thinking or speaking. */
    @Volatile
    var busyProvider: (() -> Boolean)? = null

    /** Set by the wake service: lets the app free the microphone before it starts its own listening. */
    @Volatile
    var pauseCallback: (() -> Unit)? = null

    /** v15.5: set by the ViewModel; the pop-up orb calls it (tap while she speaks = stop and listen, tap while listening = cancel). */
    @Volatile
    var interruptHandler: (() -> Unit)? = null

    /** v15.5: set by the wake service; true while its microphone stream is open. */
    @Volatile
    var capturingProvider: (() -> Boolean)? = null

    /** Set by the ViewModel: a call started ringing / stopped ringing (answered, rejected, missed). */
    @Volatile var ringingHandler: (() -> Unit)? = null
    @Volatile var ringEndedHandler: (() -> Unit)? = null
    fun callRinging() { ringingHandler?.invoke() }
    fun callEnded() { ringEndedHandler?.invoke() }

    /** Set by the ViewModel: true when a call was answered (listen for "hang up"), false when it ended. */
    @Volatile var callActiveHandler: ((Boolean) -> Unit)? = null
    fun callActive(on: Boolean) { callActiveHandler?.invoke(on) }

    /** Master switch for saying "Meghana" to interrupt her while she is speaking. */
    const val BARGE_IN_ENABLED = true

    fun interrupt() {
        interruptHandler?.invoke()
    }

    fun pauseWakeListening() {
        pauseCallback?.invoke()
    }
}

// ---- from IncomingCallReceiver.kt ----
class IncomingCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        if (state != TelephonyManager.EXTRA_STATE_RINGING) {
            CallVoice.onCall = state == TelephonyManager.EXTRA_STATE_OFFHOOK
            if (NexaOverlayService.callCardShowing) NexaOverlayService.hidePopup(context)   // answered / rejected / missed: the call card goes away
            CallVoice.stop()
            CallVoice.restoreRinger(context)
            WakeBridge.callActive(state == TelephonyManager.EXTRA_STATE_OFFHOOK)
            WakeBridge.callEnded()   // answered, rejected, missed or hung up: stop listening for "answer / reject"
            return
        }
        WakeBridge.callRinging()     // start listening for "answer" / "reject" right now (no wake name needed)

        @Suppress("DEPRECATION")
        val rawNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
        if (rawNumber.isBlank() && ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CALL_LOG) ==
            PackageManager.PERMISSION_GRANTED && intent.hasExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).not()
        ) {
            // Normally a second broadcast follows with the number. If it never comes, still announce the call.
            if (CallVoice.announceEnabled) CallVoice.announceSoon(context, CallVoice.describe(context, ""), 1_500L)
            return
        }
        val announcement = resolveAnnouncement(context, rawNumber)

        if (NexaOverlayService.canDrawOverlay(context)) {
            val clean = rawNumber.filter { it.isDigit() || it == '+' }
            val name = if (clean.isBlank()) null else CallVoice.contactName(context, clean)
            val shownNumber = rawNumber.trim()
            NexaOverlayService.showPopup(
                context = context,
                state = AssistantState.SPEAKING,
                headline = announcement,
                subText = "Say \"answer\" or \"reject\"",
                callLabel = if (CallVoice.onCall) "ANOTHER CALL" else "INCOMING CALL",
                callTitle = name ?: shownNumber.ifBlank { "Unknown caller" },
                callSub = if (name != null) shownNumber else "",
                callInitial = name?.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString()
            )
        }

        if (CallVoice.announceEnabled) CallVoice.announce(context, announcement)
    }

    private fun resolveAnnouncement(context: Context, rawNumber: String): String = CallVoice.describe(context, rawNumber)
}

// ---- from NexaInCallService.kt ----
class NexaInCallService : InCallService() {

    companion object {
        @Volatile
        var instance: NexaInCallService? = null
            private set

        @Volatile
        var ringingCall: Call? = null
            private set
    }

    /** True while at least one call is connected, dialing or on hold (a call that is only ringing does not count). */
    private var liveBefore = false

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            if (state != Call.STATE_RINGING && ringingCall === call) {
                ringingCall = null
                CallVoice.stop()
                CallVoice.restoreRinger(this@NexaInCallService)
                WakeBridge.callEnded()
                if (NexaOverlayService.callCardShowing) NexaOverlayService.hidePopup(this@NexaInCallService)
            } else if (state == Call.STATE_RINGING) {
                ringingCall = call
            }
            sync()
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) = sync()
        override fun onChildrenChanged(call: Call, children: MutableList<Call>) = sync()
        override fun onConferenceableCallsChanged(call: Call, conferenceableCalls: MutableList<Call>) = sync()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        if (call.state == Call.STATE_RINGING) {
            ringingCall = call
            // As the default phone app the number comes straight from the call: announce it even if the broadcast path stays silent.
            if (CallVoice.announceEnabled) {
                val number = runCatching { call.details?.handle?.schemeSpecificPart }.getOrNull().orEmpty()
                CallVoice.announce(this, CallVoice.describe(this, number))
            }
        }
        call.registerCallback(callCallback)
        sync()
    }

    override fun onCallRemoved(call: Call) {
        call.unregisterCallback(callCallback)
        if (ringingCall === call) {
            ringingCall = null
            CallVoice.stop()
            CallVoice.restoreRinger(this)
            WakeBridge.callEnded()
        }
        super.onCallRemoved(call)
        sync()
    }

    @Suppress("DEPRECATION")
    override fun onCallAudioStateChanged(audioState: android.telecom.CallAudioState?) {
        super.onCallAudioStateChanged(audioState)
        sync()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        ringingCall = null
        liveBefore = false
        runCatching { CallController.refresh(this, this) }
        super.onDestroy()
    }

    /** Re-reads every call, updates the on-screen panel and tells the voice side when a call starts or ends. */
    private fun sync() {
        runCatching {
            CallController.refresh(this, this)
            val live = calls.any { it.state != Call.STATE_DISCONNECTED && it.state != Call.STATE_RINGING }
            if (live != liveBefore) {
                liveBefore = live
                WakeBridge.callActive(live)
            }
            if (CallController.ui.inCall && NexaOverlayService.canDrawOverlay(this)) {
                NexaOverlayService.showCallPanel(this)
            }
        }
    }

    fun currentCalls(): List<Call> = calls

    fun hasLiveCall(): Boolean = calls.any { it.state != Call.STATE_DISCONNECTED && it.state != Call.STATE_RINGING }

    @Suppress("DEPRECATION")
    fun isMutedNow(): Boolean = callAudioState?.isMuted == true

    @Suppress("DEPRECATION")
    fun isSpeakerNow(): Boolean = callAudioState?.route == android.telecom.CallAudioState.ROUTE_SPEAKER

    private fun activeCall(): Call? = calls.firstOrNull { it.state == Call.STATE_ACTIVE }
    private fun heldCall(): Call? = calls.firstOrNull { it.state == Call.STATE_HOLDING }

    /** [video] = answer a video call with the camera on; otherwise it is answered as a normal voice call. */
    fun answerRingingCallNow(video: Boolean = false): Boolean {
        val target = ringingCall ?: calls.firstOrNull { it.state == Call.STATE_RINGING } ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val canVideo = android.telecom.VideoProfile.isVideo(target.details?.videoState ?: 0)
                target.answer(if (video && canVideo) android.telecom.VideoProfile.STATE_BIDIRECTIONAL else android.telecom.VideoProfile.STATE_AUDIO_ONLY)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    /** Ends the current call (active, dialing or on hold); a ringing call is rejected. */
    fun endCurrentCallNow(): Boolean {
        val target = calls.firstOrNull { it.state == Call.STATE_ACTIVE }
            ?: calls.firstOrNull { it.state == Call.STATE_DIALING || it.state == Call.STATE_CONNECTING || it.state == Call.STATE_PULLING_CALL }
            ?: calls.firstOrNull { it.state == Call.STATE_HOLDING }
            ?: calls.firstOrNull { it.state == Call.STATE_RINGING }
            ?: return false
        return runCatching {
            if (target.state == Call.STATE_RINGING) target.reject(false, null) else target.disconnect()
            true
        }.getOrDefault(false)
    }

    fun setSpeakerNow(on: Boolean): Boolean {
        if (calls.isEmpty()) return false
        return runCatching {
            @Suppress("DEPRECATION")
            setAudioRoute(if (on) android.telecom.CallAudioState.ROUTE_SPEAKER else android.telecom.CallAudioState.ROUTE_EARPIECE)
            true
        }.getOrDefault(false)
    }

    fun setMuteNow(mute: Boolean): Boolean {
        if (calls.isEmpty()) return false
        return runCatching { setMuted(mute); true }.getOrDefault(false)
    }

    fun rejectRingingCallNow(): Boolean {
        val target = ringingCall ?: calls.firstOrNull { it.state == Call.STATE_RINGING } ?: return false
        return runCatching {
            target.reject(false, null)
            true
        }.getOrDefault(false)
    }

    /** Holds the active call. */
    fun holdNow(): Boolean {
        val c = activeCall() ?: return false
        if (c.details?.can(Call.Details.CAPABILITY_HOLD) != true) return false
        return runCatching { c.hold(); true }.getOrDefault(false)
    }

    /** Takes the held call back. */
    fun unholdNow(): Boolean {
        val c = heldCall() ?: return false
        return runCatching { c.unhold(); true }.getOrDefault(false)
    }

    /** Switches between the active call and the held one. */
    fun swapNow(): Boolean {
        val active = activeCall()
        if (active != null && active.details?.can(Call.Details.CAPABILITY_SWAP_CONFERENCE) == true) {
            return runCatching { active.swapConference(); true }.getOrDefault(false)
        }
        val held = heldCall() ?: return false
        return runCatching { held.unhold(); true }.getOrDefault(false)   // the phone puts the active call on hold by itself
    }

    /** Merges the active and held calls into a conference. */
    fun mergeNow(): Boolean {
        val active = activeCall()
        val held = heldCall()
        return runCatching {
            when {
                active?.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true -> { active.mergeConference(); true }
                held?.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true -> { held.mergeConference(); true }
                active != null && held != null && active.conferenceableCalls.contains(held) -> { active.conference(held); true }
                else -> false
            }
        }.getOrDefault(false)
    }

    /** Asks to turn the current call into a video call (needs network support). */
    fun requestVideoNow(): Boolean {
        val c = activeCall() ?: return false
        if (android.telecom.VideoProfile.isVideo(c.details?.videoState ?: 0)) return true
        if (c.details?.can(Call.Details.CAPABILITY_SUPPORTS_VT_LOCAL_BIDIRECTIONAL) != true) return false
        val vc = c.videoCall ?: return false
        return runCatching {
            vc.sendSessionModifyRequest(android.telecom.VideoProfile(android.telecom.VideoProfile.STATE_BIDIRECTIONAL))
            true
        }.getOrDefault(false)
    }
}

// ---- from SuperSaver.kt ----
/**
 * Super power saving mode for Meghana, plus the one-time "do not optimise my battery" request that keeps the
 * wake word alive when the phone's own Battery Saver / Ultra power saving is on.
 */
object SuperSaver {
    private const val PREFS = "meghana_super_saver"
    private const val K_ON = "on"
    private const val K_ASKED = "asked_battery_exemption"

    fun isOn(c: Context): Boolean =
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_ON, false)

    fun set(c: Context, on: Boolean) {
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_ON, on).apply()
    }

    fun isBatteryExempt(c: Context): Boolean = runCatching {
        (c.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(c.packageName)
    }.getOrDefault(false)

    /**
     * Asks Android (once) to let Meghana run in the background without being put to sleep. This is what makes the wake
     * word keep working in Battery Saver / Ultra power saving and with the screen off.
     */
    fun requestBatteryExemptionOnce(activity: Activity) {
        val prefs = activity.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (isBatteryExempt(activity) || prefs.getBoolean(K_ASKED, false)) return
        prefs.edit().putBoolean(K_ASKED, true).apply()
        runCatching {
            @Suppress("BatteryLife")
            activity.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${activity.packageName}"))
            )
        }
    }

    /** Turns the phone's own Battery Saver on/off when the WRITE_SECURE_SETTINGS permission was granted; else false. */
    fun setSystemBatterySaver(c: Context, on: Boolean): Boolean {
        if (c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != android.content.pm.PackageManager.PERMISSION_GRANTED) return false
        return runCatching {
            Settings.Global.putInt(c.contentResolver, "low_power", if (on) 1 else 0)
            true
        }.getOrDefault(false)
    }
}

// ---- from PaymentGuard.kt ----
/**
 * Keeps Meghana out of the way of payment and banking apps.
 *
 * Those apps refuse to work (or block taps, or show "screen overlay detected") when another app draws over them,
 * reads their screen or injects touches. While one of them is on screen, Meghana therefore:
 *  - removes and never shows its pop-up / glow overlay,
 *  - does not read the screen, tap, swipe, scroll or take screenshots,
 *  - ignores the wake word (nothing is listened to or acted on during a payment),
 *  - and the screen agent flatly refuses to operate them.
 * Switch off in Settings > Payment apps if you really want the old behaviour.
 */
object PaymentGuard {
    private const val PREFS = "nexa_payment_guard"
    private const val KEY_SAFE_MODE = "safe_mode"

    /** Set by the accessibility service from real window changes: true while a payment/banking app is in front. */
    @Volatile
    var paymentOnScreen: Boolean = false

    /** Set while the user has tapped "Pause for payment" (see [PaymentPause]). */
    @Volatile
    var manualPause: Boolean = false

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SAFE_MODE, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SAFE_MODE, enabled).apply()
        if (!enabled) paymentOnScreen = false
    }

    /** True when Meghana must stay completely hands-off right now. */
    fun blocked(context: Context): Boolean = manualPause || (paymentOnScreen && isEnabled(context))

    private val known = setOf(
        // UPI and wallets
        "com.google.android.apps.nbu.paisa.user",   // Google Pay
        "com.phonepe.app", "com.phonepe.simulator",
        "net.one97.paytm", "in.org.npci.upiapp",      // Paytm, BHIM
        "com.dreamplug.androidapp",                   // CRED
        "com.freecharge.android", "com.mobikwik_new",
        "in.amazon.mShop.android.shopping.pay", "com.amazon.pay",
        "com.truecaller", // UPI inside Truecaller
        "com.whatsapp.payments",
        "com.google.android.apps.walletnfcrel",        // Google Wallet
        "com.samsung.android.spay",
        "com.paypal.android.p2pmobile", "com.venmo", "com.squareup.cash",
        // Banks (the pattern below catches most others)
        "com.sbi.lotusintouch", "com.sbi.SBIFreedomPlus", "com.snapwork.hdfc",
        "com.csam.icici.bank.imobile", "com.axis.mobile", "com.msf.kbank.mobile"
    )

    private val pattern = Regex(
        """(^|\.)(upi|bhim|phonepe|paytm|paisa|npci|mobikwik|freecharge|netbanking|mobilebanking|banking)(\.|$)|bank|wallet|\.pay(\.|$)|\.payments?(\.|$)""",
        RegexOption.IGNORE_CASE
    )

    fun isPaymentPackage(pkg: String): Boolean {
        if (pkg.isBlank()) return false
        if (pkg in known) return true
        return pattern.containsMatchIn(pkg)
    }
}

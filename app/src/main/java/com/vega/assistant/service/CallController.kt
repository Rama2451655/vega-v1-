package com.vega.assistant.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.vega.assistant.voice.OfflineDeviceActions

/** Everything the on-screen call panel needs to draw itself. */
data class CallUiState(
    val inCall: Boolean = false,
    val title: String = "",
    val subtitle: String = "",
    val connectTimeMs: Long = 0L,
    val onHold: Boolean = false,
    val muted: Boolean = false,
    val speaker: Boolean = false,
    val canHold: Boolean = false,
    val canMerge: Boolean = false,
    val canSwap: Boolean = false,
    val isVideo: Boolean = false,
    val canVideo: Boolean = false,
    val callCount: Int = 0,
    val waiting: Boolean = false
)

/**
 * One place for every in-call action: answer, reject, hang up, mute, speaker, hold, swap, merge, add call, video.
 *
 * Each action first uses the system phone service ([NexaInCallService]), which can do everything, and when the app
 * is not the default phone app it falls back to what Android still allows (TelecomManager, AudioManager, dial intents).
 * Actions that genuinely need the phone-app role (hold, merge, swap, video upgrade) say so instead of failing silently.
 */
object CallController {

    /** Observed by the overlay call panel. */
    var ui by mutableStateOf(CallUiState())
        private set

    private val main = Handler(Looper.getMainLooper())

    // Fallback state, used only when the in-call service is not connected.
    @Volatile private var fallbackMuted = false
    @Volatile private var fallbackSpeaker = false

    private fun svc() = NexaInCallService.instance

    /** A WhatsApp call is the one to control when the phone service has no call of its own. */
    private fun waInCall() = WhatsAppCall.isOngoing() && svc()?.hasLiveCall() != true
    private fun waRinging() =
        WhatsAppCall.isRinging() && svc()?.currentCalls()?.any { it.state == Call.STATE_RINGING } != true

    /** Called by [WhatsAppCall]: shows or clears the panel for a WhatsApp call (a phone call always wins). */
    fun refreshExternal(context: Context, state: CallUiState?) {
        if (svc()?.hasLiveCall() == true) return
        val was = ui.inCall
        ui = state ?: CallUiState()
        if (state == null && was) NexaOverlayService.hidePopup(context)
    }

    fun hasLiveCall(): Boolean = svc()?.hasLiveCall() == true || ui.inCall || WhatsAppCall.isOngoing()

    /** True while the phone is in a call, even when this app is not the default phone app. */
    private fun inCallNow(context: Context): Boolean {
        if (hasLiveCall()) return true
        val mode = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }

    /** True while the phone (or WhatsApp) still has a call in progress. Used as a safety net instead of time limits. */
    fun stillInCall(context: Context): Boolean {
        if (hasLiveCall()) return true
        val mode = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }

    /** True while a phone or WhatsApp call is still ringing. Used as a safety net instead of time limits. */
    fun stillRinging(context: Context): Boolean {
        if (WhatsAppCall.isRinging()) return true
        if (svc()?.currentCalls()?.any { it.state == Call.STATE_RINGING } == true) return true
        val mode = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        return mode == AudioManager.MODE_RINGTONE
    }

    // ---------------------------------------------------------------- state

    /** Called by [NexaInCallService] whenever a call is added, removed or changes state. */
    fun refresh(context: Context, service: NexaInCallService) {
        val calls = service.currentCalls()
        val live = calls.filter { it.state != Call.STATE_DISCONNECTED && it.state != Call.STATE_RINGING }
        val primary = live.firstOrNull { it.state == Call.STATE_ACTIVE }
            ?: live.firstOrNull { it.state == Call.STATE_DIALING || it.state == Call.STATE_CONNECTING }
            ?: live.firstOrNull()
        if (primary == null && WhatsAppCall.isOngoing()) {
            WhatsAppCall.publish(context)
            return
        }
        if (primary == null) {
            val was = ui.inCall
            ui = CallUiState(waiting = calls.any { it.state == Call.STATE_RINGING })
            if (was) NexaOverlayService.hidePopup(context)
            return
        }
        val details = primary.details
        val number = runCatching { details?.handle?.schemeSpecificPart }.getOrNull().orEmpty()
        val name = if (number.isBlank()) null else CallVoice.contactName(context, number.filter { it.isDigit() || it == '+' })
        val isConference = details?.can(Call.Details.CAPABILITY_MANAGE_CONFERENCE) == true || primary.children.isNotEmpty()
        val title = when {
            isConference -> "Conference call"
            name != null -> name
            number.isNotBlank() -> number
            else -> "Phone call"
        }
        val videoState = details?.videoState ?: VideoProfile.STATE_AUDIO_ONLY
        val held = live.filter { it.state == Call.STATE_HOLDING }
        ui = CallUiState(
            inCall = true,
            title = title,
            subtitle = when (primary.state) {
                Call.STATE_DIALING, Call.STATE_CONNECTING -> "Calling…"
                Call.STATE_HOLDING -> "On hold"
                else -> if (live.size > 1) "${live.size} calls" else ""
            },
            connectTimeMs = details?.connectTimeMillis ?: 0L,
            onHold = primary.state == Call.STATE_HOLDING,
            muted = service.isMutedNow(),
            speaker = service.isSpeakerNow(),
            canHold = details?.can(Call.Details.CAPABILITY_HOLD) == true || primary.state == Call.STATE_HOLDING,
            canMerge = details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true,
            canSwap = (live.size > 1 && held.isNotEmpty()) || details?.can(Call.Details.CAPABILITY_SWAP_CONFERENCE) == true,
            isVideo = VideoProfile.isVideo(videoState),
            canVideo = VideoProfile.isVideo(videoState) ||
                details?.can(Call.Details.CAPABILITY_SUPPORTS_VT_LOCAL_BIDIRECTIONAL) == true,
            callCount = live.size,
            waiting = calls.any { it.state == Call.STATE_RINGING }
        )
    }

    // ---------------------------------------------------------------- actions

    /** Answers the ringing call. [video] answers with camera when the call is a video call. */
    fun answer(context: Context, video: Boolean = false): Boolean {
        if (waRinging()) return WhatsAppCall.answer(context, video)
        svc()?.let { if (it.answerRingingCallNow(video)) return true }
        return OfflineDeviceActions(context).answerCallFallback()
    }

    /** Rejects the ringing call. */
    fun reject(context: Context): Boolean {
        if (waRinging()) return WhatsAppCall.reject(context)
        svc()?.let { if (it.rejectRingingCallNow()) return true }
        return OfflineDeviceActions(context).rejectCallFallback()
    }

    /** Hangs up the current call (a ringing call is rejected). */
    fun end(context: Context): Boolean {
        svc()?.let { if (it.endCurrentCallNow()) return true }
        if (WhatsAppCall.hasCall() && WhatsAppCall.end(context)) return true
        if (OfflineDeviceActions(context).endCallFallback()) return true
        return uiCallClick(context, "End call", listOf("end call", "hang up", "end", "disconnect"), listOf("end video", "weekend", "send"))
    }

    fun setMute(context: Context, mute: Boolean): Boolean {
        if (waInCall()) return WhatsAppCall.setMute(context, mute)
        svc()?.let { if (it.setMuteNow(mute)) return true }
        if (svc() == null && NexaAccessibilityService.instance != null && inCallNow(context)) {
            return uiCallClick(context, "Mute", if (mute) listOf("mute") else listOf("unmute"), if (mute) listOf("unmute") else emptyList())
        }
        // No phone-app role: the microphone switch of the phone itself still works on most phones during a call.
        if (!inCallNow(context)) return false
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.isMicrophoneMute = mute
            fallbackMuted = mute
            ui = ui.copy(muted = mute)
            true
        }.getOrDefault(false)
    }

    fun setSpeaker(context: Context, on: Boolean): Boolean {
        if (waInCall()) return WhatsAppCall.setSpeaker(context, on)
        svc()?.let { if (it.setSpeakerNow(on)) return true }
        if (!inCallNow(context)) return false
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (on) {
                    val dev = am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    if (dev != null) am.setCommunicationDevice(dev) else return false
                } else {
                    am.clearCommunicationDevice()
                }
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = on
            }
            fallbackSpeaker = on
            ui = ui.copy(speaker = on)
            true
        }.getOrDefault(false)
    }

    fun toggleMute(context: Context) = setMute(context, !ui.muted)
    fun toggleSpeaker(context: Context) = setSpeaker(context, !ui.speaker)

    /** Puts the current call on hold, or takes it off hold. */
    fun setHold(context: Context, hold: Boolean): Boolean {
        if (waInCall()) { WhatsAppCall.unsupported(context, "hold"); return false }
        val s = svc() ?: return uiCallClick(
            context, "Hold",
            if (hold) listOf("hold call", "hold") else listOf("unhold", "resume", "hold"),
            if (hold) listOf("unhold", "resume", "on hold") else emptyList()
        )
        val ok = if (hold) s.holdNow() else s.unholdNow()
        if (!ok) toast(context, if (hold) "This call cannot be put on hold." else "No call is on hold.")
        return ok
    }

    fun toggleHold(context: Context) = setHold(context, !ui.onHold)

    /** Switches between the active call and the one on hold. */
    fun swap(context: Context): Boolean {
        if (waInCall()) { WhatsAppCall.unsupported(context, "switching calls"); return false }
        val s = svc() ?: return uiCallClick(context, "Swap", listOf("swap", "switch calls", "switch"))
        val ok = s.swapNow()
        if (!ok) toast(context, "There is no second call to switch to.")
        return ok
    }

    /** Joins the active and held calls into one conference. */
    fun merge(context: Context): Boolean {
        if (waInCall()) { WhatsAppCall.unsupported(context, "merging calls"); return false }
        val s = svc() ?: return uiCallClick(context, "Merge", listOf("merge calls", "merge", "conference", "add to conference"))
        val ok = s.mergeNow()
        if (!ok) toast(context, "These calls cannot be merged.")
        return ok
    }

    /**
     * "Add call": the current call goes on hold by itself the moment the next call is placed.
     * With a number the call starts straight away; without one the dialer opens so you can pick someone.
     */
    fun addCall(context: Context, number: String? = null): Boolean {
        if (waInCall()) return WhatsAppCall.addParticipant(context)
        val app = context.applicationContext
        val clean = number?.filter { it.isDigit() || it == '+' }.orEmpty()
        if (clean.isNotEmpty() &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        ) {
            val i = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(clean))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { app.startActivity(i); true }.getOrDefault(false)) return true
        }
        val dial = Intent(Intent.ACTION_DIAL, if (clean.isNotEmpty()) Uri.parse("tel:" + Uri.encode(clean)) else null)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { app.startActivity(dial); true }.getOrDefault(false)
    }

    /** Starts a video call to a number over the phone network (needs carrier video calling). */
    fun startVideoCall(context: Context, number: String): Boolean {
        val app = context.applicationContext
        val clean = number.filter { it.isDigit() || it == '+' }
        if (clean.isEmpty()) return false
        val i = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(clean)))
            .putExtra(TelecomManager.EXTRA_START_CALL_WITH_VIDEO_STATE, VideoProfile.STATE_BIDIRECTIONAL)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { app.startActivity(i); true }.getOrDefault(false)
    }

    /** Asks the other side to switch the current call to video. Only works when the network supports video calling. */
    fun requestVideo(context: Context): Boolean {
        if (waInCall()) return WhatsAppCall.toggleVideo(context)
        val s = svc() ?: return uiCallClick(
            context, "Video", listOf("video call", "start video", "switch to video", "video", "camera"), listOf("switch camera", "flip")
        )
        val ok = s.requestVideoNow()
        if (!ok) toast(context, "Video is not available on this call or network.")
        return ok
    }

    // ---------------------------------------------------------------- voice entry point

    /**
     * Runs a spoken or tapped control. Returns true when it worked. Nothing is spoken aloud during a call
     * (the caller would hear it); failures are shown as a short on-screen message instead.
     */
    fun perform(context: Context, kind: String, arg: String? = null, numberFor: (String) -> String? = { null }): Boolean {
        val app = context.applicationContext
        return when (kind) {
            "end" -> end(app)
            "speaker_on" -> setSpeaker(app, true)
            "speaker_off" -> setSpeaker(app, false)
            "mute" -> setMute(app, true)
            "unmute" -> setMute(app, false)
            "hold" -> setHold(app, true)
            "unhold" -> setHold(app, false)
            "swap" -> swap(app)
            "merge" -> merge(app)
            "video" -> requestVideo(app)
            "add_call" -> {
                val number = arg?.takeIf { it.isNotBlank() }?.let { a ->
                    if (a.count { it.isDigit() } >= 3) a else numberFor(a)
                }
                if (!arg.isNullOrBlank() && number == null) toast(app, "I could not find \"$arg\" in your contacts. Opening the dialer.")
                addCall(app, number)
            }
            else -> false
        }
    }

    private fun needsPhoneApp(context: Context, what: String) {
        toast(context, "$what: turn on Accessibility for ${com.vega.assistant.core.AppName.current}, or set it as your default phone app.")
        askDefaultPhoneApp(context)
    }

    @Volatile private var lastRolePromptAt = 0L

    /** Opens the system "make this your default phone app" question (at most once every 10 minutes). */
    private fun askDefaultPhoneApp(context: Context) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastRolePromptAt != 0L && now - lastRolePromptAt < 600_000L) return
        lastRolePromptAt = now
        val app = context.applicationContext
        main.post {
            runCatching {
                val intent: Intent? = if (Build.VERSION.SDK_INT >= 29) {
                    val rm = app.getSystemService(android.app.role.RoleManager::class.java)
                    if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_DIALER) &&
                        !rm.isRoleHeld(android.app.role.RoleManager.ROLE_DIALER)
                    ) rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_DIALER) else null
                } else {
                    Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER)
                        .putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, app.packageName)
                }
                intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { app.startActivity(it) }
            }
        }
    }

    /**
     * No phone-app role needed: brings the phone's call screen forward and taps the button for you (needs the Accessibility
     * switch). Returns false when Accessibility is off (then the default-phone-app question is shown instead).
     */
    private fun uiCallClick(context: Context, what: String, labels: List<String>, exclude: List<String> = emptyList()): Boolean {
        val a11y = NexaAccessibilityService.instance
        if (a11y == null) { needsPhoneApp(context, what); return false }
        val app = context.applicationContext
        Thread {
            runCatching { (app.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).showInCallScreen(false) }
            try { Thread.sleep(800) } catch (_: InterruptedException) {}
            if (!a11y.clickCallScreenControl(labels, exclude)) toast(app, "I could not find the $what button on the call screen.")
        }.start()
        return true
    }

    private fun toast(context: Context, text: String) {
        val app = context.applicationContext
        main.post { runCatching { Toast.makeText(app, text, Toast.LENGTH_SHORT).show() } }
    }
}

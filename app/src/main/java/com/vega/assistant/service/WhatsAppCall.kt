package com.vega.assistant.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.service.notification.StatusBarNotification
import android.widget.Toast
import com.vega.assistant.core.model.AssistantState

/**
 * WhatsApp voice and video calls do not go through the phone service, so they are handled here:
 *  - the notification listener sees the incoming / ongoing call notification (caller name, Answer / Decline / Hang up buttons),
 *  - answering, declining and hanging up press those notification buttons,
 *  - mute, speaker, camera and add-participant tap the matching buttons on WhatsApp's call screen (Accessibility).
 * WhatsApp has no hold, swap or merge, so those say so instead of failing silently.
 */
object WhatsAppCall {

    private val PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")

    @Volatile var incoming: StatusBarNotification? = null
        private set
    @Volatile var ongoing: StatusBarNotification? = null
        private set
    @Volatile var incomingIsVideo = false
        private set

    private var mutedGuess = false
    private var speakerGuess = false
    private var cameraGuess = false

    fun hasCall(): Boolean = incoming != null || ongoing != null
    fun isRinging(): Boolean = incoming != null
    fun isOngoing(): Boolean = ongoing != null

    // ---------------------------------------------------------------- notifications

    private fun isCallNotification(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName !in PACKAGES) return false
        val n = sbn.notification
        if (n.category == Notification.CATEGORY_CALL) return true
        val labels = actionLabels(n)
        return labels.any { it.contains("answer") || it.contains("decline") || it.contains("hang up") || it.contains("end call") }
    }

    private fun actionLabels(n: Notification): List<String> =
        n.actions?.mapNotNull { it.title?.toString()?.lowercase() }.orEmpty()

    private fun title(n: Notification): String =
        n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()

    private fun body(n: Notification): String =
        n.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.lowercase().orEmpty()

    fun onPosted(context: Context, sbn: StatusBarNotification) {
        if (!isCallNotification(sbn)) return
        val n = sbn.notification
        val labels = actionLabels(n)
        val ringing = labels.any { it.contains("answer") || it.contains("accept") || it.contains("decline") } ||
            body(n).contains("incoming")
        if (ringing) {
            val first = incoming == null
            incoming = sbn
            incomingIsVideo = body(n).contains("video") || labels.any { it.contains("video") }
            if (first) onIncoming(context, sbn)
        } else {
            val wasIncoming = incoming != null
            incoming = null
            val first = ongoing == null
            ongoing = sbn
            if (wasIncoming) {
                WakeBridge.callEnded()
                if (NexaOverlayService.callCardShowing) NexaOverlayService.hidePopup(context)
            }
            if (first) { mutedGuess = false; speakerGuess = false; cameraGuess = incomingIsVideo }
            publish(context)
        }
    }

    fun onRemoved(context: Context, sbn: StatusBarNotification) {
        if (sbn.packageName !in PACKAGES) return
        if (incoming?.key == sbn.key) {
            incoming = null
            CallVoice.stop()
            CallVoice.restoreRinger(context)
            WakeBridge.callEnded()
            if (NexaOverlayService.callCardShowing) NexaOverlayService.hidePopup(context)
        }
        if (ongoing?.key == sbn.key) {
            ongoing = null
            publish(context)
        }
    }

    private fun onIncoming(context: Context, sbn: StatusBarNotification) {
        val name = title(sbn.notification).ifBlank { "WhatsApp caller" }
        val kind = if (incomingIsVideo) "video call" else "call"
        WakeBridge.callRinging()   // "answer" / "reject" work without the wake name
        if (CallVoice.announceEnabled) CallVoice.announce(context, "WhatsApp $kind from $name.")
        if (NexaOverlayService.canDrawOverlay(context)) {
            NexaOverlayService.showPopup(
                context = context,
                state = AssistantState.SPEAKING,
                headline = "WhatsApp $kind from $name",
                subText = "Say \"answer\" or \"reject\"",
                callLabel = if (incomingIsVideo) "WHATSAPP VIDEO CALL" else "WHATSAPP CALL",
                callTitle = name,
                callSub = "WhatsApp",
                callInitial = name.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString()
            )
        }
    }

    /** Feeds the on-screen call panel while a WhatsApp call is running (and removes it when it ends). */
    fun publish(context: Context) {
        val live = ongoing
        if (live == null) {
            CallController.refreshExternal(context, null)
            return
        }
        val name = title(live.notification).ifBlank { "WhatsApp call" }
        CallController.refreshExternal(
            context,
            CallUiState(
                inCall = true,
                title = name,
                subtitle = "WhatsApp",
                connectTimeMs = live.notification.`when`.takeIf { it > 0 } ?: System.currentTimeMillis(),
                muted = mutedGuess,
                speaker = speakerGuess,
                canHold = false,
                canMerge = false,
                canSwap = false,
                isVideo = cameraGuess,
                canVideo = true,
                callCount = 1
            )
        )
        if (NexaOverlayService.canDrawOverlay(context)) NexaOverlayService.showCallPanel(context)
    }

    // ---------------------------------------------------------------- actions

    private fun fire(sbn: StatusBarNotification?, match: (String) -> Boolean): Boolean {
        val actions = sbn?.notification?.actions ?: return false
        val act = actions.firstOrNull { a -> a.title?.toString()?.lowercase()?.let(match) == true } ?: return false
        return runCatching { act.actionIntent.send(); true }.getOrDefault(false)
    }

    private fun a11y() = NexaAccessibilityService.instance

    private fun toast(context: Context, text: String) {
        val app = context.applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { Toast.makeText(app, text, Toast.LENGTH_SHORT).show() } }
    }

    /** Brings WhatsApp's call screen to the front (its notification opens it). */
    private fun openCallScreen(): Boolean {
        val pi: PendingIntent = (ongoing ?: incoming)?.notification?.contentIntent ?: return false
        return runCatching { pi.send(); true }.getOrDefault(false)
    }

    fun answer(context: Context, video: Boolean = false): Boolean {
        val sbn = incoming ?: return false
        if (fire(sbn) { it.contains("answer") || it.contains("accept") || it.contains("pick") }) return true
        // No button in the notification (full-screen call): tap the Answer button on screen.
        return a11y()?.clickWhatsAppCallControl(listOf("answer", "accept")) == true
    }

    fun reject(context: Context): Boolean {
        val sbn = incoming ?: return false
        if (fire(sbn) { it.contains("decline") || it.contains("reject") || it.contains("dismiss") }) return true
        return a11y()?.clickWhatsAppCallControl(listOf("decline", "reject")) == true
    }

    fun end(context: Context): Boolean {
        if (incoming != null) return reject(context)
        val sbn = ongoing ?: return false
        if (fire(sbn) { it.contains("hang up") || it.contains("end") || it.contains("leave") || it.contains("cancel") }) return true
        return onCallScreen(context) { it.clickWhatsAppCallControl(listOf("end call", "leave", "hang up", "end")) }
    }

    /** Runs [block] against WhatsApp's call screen on a background thread, opening that screen first if needed. */
    private fun onCallScreen(context: Context, block: (NexaAccessibilityService) -> Boolean): Boolean {
        val svc = a11y() ?: run {
            toast(context, "Turn on ${com.vega.assistant.core.AppName.current} Accessibility to control WhatsApp calls.")
            return false
        }
        Thread {
            if (!svc.whatsAppOnScreen()) {
                openCallScreen()
                try { Thread.sleep(900) } catch (_: InterruptedException) {}
            }
            if (!block(svc)) toast(context, "I could not find that button on the WhatsApp call screen.")
        }.start()
        return true
    }

    fun setMute(context: Context, mute: Boolean): Boolean {
        if (ongoing == null) return false
        return onCallScreen(context) { svc ->
            // "Mute" on the screen means it is currently unmuted, and "Unmute" means it is muted.
            val isMuted = svc.whatsAppToggleIsOn(listOf("unmute"), listOf("mute"))
            if (isMuted == mute) { mutedGuess = mute; publish(context); true }
            else {
                val ok = svc.clickWhatsAppCallControl(if (mute) listOf("mute") else listOf("unmute"), exclude = if (mute) listOf("unmute") else emptyList())
                if (ok) { mutedGuess = mute; publish(context) }
                ok
            }
        }
    }

    fun setSpeaker(context: Context, on: Boolean): Boolean {
        if (ongoing == null) return false
        return onCallScreen(context) { svc ->
            val isOn = svc.whatsAppToggleIsOn(listOf("speaker on", "speaker is on"), listOf("speaker", "audio output", "audio"))
            if (isOn == on) { speakerGuess = on; publish(context); true }
            else {
                val ok = svc.clickWhatsAppCallControl(listOf("speaker", "audio output", "audio"))
                if (ok) { speakerGuess = on; publish(context) }
                ok
            }
        }
    }

    /** Turns the camera on or off (turns a voice call into a video call). */
    fun toggleVideo(context: Context): Boolean {
        if (ongoing == null) return false
        return onCallScreen(context) { svc ->
            val ok = svc.clickWhatsAppCallControl(listOf("camera", "video"), exclude = listOf("switch camera", "flip"))
            if (ok) { cameraGuess = !cameraGuess; publish(context) }
            ok
        }
    }

    fun addParticipant(context: Context): Boolean {
        if (ongoing == null) return false
        return onCallScreen(context) { it.clickWhatsAppCallControl(listOf("add participant", "add person", "add")) }
    }

    fun unsupported(context: Context, what: String) {
        toast(context, "WhatsApp calls do not support $what.")
    }
}

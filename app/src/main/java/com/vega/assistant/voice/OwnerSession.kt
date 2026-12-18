package com.vega.assistant.voice

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared "who is talking" state for the wake service, the command check and the Home screen.
 *
 * It layers the three assistants' ideas:
 *  - Siri: the wake phrase itself is checked against your voice, and your voice model keeps learning.
 *  - Alexa: every spoken command is checked too (Voice ID), not only the wake word.
 *  - Google: sensitive things (calls, messages, payments...) need a confident Voice Match, otherwise the assistant asks you to confirm.
 */
object OwnerSession {

    data class MatchEvent(val trust: OwnerVoiceprintEngine.Trust, val strength: Int, val source: String, val atMillis: Long)

    private val _last = MutableStateFlow<MatchEvent?>(null)
    val last: StateFlow<MatchEvent?> = _last.asStateFlow()

    @Volatile private var ownerEvidenceAt = 0L
    @Volatile private var tapAt = 0L

    fun report(trust: OwnerVoiceprintEngine.Trust, strength: Int, source: String) {
        _last.value = MatchEvent(trust, strength, source, System.currentTimeMillis())
        if (trust == OwnerVoiceprintEngine.Trust.OWNER) ownerEvidenceAt = SystemClock.elapsedRealtime()
    }

    /** The orb was tapped: you are holding the phone, which counts as you (same as typing a command). */
    fun markTap() { tapAt = SystemClock.elapsedRealtime() }
    fun tapFresh(windowMs: Long = 10_000L): Boolean = tapAt > 0L && SystemClock.elapsedRealtime() - tapAt < windowMs

    /** True when your voice was confidently confirmed recently. */
    fun evidenceFresh(windowMs: Long = 60_000L): Boolean = ownerEvidenceAt > 0L && SystemClock.elapsedRealtime() - ownerEvidenceAt < windowMs

    private val sensitive = Regex(
        """\b(call|dial|ring|phone|message|msg|text|sms|whatsapp|send|reply|forward|email|mail|share|post|delete|erase|remove|clear|wipe|pay|payment|transfer|money|upi|otp|password|pin|passcode|unlock|autopilot|agent|take over|install|uninstall|factory|reset|read (?:my )?(?:messages|notifications|sms|mails?|chats?)|where am i|my location|contacts?)\b""",
        RegexOption.IGNORE_CASE
    )

    /** Things that must only ever run for a confident match of your voice. */
    fun isSensitive(text: String): Boolean = sensitive.containsMatchIn(text)
}

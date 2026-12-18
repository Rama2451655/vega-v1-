package com.vega.assistant.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * "Only my voice" for COMMANDS (the wake word is already checked by the wake service).
 * While the speech recognizer listens, this records the same audio in parallel, then compares it with the
 * enrolled voiceprint. If the phone does not allow parallel capture (audio comes back silent / too short),
 * [verify] returns null and the caller falls back to the old loudness check instead of blocking the owner.
 */
class CommandVoiceGuard(private val context: Context) {

    private class Session {
        val ring = FloatArray(SR * 8)
        @Volatile var pos = 0
        @Volatile var filled = 0
        @Volatile var run = true
    }

    @Volatile private var current: Session? = null

    @SuppressLint("MissingPermission")
    @Synchronized
    fun start() {
        current?.run = false
        val s = Session()
        current = s
        Thread {
            val minBuf = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minBuf <= 0) return@Thread
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SR, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, max(minBuf * 2, SR))
            }.getOrNull() ?: return@Thread
            if (rec.state != AudioRecord.STATE_INITIALIZED) { runCatching { rec.release() }; return@Thread }
            val buf = ShortArray(512)
            val started = System.currentTimeMillis()
            try {
                rec.startRecording()
                // hard stop after 15 s so the mic is never held by accident
                while (s.run && System.currentTimeMillis() - started < 15_000L) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) break
                    var p = s.pos
                    for (i in 0 until n) { s.ring[p] = buf[i] / 32768f; p = (p + 1) % s.ring.size }
                    s.pos = p
                    s.filled = minOf(s.ring.size, s.filled + n)
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { rec.stop() }
                runCatching { rec.release() }
            }
        }.apply { isDaemon = true; start() }
    }

    /** The full check of the command audio (null = could not capture usable audio, so the caller must not block the owner). */
    @Synchronized
    fun verifyCheck(enrolledCsv: String): OwnerVoiceprintEngine.OwnerCheck? {
        val s = current ?: return null
        s.run = false
        current = null
        if (s.filled < SR / 2) return null
        val n = s.filled
        val start = (s.pos - n + s.ring.size) % s.ring.size
        val pcm = FloatArray(n) { s.ring[(start + it) % s.ring.size] }
        // silent buffer => the OS gave the mic to the recognizer only
        var peak = 0f
        for (x in pcm) peak = max(peak, abs(x))
        if (peak < 0.002f) return null
        val check = OwnerVoiceprintEngine.verifyOwner(context, pcm, enrolledCsv, noisy = false)
        // no usable speech vector (too short / model missing) is "could not verify", never "someone else"
        return if (check.embedding == null) null else check
    }

    /** true = owner, false = someone else, null = could not verify (fail open). */
    fun verify(enrolledCsv: String): Boolean? = verifyCheck(enrolledCsv)?.let { it.trust != OwnerVoiceprintEngine.Trust.OTHER }

    fun stop() { current?.run = false; current = null }

    private companion object { const val SR = 16_000 }
}

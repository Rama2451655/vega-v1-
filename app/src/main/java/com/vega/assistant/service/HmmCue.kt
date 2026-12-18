package com.vega.assistant.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * The instant "Yes" answer when the wake name is heard.
 *
 * The word "Yes" is spoken once by the phone's own text-to-speech at start-up and kept as a tiny audio clip, so it plays
 * in a few milliseconds afterwards (no speech-engine delay). Until that clip is ready, the old soft hum plays instead.
 *
 * It is synthesised (a short, soft, nasal hum that rises a little), so it plays in a few milliseconds with no
 * speech-engine start-up delay, no file and no internet. It is generated once and kept in memory.
 */
object HmmCue {
    private const val RATE = 22_050
    @Volatile private var pcm: ShortArray? = null
    @Volatile private var lastPlayedAt = 0L

    private fun build(): ShortArray {
        val seconds = 0.42
        val n = (RATE * seconds).toInt()
        val out = ShortArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i / n.toDouble()
            val f0 = 330.0 + 130.0 * t                       // gentle rise, like a questioning "hmm?"
            phase += 2.0 * PI * f0 / RATE
            var v = 0.0
            for (k in 1..14) {
                val f = f0 * k
                // nasal murmur: strong energy around 250 Hz, a little around 1 kHz, little above
                val w = exp(-((f - 500.0) * (f - 500.0)) / (2 * 300.0 * 300.0)) +
                    0.18 * exp(-((f - 1400.0) * (f - 1400.0)) / (2 * 300.0 * 300.0))
                v += w * sin(k * phase) / k.toDouble().coerceAtLeast(1.0).let { Math.pow(it, 0.35) }
            }
            val attack = min(1.0, i / (RATE * 0.045))
            val release = min(1.0, (n - i) / (RATE * 0.13))
            val vibrato = 1.0 + 0.04 * sin(2.0 * PI * 5.5 * i / RATE)
            out[i] = (v * 0.55 * attack * release * vibrato * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    @Volatile private var hmmTrack: android.media.AudioTrack? = null
    @Volatile private var ackTrack: android.media.AudioTrack? = null
    @Volatile private var ackPcm: ShortArray? = null
    @Volatile private var lastAckAt = 0L

    private fun buildAck(): ShortArray {
        val n = (RATE * 0.10).toInt()
        val out = ShortArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i / n.toDouble()
            phase += 2.0 * PI * (520.0 + 150.0 * t) / RATE      // a soft rising "mm-hm" blip
            val env = min(1.0, i / (RATE * 0.012)) * min(1.0, (n - i) / (RATE * 0.05))
            out[i] = (sin(phase) * 0.22 * env * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    @Volatile private var yesTrack: android.media.AudioTrack? = null
    @Volatile private var yesMillis = 0L
    @Volatile private var yesBuilding = false

    /** How long the wake sound lasts, so the microphone opens right after it and does not hear it. */
    fun cueMillis(): Long = if (yesTrack != null) yesMillis else 420L

    private fun makeTrack(data: ShortArray, rate: Int = RATE): android.media.AudioTrack =
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(data.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build().also { it.write(data, 0, data.size) }

    /** Builds the sounds AND their audio tracks ahead of time, so the first "Meghana" plays within a few milliseconds. */
    fun prepare(ctx: Context? = null) {
        if (ctx != null) prepareYes(ctx.applicationContext)
        if (hmmTrack != null && ackTrack != null) return
        Thread({
            runCatching {
                val h = pcm ?: build().also { pcm = it }
                if (hmmTrack == null) hmmTrack = makeTrack(h)
                val a = ackPcm ?: buildAck().also { ackPcm = it }
                if (ackTrack == null) ackTrack = makeTrack(a)
            }
        }, "MeghanaHmmPrep").start()
    }

    private fun prepareYes(app: Context) {
        if (yesTrack != null || yesBuilding) return
        yesBuilding = true
        val file = File(app.cacheDir, "yes_cue.wav")
        Thread({
            val cached = runCatching { file.exists() && file.length() > 1000L && loadYes(file) }.getOrDefault(false)
            if (cached) {
                yesBuilding = false
            } else {
                runCatching { file.delete() }
                runCatching { synthYes(app, file) }.onFailure { yesBuilding = false }
            }
        }, "MeghanaYesPrep").start()
    }

    private fun synthYes(app: Context, file: File) {
        Handler(Looper.getMainLooper()).post {
            var engine: TextToSpeech? = null
            engine = TextToSpeech(app) { status ->
                val e = engine
                if (status == TextToSpeech.SUCCESS && e != null) {
                    runCatching {
                        val r = e.setLanguage(Locale("en", "IN"))
                        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) e.setLanguage(Locale.US)
                        e.setSpeechRate(1.1f)
                        e.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {}
                            override fun onError(utteranceId: String?) {
                                yesBuilding = false
                                runCatching { e.shutdown() }
                            }
                            override fun onDone(utteranceId: String?) {
                                Thread({
                                    runCatching { loadYes(file) }
                                    yesBuilding = false
                                    runCatching { e.shutdown() }
                                }, "MeghanaYesLoad").start()
                            }
                        })
                        e.synthesizeToFile("Yes", Bundle(), file, "yescue")
                    }.onFailure { yesBuilding = false }
                } else {
                    yesBuilding = false
                    runCatching { e?.shutdown() }
                }
            }
        }
    }

    private fun le16(b: ByteArray, i: Int): Int = (b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8)
    private fun le32(b: ByteArray, i: Int): Int = le16(b, i) or (le16(b, i + 2) shl 16)

    /** Reads the WAV the speech engine wrote, trims the silence around the word and keeps it as a ready-to-play track. */
    private fun loadYes(file: File): Boolean {
        val b = file.readBytes()
        if (b.size < 64) return false
        val ch = le16(b, 22)
        val rate = le32(b, 24)
        val bits = le16(b, 34)
        if (bits != 16 || ch !in 1..2 || rate < 8000) return false
        var pos = 12
        var start = -1
        var len = 0
        while (pos + 8 <= b.size) {
            val id = String(b, pos, 4, Charsets.US_ASCII)
            val l = le32(b, pos + 4)
            if (id == "data") {
                start = pos + 8
                val remain = b.size - start
                len = if (l <= 0 || l > remain) remain else l
                break
            }
            if (l < 0) return false
            pos += 8 + l
        }
        if (start < 0 || len < 2000) return false
        val frames = len / (2 * ch)
        val mono = ShortArray(frames)
        for (i in 0 until frames) mono[i] = le16(b, start + i * 2 * ch).toShort()
        val thr = 500
        var first = 0
        while (first < frames && Math.abs(mono[first].toInt()) < thr) first++
        var last = frames - 1
        while (last > first && Math.abs(mono[last].toInt()) < thr) last--
        if (last - first < rate / 20) return false
        val from = maxOf(0, first - rate / 50)
        val to = minOf(frames - 1, last + rate / 25, from + (rate * 0.7).toInt())
        val out = ShortArray(to - from + 1) { mono[from + it] }
        var peak = 1
        for (v in out) peak = maxOf(peak, Math.abs(v.toInt()))
        val gain = minOf(4.0, 26000.0 / peak)
        val fade = minOf(out.size, rate / 40)
        for (i in out.indices) {
            var v = out[i] * gain
            if (i >= out.size - fade) v *= (out.size - i) / fade.toDouble()
            out[i] = v.toInt().coerceIn(-32768, 32767).toShort()
        }
        val track = makeTrack(out, rate)
        yesMillis = out.size * 1000L / rate
        yesTrack = track
        return true
    }

    private fun replay(t: android.media.AudioTrack?): Boolean = runCatching {
        if (t == null) return false
        t.stop()
        t.reloadStaticData()
        t.play()
        true
    }.getOrDefault(false)

    /** Short soft blip: "I heard your question, working on it". Instant feedback while the answer is being fetched. */
    fun playAck() {
        val now = System.currentTimeMillis()
        if (now - lastAckAt < 500L) return
        lastAckAt = now
        if (!replay(ackTrack)) prepare()
    }

    /** Plays the hum on its own thread; never blocks the caller. Repeated triggers within 700 ms are ignored. */
    fun play() {
        val now = System.currentTimeMillis()
        if (now - lastPlayedAt < 700L) return
        lastPlayedAt = now
        val y = yesTrack
        if (y != null && replay(y)) return
        Thread({
            runCatching {
                val data = pcm ?: build().also { pcm = it }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(data.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(data, 0, data.size)
                track.play()
                Thread.sleep(550L)
                runCatching { track.stop() }
                track.release()
            }
        }, "MeghanaHmm").start()
    }
}

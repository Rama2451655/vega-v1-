package com.vega.assistant.service

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** One text-to-speech engine kept ready, so caller names are spoken without a cold start. */
object CallVoice {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var appCtx: Context? = null
    private var initTries = 0
    private var speakFails = 0

    /** True while a call is in progress, so a second ringing call is announced as "Another call". */
    @Volatile
    var onCall = false

    private var fallback: Runnable? = null

    /** Longest the announcement keeps repeating if the end of the ring is never reported (a ring can last minutes). */
    private const val SAFETY_MS = 5 * 60_000L
    private var restoreTimer: Runnable? = null

    /**
     * Some phones send a first "ringing" broadcast without the number and the second one never arrives.
     * Announce a plain "Incoming call." after a short wait unless the real announcement started (or the call ended) meanwhile.
     */
    fun announceSoon(context: Context, text: String, delayMs: Long) {
        val app = context.applicationContext
        main.removeCallbacks(fallback ?: Runnable {})
        val r = Runnable { if (repeatText == null) announce(app, text) }
        fallback = r
        main.postDelayed(r, delayMs)
    }

    /** What to say for a ringing call: contact name if known, otherwise the number in easy groups. */
    fun describe(context: Context, rawNumber: String): String {
        val lead = if (onCall) "Another call" else "Incoming call"
        val clean = rawNumber.filter { it.isDigit() || it == '+' }
        if (clean.isBlank()) return "$lead."
        contactName(context, clean)?.let { return "$lead from $it." }
        // Digits in small groups with a pause between them ("98765, 43210"), so the number is easy to follow.
        val digits = clean.filter { it.isDigit() }
        val spoken = digits.chunked(if (digits.length >= 10) 5 else 3).joinToString(", ") { it.toCharArray().joinToString(" ") }
        return "$lead from ${if (clean.startsWith("+")) "plus " else ""}$spoken."
    }

    fun contactName(context: Context, clean: String): String? {
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val digits = clean.filter { it.isDigit() }
        // Also try the last 10 digits: a saved "98765 43210" still matches an incoming "+91 98765 43210".
        val tries = if (digits.length > 10) listOf(clean, digits.takeLast(10)) else listOf(clean)
        for (n in tries) {
            val name = runCatching {
                val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(n))
                context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
            // Emoji and symbols in contact names would be read out loud ("red heart"); keep letters, digits and basic punctuation.
            val safe = name?.replace(Regex("[^\\p{L}\\p{N} .,'&-]"), " ")?.replace(Regex("\\s+"), " ")?.trim()?.take(40)
            if (!safe.isNullOrBlank()) return safe
        }
        return null
    }

    /** Mirrors the "Announce Incoming Calls" switch (kept up to date by the wake service); on by default. */
    @Volatile
    var announceEnabled = true

    /** The microphone waits until this time, so it does not cut off the announcement. */
    @Volatile
    var busyUntil = 0L
        private set

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var repeatText: String? = null
    private var repeatUntil = 0L
    private val repeat = Runnable {
        val text = repeatText ?: return@Runnable
        if (System.currentTimeMillis() < repeatUntil) {
            busyUntil = System.currentTimeMillis() + 5_000L
            speakNow(text)
        } else stop()   // safety limit, in case the end of the call is never reported
    }

    private var sensors: SensorManager? = null
    private var liftListener: SensorEventListener? = null

    /** Stops speaking when the phone is picked up (tilted away from how it was lying). It keeps ringing. */
    private fun watchForLift(context: Context) {
        stopWatching()
        val manager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val listener = object : SensorEventListener {
            private var smooth: FloatArray? = null
            private var start: FloatArray? = null
            private var samples = 0
            override fun onSensorChanged(event: SensorEvent) {
                // Smoothing removes the ringing vibration, leaving only real movement.
                val now = smooth ?: event.values.copyOf().also { smooth = it }
                for (i in 0..2) now[i] += 0.15f * (event.values[i] - now[i])
                if (++samples < 20) return
                val first = start ?: now.copyOf().also { start = it }
                var moved = 0f
                for (i in 0..2) moved += (now[i] - first[i]) * (now[i] - first[i])
                if (moved > 12f) stop()
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sensors = manager
        liftListener = listener
        manager.registerListener(listener, accelerometer, SensorManager.SENSOR_DELAY_GAME)
    }

    private fun stopWatching() {
        liftListener?.let { sensors?.unregisterListener(it) }
        liftListener = null
    }

    private fun finished() {
        busyUntil = 0L
        stopWatching()
    }

    private const val PREFS = "call_voice"
    private const val SAVED_RING = "saved_ring"

    private fun audio(c: Context) = c.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager

    /** Turns the ringtone down to about 20% while ringing, so "answer" or "reject" can be heard. */
    private fun lowerRinger(context: Context) {
        runCatching {
            val am = audio(context)
            val ring = android.media.AudioManager.STREAM_RING
            val current = am.getStreamVolume(ring)
            val low = maxOf(1, am.getStreamMaxVolume(ring) / 5)
            val prefs = context.getSharedPreferences(PREFS, 0)
            if (current > low && !prefs.contains(SAVED_RING)) {
                prefs.edit().putInt(SAVED_RING, current).commit()   // saved first, in case the app is closed
                am.setStreamVolume(ring, low, 0)
            }
        }
    }

    fun restoreRinger(context: Context) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, 0)
            if (prefs.contains(SAVED_RING)) {
                audio(context).setStreamVolume(android.media.AudioManager.STREAM_RING, prefs.getInt(SAVED_RING, 0), 0)
                prefs.edit().remove(SAVED_RING).apply()
            }
        }
    }

    fun warmUp(context: Context) {
        if (tts != null) return
        val app = context.applicationContext
        appCtx = app
        tts = TextToSpeech(app) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                initTries = 0
                val engine = tts
                // If the phone's language has no voice installed, fall back to English instead of staying silent.
                val r = engine?.setLanguage(Locale.getDefault())
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) engine?.setLanguage(Locale.US)
                engine?.setSpeechRate(0.95f)   // a touch slower so names and numbers are easy to catch
                engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        // Say it again after a short gap, which also lets "answer" or "reject" be heard.
                        busyUntil = 0L
                        main.removeCallbacks(repeat)
                        if (repeatText != null) main.postDelayed(repeat, 3_000L)
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        // A speech hiccup used to end the announcement for good. Retry while the call is still ringing.
                        busyUntil = 0L
                        main.removeCallbacks(repeat)
                        if (repeatText != null) main.postDelayed(repeat, 1_500L)
                    }
                })
                val waiting = pending
                pending = null
                waiting?.let { speakNow(it) }   // cleared first, so a failed attempt can queue itself again
            } else {
                tts?.shutdown()
                tts = null   // try again on the next call
                ready = false
                // The speech engine was not ready yet (common right after boot): retry shortly instead of dropping the announcement.
                if (pending != null && initTries++ < 3) main.postDelayed({ warmUp(app) }, 700L) else finished()
            }
        }
    }

    fun announce(context: Context, text: String) {
        appCtx = context.applicationContext
        fallback?.let { main.removeCallbacks(it) }
        // The phone reports "ringing" more than once; the same announcement must not restart itself.
        if (text == repeatText && System.currentTimeMillis() < repeatUntil) return
        speakFails = 0
        busyUntil = System.currentTimeMillis() + 5_000L
        main.removeCallbacks(repeat)
        repeatText = text
        repeatUntil = System.currentTimeMillis() + SAFETY_MS
        watchForLift(context)
        lowerRinger(context)
        val app = context.applicationContext
        // One cancellable timer: an older call's timer can no longer restore the volume in the middle of a newer call.
        restoreTimer?.let { main.removeCallbacks(it) }
        val t = Runnable { restoreRinger(app) }
        restoreTimer = t
        main.postDelayed(t, SAFETY_MS)
        if (ready) speakNow(text) else { pending = text; warmUp(context) }
    }

    fun stop() {
        fallback?.let { main.removeCallbacks(it) }
        restoreTimer?.let { main.removeCallbacks(it) }
        restoreTimer = null
        pending = null
        repeatText = null
        main.removeCallbacks(repeat)
        finished()
        tts?.stop()
    }

    private fun speakNow(text: String) {
        val r = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "caller_announce")
        if (r != TextToSpeech.SUCCESS && speakFails++ < 3) {
            // The speech engine died or never started: rebuild it and speak as soon as it is back.
            ready = false
            runCatching { tts?.shutdown() }
            tts = null
            pending = text
            appCtx?.let { warmUp(it) }
        }
    }
}

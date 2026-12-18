package com.vega.assistant.service

import com.vega.assistant.core.AppName
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.vega.assistant.MainActivity
import com.vega.assistant.core.model.AssistantState
import com.vega.assistant.core.model.VegaSettings
import com.vega.assistant.service.WakeBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.io.File

/**
 * Offline wake-word listener.
 *
 * This service deliberately does NOT use Android SpeechRecognizer. It keeps one
 * AudioRecord stream open while idle and runs Sherpa-ONNX keyword spotting locally.
 * The microphone is released as soon as a wake phrase is detected or the assistant
 * takes over the microphone for a command/conversation.
 */
class VegaVoiceForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "nexa_background_voice_channel"
        const val NOTIFICATION_ID = 4010
        const val ACTION_STOP = "com.vega.assistant.action.STOP_WAKE"
        const val ACTION_PAUSE_PAYMENT = "com.vega.assistant.action.PAUSE_PAYMENT"
        const val ACTION_RESUME_PAYMENT = "com.vega.assistant.action.RESUME_PAYMENT"
        private const val TAG = "MeghanaOfflineWake"
        private const val SAMPLE_RATE = 16_000
        private const val MODEL_ARCHIVE_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/" +
                "sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20.tar.bz2"
        private const val MODEL_DIR = "nexa-kws-zipformer-zh-en"
    }

    private val main = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wakeSettings = VegaSettings()
    private var keywordSpotter: KeywordSpotter? = null
    private var stream: OnlineStream? = null
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null
    private val wakeAlreadyHandled = AtomicBoolean(false)

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var capturing = false
    @Volatile private var paymentPaused = false
    private var pauseStatus = ""
    private var lastMessage = "Offline wake-word active"
    private val payTick = object : Runnable {
        override fun run() {
            if (!paymentPaused) return
            val reason = PaymentPause.tick(this@VegaVoiceForegroundService)
            if (reason != null) resumeFromPayment(reason) else main.postDelayed(this, 1500L)
        }
    }
    private var idleChecks = 0

    private val loopRunnable = Runnable { startOfflineCapture() }
    private val resumeRunnable = Runnable { resumeIfIdle() }

    @Volatile private var saverOn = false
    @Volatile private var pausedSince = 0L
    @Volatile private var forceStart = false

    /**
     * Safety net: if the listener is paused for too long (the app crashed or was killed mid-conversation) or its mic
     * thread died, start listening again. Without this the wake word could stay dead until you pressed the mic button.
     */
    private val watchdog = object : Runnable {
        override fun run() {
            if (!running) return
            saverOn = SuperSaver.isOn(this@VegaVoiceForegroundService) || lowBatteryNotCharging()
            if (!paymentPaused && keywordSpotter != null) {
                val waited = if (paused && pausedSince > 0) android.os.SystemClock.elapsedRealtime() - pausedSince else 0L
                val stalePause = paused && waited > 12_000L
                val dead = !paused && !capturing && captureThread?.isAlive != true
                if (stalePause || dead) {
                    Log.w(TAG, "Watchdog restarting wake listening (stalePause=$stalePause dead=$dead)")
                    if (waited > 30_000L) forceStart = true   // the app looks stuck "busy": listen anyway
                    paused = false
                    pausedSince = 0L
                    idleChecks = 0
                    main.removeCallbacks(loopRunnable)
                    main.post(loopRunnable)
                }
            }
            main.postDelayed(this, 5_000L)
        }
    }

    @Volatile private var batteryCheckedAt = 0L
    @Volatile private var batteryLowCached = false

    /** Battery 20% or less and not charging: the listener switches itself to the gentler power-saving mode (checked once a minute). */
    private fun lowBatteryNotCharging(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - batteryCheckedAt < 60_000L) return batteryLowCached
        batteryCheckedAt = now
        batteryLowCached = runCatching {
            val i = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)) ?: return@runCatching false
            val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val status = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
            val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING || status == android.os.BatteryManager.BATTERY_STATUS_FULL
            level >= 0 && level * 100 / scale <= 20 && !charging
        }.getOrDefault(false)
        return batteryLowCached
    }

    override fun onCreate() {
        super.onCreate()
        HmmCue.prepare(applicationContext)   // sound + audio tracks ready before the first "Meghana"
        createChannel()
        val micGranted = androidx.core.content.ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!micGranted) {
            stopSelf()
            return
        }
        try {
            startForeground(NOTIFICATION_ID, buildNotification("Preparing offline wake-word engine…"))
        } catch (e: Exception) {
            Log.e(TAG, "Unable to start foreground service", e)
            stopSelf()
            return
        }

        running = true
        if (PaymentPause.isActive(this)) {
            paymentPaused = true
            PaymentGuard.manualPause = true
            pauseStatus = PaymentPause.statusText(this)
            main.postDelayed(payTick, 1500L)
        }
        saverOn = SuperSaver.isOn(this)
        main.postDelayed(watchdog, 15_000L)
        WakeBridge.pauseCallback = { main.post { pauseUntilIdle() } }
        WakeBridge.capturingProvider = { capturing && !paused }

        ioScope.launch {
            try {
                val ds = com.vega.assistant.core.storage.SettingsDataStore(
                    applicationContext,
                    com.vega.assistant.core.security.KeystoreCryptoManager()
                )
                wakeSettings = ds.settingsFlow.first()
                CallVoice.announceEnabled = wakeSettings.announceIncomingCalls
                ioScope.launch {
                    ds.settingsFlow.collect { latest -> wakeSettings = latest; CallVoice.announceEnabled = latest.announceIncomingCalls }
                }

                initEngine()
            } catch (t: Throwable) {
                Log.e(TAG, "Wake service settings load failed", t)
                scheduleInitRetry()
            }
        }
    }

    /** Loads (downloading once if needed) the wake model and starts listening. Never kills the service on failure. */
    private fun initEngine() {
        try {
            val modelDir = ensureModelInstalled()
            val model = createKeywordSpotter(modelDir)
            keywordSpotter = model
            main.post {
                updateNotification("Offline wake-word active · Say Hey ${AppName.current}")
                startOfflineCapture()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Offline wake-word initialization failed", t)
            scheduleInitRetry()
        }
    }

    /** No internet on first run (model download) used to stop the service for good; now it keeps retrying. */
    private fun scheduleInitRetry() {
        main.post {
            updateNotification("Wake-word setup failed · retrying (needs internet once)")
            main.postDelayed({
                if (running && keywordSpotter == null) ioScope.launch { initEngine() }
            }, 15_000L)
        }
    }

    private fun ensureModelInstalled(): File {
        val modelDir = File(filesDir, MODEL_DIR)
        val encoder = File(modelDir, "encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx")
        val decoder = File(modelDir, "decoder-epoch-13-avg-2-chunk-16-left-64.onnx")
        val joiner = File(modelDir, "joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx")
        val tokens = File(modelDir, "tokens.txt")
        val keywords = File(modelDir, "keywords.txt")
        if (encoder.length() > 100_000 && decoder.length() > 50_000 &&
            joiner.length() > 20_000 && tokens.exists() && keywords.exists()
        ) {
            keywords.writeText(buildKeywordsText(tokens))
            return modelDir
        }

        updateNotification("Downloading offline wake-word model (one-time setup)…")
        modelDir.mkdirs()
        val archive = File(cacheDir, "nexa-kws-model.tar.bz2")
        val connection = java.net.URL(MODEL_ARCHIVE_URL).openConnection() as java.net.HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.instanceFollowRedirects = true
            connection.connect()
            if (connection.responseCode !in 200..299) {
                error("Model download failed: HTTP ${connection.responseCode}")
            }
            connection.inputStream.use { input ->
                archive.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }

        val required = setOf(
            encoder.name, decoder.name, joiner.name, "tokens.txt"
        )
        val found = mutableSetOf<String>()
        org.apache.commons.compress.archivers.tar.TarArchiveInputStream(
            org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream(
                java.io.BufferedInputStream(java.io.FileInputStream(archive))
            )
        ).use { tar ->
            while (true) {
                val entry = tar.nextTarEntry ?: break
                val baseName = entry.name.substringAfterLast('/')
                if (entry.isFile && baseName in required) {
                    val destination = File(modelDir, baseName)
                    destination.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = tar.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                    found += baseName
                }
            }
        }
        archive.delete()
        check(found.containsAll(required)) {
            "Wake-word model archive is incomplete. Found: $found"
        }

        // English phoneme tokens for the wake phrases. "Meghana" is pronounced
        // RUHK-shee; the pronunciation variants are accepted by the local KWS decoder.
        keywords.writeText(buildKeywordsText(tokens))
        return modelDir
    }

    /**
     * Many pronunciations of the name so a slightly "off" Meghana still triggers:
     * Meghana / Rakhi / Raakshi / Rakshee, with Hey / Hi / Ok prefixes.
     */
    /**
     * Keywords for the CURRENT assistant name: the name and its 10 misspellings, each with a rough pronunciation,
     * with and without Hey/Hi/Ok. Lines using a phone the model does not know are dropped (an unknown token would
     * crash the spotter); if nothing usable is left, the built-in Meghana list is used.
     */
    private fun buildKeywordsText(tokensFile: File): String {
        val name = wakeSettings.assistantName.ifBlank { "Vega" }
        val known = runCatching {
            tokensFile.readLines().mapNotNull { it.trim().split(' ', '\t').firstOrNull()?.takeIf { t -> t.isNotEmpty() } }.toHashSet()
        }.getOrDefault(hashSetOf())

        // Hand-tuned pronunciations (Indian-English style) for "Meghana / Meghna / Megha / Magna", the short forms
        // people really say. Used for the default name; the generic generator below covers any custom name.
        val handTuned: List<String> = if (com.vega.assistant.ai.WakeFuzzy.skeleton(name) == "mgn") listOf(
            "M EH1 G AH0 N AH0", "M EH1 G N AH0", "M EH1 G AH0", "M EY1 G AH0 N AH0", "M EY1 G N AH0",
            "M AA1 G N AH0", "M AE1 G N AH0", "M AH0 G N AH0", "M IH1 G N AH0", "M EH1 G AA1 N AA1",
            "M EH1 G AH0 N AA1", "M EH1 G N AA1", "M EH1 G HH AH0", "M EH1 G AA1"
        ) else if (com.vega.assistant.ai.WakeFuzzy.skeleton(name) == "vg") listOf(
            // "Vega": VEE-guh (US), VAY-guh (UK / Indian English), VEH-guh, plus a long final vowel (VAY-gaa)
            "V IY1 G AH0", "V EY1 G AH0", "V EH1 G AH0", "V IY1 G AA1", "V EY1 G AA1", "V EH1 G AA1", "V AA1 G AH0"
        ) else emptyList()

        val words = LinkedHashSet<String>()
        words.add(com.vega.assistant.ai.WakeNameVariants.clean(name))
        if (com.vega.assistant.ai.WakeFuzzy.skeleton(name) == "mgn") {
            listOf("meghna", "megha", "magna", "megna", "maghna", "meghan", "meghanaa", "maghana").forEach { words.add(it) }
        }
        // Up to 36 spellings of the name for the sound-based listener (generated + learned). Only plain a-z ones can be turned into sounds.
        com.vega.assistant.ai.WakeNameVariants.all(name, 60)
            .filter { v -> v.all { c -> c in 'a'..'z' || c == ' ' } && v.replace(" ", "").length >= 4 }   // very short ones would wake on any noise
            .take(20)
            .forEach { words.add(it) }

        // Prefix -> label. A bare name needs a clearer match than "Hey <name>", which keeps the music / TV from waking her.
        val prefixes = listOf(
            "" to "WAKE", "HH EY1" to "HEY_WAKE", "HH AY1" to "HEY_WAKE", "HH AY0" to "HEY_WAKE", "HH IY1" to "HEY_WAKE",
            "OW1 K EY1" to "OK_WAKE", "OW0 K EY1" to "OK_WAKE", "AA1 K EY1" to "OK_WAKE", "OW1 K EY0" to "OK_WAKE",
            "HH AH0 M" to "HEY_WAKE", "HH EH1 L OW0" to "HEY_WAKE"
        )
        val seen = HashSet<String>()
        val sb = StringBuilder()
        // Map a phone to a token the model really has (OW1 -> OW0 / OW), so a prefix or sound is never silently dropped.
        fun resolve(ph: String): String? {
            if (ph in known) return ph
            val base = ph.trimEnd('0', '1', '2')
            return listOf(base + "1", base + "0", base + "2", base).firstOrNull { it in known }
        }
        fun resolveAll(seq: String): String? {
            val out = seq.split(' ').map { resolve(it) ?: return null }
            return out.joinToString(" ")
        }
        fun add(pronRaw: String, shortWord: Boolean, isChosenName: Boolean = false) {
            val pron = resolveAll(pronRaw) ?: return
            for ((prefixRaw, label) in prefixes) {
                val prefix = if (prefixRaw.isEmpty()) "" else (resolveAll(prefixRaw) ?: continue)
                val phones = if (prefix.isEmpty()) pron else "$prefix $pron"
                // bare name: stricter (0.20 / 0.26 for short forms); with Hey/Hi/Ok: easier (0.12), so "hay megha" always works
                // The name the user chose is made easier to trigger than the generated misspellings.
                // Short names ("Vega", 2 syllables) are the easiest to trigger by accident, so the BARE name needs a
                // clearer match (0.24) while "Hey Vega" stays easy (0.10): the "Hey" adds the extra syllable that
                // Siri / Alexa / Google rely on to avoid false wakes.
                val threshold = if (prefix.isNotEmpty()) { if (isChosenName) 0.07f else 0.10f }
                    else if (isChosenName) (if (shortWord) 0.15f else 0.13f) else if (shortWord) 0.24f else 0.18f
                val boost = if (isChosenName) "2.5" else "1.5"
                if (seen.add("$phones@$label") && seen.size <= 360) {
                    sb.append(phones).append(" :").append(boost).append(" #").append(threshold).append(" @").append(label).append('\n')
                }
            }
        }
        // The chosen name goes in first, with more vowel guesses, so it always gets the easier settings.
        val chosen = com.vega.assistant.ai.WakeNameVariants.clean(name).replace(" ", "")
        for (pron in com.vega.assistant.ai.SimpleG2P.pronunciations(chosen, 3)) add(pron, chosen.length <= 5, true)
        handTuned.forEach { add(it, it.split(' ').size <= 4, isChosenName = com.vega.assistant.ai.WakeFuzzy.skeleton(name) == "vg") }
        var rank = 0
        for (word in words) {
            val shortWord = word.replace(" ", "").length <= 5
            // the best spellings get two pronunciations, the rest one (keeps the listener fast)
            val prons = if (rank++ < 18) 2 else 1
            for (pron in com.vega.assistant.ai.SimpleG2P.pronunciations(word.replace(" ", ""), prons)) add(pron, shortWord)
        }
        if (sb.isEmpty()) {
            Log.w(TAG, "No usable wake pronunciations for '$name'; falling back to built-in Meghana keywords")
            return legacyKeywordsText(tokensFile) + commandKeywordsText(known)
        }
        sb.append(commandKeywordsText(known))
        Log.i(TAG, "Wake keywords for '$name': " + sb.lines().filter { it.isNotBlank() }.groupingBy { it.substringAfterLast('@') }.eachCount())
        return sb.toString()
    }

    /**
     * Direct playback commands, no name needed: "next", "previous", "pause", "resume" (+ "song / music / video").
     * They are only ACTED ON while music or a video is playing (or was, a few minutes ago, for "resume").
     */
    private fun commandKeywordsText(known: Set<String>): String {
        fun resolve(ph: String): String? {
            if (ph in known) return ph
            val base = ph.trimEnd('0', '1', '2')
            return listOf(base + "1", base + "0", base + "2", base).firstOrNull { it in known }
        }
        val next = "N EH1 K S T"; val prev = "P R IY1 V IY0 AH0 S"; val pause = "P AO1 Z"; val resume = "R IH0 Z UW1 M"
        val pauseAlt = "P AA1 Z"; val pass = "P AE1 S"; val resumeAlt = "R IY0 Z UW1 M"; val cont = "K AH0 N T IH1 N Y UW0"
        val song = "S AO1 NG"; val music = "M Y UW1 Z IH0 K"; val video = "V IH1 D IY0 OW0"; val track = "T R AE1 K"
        // phones, label, threshold (single short words are stricter than two-word forms)
        val defs = listOf(
            Triple(next, "CMD_NEXT", 0.18f), Triple("$next $song", "CMD_NEXT", 0.12f), Triple("$next $video", "CMD_NEXT", 0.12f),
            Triple("$next $track", "CMD_NEXT", 0.12f),
            Triple(prev, "CMD_PREV", 0.15f), Triple("$prev $song", "CMD_PREV", 0.12f), Triple("$prev $video", "CMD_PREV", 0.12f),
            Triple("$prev $track", "CMD_PREV", 0.12f),
            Triple(pause, "CMD_PAUSE", 0.24f), Triple("$pause $music", "CMD_PAUSE", 0.12f), Triple("$pause $song", "CMD_PAUSE", 0.12f),
            Triple("$pause $video", "CMD_PAUSE", 0.12f),
            Triple(resume, "CMD_RESUME", 0.18f), Triple("$resume $music", "CMD_RESUME", 0.12f), Triple("$resume $song", "CMD_RESUME", 0.12f),
            Triple("$resume $video", "CMD_RESUME", 0.12f),
            // other common pronunciations ("pahz", "ree-zoom") and the words people actually say: "pass" (= pause), "continue"
            Triple(pauseAlt, "CMD_PAUSE", 0.24f), Triple(pass, "CMD_PAUSE", 0.30f),
            Triple(resumeAlt, "CMD_RESUME", 0.20f),
            Triple(cont, "CMD_RESUME", 0.16f), Triple("$cont $music", "CMD_RESUME", 0.12f), Triple("$cont $song", "CMD_RESUME", 0.12f),
            Triple("$cont $video", "CMD_RESUME", 0.12f)
        )
        // Call controls, no name needed. Only acted on while a call is live (see runDirectCallCommand).
        val mute = "M Y UW1 T"; val unmute = "AH0 N M Y UW1 T"; val spk = "S P IY1 K ER0"; val spkAlt = "S P IY1 K AH0 R"
        val on = "AA1 N"; val off = "AO1 F"; val hold = "HH OW1 L D"; val unhold = "AH0 N HH OW1 L D"; val call = "K AO1 L"
        val conf = "K AA1 N F ER0 AH0 N S"; val confAlt = "K AA1 N F R AH0 N S"; val merge = "M ER1 JH"; val calls = "K AO1 L Z"
        val callDefs = listOf(
            Triple(mute, "CMD_MUTE", 0.20f), Triple("$mute $call", "CMD_MUTE", 0.12f),
            Triple(unmute, "CMD_UNMUTE", 0.18f), Triple("$unmute $call", "CMD_UNMUTE", 0.12f),
            Triple(spk, "CMD_SPEAKER", 0.22f), Triple(spkAlt, "CMD_SPEAKER", 0.22f), Triple("$spk $on", "CMD_SPEAKER", 0.12f),
            Triple("$spk $off", "CMD_SPEAKER_OFF", 0.12f), Triple("$spkAlt $off", "CMD_SPEAKER_OFF", 0.12f),
            Triple(hold, "CMD_HOLD", 0.24f), Triple("$hold $call", "CMD_HOLD", 0.12f),
            Triple(unhold, "CMD_UNHOLD", 0.18f), Triple("$unhold $call", "CMD_UNHOLD", 0.12f),
            Triple("$video $call", "CMD_VIDEO", 0.12f), Triple(video, "CMD_VIDEO", 0.26f),
            Triple(conf, "CMD_MERGE", 0.18f), Triple(confAlt, "CMD_MERGE", 0.18f), Triple("$conf $call", "CMD_MERGE", 0.12f),
            Triple(merge, "CMD_MERGE", 0.24f), Triple("$merge $calls", "CMD_MERGE", 0.12f)
        )
        // Hang up, plus extra accents / spellings of every call word (the app's own letter-to-sound guesses are added too).
        val hang = "HH AE1 NG AH1 P"; val hangAlt = "HH AE1 NG AH0 P"; val end = "EH1 N D"; val cut = "K AH1 T"
        val moreDefs = listOf(
            Triple(hang, "CMD_END", 0.20f), Triple(hangAlt, "CMD_END", 0.20f), Triple("$hang $call", "CMD_END", 0.12f),
            Triple("$end $call", "CMD_END", 0.14f), Triple("$cut $call", "CMD_END", 0.14f),
            Triple("D IH2 S K AH0 N EH1 K T", "CMD_END", 0.18f),
            Triple("M UW1 T", "CMD_MUTE", 0.20f), Triple("AH0 N M UW1 T", "CMD_UNMUTE", 0.18f),
            Triple("S P IY1 K ER1", "CMD_SPEAKER", 0.22f), Triple("S P IY1 K ER0 F OW2 N", "CMD_SPEAKER", 0.16f),
            Triple("HH OW1 L", "CMD_HOLD", 0.26f), Triple("V IH1 D IY0 OW1", "CMD_VIDEO", 0.26f)
        )
        val g2pDefs = ArrayList<Triple<String, String, Float>>()
        for ((word, label, th) in listOf(
            Triple("mute", "CMD_MUTE", 0.20f), Triple("unmute", "CMD_UNMUTE", 0.18f), Triple("speaker", "CMD_SPEAKER", 0.22f),
            Triple("hold", "CMD_HOLD", 0.24f), Triple("unhold", "CMD_UNHOLD", 0.18f), Triple("video", "CMD_VIDEO", 0.26f),
            Triple("conference", "CMD_MERGE", 0.18f), Triple("merge", "CMD_MERGE", 0.24f), Triple("hangup", "CMD_END", 0.20f),
            Triple("disconnect", "CMD_END", 0.18f)
        )) {
            for (p in runCatching { com.vega.assistant.ai.SimpleG2P.pronunciations(word, 2) }.getOrDefault(emptyList())) g2pDefs.add(Triple(p, label, th))
        }
        val sb = StringBuilder()
        val seenCmd = HashSet<String>()
        for ((seq, label, th) in defs + callDefs + moreDefs + g2pDefs) {
            val phones = seq.split(' ').map { resolve(it) ?: return@map null }
            if (phones.any { it == null }) continue
            if (!seenCmd.add(phones.joinToString(" ") + "@" + label)) continue
            sb.append(phones.joinToString(" ")).append(" :1.5 #").append(th).append(" @").append(label).append('\n')
        }
        return sb.toString()
    }

    private fun legacyKeywordsText(tokensFile: File): String {
        val known = runCatching {
            tokensFile.readLines().mapNotNull { it.trim().split(' ', '\t').firstOrNull()?.takeIf { t -> t.isNotEmpty() } }.toHashSet()
        }.getOrDefault(hashSetOf<String>())
        // Built-in pronunciations of "Meghana" / "Meghna" / "Megha" / "Magna".
        val vega = com.vega.assistant.ai.WakeFuzzy.skeleton(wakeSettings.assistantName.ifBlank { "Vega" }) == "vg"
        val names = if (vega) listOf(
            "V IY1 G AH0", "V EY1 G AH0", "V EH1 G AH0", "V IY1 G AA1", "V EY1 G AA1", "V EH1 G AA1", "V AA1 G AH0"
        ) else listOf(
            "M EH1 G AH0 N AH0", "M EH1 G N AH0", "M EH1 G AH0", "M EY1 G N AH0", "M AA1 G N AH0",
            "M AE1 G N AH0", "M IH1 G N AH0", "M EH1 G AA1 N AA1"
        )
        val prefixes = listOf(
            "" to "MEGHANA", "HH EY1" to "HEY_MEGHANA", "HH AY1" to "HEY_MEGHANA", "OW1 K EY1" to "OK_MEGHANA"
        )
        val sb = StringBuilder()
        for ((prefix, label) in prefixes) for (n in names) {
            val phones = if (prefix.isEmpty()) n else "$prefix $n"
            if (known.isNotEmpty() && !known.containsAll(phones.split(' '))) continue
            sb.append(phones).append(" :1.5 #").append(if (prefix.isEmpty()) "0.2" else "0.12").append(" @").append(label).append('\n')
        }
        return sb.toString()
    }

    private fun createKeywordSpotter(modelDir: File): KeywordSpotter {
        val modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
                encoder = File(modelDir, "encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx").absolutePath,
                decoder = File(modelDir, "decoder-epoch-13-avg-2-chunk-16-left-64.onnx").absolutePath,
                joiner = File(modelDir, "joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx").absolutePath
            ),
            tokens = File(modelDir, "tokens.txt").absolutePath,
            numThreads = 1,   // the 3M-parameter wake model is far faster than real time on one thread; a second thread only burns battery
            provider = "cpu",
            modelType = "zipformer2"
        )
        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = modelConfig,
            maxActivePaths = 8,
            keywordsFile = File(modelDir, "keywords.txt").absolutePath,
            keywordsScore = 1.5f,
            keywordsThreshold = 0.10f,
            numTrailingBlanks = 1
        )
        return KeywordSpotter(config = config)
    }

    private fun startOfflineCapture() {
        if (paymentPaused) return   // Meghana is switched off for a payment
        if (!running || paused || keywordSpotter == null) return
        if (!forceStart && WakeBridge.busyProvider?.invoke() == true) {
            scheduleResume(800L)
            return
        }
        forceStart = false
        if (captureThread?.isAlive == true) {
            scheduleResume(500L)
            return
        }

        val minBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBytes <= 0) {
            Log.e(TAG, "Invalid AudioRecord buffer size: $minBytes")
            scheduleResume(3000L)
            return
        }

        val recorder = try {
            val callNow = runCatching { com.vega.assistant.service.CallController.hasLiveCall() }.getOrDefault(false)
            if (!callNow) preferCommMic = false
            val vr = AudioRecord(
                if (callNow && preferCommMic) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBytes * 2, SAMPLE_RATE * 2)   // 1 s of audio: room for the longer idle reads below
            )
            if (vr.state == AudioRecord.STATE_INITIALIZED) vr else {
                runCatching { vr.release() }
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBytes * 2, SAMPLE_RATE * 2)
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "AudioRecord creation failed", t)
            scheduleResume(3000L)
            return
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            scheduleResume(3000L)
            return
        }

        val kws = keywordSpotter ?: run {
            recorder.release()
            return
        }
        val kwsStream = try {
            kws.createStream()
        } catch (t: Throwable) {
            Log.e(TAG, "Unable to create KWS stream", t)
            recorder.release()
            scheduleResume(3000L)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
            runCatching {
                if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                    android.media.audiofx.AcousticEchoCanceler.create(recorder.audioSessionId)?.enabled = true
                }
                if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                    android.media.audiofx.NoiseSuppressor.create(recorder.audioSessionId)?.enabled = true
                }
            }
        }
        preferBuiltInMic(recorder)   // v17: never pull the earbuds into call mode (low-quality audio) just to listen
        audioRecord = recorder
        stream = kwsStream
        wakeAlreadyHandled.set(false)
        try {
            recorder.startRecording()
        } catch (t: Throwable) {
            Log.e(TAG, "AudioRecord start failed", t)
            cleanupCapture()
            scheduleResume(3000L)
            return
        }

        capturing = true
        updateNotification("Offline wake-word active · Say Hey ${AppName.current}")
        captureThread = Thread({ captureLoop(recorder, kwsStream, kws) }, "MeghanaOfflineKws").apply {
            priority = Thread.MIN_PRIORITY + 2
            start()
        }
    }

    /**
     * v17: Bluetooth earbuds drop to phone-call quality (mono, muffled) as soon as their microphone is used.
     * Listening through the phone's own microphone instead keeps music and videos in full A2DP quality.
     */
    private fun headsetMic(am: android.media.AudioManager) =
        am.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS).firstOrNull {
            it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET ||
                // Bluetooth mics (SCO / BLE) are only used when this flag is on. They force the earbuds into
                // call mode (mono, muffled) for as long as the wake-word listener runs, so it is off by default.
                (USE_BLUETOOTH_MIC_FOR_WAKE && Build.VERSION.SDK_INT >= 31 && !am.isMusicActive &&
                    (it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == 26))
        }

    private val USE_BLUETOOTH_MIC_FOR_WAKE = false

    @Volatile private var bluetoothMicOn = false

    /** Gives Bluetooth earbuds their music quality back. */
    private fun releaseBluetoothMic() {
        if (!bluetoothMicOn || Build.VERSION.SDK_INT < 31) return
        bluetoothMicOn = false
        runCatching { (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).clearCommunicationDevice() }
    }

    private fun preferBuiltInMic(rec: AudioRecord) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        runCatching {
            val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
            val mic = am.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS)
                .firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC }
            val headset = headsetMic(am)
            if (headset != null && Build.VERSION.SDK_INT >= 31 &&
                (headset.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO || headset.type == 26)) {
                bluetoothMicOn = am.availableCommunicationDevices.firstOrNull { it.type == headset.type }
                    ?.let { am.setCommunicationDevice(it) } ?: false
            }
            val chosen = headset ?: mic
            if (chosen != null) rec.setPreferredDevice(chosen)
        }
    }

    @Volatile private var privateOutCheckedAt = 0L
    @Volatile private var privateOutCached = false

    /** True when sound goes to earbuds / headphones (so songs cannot leak into the microphone). Cached for 1.5 s. */
    private fun outputIsPrivateCached(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - privateOutCheckedAt > 1500L) {
            privateOutCheckedAt = now
            privateOutCached = runCatching {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return@runCatching false
                val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
                am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).any {
                    it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                        it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET ||
                        it.type == 26 // TYPE_BLE_HEADSET (API 31)
                }
            }.getOrDefault(false)
        }
        return privateOutCached
    }

    /** While a song or video plays out of the phone speaker, a bare name in the lyrics must not wake her: only "Hey / Ok <name>". */
    private val speakerMusicNeedsHey = true   // used only while your voice is NOT enrolled: then the phone cannot tell you from the TV, so over speaker audio only "Hey / Ok Vega" wakes

    @Volatile private var lastVoiceLearnAt = 0L
    @Volatile private var lastOwnerOkAt = 0L

    /**
     * The voice check gets better over time: every confident match (similarity >= LEARN_MIN_SIM, at most one per minute) is stored as an
     * extra voice sample (up to 16 kept, the most repetitive one is dropped first), so tired / far / noisy / fast versions of YOUR voice
     * also pass. The engine refuses samples that are not close to your enrolled voice, so the profile cannot drift to someone else.
     */
    private fun learnOwnerVoice(emb: FloatArray, sim: Float) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (sim < com.vega.assistant.voice.OwnerVoiceprintEngine.LEARN_MIN_SIM || now - lastVoiceLearnAt < 60_000L) return
        lastVoiceLearnAt = now
        ioScope.launch {
            runCatching {
                val store = com.vega.assistant.core.storage.SettingsDataStore(
                    applicationContext, com.vega.assistant.core.security.KeystoreCryptoManager()
                )
                store.updateSettings { st ->
                    if (st.ownerVoiceprintCsv.isBlank()) st
                    else {
                        val next = com.vega.assistant.voice.OwnerVoiceprintEngine.addLearnedProfile(st.ownerVoiceprintCsv, emb)
                        if (next == st.ownerVoiceprintCsv) st else st.copy(ownerVoiceprintCsv = next)
                    }
                }
            }
        }
    }

    @Volatile private var lastMusicActiveAt = 0L
    private var lastDirectCmdAt = 0L

    /**
     * True while media plays, and for 30 minutes after. "resume" / "continue" also work for a player you paused by hand long ago,
     * as long as it still has a paused media session.
     */
    private fun mediaContextActive(label: String = ""): Boolean {
        if (musicPlayingCached() || (lastMusicActiveAt > 0L && android.os.SystemClock.elapsedRealtime() - lastMusicActiveAt < 1_800_000L)) return true
        return label == "CMD_RESUME" && NexaMediaNotificationListener.hasPausedSession(applicationContext)
    }

    /** Runs next / previous / pause / resume straight away: no popup, no spoken reply, no "hmm" sound, music is not paused first. */
    private fun runDirectMediaCommand(label: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastDirectCmdAt < 900L) return
        val cmd = when (label) {
            "CMD_NEXT" -> "next"; "CMD_PREV" -> "previous"; "CMD_PAUSE" -> "pause"; "CMD_RESUME" -> "play"; else -> return
        }
        lastDirectCmdAt = now
        main.post {
            NexaMediaNotificationListener.pausedByNexa = false
            val a11y = NexaAccessibilityService.instance
            val playingNow = runCatching { (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).isMusicActive }.getOrDefault(false)
            var done = false
            if (a11y != null) {
                if ((cmd == "next" || cmd == "previous") && NexaAccessibilityService.isReelsAppActive()) {
                    done = if (cmd == "next") a11y.swipeNextReel() else a11y.swipePreviousReel()
                } else if ((cmd == "pause" || cmd == "play") && NexaAccessibilityService.isTapPauseAppActive() &&
                    ((cmd == "pause" && playingNow) || (cmd == "play" && !playingNow))) {
                    a11y.tapScreenCenter(); done = true   // Reels / Shorts have no media session: a centre tap toggles them
                }
            }
            if (!done) NexaMediaNotificationListener.dispatchMediaAction(applicationContext, cmd)
        }
    }

    /** Set when the phone silenced the mic during a call: the next capture opens it with the call-friendly source. */
    @Volatile private var preferCommMic = false

    private val CALL_LABELS = setOf(
        "CMD_MUTE", "CMD_UNMUTE", "CMD_SPEAKER", "CMD_SPEAKER_OFF", "CMD_HOLD", "CMD_UNHOLD", "CMD_VIDEO", "CMD_MERGE", "CMD_END"
    )

    /** Mute / speaker / hold / video / conference straight away: no popup, nothing spoken (the caller would hear it). */
    private fun runDirectCallCommand(label: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastDirectCmdAt < 900L) return
        val kind = when (label) {
            "CMD_MUTE" -> "mute"; "CMD_UNMUTE" -> "unmute"; "CMD_SPEAKER" -> "speaker_on"; "CMD_SPEAKER_OFF" -> "speaker_off"
            "CMD_HOLD" -> "hold"; "CMD_UNHOLD" -> "unhold"; "CMD_VIDEO" -> "video"; "CMD_MERGE" -> "merge"; "CMD_END" -> "end"; else -> return
        }
        lastDirectCmdAt = now
        main.post { runCatching { com.vega.assistant.service.CallController.perform(applicationContext, kind) } }
    }

    @Volatile private var musicCheckedAt = 0L
    @Volatile private var musicCached = false

    /** AudioManager.isMusicActive, refreshed at most every 600 ms (the capture loop runs 50 times a second). */
    private fun musicPlayingCached(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - musicCheckedAt > 600L) {
            musicCheckedAt = now
            musicCached = runCatching {
                (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).isMusicActive
            }.getOrDefault(false)
        }
        if (musicCached) lastMusicActiveAt = android.os.SystemClock.elapsedRealtime()
        return musicCached
    }

    private fun captureLoop(recorder: AudioRecord, kwsStream: OnlineStream, kws: KeywordSpotter) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE)
        val chunkSize = if (saverOn) 800 else 640 // 40 ms normally, 50 ms in super power saving (fewer CPU wake-ups)
        // Battery: in a quiet room read the mic in longer blocks (160 ms, 300 ms in saver) so the CPU wakes ~6 times a second
        // instead of 25. The 0.6 s of audio before a sound is replayed to the wake model, so the start of "Hey Vega" is not lost.
        val shortBuffer = ShortArray(chunkSize * 6)
        val floatBuffer = FloatArray(chunkSize * 6)
        val chunkOut = FloatArray(chunkSize)   // reused for normal 40 ms chunks (no allocation 25 times a second)
        val ringCapacity = SAMPLE_RATE * 2 // last 2.0 seconds of audio for speaker voiceprint check
        val audioRing = FloatArray(ringCapacity)
        var ringWritePos = 0
        var ringFilled = 0
        var silentChunks = 0
        var readErrors = 0
        var zeroRun = 0   // consecutive reads of pure digital silence = the phone is blocking the mic (calls do this)
        var noiseFloor = 0f   // slow average of background loudness; the silence gate follows it
        // Noise robustness for the wake model: rumble filter state + a gentle level lift for quiet / distant speech.
        var hpX = 0f; var hpY = 0f
        var speechLevel = 0.25f; var agcGain = 1f
        // "Only my voice" check, shared by the direct media commands (the wake name uses its own inline copy below).
        fun ownerOk(): Boolean {
            if (!(wakeSettings.onlyOwnerVoice && wakeSettings.ownerVoiceprintCsv.isNotBlank() && ringFilled >= 3200)) return true
            val recent = FloatArray(ringFilled) { audioRing[(ringWritePos - ringFilled + it + ringCapacity) % ringCapacity] }
            val check = com.vega.assistant.voice.OwnerVoiceprintEngine.verifyOwner(
                applicationContext, recent, wakeSettings.ownerVoiceprintCsv, noisy = noiseFloor > 600f
            )
            val now = android.os.SystemClock.elapsedRealtime()
            com.vega.assistant.voice.OwnerSession.report(check.trust, check.strength, "wake")
            if (check.ok) {
                lastOwnerOkAt = now
                // Never learn from audio that may be mixed with the phone speaker (song / TV): that would pollute the profile.
                if (!musicPlayingCached() || outputIsPrivateCached()) check.embedding?.let { learnOwnerVoice(it, check.sim) }
                return true
            }
            // Trust window: right after your voice was confirmed, a very short follow-up ("next", "next") that scores just
            // under the pass mark is still accepted. Short words give a weaker voice match than a full phrase.
            return lastOwnerOkAt > 0L && now - lastOwnerOkAt < 15_000L && check.sim >= check.passMark - 0.07f
        }
        try {
            while (running && capturing && !paused) {
                val idleNow = silentChunks > (if (saverOn) 12 else 20)
                val want = if (idleNow) chunkSize * (if (saverOn) 6 else 4) else chunkSize
                val read = recorder.read(shortBuffer, 0, want)
                if (read <= 0) {
                    // Used to spin the CPU at 100% when the mic returned an error. Back off, then let the watchdog restart.
                    readErrors++
                    if (readErrors > 40) { Log.w(TAG, "Mic read keeps failing, stopping capture"); break }
                    try { Thread.sleep(25L) } catch (_: InterruptedException) { break }
                    continue
                }
                readErrors = 0
                // The system can silence a background mic while a call runs. Pure zeros for several reads during a call:
                // close and reopen with the call-friendly source (the watchdog restarts the capture).
                var anyNonZero = false
                for (i in 0 until read) if (shortBuffer[i].toInt() != 0) { anyNonZero = true; break }
                if (anyNonZero) zeroRun = 0 else zeroRun++
                if (zeroRun > 25 && runCatching { com.vega.assistant.service.CallController.hasLiveCall() }.getOrDefault(false) && !preferCommMic) {
                    preferCommMic = true
                    break
                }
                // music started: hand the Bluetooth earbuds back to it
                if (bluetoothMicOn && musicPlayingCached()) { releaseBluetoothMic(); preferBuiltInMic(recorder) }
                var peak = 0
                for (i in 0 until read) {
                    val s = shortBuffer[i].toInt()
                    val absVal = if (s < 0) -s else s
                    if (absVal > peak) peak = absVal
                    val f = s * (1.0f / 32768.0f)
                    floatBuffer[i] = f
                    audioRing[ringWritePos] = f
                    ringWritePos = (ringWritePos + 1) % ringCapacity
                    if (ringFilled < ringCapacity) ringFilled++
                }
                // Skip heavy ONNX neural decoding during extended dead silence to save CPU/battery
                // In a noisy room a fixed gate never closes and the neural decoder runs non-stop (heat + battery).
                // The gate now rises with the room noise, but real speech is far louder than the floor so it still passes.
                if (noiseFloor == 0f) noiseFloor = peak.toFloat()
                else if (peak <= noiseFloor * 2.5f + 40f) noiseFloor = (noiseFloor * 0.97f + peak * 0.03f).coerceAtMost(1500f)
                val gate = maxOf(if (saverOn) 60 else 28, (noiseFloor * 1.8f).toInt())
                if (peak < gate) {
                    silentChunks++
                    if (silentChunks > (if (saverOn) 12 else 20)) continue
                } else {
                    // Sound after a skipped silence: first feed the 0.6 s before it, so the soft start of
                    // "Hey <name>" is not lost.
                    if (silentChunks > (if (saverOn) 12 else 20)) {
                        val before = minOf(9600, ringFilled - read)
                        if (before > 0) {
                            val from = (ringWritePos - read - before + ringCapacity) % ringCapacity
                            kwsStream.acceptWaveform(FloatArray(before) { audioRing[(from + it) % ringCapacity] }, SAMPLE_RATE)
                        }
                    }
                    silentChunks = 0
                }
                // 1) high-pass (~100 Hz): fans, traffic, AC and handling rumble carry no speech but confuse the model
                var pk = 0f
                for (i in 0 until read) {
                    val x = floatBuffer[i]
                    val y = x - hpX + 0.96f * hpY
                    hpX = x; hpY = y
                    floatBuffer[i] = y
                    val a = if (y < 0f) -y else y
                    if (a > pk) pk = a
                }
                // 2) level lift: if your voice arrives quietly (far away, noisy room, phone in a bag) bring it up to a
                //    normal level, up to 5x. Loud speech is left alone, and noise-only chunks never raise the target.
                if (peak >= gate) speechLevel = speechLevel * 0.9f + pk * 0.1f
                val targetGain = (0.25f / speechLevel.coerceAtLeast(0.02f)).coerceIn(1f, 5f)
                agcGain += (targetGain - agcGain) * (if (targetGain < agcGain) 0.5f else 0.05f)
                if (agcGain > 1.02f) for (i in 0 until read) floatBuffer[i] = (floatBuffer[i] * agcGain).coerceIn(-1f, 1f)
                // floatBuffer is now larger than one chunk, so hand the model exactly the samples just read (no stale audio).
                val samples = if (read == chunkSize) { System.arraycopy(floatBuffer, 0, chunkOut, 0, chunkSize); chunkOut } else floatBuffer.copyOf(read)
                kwsStream.acceptWaveform(samples, SAMPLE_RATE)
                while (kws.isReady(kwsStream)) {
                    kws.decode(kwsStream)
                    val result = kws.getResult(kwsStream)
                    if (result.keyword.isNotBlank()) {
                        val kwLabel = result.keyword.uppercase()
                        if (kwLabel.startsWith("CMD_")) {
                            // Direct playback command, no name: only while media is playing (or just was), never during a payment.
                            kws.reset(kwsStream)
                            // Without an enrolled voice the phone cannot tell you from the song / TV, so over the phone speaker these
                            // nameless commands stay off (earbuds are fine: nothing leaks into the mic).
                            val enrolled = wakeSettings.onlyOwnerVoice && wakeSettings.ownerVoiceprintCsv.isNotBlank()
                            val live = runCatching { com.vega.assistant.service.CallController.hasLiveCall() }.getOrDefault(false)
                            val onHoldNow = runCatching { com.vega.assistant.service.CallController.ui.onHold }.getOrDefault(false)
                            val callLabel = kwLabel in CALL_LABELS || (kwLabel == "CMD_RESUME" && live && onHoldNow)
                            if (callLabel) {
                                // On loudspeaker the caller's voice reaches the mic, so then only an enrolled owner voice may trigger it.
                                val speakerOn = runCatching { com.vega.assistant.service.CallController.ui.speaker }.getOrDefault(false)
                                val disruptive = kwLabel == "CMD_END" || kwLabel == "CMD_HOLD" || kwLabel == "CMD_MERGE"
                                if (!paymentPaused && live && (enrolled || !speakerOn || !disruptive) && ownerOk()) {
                                    runDirectCallCommand(if (kwLabel == "CMD_RESUME") "CMD_UNHOLD" else kwLabel)
                                }
                                continue
                            }
                            if (!paymentPaused && mediaContextActive(kwLabel) && (enrolled || outputIsPrivateCached()) && ownerOk()) runDirectMediaCommand(kwLabel)
                            continue
                        }
                        // While music / a video is playing, the song itself can sound like the name. Then only the clearer
                        // "Hey / Hi / Ok / Hmm <name>" forms wake her, so the music is not interrupted again and again.
                        // v16: no extra gate while media plays: just "Meghana ..." now works over music and videos.
                        // (Turn on "Only my voice" so songs and videos can never wake her by accident.)
                        // v17: music or a video on the phone speaker can say the name by accident. Earbuds cannot leak into the
                        // microphone, so there the bare name still works.
                        if (speakerMusicNeedsHey && !(wakeSettings.onlyOwnerVoice && wakeSettings.ownerVoiceprintCsv.isNotBlank()) && musicPlayingCached() && !outputIsPrivateCached()) {
                            val lbl = result.keyword.uppercase()
                            if (!(lbl.contains("OK_") || lbl.contains("HEY_"))) {
                                kws.reset(kwsStream)
                                continue
                            }
                        }
                        // Biometric Voiceprint Lock: if "Only My Voice" is enabled and enrolled, verify speaker identity first
                        if (wakeSettings.onlyOwnerVoice && wakeSettings.ownerVoiceprintCsv.isNotBlank() && ringFilled >= 3200) {
                            if (!ownerOk()) {
                                Log.i(TAG, "Ignored voice (not the owner)")
                                kws.reset(kwsStream)
                                continue
                            }
                        }
                        if (wakeAlreadyHandled.compareAndSet(false, true)) {
                            val label = result.keyword.uppercase()
                            val spoken = wakeSettings.assistantName.ifBlank { "Vega" }
                            val phrase = when {
                                label.contains("OK_") -> "Ok $spoken"
                                label.contains("HEY_") -> "Hey $spoken"
                                else -> spoken
                            }
                            main.post { onWakeHeard(phrase) }
                            return
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            if (running && !paused) Log.e(TAG, "Offline wake capture failed", t)
        } finally {
            capturing = false
            cleanupCapture(recorder, kwsStream)
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeDeviceScreenIfLocked() {
        runCatching {
            val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
            if (!pm.isInteractive) {
                val wl = pm.newWakeLock(
                    android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        android.os.PowerManager.ON_AFTER_RELEASE,
                    "nexa:wake_on_phrase"
                )
                wl.acquire(4_000L)
            }
        }
    }

    /**
     * Does NOT pause the player any more (pausing it on every wake is what made "next / previous" fail and left the music
     * stopped). It only remembers that music was playing, so it is brought back when the assistant is done.
     */
    private fun pauseAnyPlayingMediaNow() {
        runCatching {
            val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
            if (am.isMusicActive) NexaMediaNotificationListener.pausedByNexa = true
        }
    }

    private fun onWakeHeard(phrase: String) {
        if (!running || paused) return
        if (PaymentGuard.blocked(this)) return   // stay silent and hands-off in payment / banking apps
        HmmCue.play()   // FIRST thing: the "hmm?" is heard the instant her name is detected
        paused = true
        pausedSince = android.os.SystemClock.elapsedRealtime()
        main.removeCallbacks(loopRunnable)
        main.removeCallbacks(resumeRunnable)
        stopCapture()
        // Hand off to the app FIRST (next main-loop tick, AudioRecord is released by the
        // capture thread's finally block); media pause / screen wake / popup run after.
        main.post {
            val handler = WakeBridge.handler
            if (handler != null) {
                handler(phrase)
            } else {
                runCatching {
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                            .putExtra("nexa_quick_cmd", phrase)
                            .putExtra("nexa_from_wake", true)
                    )
                }
            }
            wakeDeviceScreenIfLocked()
            runCatching {
                NexaOverlayService.showPopup(
                    context = this,
                    state = AssistantState.LISTENING,
                    headline = wakeSettings.ownerName.trim().let { if (it.isBlank()) "Yes" else "Yes, $it" },
                    subText = "${AppName.current} is active",
                    heard = "",
                    reply = ""
                )
            }
            pauseAnyPlayingMediaNow()
        }
        main.postDelayed(resumeRunnable, 1500L)
    }

    private fun pauseUntilIdle() {
        paused = true
        if (pausedSince == 0L) pausedSince = android.os.SystemClock.elapsedRealtime()
        idleChecks = 0
        main.removeCallbacks(loopRunnable)
        stopCapture()
        main.removeCallbacks(resumeRunnable)
        main.postDelayed(resumeRunnable, 300L)
    }

    private fun resumeIfIdle() {
        if (!running || paymentPaused) return
        if (WakeBridge.busyProvider?.invoke() == true) {
            idleChecks = 0
            main.removeCallbacks(resumeRunnable)
            main.postDelayed(resumeRunnable, 300L)
            return
        }
        if (++idleChecks < 2) {
            main.removeCallbacks(resumeRunnable)
            main.postDelayed(resumeRunnable, 300L)
            return
        }
        idleChecks = 0
        paused = false
        pausedSince = 0L
        main.removeCallbacks(loopRunnable)
        main.postDelayed(loopRunnable, 100L)
    }

    private fun scheduleResume(delayMs: Long) {
        main.removeCallbacks(loopRunnable)
        main.postDelayed(loopRunnable, delayMs)
    }

    private fun stopCapture() {
        releaseBluetoothMic()
        capturing = false
        runCatching { audioRecord?.stop() }
    }

    @Synchronized
    private fun cleanupCapture(
        recorder: AudioRecord? = audioRecord,
        kwsStream: OnlineStream? = stream
    ) {
        if (recorder != null) {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
        if (kwsStream != null) runCatching { kwsStream.release() }
        if (audioRecord === recorder) audioRecord = null
        if (stream === kwsStream) stream = null
        if (captureThread === Thread.currentThread()) captureThread = null
    }

    override fun onDestroy() {
        running = false
        paused = true
        main.removeCallbacks(loopRunnable)
        main.removeCallbacks(resumeRunnable)
        main.removeCallbacks(payTick)
        main.removeCallbacks(watchdog)
        stopCapture()
        val worker = captureThread
        runCatching { worker?.join(1000L) }
        cleanupCapture()
        runCatching { keywordSpotter?.release() }
        keywordSpotter = null
        WakeBridge.pauseCallback = null
        WakeBridge.capturingProvider = null
        ioScope.cancel()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE_PAYMENT) {
            beginPaymentPause()
            return START_STICKY
        }
        if (intent?.action == ACTION_RESUME_PAYMENT) {
            if (paymentPaused) resumeFromPayment("you tapped Resume")
            return START_STICKY
        }
        // ACTION_STOP is ignored on purpose: the name must always work. Use the wake-word switch in Settings to turn it off.
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Swiping the app away from Recents must not kill the wake word: schedule an immediate restart. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        runCatching {
            val restart = PendingIntent.getService(
                this, 7, Intent(this, VegaVoiceForegroundService::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT
            )
            val am = getSystemService(ALARM_SERVICE) as android.app.AlarmManager
            am.set(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, android.os.SystemClock.elapsedRealtime() + 1500L, restart)
        }
    }

    private fun beginPaymentPause() {
        if (paymentPaused) return
        pauseStatus = PaymentPause.begin(this)
        paymentPaused = true
        main.removeCallbacks(loopRunnable)
        main.removeCallbacks(resumeRunnable)
        stopCapture()
        updateNotification(lastMessage)
        main.removeCallbacks(payTick)
        main.postDelayed(payTick, 1500L)
    }

    private fun resumeFromPayment(reason: String) {
        main.removeCallbacks(payTick)
        PaymentPause.end(this, reason)
        paymentPaused = false
        paused = false
        updateNotification(lastMessage)
        scheduleResume(400L)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "${AppName.current} Offline Wake Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps ${AppName.current} ready for offline wake-word detection."
                setSound(null, null)
                enableVibration(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val payIntent = Intent(this, VegaVoiceForegroundService::class.java).apply {
            action = if (paymentPaused) ACTION_RESUME_PAYMENT else ACTION_PAUSE_PAYMENT
        }
        val pendingPay = PendingIntent.getService(
            this, 2, payIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (paymentPaused) "${AppName.current} is paused for payment" else "${AppName.current} is waiting for its name")
            .setContentText(if (paymentPaused) pauseStatus else message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (paymentPaused) pauseStatus else message))
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pendingOpen)
            .addAction(0, if (paymentPaused) "Resume now" else "Pause for payment", pendingPay)
            .build()
    }

    private fun updateNotification(message: String) {
        lastMessage = message
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(message))
    }
}

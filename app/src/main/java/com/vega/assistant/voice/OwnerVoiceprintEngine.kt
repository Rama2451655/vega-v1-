package com.vega.assistant.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Biometric Speaker Voiceprint Engine ("Only My Voice").
 *
 * - Enrollment: 8 full sentences. Every sentence gives up to three voice vectors (the whole sentence, its first 1.4 s = the
 *   wake phrase, and its last 1.4 s = a short command), so both the quick wake check and the long command check compare
 *   like with like.
 * - Verification: Sherpa-ONNX neural speaker embeddings (3D-Speaker CAM++) compared by cosine similarity.
 * - Continuous learning: confident matches (wake AND commands) are stored as extra samples. The enrolled samples are never
 *   removed and every learned sample must stay close to them, so the profile adapts to you but cannot drift to someone else.
 *
 * No speaker-verification system on earth is 100% accurate. A threshold always trades "lets a similar voice in" against
 * "sometimes asks the owner to repeat". This engine keeps both errors low and keeps shrinking the owner-side error as it learns.
 */
object OwnerVoiceprintEngine {

    private const val TAG = "MeghanaVoiceprint"
    private const val SAMPLE_RATE = 16_000
    private const val FRAME = 320                      // 20 ms
    private const val MIN_MODEL_BYTES = 1_000_000L
    private const val SPEAKER_MODEL_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/" +
            "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"
    private const val SPEAKER_MODEL_FILE = "campplus_en_16k.onnx"

    // enrollment segments
    private const val SEG = 22_400                     // 1.4 s
    private const val HEAD_MIN = 28_800                // 1.8 s of speech before a head segment is cut
    private const val TAIL_MIN = 41_600                // 2.6 s of speech before a tail segment is cut

    // learning
    const val LEARN_MIN_SIM = 0.60f                    // a live match must be at least this strong to be learned
    const val MAX_LEARNED = 16
    private const val ANCHOR_MIN = 0.50f               // a learned sample must stay this close to the enrolled voice
    private const val DUPLICATE_SIM = 0.95f            // near-identical to one already stored: adds nothing

    const val KIND_ENROLLED = 'E'
    const val KIND_SEGMENT = 'S'
    const val KIND_LEARNED = 'L'

    // ------------------------------------------------------------------------------------------------
    // Speaker model: bundled asset -> already on the phone -> download. A corrupt file is deleted so the next try is clean.
    // ------------------------------------------------------------------------------------------------

    @Volatile private var neuralExtractor: SpeakerEmbeddingExtractor? = null
    private val initLock = Any()
    private val extractLock = Any()   // one thread at a time inside the native extractor (wake thread and command check can overlap)

    private fun modelDir(context: Context): File = File(context.filesDir, "meghna-speaker-id").apply { mkdirs() }
    private fun modelOk(f: File): Boolean = f.exists() && f.length() > MIN_MODEL_BYTES

    private fun assetHasModel(context: Context): Boolean =
        runCatching { context.assets.list("")?.contains(SPEAKER_MODEL_FILE) == true }.getOrDefault(false)

    private fun installFromAssets(context: Context, dir: File, target: File): Boolean = runCatching {
        val part = File(dir, "$SPEAKER_MODEL_FILE.part")
        context.assets.open(SPEAKER_MODEL_FILE).use { inp -> part.outputStream().buffered().use { out -> inp.copyTo(out) } }
        target.delete()
        part.renameTo(target) && modelOk(target)
    }.getOrDefault(false)

    private fun download(dir: File, target: File) {
        runCatching {
            val conn = (URL(SPEAKER_MODEL_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            try {
                conn.connect()
                if (conn.responseCode in 200..299) {
                    val expected = conn.contentLengthLong
                    val part = File(dir, "$SPEAKER_MODEL_FILE.part")
                    conn.inputStream.use { inp -> part.outputStream().buffered().use { out -> inp.copyTo(out) } }
                    // a cut-off download must never be mistaken for the model
                    if (part.length() > MIN_MODEL_BYTES && (expected <= 0L || part.length() == expected)) {
                        target.delete()
                        part.renameTo(target)
                    } else {
                        part.delete()
                    }
                }
            } finally {
                runCatching { conn.disconnect() }
            }
        }.onFailure { Log.w(TAG, "Speaker model download failed", it) }
    }

    private fun getOrInitNeuralExtractor(context: Context, allowDownload: Boolean): SpeakerEmbeddingExtractor? {
        neuralExtractor?.let { return it }
        synchronized(initLock) {
            neuralExtractor?.let { return it }
            val dir = modelDir(context)
            val modelFile = File(dir, SPEAKER_MODEL_FILE)
            File(dir, "$SPEAKER_MODEL_FILE.part").takeIf { it.exists() }?.delete()   // half-finished earlier download
            if (!modelOk(modelFile)) {
                if (!installFromAssets(context, dir, modelFile) && allowDownload) download(dir, modelFile)
            }
            if (!modelOk(modelFile)) return null
            val built = runCatching {
                SpeakerEmbeddingExtractor(
                    config = SpeakerEmbeddingExtractorConfig(
                        model = modelFile.absolutePath,
                        numThreads = 1,
                        debug = false,
                        provider = "cpu"
                    )
                )
            }.onFailure {
                Log.w(TAG, "Speaker model could not be loaded; removing it so the next try starts clean", it)
                modelFile.delete()
            }.getOrNull()
            neuralExtractor = built
            return built
        }
    }

    /** Loads the model if it is already on the phone or bundled in the app (never downloads), so live and enrolled vectors come from the same model. */
    private fun cachedNeuralOrNull(context: Context): SpeakerEmbeddingExtractor? =
        neuralExtractor ?: getOrInitNeuralExtractor(context, allowDownload = false)

    /** True when the speaker model is on the phone or bundled in the app (so verification works offline). */
    fun modelReady(context: Context): Boolean = modelOk(File(modelDir(context), SPEAKER_MODEL_FILE)) || assetHasModel(context)

    /** Makes sure the speaker model is loaded, retrying a few times. Call before enrolling so a bad connection is reported up front. */
    suspend fun ensureModel(context: Context, attempts: Int = 3): Boolean = withContext(Dispatchers.IO) {
        for (i in 0 until attempts) {
            if (getOrInitNeuralExtractor(context, allowDownload = true) != null) return@withContext true
            kotlinx.coroutines.delay(700L * (i + 1))
        }
        false
    }

    // ------------------------------------------------------------------------------------------------
    // Recording one enrollment sentence: stops by itself when you finish talking, and says WHY a sample is not good enough.
    // ------------------------------------------------------------------------------------------------

    enum class CaptureProblem(val hint: String) {
        NO_MIC("I can't use the microphone right now. Close other apps that use it and try again."),
        TOO_QUIET("Too quiet. Say it a little louder or closer."),
        TOO_SHORT("That was too short. Say the whole sentence."),
        TOO_NOISY("Too much background noise. Move somewhere quieter."),
        CLIPPED("Too loud, the sound is distorted. Hold the phone a bit further away.")
    }

    class Capture(val pcm: FloatArray?, val problem: CaptureProblem?)

    @SuppressLint("MissingPermission")
    suspend fun recordUtterance(maxMs: Int, onLevel: ((Float) -> Unit)? = null): Capture = withContext(Dispatchers.IO) {
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return@withContext Capture(null, CaptureProblem.NO_MIC)
        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf * 2, SAMPLE_RATE)
            )
        }.getOrNull() ?: return@withContext Capture(null, CaptureProblem.NO_MIC)
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return@withContext Capture(null, CaptureProblem.NO_MIC)
        }

        val maxSamples = (SAMPLE_RATE.toLong() * maxMs / 1000).toInt()
        val pcm = FloatArray(maxSamples)
        val temp = ShortArray(FRAME)
        var collected = 0
        var noise = Float.MAX_VALUE        // quietest frame heard so far = the room's background level
        var started = false
        var voicedRun = 0
        var voicedFrames = 0
        var voicedEnergy = 0.0
        var silenceAfter = 0
        var clipped = 0
        try {
            recorder.startRecording()
            while (collected + FRAME <= maxSamples) {
                val n = recorder.read(temp, 0, FRAME)
                if (n <= 0) break
                var e = 0f
                for (i in 0 until n) {
                    val f = temp[i] / 32768f
                    pcm[collected + i] = f
                    e += f * f
                    if (abs(f) > 0.985f) clipped++
                }
                collected += n
                val rms = sqrt(e / n)
                onLevel?.invoke((rms * 9f).coerceIn(0f, 1f))
                noise = min(noise, rms)
                val gate = max(0.006f, noise * 3f)
                val voiced = rms > gate
                if (voiced) { voicedRun++; silenceAfter = 0; voicedFrames++; voicedEnergy += (rms * rms).toDouble() }
                else { voicedRun = 0; if (started) silenceAfter++ }
                if (!started && voicedRun >= 3) started = true
                // finished: enough speech, then 0.8 s of quiet
                if (started && voicedFrames >= 40 && silenceAfter >= 40) break
                // nothing was said for 3.5 s
                if (!started && collected > SAMPLE_RATE * 7 / 2) break
            }
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }

        val speechRms = if (voicedFrames > 0) sqrt(voicedEnergy / voicedFrames).toFloat() else 0f
        val voicedSec = voicedFrames * FRAME.toFloat() / SAMPLE_RATE
        val bg = max(noise, 1e-4f)
        val problem = when {
            !started || speechRms < 0.006f -> CaptureProblem.TOO_QUIET
            voicedSec < 0.7f -> CaptureProblem.TOO_SHORT
            clipped > collected * 0.005f -> CaptureProblem.CLIPPED
            speechRms / bg < 3.0f -> CaptureProblem.TOO_NOISY   // under ~10 dB above the room
            else -> null
        }
        if (problem != null) Capture(null, problem) else Capture(pcm.copyOf(collected), null)
    }

    // ------------------------------------------------------------------------------------------------
    // Embeddings
    // ------------------------------------------------------------------------------------------------

    private fun frameRms(s: FloatArray, f: Int): Float {
        var sum = 0f
        for (i in f * FRAME until (f + 1) * FRAME) sum += s[i] * s[i]
        return sqrt(sum / FRAME)
    }

    /**
     * Cuts the silence off both ends. The gate follows the room (quiet room 0.004, noisy room up to 0.015) but never rises above
     * 30% of the typical frame, so soft speech is not trimmed away.
     */
    fun trimSpeech(samples: FloatArray): FloatArray {
        val n = samples.size / FRAME
        if (n == 0) return samples
        val rms = FloatArray(n) { frameRms(samples, it) }
        val sorted = rms.sortedArray()
        val p10 = sorted[(n * 0.10f).toInt().coerceAtMost(n - 1)]
        val median = sorted[n / 2]
        val gate = (p10 * 2.5f).coerceIn(0.004f, 0.015f).coerceAtMost(max(0.004f, median * 0.3f))
        var first = -1
        var last = -1
        for (f in 0 until n) if (rms[f] > gate) { if (first < 0) first = f; last = f }
        return if (first < 0) samples else samples.copyOfRange(first * FRAME, (last + 1) * FRAME)
    }

    private fun neuralEmbed(extractor: SpeakerEmbeddingExtractor, level: FloatArray): FloatArray? = runCatching {
        synchronized(extractLock) {
            val stream = extractor.createStream()
            try {
                stream.acceptWaveform(level, SAMPLE_RATE)
                stream.inputFinished()
                if (extractor.isReady(stream)) l2Normalize(extractor.compute(stream)) else null
            } finally {
                runCatching { stream.release() }
            }
        }
    }.getOrNull()

    fun extractEmbedding(context: Context, samples: FloatArray, allowNetworkDownload: Boolean = false): FloatArray? {
        if (samples.size < 1600) return null
        val speech = trimSpeech(samples)
        if (speech.size < 1600) return null
        val peak = speech.maxOfOrNull { abs(it) } ?: 0f
        val level = if (peak > 0.001f) FloatArray(speech.size) { speech[it] * (0.9f / peak) } else speech
        val extractor = (if (allowNetworkDownload) getOrInitNeuralExtractor(context, true) else cachedNeuralOrNull(context)) ?: return null
        return neuralEmbed(extractor, level)?.takeIf { it.isNotEmpty() }
    }

    /** Voice vectors of one enrolled sentence: the whole sentence, plus (when long enough) its first and last 1.4 s. */
    class SentenceVectors(val whole: FloatArray, val segments: List<FloatArray>)

    fun embedSentence(context: Context, pcm: FloatArray): SentenceVectors? {
        val whole = extractEmbedding(context, pcm, allowNetworkDownload = true)?.takeIf { it.size > 28 } ?: return null
        val speech = trimSpeech(pcm)
        val segs = mutableListOf<FloatArray>()
        if (speech.size >= HEAD_MIN) extractEmbedding(context, speech.copyOfRange(0, SEG), true)?.let { segs.add(it) }
        if (speech.size >= TAIL_MIN) extractEmbedding(context, speech.copyOfRange(speech.size - SEG, speech.size), true)?.let { segs.add(it) }
        return SentenceVectors(whole, segs)
    }

    // ------------------------------------------------------------------------------------------------
    // Profile storage. One string, entries separated by ';'. "E:" enrolled sentence, "S:" enrolled segment, "L:" learned.
    // Entries with no prefix (older versions) are read as enrolled, so existing users keep their voice.
    // ------------------------------------------------------------------------------------------------

    class Profile(val kind: Char, val vec: FloatArray)

    private class Parsed(val key: String, val list: List<Profile>)
    @Volatile private var parsed = Parsed("", emptyList())

    fun parseProfiles(raw: String): List<Profile> {
        val p = parsed
        if (raw == p.key) return p.list
        val list = raw.split(";").mapNotNull { part ->
            val t = part.trim()
            if (t.isEmpty()) return@mapNotNull null
            val tagged = t.length > 2 && t[1] == ':'
            val kind = if (tagged && t[0] in "ESL") t[0] else KIND_ENROLLED
            val v = deserialize(if (tagged) t.substring(2) else t)
            if (v.isEmpty()) null else Profile(kind, v)
        }
        parsed = Parsed(raw, list)
        return list
    }

    fun encodeProfiles(list: List<Profile>): String = list.joinToString(";") { "${it.kind}:${serialize(it.vec)}" }

    /** Builds the stored voiceprint from the kept enrollment sentences (plus any extra confirmed-genuine vectors). */
    fun buildEnrolled(sentences: List<SentenceVectors>, extra: List<FloatArray> = emptyList()): String {
        val out = mutableListOf<Profile>()
        for (s in sentences) {
            out.add(Profile(KIND_ENROLLED, s.whole))
            for (g in s.segments) out.add(Profile(KIND_SEGMENT, g))
        }
        for (e in extra) out.add(Profile(KIND_ENROLLED, e))
        return encodeProfiles(out)
    }

    fun learnedCount(profiles: String): Int = parseProfiles(profiles).count { it.kind == KIND_LEARNED }

    /**
     * Stores a confident live match as an extra voice sample. Rejected when the voice is not close to the enrolled voice (so the
     * profile cannot drift towards someone else) or when it is a near-copy of something already stored. When full, the most
     * redundant learned sample is dropped, so the pool keeps the widest variety (near, far, tired, noisy). Enrolled samples are never dropped.
     */
    fun addLearnedProfile(profiles: String, emb: FloatArray, maxLearned: Int = MAX_LEARNED): String {
        val all = parseProfiles(profiles)
        val anchors = all.filter { it.kind != KIND_LEARNED && it.vec.size == emb.size }
        if (anchors.isEmpty()) return profiles
        val centroid = averageEmbeddings(anchors.map { it.vec }) ?: return profiles
        if (cosineSimilarity(centroid, emb) < ANCHOR_MIN) return profiles
        val learned = all.filter { it.kind == KIND_LEARNED && it.vec.size == emb.size }.toMutableList()
        if (learned.any { cosineSimilarity(it.vec, emb) >= DUPLICATE_SIM }) return profiles
        // Pool already full: only a clearly new-sounding sample is worth a write (saves storage writes and battery).
        if (learned.size >= maxLearned && learned.any { cosineSimilarity(it.vec, emb) >= 0.88f }) return profiles
        learned.add(Profile(KIND_LEARNED, emb))
        while (learned.size > maxLearned) {
            var worst = 0
            var worstAvg = -2f
            for (i in learned.indices) {
                var sum = 0f
                for (j in learned.indices) if (j != i) sum += cosineSimilarity(learned[i].vec, learned[j].vec)
                val avg = sum / (learned.size - 1)
                if (avg > worstAvg) { worstAvg = avg; worst = i }
            }
            learned.removeAt(worst)
        }
        return encodeProfiles(all.filter { it.kind != KIND_LEARNED } + learned)
    }

    // ------------------------------------------------------------------------------------------------
    // Verification
    // ------------------------------------------------------------------------------------------------

    enum class Trust { OWNER, LIKELY, OTHER }

    class OwnerCheck(val ok: Boolean, val sim: Float, val embedding: FloatArray?, val passMark: Float = 0.5f) {
        /** OWNER = confident match, LIKELY = just under the pass mark ("maybe you"), OTHER = a different voice. */
        val trust: Trust get() = when {
            ok -> Trust.OWNER
            sim >= passMark - 0.08f && embedding != null -> Trust.LIKELY
            else -> Trust.OTHER
        }
        /** 0..100, for the "match strength" bar. */
        val strength: Int get() = ((sim / (passMark + 0.30f)) * 100f).toInt().coerceIn(0, 100)
    }

    @Volatile private var adjKey = ""
    @Volatile private var adjVal = 0f

    /** Cosine similarity of each vector to the average of all the OTHER vectors. */
    fun leaveOneOutSims(vecs: List<FloatArray>): List<Float> = vecs.indices.map { i ->
        val c = averageEmbeddings(vecs.filterIndexed { j, _ -> j != i })
        if (c == null) 0f else cosineSimilarity(vecs[i], c)
    }

    /**
     * Personal tuning: a tight enrollment (whole sentences closely agree) makes the pass mark a little stricter, a loose one a little
     * more forgiving so you are never locked out. Only enrolled whole sentences count (segments of one sentence are correlated). Bounded to +-0.04.
     */
    fun personalAdjust(profiles: String): Float {
        if (profiles == adjKey) return adjVal
        var v = 0f
        runCatching {
            val vecs = parseProfiles(profiles).filter { it.kind == KIND_ENROLLED }.map { it.vec }
            if (vecs.size >= 4 && vecs.all { it.size == vecs[0].size }) {
                v = ((leaveOneOutSims(vecs).average().toFloat() - 0.62f) * 0.25f).coerceIn(-0.04f, 0.04f)
            }
        }
        adjKey = profiles; adjVal = v
        return v
    }

    private fun speechSeconds(s: FloatArray): Float = trimSpeech(s).size.toFloat() / SAMPLE_RATE

    /** Short phrases give a noisier voice vector, and a noisy room lowers the match: allow for both. */
    fun threshold(speechSec: Float, noisy: Boolean, adjust: Float = 0f): Float {
        val base = when {
            speechSec < 0.6f -> 0.40f
            speechSec < 0.9f -> 0.45f
            else -> 0.50f
        }
        return ((if (noisy) base - 0.08f else base) + adjust).coerceAtLeast(0.34f)
    }

    /**
     * Checks audio against the enrolled voice. Looks at the LAST 1.4 s first (so a song or a person talking before it does not
     * pollute the voice vector), then at the whole buffer, and passes if either matches.
     */
    fun verifyOwner(context: Context, recent: FloatArray, profiles: String, noisy: Boolean): OwnerCheck {
        if (recent.size < 3200 || profiles.isBlank()) return OwnerCheck(false, 0f, null)
        val tail = if (recent.size > 22_400) recent.copyOfRange(recent.size - 22_400, recent.size) else recent
        val adjust = personalAdjust(profiles)
        var best: OwnerCheck? = null
        for (win in listOf(tail, recent).distinct()) {
            val emb = extractEmbedding(context, win, allowNetworkDownload = false) ?: continue
            val sim = score(profiles, emb)
            val th = threshold(speechSeconds(win), noisy, adjust)
            val r = OwnerCheck(sim >= th, sim, emb, th)
            if (r.ok) return r
            if (best == null || sim > best.sim) best = r
        }
        return best ?: OwnerCheck(false, 0f, null)
    }

    fun averageEmbeddings(samples: List<FloatArray>): FloatArray? {
        val valid = samples.filter { it.isNotEmpty() }
        if (valid.isEmpty()) return null
        val dim = valid.first().size
        val compatible = valid.filter { it.size == dim }
        if (compatible.isEmpty()) return null
        val avg = FloatArray(dim)
        for (v in compatible) for (i in 0 until dim) avg[i] += v[i]
        for (i in 0 until dim) avg[i] /= compatible.size.toFloat()
        return l2Normalize(avg)
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na * nb)
        return if (denom <= 1e-9) 0f else (dot / denom).toFloat()
    }

    /** Average of the 3 closest stored samples (enrolled or learned). */
    fun score(profiles: String, live: FloatArray): Float {
        val sims = parseProfiles(profiles).filter { it.vec.size == live.size }
            .map { cosineSimilarity(it.vec, live) }
            .sortedDescending()
        return if (sims.isEmpty()) 0f else sims.take(3).average().toFloat()
    }

    fun serialize(vec: FloatArray): String =
        vec.joinToString(",") { String.format(java.util.Locale.US, "%.6f", it) }

    fun deserialize(raw: String): FloatArray {
        if (raw.isBlank()) return FloatArray(0)
        return runCatching {
            raw.split(",").mapNotNull { it.trim().toFloatOrNull() }.toFloatArray()
        }.getOrDefault(FloatArray(0))
    }

    private fun l2Normalize(v: FloatArray): FloatArray {
        var sum = 0.0
        for (x in v) sum += x * x
        val norm = sqrt(sum).toFloat()
        if (norm <= 1e-7f) return v
        return FloatArray(v.size) { i -> v[i] / norm }
    }
}

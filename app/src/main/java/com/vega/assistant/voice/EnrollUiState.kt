package com.vega.assistant.voice

/** Where the voice-enrollment popup is. IDLE = the popup is closed / showing the intro. */
enum class EnrollPhase { IDLE, PREPARING, GET_READY, LISTENING, PROCESSING, SAMPLE_OK, SAMPLE_RETRY, DONE, FAILED }

data class EnrollUi(
    val phase: EnrollPhase = EnrollPhase.IDLE,
    val step: Int = 0,
    val total: Int = 8,
    val phrase: String = "",
    val style: String = "",
    val message: String = "",
    val quality: String = "",
    /** 0..100 match strength of the final "say it once more" test (shown like a Voice Match score). */
    val testScore: Int = -1,
    /** True during the last "say it once more" check that proves the voiceprint works. */
    val isTest: Boolean = false
)

/** One place for the enrollment plan, so the popup text, the recorder and the learning code always agree. */
object EnrollPlan {
    /** 8 full sentences. Each one starts with the wake phrase, so every sentence teaches BOTH the short wake check and the long command check. */
    const val TOTAL = 8
    /** At least this many sentences must sound like the same person, or nothing is saved (so a bad enrollment can never lock you out). */
    const val MIN_KEPT = 6
    /** Seconds the popup tells the person to expect. */
    const val APPROX_SECONDS = 50

    /** %s = the assistant's name. */
    private val TEMPLATES = listOf(
        "Hey %s, what's the weather today" to "normally",
        "Ok %s, open YouTube and play some music" to "normally",
        "%s, set an alarm for seven in the morning" to "a little softly",
        "Hey %s, remind me to call mom at six" to "at your natural pace",
        "Hi %s, how long will it take to reach home" to "loudly, as if from across the room",
        "Hey %s, turn on the torch" to "quickly",
        "Ok %s, what's the time right now" to "from arm's length",
        "%s, tell me something interesting" to "normally"
    )

    fun phrase(i: Int, name: String): String = TEMPLATES[i].first.format(name)
    fun style(i: Int): String = TEMPLATES[i].second
}

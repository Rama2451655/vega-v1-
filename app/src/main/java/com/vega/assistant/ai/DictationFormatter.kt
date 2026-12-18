package com.vega.assistant.ai

/**
 * Turns what you SAY while dictating ("start typing") into properly punctuated text:
 * spoken marks ("comma", "full stop", "question mark", "new line" ...) are converted, and everything else gets
 * capital letters, commas, and a full stop / question mark / exclamation mark from the way the sentence is built.
 * Pure local code: it adds no delay to typing.
 */
object DictationFormatter {

    private val ci = RegexOption.IGNORE_CASE
    private val spoken = listOf(
        Regex("""\s*\bnew\s+paragraph\b\s*""", ci) to "\n\n",
        Regex("""\s*\bnew\s*line\b\s*""", ci) to "\n",
        Regex("""\s*\bquestion\s+mark\b\s*""", ci) to "? ",
        Regex("""\s*\bexclamation\s+(?:mark|point)\b\s*""", ci) to "! ",
        Regex("""\s*\b(?:full\s+stop|period)\b\s*""", ci) to ". ",
        Regex("""\s*\bsemi\s*colon\b\s*""", ci) to "; ",
        Regex("""\s*\bcolon\b\s*""", ci) to ": ",
        Regex("""\s*\bcomma\b\s*""", ci) to ", ",
    )

    private val rewrites = listOf(
        Regex("""\s*\bat the rate(?: of)?\b\s*""", ci) to "@",
        Regex("""\s*\bunderscore\b\s*""", ci) to "_",
        Regex("""\s*\bdot\s+(com|in|org|net|co|edu|gov|io)\b""", ci) to ".$1",
    )
    private val emojis = mapOf(
        "smiley" to "\uD83D\uDE0A", "smile" to "\uD83D\uDE0A", "laugh" to "\uD83D\uDE02", "laughing" to "\uD83D\uDE02",
        "heart" to "\u2764\uFE0F", "love" to "\u2764\uFE0F", "thumbs up" to "\uD83D\uDC4D", "crying" to "\uD83D\uDE22",
        "cry" to "\uD83D\uDE22", "fire" to "\uD83D\uDD25", "clap" to "\uD83D\uDC4F", "clapping" to "\uD83D\uDC4F",
        "wink" to "\uD83D\uDE09", "kiss" to "\uD83D\uDE18", "cool" to "\uD83D\uDE0E", "pray" to "\uD83D\uDE4F",
        "folded hands" to "\uD83D\uDE4F", "party" to "\uD83C\uDF89", "sad" to "\uD83D\uDE1E", "angry" to "\uD83D\uDE20",
        "thinking" to "\uD83E\uDD14"
    )
    private val emojiRe = Regex("""\b(""" + emojis.keys.joinToString("|") + """)\s+emoji\b""", ci)

    private val ws = Regex("""[ \t]+""")
    private val iWord = Regex("""\bi\b""")
    private val endMark = Regex("""[.?!:;,\u2026\u0964]$""")
    private val sentenceCut = Regex("""(?<=[.?!])\s+""")
    private val afterStop = Regex("""([.?!]\s+)(\p{Ll})""")
    private val skipTokens = Regex("""@|https?:|www\.|\.com\b|\.in\b|\.org\b""", ci)

    private val whWords = setOf("what", "why", "how", "when", "where", "who", "whom", "whose", "which")
    private val auxWords = setOf(
        "is", "are", "was", "were", "do", "does", "did", "can", "could", "will", "would", "should", "shall",
        "have", "has", "had", "am", "may", "might", "about", "else", "much", "many", "long", "far", "old", "often",
        "time", "day", "kind", "type", "happened", "next"
    )
    private val beVerbs = setOf("is", "are", "was", "were", "am", "isn't", "aren't", "wasn't", "weren't")
    private val modals = setOf(
        "do", "does", "did", "can", "could", "will", "would", "should", "shall", "have", "has", "had",
        "don't", "doesn't", "didn't", "can't", "couldn't", "won't", "wouldn't", "shouldn't", "may", "might"
    )
    private val subjects = setOf("you", "we", "they", "i", "he", "she", "it", "there", "anyone", "someone", "everyone", "u")
    /** Words that can start a clause: used to tell "Hello Ravi, how are you" from "Hello world". */
    private val starters = whWords + beVerbs + modals + setOf(
        "i", "we", "you", "they", "he", "she", "it", "please", "thanks", "thank", "hope", "just", "can", "could",
        "would", "will", "let", "let's", "are", "is", "good", "wishing", "wish"
    )
    private val greet = Regex("""^(hello|hi|hey|good morning|good afternoon|good evening|good night|dear)\b""", ci)
    private val tagEndings = listOf(" right", " isn't it", " aren't you", " don't you", " won't you", " can you", " will you", " okay", " ok", " na")
    private val exclaimStarts = listOf(
        "wow", "yay", "hurray", "awesome", "amazing", "congratulations", "congrats", "happy birthday", "well done",
        "good luck", "all the best", "great job", "thank you so much", "thanks a lot", "happy new year", "good job"
    )
    private val otherQuestionWords = listOf(
        // Hinglish
        "kya ", "kaise ", "kyun ", "kyu ", "kahan ", "kab ", "kaun ", "kitna ", "kitne ", "kitni ",
        // Hindi
        "क्या", "कैसे", "क्यों", "कहाँ", "कहां", "कब", "कौन", "कितना", "कितने", "कितनी",
        // Telugu
        "ఏమి", "ఏంటి", "ఎందుకు", "ఎలా", "ఎక్కడ", "ఎప్పుడు", "ఎవరు", "ఎంత", "ఏది", "ఎన్ని"
    )

    /** [autoPunctuation] false = only spoken marks are converted (the "punctuation off" mode). */
    fun format(raw: String, languageTag: String, autoPunctuation: Boolean = true): String {
        var t = raw.trim()
        if (t.isEmpty()) return t
        for ((re, rep) in rewrites) t = re.replace(t, rep)
        t = emojiRe.replace(t) { " " + (emojis[it.groupValues[1].lowercase()] ?: "") + " " }
        for ((re, rep) in spoken) t = re.replace(t, rep)
        val english = languageTag.lowercase().startsWith("en") || languageTag.isBlank()

        val lines = t.split("\n")
        val out = lines.map { line ->
            val l = line.trim().replace(ws, " ")
            if (l.isEmpty()) "" else formatLine(l, english, autoPunctuation)
        }
        return out.joinToString("\n").trim('\n', ' ').let { if (raw.trimEnd().endsWith("new line", true) || raw.trimEnd().endsWith("newline", true)) "$it\n" else it }
    }

    private fun formatLine(line: String, english: Boolean, auto: Boolean): String {
        var t = line
        if (english) t = iWord.replace(t, "I")
        if (skipTokens.containsMatchIn(t)) {   // e-mail addresses / links: leave them exactly as spoken
            return if (skipTokens.containsMatchIn(t.substringBefore(' '))) t else capitalizeFirst(t)
        }
        if (auto) {
            if (english) t = greetingPass(t)
            val alreadyMarked = t.any { it == ',' || it == '.' || it == '?' || it == '!' }
            if (english && !alreadyMarked) t = addCommas(t)
            if (!endMark.containsMatchIn(t)) t += endingFor(t, english)
        }
        t = afterStop.replace(t) { it.groupValues[1] + it.groupValues[2].uppercase() }
        return capitalizeFirst(t)
    }

    private fun endingFor(text: String, english: Boolean): String {
        val last = text.split(sentenceCut).last().trim()
        val lower = last.lowercase()
        val clause = lower.substringAfterLast(',').trim().let { if (it.split(" ").size >= 2) it else lower }
        if (exclaimStarts.any { lower.startsWith(it) }) return "!"
        return if (isQuestion(clause, english) || isQuestion(lower, english)) "?" else "."
    }

    private fun isQuestion(s: String, english: Boolean): Boolean {
        if (otherQuestionWords.any { s.contains(it) || (s + " ").startsWith(it) }) return true
        if (!english) return false
        val w = s.split(" ").filter { it.isNotEmpty() }
        if (w.isEmpty()) return false
        val first = w[0]
        val second = w.getOrNull(1).orEmpty()
        if (tagEndings.any { (" $s").endsWith(it) }) return true
        return when {
            first in beVerbs -> w.size >= 2
            first in modals -> second in subjects
            first == "why" -> true
            first in whWords -> second in auxWords || w.size <= 4
            else -> false
        }
    }

    /** "hello ravi how are you" -> "Hello ravi, how are you" ; "hello how are you" -> "Hello, how are you". */
    private fun greetingPass(t: String): String {
        val m = greet.find(t) ?: return t
        val rest = t.substring(m.range.last + 1).trim()
        if (rest.isEmpty() || rest.startsWith(",")) return t
        val w = rest.split(" ")
        fun starter(x: String) = x.lowercase().trim(',') in starters
        return when {
            starter(w[0]) -> "${m.value}, $rest"
            w.size >= 3 && starter(w[1]) -> "${m.value} ${w[0].replaceFirstChar { it.uppercaseChar() }}, ${w.drop(1).joinToString(" ")}"
            else -> t
        }
    }

    private val lead = Regex(
        """^(yes|no|okay|ok|well|sure|thanks|sorry)\s+(?!for\b|to\b|about\b)(?=\S+\s+\S+)""",
        ci
    )
    private val midConj = Regex("""(?<=\S) (but|however|although|though|otherwise|whereas)\b""", ci)

    private fun addCommas(s: String): String {
        var t = lead.replace(s) { it.groupValues[1] + ", " }
        // comma before a contrast word, only when a few words come before it
        t = midConj.replace(t) { m ->
            val before = t.substring(0, m.range.first).trim()
            if (before.split(" ").size >= 3 && !before.endsWith(",")) ", " + m.groupValues[1] else m.value
        }
        return t
    }

    private fun capitalizeFirst(s: String): String {
        val i = s.indexOfFirst { it.isLetter() }
        if (i < 0) return s
        return s.substring(0, i) + s[i].uppercaseChar() + s.substring(i + 1)
    }
}

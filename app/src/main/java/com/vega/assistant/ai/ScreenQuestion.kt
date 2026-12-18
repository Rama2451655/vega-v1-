package com.vega.assistant.ai

/**
 * v15.5 "Ask about my screen" (Gemini style). Pure parser: turns a spoken request into the instruction that is
 * sent to Gemini together with the visible text of the current screen (read through Accessibility).
 * The screen text leaves the phone ONLY when the user asks one of these questions.
 */
object ScreenQuestionParser {

    private val langs = Regex("""\b(english|telugu|hindi|tamil|kannada|malayalam|marathi|bengali|gujarati|urdu|punjabi|spanish|french|german)\b""")

    fun parse(raw: String): String? {
        val l = raw.lowercase().trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")
            .replace(Regex("""^(?:hey |ok |okay )?(?:meghana|meghna|megha|magna|megna|maghna|meghan|rakshika|rakshi|rakhi|raakshi|rakshee|raksi|rakshy|rakshie)[, ]+"""), "")
        val screenWord = """(?:screen|page|this app|this one)"""

        // translate
        Regex("""^translate (?:this|the|my) $screenWord(?: (?:to|into) ([a-z]+))?$""").find(l)?.let {
            val lang = it.groupValues[1].ifBlank { "English" }.replaceFirstChar(Char::uppercase)
            return "Translate the main text on this screen into $lang. Give only the translation, briefly."
        }
        Regex("""^translate this (?:to|into) ([a-z]+)$""").find(l)?.let {
            return "Translate the main text on this screen into ${it.groupValues[1].replaceFirstChar(Char::uppercase)}. Give only the translation, briefly."
        }
        // read aloud
        if (Regex("""^(?:please )?read (?:out )?(?:this|the|my) $screenWord(?: (?:out )?(?:to me|aloud|loud))?$""").matches(l) ||
            l in setOf("read this out", "read this to me", "read it out"))
            return "Read out the main text on this screen in a clear natural way. Skip menus and buttons."
        // summarize / explain / describe
        if (Regex("""^(?:please )?(?:summari[sz]e|sum up|brief me on) (?:this|the|my)?\s*$screenWord?$""").matches(l) ||
            Regex("""^(?:what(?:'s| is| are) (?:on|in) (?:this|the|my) $screenWord|what am i (?:looking at|seeing)|what is this $screenWord|what does this $screenWord (?:say|show|mean)|what(?:'s| is) this)$""").matches(l) ||
            l in setOf("summarize this", "summarise this", "tl;dr", "tldr"))
            return "Briefly tell the user what is on this screen: the app or page, and the key points, in 2 or 3 short sentences."
        if (Regex("""^(?:please )?(?:explain|describe) (?:this|the|my)\s*$screenWord?$""").matches(l) || l == "explain this")
            return "Explain what is on this screen simply, in 2 or 3 short sentences."
        // free question about the screen
        Regex("""^(?:(?:on|in|from|using|look at|check) (?:this|the|my) $screenWord[, ]+|look at (?:this|the|my) $screenWord (?:and|then) )(.{4,})$""").find(l)?.let {
            return "Using the screen text, answer: ${it.groupValues[1].trim()}"
        }
        Regex("""^(.{4,}?) (?:on|in|from) (?:this|the|my) $screenWord$""").find(l)?.let {
            val q = it.groupValues[1].trim()
            if (Regex("""^(?:what|who|when|where|which|how|is|are|does|do|can|find|tell me|show me|give me|list)\b""").containsMatchIn(q))
                return "Using the screen text, answer: $q"
        }
        return null
    }
}

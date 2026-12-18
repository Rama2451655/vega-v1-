package com.vega.assistant.ai

/**
 * Voice commands that open the "Draw, circle and ask anything" screen overlay.
 * parse() returns null when the text is not such a command, otherwise the question that was spoken after the trigger
 * ("" when there was none), e.g. "circle this and tell me what it is" -> "tell me what it is".
 */
object DrawAskCommand {
    private val trigger = Regex(
        """^(?:please\s+)?(?:""" +
            """circle\s+to\s+search|circle\s+(?:this|that|it)|search\s+by\s+circling|""" +
            """draw\s+(?:on|over)\s+(?:the\s+|my\s+|this\s+)?screen|draw\s+on\s+(?:this|it)|""" +
            """(?:mark|highlight|annotate)\s+(?:the\s+|my\s+|this\s+)?screen|""" +
            """(?:open\s+)?ask\s+anything|ask\s+about\s+(?:this\s+screen|the\s+screen|this)""" +
            """)(?:[\s,]+(?:and\s+|then\s+)?(.+))?$"""
    )

    fun parse(raw: String): String? {
        val t = raw.lowercase().replace(Regex("""[.!?]+"""), " ").replace(Regex("""\s+"""), " ").trim()
        val m = trigger.matchEntire(t) ?: return null
        return m.groupValues[1].trim()
    }
}

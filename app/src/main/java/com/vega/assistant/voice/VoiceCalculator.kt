package com.vega.assistant.voice

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.*

/** Calculates spoken or typed maths. Returns null when the text is not a calculation. */
object VoiceCalculator {
    private val words = listOf(
        "square root of" to "√", "square root" to "√", "multiplied by" to "*", "multiply by" to "*",
        "divided by" to "/", "to the power of" to "^", "to the power" to "^", "power" to "^",
        "open bracket" to "(", "close bracket" to ")", "percentage" to "%", "percent of" to "%*", "percent" to "%",
        "squared" to "^2", "cubed" to "^3", "plus" to "+", "minus" to "-", "times" to "*", "into" to "*",
        "over" to "/", "modulo" to "m", "mod" to "m", "point" to ".", "pi" to "3.14159265358979",
        "sin" to "S", "cos" to "C", "tan" to "T", "log" to "L"
    )

    fun reply(text: String): String? {
        var e = text.lowercase().trim().removeSuffix("?").removeSuffix("=")
            .replace(Regex("""^(calculate|what is|what's|how much is)\s+"""), "")
            .replace(Regex("""(?<=\d),(?=\d)"""), "")
        for ((word, unit) in listOf("thousand" to "1000", "lakhs?" to "100000", "crores?" to "10000000"))
            e = e.replace(Regex("""(\d+(?:\.\d+)?)\s*$word\b"""), "($1*$unit)")
        for ((word, symbol) in words) e = e.replace(Regex("""(?<![a-z])$word(?![a-z])"""), symbol)
        e = e.replace(Regex("""(?<=[\d)])\s*[x×]\s*(?=[\d(√])"""), "*").replace("×", "*").replace("÷", "/")
            .replace("−", "-").replace(Regex("""\s*\.\s*(?=\d)"""), ".").replace(" ", "")
        // Anything left over, or no operator at all, means this is not a sum.
        if (!e.matches(Regex("""[0-9.+\-*/^%()√mSCTL]+""")) || !e.any { it in "+-*/^%√mSCTL" }) return null
        val value = runCatching { Parser(e).run() }.getOrNull() ?: return null
        if (value.isNaN() || value.isInfinite()) return "That cannot be calculated."
        return "Answer: " + BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    private class Parser(private val s: String) {
        private var i = 0
        private var percent = false
        private fun eat(c: Char): Boolean = (i < s.length && s[i] == c).also { if (it) i++ }

        fun run(): Double = sum().also { require(i == s.length) }

        private fun sum(): Double {
            var v = product()
            while (true) {
                val sign = if (eat('+')) 1 else if (eat('-')) -1 else return v
                val next = product()
                // "200 + 10%" means add 10 percent of 200
                v += sign * (if (percent) v * next else next)
                percent = false
            }
        }

        private fun product(): Double {
            var v = signed()
            while (true) {
                if (eat('*')) { v *= signed(); percent = false }
                else if (eat('/')) { v /= signed(); percent = false }
                else if (eat('m')) { v %= signed(); percent = false }
                else return v
            }
        }

        private fun signed(): Double {
            if (eat('-')) return -signed()
            var v = primary()
            percent = eat('%')
            if (percent) v /= 100
            if (eat('^')) v = v.pow(signed())
            return v
        }

        private fun primary(): Double {
            if (eat('(')) return sum().also { require(eat(')')); percent = false }
            if (eat('√')) return sqrt(signed())
            if (eat('S')) return sin(Math.toRadians(signed()))
            if (eat('C')) return cos(Math.toRadians(signed()))
            if (eat('T')) return tan(Math.toRadians(signed()))
            if (eat('L')) return log10(signed())
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return s.substring(start, i).toDouble()
        }
    }
}

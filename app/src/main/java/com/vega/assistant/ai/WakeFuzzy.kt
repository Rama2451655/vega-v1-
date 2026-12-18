package com.vega.assistant.ai

/**
 * Forgiving wake-name matching for mispronounced / misheard / misspelled names.
 * Speech recognizers return things like "meghna", "megha", "magna", "meghana", "meg na".
 * Instead of listing every spelling we compare a consonant "skeleton" of the word, so any vowel change,
 * silent h, k/g/c swap, doubled letter, dropped last syllable or split into two words still matches.
 */
object WakeFuzzy {

    /** Words that may come in front of the name ("hey meghna", "hay megha", "hi magna", "okay meghana", "hmm meghna"). */
    private val PREFIXES = setOf(
        "hey", "hay", "hai", "hi", "he", "ok", "okay", "hello", "hmm", "hm", "a", "o", "oh", "yo", "ey", "eh", "aye"
    )

    /** Spellings that are always accepted for the default name, whatever the skeleton rules say. */
    private val EXTRA_MEGHANA = setOf(
        "meghana", "meghna", "megha", "magna", "megna", "maghna", "meghan", "meghnaa", "meghanaa", "megana",
        "meghanna", "maghana", "meghaana", "meghani", "meghnaah", "meghna", "meghnaa", "magana", "meganaa",
        "meghanah", "megan", "meghnah", "meghaa", "maegna", "maygna", "mehna", "meghena", "meghona"
    )

    /** Old default spellings, still accepted if somebody keeps the old name. */
    private val EXTRA_RAKSHI = setOf(
        "rakshika", "rakshi", "rakhi", "raakshi", "rakshee", "raksi", "rakshy", "rakshie", "rakhee", "raakhi", "raksha",
        "rakshii", "rakshe", "raki", "rackshi", "ruksi", "rukshi"
    )

    /** Spellings a speech recognizer may return for "Vega" (never "vegas": that is a city). */
    private val EXTRA_VEGA = setOf(
        "vega", "vegaa", "veega", "vaega", "vegha", "vaga", "vaaga", "veiga", "vegah", "vagha", "wega", "veaga", "vigga"
    )

    fun skeleton(word: String): String {
        var s = word.lowercase().filter { it.isLetter() }
        s = s.replace("gh", "g").replace("kh", "k").replace("ph", "f")
            .replace("ck", "k").replace("q", "k").replace("c", "k").replace("x", "ks")
        s = s.replace("h", "")
        s = s.filter { it !in "aeiouwy" }
        val sb = StringBuilder()
        for (ch in s) {
            val c = if (ch == 'k') 'g' else ch          // k/g are easily swapped
            if (sb.isEmpty() || sb.last() != c) sb.append(c)
        }
        return sb.toString()
    }

    private fun explicitSet(assistantName: String): Set<String> {
        val sk = skeleton(assistantName.ifBlank { "meghana" })
        return when (sk) {
            "mgn" -> EXTRA_MEGHANA
            "rgs" -> EXTRA_RAKSHI
            "vg" -> EXTRA_VEGA
            else -> emptySet()
        }
    }

    fun looksLikeName(candidate: String, assistantName: String): Boolean {
        val c = candidate.lowercase().filter { it.isLetter() }
        if (c.length < 4) return false
        if (c in explicitSet(assistantName)) return true
        if (c in WakeNameVariants.matchSet(assistantName.ifBlank { "meghana" })) return true   // every generated + learned spelling
        val name = assistantName.ifBlank { "meghana" }
        val target = skeleton(name)
        if (target.length < 2) return false
        val firstLetter = name.lowercase().firstOrNull { it.isLetter() } ?: 'm'
        if (c.first() != firstLetter) return false
        val sk = skeleton(c)
        if (sk == target && target.length >= 3) return true
        // Dropped last syllable ("megha" for "meghana"): only for longer words, so "mega" / "mag" never wake her.
        if (c.length >= 5 && sk.length >= 2 && sk.length < target.length && target.startsWith(sk)) return true
        return false
    }

    /**
     * Returns the command text after a fuzzy-matched wake name (\"\" = name only), or null if the
     * utterance doesn't start with something that sounds like the name.
     */
    fun matchLeadingName(cleanedUtterance: String, assistantName: String): String? {
        val words = cleanedUtterance.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        var i = 0
        // up to two filler words ("hmm hey meghna")
        while (i < 2 && i < words.size - 1 && words[i].lowercase().filter { it.isLetter() } in PREFIXES) i++
        // 1 word ("meghna") or 2 words ("meg na")
        for (n in 1..2) {
            if (i + n > words.size) break
            val joined = words.subList(i, i + n).joinToString("")
            if (looksLikeName(joined, assistantName)) {
                return words.drop(i + n).joinToString(" ").trim(',', '.', '!', '?', ':', ' ')
            }
        }
        return null
    }
}

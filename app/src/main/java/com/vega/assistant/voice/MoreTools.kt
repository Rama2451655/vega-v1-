package com.vega.assistant.voice

import android.content.Context
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/** More offline tools: teaching, savings, home and vehicle. Returns null when not matched. */
object MoreTools {
    private const val DAYS = "monday|tuesday|wednesday|thursday|friday|saturday|sunday"
    private const val NUM = """(\d+(?:\.\d+)?)"""

    fun handle(c: Context, raw: String): String? {
        val t = raw.trim().lowercase().trimEnd('.', '!', '?')
        val p = c.getSharedPreferences("more", 0)
        val today = LocalDate.now()
        fun read(k: String) = p.getString(k, "").orEmpty().lines().filter { it.isNotBlank() }
        fun write(k: String, v: List<String>) = p.edit().putString(k, v.takeLast(200).joinToString("\n")).apply()
        fun find(pattern: String) = Regex(pattern).matchEntire(t)?.groupValues
        fun f(x: Double) = "%.2f".format(Locale.US, x).removeSuffix(".00")
        fun list(v: List<String>) = v.joinToString("\n").ifBlank { "Nothing saved yet." }

        // Teaching
        find("""add class ($DAYS) (.+)""")?.let {
            write("class_${it[1]}", read("class_${it[1]}") + it[2]); return "Class added for ${it[1]}."
        }
        find("""(?:my )?(?:classes (today|tomorrow)|(today|tomorrow)'?s classes)""")?.let {
            val d = if ("tomorrow" in t) today.plusDays(1) else today
            return list(read("class_${d.dayOfWeek.name.lowercase()}"))
        }
        find("""clear classes (?:on )?($DAYS)""")?.let { write("class_${it[1]}", emptyList()); return "Cleared ${it[1]}." }
        find("""add student (.+) to (.+)""")?.let {
            write("students_${it[2]}", (read("students_${it[2]}") + it[1]).distinct()); return "Added ${it[1]} to ${it[2]}."
        }
        find("""pick (?:a )?student from (.+)""")?.let {
            return read("students_${it[1]}").randomOrNull() ?: "No students in ${it[1]}."
        }
        find("""make (\d{1,2}) teams from (.+)""")?.let {
            val names = read("students_${it[2]}").shuffled()
            val n = it[1].toInt()
            if (n < 1 || names.size < n) return "Not enough students."
            return (0 until n).joinToString("\n") { i ->
                "Team ${i + 1}: " + names.filterIndexed { j, _ -> j % n == i }.joinToString()
            }
        }
        find("""add doubt (.+)""")?.let { write("doubts", read("doubts") + it[1]); return "Doubt saved." }
        if (t == "pending doubts") return list(read("doubts"))
        if (t == "clear doubts") { write("doubts", emptyList()); return "Doubts cleared." }
        find("""$NUM marks out of $NUM""")?.let {
            val total = it[2].toDouble()
            return if (total > 0) "${f(it[1].toDouble() * 100 / total)} percent." else "Total must be more than zero."
        }

        // Diary and lending
        find("""(?:dear diary|diary) (.+)""")?.let { write("diary", read("diary") + "$today: ${it[1]}"); return "Written in your diary." }
        if (t == "read my diary") return list(read("diary").takeLast(5))
        find("""i lent (?:my )?(.+) to (.+)""")?.let { write("lent", read("lent") + "${it[1]} - ${it[2]}, $today"); return "I will remember that." }
        find("""got back (?:my )?(.+)""")?.let { m ->
            val left = read("lent").filterNot { it.startsWith("${m[1]} - ") }
            if (left.size < read("lent").size) { write("lent", left); return "Marked as returned." }
        }
        if (t == "what did i lend") return list(read("lent"))

        // Savings and money
        find("""set savings goal (\d+)""")?.let { m ->
            m[1].toLongOrNull()?.let { p.edit().putLong("goal", it).putLong("saved", 0).apply(); return "Savings goal set to $it." }
        }
        find("""i saved (\d+)(?: rupees)?""")?.let { m ->
            m[1].toLongOrNull()?.let { p.edit().putLong("saved", p.getLong("saved", 0) + it).apply(); return "Added $it to savings." }
        }
        if (t == "savings progress") {
            val goal = p.getLong("goal", 0)
            val saved = p.getLong("saved", 0)
            return if (goal == 0L) "No savings goal yet." else "$saved of $goal saved, ${saved * 100 / goal} percent."
        }
        if (t == "expense breakdown") {
            val rows = c.getSharedPreferences("extra_commands", 0).getString("expense", "").orEmpty().lines()
                .filter { it.startsWith(today.toString().take(7)) }.map { it.split("|", limit = 3) }.filter { it.size == 3 }
            return list(rows.groupBy { it[2].lowercase() }
                .mapValues { e -> e.value.sumOf { it[1].toDoubleOrNull() ?: 0.0 } }
                .entries.sortedByDescending { it.value }.map { "${it.key}: ${f(it.value)}" })
        }
        find("""sip (\d+) at $NUM ?(?:%|percent) for (\d{1,2}) years""")?.let {
            val monthly = it[1].toDouble(); val r = it[2].toDouble() / 1200; val n = it[3].toInt() * 12
            val total = if (r == 0.0) monthly * n else monthly * (Math.pow(1 + r, n.toDouble()) - 1) / r * (1 + r)
            return "Invested ${f(monthly * n)}, estimated value ${"%.0f".format(Locale.US, total)}. Returns are not guaranteed."
        }

        // Home and vehicle
        find("""mileage $NUM km $NUM lit(?:re|er)s?""")?.let {
            val litres = it[2].toDouble()
            return if (litres > 0) "${f(it[1].toDouble() / litres)} km per litre." else "Litres must be more than zero."
        }
        find("""trip cost $NUM km mileage $NUM price $NUM""")?.let {
            val mileage = it[2].toDouble()
            return if (mileage > 0) "Fuel will cost about ${f(it[1].toDouble() / mileage * it[3].toDouble())} rupees."
            else "Mileage must be more than zero."
        }
        find("""electricity $NUM units at $NUM""")?.let {
            return "About ${f(it[1].toDouble() * it[2].toDouble())} rupees, before fixed charges and taxes."
        }
        find("""(?!remind)(.+) expires on (\d{1,2}(?:st|nd|rd|th)? [a-z]+) (\d{4})""")?.let {
            val day = DailyTools.date(it[2]) ?: return null
            val name = it[1].removePrefix("my ")
            write("expiry", read("expiry").filterNot { r -> r.endsWith("|$name") } + "${day.atYear(it[3].toInt())}|$name")
            return "Saved expiry for $name."
        }
        if (t == "what is expiring") return list(read("expiry").sorted().map {
            val (date, name) = it.split("|", limit = 2)
            val left = ChronoUnit.DAYS.between(today, LocalDate.parse(date))
            "$name: " + if (left < 0) "expired" else "$left days left"
        })

        // Quick picks
        find("""choose between (.+) (?:and|or) (.+)""")?.let { return "I pick ${listOf(it[1], it[2]).random()}." }
        find("""random number (?:from |between )?(\d{1,9}) (?:to|and) (\d{1,9})""")?.let {
            val a = it[1].toInt(); val b = it[2].toInt()
            return "${(minOf(a, b)..maxOf(a, b)).random()}"
        }
        return null
    }
}

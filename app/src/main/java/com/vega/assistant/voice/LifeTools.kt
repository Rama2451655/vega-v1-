package com.vega.assistant.voice

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import java.time.LocalDate
import java.time.Period
import java.util.Locale

/** Offline daily-life tools. Returns null when the sentence is not one of them. */
object LifeTools {
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private val habitEdit = rx("""^(add|remove) habit (.+)$""")
    private val done = rx("""^(?:done|completed|i did|i took|took) (?:my )?(.+)$""")
    private val medicine = rx("""^(add|remove) medicine (.+)$""")
    private val owes = rx("""^(.+?) owes me (\d+)(?: rupees)?$""")
    private val iOwe = rx("""^i owe (.+?) (\d+)(?: rupees)?$""")
    private val settle = rx("""^settle (?:up )?(?:with )?(.+)$""")
    private val budget = rx("""^set (?:monthly )?budget (?:to )?(\d+)(?: rupees)?$""")
    private val attend = rx("""^batch (.+?) present (\d+) (?:of|out of) (\d+)$""")
    private val focus = rx("""^(?:start )?focus(?: session| timer)?(?: (?:for )?(\d{1,3}) (?:minutes?|mins?))?$""")
    private val bmi = rx("""^bmi (\d+(?:\.\d+)?) ?(?:kg|kilos) (\d+(?:\.\d+)?) ?cm$""")
    private val age = rx("""^(?:my )?age (?:for|if born on) (.+?) (\d{4})$""")

    fun handle(c: Context, raw: String): String? {
        val t = raw.trim().lowercase().trimEnd('.', '!', '?')
        val p = c.getSharedPreferences("life", 0)
        val today = LocalDate.now()
        fun set(k: String) = p.getStringSet(k, emptySet()).orEmpty().toSet()
        fun save(k: String, v: Set<String>) = p.edit().putStringSet(k, v).apply()
        fun doneOn(name: String, d: LocalDate) = name in set("done_$d")
        fun streak(name: String): Int {
            var d = if (doneOn(name, today)) today else today.minusDays(1)
            var n = 0
            while (doneOn(name, d)) { n++; d = d.minusDays(1) }
            return n
        }
        fun habits() = set("habits").sorted().joinToString("\n") {
            "$it: ${if (doneOn(it, today)) "done" else "pending"}, ${streak(it)} day streak"
        }.ifBlank { "No habits yet. Say: add habit exercise." }
        fun medicines() = set("meds").sorted().joinToString("\n") {
            "$it: ${if (doneOn(it, today)) "taken" else "not taken"}"
        }.ifBlank { "No medicines added." }
        fun dues() = p.all.filterKeys { it.startsWith("due:") }.entries.joinToString("\n") {
            val v = it.value as Long
            val who = it.key.removePrefix("due:")
            if (v > 0) "$who owes you $v" else "You owe $who ${-v}"
        }.ifBlank { "No pending money." }
        fun budgetLeft(): String {
            val limit = p.getLong("budget", 0)
            if (limit == 0L) return "No budget set. Say: set budget 20000."
            val spent = c.getSharedPreferences("extra_commands", 0).getString("expense", "").orEmpty().lines()
                .filter { it.startsWith(today.toString().take(7)) }
                .sumOf { it.split("|").getOrNull(1)?.toDoubleOrNull() ?: 0.0 }
            val left = limit - spent
            if (left < 0) return "Over budget by ${(-left).toLong()} rupees."
            val days = today.lengthOfMonth() - today.dayOfMonth + 1
            return "${left.toLong()} rupees left, about ${(left / days).toLong()} a day."
        }

        habitEdit.find(t)?.let {
            val (act, name) = it.destructured
            save("habits", if (act == "add") set("habits") + name else set("habits") - name)
            return if (act == "add") "Habit added: $name." else "Habit removed."
        }
        medicine.find(t)?.let {
            val (act, name) = it.destructured
            save("meds", if (act == "add") set("meds") + name else set("meds") - name)
            return if (act == "add") "Medicine added: $name." else "Medicine removed."
        }
        done.find(t)?.let {
            val name = it.groupValues[1]
            // Unknown names fall through to the other commands.
            if (name in set("habits") || name in set("meds")) {
                save("done_$today", set("done_$today") + name)
                return "Marked $name for today."
            }
        }
        if (t == "my habits") return habits()
        if (t == "my medicines" || t == "medicine status") return medicines()
        fun money(who: String, amount: Long): String {
            val v = p.getLong("due:$who", 0) + amount
            if (v == 0L) p.edit().remove("due:$who").apply() else p.edit().putLong("due:$who", v).apply()
            return "Noted. " + if (v > 0) "$who owes you $v." else if (v < 0) "You owe $who ${-v}." else "All clear with $who."
        }
        owes.find(t)?.let { m -> m.groupValues[2].toLongOrNull()?.let { return money(m.groupValues[1], it) } }
        iOwe.find(t)?.let { m -> m.groupValues[2].toLongOrNull()?.let { return money(m.groupValues[1], -it) } }
        settle.find(t)?.let {
            val who = it.groupValues[1]
            if (p.contains("due:$who")) { p.edit().remove("due:$who").apply(); return "Settled with $who." }
        }
        if (t == "who owes me" || t == "my dues") return dues()
        budget.find(t)?.let { m ->
            m.groupValues[1].toLongOrNull()?.let { p.edit().putLong("budget", it).apply(); return "Monthly budget set to $it rupees." }
        }
        if (t == "budget left" || t == "check budget") return budgetLeft()
        attend.find(t)?.let {
            val (batch, present, total) = it.destructured
            val pr = present.toIntOrNull(); val all = total.toIntOrNull()
            if (pr == null || all == null || all == 0 || pr > all) return "Please check those numbers."
            save("attendance", set("attendance").filterNot { r -> r.startsWith("$today|$batch|") }.toSet() + "$today|$batch|$present/$total")
            return "Attendance saved for $batch."
        }
        if (t == "attendance report" || t == "share attendance report") {
            val text = set("attendance").sortedDescending().take(30)
                .joinToString("\n") { it.replace("|", "  ") }.ifBlank { "No attendance saved." }
            if (t.startsWith("share")) runCatching {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                c.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return text
        }
        focus.find(t)?.let {
            val min = it.groupValues[1].toIntOrNull() ?: 25
            if (min == 0) return "Choose at least one minute."
            val timer = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, min * 60)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Focus").putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return if (runCatching { c.startActivity(timer) }.isSuccess) "Focus for $min minutes. Timer started."
            else "I could not start the timer."
        }
        bmi.find(t)?.let {
            val (kg, cm) = it.destructured
            val m = cm.toDouble() / 100
            if (m <= 0) return "Please check the height."
            return "BMI is ${"%.1f".format(Locale.US, kg.toDouble() / (m * m))}."
        }
        age.find(t)?.let {
            val day = DailyTools.date(it.groupValues[1]) ?: return null
            val a = Period.between(day.atYear(it.groupValues[2].toInt()), today)
            return if (a.isNegative) "That date is in the future." else "${a.years} years, ${a.months} months, ${a.days} days."
        }
        if (t == "my day summary") return "Habits:\n${habits()}\nMedicines:\n${medicines()}\nMoney:\n${dues()}\nBudget: ${budgetLeft()}"
        return null
    }
}

package com.vega.assistant.voice

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.StatFs
import android.os.SystemClock
import java.time.LocalDate
import java.time.MonthDay
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoUnit
import java.security.SecureRandom

/** Offline everyday tools. Returns null when the sentence is not one of them. */
object DailyTools {
    private val birthday = Regex("""^(.+?)(?:'s)? birthday is (?:on )?(.+)$""")
    private val bill = Regex("""^(?:my )?(.+?) (?:bill )?is due on (?:the )?(\d{1,2})(?:st|nd|rd|th)?$""")
    private val paid = Regex("""^i (?:have )?paid (?:the |my )?(.+?)(?: bill)?$""")
    private val password = Regex("""^(?:generate|create|make) (?:a )?(?:strong )?password$""")

    fun date(text: String): MonthDay? {
        val clean = text.replace(Regex("""(\d)(st|nd|rd|th)\b"""), "$1").replace(" of ", " ").trim()
        return listOf("d MMMM", "MMMM d", "d MMM", "MMM d").firstNotNullOfOrNull { f ->
            runCatching {
                MonthDay.parse(clean, DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(f).toFormatter(java.util.Locale.ENGLISH))
            }.getOrNull()
        }
    }

    fun handle(c: Context, raw: String): String? {
        val t = raw.trim().lowercase().trimEnd('.', '!', '?')
        val p = c.getSharedPreferences("daily", 0)
        val today = LocalDate.now()

        if (t == "i drank water" || t == "drank water" || t == "water today") {
            var n = p.getInt("water_$today", 0)
            if (t != "water today") p.edit().putInt("water_$today", ++n).apply()
            return "$n glasses of water today."
        }
        birthday.find(t)?.let { m ->
            val who = m.groupValues[1]
            val d = if (who.startsWith("when")) null else date(m.groupValues[2])
            if (d != null) {
                p.edit().putString("bday:$who", d.toString()).apply()
                return "Saved $who's birthday."
            }
        }
        if (t == "upcoming birthdays") {
            val list = p.all.filterKeys { it.startsWith("bday:") }.map { (k, v) ->
                val d = MonthDay.parse(v as String)
                var next = d.atYear(today.year)
                if (next.isBefore(today)) next = d.atYear(today.year + 1)
                k.removePrefix("bday:") to ChronoUnit.DAYS.between(today, next)
            }.sortedBy { it.second }.take(5)
            return if (list.isEmpty()) "No birthdays saved yet."
            else list.joinToString("\n") { "${it.first}: ${if (it.second == 0L) "today" else "in ${it.second} days"}" }
        }
        bill.find(t)?.let { m ->
            val day = m.groupValues[2].toInt()
            if (day in 1..31) {
                p.edit().putInt("bill:${m.groupValues[1]}", day).apply()
                return "Saved. ${m.groupValues[1]} is due on day $day of each month."
            }
        }
        paid.find(t)?.let { m ->
            val name = m.groupValues[1]
            if (p.contains("bill:$name")) {
                p.edit().putString("paid:$name", today.toString().take(7)).apply()
                return "Marked $name as paid for this month."
            }
        }
        if (t == "bills due" || t == "pending bills") {
            val list = p.all.filterKeys { it.startsWith("bill:") }
                .filterKeys { p.getString("paid:" + it.removePrefix("bill:"), "") != today.toString().take(7) }
                .map { (k, v) -> val due = v as Int; "${k.removePrefix("bill:")}: day $due" + if (due < today.dayOfMonth) " (overdue)" else "" }
            return if (list.isEmpty()) "No pending bills this month." else list.joinToString("\n")
        }
        if (t == "how much storage is free" || t == "check storage") {
            val s = StatFs(c.filesDir.path)
            return "%.1f GB free of %.1f GB.".format(s.availableBytes / 1e9, s.totalBytes / 1e9)
        }
        if (t == "start stopwatch") {
            p.edit().putLong("watch", SystemClock.elapsedRealtime()).apply()
            return "Stopwatch started."
        }
        if (t == "stop stopwatch" || t == "check stopwatch") {
            val start = p.getLong("watch", 0L)
            if (start == 0L || start > SystemClock.elapsedRealtime()) return "The stopwatch isn't running."
            val s = (SystemClock.elapsedRealtime() - start) / 1000
            if (t.startsWith("stop")) p.edit().remove("watch").apply()
            return "${s / 60} minutes ${s % 60} seconds."
        }
        if (password.matches(t)) {
            val chars = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789@#%&*"
            val r = SecureRandom()
            val pw = (1..16).map { chars[r.nextInt(chars.length)] }.joinToString("")
            (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("password", pw))
            return "A 16 character password is copied. Paste it where you need it."
        }
        return null
    }
}

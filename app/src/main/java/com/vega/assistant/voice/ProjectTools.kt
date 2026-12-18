package com.vega.assistant.voice

import android.content.Context
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Offline shop-floor and project tracking. Returns null when the sentence is not one of these. */
object ProjectTools {
    private val downtime = Regex("""^log downtime (\d+) (?:minutes? )?(?:on |for )?(.+?)(?: (?:due to|because of) (.+))?$""", RegexOption.IGNORE_CASE)
    private val add = Regex("""^(?:add|log) (issue|action)(?: item)?[:,]? (.+)$""", RegexOption.IGNORE_CASE)
    private val close = Regex("""^close (issue|action)(?: item| number)? (\d+)$""", RegexOption.IGNORE_CASE)
    private val show = Regex("""^(?:show|list|read) (?:open )?(issues|actions|action items|milestones)$""", RegexOption.IGNORE_CASE)
    private val milestone = Regex("""^add milestone (.+?) (?:on|by) (\d{1,2})(?:st|nd|rd|th)? (?:of )?([a-z]{3,9})$""", RegexOption.IGNORE_CASE)
    private val oee = Regex("""^oee planned (\d+) downtime (\d+) cycle (\d+(?:\.\d+)?)(?: seconds?)? total (\d+) good (\d+)$""", RegexOption.IGNORE_CASE)
    private val report = Regex("""^(?:daily|shift) report$|^share (?:daily |shift )?report$""", RegexOption.IGNORE_CASE)

    fun handle(c: Context, raw: String): String? {
        val t = raw.trim().trimEnd('.', '!', '?')
        val p = c.getSharedPreferences("project", 0)
        fun read(k: String) = p.getString(k, "").orEmpty().lines().filter { it.isNotBlank() }
        fun write(k: String, v: List<String>) = p.edit().putString(k, v.takeLast(200).joinToString("\n")).apply()
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        fun numbered(k: String) = read(k).mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n").ifBlank { "None." }
        fun milestones() = read("milestones").map { it.split("|") }.sortedBy { it[0].toLong() }.joinToString("\n") {
            val left = Math.floorDiv(it[0].toLong() - System.currentTimeMillis(), 86_400_000L) + 1
            "${it[1]}: " + when { left < 0 -> "overdue by ${-left} days"; left == 0L -> "due today"; else -> "$left days left" }
        }.ifBlank { "None." }
        fun todayDowntime(): String {
            val rows = read("downtime").map { it.split("|") }.filter { it[0] == day }
            return "${rows.sumOf { it[1].toInt() }} minutes" + rows.joinToString("") { "\n- ${it[2]}: ${it[1]} min ${it[3]}" }
        }

        downtime.find(t)?.let {
            val (min, machine, why) = it.destructured
            write("downtime", read("downtime") + "$day|$min|${machine.replace("|", " ")}|${why.replace("|", " ")}")
            return "Logged $min minutes of downtime on $machine."
        }
        add.find(t)?.let {
            val k = it.groupValues[1].lowercase() + "s"
            write(k, read(k) + it.groupValues[2])
            return "Added as ${it.groupValues[1].lowercase()} ${read(k).size}."
        }
        close.find(t)?.let {
            val k = it.groupValues[1].lowercase() + "s"
            val list = read(k).toMutableList()
            val i = it.groupValues[2].toInt() - 1
            if (i !in list.indices) return "There is no such number."
            val gone = list.removeAt(i)
            write(k, list)
            return "Closed: $gone."
        }
        show.find(t)?.let {
            val w = it.groupValues[1].lowercase()
            return if (w == "milestones") milestones() else numbered(if (w == "issues") "issues" else "actions")
        }
        milestone.find(t)?.let {
            val month = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
                .indexOf(it.groupValues[3].take(3).lowercase())
            if (month < 0) return "I didn't catch the month."
            val d = Calendar.getInstance()
            val today = d.get(Calendar.DAY_OF_YEAR)
            d.set(d.get(Calendar.YEAR), month, it.groupValues[2].toInt(), 23, 59, 0)
            if (d.get(Calendar.DAY_OF_YEAR) < today || d.get(Calendar.MONTH) < Calendar.getInstance().get(Calendar.MONTH)) d.add(Calendar.YEAR, 1)
            write("milestones", read("milestones") + "${d.timeInMillis}|${it.groupValues[1].replace("|", " ")}")
            return "Milestone added."
        }
        oee.find(t)?.let {
            val v = it.groupValues.drop(1).map(String::toDouble)
            val (planned, down, cycle, total, good) = v
            val run = planned - down
            if (run <= 0 || total <= 0 || good > total) return "Those OEE numbers don't add up. Please check them."
            val a = run / planned
            val perf = cycle * total / (run * 60)
            val q = good / total
            fun pc(x: Double) = "%.1f%%".format(Locale.US, x * 100)
            return "OEE ${pc(a * perf * q)}. Availability ${pc(a)}, performance ${pc(perf)}, quality ${pc(q)}."
        }
        if (report.matches(t)) {
            val text = "Daily report $day\n\nDowntime today: ${todayDowntime()}\n\nOpen issues:\n${numbered("issues")}" +
                "\n\nOpen actions:\n${numbered("actions")}\n\nMilestones:\n${milestones()}"
            if (t.startsWith("share", true)) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                runCatching { c.startActivity(Intent.createChooser(send, "Share report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            return text
        }
        return null
    }
}

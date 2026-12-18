package com.vega.assistant.voice

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract.CommonDataKinds.Email
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Polite mails, messages and replies. It only prepares drafts; the user always taps Send. */
object PoliteWriter {
    sealed class Ask {
        data class Mail(val to: String, val about: String) : Ask()
        data class Message(val to: String, val about: String, val whatsApp: Boolean) : Ask()
        data class MissedCall(val note: String) : Ask()
        data class ScreenReply(val note: String) : Ask()
    }

    private const val ABOUT = """(?:\s+(?:about|saying|that|regarding|for|asking)\s+(.+))?$"""
    private val mail = Regex("""^(?:write|draft|compose|send)\s+(?:an?\s+)?(?:polite\s+)?(?:e-?mail|mail)\s+to\s+(.+?)$ABOUT""", RegexOption.IGNORE_CASE)
    private val message = Regex("""^(?:write|send|draft)\s+(?:an?\s+)?polite\s+(message|text|sms|whatsapp)(?:\s+message)?\s+to\s+(.+?)$ABOUT""", RegexOption.IGNORE_CASE)
    private val missed = Regex("""^(?:reply|respond|send (?:a )?(?:message|text|sms))\s+(?:politely\s+)?(?:to\s+)?(?:the\s+|my\s+)?(?:last\s+)?missed\s+calls?(?:\s+politely)?$ABOUT""", RegexOption.IGNORE_CASE)
    private val screen = Regex("""^(?:reply|respond)\s+(?:to (?:this|him|her|them)\s+)?politely(?:\s+to (?:this|him|her|them))?$ABOUT""", RegexOption.IGNORE_CASE)

    fun parse(text: String): Ask? {
        val t = text.trim().trimEnd('.', '!', '?')
        missed.find(t)?.let { return Ask.MissedCall(it.groupValues[1]) }
        screen.find(t)?.let { return Ask.ScreenReply(it.groupValues[1]) }
        mail.find(t)?.let { return Ask.Mail(it.groupValues[1], it.groupValues[2]) }
        message.find(t)?.let { return Ask.Message(it.groupValues[2], it.groupValues[3], it.groupValues[1].equals("whatsapp", true)) }
        return null
    }

    /** Blocking. Returns null on any failure so the caller can fall back to a template. */
    fun draft(task: String, owner: String, apiKey: String, model: String): String? = runCatching {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${URLEncoder.encode(apiKey, "UTF-8")}"
        val prompt = "Write as $owner, warm and very polite, short and natural. Do not invent dates, reasons or promises. " +
            "Output only the text to send.\n$task"
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 4_000
        c.readTimeout = 20_000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text").trim()
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Latest missed call as (number, name). Null if none or no permission. */
    fun lastMissed(c: Context): Pair<String, String>? = runCatching {
        c.contentResolver.query(
            CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME),
            "${CallLog.Calls.TYPE} = ?", arrayOf(CallLog.Calls.MISSED_TYPE.toString()), "${CallLog.Calls.DATE} DESC"
        )?.use { if (it.moveToFirst()) it.getString(0).orEmpty() to it.getString(1).orEmpty() else null }
    }.getOrNull()?.takeIf { it.first.isNotBlank() }

    fun emailOf(c: Context, name: String): String = if (name.contains("@")) name.replace(" ", "") else runCatching {
        c.contentResolver.query(
            Email.CONTENT_URI, arrayOf(Email.ADDRESS), "${Email.DISPLAY_NAME_PRIMARY} LIKE ?", arrayOf("%$name%"), null
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull().orEmpty()

    fun openMail(c: Context, to: String, draft: String): Boolean {
        val subject = draft.lineSequence().first().removePrefix("Subject:").trim()
        val body = draft.substringAfter('\n', draft).trim()
        return start(c, Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body))
    }

    /** Ten-digit numbers are treated as Indian (+91) for WhatsApp. */
    fun openWhatsApp(c: Context, phone: String, text: String): Boolean {
        var d = phone.filter { it.isDigit() }.trimStart('0')
        if (d.length == 10) d = "91$d"
        return start(c, Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$d?text=${Uri.encode(text)}")))
    }

    private fun start(c: Context, i: Intent): Boolean =
        runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
}

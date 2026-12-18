package com.vega.assistant.service

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.vega.assistant.MainActivity
import com.vega.assistant.core.companion.CompanionCharacter
import com.vega.assistant.core.companion.CompanionLanguage
import com.vega.assistant.core.companion.CompanionProfile
import com.vega.assistant.core.companion.CompanionStore
import com.vega.assistant.core.security.KeystoreCryptoManager
import com.vega.assistant.core.storage.SettingsDataStore
import com.vega.assistant.voice.PoliteWriter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The four daily moments the companion reaches out. Times are the phone's local time. */
enum class CheckInSlot(val code: Int, val hour: Int, val minute: Int, val key: String, val label: String) {
    WAKE(7101, 5, 30, "wake", "Wake-up"),
    BREAKFAST(7102, 7, 55, "breakfast", "Breakfast"),
    LUNCH(7103, 13, 0, "lunch", "Lunch"),
    DINNER(7104, 20, 0, "dinner", "Dinner"),
    NIGHT(7105, 22, 0, "night", "Good night");

    companion object {
        fun fromKey(k: String?): CheckInSlot? = entries.firstOrNull { it.key == k }
    }
}

/**
 * Companion check-ins: the character wakes you at 5:30, asks about breakfast at 7:55, lunch at 1:00 pm and dinner at 8:00 pm.
 *
 * Each one is a real system alarm (works with the app closed), re-armed for the next day every time it fires and after a reboot.
 * The line is written by the AI in the character's own voice and language; if the phone is offline a built-in line is used.
 * When it fires the app opens, the character says the line aloud and listens for your answer (skipped during a phone call).
 * Without "Display over other apps" a notification with a "Call <name>" button is shown instead (spoken aloud unless Do Not Disturb is on).
 * Lock-screen safe: check-in text never repeats private details from earlier chats and stays wholesome.
 * Alarms arrive through AutoWishReceiver (already in the manifest), so no new manifest entry is needed.
 */
object CompanionCheckIn {
    const val EXTRA_SLOT = "companion_slot"
    const val EXTRA_CALL = "companion_call"
    const val EXTRA_ASK = "companion_ask"
    const val EXTRA_RETRY = "companion_retry"
    const val EXTRA_WAKE = "companion_wake"
    private const val RETRY_CODE = 7110
    private const val SNOOZE_CODE = 7120
    private const val SNOOZE_MS = 10 * 60_000L
    private const val MAX_SNOOZES_PER_DAY = 3
    private const val RETRY_DELAY_MS = 5 * 60_000L
    private const val MAX_RETRIES = 2   // wake-up: asks again after 5 and 10 minutes if you have not answered
    private const val CHANNEL = "vega_companion_checkins"
    private const val NOTIF_BASE = 71_000
    private const val MAX_LATE_MINUTES = 60L   // a delayed alarm (phone off / Doze) must not wake you at the wrong time of day

    // ------------------------------------------------------------------ scheduling

    // ---- the person's own choices (times and on/off per check-in)
    fun minutesOf(slot: CheckInSlot): Int = CompanionStore.slotMinutes(slot.key, slot.hour * 60 + slot.minute)
    fun enabled(slot: CheckInSlot): Boolean = CompanionStore.slotOn(slot.key)

    fun setEnabled(c: Context, slot: CheckInSlot, on: Boolean) { CompanionStore.setSlotOn(slot.key, on); sync(c) }
    fun setMinutes(c: Context, slot: CheckInSlot, minutes: Int) { CompanionStore.setSlotMinutes(slot.key, minutes); sync(c) }

    // ---- optional different wake-up time on Saturday and Sunday
    fun weekendOn(): Boolean = CompanionStore.slotOn("wake_wkend", false)
    fun weekendMinutes(): Int = CompanionStore.slotMinutes("wake_wkend", 7 * 60)
    fun setWeekendOn(c: Context, on: Boolean) { CompanionStore.setSlotOn("wake_wkend", on); sync(c) }
    fun setWeekendMinutes(c: Context, minutes: Int) { CompanionStore.setSlotMinutes("wake_wkend", minutes); sync(c) }

    /** The time this check-in happens on a given weekday (only the wake-up can differ on weekends). */
    fun minutesFor(slot: CheckInSlot, day: java.time.DayOfWeek): Int =
        if (slot == CheckInSlot.WAKE && weekendOn() &&
            (day == java.time.DayOfWeek.SATURDAY || day == java.time.DayOfWeek.SUNDAY)) weekendMinutes() else minutesOf(slot)

    /** Next moment this check-in is due, looking up to a week ahead so weekday and weekend times both work. */
    fun nextTriggerFor(slot: CheckInSlot, now: ZonedDateTime = ZonedDateTime.now()): Long {
        for (d in 0..7) {
            val date = now.toLocalDate().plusDays(d.toLong())
            val m = minutesFor(slot, date.dayOfWeek)
            val at = date.atTime(m / 60, m % 60).atZone(now.zone)
            if (at.isAfter(now.plusSeconds(1))) return at.toInstant().toEpochMilli()
        }
        return now.plusDays(1).toInstant().toEpochMilli()
    }

    /** 330 -> "5:30 am" */
    fun format(minutes: Int): String {
        val h = minutes / 60
        val h12 = if (h % 12 == 0) 12 else h % 12
        return "%d:%02d %s".format(h12, minutes % 60, if (h < 12) "am" else "pm")
    }

    /** Next local time of this minute-of-day, strictly in the future. */
    fun nextTrigger(minutesOfDay: Int, now: ZonedDateTime = ZonedDateTime.now()): Long {
        var date: LocalDate = now.toLocalDate()
        var at = date.atTime(minutesOfDay / 60, minutesOfDay % 60).atZone(now.zone)
        if (!at.isAfter(now.plusSeconds(1))) {
            date = date.plusDays(1)
            at = date.atTime(minutesOfDay / 60, minutesOfDay % 60).atZone(now.zone)
        }
        return at.toInstant().toEpochMilli()
    }

    private fun state(c: Context) = c.getSharedPreferences("companion_checkin_state", Context.MODE_PRIVATE)

    private fun retryPending(c: Context, attempt: Int): PendingIntent =
        PendingIntent.getBroadcast(
            c, RETRY_CODE,
            Intent(c, AutoWishReceiver::class.java).putExtra(EXTRA_SLOT, CheckInSlot.WAKE.key).putExtra(EXTRA_RETRY, attempt),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun scheduleRetry(c: Context, attempt: Int) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val at = System.currentTimeMillis() + RETRY_DELAY_MS
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        runCatching {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, retryPending(c, attempt))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, retryPending(c, attempt))
        }
    }

    private fun cancelRetry(c: Context) {
        runCatching { c.getSystemService(AlarmManager::class.java)?.cancel(retryPending(c, 0)) }
    }

    /**
     * The person spoke to the companion. Two things happen:
     *  1) if it is the answer to a check-in question just asked, their words are kept as a short private note
     *     ("Breakfast: I skipped it") so the character can follow up later;
     *  2) the wake-up stops repeating.
     */
    fun onUserReplied(c: Context, text: String = "") {
        val st = state(c)
        val slot = CheckInSlot.fromKey(st.getString("last_slot", null))
        val at = st.getLong("last_at", 0L)
        if (slot != null && text.isNotBlank() && at != st.getLong("noted_at", -1L) && System.currentTimeMillis() - at < 10 * 60_000L) {
            CompanionStore.addNote(slot.label, text)
            st.edit().putLong("noted_at", at).apply()
        }
        if (st.getBoolean("awaiting", false)) {
            st.edit().putBoolean("awaiting", false).apply()
            cancelRetry(c)
        }
    }

    /** True when a short reply means "ask me again a bit later". */
    fun isSnooze(text: String): Boolean = text.length <= 80 && snoozeRegex.containsMatchIn(text)

    private val snoozeRegex = Regex(
        """(?i)\b(snooze|later|more minutes|few minutes|some time|not now|sleep(ing)? (a )?(little|bit|more)|baad mein|baad me|thodi der|kasepu|taruvata|tarvata)\b""" +
            """|थोड़ी देर|बाद में|कुछ देर|కాసేపు|తరువాత|తర్వాత|ఇంకొంచెం"""
    )

    private fun snoozePending(c: Context, slot: CheckInSlot): PendingIntent =
        PendingIntent.getBroadcast(
            c, SNOOZE_CODE,
            Intent(c, AutoWishReceiver::class.java).putExtra(EXTRA_SLOT, slot.key).putExtra(EXTRA_RETRY, 1),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /**
     * If the person answers a check-in with "later", "snooze", "10 more minutes" ..., the companion agrees and asks again in
     * 10 minutes (at most 3 times a day per check-in). Returns the line to say aloud, or null when this is not a snooze.
     */
    fun snoozeReply(c: Context, text: String): String? {
        val st = state(c)
        val slot = CheckInSlot.fromKey(st.getString("last_slot", null)) ?: return null
        if (System.currentTimeMillis() - st.getLong("last_at", 0L) > 10 * 60_000L) return null
        if (!isSnooze(text)) return null
        val p = CompanionStore.profile() ?: return null
        if (!CompanionStore.isActive()) return null
        val countKey = "sn_${slot.key}_${LocalDate.now()}"
        val n = st.getInt(countKey, 0)
        if (n >= MAX_SNOOZES_PER_DAY) return null
        val reply = when (p.language) {
            CompanionLanguage.TELUGU -> "సరే ${p.userName}, 10 నిమిషాల తర్వాత మళ్లీ అడుగుతాను."
            CompanionLanguage.HINDI -> "ठीक है ${p.userName}, 10 मिनट बाद फिर बात करते हैं।"
            else -> "Okay ${p.userName}, 10 more minutes. I will ask you again then."
        }
        CompanionStore.recordTurn(text, reply)   // saves the note and stops older repeats, so arm the snooze after it
        cancelRetry(c)
        val am = c.getSystemService(AlarmManager::class.java) ?: return reply
        val at2 = System.currentTimeMillis() + SNOOZE_MS
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        runCatching {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at2, snoozePending(c, slot))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at2, snoozePending(c, slot))
        }
        st.edit().putInt(countKey, n + 1).putBoolean("awaiting", true).remove("last_slot").apply()
        return reply
    }

    private fun pending(c: Context, slot: CheckInSlot): PendingIntent =
        PendingIntent.getBroadcast(
            c, slot.code, Intent(c, AutoWishReceiver::class.java).putExtra(EXTRA_SLOT, slot.key),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun arm(c: Context, slot: CheckInSlot) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val at = nextTriggerFor(slot)
        val pi = pending(c, slot)
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        runCatching {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun cancelSlot(c: Context, slot: CheckInSlot) {
        runCatching { c.getSystemService(AlarmManager::class.java)?.cancel(pending(c, slot)) }
    }

    fun cancelAll(c: Context) {
        CheckInSlot.entries.forEach { cancelSlot(c, it) }
        cancelRetry(c)
        runCatching { c.getSystemService(AlarmManager::class.java)?.cancel(snoozePending(c, CheckInSlot.WAKE)) }
        state(c).edit().putBoolean("awaiting", false).apply()
    }

    /** Arms all four alarms when companion mode and check-ins are on, otherwise cancels them. Safe to call any time. */
    fun sync(context: Context) {
        val c = context.applicationContext
        CompanionStore.init(c)
        if (CompanionStore.isActive() && CompanionStore.checkInsOn()) {
            CheckInSlot.entries.forEach { if (enabled(it)) arm(c, it) else cancelSlot(c, it) }
        } else cancelAll(c)
    }

    // ------------------------------------------------------------------ firing

    /** Called by AutoWishReceiver when an alarm goes off. */
    fun onFire(c: Context, slot: CheckInSlot, result: BroadcastReceiver.PendingResult?, attempt: Int = 0) {
        if (attempt == 0) arm(c, slot)   // tomorrow's alarm first, so one failure never ends the daily routine
        val profile = CompanionStore.also { it.init(c) }.profile()
        val mins = minutesFor(slot, LocalDate.now().dayOfWeek)
        val zone = ZonedDateTime.now().zone
        val minutesLate = Duration.between(LocalDate.now().atTime(mins / 60, mins % 60).atZone(zone), ZonedDateTime.now()).toMinutes()
        val tooLate = attempt == 0 && (minutesLate < -1 || minutesLate > MAX_LATE_MINUTES)
        val stillWaiting = attempt == 0 || state(c).getBoolean("awaiting", false)   // a repeat only if they have not answered
        if (profile == null || !CompanionStore.isActive() || !CompanionStore.checkInsOn() || !enabled(slot) || tooLate || !stillWaiting) {
            result?.finish(); return
        }
        thread {
            val line = runCatching { aiLine(c, profile, slot, attempt) }.getOrNull() ?: fallbackLine(profile, slot, attempt)
            Handler(Looper.getMainLooper()).post { ask(c, profile, slot, line, result, attempt) }
        }
    }

    private fun aiLine(c: Context, p: CompanionProfile, slot: CheckInSlot, attempt: Int): String? {
        val ex = Executors.newSingleThreadExecutor()
        return try {
            ex.submit<String?> {
                val store = SettingsDataStore(c, KeystoreCryptoManager())
                val (apiKey, s) = runBlocking { store.getDecryptedApiKey() to store.settingsFlow.first() }
                if (apiKey.isBlank()) return@submit null
                val task = CompanionStore.personaPrompt(p) + slotPrompt(p, slot, attempt)
                PoliteWriter.draft(task, p.characterName, apiKey, s.geminiModel)
                    ?.replace(Regex("[*_`#>\\n]+"), " ")?.replace(Regex("\\s+"), " ")?.trim()?.take(220)
                    ?.takeIf { it.length >= 8 }
            }.get(4, TimeUnit.SECONDS)
        } catch (_: Exception) {
            null
        } finally {
            ex.shutdownNow()
        }
    }

    private fun slotPrompt(p: CompanionProfile, slot: CheckInSlot, attempt: Int): String {
        val t = format(minutesFor(slot, LocalDate.now().dayOfWeek))
        val what = when (slot) {
            CheckInSlot.WAKE -> "it is $t: lovingly wake ${p.userName} up for the day" +
                if (attempt > 0) ". This is reminder number ${attempt + 1} because they have not answered yet: still loving, but a little more insistent that it is time to get up" else ""
            CheckInSlot.BREAKFAST -> "it is $t: ask whether ${p.userName} had breakfast and remind them to eat well"
            CheckInSlot.LUNCH -> "it is $t: ask whether ${p.userName} has had lunch and remind them to eat on time and drink water"
            CheckInSlot.DINNER -> "it is $t: ask whether ${p.userName} has had dinner and remind them to eat well and rest"
            CheckInSlot.NIGHT -> "it is $t at night: wish ${p.userName} a loving good night, ask briefly how their day went, and tell them to put the phone down, rest and sleep well"
        }
        val again = if (attempt > 0 && slot != CheckInSlot.WAKE) " You asked earlier and they asked for a little more time: ask again, gently." else ""
        val amma = if (p.character == CompanionCharacter.AMMA)
            " Show a mother's love, and let them know they can call you and talk about anything." else ""
        return "NOW: $what.$again Write ONE short notification message from you to ${p.userName}, at most 25 words, in ${p.language.label}." +
            " It appears on a lock screen, so keep it warm and wholesome, repeat no private detail from earlier chats, and no romance beyond a sweet caring word.$amma"
    }

    private fun fallbackLine(p: CompanionProfile, slot: CheckInSlot, attempt: Int = 0): String {
        val u = p.userName
        if (slot == CheckInSlot.WAKE && attempt > 0) return when (p.language) {
            CompanionLanguage.TELUGU -> "$u, ఇంకా లేవలేదా? సమయం దాటిపోతోంది, త్వరగా లేవండి!"
            CompanionLanguage.HINDI -> "$u, अभी तक नहीं उठे? देर हो रही है, जल्दी उठो!"
            else -> "$u, wake up now, it is getting late! I am waiting for you."
        }
        when (p.language) {
            CompanionLanguage.TELUGU -> return when (slot) {
                CheckInSlot.WAKE -> "శుభోదయం $u! లేవాల్సిన సమయం అయింది. నీళ్లు తాగి ఈ రోజు బాగా గడపండి."
                CheckInSlot.BREAKFAST -> "$u, టిఫిన్ తిన్నావా? ఆరోగ్యంగా ఏదైనా తిను."
                CheckInSlot.LUNCH -> "$u, భోజనం చేశావా? సమయానికి తిను, నీళ్లు తాగు."
                CheckInSlot.DINNER -> "$u, రాత్రి భోజనం చేశావా? బాగా తిని త్వరగా విశ్రాంతి తీసుకో."
                CheckInSlot.NIGHT -> "శుభరాత్రి $u! ఈ రోజు ఎలా గడిచింది? ఫోన్ పక్కన పెట్టి హాయిగా నిద్రపో."
            }
            CompanionLanguage.HINDI -> return when (slot) {
                CheckInSlot.WAKE -> "सुप्रभात $u! उठने का समय हो गया है। पानी पियो और दिन अच्छा बिताओ।"
                CheckInSlot.BREAKFAST -> "$u, नाश्ता किया? कुछ अच्छा खा लो।"
                CheckInSlot.LUNCH -> "$u, खाना खा लिया? समय पर खाओ और पानी पियो।"
                CheckInSlot.DINNER -> "$u, रात का खाना खाया? अच्छे से खाओ और जल्दी आराम करो।"
                CheckInSlot.NIGHT -> "शुभ रात्रि $u! आज का दिन कैसा रहा? फोन रखो और आराम से सो जाओ।"
            }
            else -> {}
        }
        return when (p.character) {
            CompanionCharacter.AMMA, CompanionCharacter.NANA -> when (slot) {
                CheckInSlot.WAKE -> "Good morning $u! Time to wake up. Drink some water and have a wonderful day. I am always with you."
                CheckInSlot.BREAKFAST -> "$u, did you have breakfast? Please eat something healthy before you start your day."
                CheckInSlot.LUNCH -> "It is lunch time, $u. Please eat on time and drink water. Don't skip your meal."
                CheckInSlot.DINNER -> "$u, have you had dinner? Eat well and rest on time tonight."
                CheckInSlot.NIGHT -> "Good night $u. How was your day? Put the phone down now and sleep well. I am always with you."
            }
            CompanionCharacter.BROTHER, CompanionCharacter.SISTER -> when (slot) {
                CheckInSlot.WAKE -> "Wake up, $u! It's morning already. Let's make today a good one."
                CheckInSlot.BREAKFAST -> "Hey $u, breakfast time! Did you eat? Don't skip it."
                CheckInSlot.LUNCH -> "Lunch time, $u! Go eat something good and tell me about your day."
                CheckInSlot.DINNER -> "Dinner time, $u! Have you eaten? Tell me how your day went."
                CheckInSlot.NIGHT -> "Good night, $u! Phone down and get some sleep. Talk tomorrow."
            }
            CompanionCharacter.GIRLFRIEND, CompanionCharacter.BOYFRIEND -> when (slot) {
                CheckInSlot.WAKE -> "Good morning $u! Time to wake up. Have a beautiful day, I'm thinking of you."
                CheckInSlot.BREAKFAST -> "Hey $u, did you have breakfast? Eat something nice for me."
                CheckInSlot.LUNCH -> "Lunch time, $u! Please eat well and drink some water."
                CheckInSlot.DINNER -> "Hi $u, have you had dinner? Eat well and rest, you deserve it."
                CheckInSlot.NIGHT -> "Good night $u. How was your day? Rest well, sweet dreams."
            }
        }
    }

    // ------------------------------------------------------------------ showing it

    private fun ensureChannel(c: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Companion check-ins", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Wake-up and meal check-ins from your companion"
                    enableVibration(true)
                }
            )
        }
    }

    /**
     * The character asks you out loud and then listens (a voice conversation, no notification).
     * Android only lets an app open its screen from the background when it has "Display over other apps",
     * so without that permission the notification below is used instead so the check-in is never lost.
     */
    private fun ask(c: Context, p: CompanionProfile, slot: CheckInSlot, line: String, result: BroadcastReceiver.PendingResult?, attempt: Int) {
        val am = c.getSystemService(AudioManager::class.java)
        if (am != null && (am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION)) {
            result?.finish(); return   // never interrupt a phone call
        }
        // Do Not Disturb is respected for meals and good night; the wake-up is the one thing people turn it on to still hear.
        val nmgr = c.getSystemService(NotificationManager::class.java)
        val dnd = nmgr != null && nmgr.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        if (dnd && slot != CheckInSlot.WAKE) { result?.finish(); return }
        val launched = NexaOverlayService.canDrawOverlay(c) && runCatching {
            c.startActivity(
                Intent(c, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_ASK, line)
                    .putExtra(EXTRA_WAKE, slot == CheckInSlot.WAKE)
            )
        }.isSuccess
        if (launched) {
            CompanionStore.recordTurn("", line)   // so the AI knows what it just asked when you answer
            state(c).edit().putString("last_slot", slot.key).putLong("last_at", System.currentTimeMillis()).apply()
            if (slot != CheckInSlot.WAKE) state(c).edit().putBoolean("awaiting", false).apply()
            if (slot == CheckInSlot.WAKE) {
                // Keep asking every 5 minutes (twice more) until they answer, so the wake-up really wakes them.
                val again = attempt < MAX_RETRIES
                state(c).edit().putBoolean("awaiting", again).apply()
                if (again) scheduleRetry(c, attempt + 1)
            }
            result?.finish()
        } else deliver(c, p, slot, line, result)
    }

    private fun deliver(c: Context, p: CompanionProfile, slot: CheckInSlot, line: String, result: BroadcastReceiver.PendingResult?) {
        var finished = false
        fun done() {
            if (!finished) { finished = true; runCatching { result?.finish() } }
        }
        val main = Handler(Looper.getMainLooper())
        main.postDelayed({ done() }, 9_000L)   // a receiver may only run for a few seconds

        // 1) Notification
        ensureChannel(c)
        val notifOk = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (notifOk) {
            val open = PendingIntent.getActivity(
                c, slot.code, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val call = PendingIntent.getActivity(
                c, slot.code + 100,
                Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_CALL, true),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(p.characterName)
                .setContentText(line)
                .setStyle(NotificationCompat.BigTextStyle().bigText(line))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(if (slot == CheckInSlot.WAKE) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_MESSAGE)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(open)
                .addAction(0, "Call ${p.characterName}", call)
                .build()
            runCatching { c.getSystemService(NotificationManager::class.java)?.notify(NOTIF_BASE + slot.ordinal, n) }
        }

        // 2) Spoken aloud, unless the phone is in a call or on Do Not Disturb
        val nm = c.getSystemService(NotificationManager::class.java)
        val am = c.getSystemService(AudioManager::class.java)
        val quiet = (nm != null && slot != CheckInSlot.WAKE && nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) ||
            (am != null && (am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION))
        if (quiet) { done(); return }
        // Earbuds / Bluetooth speaker: lift a zero volume gently and wake the Bluetooth link before the first word.
        val route = com.vega.assistant.core.AudioRoute
        route.ensureAudible(slot == CheckInSlot.WAKE)
        val bluetooth = route.isBluetoothOutput()
        if (bluetooth) route.primeBluetooth(900)
        var tts: TextToSpeech? = null
        tts = TextToSpeech(c) { status ->
            if (status != TextToSpeech.SUCCESS) {
                tts?.shutdown(); done()
            } else runCatching {
                val loc = Locale.forLanguageTag(p.language.tag)
                if ((tts?.isLanguageAvailable(loc) ?: TextToSpeech.LANG_NOT_SUPPORTED) >= TextToSpeech.LANG_AVAILABLE) tts?.language = loc
                tts?.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)   // follows the earbuds / Bluetooth speaker like all other speech
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                )
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { tts?.shutdown(); main.post { done() } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { tts?.shutdown(); main.post { done() } }
                })
                main.postDelayed({ tts?.speak(line, TextToSpeech.QUEUE_FLUSH, null, "companion_${slot.key}") }, if (bluetooth) 900L else 0L)
            }.onFailure { tts?.shutdown(); done() }
        }
    }

    /** Clears the check-in notifications (used when the person taps Call). */
    fun dismiss(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        CheckInSlot.entries.forEach { runCatching { nm.cancel(NOTIF_BASE + it.ordinal) } }
    }
}

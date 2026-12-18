package com.vega.assistant.service

import com.vega.assistant.core.AppName
import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.vega.assistant.MainActivity
import com.vega.assistant.core.storage.VegaDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * v15: reminders used to fire only while the app was open (a 5 s polling loop in the ViewModel).
 * They are now real system alarms: they ring as a notification + spoken line even when
 * the app is closed or the phone is idle, and they survive reboots (NexaBootReceiver).
 */
object ReminderScheduler {
    const val CHANNEL_ID = "rakshi_reminders"
    private const val EXTRA_ID = "reminder_id"
    private const val EXTRA_TEXT = "reminder_text"

    private fun pending(context: Context, id: Long, text: String): PendingIntent {
        val i = Intent(context, ReminderReceiver::class.java)
            .putExtra(EXTRA_ID, id)
            .putExtra(EXTRA_TEXT, text)
        return PendingIntent.getBroadcast(
            context, id.toInt(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Returns true if an exact alarm was used, false if Android only allowed an inexact one. */
    fun schedule(context: Context, id: Long, text: String, triggerAtMillis: Long): Boolean {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        val pi = pending(context.applicationContext, id, text)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        return runCatching {
            if (canExact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            canExact
        }.getOrElse {
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi) }
            false
        }
    }

    fun cancel(context: Context, id: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { am.cancel(pending(context.applicationContext, id, "")) }
    }

    /** Called after boot / app update: system alarms are wiped on reboot. */
    suspend fun rescheduleAll(context: Context) {
        val dao = VegaDatabase.get(context).noteReminderDao()
        val now = System.currentTimeMillis()
        for (r in dao.getPendingReminders()) {
            val at = r.triggerAtMillis ?: continue
            schedule(context, r.id, r.content, if (at < now) now + 5_000L else at)
        }
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "${AppName.current} reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Reminders you set by voice"
                    enableVibration(true)
                }
            )
        }
    }

    internal fun idFrom(i: Intent) = i.getLongExtra(EXTRA_ID, -1L)
    internal fun textFrom(i: Intent) = i.getStringExtra(EXTRA_TEXT).orEmpty()
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val id = ReminderScheduler.idFrom(intent)
        val text = ReminderScheduler.textFrom(intent).ifBlank { "your reminder" }
        val line = "Reminder: $text."

        // 1) Notification (works with the screen off)
        ReminderScheduler.ensureChannel(app)
        val notifOk = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (notifOk) {
            val open = PendingIntent.getActivity(
                app, 0, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(app, ReminderScheduler.CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("${AppName.current} reminder")
                .setContentText(text.replaceFirstChar(Char::uppercase))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            runCatching { app.getSystemService(NotificationManager::class.java)?.notify(70_000 + id.toInt(), n) }
        }

        // 2) Spoken + pop-up tile
        if (NexaOverlayService.canDrawOverlay(app)) {
            runCatching {
                NexaOverlayService.showPopup(
                    context = app,
                    state = com.vega.assistant.core.model.AssistantState.SPEAKING,
                    headline = line,
                    subText = "${AppName.current} reminder"
                )
            }
        }
        var tts: TextToSpeech? = null
        tts = TextToSpeech(app) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { tts?.shutdown() }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { tts?.shutdown() }
                })
                tts?.speak(line, TextToSpeech.QUEUE_FLUSH, null, "rakshi_reminder_$id")
            } else tts?.shutdown()
        }

        // 3) Mark done so the app list and the in-app ticker don't repeat it
        if (id > 0) {
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try { VegaDatabase.get(app).noteReminderDao().markCompleted(id) } catch (_: Exception) {} finally { pending.finish() }
            }
        }
    }
}

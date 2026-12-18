package com.vega.assistant.service

import com.vega.assistant.core.AppName
import android.app.AppOpsManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationCompat

/**
 * "Turn Meghana off for this payment". One tap on the notification button / Quick Settings tile / Settings button:
 *  1. the wake word stops listening and no overlay is drawn,
 *  2. Meghana's accessibility service switches itself off (disableSelf), so apps that refuse to run while ANY
 *     accessibility service is enabled work normally,
 *  3. Meghana watches which app is in front (needs Usage access) and, once that payment app has been closed,
 *     turns everything back on by itself.
 *
 * Turning the accessibility service back on without opening Settings needs the one-time WRITE_SECURE_SETTINGS
 * permission (granted from a PC with adb). Without it Meghana posts a "tap to turn me back on" notification instead.
 * Without Usage access it cannot see when the payment app closes, so it resumes after [FALLBACK_MS] or when you tap Resume.
 */
object PaymentPause {
    private const val PREFS = "nexa_payment_pause"
    private const val K_ACTIVE = "active"
    private const val K_TARGET = "target"
    private const val K_STARTED = "started"
    private const val K_A11Y = "a11y_was_on"
    private const val RESUME_CHANNEL = "nexa_resume_channel"
    private const val RESUME_NOTIFICATION_ID = 4011

    const val MAX_MS = 15 * 60_000L        // never stay off longer than this
    const val FALLBACK_MS = 5 * 60_000L    // resume time when we cannot see the foreground app
    private const val ARMED_TIMEOUT_MS = 3 * 60_000L

    private var awayTicks = 0
    private var lastKnownForeground = ""

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isActive(c: Context): Boolean = prefs(c).getBoolean(K_ACTIVE, false)
    fun targetPackage(c: Context): String = prefs(c).getString(K_TARGET, "").orEmpty()

    fun hasUsageAccess(c: Context): Boolean = runCatching {
        val ops = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    fun canWriteSecureSettings(c: Context): Boolean =
        c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    /** App in front right now. Uses Usage access when granted (works with accessibility off), else the accessibility feed. */
    fun foregroundPackage(c: Context, windowMs: Long = 15_000L): String {
        if (hasUsageAccess(c)) {
            runCatching {
                val usm = c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
                val now = System.currentTimeMillis()
                val events = usm.queryEvents(now - windowMs, now)
                val e = UsageEvents.Event()
                var last = ""
                while (events.hasNextEvent()) {
                    events.getNextEvent(e)
                    if (e.eventType == 1 /* MOVE_TO_FOREGROUND / ACTIVITY_RESUMED */) last = e.packageName.orEmpty()
                }
                if (last.isNotBlank()) lastKnownForeground = last
            }
            return lastKnownForeground
        }
        return NexaAccessibilityService.currentForegroundPackage
    }

    private fun ignorable(pkg: String, c: Context): Boolean =
        pkg.isBlank() || pkg == c.packageName ||
            pkg.contains("systemui") || pkg.contains("launcher") || pkg.contains("inputmethod") ||
            pkg.contains("keyboard") || pkg == "android" || pkg.contains("permissioncontroller")

    /** Starts the pause. Returns the text for the notification. */
    fun begin(c: Context): String {
        val app = c.applicationContext
        val fg = foregroundPackage(app, windowMs = 10 * 60_000L)
        val target = if (ignorable(fg, app)) "" else fg
        val a11yOn = NexaAccessibilityService.instance != null
        prefs(app).edit()
            .putBoolean(K_ACTIVE, true)
            .putString(K_TARGET, target)
            .putLong(K_STARTED, System.currentTimeMillis())
            .putBoolean(K_A11Y, a11yOn)
            .apply()
        awayTicks = 0
        PaymentGuard.manualPause = true
        if (NexaOverlayService.isShowing) NexaOverlayService.hidePopup(app)
        // Apps that block accessibility look at the enabled-services list, so Meghana switches itself off for now.
        runCatching { NexaAccessibilityService.instance?.disableSelf() }
        return statusText(app)
    }

    fun statusText(c: Context): String {
        val target = targetPackage(c)
        return when {
            !hasUsageAccess(c) -> "Paused. Back on in 5 min or tap Resume. Allow Usage access for automatic."
            target.isBlank() -> "Paused. Open your payment app. ${AppName.current} turns back on when you close it."
            else -> "Paused for $target. ${AppName.current} turns back on when you close it."
        }
    }

    /** Called every ~1.5 s while paused. Returns a reason when Meghana should switch back on, else null. */
    fun tick(c: Context): String? {
        val app = c.applicationContext
        if (!isActive(app)) return "not active"
        val now = System.currentTimeMillis()
        val started = prefs(app).getLong(K_STARTED, now)
        if (now - started > MAX_MS) return "pause time limit reached"
        if (!hasUsageAccess(app)) {
            return if (now - started > FALLBACK_MS) "timer finished" else null
        }
        val fg = foregroundPackage(app)
        if (fg.isBlank()) return null
        var target = targetPackage(app)
        if (target.isBlank()) {
            // Armed: waiting for the payment app to be opened.
            if (!ignorable(fg, app)) {
                target = fg
                prefs(app).edit().putString(K_TARGET, target).apply()
            } else if (now - started > ARMED_TIMEOUT_MS) {
                return "no app was opened"
            }
            return null
        }
        val stillPaying = fg == target || PaymentGuard.isPaymentPackage(fg) || fg.contains("systemui") ||
            fg.contains("inputmethod") || fg.contains("permissioncontroller") || fg == "android"
        if (stillPaying) { awayTicks = 0; return null }
        awayTicks++
        return if (awayTicks >= 2) "$target was closed" else null
    }

    /** Switches Meghana back on. The caller restarts the wake word. */
    fun end(c: Context, reason: String) {
        val app = c.applicationContext
        val a11yWasOn = prefs(app).getBoolean(K_A11Y, false)
        prefs(app).edit().putBoolean(K_ACTIVE, false).putString(K_TARGET, "").apply()
        PaymentGuard.manualPause = false
        PaymentGuard.paymentOnScreen = false
        awayTicks = 0
        if (!a11yWasOn) return
        if (canWriteSecureSettings(app) && reenableAccessibility(app)) return
        postTurnBackOnNotification(app, reason)
    }

    private fun reenableAccessibility(c: Context): Boolean = runCatching {
        val comp = ComponentName(c, NexaAccessibilityService::class.java).flattenToString()
        val cr = c.contentResolver
        val cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        if (!cur.split(':').contains(comp)) {
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, if (cur.isBlank()) comp else "$cur:$comp")
        }
        Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        true
    }.getOrDefault(false)

    private fun postTurnBackOnNotification(c: Context, reason: String) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(RESUME_CHANNEL, "${AppName.current} turn back on", NotificationManager.IMPORTANCE_HIGH))
        }
        val open = PendingIntent.getActivity(
            c, 2,
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(c, RESUME_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Payment finished? Turn ${AppName.current} back on")
            .setContentText("Tap, then switch ${AppName.current} on under Accessibility ($reason).")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(RESUME_NOTIFICATION_ID, n) }
    }
}

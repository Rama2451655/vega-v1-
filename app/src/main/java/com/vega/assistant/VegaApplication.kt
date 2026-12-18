package com.vega.assistant

import android.app.Application
import android.util.Log
import kotlinx.coroutines.launch

class VegaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        com.vega.assistant.core.AudioRoute.appContext = applicationContext
        com.vega.assistant.core.AudioRoute.restoreVolume()   // a check-in may have lifted the volume before the app was last closed
        // Load saved parrot count/speed right away so the floating overlay uses them even before the app screen opens.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch {
            runCatching {
                com.vega.assistant.core.storage.SettingsDataStore(this@VegaApplication, com.vega.assistant.core.security.KeystoreCryptoManager())
                    .settingsFlow.collect { }
            }
        }
        com.vega.assistant.core.companion.CompanionStore.attach(this)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch {
            runCatching { com.vega.assistant.core.companion.CompanionStore.init(this@VegaApplication) }
            runCatching { com.vega.assistant.service.CompanionCheckIn.sync(this@VegaApplication) }
        }
        com.vega.assistant.ai.AssistantMemory.init(this)
        com.vega.assistant.ai.WakeVariantStore.init(this)
        com.vega.assistant.service.CallVoice.warmUp(this)
        val telephony = getSystemService(TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
        @Suppress("DEPRECATION")
        val idle = runCatching { telephony?.callState == android.telephony.TelephonyManager.CALL_STATE_IDLE }.getOrDefault(false)
        if (idle) com.vega.assistant.service.CallVoice.restoreRinger(this)
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            Log.e("MeghanaCrashGuard", "Uncaught exception on ${thread.name}", throwable)
            previousHandler?.uncaughtException(thread, throwable)
        }
    }
}

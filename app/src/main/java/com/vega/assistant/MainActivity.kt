package com.vega.assistant

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.vega.assistant.core.AppForeground
import com.vega.assistant.ui.screens.NexaCompleteApp
import com.vega.assistant.ui.theme.VegaTheme
import com.vega.assistant.ui.viewmodel.VegaViewModel

class MainActivity : ComponentActivity() {
    private val vm: VegaViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyLockScreenFlags()
        enableEdgeToEdge()
        vm.attachActivity(this)
        com.vega.assistant.service.SuperSaver.requestBatteryExemptionOnce(this)
        handleIncomingIntent(intent)
        setContent {
            VegaTheme {
                val name = com.vega.assistant.core.AppName.current
                androidx.compose.runtime.LaunchedEffect(name) {
                    runCatching {
                        setTaskDescription(android.app.ActivityManager.TaskDescription(name, com.vega.assistant.core.AppIdentity.iconBitmap(name, 128)))
                    }
                    com.vega.assistant.core.AppIdentity.apply(applicationContext, name)
                }
                NexaCompleteApp(vm = vm)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        AppForeground.visible = true
    }

    override fun onStop() {
        AppForeground.visible = false
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }


    private fun applyLockScreenFlags() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val ask = intent?.getStringExtra(com.vega.assistant.service.CompanionCheckIn.EXTRA_ASK)?.trim().orEmpty()
        if (ask.isNotEmpty()) {
            val wakeUp = intent?.getBooleanExtra(com.vega.assistant.service.CompanionCheckIn.EXTRA_WAKE, false) == true
            intent?.removeExtra(com.vega.assistant.service.CompanionCheckIn.EXTRA_ASK)
            intent?.removeExtra(com.vega.assistant.service.CompanionCheckIn.EXTRA_WAKE)
            vm.askCompanion(ask, wakeUp)
        }
        if (intent?.getBooleanExtra(com.vega.assistant.service.CompanionCheckIn.EXTRA_CALL, false) == true) {
            intent?.removeExtra(com.vega.assistant.service.CompanionCheckIn.EXTRA_CALL)
            com.vega.assistant.service.CompanionCheckIn.dismiss(applicationContext)
            vm.startCompanionCall()
        }
        val quickCmd = intent?.getStringExtra("nexa_quick_cmd")?.trim().orEmpty()
        if (quickCmd.isNotEmpty()) {
            intent?.removeExtra("nexa_quick_cmd")
            if (intent?.getBooleanExtra("nexa_from_wake", false) == true) {
                intent?.removeExtra("nexa_from_wake")
                vm.markWakeTriggered()
            }
            vm.submitCommand(quickCmd, fromVoice = false)
        }
    }
}

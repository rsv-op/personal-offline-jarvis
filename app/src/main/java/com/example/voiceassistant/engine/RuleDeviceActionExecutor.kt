package com.example.voiceassistant.engine

import android.content.Context
import com.example.voiceassistant.execution.AlarmExecutor
import com.example.voiceassistant.execution.DeviceActionExecutor
import com.example.voiceassistant.execution.StatusExecutor
import com.example.voiceassistant.execution.TimerExecutor
import com.example.voiceassistant.nlp.AppIntent

/** Bridges the repository IntentRouter to local, side-effect-specific executors. */
class RuleDeviceActionExecutor(context: Context) : DeviceActionExecutor {
    private val appContext = context.applicationContext
    private val flashlight = FlashlightExecutor(appContext)

    override suspend fun execute(intent: AppIntent) {
        when (intent) {
            is AppIntent.ToggleFlashlight -> flashlight.setEnabled(intent.isOn)
            is AppIntent.SetAlarm -> AlarmExecutor().execute(appContext, intent)
            is AppIntent.SetTimer -> TimerExecutor().execute(appContext, intent)
            AppIntent.StatusReport -> StatusExecutor { "Offline wake-word listener is available." }
                .execute(appContext, AppIntent.StatusReport)
            is AppIntent.DeleteFile -> throw IllegalStateException("File deletion is intentionally unavailable")
            is AppIntent.LookUpContact -> throw IllegalStateException("Use the full contacts screen for contact lookup")
            AppIntent.UnknownIntent -> throw IllegalArgumentException("No local action matched")
        }
    }
}

package com.example.voiceassistant.engine

/** Small testable action multiplexer used by the foreground listener. */
class TriggerActionDispatcher(
    private val openAssistant: suspend () -> Unit,
    private val offlineAction: suspend (TriggerConfigRepository.DeviceAction?) -> Unit,
    private val launchApp: suspend (String?) -> Unit,
    private val captureCommand: () -> Unit,
    private val confirmOrStop: () -> Unit,
) {
    suspend fun dispatch(action: TriggerConfigRepository.AssignedAction) {
        when (action.type) {
            TriggerConfigRepository.ActionType.OPEN_ASSISTANT -> openAssistant()
            TriggerConfigRepository.ActionType.OFFLINE_DEVICE_ACTION -> offlineAction(action.deviceAction)
            TriggerConfigRepository.ActionType.LAUNCH_APP -> launchApp(action.packageName)
            TriggerConfigRepository.ActionType.CAPTURE_OFFLINE_COMMAND -> captureCommand()
            TriggerConfigRepository.ActionType.CONFIRM_OR_STOP -> confirmOrStop()
        }
    }
}

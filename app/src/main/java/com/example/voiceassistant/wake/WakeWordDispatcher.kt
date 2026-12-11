package com.example.voiceassistant.wake

import com.example.voiceassistant.engine.WakeEvent
import com.example.voiceassistant.engine.WakeTrigger

/** The single authoritative mapping from acoustic events to side-effecting service operations. */
class WakeWordDispatcher(
    private val deviceAssistantHandoff: suspend (WakeEvent) -> Unit,
    private val singleCommand: suspend (WakeEvent) -> Unit,
    private val confirmOrInterrupt: suspend (WakeEvent) -> Unit,
) {
    suspend fun dispatch(event: WakeEvent): WakeRoute = when (event.trigger) {
        WakeTrigger.BRUV, WakeTrigger.ARE_YOU_THERE -> {
            deviceAssistantHandoff(event)
            WakeRoute.DEVICE_ASSISTANT_HANDOFF
        }
        WakeTrigger.JARVIS -> {
            singleCommand(event)
            WakeRoute.ONE_SHOT_COMMAND
        }
        WakeTrigger.UNDERSTAND -> {
            confirmOrInterrupt(event)
            WakeRoute.CONFIRM_OR_INTERRUPT
        }
    }
}

enum class WakeRoute {
    DEVICE_ASSISTANT_HANDOFF,
    ONE_SHOT_COMMAND,
    CONFIRM_OR_INTERRUPT,
}

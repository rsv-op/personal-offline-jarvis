package com.example.voiceassistant.wake

import com.example.voiceassistant.engine.WakeEvent
import com.example.voiceassistant.engine.WakeTrigger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class WakeWordDispatcherTest {
    @Test fun `all four triggers take their exact service route`() = runTest {
        val calls = mutableListOf<String>()
        val dispatcher = WakeWordDispatcher(
            deviceAssistantHandoff = { calls += "handoff:${it.trigger}" },
            singleCommand = { calls += "command:${it.trigger}" },
            confirmOrInterrupt = { calls += "understand:${it.trigger}" },
        )

        assertEquals(
            WakeRoute.DEVICE_ASSISTANT_HANDOFF,
            dispatcher.dispatch(WakeEvent(WakeTrigger.BRUV, "@BRUV")),
        )
        assertEquals(
            WakeRoute.DEVICE_ASSISTANT_HANDOFF,
            dispatcher.dispatch(WakeEvent(WakeTrigger.ARE_YOU_THERE, "@ARE_YOU_THERE")),
        )
        assertEquals(
            WakeRoute.ONE_SHOT_COMMAND,
            dispatcher.dispatch(WakeEvent(WakeTrigger.JARVIS, "@JARVIS")),
        )
        assertEquals(
            WakeRoute.CONFIRM_OR_INTERRUPT,
            dispatcher.dispatch(WakeEvent(WakeTrigger.UNDERSTAND, "@UNDERSTAND")),
        )
        assertEquals(
            listOf(
                "handoff:BRUV",
                "handoff:ARE_YOU_THERE",
                "command:JARVIS",
                "understand:UNDERSTAND",
            ),
            calls,
        )
    }
}

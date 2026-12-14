package com.example.voiceassistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakeEventTest {
    @Test fun `all four exact labels map`() {
        assertEquals(WakeTrigger.BRUV, WakeTrigger.fromKeyword("@BRUV"))
        assertEquals(WakeTrigger.ARE_YOU_THERE, WakeTrigger.fromKeyword("@ARE_YOU_THERE"))
        assertEquals(WakeTrigger.JARVIS, WakeTrigger.fromKeyword("jarvis"))
        assertEquals(WakeTrigger.UNDERSTAND, WakeTrigger.fromKeyword("@UNDERSTAND"))
    }

    @Test fun `legacy and unknown labels never map`() {
        assertNull(WakeTrigger.fromKeyword("@HERETIC"))
        assertNull(WakeTrigger.fromKeyword("some other phrase"))
    }
}

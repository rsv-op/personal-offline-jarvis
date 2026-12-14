package com.example.voiceassistant.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class KeywordThresholdProjectorTest {
    @Test fun `slider replaces every per-keyword threshold and preserves tokens`() {
        val source = "▁JA R VI S :1.5 #0.25 @JARVIS\n▁UNDERSTAND :1.5 #0.25 @UNDERSTAND"
        val projected = KeywordThresholdProjector.project(source, 0.42f)
        assertEquals(
            "▁JA R VI S :1.5 #0.42 @JARVIS\n▁UNDERSTAND :1.5 #0.42 @UNDERSTAND\n",
            projected,
        )
    }

    @Test fun `threshold is bounded`() {
        val projected = KeywordThresholdProjector.project("▁B RU V :1.5 #0.25 @BRUV", 4f)
        assertEquals("▁B RU V :1.5 #0.6 @BRUV\n", projected)
    }
}

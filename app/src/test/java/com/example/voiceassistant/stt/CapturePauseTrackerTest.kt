package com.example.voiceassistant.stt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapturePauseTrackerTest {
    @Test
    fun `capture starts only when requested and no pause reason remains`() {
        val pauses = CapturePauseTracker()

        assertFalse(pauses.shouldCapture(captureRequested = false))
        assertTrue(pauses.shouldCapture(captureRequested = true))

        pauses.pause(CapturePauseReason.TTS_PLAYBACK)
        pauses.pause(CapturePauseReason.EXTERNAL_APP)
        assertFalse(pauses.shouldCapture(captureRequested = true))

        pauses.resume(CapturePauseReason.TTS_PLAYBACK)
        assertFalse(pauses.shouldCapture(captureRequested = true))

        pauses.resume(CapturePauseReason.EXTERNAL_APP)
        assertTrue(pauses.shouldCapture(captureRequested = true))
    }

    @Test
    fun `stop clears every pause so a later start can own the microphone`() {
        val pauses = CapturePauseTracker()
        pauses.pause(CapturePauseReason.ASSISTANT_HANDOFF)
        pauses.pause(CapturePauseReason.TTS_PLAYBACK)

        pauses.clear()

        assertFalse(pauses.isPaused(CapturePauseReason.ASSISTANT_HANDOFF))
        assertFalse(pauses.isPaused(CapturePauseReason.TTS_PLAYBACK))
        assertTrue(pauses.shouldCapture(captureRequested = true))
    }
}

package com.example.voiceassistant.stt

/** Reasons that temporarily prevent the shared AudioRecord from being opened. */
internal enum class CapturePauseReason {
    TTS_PLAYBACK,
    EXTERNAL_APP,
    ASSISTANT_HANDOFF,
}

/** Small synchronized policy used by AudioCaptureSource and JVM tests. */
internal class CapturePauseTracker {
    private val reasons = mutableSetOf<CapturePauseReason>()

    @Synchronized
    fun pause(reason: CapturePauseReason) {
        reasons += reason
    }

    @Synchronized
    fun resume(reason: CapturePauseReason) {
        reasons -= reason
    }

    @Synchronized
    fun shouldCapture(captureRequested: Boolean): Boolean = captureRequested && reasons.isEmpty()

    @Synchronized
    fun clear() {
        reasons.clear()
    }

    @Synchronized
    fun isPaused(reason: CapturePauseReason): Boolean = reason in reasons
}

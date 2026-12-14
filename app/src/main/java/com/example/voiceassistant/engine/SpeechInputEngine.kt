package com.example.voiceassistant.engine

/** One-shot speech input. Implementations must not hold microphone/model resources while idle. */
interface SpeechInputEngine {
    val id: String
    val displayName: String

    /** Returns a trimmed transcript, or null for silence, cancellation, or timeout. */
    suspend fun captureSingleCommand(timeoutMs: Long = 5_000L): String?

    fun release()
}

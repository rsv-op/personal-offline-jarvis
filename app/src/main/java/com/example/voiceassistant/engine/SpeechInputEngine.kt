package com.example.voiceassistant.engine

import kotlinx.coroutines.flow.Flow

/** One-shot speech input. Implementations must not hold microphone/model resources while idle. */
interface SpeechInputEngine {
    val id: String
    val displayName: String

    /** Returns a trimmed transcript, or null for silence, cancellation, or timeout. */
    suspend fun captureSingleCommand(timeoutMs: Long = 5_000L): String?

    /** Streaming audio path used by the foreground listener to avoid reopening the microphone. */
    suspend fun captureSingleCommand(
        timeoutMs: Long,
        preRoll: ShortArray,
        liveFrames: Flow<ShortArray>,
    ): String? = captureSingleCommand(timeoutMs)

    fun release()
}

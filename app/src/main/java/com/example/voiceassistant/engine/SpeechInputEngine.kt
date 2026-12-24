package com.example.voiceassistant.engine

import kotlinx.coroutines.flow.Flow

/** One-shot speech input. Implementations must not hold microphone/model resources while idle. */
interface SpeechInputEngine {
    val id: String
    val displayName: String

    /** Returns a trimmed transcript, or null for silence, cancellation, or timeout. */
    suspend fun captureSingleCommand(timeoutMs: Long = 5_000L): String?

    /**
     * One-shot path with optional live partial text. Engines without partial decoding keep the
     * default implementation and still return their final transcript normally.
     */
    suspend fun captureSingleCommand(
        timeoutMs: Long,
        onPartialTranscript: (String) -> Unit,
    ): String? = captureSingleCommand(timeoutMs)

    /** Streaming audio path used by the foreground listener to avoid reopening the microphone. */
    suspend fun captureSingleCommand(
        timeoutMs: Long,
        preRoll: ShortArray,
        liveFrames: Flow<ShortArray>,
    ): String? = captureSingleCommand(timeoutMs)

    /** Streaming path that also publishes recognized words while audio is still being captured. */
    suspend fun captureSingleCommand(
        timeoutMs: Long,
        preRoll: ShortArray,
        liveFrames: Flow<ShortArray>,
        onPartialTranscript: (String) -> Unit,
    ): String? = captureSingleCommand(timeoutMs, preRoll, liveFrames)

    fun release()
}

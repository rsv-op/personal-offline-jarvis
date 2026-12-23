package com.example.voiceassistant.engine

import android.content.Context

/** A response engine can execute deterministic commands or answer text-only questions. */
interface ResponseEngine {
    val id: String
    val displayName: String
    suspend fun respond(commandText: String, context: Context): EngineResult
}

data class EngineResult(
    val text: String,
    val handled: Boolean = true,
    val requiresConfirmation: Boolean = false,
    val engineId: String = "",
    val error: Boolean = false,
    /** True when the returned answer should be read aloud by the foreground service. */
    val shouldSpeak: Boolean = false,
)

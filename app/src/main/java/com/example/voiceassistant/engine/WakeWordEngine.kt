package com.example.voiceassistant.engine

/** A replaceable streaming wake-word runtime. All methods are called on one audio worker. */
interface WakeWordEngine {
    val id: String
    val displayName: String

    /** Loads a model from filesystem paths and replaces any previously loaded stream. */
    fun start(modelDir: String, keywordsFile: String, threshold: Float)

    /** Consumes signed 16-bit, 16 kHz mono PCM and returns at most one event per frame. */
    fun processPcm(samples: ShortArray): WakeEvent?

    /** Applies a new global keyword threshold without an APK rebuild. */
    fun updateThreshold(threshold: Float)

    fun release()
}

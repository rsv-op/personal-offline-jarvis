package com.example.voiceassistant.engine

/**
 * Acoustic PCM contract shared by wake-word implementations.
 *
 * This deliberately exposes audio-level metadata rather than text matching: implementations must
 * classify streamed microphone samples locally and return structured [WakeEvent] instances.
 */
interface AcousticWakeWordEngine : WakeWordEngine {
    /** Required input sample rate. The repository AudioCaptureSource already produces this rate. */
    val sampleRateHz: Int get() = 16_000

    /** Expected PCM encoding for processPcm: signed little-endian 16-bit mono samples. */
    val channelCount: Int get() = 1

    /** Whether the implementation can consume VOICE_RECOGNITION's far-field-tuned stream. */
    val supportsFarFieldCapture: Boolean get() = true
}

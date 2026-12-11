package com.example.voiceassistant.engine

import android.media.AudioManager
import android.media.ToneGenerator

/** A tiny acknowledgement earcon; unlike TTS this has no asynchronous model initialization. */
class EarconPlayer {
    private var toneGenerator: ToneGenerator? = null

    @Synchronized
    fun playWakeAcknowledgement() {
        stop()
        toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 65).apply {
            startTone(ToneGenerator.TONE_PROP_ACK, 150)
        }
    }

    @Synchronized
    fun stop() {
        toneGenerator?.stopTone()
        toneGenerator?.release()
        toneGenerator = null
    }
}

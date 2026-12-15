package com.example.voiceassistant.stt

import kotlin.math.sqrt

/** 16-bit PCM RMS normalizer targeting -18 dBFS and limiting peaks to 0.95 full scale. */
object PcmRmsNormalizer {
    const val TARGET_RMS = 0.12589254f // 10^(-18/20)
    const val MAX_PEAK = 0.95f

    fun normalize(frame: ShortArray): ShortArray {
        if (frame.isEmpty()) return ShortArray(0)
        var squares = 0.0
        var peak = 0
        for (sample in frame) {
            val value = sample.toInt()
            squares += value.toDouble() * value
            peak = maxOf(peak, kotlin.math.abs(value))
        }
        val rms = (sqrt(squares / frame.size) / 32768.0).toFloat()
        if (rms <= 0f || peak == 0) return frame.copyOf()
        val desiredGain = TARGET_RMS / rms
        val peakLimit = MAX_PEAK * 32768f / peak
        val gain = minOf(desiredGain, peakLimit)
        return ShortArray(frame.size) { index ->
            (frame[index] * gain).toInt().coerceIn(-32768, 32767).toShort()
        }
    }
}

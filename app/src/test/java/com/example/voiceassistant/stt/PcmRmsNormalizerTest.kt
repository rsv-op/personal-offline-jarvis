package com.example.voiceassistant.stt

import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmRmsNormalizerTest {
    @Test fun `normalization raises quiet PCM toward minus eighteen dBFS RMS`() {
        val output = PcmRmsNormalizer.normalize(ShortArray(8_000) { 1_000 })
        val rms = sqrt(output.map { it.toDouble() * it }.average()) / 32768.0
        assertEquals(PcmRmsNormalizer.TARGET_RMS.toDouble(), rms, 0.002)
    }

    @Test fun `normalization limits peaks to point nine five full scale`() {
        val input = ShortArray(1_000).also { it[0] = Short.MAX_VALUE }
        val output = PcmRmsNormalizer.normalize(input)
        val peak = output.maxOf { abs(it.toInt()) } / 32768f
        assertTrue(peak <= PcmRmsNormalizer.MAX_PEAK)
        assertTrue(peak > 0.9f)
    }
}

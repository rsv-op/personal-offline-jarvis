package com.example.voiceassistant.ui

import kotlin.math.exp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceWaveformMotionTest {
    @Test
    fun `noise gate suppresses levels at and below minus 50 dB`() {
        assertEquals(0f, waveformLevelFromDb(-60f), 0f)
        assertEquals(0f, waveformLevelFromDb(-50f), 0f)
        assertEquals(0f, waveformLevelFromDb(Float.NaN), 0f)
        assertTrue(waveformLevelFromDb(-49f) > 0f)
        assertEquals(1f, waveformLevelFromDb(-12f), 0f)
        assertEquals(1f, waveformLevelFromDb(0f), 0f)
    }

    @Test
    fun `smoothing uses the 45 millisecond attack and 180 millisecond release`() {
        assertEquals(0.045f, VoiceWaveformTuning.ATTACK_S, 0f)
        assertEquals(0.180f, VoiceWaveformTuning.RELEASE_S, 0f)

        val motion = VoiceWaveformMotion().apply { targetDb = -12f }
        motion.update(45_000_000L)
        assertEquals(1f - exp(-1f), motion.smoothedLevel, 1e-5f)

        motion.setStaticLevel(-12f)
        motion.targetDb = -60f
        repeat(2) { motion.update(90_000_000L) }
        assertEquals(exp(-1f), motion.smoothedLevel, 1e-5f)
    }

    @Test
    fun `rolling history stores smoothed samples from oldest to newest`() {
        val motion = VoiceWaveformMotion(barCount = 4).apply { targetDb = -12f }
        repeat(4) { motion.update(50_000_000L) }

        val history = motion.historySnapshot()
        assertEquals(4, history.size)
        assertTrue(history.toList().zipWithNext().all { (older, newer) -> newer > older })
        assertEquals(motion.smoothedLevel, history.last(), 1e-5f)
    }

    @Test
    fun `reduced motion displays a static snapshot without extending the rolling history`() {
        val motion = VoiceWaveformMotion(barCount = 8).apply { targetDb = -24f }
        motion.update(500_000_000L, reducedMotion = true)

        val firstSnapshot = motion.historySnapshot()
        assertTrue(firstSnapshot.all { it == firstSnapshot.first() })
        val staticLevel = firstSnapshot.first()
        motion.targetDb = -35f
        motion.update(5_000_000_000L, reducedMotion = true)

        assertTrue(motion.historySnapshot().all { it == waveformLevelFromDb(-35f) })
        assertEquals(waveformLevelFromDb(-35f), motion.smoothedLevel, 0f)
        assertTrue(staticLevel > motion.smoothedLevel)
    }

    @Test
    fun `silence drains through the release constant into gated zero`() {
        val motion = VoiceWaveformMotion().apply { targetDb = -20f }
        motion.update(180_000_000L)
        val speakingLevel = motion.smoothedLevel
        motion.targetDb = -55f
        motion.update(180_000_000L)

        assertTrue(motion.smoothedLevel < speakingLevel)
        assertTrue(motion.smoothedLevel > 0f)
        repeat(30) { motion.update(100_000_000L) }
        assertEquals(0f, motion.smoothedLevel, 1e-4f)
    }
}

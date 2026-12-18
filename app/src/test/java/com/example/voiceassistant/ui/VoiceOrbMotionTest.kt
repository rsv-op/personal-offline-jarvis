package com.example.voiceassistant.ui

import android.graphics.PathMeasure
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceOrbMotionTest {
    @Test
    fun `dB conversion applies floor gate ceiling and finite bounds`() {
        assertEquals(0f, dbToEnergy(-80f), 0f)
        assertEquals(0f, dbToEnergy(-60f), 0f)
        assertEquals(0f, dbToEnergy(-55f), 0f)
        assertEquals(1f, dbToEnergy(-12f), 0f)
        assertEquals(1f, dbToEnergy(0f), 0f)
        assertEquals(0f, dbToEnergy(Float.NaN), 0f)
        assertEquals(0f, dbToEnergy(Float.POSITIVE_INFINITY), 0f)
    }

    @Test
    fun `dB conversion is monotonic above the noise gate`() {
        val values = listOf(-54f, -48f, -36f, -24f, -12f).map(::dbToEnergy)
        assertTrue(values.all { it in 0f..1f })
        assertTrue(values.zipWithNext().all { (lower, upper) -> lower < upper })
    }

    @Test
    fun `attack is faster than release and non-listening energy settles to zero`() {
        val attack = VoiceOrbMotion().apply { targetDb = -12f }
        attack.update(50_000_000L, listening = true, responding = false, reducedMotion = false)

        val release = VoiceOrbMotion().apply { targetDb = -12f }
        repeat(100) {
            release.update(50_000_000L, listening = true, responding = false, reducedMotion = false)
        }
        val energyBeforeRelease = release.energy
        release.update(50_000_000L, listening = false, responding = false, reducedMotion = false)

        assertTrue(attack.energy > 1f - release.energy)
        assertTrue(release.energy < energyBeforeRelease)
        repeat(120) {
            release.update(50_000_000L, listening = false, responding = false, reducedMotion = false)
        }
        assertTrue(release.energy < 0.001f)
    }

    @Test
    fun `animation delta is capped at fifty milliseconds`() {
        val oversizedFrame = VoiceOrbMotion().apply { targetDb = -12f }
        val cappedFrame = VoiceOrbMotion().apply { targetDb = -12f }

        oversizedFrame.update(5_000_000_000L, listening = true, responding = false, reducedMotion = false)
        cappedFrame.update(50_000_000L, listening = true, responding = false, reducedMotion = false)

        assertEquals(cappedFrame.energy, oversizedFrame.energy, 0f)
        assertEquals(cappedFrame.phase, oversizedFrame.phase, 0f)
        assertEquals(cappedFrame.angularVelocity, oversizedFrame.angularVelocity, 0f)
        assertEquals(0.05f, oversizedFrame.elapsed, 0f)
    }

    @Test
    fun `listening and speaking spin in opposite directions with a smooth reversal`() {
        val listening = VoiceOrbMotion()
        repeat(80) {
            listening.update(50_000_000L, listening = true, responding = false, reducedMotion = false)
        }
        assertTrue(listening.angularVelocity > 0f)
        assertTrue(listening.rotation > 0f)

        val speaking = VoiceOrbMotion()
        repeat(80) {
            speaking.update(50_000_000L, listening = false, responding = true, reducedMotion = false)
        }
        assertTrue(speaking.angularVelocity < 0f)
        assertTrue(speaking.rotation < 0f)

        val reversal = VoiceOrbMotion()
        repeat(80) {
            reversal.update(50_000_000L, listening = true, responding = false, reducedMotion = false)
        }
        val velocityBeforeReversal = reversal.angularVelocity
        reversal.update(16_000_000L, listening = false, responding = true, reducedMotion = false)
        assertTrue(reversal.angularVelocity >= 0f)
        assertTrue(reversal.angularVelocity < velocityBeforeReversal)
        repeat(60) {
            reversal.update(50_000_000L, listening = false, responding = true, reducedMotion = false)
        }
        assertTrue(reversal.angularVelocity < 0f)
    }

    @Test
    fun `idle keeps wandering and reduced motion resets all continuous motion`() {
        val motion = VoiceOrbMotion().apply { targetDb = -12f }
        repeat(240) {
            motion.update(50_000_000L, listening = false, responding = false, reducedMotion = false)
        }
        val idleRotation = motion.rotation
        assertTrue(abs(motion.angularVelocity) in 0.001f..0.116f)
        assertTrue(idleRotation.isFinite())
        assertTrue(motion.elapsed > 0f)
        assertTrue(abs(motion.breathingFraction) <= 0.018f)
        assertTrue(abs(motion.centerWobbleXFraction) <= 0.009f)
        assertTrue(abs(motion.centerWobbleYFraction) <= 0.007f)

        motion.update(50_000_000L, listening = true, responding = false, reducedMotion = false)
        motion.update(16_000_000L, listening = false, responding = false, reducedMotion = true)
        assertEquals(0f, motion.energy, 0f)
        assertEquals(0f, motion.phase, 0f)
        assertEquals(0f, motion.rotation, 0f)
        assertEquals(0f, motion.angularVelocity, 0f)
        assertEquals(0f, motion.elapsed, 0f)
        assertEquals(0f, motion.breathingFraction, 0f)
        assertEquals(0f, motion.centerWobbleXFraction, 0f)
        assertEquals(0f, motion.centerWobbleYFraction, 0f)

        val geometry = VoiceBlobGeometry()
        val path = Path()
        geometry.updatePath(path, 100f, 100f, 50f, motion)
        val stablePoints = geometry.copyPointsForTest()
        motion.update(50_000_000L, listening = true, responding = false, reducedMotion = true)
        geometry.updatePath(path, 100f, 100f, 50f, motion)
        assertTrue(stablePoints.contentEquals(geometry.copyPointsForTest()))
    }

    @Test
    fun `idle path is asymmetric and changes shape without microphone energy`() {
        val motion = VoiceOrbMotion()
        val geometry = VoiceBlobGeometry()
        val path = Path()

        geometry.updatePath(path, cx = 100f, cy = 100f, radius = 50f, motion = motion)
        val restingPoints = geometry.copyPointsForTest()
        val restingRadii = radialDistances(restingPoints, 100f, 100f)
        assertTrue(restingRadii.maxOrNull()!! - restingRadii.minOrNull()!! > 0.015f * 50f)
        assertEquals(0f, motion.energy, 0f)

        repeat(50) {
            motion.update(50_000_000L, listening = false, responding = false, reducedMotion = false)
        }
        geometry.updatePath(path, cx = 100f, cy = 100f, radius = 50f, motion = motion)
        val movingPoints = geometry.copyPointsForTest()
        assertTrue(maxPointDelta(restingPoints, movingPoints) > 0.1f)
        assertTrue(maxAdjacentDistance(movingPoints) < 50f * 0.25f)
    }

    @Test
    fun `closed geometry stays finite smooth and bounded at silence speech and full energy`() {
        val geometry = VoiceBlobGeometry()
        val path = Path()
        val centerX = 100f
        val centerY = 100f
        val radius = 50f

        listOf(-60f, -34f, -12f).forEach { db ->
            val motion = VoiceOrbMotion().apply { targetDb = db }
            repeat(120) {
                motion.update(
                    deltaNanos = 50_000_000L,
                    listening = db > -60f,
                    responding = false,
                    reducedMotion = false,
                )
            }
            geometry.updatePath(path, centerX, centerY, radius, motion)
            val points = geometry.copyPointsForTest()

            assertEquals(96 * 2, points.size)
            assertTrue(points.all { it.isFinite() })
            points.indices.step(2).forEach { index ->
                val dx = points[index] - centerX
                val dy = points[index + 1] - centerY
                assertTrue(sqrt(dx * dx + dy * dy) <= radius * 1.5f)
            }
            assertTrue(maxAdjacentDistance(points) < radius * 0.25f)
            assertTrue(PathMeasure(path.asAndroidPath(), false).isClosed)
        }
    }

    private fun radialDistances(points: FloatArray, cx: Float, cy: Float): List<Float> =
        points.indices.step(2).map { index ->
            val dx = points[index] - cx
            val dy = points[index + 1] - cy
            sqrt(dx * dx + dy * dy)
        }

    private fun maxPointDelta(first: FloatArray, second: FloatArray): Float =
        first.indices.maxOf { index -> abs(first[index] - second[index]) }

    private fun maxAdjacentDistance(points: FloatArray): Float =
        (0 until points.size / 2).maxOf { pointIndex ->
            val nextIndex = (pointIndex + 1) % (points.size / 2)
            val dx = points[pointIndex * 2] - points[nextIndex * 2]
            val dy = points[pointIndex * 2 + 1] - points[nextIndex * 2 + 1]
            sqrt(dx * dx + dy * dy)
        }
}

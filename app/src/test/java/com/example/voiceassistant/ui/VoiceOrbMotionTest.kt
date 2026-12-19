package com.example.voiceassistant.ui

import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceOrbMotionTest {
    @Test
    fun `dB mapping clamps NaN and silence at the minus 60 dB floor`() {
        assertEquals(0f, dbToEnergy(Float.NaN), 0f)
        assertEquals(0f, dbToEnergy(-120f), 0f)
        assertEquals(0f, dbToEnergy(-60f), 0f)
    }

    @Test
    fun `dB mapping reaches full energy at minus 12 dB`() {
        assertEquals(1f, dbToEnergy(-12f), 1e-5f)
        assertEquals(1f, dbToEnergy(0f), 1e-5f)
    }

    @Test
    fun `dB mapping is strictly monotonic between minus 60 and minus 12 dB`() {
        var previous = dbToEnergy(-60f)
        var db = -59f
        while (db <= -12f) {
            val current = dbToEnergy(db)
            assertTrue("Expected energy($db) > energy(${db - 1f})", current > previous)
            previous = current
            db += 1f
        }
    }

    @Test
    fun `tuning uses the 2 point 4 spin and 72 percent body opacity preset`() {
        assertEquals(2.4f, OrbTuning.SPIN, 1e-5f)
        assertEquals(1.6f, OrbTuning.GAIN, 1e-5f)
        assertEquals(0.012f, OrbTuning.ATTACK_S, 1e-5f)
        assertEquals(0.110f, OrbTuning.RELEASE_S, 1e-5f)
        assertEquals(0.7f, OrbTuning.DEFORM, 1e-5f)
        assertEquals(1.0f, OrbTuning.KICK, 1e-5f)
        assertEquals(1.0f, OrbTuning.IDLE, 1e-5f)
        assertEquals(0.35f, OrbTuning.TURN_S, 1e-5f)
        assertEquals(2.5f, OrbTuning.SOFT, 1e-5f)
        assertEquals(0.72f, OrbTuning.BODY_ALPHA, 1e-5f)
        assertEquals(1.0f, OrbTuning.SIZE, 1e-5f)
        assertEquals(1.0f, (OrbTuning.BODY_ALPHA * OrbTuning.SOFT).coerceAtMost(1f), 1e-5f)
    }

    @Test
    fun `update attack kick release and delta cap follow the preset`() {
        val motion = VoiceOrbMotion().apply { targetDb = -12f }
        motion.update(
            deltaNanos = 5_000_000_000L,
            listening = true,
            responding = false,
            reduced = false,
        )
        assertEquals(0.05f, motion.elapsed, 0f)
        assertTrue(motion.energy > 0.98f)
        assertEquals(1.5f, motion.kick, 1e-5f)

        val previousEnergy = motion.energy
        motion.update(16_666_667L, listening = false, responding = false, reduced = false)
        assertTrue(motion.energy < previousEnergy)
        assertTrue(motion.kick in 0f..1.5f)
    }

    @Test
    fun `reduced motion resets energy kick phase spin and elapsed`() {
        val motion = VoiceOrbMotion().apply { targetDb = -20f }
        repeat(10) {
            motion.update(16_666_667L, listening = true, responding = false, reduced = false)
        }
        assertTrue(motion.energy > 0f)
        assertTrue(motion.kick > 0f)

        motion.update(16_666_667L, listening = true, responding = false, reduced = true)
        assertEquals(0f, motion.energy, 0f)
        assertEquals(0f, motion.kick, 0f)
        assertEquals(0f, motion.phase, 0f)
        assertEquals(0f, motion.rotation, 0f)
        assertEquals(0f, motion.angularVelocity, 0f)
        assertEquals(0f, motion.elapsed, 0f)
    }

    @Test
    fun `listening spins forward and responding eases into reverse normalized rotation`() {
        val tau = (PI * 2.0).toFloat()
        val motion = VoiceOrbMotion().apply { targetDb = -12f }
        repeat(60) {
            motion.update(16_666_667L, listening = true, responding = false, reduced = false)
        }
        assertTrue("Expected positive velocity while listening", motion.angularVelocity > 1.1f)
        assertTrue("Expected normalized rotation", motion.rotation in 0f..tau)

        val forwardVelocity = motion.angularVelocity
        motion.update(16_666_667L, listening = false, responding = true, reduced = false)
        assertTrue("Direction change should be smoothed", motion.angularVelocity >= 0f)
        assertTrue("Direction change should be smoothed", motion.angularVelocity < forwardVelocity)
        repeat(90) {
            motion.update(16_666_667L, listening = false, responding = true, reduced = false)
        }
        assertTrue("Expected negative velocity while responding", motion.angularVelocity < 0f)
        assertTrue("Expected normalized rotation", motion.rotation in 0f..tau)
    }

    @Test
    fun `geometry closes finite smooth paths at idle and peak input`() {
        val geometry = VoiceBlobGeometry()
        val motion = VoiceOrbMotion().apply { targetDb = -12f }
        val path = CloseTrackingPath()

        geometry.updatePath(path, cx = 150f, cy = 150f, radius = 60f, m = motion)
        assertFalse(path.isEmpty)
        assertEquals(1, path.closeCalls)
        assertFiniteAndBounded(geometry.copyPointsForTest(), cx = 150f, cy = 150f, maxRadius = 100f)

        repeat(20) {
            motion.update(16_666_667L, listening = true, responding = false, reduced = false)
        }
        geometry.updatePath(path, cx = 150f, cy = 150f, radius = 80f, m = motion, layer = 0.65f)
        assertFalse(path.isEmpty)
        assertEquals(2, path.closeCalls)
        val peakPoints = geometry.copyPointsForTest()
        assertTrue("Expected peak geometry to span beyond its base radius", horizontalSpan(peakPoints) > 80f)
        assertFiniteAndBounded(peakPoints, cx = 150f, cy = 150f, maxRadius = 160f)
    }

    @Test
    fun `rotation rotates the completed body without changing its layer frame`() {
        val motion = VoiceOrbMotion()
        val geometry = VoiceBlobGeometry()
        val path = Path()
        geometry.updatePath(path, 100f, 100f, 50f, motion, layer = 0.25f)
        val unrotated = geometry.copyPointsForTest()

        motion.rotation = PI.toFloat() / 2f
        geometry.updatePath(path, 100f, 100f, 50f, motion, layer = 0.25f)
        val rotated = geometry.copyPointsForTest()
        assertTrue(unrotated.indices.any { abs(unrotated[it] - rotated[it]) > 1f })
        assertFiniteAndBounded(rotated, cx = 100f, cy = 100f, maxRadius = 100f)
    }

    private class CloseTrackingPath(
        private val delegate: Path = Path(),
    ) : Path by delegate {
        var closeCalls = 0
            private set

        override fun close() {
            closeCalls++
            delegate.close()
        }
    }

    private fun horizontalSpan(points: FloatArray): Float {
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        for (index in points.indices step 2) {
            minX = minOf(minX, points[index])
            maxX = maxOf(maxX, points[index])
        }
        return maxX - minX
    }

    private fun assertFiniteAndBounded(points: FloatArray, cx: Float, cy: Float, maxRadius: Float) {
        assertEquals(96 * 2, points.size)
        assertTrue("Expected all geometry samples to be finite", points.all { it.isFinite() })
        var maxAdjacentDistance = 0f
        for (i in 0 until points.size / 2) {
            val next = (i + 1) % (points.size / 2)
            val dx = points[i * 2] - cx
            val dy = points[i * 2 + 1] - cy
            val radialDistance = sqrt(dx * dx + dy * dy)
            assertTrue("Sample $i exceeded radius $maxRadius: $radialDistance", radialDistance <= maxRadius)
            val adjacentX = points[i * 2] - points[next * 2]
            val adjacentY = points[i * 2 + 1] - points[next * 2 + 1]
            maxAdjacentDistance = maxOf(maxAdjacentDistance, sqrt(adjacentX * adjacentX + adjacentY * adjacentY))
        }
        val maxAllowedSpacing = maxRadius * 0.25f
        assertTrue(
            "Adjacent sample spacing $maxAdjacentDistance exceeded $maxAllowedSpacing",
            maxAdjacentDistance < maxAllowedSpacing,
        )
    }
}

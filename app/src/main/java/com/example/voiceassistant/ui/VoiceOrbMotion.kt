package com.example.voiceassistant.ui

import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

private const val MIN_DB = -60f
private const val MAX_DB = -12f
private const val NOISE_GATE_DB = -55f
private const val ATTACK_SECONDS = 0.032f
private const val RELEASE_SECONDS = 0.22f
private const val LISTENING_SPIN_RADIANS = 0.55f
private const val RESPONDING_SPIN_RADIANS = -0.48f
private const val SPIN_SMOOTHING_SECONDS = 0.35f
private const val POINTS = 96
private val TAU = (PI * 2.0).toFloat()

/** Maps the existing capture dBFS value into a bounded visual envelope. */
fun dbToEnergy(db: Float): Float {
    if (!db.isFinite() || db <= NOISE_GATE_DB) return 0f
    val normalized = ((db - MIN_DB) / (MAX_DB - MIN_DB)).coerceIn(0f, 1f)
    return normalized.pow(1.15f)
}

/** Mutable draw state remembered once by [HereticOrb]; it owns no microphone resources. */
class VoiceOrbMotion {
    var targetDb: Float = MIN_DB
    var energy: Float = 0f
        private set
    var phase: Float = 0f
        private set
    var rotation: Float = 0f
        private set
    var angularVelocity: Float = 0f
        private set
    var elapsed: Float = 0f
        private set

    /** Screen-space breath; fades out as live voice energy rises. */
    val breathingFraction: Float
        get() = sin(elapsed * 0.31f) * 0.018f * (1f - energy)

    /** Center-of-mass wobble fractions are measured against the canvas minimum dimension. */
    val centerWobbleXFraction: Float
        get() = sin(elapsed * 0.43f) * 0.009f * (1f - energy)

    val centerWobbleYFraction: Float
        get() = sin(elapsed * 0.29f) * 0.007f * (1f - energy)

    fun update(deltaNanos: Long, listening: Boolean, responding: Boolean, reducedMotion: Boolean) {
        if (reducedMotion) {
            energy = 0f
            phase = 0f
            rotation = 0f
            angularVelocity = 0f
            elapsed = 0f
            return
        }

        val dt = (deltaNanos / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        elapsed += dt

        val target = if (listening) dbToEnergy(targetDb) else 0f
        val tau = if (target > energy) ATTACK_SECONDS else RELEASE_SECONDS
        val alpha = 1f - exp(-dt / tau)
        energy = (energy + (target - energy) * alpha).coerceIn(0f, 1f)
        phase = (phase + dt * (0.35f + energy * 0.65f)) % TAU

        val targetSpin = when {
            listening -> LISTENING_SPIN_RADIANS
            responding -> RESPONDING_SPIN_RADIANS
            else -> sin(elapsed * 0.23f) * 0.075f + sin(elapsed * 0.11f) * 0.04f
        }
        val spinAlpha = 1f - exp(-dt / SPIN_SMOOTHING_SECONDS)
        angularVelocity += (targetSpin - angularVelocity) * spinAlpha
        rotation = (rotation + angularVelocity * dt) % TAU
    }
}

/** Reuses one Path and one point array for every frame. */
class VoiceBlobGeometry {
    private val points = FloatArray(POINTS * 2)

    fun updatePath(
        path: Path,
        cx: Float,
        cy: Float,
        radius: Float,
        motion: VoiceOrbMotion,
        layer: Int = 0,
    ) {
        val deformation = 0.048f + motion.energy * 0.17f
        val layerOffset = layer.toFloat()
        var index = 0
        while (index < POINTS) {
            val angle = index.toFloat() / POINTS * TAU + motion.rotation + layerOffset * 0.12f
            val wave =
                sin(angle * 3f + motion.phase * (0.62f + layerOffset * 0.07f) + layerOffset) * 0.46f +
                    sin(angle * 5f - motion.phase * 0.43f + layerOffset * 1.7f) * 0.31f +
                    sin(angle * 2f + motion.phase * 0.29f - layerOffset) * 0.23f
            val restingAsymmetry = sin(angle + 0.65f) * 0.32f + cos(angle * 2f - 0.4f) * 0.18f
            val livingWiggle =
                sin(angle * 3f - motion.elapsed * 0.91f + sin(motion.elapsed * 0.37f)) * 0.22f +
                    cos(angle * 4f + motion.elapsed * 0.67f) * 0.14f
            val ripple = sin(angle * 8f - motion.phase * 2.35f) * motion.energy * 0.034f
            val r = radius * (1f + (wave + restingAsymmetry + livingWiggle) * deformation + ripple)
            points[index * 2] = cx + cos(angle) * r * (1f + motion.energy * 0.025f)
            points[index * 2 + 1] = cy + sin(angle) * r * (1f - motion.energy * 0.018f)
            index += 1
        }

        path.rewind()
        index = 0
        while (index < POINTS) {
            val p0 = ((index - 1 + POINTS) % POINTS) * 2
            val p1 = index * 2
            val p2 = ((index + 1) % POINTS) * 2
            val p3 = ((index + 2) % POINTS) * 2
            val cp1x = points[p1] + (points[p2] - points[p0]) / 6f
            val cp1y = points[p1 + 1] + (points[p2 + 1] - points[p0 + 1]) / 6f
            val cp2x = points[p2] - (points[p3] - points[p1]) / 6f
            val cp2y = points[p2 + 1] - (points[p3 + 1] - points[p1 + 1]) / 6f
            if (index == 0) path.moveTo(points[p1], points[p1 + 1])
            path.cubicTo(cp1x, cp1y, cp2x, cp2y, points[p2], points[p2 + 1])
            index += 1
        }
        path.close()
    }

    /** Test-only snapshot; production drawing reuses [points] without allocating. */
    internal fun copyPointsForTest(): FloatArray = points.copyOf()
}

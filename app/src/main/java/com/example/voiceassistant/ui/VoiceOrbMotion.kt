package com.example.voiceassistant.ui

import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Tuned orb parameters (2.4x rotation / 72% body opacity preset). */
object OrbTuning {
    const val SPIN = 2.4f
    const val GAIN = 1.6f
    const val ATTACK_S = 0.012f
    const val RELEASE_S = 0.110f
    const val DEFORM = 0.7f
    const val KICK = 1.0f
    const val IDLE = 1.0f
    const val TURN_S = 0.35f
    const val SOFT = 2.5f
    const val BODY_ALPHA = 0.72f
    const val SIZE = 1.0f
}

private const val DB_FLOOR = -60f
private const val DB_SPAN = 48f
private const val POINTS = 96
private val TAU = (PI * 2.0).toFloat()

fun dbToEnergy(db: Float): Float {
    if (db.isNaN() || db <= DB_FLOOR) return 0f
    return ((db - DB_FLOOR) / DB_SPAN).coerceIn(0f, 1f).pow(0.9f)
}

class VoiceOrbMotion {
    var targetDb = -60f
    var energy = 0f
        private set
    var kick = 0f
        private set
    var phase = 0f
        private set
    var rotation = 0f
        internal set
    var angularVelocity = 0f
        private set
    var elapsed = 0f
        internal set

    fun update(deltaNanos: Long, listening: Boolean, responding: Boolean, reduced: Boolean) {
        if (reduced) {
            energy = 0f
            kick = 0f
            phase = 0f
            rotation = 0f
            angularVelocity = 0f
            elapsed = 0f
            return
        }

        val dt = (deltaNanos / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        elapsed += dt
        val target = if (listening) {
            (dbToEnergy(targetDb) * OrbTuning.GAIN).coerceAtMost(1f)
        } else {
            0f
        }
        val previousEnergy = energy
        val tau = if (target > energy) OrbTuning.ATTACK_S else OrbTuning.RELEASE_S
        energy = (energy + (target - energy) * (1f - exp(-dt / tau))).coerceIn(0f, 1f)
        kick = min(
            1.5f,
            kick * exp(-dt / 0.12f) + max(0f, energy - previousEnergy) * 14f * OrbTuning.KICK,
        )
        phase = (phase + dt * (0.35f + energy * 1.6f + kick * 2.2f)) % TAU

        val spin = OrbTuning.SPIN * when {
            listening -> 0.55f
            responding -> -0.48f
            else -> sin(elapsed * 0.23f) * 0.075f + sin(elapsed * 0.11f) * 0.04f
        }
        angularVelocity += (spin - angularVelocity) * (1f - exp(-dt / OrbTuning.TURN_S))
        rotation = ((rotation + angularVelocity * dt) % TAU + TAU) % TAU
    }
}

class VoiceBlobGeometry {
    private val pts = FloatArray(POINTS * 2)

    fun updatePath(
        path: Path,
        cx: Float,
        cy: Float,
        radius: Float,
        m: VoiceOrbMotion,
        layer: Float = 0f,
    ) {
        val energy = m.energy
        val deformation = (0.06f + energy * 0.42f + m.kick * 0.06f) * OrbTuning.DEFORM
        for (i in 0 until POINTS) {
            val angle = i.toFloat() / POINTS * TAU + layer * 0.12f
            val wave =
                sin(angle * 3f + m.phase * (0.62f + layer * 0.07f) + layer) * 0.46f +
                    sin(angle * 5f - m.phase * 0.43f + layer * 1.7f) * 0.31f +
                    sin(angle * 2f + m.phase * 0.29f - layer) * 0.23f
            val resting = sin(angle + 0.65f) * 0.32f + cos(angle * 2f - 0.4f) * 0.18f
            val wiggle = (
                sin(angle * 3f - m.elapsed * 0.91f + sin(m.elapsed * 0.37f)) * 0.22f +
                    cos(angle * 4f + m.elapsed * 0.67f) * 0.14f
                ) * OrbTuning.IDLE
            val ripple =
                sin(angle * 8f - m.phase * 2.35f) * (energy * 0.07f + m.kick * 0.03f) +
                    sin(angle * 6f + m.phase * 1.9f) * energy * 0.05f
            val radialDistance = radius * (1f + (wave + resting + wiggle) * deformation + ripple)
            val rotatedAngle = angle + m.rotation
            pts[i * 2] = cx + cos(rotatedAngle) * radialDistance * (1f + energy * 0.03f)
            pts[i * 2 + 1] = cy + sin(rotatedAngle) * radialDistance * (1f - energy * 0.02f)
        }

        path.rewind()
        for (i in 0 until POINTS) {
            val p0 = ((i - 1 + POINTS) % POINTS) * 2
            val p1 = i * 2
            val p2 = ((i + 1) % POINTS) * 2
            val p3 = ((i + 2) % POINTS) * 2
            if (i == 0) path.moveTo(pts[p1], pts[p1 + 1])
            path.cubicTo(
                pts[p1] + (pts[p2] - pts[p0]) / 6f,
                pts[p1 + 1] + (pts[p2 + 1] - pts[p0 + 1]) / 6f,
                pts[p2] - (pts[p3] - pts[p1]) / 6f,
                pts[p2 + 1] - (pts[p3 + 1] - pts[p1 + 1]) / 6f,
                pts[p2],
                pts[p2 + 1],
            )
        }
        path.close()
    }

    /** Test-only snapshot; the renderer reuses [pts] without allocating. */
    internal fun copyPointsForTest(): FloatArray = pts.copyOf()
}

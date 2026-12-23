package com.example.voiceassistant.ui

import kotlin.math.exp

internal object VoiceWaveformTuning {
    const val NOISE_GATE_DB = -50f
    const val MAX_DB = -12f
    const val ATTACK_S = 0.045f
    const val RELEASE_S = 0.180f
    const val BAR_COUNT = 40
    const val SAMPLE_INTERVAL_S = 0.050f
}

internal fun waveformLevelFromDb(db: Float): Float {
    if (!db.isFinite() || db <= VoiceWaveformTuning.NOISE_GATE_DB) return 0f
    return ((db - VoiceWaveformTuning.NOISE_GATE_DB) /
        (VoiceWaveformTuning.MAX_DB - VoiceWaveformTuning.NOISE_GATE_DB)).coerceIn(0f, 1f)
}

/** Time-smoothed envelope plus a fixed-size chronological history for the Voice tab bars. */
internal class VoiceWaveformMotion(
    val barCount: Int = VoiceWaveformTuning.BAR_COUNT,
    private val sampleIntervalSeconds: Float = VoiceWaveformTuning.SAMPLE_INTERVAL_S,
) {
    private val history = FloatArray(barCount)
    private var nextWriteIndex = 0
    private var sampleAccumulator = 0f

    var targetDb: Float = -60f
        set(value) { field = if (value.isFinite()) value else -60f }

    var smoothedLevel: Float = 0f
        private set

    init {
        require(barCount > 0) { "Waveform needs at least one bar" }
        require(sampleIntervalSeconds > 0f) { "Waveform sample interval must be positive" }
    }

    fun update(deltaNanos: Long, reducedMotion: Boolean = false) {
        if (reducedMotion) {
            setStaticLevel(targetDb)
            return
        }

        val dt = (deltaNanos / 1_000_000_000f).coerceIn(0.001f, 0.1f)
        val target = waveformLevelFromDb(targetDb)
        val timeConstant = if (target > smoothedLevel) {
            VoiceWaveformTuning.ATTACK_S
        } else {
            VoiceWaveformTuning.RELEASE_S
        }
        val amount = 1f - exp(-dt / timeConstant)
        smoothedLevel = (smoothedLevel + (target - smoothedLevel) * amount).coerceIn(0f, 1f)

        sampleAccumulator += dt
        while (sampleAccumulator >= sampleIntervalSeconds) {
            history[nextWriteIndex] = smoothedLevel
            nextWriteIndex = (nextWriteIndex + 1) % barCount
            sampleAccumulator -= sampleIntervalSeconds
        }
    }

    /** Static reduced-motion display: a level snapshot without a moving history or frame loop. */
    fun setStaticLevel(db: Float) {
        targetDb = db
        smoothedLevel = waveformLevelFromDb(targetDb)
        history.fill(smoothedLevel)
        nextWriteIndex = 0
        sampleAccumulator = 0f
    }

    /** Returns the circular history oldest-to-newest for drawing and deterministic tests. */
    fun historySnapshot(): FloatArray = FloatArray(barCount) { index ->
        history[(nextWriteIndex + index) % barCount]
    }
}

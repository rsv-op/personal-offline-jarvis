package com.example.voiceassistant.engine

/** Applies the live global sensitivity to per-keyword thresholds without changing source assets. */
object KeywordThresholdProjector {
    private val threshold = Regex("#[0-9]+(?:\\.[0-9]+)?")

    fun project(source: String, value: Float): String {
        val safe = value.coerceIn(0.10f, 0.60f)
        return source.trimEnd('\r', '\n').lineSequence().joinToString("\n", postfix = "\n") { line ->
            line.replace(threshold, "#$safe")
        }
    }
}

package com.example.voiceassistant.engine

import java.util.Locale

/**
 * Repairs small STT errors before the repository's deterministic IntentRouter sees text.
 * Only the device noun is fuzzy-matched; on/off polarity remains deterministic.
 */
object FlashlightPhraseNormalizer {
    private val deviceNouns = setOf("flashlight", "torch")

    fun normalize(input: String): String {
        return input.trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9' ]+"), " ")
            .split(Regex("\\s+"))
            .filter(String::isNotBlank)
            .joinToString(" ") { word ->
                if (word in deviceNouns || isFlashlightTypo(word)) "flashlight" else word
            }
    }

    private fun isFlashlightTypo(word: String): Boolean {
        if (word.length !in 8..11) return false
        if (word == "flashlight") return true
        // A two-edit allowance covers common transpositions such as "flaslighr".
        return boundedDamerauLevenshtein(word, "flashlight", maxDistance = 2) <= 2
    }

    /** Allocation-light bounded Damerau-Levenshtein, including adjacent transposition. */
    internal fun boundedDamerauLevenshtein(a: String, b: String, maxDistance: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > maxDistance) return maxDistance + 1
        var previousPrevious = IntArray(b.length + 1)
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            var rowMinimum = i
            for (j in 1..b.length) {
                val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                var value = minOf(substitution, previous[j] + 1, current[j - 1] + 1)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    value = minOf(value, previousPrevious[j - 2] + 1)
                }
                current[j] = value
                rowMinimum = minOf(rowMinimum, value)
            }
            if (rowMinimum > maxDistance) return maxDistance + 1
            previousPrevious = previous
            previous = current
        }
        return previous[b.length]
    }
}

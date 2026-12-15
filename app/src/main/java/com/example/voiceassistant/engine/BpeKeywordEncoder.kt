package com.example.voiceassistant.engine

import java.io.File

/** Greedy longest-token encoder matching scripts/verify_keywords.py. */
class BpeKeywordEncoder(private val tokensFile: File) {
    data class Result(val normalizedPhrase: String, val tokens: List<String>, val error: String? = null) {
        val isValid: Boolean get() = error == null && tokens.isNotEmpty()
    }

    fun encode(phrase: String): Result {
        val normalized = phrase.trim().uppercase().split(Regex("\\s+")).filter(String::isNotBlank)
            .joinToString("") { "▁$it" }
        if (normalized.isEmpty()) return Result(normalized, emptyList(), "Enter a wake phrase")
        if (!tokensFile.isFile) return Result(normalized, emptyList(), "tokens.txt is missing: ${tokensFile.absolutePath}")
        val vocabulary = runCatching {
            tokensFile.useLines { lines -> lines.mapNotNull { it.trim().split(Regex("\\s+")).firstOrNull() }.toSet() }
        }.getOrElse { return Result(normalized, emptyList(), "Could not read tokens.txt: ${it.message}") }
        if (vocabulary.isEmpty()) return Result(normalized, emptyList(), "tokens.txt contains no tokens")
        val byLength = vocabulary.sortedByDescending(String::length)
        val pieces = mutableListOf<String>()
        var offset = 0
        while (offset < normalized.length) {
            val match = byLength.firstOrNull { normalized.startsWith(it, offset) }
                ?: return Result(normalized, pieces, "No token matches: ${normalized.substring(offset)}")
            pieces += match
            offset += match.length
        }
        return Result(normalized, pieces)
    }
}

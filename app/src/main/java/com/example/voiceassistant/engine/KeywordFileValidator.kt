package com.example.voiceassistant.engine

import java.io.File

/** Fail-fast validation for the exact four-trigger allow-list and its BPE tokens. */
object KeywordFileValidator {
    fun validate(keywords: File, tokens: File? = null) {
        val lines = keywords.readLines().map(String::trim).filter { it.isNotEmpty() }
        require(lines.size == 4) { "keywords.txt must contain exactly four triggers" }
        val labels = mutableSetOf<String>()
        val vocabulary = tokens?.takeIf { it.isFile }?.useLines { tokenLines ->
            tokenLines.mapNotNull { it.trim().split(Regex("\\s+")).firstOrNull() }.toSet()
        } ?: emptySet()
        lines.forEach { line ->
            val parts = line.split(Regex("\\s+"))
            val label = parts.firstOrNull { it.startsWith("@") }?.removePrefix("@")
                ?: throw IllegalArgumentException("Every keyword needs an @ trigger label")
            require(WakeTrigger.fromKeyword(label) != null) { "Unsupported trigger: $label" }
            require(labels.add(label)) { "Duplicate trigger: $label" }
            require(parts.contains(":1.5")) { "$label must use :1.5 boosting" }
            val threshold = parts.firstOrNull { it.startsWith("#") }?.removePrefix("#")?.toFloatOrNull()
            require(threshold != null && threshold in 0.10f..0.60f) { "$label has an invalid threshold" }
            val tokenParts = parts.takeWhile { !it.startsWith(":") && !it.startsWith("#") && !it.startsWith("@") }
            require(tokenParts.isNotEmpty()) { "$label has no BPE tokens" }
            if (vocabulary.isNotEmpty()) {
                val missing = tokenParts.filterNot(vocabulary::contains)
                require(missing.isEmpty()) { "$label uses tokens absent from tokens.txt: $missing" }
            }
        }
        require(labels.mapNotNull(WakeTrigger::fromKeyword).toSet() == WakeTrigger.entries.toSet()) {
            "The trigger allow-list is incomplete"
        }
    }
}

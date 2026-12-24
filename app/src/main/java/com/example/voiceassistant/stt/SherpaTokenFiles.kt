package com.example.voiceassistant.stt

import java.io.File
import java.util.Locale

/** Shared selection rules for sherpa-onnx token vocabularies. */
object SherpaTokenFiles {
    private const val PREFIXED_SUFFIX = "-tokens.txt"

    fun isTokenFileName(name: String): Boolean {
        val normalized = name.lowercase(Locale.ROOT)
        return normalized == "tokens.txt" ||
            (normalized.length > PREFIXED_SUFFIX.length && normalized.endsWith(PREFIXED_SUFFIX))
    }

    /**
     * Selects a deterministic vocabulary name from one model directory. An exact
     * `tokens.txt` wins; otherwise prefixed files such as `base.en-tokens.txt` are
     * considered in case-insensitive lexical order.
     */
    fun selectTokenFileName(names: Iterable<String>): String? = names
        .filter(::isTokenFileName)
        .minWithOrNull(
            compareBy<String> { if (it.equals("tokens.txt", ignoreCase = true)) 0 else 1 }
                .thenBy { it.lowercase(Locale.ROOT) }
                .thenBy { it },
        )

    /** Finds the same preferred filename recursively for STT initialization and recognition. */
    fun find(directory: File): File? {
        if (!directory.isDirectory) return null
        return directory.walkTopDown()
            .filter { it.isFile && isTokenFileName(it.name) }
            .minWithOrNull(
                compareBy<File> { tokenPriority(it, directory) }
                    .thenBy { it.relativeTo(directory).invariantSeparatorsPath.lowercase(Locale.ROOT) }
                    .thenBy { it.relativeTo(directory).invariantSeparatorsPath },
            )
    }

    fun isUsable(file: File): Boolean = file.isFile && file.length() > 0L && runCatching {
        file.useLines { lines -> lines.any { it.isNotBlank() } }
    }.getOrDefault(false)

    private fun tokenPriority(file: File, root: File): Int {
        val exact = file.name.equals("tokens.txt", ignoreCase = true)
        val isRootFile = file.parentFile == root
        return when {
            isRootFile && exact -> 0
            isRootFile -> 1
            exact -> 2
            else -> 3
        }
    }
}

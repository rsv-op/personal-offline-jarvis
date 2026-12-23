package com.example.voiceassistant.stt

import java.io.File

/** Filename-based detection for sherpa-onnx offline model families. */
enum class SherpaSttArchitecture { WHISPER, MOONSHINE, TRANSDUCER }

object SherpaSttModelArchitecture {
    fun detect(directory: File): SherpaSttArchitecture? {
        if (!directory.isDirectory) return null
        val tokens = SherpaTokenFiles.find(directory) ?: return null
        if (!SherpaTokenFiles.isUsable(tokens)) return null
        val files = directory.walkTopDown().filter(File::isFile).toList()
        fun find(predicate: (String) -> Boolean) = files.firstOrNull { predicate(it.name.lowercase()) }
        val preprocess = find { it == "preprocess.onnx" }
        val encode = find { it.startsWith("encode") && it.endsWith(".onnx") }
        val uncached = find { it.startsWith("uncached_decode") && it.endsWith(".onnx") }
        val cached = find { it.startsWith("cached_decode") && it.endsWith(".onnx") }
        if (preprocess != null && encode != null && uncached != null && cached != null) return SherpaSttArchitecture.MOONSHINE
        val encoder = find { it.contains("encoder") && it.endsWith(".onnx") }
        val decoder = find { it.contains("decoder") && it.endsWith(".onnx") }
        if (encoder != null && decoder != null && find { it.startsWith("joiner") && it.endsWith(".onnx") } != null) {
            return SherpaSttArchitecture.TRANSDUCER
        }
        if (encoder != null && decoder != null) return SherpaSttArchitecture.WHISPER
        return null
    }

    /**
     * The official sherpa streaming Zipformer ONNX files encode their chunk contract in the
     * filenames (for example `encoder-...-chunk-16-left-128.int8.onnx`). These must be opened
     * with OnlineRecognizer; OfflineRecognizer rejects this streaming graph.
     */
    fun isStreamingTransducer(directory: File): Boolean {
        if (detect(directory) != SherpaSttArchitecture.TRANSDUCER) return false
        val names = directory.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".onnx", ignoreCase = true) }
            .map { it.name.lowercase() }
            .toList()
        fun hasChunked(prefix: String) = names.any { it.startsWith(prefix) && "-chunk-" in it }
        return hasChunked("encoder") && hasChunked("decoder") && hasChunked("joiner")
    }
}

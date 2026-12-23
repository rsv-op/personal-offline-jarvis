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
}

package com.example.voiceassistant.engine

import java.util.Locale

/** Shared extension classifier used by SAF scanning/import and JVM tests. */
object ModelFileClassifier {
    fun classify(name: String, siblings: Set<String> = emptySet()): ModelFileKind? {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            lower == "keywords.txt" -> ModelFileKind.KEYWORDS
            lower.endsWith(".zip") -> ModelFileKind.SHERPA_ARCHIVE
            lower.endsWith(".bin") -> ModelFileKind.WHISPER_BIN
            lower.endsWith(".gguf") -> ModelFileKind.GGUF
            lower.endsWith(".litertlm") -> ModelFileKind.LITE_RT_LM
            lower.endsWith(".tflite") -> ModelFileKind.TFLITE
            lower.endsWith(".onnx") -> if (siblings.any { it.equals("keywords.txt", true) })
                ModelFileKind.KWS_ONNX else ModelFileKind.STT_ONNX
            else -> null
        }
    }
}

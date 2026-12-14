package com.example.voiceassistant.engine

import android.content.Context
import java.io.File
import java.security.MessageDigest

/** Materializes compressed assets because sherpa-onnx's file API needs real paths. */
class KwsAssetInstaller(private val context: Context) {
    private val destination = File(context.filesDir, "models/kws-bundled")

    fun installBundled(): File {
        check(destination.isDirectory || destination.mkdirs()) {
            "Could not create bundled KWS directory: ${destination.absolutePath}"
        }
        copyAssetDirectory("kws", destination)
        val requiredFiles = listOf(
            "tokens.txt",
            "keywords.txt",
            "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
            "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
        )
        requiredFiles.forEach { name ->
            val file = File(destination, name)
            check(file.isFile && file.length() > 0L) {
                "Bundled KWS asset is missing or empty: ${file.absolutePath}"
            }
        }
        return destination
    }

    fun bundledKeywords(): File = File(destination, "keywords.txt")

    private fun copyAssetDirectory(assetPath: String, targetDirectory: File) {
        val children = context.assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            val fileName = assetPath.substringAfterLast('/')
            if (!isRequiredAsset(fileName)) return
            val target = File(targetDirectory, fileName)
            context.assets.open(assetPath).use { input ->
                val digest = MessageDigest.getInstance("SHA-256")
                val bytes = input.readBytes()
                val hash = digest.digest(bytes).joinToString("") { "%02x".format(it) }
                val marker = File(targetDirectory, ".$fileName.sha256")
                if (!target.exists() || marker.readTextOrNull() != hash) {
                    val temporary = File(targetDirectory, ".$fileName.tmp")
                    temporary.writeBytes(bytes)
                    if (!temporary.renameTo(target)) {
                        temporary.copyTo(target, overwrite = true)
                        temporary.delete()
                    }
                    marker.writeText(hash)
                }
            }
            return
        }
        targetDirectory.mkdirs()
        children.forEach { child ->
            if (child != "test_wavs" && child != "keywords_raw.txt") {
                copyAssetDirectory("$assetPath/$child", File(targetDirectory, child))
            }
        }
    }

    private fun isRequiredAsset(name: String): Boolean =
        name == "tokens.txt" || name == "keywords.txt" || name == "bpe.model" ||
            (name.endsWith(".onnx") &&
                (name.startsWith("encoder-") || name.startsWith("decoder-") || name.startsWith("joiner-")))

    private fun File.readTextOrNull(): String? = runCatching { readText() }.getOrNull()
}

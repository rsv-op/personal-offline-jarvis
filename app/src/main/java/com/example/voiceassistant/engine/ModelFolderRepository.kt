package com.example.voiceassistant.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.example.voiceassistant.generation.llama.LlamaModelStore
import com.example.voiceassistant.stt.SherpaOnnxModelStore
import com.example.voiceassistant.stt.SherpaSttModelArchitecture
import com.example.voiceassistant.stt.SherpaTokenFiles
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ModelFileKind(val label: String) {
    KWS_ONNX("KWS model part"),
    STT_ONNX("STT model part"),
    SHERPA_ARCHIVE("Sherpa-ONNX .zip archive"),
    WHISPER_BIN("Whisper.cpp model (.bin)"),
    KEYWORDS("Wake phrases"),
    GGUF("llama.cpp model"),
    LITE_RT_LM("LiteRT-LM model"),
    TFLITE("TFLite model"),
}

data class ModelFileItem(
    val uri: String,
    val parentUri: String,
    val name: String,
    val relativePath: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val kind: ModelFileKind,
    val active: Boolean = false,
)

data class ActivationResult(val message: String, val reconfigureListener: Boolean)

/** SAF folder linking, import and private activation shared by both Compose pages. */
class ModelFolderRepository(private val context: Context) {
    private val appContext = context.applicationContext
    private val settings = EngineSettings(appContext)
    private val activationPrefs = appContext.getSharedPreferences("jarvis_model_activation", Context.MODE_PRIVATE)

    suspend fun linkFolder(treeUri: Uri): List<ModelFileItem> = withContext(Dispatchers.IO) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            appContext.contentResolver.takePersistableUriPermission(treeUri, flags)
        } catch (_: SecurityException) {
            // Some document providers are read-only; retain durable read access and surface write errors later.
            appContext.contentResolver.takePersistableUriPermission(
                treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        settings.update { it.copy(linkedTreeUri = treeUri.toString()) }
        listFilesInternal()
    }

    suspend fun listFiles(): List<ModelFileItem> = withContext(Dispatchers.IO) { listFilesInternal() }

    private fun listFilesInternal(): List<ModelFileItem> {
        val root = linkedRoot() ?: return emptyList()
        val found = mutableListOf<ModelFileItem>()
        scan(root, "", 0, found)
        return found.sortedWith(compareBy<ModelFileItem> { it.kind.ordinal }.thenBy { it.relativePath.lowercase() })
            .map { item -> item.copy(active = isActive(item)) }
    }

    private fun scan(
        directory: DocumentFile,
        prefix: String,
        depth: Int,
        output: MutableList<ModelFileItem>,
    ) {
        if (depth > 3 || output.size >= 500) return
        val children = runCatching { directory.listFiles() }.getOrDefault(emptyArray())
        val siblingNames = children.mapNotNull(DocumentFile::getName).toSet()
        children.forEach { child ->
            val name = child.name ?: return@forEach
            if (child.isDirectory) {
                scan(child, if (prefix.isEmpty()) name else "$prefix/$name", depth + 1, output)
            } else if (child.isFile) {
                val kind = kindOf(name, siblingNames) ?: return@forEach
                output += ModelFileItem(
                    uri = child.uri.toString(),
                    parentUri = directory.uri.toString(),
                    name = name,
                    relativePath = if (prefix.isEmpty()) name else "$prefix/$name",
                    sizeBytes = child.length(),
                    lastModified = child.lastModified(),
                    kind = kind,
                )
            }
        }
    }

    suspend fun pullIntoFolder(sourceUri: Uri): List<ModelFileItem> = withContext(Dispatchers.IO) {
        val root = linkedRoot() ?: throw IllegalStateException("Select a device folder first")
        val originalName = displayName(sourceUri) ?: "imported-model"
        require(kindOf(originalName, emptySet()) != null || originalName.endsWith(".onnx", true)) {
            "Choose .onnx, .zip (Sherpa-ONNX), .bin (Whisper.cpp), .litertlm, .tflite, .gguf or keywords.txt"
        }
        val safeName = originalName.replace(Regex("[^A-Za-z0-9._() -]"), "_").take(120).ifBlank { "model-file" }
        val uniqueName = uniqueName(root, safeName)
        val destination = root.createFile("application/octet-stream", uniqueName)
            ?: throw IllegalStateException("The linked folder is not writable")
        try {
            val input = appContext.contentResolver.openInputStream(sourceUri)
                ?: throw IllegalArgumentException("Could not open the selected file")
            val output = appContext.contentResolver.openOutputStream(destination.uri, "w")
                ?: throw IllegalStateException("Could not create the destination file")
            input.use { source ->
                output.use { target ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_IMPORT_BYTES) { "File exceeds the 4 GB import limit" }
                        target.write(buffer, 0, count)
                    }
                }
            }
            require(destination.length() > 0L) { "The pulled file is empty" }
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
        listFilesInternal()
    }

    suspend fun activate(item: ModelFileItem): ActivationResult = withContext(Dispatchers.IO) {
        val source = DocumentFile.fromSingleUri(appContext, Uri.parse(item.uri))
            ?: throw IllegalArgumentException("The selected document is no longer available")
        when (item.kind) {
            ModelFileKind.KEYWORDS -> {
                val directory = privateDirectory("kws-keywords")
                val target = File(directory, "keywords.txt")
                copyDocument(source, target)
                val kwsDirectory = settings.read().activeKwsDirectory?.let(::File)
                    ?: KwsAssetInstaller(appContext).installBundled()
                KeywordFileValidator.validate(target, File(kwsDirectory, "tokens.txt"))
                settings.update { it.copy(activeKeywordsFile = target.absolutePath) }
                markActive("keywords", item.uri)
                ActivationResult("${item.name} activated for the next KWS stream.", true)
            }
            ModelFileKind.KWS_ONNX, ModelFileKind.STT_ONNX -> {
                val parent = findDocument(linkedRoot(), item.parentUri)
                    ?: throw IllegalArgumentException("The model's parent folder is unavailable")
                val isKws = item.kind == ModelFileKind.KWS_ONNX
                val directory = privateDirectory(if (isKws) "kws-imported" else "stt-imported")
                directory.deleteRecursively()
                directory.mkdirs()
                copySherpaFamily(parent, directory, includeKeywords = isKws)
                val keywords = File(directory, "keywords.txt")
                if (isKws) KeywordFileValidator.validate(keywords, File(directory, "tokens.txt"))
                settings.update {
                    if (isKws) it.copy(
                        activeKwsDirectory = directory.absolutePath,
                        activeKeywordsFile = keywords.absolutePath,
                        wakeWordEngineId = "sherpa-kws",
                    ) else it.copy(
                        activeSttDirectory = directory.absolutePath,
                        speechInputEngineId = "sherpa-command",
                    )
                }
                markActive(if (isKws) "kws" else "stt", item.uri)
                ActivationResult(
                    if (isKws) "Imported KWS model activated." else "Imported one-shot STT model activated.",
                    isKws,
                )
            }
            ModelFileKind.SHERPA_ARCHIVE -> {
                val path = SherpaOnnxModelStore(appContext).importModelArchive(Uri.parse(item.uri))
                settings.update { it.copy(activeSttDirectory = path, speechInputEngineId = "sherpa-command") }
                markActive("stt", item.uri)
                ActivationResult("${item.name} imported and activated for Sherpa-ONNX speech input.", false)
            }
            ModelFileKind.WHISPER_BIN -> {
                val directory = privateDirectory("stt-whisper")
                val target = File(directory, "whisper-model.bin")
                copyDocument(source, target)
                settings.update { it.copy(activeSttDirectory = target.absolutePath, speechInputEngineId = "whisper-cpp") }
                markActive("stt", item.uri)
                ActivationResult("${item.name} activated for Whisper.cpp speech input.", false)
            }
            ModelFileKind.GGUF -> {
                val path = LlamaModelStore(appContext).importModel(Uri.parse(item.uri))
                settings.update { it.copy(activeLocalModel = path, responseEngineId = "local-model") }
                markActive("local", item.uri)
                ActivationResult("GGUF imported. It loads only when a question needs it.", false)
            }
            ModelFileKind.LITE_RT_LM, ModelFileKind.TFLITE -> {
                val directory = privateDirectory("local-generative")
                val target = File(directory, item.name)
                copyDocument(source, target)
                settings.update {
                    it.copy(activeLocalModel = target.absolutePath, responseEngineId = "local-model")
                }
                markActive("local", item.uri)
                ActivationResult("${item.name} activated; a compatible LocalTextBackend is required.", false)
            }
        }
    }

    fun useBundledKws() {
        settings.update { it.copy(activeKwsDirectory = null, activeKeywordsFile = null) }
        activationPrefs.edit().remove("kws").remove("keywords").apply()
    }

    private fun copySherpaFamily(parent: DocumentFile, target: File, includeKeywords: Boolean) {
        val children = parent.listFiles()
        val tokenFileName = SherpaTokenFiles.selectTokenFileName(
            children.filter { it.isFile }.mapNotNull(DocumentFile::getName),
        )
        children.forEach { child ->
            val name = child.name ?: return@forEach
            val isTokenFile = child.isFile && name == tokenFileName
            val required = isTokenFile ||
                (includeKeywords && name == "keywords.txt") || name.endsWith(".onnx", ignoreCase = true)
            if (child.isFile && required) {
                val destinationName = if (isTokenFile) "tokens.txt" else name
                copyDocument(child, File(target, destinationName))
            }
        }
        val tokens = File(target, "tokens.txt")
        require(SherpaTokenFiles.isUsable(tokens)) { "The model folder has no non-empty tokens.txt" }
        if (includeKeywords) {
            listOf("encoder-", "decoder-", "joiner-").forEach { prefix ->
                require(target.listFiles()?.any { it.name.startsWith(prefix) && it.length() > 0 } == true) {
                    "The KWS folder is missing a non-empty $prefix*.onnx file"
                }
            }
            require(File(target, "keywords.txt").isFile) { "KWS folder has no keywords.txt" }
        } else {
            require(SherpaSttModelArchitecture.detect(target) != null) {
                "The folder does not contain a supported sherpa-onnx Whisper, Moonshine, or transducer model"
            }
        }
    }

    private fun copyDocument(source: DocumentFile, target: File) {
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, ".${target.name}.part")
        temporary.delete()
        try {
            val input = appContext.contentResolver.openInputStream(source.uri)
                ?: throw IllegalArgumentException("Could not read ${source.name}")
            input.use { stream ->
                temporary.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_IMPORT_BYTES) { "${source.name} exceeds the 4 GB import limit" }
                        output.write(buffer, 0, count)
                    }
                }
            }
            require(temporary.length() > 0) { "${source.name} is empty" }
            if (!temporary.renameTo(target)) temporary.copyTo(target, overwrite = true)
            temporary.delete()
        } finally {
            temporary.delete()
        }
    }

    private fun linkedRoot(): DocumentFile? = settings.read().linkedTreeUri
        ?.let { DocumentFile.fromTreeUri(appContext, Uri.parse(it)) }
        ?.takeIf { it.isDirectory }

    private fun findDocument(root: DocumentFile?, uri: String): DocumentFile? {
        if (root == null) return null
        if (root.uri.toString() == uri) return root
        root.listFiles().forEach { child ->
            if (child.uri.toString() == uri) return child
            if (child.isDirectory) findDocument(child, uri)?.let { return it }
        }
        return null
    }

    private fun privateDirectory(name: String) = File(appContext.filesDir, "models/$name").apply { mkdirs() }

    private fun markActive(kind: String, uri: String) {
        activationPrefs.edit().putString(kind, uri).apply()
    }

    private fun isActive(item: ModelFileItem): Boolean = when (item.kind) {
        ModelFileKind.KWS_ONNX -> activationPrefs.getString("kws", null) == item.uri
        ModelFileKind.STT_ONNX, ModelFileKind.SHERPA_ARCHIVE, ModelFileKind.WHISPER_BIN ->
            activationPrefs.getString("stt", null) == item.uri
        ModelFileKind.KEYWORDS -> activationPrefs.getString("keywords", null) == item.uri
        else -> activationPrefs.getString("local", null) == item.uri
    }

    private fun uniqueName(root: DocumentFile, name: String): String {
        val existing = root.listFiles().mapNotNull(DocumentFile::getName).toSet()
        if (name !in existing) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        var index = 2
        while ("$stem ($index)$extension" in existing) index++
        return "$stem ($index)$extension"
    }

    private fun displayName(uri: Uri): String? = appContext.contentResolver.query(
        uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
    )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    private fun kindOf(name: String, siblings: Set<String>): ModelFileKind? =
        ModelFileClassifier.classify(name, siblings)

    private companion object {
        const val MAX_IMPORT_BYTES = 4_000_000_000L
    }
}

package com.example.voiceassistant.engine

import android.content.Context
import com.example.voiceassistant.generation.llama.LlamaLocalTextGenerator
import com.example.voiceassistant.generation.llama.LlamaModelStore
import com.example.voiceassistant.memory.MemoryBudget
import com.example.voiceassistant.nlp.AppIntent
import com.example.voiceassistant.nlp.IntentRouter
import java.io.File

/** Pluggable local-model boundary. A backend is selected by the active file extension. */
fun interface LocalTextBackend {
    suspend fun generate(commandText: String, modelPath: String): String
}

class LocalModelAdapterEngine(
    context: Context,
    private val deterministic: DeterministicRuleEngine,
    private val backends: Map<String, LocalTextBackend>,
) : ResponseEngine {
    private val appContext = context.applicationContext
    private val settings = EngineSettings(appContext)
    override val id = "local-model"
    override val displayName = "Activated local model"

    constructor(context: Context, deterministic: DeterministicRuleEngine) : this(
        context,
        deterministic,
        mapOf("gguf" to LlamaCppBackend(context)),
    )

    override suspend fun respond(commandText: String, context: Context): EngineResult {
        // Device commands never go to an LLM. This preserves the confirmation safety boundary.
        val normalized = FlashlightPhraseNormalizer.normalize(commandText)
        if (IntentRouter().route(normalized).intent != AppIntent.UnknownIntent) {
            return deterministic.respond(commandText, context).copy(engineId = id)
        }
        val modelPath = settings.read().activeLocalModel
            ?: return EngineResult("Activate a local model on Models & Folder first.", false, engineId = id)
        val extension = File(modelPath).extension.lowercase()
        val backend = backends[extension]
            ?: return EngineResult(
                ".$extension is activated, but this APK has no $extension text-generation backend. " +
                    "Use a .gguf model or add a LocalTextBackend adapter.",
                handled = false,
                error = true,
                engineId = id,
            )
        return try {
            val reply = backend.generate(commandText, modelPath).trim()
            EngineResult(
                text = reply.ifBlank { "The local model returned no text." },
                engineId = id,
                shouldSpeak = true,
            )
        } catch (error: Exception) {
            EngineResult(error.message ?: "Local model failed", false, engineId = id, error = true)
        }
    }
}

/** Real llama.cpp backend already present in the target repository. */
class LlamaCppBackend(context: Context) : LocalTextBackend {
    private val appContext = context.applicationContext
    private val generator by lazy {
        LlamaLocalTextGenerator(LlamaModelStore(appContext), MemoryBudget(appContext))
    }

    override suspend fun generate(commandText: String, modelPath: String): String {
        require(modelPath.endsWith(".gguf", ignoreCase = true)) { "llama.cpp accepts GGUF models only" }
        check(LlamaModelStore(appContext).installedModelPath() != null) {
            "The GGUF file has not been imported into private model storage"
        }
        return generator.generateReply(commandText)
    }
}

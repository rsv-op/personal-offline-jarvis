package com.example.voiceassistant.engine

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/** File-path sherpa-onnx KWS adapter for bundled or SAF-imported private models. */
class SherpaOnnxKwsEngine : AcousticWakeWordEngine {
    override val id = "sherpa-kws"
    override val displayName = "Sherpa-ONNX Zipformer KWS"

    private var spotter: KeywordSpotter? = null
    private var stream: OnlineStream? = null
    private var modelDirectory: String? = null
    private var keywordsPath: String? = null
    private var threshold = 0.25f
    private var tokenLabels: Map<String, String> = emptyMap()

    @Synchronized
    override fun start(modelDir: String, keywordsFile: String, threshold: Float) {
        release()
        val directory = File(modelDir)
        val keywordFile = File(keywordsFile)
        require(directory.isDirectory) { "KWS model directory does not exist: $modelDir" }
        require(keywordFile.isFile && keywordFile.length() > 0) { "keywords.txt is missing or empty" }
        val tokens = File(directory, "tokens.txt")
        val encoder = pickOnnx(directory, "encoder")
        val decoder = pickOnnx(directory, "decoder")
        val joiner = pickOnnx(directory, "joiner")
        require(tokens.isFile && tokens.length() > 0) { "KWS tokens.txt is missing or empty" }
        require(encoder != null && decoder != null && joiner != null) {
            "KWS needs non-empty encoder, decoder and joiner ONNX files in $modelDir"
        }

        tokenLabels = parseKeywordLabels(keywordFile)
        require(tokenLabels.isNotEmpty()) { "keywords.txt must contain at least one trigger" }
        this.threshold = threshold.coerceIn(0.10f, 0.60f)
        // Per-line #values override the global config. Keep the source asset pristine, but project
        // the user's slider value into a private runtime file so sensitivity is genuinely live.
        val runtimeKeywordFile = File(keywordFile.parentFile, "keywords.runtime.txt")
        runtimeKeywordFile.writeText(
            KeywordThresholdProjector.project(keywordFile.readText(), this.threshold)
        )
        val modelConfig = OnlineModelConfig.builder()
            .setTransducer(
                OnlineTransducerModelConfig.builder()
                    .setEncoder(encoder!!.absolutePath)
                    .setDecoder(decoder!!.absolutePath)
                    .setJoiner(joiner!!.absolutePath)
                    .build()
            )
            .setTokens(tokens.absolutePath)
            .setNumThreads(1)
            .setProvider("cpu")
            .setDebug(false)
            .build()
        val config = KeywordSpotterConfig.builder()
            .setFeatureConfig(FeatureConfig.builder().setSampleRate(16_000).setFeatureDim(80).build())
            .setOnlineModelConfig(modelConfig)
            .setKeywordsFile(runtimeKeywordFile.absolutePath)
            .setKeywordsScore(1.5f)
            .setKeywordsThreshold(this.threshold)
            .setMaxActivePaths(4)
            .setNumTrailingBlanks(1)
            .build()
        try {
            spotter = KeywordSpotter(config)
            stream = spotter!!.createStream()
            modelDirectory = directory.absolutePath
            keywordsPath = keywordFile.absolutePath
        } catch (error: Throwable) {
            release()
            throw error
        }
    }

    @Synchronized
    override fun processPcm(samples: ShortArray): WakeEvent? {
        val currentSpotter = spotter ?: return null
        val currentStream = stream ?: return null
        if (samples.isEmpty()) return null
        val floats = FloatArray(samples.size) { samples[it] / 32_768.0f }
        currentStream.acceptWaveform(floats, 16_000)
        var event: WakeEvent? = null
        while (currentSpotter.isReady(currentStream)) {
            currentSpotter.decode(currentStream)
            val raw = currentSpotter.getResult(currentStream).keyword.orEmpty().trim()
            if (raw.isNotEmpty()) {
                val label = if ('@' in raw) raw.substringAfterLast('@').trim()
                    else tokenLabels[raw.substringBefore(':').trim()] ?: WakeTrigger.fromKeyword(raw)?.keywordName
                val trigger = label?.let(WakeTrigger::fromKeyword) ?: if (label != null) WakeTrigger.JARVIS else null
                if (trigger != null && label != null) event = WakeEvent(trigger, raw, triggerId = label)
                currentSpotter.reset(currentStream)
                if (event != null) break
            }
        }
        return event
    }

    @Synchronized
    override fun updateThreshold(threshold: Float) {
        this.threshold = threshold.coerceIn(0.10f, 0.60f)
        reloadKeywords()
    }

    @Synchronized
    override fun reloadKeywords() {
        val directory = modelDirectory ?: return
        val keywords = keywordsPath ?: return
        start(directory, keywords, threshold)
    }

    @Synchronized
    override fun release() {
        runCatching { stream?.release() }
        runCatching { spotter?.release() }
        stream = null
        spotter = null
        modelDirectory = null
        keywordsPath = null
    }

    private fun parseKeywordLabels(file: File): Map<String, String> = buildMap {
        file.useLines { lines ->
            lines.map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
                val label = line.split(Regex("\\s+")).firstOrNull { it.startsWith("@") }?.removePrefix("@")
                if (!label.isNullOrBlank()) {
                    val tokens = line.split(Regex("\\s+"))
                        .takeWhile { !it.startsWith(":") && !it.startsWith("#") && !it.startsWith("@") }
                        .joinToString(" ")
                    put(tokens, label)
                }
            }
        }
    }

    private fun pickOnnx(directory: File, prefix: String): File? = directory.listFiles()
        ?.filter { it.isFile && it.name.startsWith("$prefix-") && it.name.endsWith(".onnx") && it.length() > 0 }
        ?.sortedWith(compareByDescending<File> { it.name.contains(".int8.") }.thenBy { it.name })
        ?.firstOrNull()
}

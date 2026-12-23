package com.example.voiceassistant.stt

import com.example.voiceassistant.memory.DeviceMemory
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineStream
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File
import javax.inject.Inject
import kotlin.math.sqrt

/** On-demand sherpa offline recognizer supporting Whisper, Moonshine and transducer ONNX models. */
class SherpaOnnxSttEngine @Inject constructor(private val memoryBudget: DeviceMemory) : SttEngine {
    private var modelDirectory: File? = null
    private var architecture: SherpaSttArchitecture? = null
    private var tokenFile: File? = null
    private var vad: Vad? = null
    private val inputSamples = ArrayList<Short>(SAMPLE_RATE * 6)
    private val speechSamples = ArrayList<Float>(SAMPLE_RATE * 6)
    private var vadPending = ShortArray(0)
    private var lastSpeechSample = 0
    private var sawSpeech = false
    private var finalText: String? = null

    @Synchronized
    override fun initialize(modelPath: String) {
        release()
        val directory = File(modelPath)
        require(directory.isDirectory) { "the model folder does not exist" }
        val tokens = SherpaTokenFiles.find(directory)?.takeIf { SherpaTokenFiles.isUsable(it) }
            ?: throw IllegalArgumentException("tokens.txt is missing or empty")
        val detected = SherpaSttModelArchitecture.detect(directory)
            ?: throw IllegalArgumentException("No supported Whisper, Moonshine or transducer ONNX model found in $modelPath")
        val modelBytes = directory.walkTopDown().filter(File::isFile).sumOf(File::length)
        memoryBudget.refusalReason(modelBytes, headroomMultiplier = 1.5)?.let { throw IllegalStateException(it) }
        modelDirectory = directory
        architecture = detected
        tokenFile = tokens
        val vadModel = File(directory, "silero_vad.onnx").takeIf { it.isFile && it.length() > 0L }
        if (vadModel != null) {
            val silero = SileroVadModelConfig.builder().setModel(vadModel.absolutePath)
                .setThreshold(0.5f).setMinSilenceDuration(0.6f).setMinSpeechDuration(0.1f)
                .setWindowSize(VAD_WINDOW_SAMPLES).setMaxSpeechDuration(30f).build()
            vad = Vad(VadModelConfig.builder().setSileroVadModelConfig(silero)
                .setSampleRate(SAMPLE_RATE).setNumThreads(1).setProvider("cpu").build())
        }
    }

    @Synchronized
    override fun processAudio(audioData: ShortArray): Boolean {
        if (audioData.isEmpty()) return false
        inputSamples.addAll(audioData.toList())
        val detector = vad ?: return false
        val merged = ShortArray(vadPending.size + audioData.size)
        vadPending.copyInto(merged)
        audioData.copyInto(merged, vadPending.size)
        var offset = 0
        while (offset + VAD_WINDOW_SAMPLES <= merged.size) {
            val floats = FloatArray(VAD_WINDOW_SAMPLES) { merged[offset + it] / 32768f }
            detector.acceptWaveform(floats)
            offset += VAD_WINDOW_SAMPLES
            if (detector.isSpeechDetected()) {
                sawSpeech = true
                lastSpeechSample = inputSamples.size
            }
            while (!detector.empty()) {
                val speech = detector.front().samples
                speechSamples.addAll(speech.toList())
                detector.pop()
            }
        }
        vadPending = merged.copyOfRange(offset, merged.size)
        return sawSpeech && inputSamples.size - lastSpeechSample >= SAMPLE_RATE * END_SILENCE_SECONDS
    }

    @Synchronized override fun getPartialText(): String {
        check(modelDirectory != null) { "sherpa-onnx STT engine has not been initialized" }
        return ""
    }

    @Synchronized
    override fun getFinalText(): String {
        finalText?.let { return it }
        val directory = modelDirectory ?: error("sherpa-onnx STT engine has not been initialized")
        val modelKind = architecture ?: error("sherpa-onnx STT engine has not been initialized")
        val samples = if (vad != null) {
            vad?.flush()
            while (vad?.empty() == false) {
                speechSamples.addAll(vad!!.front().samples.toList())
                vad!!.pop()
            }
            if (speechSamples.isNotEmpty()) speechSamples.toFloatArray()
            else inputSamples.toShortArray().toFloats()
        } else inputSamples.toShortArray().toFloats()
        if (samples.isEmpty()) return ""

        val tokens = tokenFile ?: error("sherpa-onnx STT tokens are unavailable")
        val offlineModel = OfflineModelConfig.builder()
            .setWhisper(whisperConfig(directory, modelKind))
            .setMoonshine(moonshineConfig(directory, modelKind))
            .setTransducer(transducerConfig(directory, modelKind))
            .setTokens(tokens.absolutePath).setNumThreads(2).setProvider("cpu")
            .setModelType(modelKind.modelType).build()
        val config = OfflineRecognizerConfig.builder()
            .setFeatureConfig(FeatureConfig.builder().setSampleRate(SAMPLE_RATE).setFeatureDim(80).build())
            .setOfflineModelConfig(offlineModel).setDecodingMethod("greedy_search").setMaxActivePaths(4).build()
        var recognizer: OfflineRecognizer? = null
        var stream: OfflineStream? = null
        try {
            recognizer = OfflineRecognizer(config)
            stream = recognizer.createStream()
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.orEmpty().trim().also { finalText = it }
        } finally {
            runCatching { stream?.release() }
            runCatching { recognizer?.release() }
        }
    }

    @Synchronized override fun reset() {
        inputSamples.clear(); speechSamples.clear(); vadPending = ShortArray(0)
        lastSpeechSample = 0; sawSpeech = false; finalText = null
        vad?.reset()
    }

    @Synchronized override fun release() {
        runCatching { vad?.release() }
        vad = null
        modelDirectory = null
        architecture = null
        tokenFile = null
        inputSamples.clear(); speechSamples.clear(); vadPending = ShortArray(0)
        lastSpeechSample = 0; sawSpeech = false; finalText = null
    }

    private fun whisperConfig(dir: File, kind: SherpaSttArchitecture) =
        if (kind == SherpaSttArchitecture.WHISPER) OfflineWhisperModelConfig.builder()
            .setEncoder(requireModelFile(dir) { it.contains("encoder") && it.endsWith(".onnx") }.absolutePath)
            .setDecoder(requireModelFile(dir) { it.contains("decoder") && it.endsWith(".onnx") }.absolutePath)
            .setLanguage("en").setTask("transcribe").build()
        else OfflineWhisperModelConfig.builder().build()

    private fun moonshineConfig(dir: File, kind: SherpaSttArchitecture) =
        if (kind == SherpaSttArchitecture.MOONSHINE) OfflineMoonshineModelConfig.builder()
            .setPreprocessor(requireModelFile(dir) { it == "preprocess.onnx" }.absolutePath)
            .setEncoder(requireModelFile(dir) { it.startsWith("encode") && it.endsWith(".onnx") }.absolutePath)
            .setUncachedDecoder(requireModelFile(dir) { it.startsWith("uncached_decode") && it.endsWith(".onnx") }.absolutePath)
            .setCachedDecoder(requireModelFile(dir) { it.startsWith("cached_decode") && it.endsWith(".onnx") }.absolutePath)
            .build()
        else OfflineMoonshineModelConfig.builder().build()

    private fun transducerConfig(dir: File, kind: SherpaSttArchitecture) =
        if (kind == SherpaSttArchitecture.TRANSDUCER) OfflineTransducerModelConfig.builder()
            .setEncoder(requireModelFile(dir) { it.startsWith("encoder") && it.endsWith(".onnx") }.absolutePath)
            .setDecoder(requireModelFile(dir) { it.startsWith("decoder") && it.endsWith(".onnx") }.absolutePath)
            .setJoiner(requireModelFile(dir) { it.startsWith("joiner") && it.endsWith(".onnx") }.absolutePath)
            .build()
        else OfflineTransducerModelConfig.builder().build()

    private fun requireModelFile(dir: File, match: (String) -> Boolean): File =
        dir.walkTopDown().firstOrNull { it.isFile && it.length() > 0L && match(it.name.lowercase()) }
            ?: error("Required ONNX model file is missing in ${dir.absolutePath}")

    private fun ShortArray.toFloats() = FloatArray(size) { this[it] / 32768f }

    private val SherpaSttArchitecture.modelType: String get() = when (this) {
        SherpaSttArchitecture.WHISPER -> "whisper"
        SherpaSttArchitecture.MOONSHINE -> "moonshine"
        SherpaSttArchitecture.TRANSDUCER -> "transducer"
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val VAD_WINDOW_SAMPLES = 512
        const val END_SILENCE_SECONDS = 0.6f
    }
}

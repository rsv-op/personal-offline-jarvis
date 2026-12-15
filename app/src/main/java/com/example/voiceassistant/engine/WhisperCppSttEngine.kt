package com.example.voiceassistant.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.example.voiceassistant.stt.PcmRmsNormalizer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** On-demand whisper.cpp adapter for FUTO/whisper.cpp GGML .bin model files. */
class WhisperCppSttEngine(
    context: Context,
    private val modelPathProvider: () -> String?,
) : SpeechInputEngine {
    constructor(context: Context) : this(context, { EngineSettings(context).read().activeSttDirectory })

    private val appContext = context.applicationContext
    override val id = "whisper-cpp"
    override val displayName = "Whisper.cpp (.bin)"
    @Volatile private var cancelled = false
    @Volatile private var activeRecorder: AudioRecord? = null

    override suspend fun captureSingleCommand(timeoutMs: Long): String? = withContext(Dispatchers.IO) {
        check(ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED) { "Microphone permission is required" }
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0) { "16 kHz mono capture is unavailable" }
        val audioRecord = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, FRAME_SAMPLES * Short.SIZE_BYTES * 8))
        try {
            activeRecorder = audioRecord
            check(audioRecord.state == AudioRecord.STATE_INITIALIZED) { "Could not initialize command microphone" }
            audioRecord.startRecording()
            val audio = flow {
                val frame = ShortArray(FRAME_SAMPLES)
                val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs.coerceIn(1_000L, 15_000L)
                while (!cancelled && android.os.SystemClock.elapsedRealtime() < deadline) {
                    val count = audioRecord.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
                    if (count > 0) emit(PcmRmsNormalizer.normalize(if (count == frame.size) frame else frame.copyOf(count)))
                    else if (count < 0) error("Command microphone read failed: $count")
                }
            }
            transcribe(timeoutMs, ShortArray(0), audio)
        } finally {
            runCatching { if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) audioRecord.stop() }
            activeRecorder = null
            audioRecord.release()
        }
    }

    override suspend fun captureSingleCommand(timeoutMs: Long, preRoll: ShortArray, liveFrames: Flow<ShortArray>): String? =
        transcribe(timeoutMs, preRoll, liveFrames)

    private suspend fun transcribe(timeoutMs: Long, preRoll: ShortArray, frames: Flow<ShortArray>): String? = withContext(Dispatchers.IO) {
        cancelled = false
        check(libraryLoaded) { "Whisper.cpp native support is not included in this build; rebuild with -PenableWhisperCpp=true" }
        val model = modelPathProvider()?.let(::File)
            ?: throw IllegalStateException("Select a Whisper.cpp GGML .bin model in Models & Folder")
        require(model.isFile && model.extension.equals("bin", true) && model.length() > 0L) {
            "The active Whisper.cpp model must be a non-empty .bin file: ${model.absolutePath}"
        }
        val sampleBuffer = ArrayList<Float>(SAMPLE_RATE * 8)
        preRoll.forEach { sampleBuffer += it / 32768f }
        withTimeoutOrNull(timeoutMs.coerceIn(1_000L, 15_000L)) {
            frames.takeWhile { frame ->
                if (!cancelled && sampleBuffer.size < MAX_SAMPLES) frame.forEach { sampleBuffer += it / 32768f }
                !cancelled && sampleBuffer.size < MAX_SAMPLES
            }.collect { }
        }
        if (sampleBuffer.isEmpty()) return@withContext null
        check(initContext(model.absolutePath)) { "whisper.cpp could not load ${model.name}" }
        try {
            transcribePcm(sampleBuffer.toFloatArray(), THREADS).trim().ifBlank { null }
        } finally {
            freeContext()
        }
    }

    override fun release() {
        cancelled = true
        runCatching { activeRecorder?.stop() }
    }

    private external fun initContext(modelPath: String): Boolean
    private external fun transcribePcm(samples: FloatArray, nThreads: Int): String
    private external fun freeContext()

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 1_600
        private const val MAX_SAMPLES = SAMPLE_RATE * 15
        private val THREADS = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        private val libraryLoaded by lazy { runCatching { System.loadLibrary("jarvis_whisper"); true }.getOrDefault(false) }
    }
}

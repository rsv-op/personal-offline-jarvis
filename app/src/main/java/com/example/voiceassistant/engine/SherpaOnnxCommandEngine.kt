package com.example.voiceassistant.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.voiceassistant.memory.MemoryBudget
import com.example.voiceassistant.stt.PcmRmsNormalizer
import com.example.voiceassistant.stt.SherpaOnnxModelStore
import com.example.voiceassistant.stt.SherpaOnnxSttEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** On-demand offline Sherpa STT. Uses shared listener PCM when available, never a second mic. */
class SherpaOnnxCommandEngine(
    context: Context,
    private val modelPathProvider: () -> String?,
) : SpeechInputEngine {
    constructor(context: Context) : this(context, {
        EngineSettings(context).read().activeSttDirectory ?: SherpaOnnxModelStore(context).installedModelPath()
    })

    private val appContext = context.applicationContext
    override val id = "sherpa-command"
    override val displayName = "Sherpa-ONNX offline STT"
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var cancelled = false

    override suspend fun captureSingleCommand(timeoutMs: Long): String? =
        captureSingleCommand(timeoutMs, onPartialTranscript = {})

    override suspend fun captureSingleCommand(
        timeoutMs: Long,
        onPartialTranscript: (String) -> Unit,
    ): String? = withContext(Dispatchers.IO) {
        val modelPath = requireModelPath()
        requireMicPermission()
        cancelled = false
        val stt = newStt()
        var audioRecord: AudioRecord? = null
        var lastPartial = ""
        fun publishPartial() {
            val partial = stt.getPartialText().trim()
            if (partial.isNotBlank() && partial != lastPartial) {
                lastPartial = partial
                onPartialTranscript(partial)
            }
        }
        try {
            stt.initialize(modelPath)
            val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(minBuffer > 0) { "16 kHz mono capture is unavailable" }
            audioRecord = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, FRAME_SAMPLES * Short.SIZE_BYTES * 8))
            check(audioRecord.state == AudioRecord.STATE_INITIALIZED) { "Could not initialize command microphone" }
            recorder = audioRecord
            audioRecord.startRecording()
            val deadline = SystemClock.elapsedRealtime() + timeoutMs.coerceIn(1_000L, 15_000L)
            val frame = ShortArray(FRAME_SAMPLES)
            while (!cancelled && SystemClock.elapsedRealtime() < deadline) {
                val count = audioRecord.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
                if (count > 0) {
                    val pcm = PcmRmsNormalizer.normalize(if (count == frame.size) frame else frame.copyOf(count))
                    val endpoint = stt.processAudio(pcm)
                    publishPartial()
                    if (endpoint) break
                } else if (count < 0) throw IllegalStateException("Command microphone read failed: $count")
            }
            stt.getFinalText().trim().also { final ->
                if (final.isNotBlank() && final != lastPartial) onPartialTranscript(final)
            }.ifBlank { null }
        } finally {
            recorder = null
            runCatching { if (audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) audioRecord.stop() }
            audioRecord?.release()
            stt.release()
        }
    }

    override suspend fun captureSingleCommand(
        timeoutMs: Long,
        preRoll: ShortArray,
        liveFrames: Flow<ShortArray>,
    ): String? = captureSingleCommand(timeoutMs, preRoll, liveFrames, onPartialTranscript = {})

    override suspend fun captureSingleCommand(
        timeoutMs: Long,
        preRoll: ShortArray,
        liveFrames: Flow<ShortArray>,
        onPartialTranscript: (String) -> Unit,
    ): String? = withContext(Dispatchers.IO) {
        val modelPath = requireModelPath()
        cancelled = false
        val stt = newStt()
        var lastPartial = ""
        fun publishPartial() {
            val partial = stt.getPartialText().trim()
            if (partial.isNotBlank() && partial != lastPartial) {
                lastPartial = partial
                onPartialTranscript(partial)
            }
        }
        try {
            stt.initialize(modelPath)
            if (preRoll.isNotEmpty()) {
                stt.processAudio(preRoll)
                publishPartial()
            }
            withTimeoutOrNull(timeoutMs.coerceIn(1_000L, 15_000L)) {
                liveFrames.takeWhile { frame ->
                    if (cancelled) return@takeWhile false
                    val endpoint = stt.processAudio(frame)
                    publishPartial()
                    !cancelled && !endpoint
                }.collect { }
            }
            stt.getFinalText().trim().also { final ->
                if (final.isNotBlank() && final != lastPartial) onPartialTranscript(final)
            }.ifBlank { null }
        } finally {
            stt.release()
        }
    }

    private fun requireModelPath() = modelPathProvider()
        ?: throw IllegalStateException("Import and activate a Whisper, Moonshine or transducer ONNX model on Models & Folder")

    private fun requireMicPermission() {
        require(ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED) { "Microphone permission is required" }
    }

    private fun newStt() = SherpaOnnxSttEngine(MemoryBudget(appContext))

    override fun release() {
        cancelled = true
        runCatching { recorder?.stop() }
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 1_600
    }
}

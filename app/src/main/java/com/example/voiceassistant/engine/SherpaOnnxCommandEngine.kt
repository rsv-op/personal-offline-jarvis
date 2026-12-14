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
import com.example.voiceassistant.stt.SherpaOnnxModelStore
import com.example.voiceassistant.stt.SherpaOnnxSttEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Creates the repository STT engine only for one command and releases it in the same call. */
class SherpaOnnxCommandEngine(
    context: Context,
    private val modelPathProvider: () -> String?,
) : SpeechInputEngine {
    constructor(context: Context) : this(context, {
        EngineSettings(context).read().activeSttDirectory
            ?: SherpaOnnxModelStore(context).installedModelPath()
    })

    private val appContext = context.applicationContext
    override val id = "sherpa-command"
    override val displayName = "Sherpa-ONNX one-shot STT"
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var cancelled = false

    override suspend fun captureSingleCommand(timeoutMs: Long): String? = withContext(Dispatchers.IO) {
        cancelled = false
        val modelPath = modelPathProvider()
            ?: throw IllegalStateException("Import and activate a streaming STT model on Models & Folder")
        require(ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED) { "Microphone permission is required" }

        // Deliberately not constructed while the idle KWS listener is running.
        val stt = SherpaOnnxSttEngine(MemoryBudget(appContext))
        var audioRecord: AudioRecord? = null
        try {
            stt.initialize(modelPath)
            val minimum = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            check(minimum > 0) { "16 kHz mono capture is unavailable" }
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minimum, FRAME_SAMPLES * Short.SIZE_BYTES * 8),
            )
            check(audioRecord.state == AudioRecord.STATE_INITIALIZED) { "Could not initialize command microphone" }
            recorder = audioRecord
            audioRecord.startRecording()
            val deadline = SystemClock.elapsedRealtime() + timeoutMs.coerceIn(1_000L, 15_000L)
            val frame = ShortArray(FRAME_SAMPLES)
            var transcript = ""
            while (!cancelled && SystemClock.elapsedRealtime() < deadline) {
                val count = audioRecord.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
                if (count > 0) {
                    val endpoint = stt.processAudio(if (count == frame.size) frame else frame.copyOf(count))
                    transcript = stt.getPartialText()
                    if (endpoint && transcript.isNotBlank()) break
                } else if (count < 0) {
                    throw IllegalStateException("Command microphone read failed: $count")
                }
            }
            stt.getFinalText().trim().ifBlank { transcript.trim() }.ifBlank { null }
        } finally {
            recorder = null
            runCatching { if (audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) audioRecord.stop() }
            audioRecord?.release()
            stt.release()
        }
    }

    override fun release() {
        cancelled = true
        runCatching { recorder?.stop() }
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 1_600
    }
}

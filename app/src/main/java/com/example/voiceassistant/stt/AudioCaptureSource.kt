package com.example.voiceassistant.stt

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.AudioManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

/** Repository capture source: 16 kHz mono PCM in 100 ms frames with far-field hardware gain. */
class AudioCaptureSource @Inject constructor(@ApplicationContext private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _frames = MutableSharedFlow<ShortArray>(extraBufferCapacity = 4)
    val frames: SharedFlow<ShortArray> = _frames.asSharedFlow()
    private val _errors = MutableSharedFlow<Throwable>(extraBufferCapacity = 1)
    val errors: SharedFlow<Throwable> = _errors.asSharedFlow()
    private val _levelDb = MutableStateFlow(-60f)
    val levelDb: StateFlow<Float> = _levelDb.asStateFlow()

    val stats = AudioDiagnostics.CaptureStats()
    val rollingBuffer = AudioDiagnostics.RollingAudioBuffer(capacitySamples = 160_000)
    private val lifecycleMutex = Mutex()
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var captureRequested = false
    private var captureJob: Job? = null
    private var handoffJob: Job? = null
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile private var routeCallbackRegistered = false
    @Volatile private var agcGain = 1f
    private val routeCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = restartForRouteChange()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = restartForRouteChange()
    }

    suspend fun start() = lifecycleMutex.withLock {
        captureRequested = true
        if (captureJob?.isActive == true || handoffJob?.isActive == true) return@withLock
        startRecorderLocked()
    }

    suspend fun stop() = lifecycleMutex.withLock {
        captureRequested = false
        handoffJob?.cancel()
        handoffJob = null
        unregisterRouteCallback()
        stopRecorderLocked()
        _levelDb.value = -60f
    }

    /**
     * Stops and releases AudioRecord so Gemini/Device AI can open the microphone, then restores
     * only this KWS capture after [durationMs]. No STT or assistant audio enters the KWS stream.
     */
    suspend fun pauseCaptureForAssistantHandoff(durationMs: Long = 4_000L) {
        require(durationMs > 0) { "Handoff duration must be positive" }
        lifecycleMutex.withLock {
            handoffJob?.cancel()
            unregisterRouteCallback()
            stopRecorderLocked()
            handoffJob = scope.launch {
                delay(durationMs)
                lifecycleMutex.withLock {
                    if (captureRequested && isActive) {
                        runCatching { startRecorderLocked() }.onFailure { _errors.emit(it) }
                    }
                }
            }
        }
    }

    private fun startRecorderLocked() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) throw SecurityException("Microphone permission is required for offline wake-word listening")

        registerRouteCallback()
        rollingBuffer.clear()
        agcGain = 1f
        stats.framesDelivered = 0
        stats.framesReadZero = 0
        stats.readErrors = 0
        stats.lastReadLatencyMicros = 0
        stats.totalReadLatencyMicros = 0
        _levelDb.value = -60f
        val minimumBufferBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minimumBufferBytes > 0) { "This device does not support 16 kHz microphone capture" }
        val bufferBytes = maxOf(minimumBufferBytes, FRAME_SIZE * Short.SIZE_BYTES * 2 * 20)
        val audioRecord = createStartedAudioRecord(bufferBytes)
        try {
            recorder = audioRecord
            captureJob = scope.launch {
                val frame = ShortArray(FRAME_SIZE)
                try {
                    while (isActive) {
                        val readStartNanos = System.nanoTime()
                        val count = audioRecord.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
                        val latency = (System.nanoTime() - readStartNanos) / 1_000L
                        stats.lastReadLatencyMicros = latency
                        if (count > 0) {
                            val copy = normalizeAgc(frame, count)
                            stats.framesDelivered++
                            stats.totalReadLatencyMicros += latency
                            rollingBuffer.append(copy)
                            _levelDb.value = AudioDiagnostics.levelOf(copy).peakDb
                            _frames.emit(copy)
                        } else if (count == 0) {
                            stats.framesReadZero++
                        } else if (count == AudioRecord.ERROR_INVALID_OPERATION || count == AudioRecord.ERROR_BAD_VALUE) {
                            stats.readErrors++
                            break
                        } else {
                            throw IllegalStateException("AudioRecord read failed: $count")
                        }
                    }
                } catch (_: CancellationException) {
                    // Expected during stop and assistant handoff.
                } catch (error: Throwable) {
                    _errors.emit(error)
                }
            }
        } catch (error: Throwable) {
            recorder = null
            audioRecord.release()
            throw error
        }
    }

    private fun normalizeAgc(frame: ShortArray, count: Int): ShortArray {
        if (count <= 0) return ShortArray(0)
        var sumSquares = 0.0
        var peak = 0
        for (i in 0 until count) {
            val sample = frame[i].toInt()
            sumSquares += sample.toDouble() * sample
            peak = maxOf(peak, kotlin.math.abs(sample))
        }
        val rms = kotlin.math.sqrt(sumSquares / count).toFloat()
        val targetRms = 32767f * 0.12589254f // -18 dBFS
        val desiredGain = if (rms < 1f) 1f else (targetRms / rms).coerceIn(0.25f, 12f)
        val smoothing = if (desiredGain < agcGain) 0.35f else 0.08f
        agcGain += (desiredGain - agcGain) * smoothing
        val peakGain = if (peak == 0) agcGain else minOf(agcGain, 32000f / peak)
        return ShortArray(count) { i -> (frame[i] * peakGain).toInt().coerceIn(-32768, 32767).toShort() }
    }

    private fun registerRouteCallback() {
        if (!routeCallbackRegistered) {
            runCatching { audioManager.registerAudioDeviceCallback(routeCallback, Handler(Looper.getMainLooper())) }
                .onSuccess { routeCallbackRegistered = true }
                .onFailure { _errors.tryEmit(it) }
        }
    }

    private fun unregisterRouteCallback() {
        if (routeCallbackRegistered) {
            runCatching { audioManager.unregisterAudioDeviceCallback(routeCallback) }
            routeCallbackRegistered = false
        }
    }

    private fun restartForRouteChange() {
        scope.launch {
            lifecycleMutex.withLock {
                if (captureRequested && recorder != null && handoffJob?.isActive != true) {
                    runCatching {
                        stopRecorderLocked()
                        startRecorderLocked()
                    }.onFailure { _errors.emit(it) }
                }
            }
        }
    }

    private fun createStartedAudioRecord(bufferBytes: Int): AudioRecord {
        var voiceRecognitionFailure: Exception? = null
        var voiceRecognitionRecord: AudioRecord? = null
        try {
            val candidate = createAudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufferBytes)
            voiceRecognitionRecord = candidate
            check(candidate.state == AudioRecord.STATE_INITIALIZED) {
                "VOICE_RECOGNITION AudioRecord did not initialize"
            }
            candidate.startRecording()
            check(candidate.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "VOICE_RECOGNITION AudioRecord did not enter recording state"
            }
            return candidate
        } catch (error: Exception) {
            voiceRecognitionFailure = error
            voiceRecognitionRecord?.release()
        }

        val microphoneRecord = try {
            createAudioRecord(MediaRecorder.AudioSource.MIC, bufferBytes)
        } catch (error: Exception) {
            voiceRecognitionFailure?.let(error::addSuppressed)
            throw error
        }
        try {
            check(microphoneRecord.state == AudioRecord.STATE_INITIALIZED) {
                "MIC AudioRecord did not initialize"
            }
            microphoneRecord.startRecording()
            check(microphoneRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "MIC AudioRecord did not enter recording state"
            }
            return microphoneRecord
        } catch (error: Exception) {
            microphoneRecord.release()
            voiceRecognitionFailure?.let(error::addSuppressed)
            throw error
        }
    }

    private fun createAudioRecord(audioSource: Int, bufferBytes: Int) = AudioRecord(
        audioSource,
        SAMPLE_RATE_HZ,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
        bufferBytes,
    )

    private suspend fun stopRecorderLocked() {
        val activeJob = captureJob
        val activeRecorder = recorder
        captureJob = null
        recorder = null
        activeJob?.cancel()
        runCatching {
            if (activeRecorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) activeRecorder.stop()
        }
        activeJob?.cancelAndJoin()
        activeRecorder?.release()
    }

    fun close() {
        captureRequested = false
        unregisterRouteCallback()
        handoffJob?.cancel()
        captureJob?.cancel()
        recorder?.let { active ->
            runCatching { active.stop() }
            active.release()
        }
        recorder = null
        captureJob = null
        scope.cancel()
    }

    fun saveRollingBuffer(destination: File): Boolean {
        val parent = destination.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) return false
        val samples = rollingBuffer.snapshot()
        if (samples.isEmpty()) return false
        return runCatching {
            AudioDiagnostics.WavWriter.write(destination, SAMPLE_RATE_HZ, samples)
        }.isSuccess
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        private const val FRAME_SIZE = 1_600
    }
}

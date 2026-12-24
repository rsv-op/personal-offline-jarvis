package com.example.voiceassistant.engine

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Uses Android's on-device recognizer where available, with the system recognizer as fallback. */
class AndroidSystemSttEngine(context: Context) : SpeechInputEngine {
    private val appContext = context.applicationContext
    override val id = "android-system"
    override val displayName = "Android on-device STT"
    private var recognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override suspend fun captureSingleCommand(timeoutMs: Long): String? =
        captureSingleCommand(timeoutMs, onPartialTranscript = {})

    override suspend fun captureSingleCommand(
        timeoutMs: Long,
        onPartialTranscript: (String) -> Unit,
    ): String? = withTimeoutOrNull(timeoutMs) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                    continuation.resumeWithException(IllegalStateException("Android speech recognition is unavailable"))
                    return@suspendCancellableCoroutine
                }
                val engine = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext) }
                        .getOrElse { SpeechRecognizer.createSpeechRecognizer(appContext) }
                } else {
                    SpeechRecognizer.createSpeechRecognizer(appContext)
                }
                recognizer = engine
                var finished = false
                fun finish(value: String?, error: Throwable? = null) {
                    if (finished) return
                    finished = true
                    mainHandler.post { runCatching { engine.destroy() } }
                    if (recognizer === engine) recognizer = null
                    if (continuation.isActive) {
                        if (error != null) continuation.resumeWithException(error) else continuation.resume(value)
                    }
                }
                engine.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim()
                        text?.takeIf(String::isNotBlank)?.let(onPartialTranscript)
                        finish(text?.ifBlank { null })
                    }
                    override fun onError(error: Int) {
                        if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                            finish(null)
                        } else {
                            finish(null, IllegalStateException("Android STT error $error"))
                        }
                    }
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onPartialResults(partialResults: Bundle?) {
                        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim()?.takeIf(String::isNotBlank)?.let(onPartialTranscript)
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                continuation.invokeOnCancellation {
                    mainHandler.post {
                        runCatching { engine.cancel() }
                        runCatching { engine.destroy() }
                    }
                    if (recognizer === engine) recognizer = null
                }
                runCatching { engine.startListening(intent) }
                    .onFailure { finish(null, it) }
            }
        }
    }

    override fun release() {
        val active = recognizer ?: return
        recognizer = null
        mainHandler.post {
            runCatching { active.cancel() }
            runCatching { active.destroy() }
        }
    }
}

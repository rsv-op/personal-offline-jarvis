package com.example.voiceassistant.engine

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.voiceassistant.execution.ExecutionCoordinator
import com.example.voiceassistant.execution.ExecutionEvent
import com.example.voiceassistant.execution.SpeechMicrophoneGate
import com.example.voiceassistant.execution.TtsEngine
import com.example.voiceassistant.nlp.IntentRouter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Process-local singleton; STT, local models and TTS remain lazy. */
object JarvisRuntime {
    @Volatile private var instance: Runtime? = null

    fun get(context: Context): Runtime = instance ?: synchronized(this) {
        instance ?: Runtime(context.applicationContext).also { instance = it }
    }

    class Runtime(context: Context) {
        private val appContext = context.applicationContext
        @Volatile private var microphoneGate: SpeechMicrophoneGate = SpeechMicrophoneGate.NONE
        private val lazyTts = lazy<TtsEngine> { AndroidTtsEngine(appContext) }
        val executionCoordinator = ExecutionCoordinator(
            lazyTtsEngine = lazyTts,
            actionExecutor = RuleDeviceActionExecutor(appContext),
            eventDispatcher = ::onExecutionEvent,
            speechEnabled = { true },
            speechMicrophoneGate = object : SpeechMicrophoneGate {
                override suspend fun pauseForSpeech() = microphoneGate.pauseForSpeech()
                override suspend fun resumeAfterSpeech() = microphoneGate.resumeAfterSpeech()
            },
        )
        val deterministicEngine = DeterministicRuleEngine(IntentRouter(), executionCoordinator)

        /** The foreground listener installs its AudioRecord gate before it can request speech. */
        fun setSpeechMicrophoneGate(gate: SpeechMicrophoneGate?) {
            microphoneGate = gate ?: SpeechMicrophoneGate.NONE
        }

        private fun onExecutionEvent(event: ExecutionEvent) {
            when (event) {
                ExecutionEvent.OnExecutionStarted -> ListenerStateStore.update {
                    it.copy(status = "Executing local action", lastResponse = "Executing…", error = null)
                }
                ExecutionEvent.OnExecutionCompleted -> ListenerStateStore.update {
                    it.copy(
                        status = if (it.isRunning) "Far-field listening" else "Listener stopped",
                        lastResponse = "Action completed.",
                        pendingAction = null,
                        error = null,
                    )
                }
                ExecutionEvent.OnSpeechSynthesisCompleted -> ListenerStateStore.update {
                    it.copy(
                        status = if (it.isRunning) "Far-field listening · KWS only" else "Listener stopped",
                        error = null,
                    )
                }
                is ExecutionEvent.OnSpeechSynthesisFailed -> ListenerStateStore.update {
                    it.copy(
                        status = "Text-to-speech needs attention",
                        error = event.exception.message ?: "Android system TTS failed",
                    )
                }
                is ExecutionEvent.OnError -> ListenerStateStore.update {
                    it.copy(lastResponse = event.exception.message ?: "Action failed", error = event.exception.message)
                }
            }
        }
    }
}

/** Android system TTS; completion waits for the platform utterance callback. */
private class AndroidTtsEngine(context: Context) : TtsEngine, TextToSpeech.OnInitListener {
    private val initialized = CompletableDeferred<Unit>()
    private val activeUtterance = AtomicReference<Pair<String, CompletableDeferred<Unit>>?>(null)
    @Volatile private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            initialized.completeExceptionally(IllegalStateException("Android system TTS initialization failed"))
            return
        }
        val engine = tts
        if (engine == null) {
            initialized.completeExceptionally(IllegalStateException("Android system TTS is unavailable"))
            return
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) = finishUtterance(utteranceId)
            override fun onError(utteranceId: String) = finishUtterance(
                utteranceId,
                IllegalStateException("Android system TTS failed to synthesize the reply"),
            )
            override fun onStop(utteranceId: String, interrupted: Boolean) = finishUtterance(utteranceId)
        })
        initialized.complete(Unit)
    }

    override suspend fun speak(text: String) {
        if (text.isBlank()) return
        val ready = withTimeoutOrNull(TTS_INITIALIZATION_TIMEOUT_MS) {
            initialized.await()
            true
        } ?: false
        check(ready) { "Android system TTS initialization timed out" }
        val engine = tts ?: error("Android system TTS has been shut down")
        val utteranceId = "jarvis-${UUID.randomUUID()}"
        val completion = CompletableDeferred<Unit>()
        val active = utteranceId to completion
        activeUtterance.set(active)
        try {
            engine.setLanguage(Locale.getDefault())
            val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            check(result != TextToSpeech.ERROR) { "Android system TTS rejected the reply" }
            val completed = withTimeoutOrNull(TTS_COMPLETION_TIMEOUT_MS) {
                completion.await()
                true
            } ?: false
            check(completed) { "Android system TTS reply timed out" }
        } finally {
            activeUtterance.compareAndSet(active, null)
            if (!completion.isCompleted) runCatching { engine.stop() }
        }
    }

    override fun stop() {
        runCatching { tts?.stop() }
        activeUtterance.get()?.second?.complete(Unit)
    }

    override fun shutdown() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        initialized.completeExceptionally(IllegalStateException("Android system TTS has been shut down"))
    }

    private fun finishUtterance(utteranceId: String, failure: Exception? = null) {
        val active = activeUtterance.get()?.takeIf { it.first == utteranceId } ?: return
        if (failure == null) active.second.complete(Unit) else active.second.completeExceptionally(failure)
    }

    private companion object {
        const val TTS_INITIALIZATION_TIMEOUT_MS = 10_000L
        const val TTS_COMPLETION_TIMEOUT_MS = 30_000L
    }
}

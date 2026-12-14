package com.example.voiceassistant.engine

import android.content.Context
import android.speech.tts.TextToSpeech
import com.example.voiceassistant.execution.ExecutionCoordinator
import com.example.voiceassistant.execution.ExecutionEvent
import com.example.voiceassistant.execution.TtsEngine
import com.example.voiceassistant.nlp.IntentRouter
import java.util.Locale

/** Process-local singleton; STT, local models and TTS remain lazy. */
object JarvisRuntime {
    @Volatile private var instance: Runtime? = null

    fun get(context: Context): Runtime = instance ?: synchronized(this) {
        instance ?: Runtime(context.applicationContext).also { instance = it }
    }

    class Runtime(context: Context) {
        private val appContext = context.applicationContext
        private val lazyTts = lazy { AndroidTtsEngine(appContext) }
        val executionCoordinator = ExecutionCoordinator(
            lazyTtsEngine = lazyTts,
            actionExecutor = RuleDeviceActionExecutor(appContext),
            eventDispatcher = ::onExecutionEvent,
            speechEnabled = { false }, // Silent device actions never initialize TextToSpeech.
        )
        val deterministicEngine = DeterministicRuleEngine(IntentRouter(), executionCoordinator)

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
                ExecutionEvent.OnSpeechSynthesisCompleted -> Unit
                is ExecutionEvent.OnError -> ListenerStateStore.update {
                    it.copy(lastResponse = event.exception.message ?: "Action failed", error = event.exception.message)
                }
            }
        }
    }
}

/** Optional speech implementation, instantiated only if a caller explicitly enables speech. */
private class AndroidTtsEngine(context: Context) : TtsEngine {
    private val tts = TextToSpeech(context.applicationContext) { }
    override fun speak(text: String) {
        tts.setLanguage(Locale.getDefault())
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-${System.nanoTime()}")
    }
    override fun stop() { tts.stop() }
    override fun shutdown() { tts.shutdown() }
}

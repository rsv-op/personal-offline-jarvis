package com.example.voiceassistant.execution

import com.example.voiceassistant.nlp.AppIntent
import com.example.voiceassistant.nlp.DurationParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

sealed interface ExecutionEvent {
    data object OnExecutionStarted : ExecutionEvent
    data object OnExecutionCompleted : ExecutionEvent
    data object OnSpeechSynthesisCompleted : ExecutionEvent
    data class OnError(val exception: Exception) : ExecutionEvent
}

interface TtsEngine {
    fun speak(text: String)
    fun stop()
    fun shutdown()
}

interface DeviceActionExecutor {
    suspend fun execute(intent: AppIntent)
}

/**
 * Confirmation and execution gate with lazy speech. Silent actions do not even construct TtsEngine.
 * The secondary constructor preserves source compatibility with the repository's existing callers.
 */
class ExecutionCoordinator(
    private val lazyTtsEngine: Lazy<TtsEngine>,
    private val actionExecutor: DeviceActionExecutor,
    private val eventDispatcher: (ExecutionEvent) -> Unit,
    private val speechEnabled: () -> Boolean = { true },
) {
    constructor(
        ttsEngine: TtsEngine,
        actionExecutor: DeviceActionExecutor,
        eventDispatcher: (ExecutionEvent) -> Unit,
    ) : this(lazy { ttsEngine }, actionExecutor, eventDispatcher, { true })

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    @Volatile private var pendingIntent: AppIntent? = null

    val hasPendingIntent: Boolean get() = pendingIntent != null
    val pendingDescription: String? get() = pendingIntent?.let(::generateConfirmationPrompt)

    fun onIntentParsed(intent: AppIntent, needsConfirmation: Boolean) {
        if (needsConfirmation) {
            pendingIntent = intent
            speak(generateConfirmationPrompt(intent))
        } else {
            executeIntent(intent)
        }
    }

    fun onConfirmationReceived() {
        val intentToExecute = pendingIntent
        pendingIntent = null
        if (intentToExecute != null) {
            executeIntent(intentToExecute)
        } else {
            eventDispatcher(ExecutionEvent.OnError(
                IllegalStateException("Confirmation received but no pending intent exists.")
            ))
        }
    }

    fun onConfirmationDenied() {
        pendingIntent = null
        speak("Okay, cancelling.")
    }

    /** Stops playback without forcing a previously unused TTS engine to initialize. */
    fun stopActivePlayback() {
        if (lazyTtsEngine.isInitialized()) lazyTtsEngine.value.stop()
    }

    fun shutdown() {
        scope.cancel()
        if (lazyTtsEngine.isInitialized()) {
            lazyTtsEngine.value.stop()
            lazyTtsEngine.value.shutdown()
        }
    }

    private fun speak(text: String) {
        if (speechEnabled()) lazyTtsEngine.value.speak(text)
    }

    private fun executeIntent(intent: AppIntent) {
        scope.launch {
            eventDispatcher(ExecutionEvent.OnExecutionStarted)
            try {
                actionExecutor.execute(intent)
                speak(generateSuccessFeedback(intent))
                eventDispatcher(ExecutionEvent.OnExecutionCompleted)
            } catch (error: Exception) {
                eventDispatcher(ExecutionEvent.OnError(error))
            }
        }
    }

    private fun generateConfirmationPrompt(intent: AppIntent): String = when (intent) {
        is AppIntent.SetAlarm -> if (intent.time != null) {
            "Do you want me to set the alarm for ${intent.time}?"
        } else "What time would you like to set the alarm for?"
        is AppIntent.DeleteFile ->
            "Are you sure you want to delete the file ${intent.fileName}? This cannot be undone."
        is AppIntent.ToggleFlashlight ->
            "Do you want to turn the flashlight ${if (intent.isOn) "on" else "off"}?"
        is AppIntent.SetTimer ->
            "Do you want me to start a timer for ${intent.durationSeconds?.let(DurationParser::describe) ?: "that duration"}?"
        AppIntent.StatusReport -> "Do you want a status report?"
        is AppIntent.LookUpContact -> "Looking up ${intent.name}."
        AppIntent.UnknownIntent -> "I didn't quite catch that. Could you repeat?"
    }

    private fun generateSuccessFeedback(intent: AppIntent): String = when (intent) {
        is AppIntent.SetAlarm -> "Alarm set."
        is AppIntent.DeleteFile -> "File deleted."
        is AppIntent.ToggleFlashlight -> "Done."
        is AppIntent.SetTimer -> "Timer started."
        AppIntent.StatusReport -> "Here is your status."
        is AppIntent.LookUpContact -> ""
        AppIntent.UnknownIntent -> ""
    }
}

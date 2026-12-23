package com.example.voiceassistant.execution

import com.example.voiceassistant.nlp.AppIntent
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionCoordinatorSpeechTest {
    @Test
    fun `spoken replies pause the microphone until system TTS completes`() = runBlocking {
        val spokenText = CompletableDeferred<String>()
        val finishSpeech = CompletableDeferred<Unit>()
        val resumed = CompletableDeferred<Unit>()
        val gateCalls = CopyOnWriteArrayList<String>()
        val events = CopyOnWriteArrayList<ExecutionEvent>()
        val tts = object : TtsEngine {
            override suspend fun speak(text: String) {
                spokenText.complete(text)
                finishSpeech.await()
            }
            override fun stop() = Unit
            override fun shutdown() = Unit
        }
        val gate = object : SpeechMicrophoneGate {
            override suspend fun pauseForSpeech() { gateCalls += "pause" }
            override suspend fun resumeAfterSpeech() {
                gateCalls += "resume"
                resumed.complete(Unit)
            }
        }
        val coordinator = ExecutionCoordinator(
            lazyTtsEngine = lazy { tts },
            actionExecutor = object : DeviceActionExecutor {
                override suspend fun execute(intent: AppIntent) = Unit
            },
            eventDispatcher = { event -> events.add(event); Unit },
            speechMicrophoneGate = gate,
        )

        try {
            coordinator.onConfirmationDenied()
            assertEquals("Okay, cancelling.", withTimeout(2_000L) { spokenText.await() })
            assertEquals(listOf("pause"), gateCalls.toList())
            assertTrue(events.none { it == ExecutionEvent.OnSpeechSynthesisCompleted })

            finishSpeech.complete(Unit)
            withTimeout(2_000L) { resumed.await() }

            assertEquals(listOf("pause", "resume"), gateCalls.toList())
            assertTrue(events.contains(ExecutionEvent.OnSpeechSynthesisCompleted))
        } finally {
            coordinator.shutdown()
        }
    }

    @Test
    fun `a generated response can be read aloud through the guarded TTS path`() = runBlocking {
        val spokenText = CompletableDeferred<String>()
        val resumed = CompletableDeferred<Unit>()
        val coordinator = ExecutionCoordinator(
            lazyTtsEngine = lazy {
                object : TtsEngine {
                    override suspend fun speak(text: String) { spokenText.complete(text) }
                    override fun stop() = Unit
                    override fun shutdown() = Unit
                }
            },
            actionExecutor = object : DeviceActionExecutor {
                override suspend fun execute(intent: AppIntent) = Unit
            },
            eventDispatcher = { _ -> Unit },
            speechMicrophoneGate = object : SpeechMicrophoneGate {
                override suspend fun pauseForSpeech() = Unit
                override suspend fun resumeAfterSpeech() { resumed.complete(Unit) }
            },
        )

        try {
            coordinator.speakResponse("Here is your local answer.")
            assertEquals("Here is your local answer.", withTimeout(2_000L) { spokenText.await() })
            withTimeout(2_000L) { resumed.await() }
        } finally {
            coordinator.shutdown()
        }
    }

    @Test
    fun `microphone pause is released when TTS throws`() = runBlocking {
        val resumed = CompletableDeferred<Unit>()
        val gateCalls = CopyOnWriteArrayList<String>()
        val events = CopyOnWriteArrayList<ExecutionEvent>()
        val coordinator = ExecutionCoordinator(
            lazyTtsEngine = lazy {
                object : TtsEngine {
                    override suspend fun speak(text: String) {
                        throw IllegalStateException("TTS unavailable")
                    }
                    override fun stop() = Unit
                    override fun shutdown() = Unit
                }
            },
            actionExecutor = object : DeviceActionExecutor {
                override suspend fun execute(intent: AppIntent) = Unit
            },
            eventDispatcher = { event -> events.add(event); Unit },
            speechMicrophoneGate = object : SpeechMicrophoneGate {
                override suspend fun pauseForSpeech() { gateCalls += "pause" }
                override suspend fun resumeAfterSpeech() {
                    gateCalls += "resume"
                    resumed.complete(Unit)
                }
            },
        )

        try {
            coordinator.onConfirmationDenied()
            withTimeout(2_000L) { resumed.await() }

            assertEquals(listOf("pause", "resume"), gateCalls.toList())
            assertTrue(events.any { it is ExecutionEvent.OnSpeechSynthesisFailed })
        } finally {
            coordinator.shutdown()
        }
    }
}

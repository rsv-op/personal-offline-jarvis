package com.example.voiceassistant.execution

import com.example.voiceassistant.nlp.AppIntent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionCoordinatorLazyTtsTest {
    @Test fun `silent pending action never initializes TTS`() {
        val lazyTts = lazy<TtsEngine> { throw AssertionError("TTS must remain uninitialized") }
        val coordinator = ExecutionCoordinator(
            lazyTtsEngine = lazyTts,
            actionExecutor = object : DeviceActionExecutor {
                override suspend fun execute(intent: AppIntent) = Unit
            },
            eventDispatcher = { },
            speechEnabled = { false },
        )
        coordinator.onIntentParsed(AppIntent.ToggleFlashlight(true), needsConfirmation = true)
        assertTrue(coordinator.hasPendingIntent)
        coordinator.onConfirmationDenied()
        coordinator.stopActivePlayback()
        coordinator.shutdown()
        assertFalse(lazyTts.isInitialized())
    }
}

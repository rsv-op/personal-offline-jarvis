package com.example.voiceassistant.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.voiceassistant.execution.DeviceActionExecutor
import com.example.voiceassistant.execution.ExecutionCoordinator
import com.example.voiceassistant.execution.TtsEngine
import com.example.voiceassistant.nlp.AppIntent
import com.example.voiceassistant.nlp.IntentRouter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalModelAdapterEngineTest {
    @Test
    fun `activated gguf routes open ended answers to generation and marks them for speech`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("jarvis_kws_settings", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val activitySettings = EngineSettings(context)
        EngineSettings(context).update {
            it.copy(activeLocalModel = "/private/reply.gguf", responseEngineId = "local-model")
        }
        assertEquals("rules", activitySettings.selection.value.responseEngineId)
        activitySettings.refresh()
        assertEquals("local-model", activitySettings.selection.value.responseEngineId)

        var receivedPrompt = ""
        val coordinator = ExecutionCoordinator(
            ttsEngine = object : TtsEngine {
                override suspend fun speak(text: String) = Unit
                override fun stop() = Unit
                override fun shutdown() = Unit
            },
            actionExecutor = object : DeviceActionExecutor {
                override suspend fun execute(intent: AppIntent) = Unit
            },
            eventDispatcher = { _ -> Unit },
        )
        try {
            val rules = DeterministicRuleEngine(IntentRouter(), coordinator)
            val response = LocalModelAdapterEngine(
                context = context,
                deterministic = rules,
                backends = mapOf(
                    "gguf" to LocalTextBackend { prompt, _ ->
                        receivedPrompt = prompt
                        "Rainbows form when sunlight bends through water droplets."
                    },
                ),
            ).respond("Explain rainbows simply", context)

            assertEquals("Explain rainbows simply", receivedPrompt)
            assertEquals("Rainbows form when sunlight bends through water droplets.", response.text)
            assertEquals("local-model", response.engineId)
            assertTrue(response.shouldSpeak)
            assertEquals("local-model", EngineRegistry(context).responseEngine().id)
        } finally {
            coordinator.shutdown()
            preferences.edit().clear().commit()
        }
    }
}

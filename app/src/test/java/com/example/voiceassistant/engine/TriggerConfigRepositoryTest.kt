package com.example.voiceassistant.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TriggerConfigRepositoryTest {
    @Test fun `custom trigger persists and generates BPE keyword file`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config = File(context.filesDir, "kws_triggers.json")
        val model = File(context.cacheDir, "trigger-test-model").apply { mkdirs() }
        val keywords = File(model, "keywords.txt")
        try {
            File(model, "tokens.txt").writeText("▁ 0\n▁HEY 1\n▁JAR 2\nVIS 3\n▁B 4\nRU 5\nV 6\n▁ARE 7\n▁YOU 8\n▁THERE 9\n▁UNDERSTAND 10\n")
            val repository = TriggerConfigRepository(context)
            config.delete()
            assertEquals(listOf("BRUV", "ARE_YOU_THERE", "JARVIS", "UNDERSTAND"), repository.all().map { it.label })
            val trigger = TriggerConfigRepository.Trigger(
                id = "custom-test", phrase = "Hey Jarvis", label = "CUSTOM_TEST", boost = 2f,
                thresholdOffset = -0.05f,
                action = TriggerConfigRepository.AssignedAction(TriggerConfigRepository.ActionType.OPEN_ASSISTANT),
                sensitivity = TriggerConfigRepository.Sensitivity.HIGH,
            )
            repository.save(trigger, model)
            assertTrue(config.readText().contains("CUSTOM_TEST"))
            assertTrue(keywords.isFile)
            assertTrue(keywords.readText().contains("▁HEY ▁JAR VIS :2.0 #0.2 @CUSTOM_TEST"))
            assertEquals("Hey Jarvis", repository.all().last().phrase)
        } finally {
            config.delete()
            File(model, "tokens.txt").delete()
            keywords.delete()
            model.deleteRecursively()
        }
    }

    @Test fun `action dispatcher invokes assistant offline action and app routes`() = runBlocking {
        val calls = mutableListOf<String>()
        val dispatcher = TriggerActionDispatcher(
            openAssistant = { calls += "assistant" },
            offlineAction = { calls += "offline:$it" },
            launchApp = { calls += "app:$it" },
            captureCommand = { calls += "capture" },
            confirmOrStop = { calls += "confirm" },
        )
        dispatcher.dispatch(TriggerConfigRepository.AssignedAction(TriggerConfigRepository.ActionType.OPEN_ASSISTANT))
        dispatcher.dispatch(TriggerConfigRepository.AssignedAction(
            TriggerConfigRepository.ActionType.OFFLINE_DEVICE_ACTION,
            TriggerConfigRepository.DeviceAction.FLASHLIGHT_TOGGLE,
        ))
        dispatcher.dispatch(TriggerConfigRepository.AssignedAction(
            TriggerConfigRepository.ActionType.LAUNCH_APP, packageName = "org.example.app",
        ))
        assertEquals(listOf("assistant", "offline:FLASHLIGHT_TOGGLE", "app:org.example.app"), calls)
    }
}

package com.example.voiceassistant.engine

import com.example.voiceassistant.nlp.AppIntent
import com.example.voiceassistant.nlp.IntentRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlashlightPhraseNormalizerTest {
    private val router = IntentRouter()

    @Test fun `flexible flashlight phrases route deterministically`() {
        val cases = listOf(
            "turn the flashlight on" to true,
            "turn the flaslighr on" to true,
            "flashlight on" to true,
            "torch off" to false,
            "please power up my flashlight" to true,
        )
        cases.forEach { (phrase, expected) ->
            val intent = router.route(FlashlightPhraseNormalizer.normalize(phrase)).intent
            assertTrue(phrase, intent is AppIntent.ToggleFlashlight)
            assertEquals(phrase, expected, (intent as AppIntent.ToggleFlashlight).isOn)
        }
    }

    @Test fun `unrelated words do not become flashlight commands`() {
        assertFalse(FlashlightPhraseNormalizer.normalize("touch the screen").contains("flashlight"))
        assertEquals(AppIntent.UnknownIntent, router.route(FlashlightPhraseNormalizer.normalize("hello there")).intent)
    }
}

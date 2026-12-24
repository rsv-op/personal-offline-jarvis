package com.example.voiceassistant

import android.animation.ValueAnimator
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.voiceassistant.engine.EngineSelection
import com.example.voiceassistant.engine.ListenerUiState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoicePageWaveformTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun enableReducedMotionForRobolectric() {
        ReflectionHelpers.setStaticField(ValueAnimator::class.java, "sDurationScale", 0f)
        assertFalse(ValueAnimator.areAnimatorsEnabled())
    }

    @Test
    fun `active voice page shows waveform and routes its tap to listener toggle`() {
        var toggleCount = 0
        composeTestRule.setContent {
            MaterialTheme {
                VoicePage(
                    listener = ListenerUiState(isRunning = true, audioLevelDb = -24f),
                    selection = EngineSelection(),
                    triggers = emptyList(),
                    tokensFile = File("tokens.txt"),
                    onToggleListener = { toggleCount++ },
                    onThreshold = {},
                    onSaveTrigger = {},
                    onDeleteTrigger = {},
                    onTestFlashlight = {},
                    onUnderstand = {},
                    onCancelPending = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("VoiceWaveform")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("Stop listening")
            .performClick()
        assertEquals(1, toggleCount)
    }

    @Test
    fun `text to speech test control invokes the registered action`() {
        var testTtsCount = 0
        composeTestRule.setContent {
            MaterialTheme {
                VoicePage(
                    listener = ListenerUiState(),
                    selection = EngineSelection(),
                    triggers = emptyList(),
                    tokensFile = File("tokens.txt"),
                    onToggleListener = {},
                    onThreshold = {},
                    onSaveTrigger = {},
                    onDeleteTrigger = {},
                    onTestFlashlight = {},
                    onUnderstand = {},
                    onCancelPending = {},
                    onTestTts = { testTtsCount++ },
                )
            }
        }

        composeTestRule.onNodeWithTag("VoicePageList")
            .performScrollToNode(hasText("Test Text-to-Speech"))
        composeTestRule.onNodeWithText("Test Text-to-Speech")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, testTtsCount)
    }

    @Test
    fun `live command transcript is visible while the microphone is capturing`() {
        composeTestRule.setContent {
            MaterialTheme {
                VoicePage(
                    listener = ListenerUiState(
                        isRunning = true,
                        isCommandActive = true,
                        isCapturingSpeech = true,
                        liveTranscript = "turn the light on",
                    ),
                    selection = EngineSelection(),
                    triggers = emptyList(),
                    tokensFile = File("tokens.txt"),
                    onToggleListener = {},
                    onThreshold = {},
                    onSaveTrigger = {},
                    onDeleteTrigger = {},
                    onTestFlashlight = {},
                    onUnderstand = {},
                    onCancelPending = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("VoicePageList")
            .performScrollToNode(hasText("LIVE TRANSCRIPT"))
        composeTestRule.onNodeWithText("LIVE TRANSCRIPT").assertIsDisplayed()
        composeTestRule.onNodeWithTag("VoicePageList")
            .performScrollToNode(hasText("turn the light on"))
        composeTestRule.onNodeWithText("turn the light on").assertIsDisplayed()
    }
}

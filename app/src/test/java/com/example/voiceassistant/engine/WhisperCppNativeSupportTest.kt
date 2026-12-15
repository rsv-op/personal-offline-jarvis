package com.example.voiceassistant.engine

import com.example.voiceassistant.BuildConfig
import org.junit.Assert.assertTrue
import org.junit.Test

class WhisperCppNativeSupportTest {
    @Test fun `native Whisper cpp is enabled in the default build`() {
        assertTrue("Build with -PenableWhisperCpp=false only for explicit opt-out", BuildConfig.WHISPER_CPP_ENABLED)
    }
}

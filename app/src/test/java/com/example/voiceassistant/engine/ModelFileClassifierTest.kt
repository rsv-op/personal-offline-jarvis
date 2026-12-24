package com.example.voiceassistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelFileClassifierTest {
    @Test fun `discovers Whisper cpp GGML bin files`() {
        assertEquals(ModelFileKind.WHISPER_BIN, ModelFileClassifier.classify("ggml-base.en.bin"))
    }

    @Test fun `recognizes sherpa zip archives`() {
        assertEquals(ModelFileKind.SHERPA_ARCHIVE, ModelFileClassifier.classify("streaming-model.zip"))
    }

    @Test fun `does not mistake gguf for Whisper bin`() {
        assertEquals(ModelFileKind.GGUF, ModelFileClassifier.classify("model.gguf"))
        assertNull(ModelFileClassifier.classify("notes.txt"))
    }
}

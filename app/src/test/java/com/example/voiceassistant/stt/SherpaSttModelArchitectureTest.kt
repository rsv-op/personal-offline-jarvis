package com.example.voiceassistant.stt

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SherpaSttModelArchitectureTest {
    @get:Rule val temp = TemporaryFolder()

    private fun model(vararg names: String): File = temp.newFolder().apply {
        File(this, "tokens.txt").writeText("<unk> 0\n")
        names.forEach { File(this, it).createNewFile() }
    }

    @Test fun `detects offline whisper encoder and decoder`() {
        assertEquals(SherpaSttArchitecture.WHISPER,
            SherpaSttModelArchitecture.detect(model("tiny-encoder.onnx", "tiny-decoder.onnx")))
    }

    @Test fun `detects four-part moonshine`() {
        assertEquals(SherpaSttArchitecture.MOONSHINE,
            SherpaSttModelArchitecture.detect(model("preprocess.onnx", "encode.onnx", "uncached_decode.onnx", "cached_decode.onnx")))
    }

    @Test fun `detects offline transducer`() {
        val directory = model("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx")
        assertEquals(SherpaSttArchitecture.TRANSDUCER, SherpaSttModelArchitecture.detect(directory))
        org.junit.Assert.assertFalse(SherpaSttModelArchitecture.isStreamingTransducer(directory))
    }

    @Test fun `recognizes streaming zipformer files for online partial decoding`() {
        val directory = model(
            "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
            "decoder-epoch-99-avg-1-chunk-16-left-128.onnx",
            "joiner-epoch-99-avg-1-chunk-16-left-128.onnx",
        )

        assertEquals(SherpaSttArchitecture.TRANSDUCER, SherpaSttModelArchitecture.detect(directory))
        org.junit.Assert.assertTrue(SherpaSttModelArchitecture.isStreamingTransducer(directory))
    }

    @Test fun `detects models with prefixed sherpa token vocabularies`() {
        val directory = temp.newFolder().apply {
            File(this, "base.en-tokens.txt").writeText("<unk> 0")
            File(this, "base.en-encoder.onnx").createNewFile()
            File(this, "base.en-decoder.onnx").createNewFile()
        }

        assertEquals(SherpaSttArchitecture.WHISPER, SherpaSttModelArchitecture.detect(directory))
    }

    @Test fun `detects models with prefixed sherpa token vocabularies`() {
        val directory = temp.newFolder().apply {
            File(this, "base.en-tokens.txt").writeText("<unk> 0")
            File(this, "base.en-encoder.onnx").createNewFile()
            File(this, "base.en-decoder.onnx").createNewFile()
        }

        assertEquals(SherpaSttArchitecture.WHISPER, SherpaSttModelArchitecture.detect(directory))
    }

    @Test fun `does not classify incomplete model`() {
        assertNull(SherpaSttModelArchitecture.detect(model("encoder.onnx")))
    }
}

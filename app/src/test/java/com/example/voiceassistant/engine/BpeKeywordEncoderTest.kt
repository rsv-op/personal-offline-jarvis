package com.example.voiceassistant.engine

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BpeKeywordEncoderTest {
    @Test fun `greedily chooses longest matching uppercase word marker tokens`() {
        val tokens = File.createTempFile("tokens", ".txt")
        try {
            tokens.writeText("▁ 0\n▁HEY 1\n▁HE 2\nY 3\n▁JAR 4\nVIS 5\n")
            val result = BpeKeywordEncoder(tokens).encode("hey Jarvis")
            assertTrue(result.isValid)
            assertEquals(listOf("▁HEY", "▁JAR", "VIS"), result.tokens)
        } finally { tokens.delete() }
    }

    @Test fun `reports an unencodable substring`() {
        val tokens = File.createTempFile("tokens", ".txt")
        try {
            tokens.writeText("▁ 0\n▁HEY 1\n")
            val result = BpeKeywordEncoder(tokens).encode("Hey Zebra")
            assertFalse(result.isValid)
            assertTrue(result.error.orEmpty().contains("▁ZEBRA"))
        } finally { tokens.delete() }
    }
}

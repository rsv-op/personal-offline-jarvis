package com.example.voiceassistant.engine

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KeywordFileValidatorTest {
    @Test fun `bundled asset contains only the required triggers`() {
        val file = File("src/main/assets/kws/keywords.txt")
        assertTrue(file.isFile)
        KeywordFileValidator.validate(file)
        val labels = file.readLines().map { it.substringAfterLast('@') }
        assertTrue(labels == listOf("BRUV", "ARE_YOU_THERE", "JARVIS", "UNDERSTAND"))
    }

    @Test fun `legacy trigger is rejected`() {
        val source = File("src/main/assets/kws/keywords.txt").readText()
        val temporary = File.createTempFile("invalid-keywords", ".txt")
        try {
            temporary.writeText(source.replace("@BRUV", "@HERETIC"))
            try {
                KeywordFileValidator.validate(temporary)
                fail("Legacy trigger must not validate")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        } finally {
            temporary.delete()
        }
    }
}

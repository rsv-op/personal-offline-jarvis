package com.example.voiceassistant.stt

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SherpaTokenFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun `recognizes exact and sherpa prefixed token filenames only`() {
        assertTrue(SherpaTokenFiles.isTokenFileName("tokens.txt"))
        assertTrue(SherpaTokenFiles.isTokenFileName("base.en-tokens.txt"))
        assertTrue(SherpaTokenFiles.isTokenFileName("tiny.en-TOKENS.TXT"))
        assertFalse(SherpaTokenFiles.isTokenFileName("model-tokens.txt.bak"))
        assertFalse(SherpaTokenFiles.isTokenFileName("notes.txt"))
    }

    @Test
    fun `exact root tokens file takes precedence over prefixed variants`() {
        val directory = temp.newFolder("model")
        File(directory, "tiny.en-tokens.txt").writeText("tiny vocab\n")
        val exact = File(directory, "tokens.txt").apply { writeText("exact vocab\n") }

        assertEquals(exact, SherpaTokenFiles.find(directory))
        assertEquals("tokens.txt", SherpaTokenFiles.selectTokenFileName(listOf("tiny.en-tokens.txt", "tokens.txt")))
    }

    @Test
    fun `prefixed root files are selected deterministically and recursively`() {
        val directory = temp.newFolder("nested-model")
        File(directory, "tiny.en-tokens.txt").writeText("tiny vocab\n")
        File(directory, "base.en-tokens.txt").writeText("base vocab\n")
        val nested = File(directory, "nested").apply { mkdirs() }
        File(nested, "tokens.txt").writeText("nested vocab\n")

        assertEquals(File(directory, "base.en-tokens.txt"), SherpaTokenFiles.find(directory))
        assertEquals("base.en-tokens.txt", SherpaTokenFiles.selectTokenFileName(
            listOf("tiny.en-tokens.txt", "base.en-tokens.txt"),
        ))
    }

    @Test
    fun `prefixed vocabularies must be non empty and contain non blank text`() {
        val directory = temp.newFolder("empty-model")
        val tokens = File(directory, "base.en-tokens.txt").apply { writeText(" \n\t\n") }

        assertNotNull(SherpaTokenFiles.find(directory))
        assertFalse(SherpaTokenFiles.isUsable(tokens))
        assertNull(SherpaTokenFiles.find(temp.newFolder("no-tokens")))
    }
}

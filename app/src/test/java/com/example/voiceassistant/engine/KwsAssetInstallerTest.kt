package com.example.voiceassistant.engine

import android.content.Context
import android.content.res.AssetManager
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class KwsAssetInstallerTest {
    @Test
    fun `installs bundled KWS files directly under destination without temp files`() {
        val filesDir = Files.createTempDirectory("kws-installer-test").toFile()
        val assets = mock(AssetManager::class.java)
        val context = mock(Context::class.java)
        val assetNames = listOf(
            "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
            "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "tokens.txt",
            "keywords.txt",
        )
        `when`(context.filesDir).thenReturn(filesDir)
        `when`(context.assets).thenReturn(assets)
        `when`(assets.list("kws")).thenReturn(assetNames.toTypedArray())
        assetNames.forEach { name ->
            `when`(assets.list("kws/$name")).thenReturn(emptyArray())
            `when`(assets.open("kws/$name")).thenAnswer {
                ByteArrayInputStream("asset:$name".toByteArray())
            }
        }

        try {
            val installed = KwsAssetInstaller(context).installBundled()
            assertTrue(installed.canonicalFile == File(filesDir, "models/kws-bundled").canonicalFile)
            assetNames.forEach { name ->
                val file = File(installed, name)
                assertTrue("Expected regular non-empty file: $file", file.isFile && file.length() > 0L)
                assertTrue("Asset should be directly in destination", file.parentFile == installed)
            }
            assertTrue("Temporary files should be cleaned up", installed.listFiles().orEmpty().none {
                it.name.endsWith(".tmp")
            })
        } finally {
            filesDir.deleteRecursively()
        }
    }
}

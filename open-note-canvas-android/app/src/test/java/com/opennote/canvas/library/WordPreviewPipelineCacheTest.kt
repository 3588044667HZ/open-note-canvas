package com.opennote.canvas.library

import com.opennote.canvas.core.LibraryCachePolicy
import com.opennote.canvas.core.LibraryFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class WordPreviewPipelineCacheTest {

    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("word-preview-pipeline-test").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun cache(): LibraryPreviewCache =
        LibraryPreviewCache(root, maxBytes = 10L * 1024L * 1024L, clockMs = { 1_700_000_000_000L })

    private fun wordFile(id: String = "word-file") = LibraryFile(
        id = id,
        name = "notes.docx",
        ext = "docx",
        mime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        size = 20L,
        sha256 = "sha-word",
        updatedAt = "2026-12-21T10:00:00Z",
        previewKind = "word",
    )

    @Test
    fun wordPipelineIsUpgradedToV3() {
        assertEquals("word-math-v3", CloudLibraryState.CACHE_PIPELINE_WORD)
        assertEquals("word", CloudLibraryState.CACHE_KIND_WORD)
    }

    @Test
    fun legacyV1AndV2EntriesAreInvalidatedAndReplacedByV3() = runBlocking {
        val cache = cache()
        val file = wordFile()
        val legacyV1 = cache.getOrProduce(file, CloudLibraryState.CACHE_KIND_WORD, "word-math-v1", "docx") {
            it.writeBytes("raw-fallback".toByteArray(Charsets.UTF_8))
        }
        assertTrue(legacyV1.isFile)
        assertNotNull(cache.lookup(file, CloudLibraryState.CACHE_KIND_WORD, "word-math-v1", "docx"))

        assertNull(
            cache.lookup(file, CloudLibraryState.CACHE_KIND_WORD, CloudLibraryState.CACHE_PIPELINE_WORD, "docx"),
        )
        assertFalse("legacy v1 entry must be deleted on v3 lookup", File(root, "word-file").exists())

        val legacyV2 = cache.getOrProduce(file, CloudLibraryState.CACHE_KIND_WORD, "word-math-v2", "docx") {
            it.writeBytes("raw-fallback".toByteArray(Charsets.UTF_8))
        }
        assertTrue(legacyV2.isFile)
        assertNull(
            cache.lookup(file, CloudLibraryState.CACHE_KIND_WORD, CloudLibraryState.CACHE_PIPELINE_WORD, "docx"),
        )
        assertFalse("legacy v2 entry must be deleted on v3 lookup", File(root, "word-file").exists())

        cache.getOrProduce(file, CloudLibraryState.CACHE_KIND_WORD, "word-math-v2", "docx") {
            it.writeBytes("raw-fallback".toByteArray(Charsets.UTF_8))
        }
        val replaced = cache.getOrProduce(
            file,
            CloudLibraryState.CACHE_KIND_WORD,
            CloudLibraryState.CACHE_PIPELINE_WORD,
            "docx",
        ) { work ->
            assertFalse(File(work.parentFile, "meta.json").exists())
            work.writeBytes("math-converted".toByteArray(Charsets.UTF_8))
        }
        assertEquals("math-converted", replaced.readText())
        val meta = LibraryCachePolicy.decode(File(root, "word-file/meta.json").readText())!!
        assertEquals("word-math-v3", meta.pipeline)
        assertEquals("word", meta.kind)
        assertEquals("docx", meta.ext)
        assertNull(cache.lookup(file, CloudLibraryState.CACHE_KIND_WORD, "word-math-v1", "docx"))
        assertNull(cache.lookup(file, CloudLibraryState.CACHE_KIND_WORD, "word-math-v2", "docx"))
    }

    @Test
    fun failedV3ProducerLeavesNoLegacyRawEntryCached() = runBlocking {
        val cache = cache()
        val file = wordFile("failed-word")
        cache.getOrProduce(file, CloudLibraryState.CACHE_KIND_WORD, "word-math-v2", "docx") {
            it.writeBytes("raw-fallback".toByteArray(Charsets.UTF_8))
        }
        assertTrue(File(root, "failed-word/meta.json").isFile)

        var workPath: File? = null
        val failure = runCatching {
            cache.getOrProduce(
                file,
                CloudLibraryState.CACHE_KIND_WORD,
                CloudLibraryState.CACHE_PIPELINE_WORD,
                "docx",
            ) { work ->
                workPath = work
                work.writeBytes("partial".toByteArray(Charsets.UTF_8))
                throw IOException("Failed to convert Word formulas")
            }
        }
        assertTrue(failure.isFailure)
        assertTrue(failure.exceptionOrNull() is IOException)
        assertEquals("Failed to convert Word formulas", failure.exceptionOrNull()?.message)
        assertFalse("part file must be removed", workPath!!.exists())
        assertFalse(File(root, "failed-word").exists())
        assertNull(cache.lookup(file, CloudLibraryState.CACHE_KIND_WORD, "word-math-v2", "docx"))
        assertNull(
            cache.lookup(file, CloudLibraryState.CACHE_KIND_WORD, CloudLibraryState.CACHE_PIPELINE_WORD, "docx"),
        )
    }
}

package com.opennote.canvas.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryCachePolicyTest {

    private fun file(
        id: String = "f1",
        updatedAt: String = "2026-12-21T10:00:00Z",
        sha256: String = "abc",
        size: Long = 100L,
    ) = LibraryFile(id = id, updatedAt = updatedAt, sha256 = sha256, size = size)

    private fun meta(
        version: Int = LibraryCachePolicy.VERSION,
        fileId: String = "f1",
        kind: String = "word",
        pipeline: String = "docx-math-1",
        updatedAt: String = "2026-12-21T10:00:00Z",
        sha256: String = "abc",
        size: Long = 100L,
        ext: String = "docx",
    ) = LibraryCacheMeta(
        version = version,
        fileId = fileId,
        kind = kind,
        pipeline = pipeline,
        updatedAt = updatedAt,
        sha256 = sha256,
        size = size,
        ext = ext,
        cachedAtMs = 123L,
    )

    @Test
    fun freshWhenEverythingMatches() {
        assertTrue(LibraryCachePolicy.isFresh(meta(), file(), "word", "docx-math-1"))
    }

    @Test
    fun updatedAtChangeInvalidatesCache() {
        val newer = file(updatedAt = "2026-12-21T10:05:00Z")
        assertFalse(LibraryCachePolicy.isFresh(meta(), newer, "word", "docx-math-1"))
    }

    @Test
    fun missingUpdatedAtOnEitherSideInvalidates() {
        assertFalse(LibraryCachePolicy.isFresh(meta(updatedAt = ""), file(), "word", "docx-math-1"))
        assertFalse(LibraryCachePolicy.isFresh(meta(), file(updatedAt = ""), "word", "docx-math-1"))
        assertTrue(
            LibraryCachePolicy.isFresh(
                meta(updatedAt = ""),
                file(updatedAt = ""),
                "word",
                "docx-math-1",
            ),
        )
    }

    @Test
    fun sha256OrSizeChangeInvalidatesFallback() {
        assertFalse(LibraryCachePolicy.isFresh(meta(), file(sha256 = "def"), "word", "docx-math-1"))
        assertFalse(LibraryCachePolicy.isFresh(meta(), file(size = 101L), "word", "docx-math-1"))
        // Empty fields on either side are ignored so DTOs without sha/size still hit the cache.
        assertTrue(LibraryCachePolicy.isFresh(meta(sha256 = "", size = 0L), file(), "word", "docx-math-1"))
        assertTrue(LibraryCachePolicy.isFresh(meta(), file(sha256 = "", size = 0L), "word", "docx-math-1"))
    }

    @Test
    fun versionKindPipelineOrFileIdChangeInvalidates() {
        assertFalse(LibraryCachePolicy.isFresh(meta(version = LibraryCachePolicy.VERSION + 1), file(), "word", "docx-math-1"))
        assertFalse(LibraryCachePolicy.isFresh(meta(), file(), "pptx", "docx-math-1"))
        assertFalse(LibraryCachePolicy.isFresh(meta(), file(), "word", "docx-math-2"))
        assertFalse(LibraryCachePolicy.isFresh(meta(fileId = "other"), file(), "word", "docx-math-1"))
    }

    @Test
    fun encodeDecodeRoundTripIgnoresUnknownKeys() {
        val text = LibraryCachePolicy.encode(meta())
        val decoded = LibraryCachePolicy.decode(text)
        assertNotNull(decoded)
        assertEquals(meta(), decoded)
        val withExtra = text.dropLast(1) + ",\"futureField\":true}"
        assertEquals(meta(), LibraryCachePolicy.decode(withExtra))
        assertNull(LibraryCachePolicy.decode("not json"))
    }

    @Test
    fun safeIdReplacesUnsafeCharacters() {
        assertEquals("abc-123_x", LibraryCachePolicy.safeId("abc-123_x"))
        assertEquals("a_b_c", LibraryCachePolicy.safeId("a/b c"))
        assertEquals("", LibraryCachePolicy.safeId(""))
    }
}

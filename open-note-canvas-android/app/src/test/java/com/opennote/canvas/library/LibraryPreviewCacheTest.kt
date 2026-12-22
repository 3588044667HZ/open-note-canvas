package com.opennote.canvas.library

import com.opennote.canvas.core.LibraryCacheMeta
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

class LibraryPreviewCacheTest {

    private lateinit var root: File
    private var now = BASE_TIME

    @Before
    fun setUp() {
        root = Files.createTempDirectory("library-preview-cache-test").toFile()
        now = BASE_TIME
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun cache(maxBytes: Long = 10L * 1024L * 1024L): LibraryPreviewCache =
        LibraryPreviewCache(root, maxBytes = maxBytes, clockMs = { now })

    private fun file(
        id: String = "file-1",
        updatedAt: String = "2026-12-21T10:00:00Z",
        sha256: String = "sha-1",
        size: Long = 4L,
    ) = LibraryFile(
        id = id,
        name = "doc.pdf",
        ext = "pdf",
        mime = "application/pdf",
        size = size,
        sha256 = sha256,
        updatedAt = updatedAt,
        previewKind = "pdf",
    )

    private fun bytes(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)

    @Test
    fun missRunsProducerThenCommitsAndHitReusesEntry() = runBlocking {
        val cache = cache()
        val f = file(size = 2L)
        var producerCalls = 0
        var hitCalls = 0
        val first = cache.getOrProduce(f, "pdf", "pdf-v1", "pdf") { work ->
            producerCalls++
            work.writeBytes(bytes("v1"))
        }
        assertEquals(1, producerCalls)
        assertTrue(first.isFile)
        assertEquals("v1", first.readText())
        assertEquals(File(root, "file-1/data.pdf").absolutePath, first.absolutePath)

        val metaFile = File(root, "file-1/meta.json")
        assertTrue(metaFile.isFile)
        val meta = LibraryCachePolicy.decode(metaFile.readText())!!
        assertEquals(LibraryCachePolicy.VERSION, meta.version)
        assertEquals("file-1", meta.fileId)
        assertEquals("pdf", meta.kind)
        assertEquals("pdf-v1", meta.pipeline)
        assertEquals(f.updatedAt, meta.updatedAt)
        assertEquals(f.sha256, meta.sha256)
        assertEquals(f.size, meta.size)
        assertEquals("pdf", meta.ext)
        assertEquals(now, meta.cachedAtMs)
        assertTrue(root.walkTopDown().none { it.name.endsWith(".part") })

        val second = cache.getOrProduce(f, "pdf", "pdf-v1", "pdf", onHit = { hitCalls++ }) { work ->
            producerCalls++
            work.writeBytes(bytes("v2"))
        }
        assertEquals(1, producerCalls)
        assertEquals(1, hitCalls)
        assertEquals(first.absolutePath, second.absolutePath)
        assertEquals("v1", second.readText())
        assertEquals(first.absolutePath, cache.lookup(f, "pdf", "pdf-v1", "pdf")?.absolutePath)
    }

    @Test
    fun updatedAtChangeInvalidatesAndReplacesOldData() = runBlocking {
        val cache = cache()
        val old = file(updatedAt = "2026-12-21T10:00:00Z", size = 3L)
        val oldFile = cache.getOrProduce(old, "pdf", "pdf-v1", "pdf") { it.writeBytes(bytes("old")) }
        assertEquals("old", oldFile.readText())

        now += 60_000L
        val newer = old.copy(updatedAt = "2026-12-21T10:05:00Z")
        var stalePresentDuringProducer = true
        val refreshed = cache.getOrProduce(newer, "pdf", "pdf-v1", "pdf") { work ->
            stalePresentDuringProducer = File(work.parentFile, "data.pdf").exists() ||
                File(work.parentFile, "meta.json").exists()
            work.writeBytes(bytes("new"))
        }
        assertFalse(stalePresentDuringProducer)
        assertEquals("new", refreshed.readText())
        val meta = LibraryCachePolicy.decode(File(root, "file-1/meta.json").readText())!!
        assertEquals(newer.updatedAt, meta.updatedAt)
        assertEquals(now, meta.cachedAtMs)
        assertNotNull(cache.lookup(newer, "pdf", "pdf-v1", "pdf"))
    }

    @Test
    fun lookupStaleDeletesEntryAndDeletesOnInvalidatedDto() = runBlocking {
        val cache = cache()
        val old = file(updatedAt = "2026-12-21T10:00:00Z")
        cache.getOrProduce(old, "pdf", "pdf-v1", "pdf") { it.writeBytes(bytes("old")) }
        assertNotNull(File(root, "file-1/data.pdf"))
        val newer = old.copy(updatedAt = "2026-12-21T10:05:00Z")
        assertNull(cache.lookup(newer, "pdf", "pdf-v1", "pdf"))
        assertFalse(File(root, "file-1").exists())
    }

    @Test
    fun sha256SizeKindAndPipelineMismatchInvalidate() = runBlocking {
        val cache = cache()
        val base = file(sha256 = "sha-a", size = 10L, updatedAt = "2026-12-21T10:00:00Z")
        val produce: suspend (File) -> Unit = { it.writeBytes(bytes("payload")) }

        cache.getOrProduce(base, "pdf", "pdf-v1", "pdf", producer = produce)
        assertNull(cache.lookup(base.copy(sha256 = "sha-b"), "pdf", "pdf-v1", "pdf"))
        assertFalse(File(root, "file-1").exists())

        cache.getOrProduce(base, "pdf", "pdf-v1", "pdf", producer = produce)
        assertNull(cache.lookup(base.copy(size = 11L), "pdf", "pdf-v1", "pdf"))
        assertFalse(File(root, "file-1").exists())

        cache.getOrProduce(base, "pdf", "pdf-v1", "pdf", producer = produce)
        assertNull(cache.lookup(base, "word", "pdf-v1", "pdf"))
        cache.getOrProduce(base, "pdf", "pdf-v1", "pdf", producer = produce)
        assertNull(cache.lookup(base, "pdf", "pdf-v2", "pdf"))
        cache.getOrProduce(base, "pdf", "pdf-v1", "pdf", producer = produce)

        val hit = cache.getOrProduce(base, "pdf", "pdf-v1", "pdf") {
            throw AssertionError("fresh entry must hit without producer")
        }
        assertEquals("payload", hit.readText())
    }

    @Test
    fun corruptMetaAndMissingOrEmptyDataRegenerate() = runBlocking {
        val cache = cache()
        val f = file()
        var calls = 0
        val producer: suspend (File) -> Unit = { work ->
            calls++
            work.writeBytes(bytes("p$calls"))
        }
        var fileHit = cache.getOrProduce(f, "pdf", "pdf-v1", "pdf", producer = producer)
        assertEquals("p1", fileHit.readText())

        File(root, "file-1/meta.json").writeText("{not-json")
        assertNull(cache.lookup(f, "pdf", "pdf-v1", "pdf"))
        assertFalse(File(root, "file-1").exists())
        fileHit = cache.getOrProduce(f, "pdf", "pdf-v1", "pdf", producer = producer)
        assertEquals(2, calls)
        assertEquals("p2", fileHit.readText())

        File(root, "file-1/data.pdf").delete()
        assertNull(cache.lookup(f, "pdf", "pdf-v1", "pdf"))
        assertFalse(File(root, "file-1").exists())
        fileHit = cache.getOrProduce(f, "pdf", "pdf-v1", "pdf", producer = producer)
        assertEquals(3, calls)
        assertEquals("p3", fileHit.readText())

        File(root, "file-1/data.pdf").writeBytes(ByteArray(0))
        assertNull(cache.lookup(f, "pdf", "pdf-v1", "pdf"))
        assertFalse(File(root, "file-1").exists())
        fileHit = cache.getOrProduce(f, "pdf", "pdf-v1", "pdf", producer = producer)
        assertEquals(4, calls)
        assertEquals("p4", fileHit.readText())

        val orphan = File(root, "orphan").apply { mkdirs() }
        File(orphan, "data.pdf").writeBytes(bytes("orphan"))
        assertNull(cache.lookup(file(id = "orphan"), "pdf", "pdf-v1", "pdf"))
        assertFalse(orphan.exists())
    }

    @Test
    fun failedProducerLeavesNoCacheAndNeverReusesStaleEntry() = runBlocking {
        val cache = cache()
        val other = file(id = "keep", size = 3L)
        val kept = cache.getOrProduce(other, "pdf", "pdf-v1", "pdf") { it.writeBytes(bytes("ok!")) }
        val old = file(updatedAt = "2026-12-21T10:00:00Z")
        cache.getOrProduce(old, "pdf", "pdf-v1", "pdf") { it.writeBytes(bytes("stale")) }
        val newer = old.copy(updatedAt = "2026-12-21T11:00:00Z")
        val failure = runCatching {
            cache.getOrProduce(newer, "pdf", "pdf-v1", "pdf") { work ->
                work.writeBytes(bytes("partial"))
                throw IOException("network down")
            }
        }
        assertTrue(failure.isFailure)
        assertTrue(failure.exceptionOrNull() is IOException)
        assertFalse(File(root, "file-1").exists())
        assertNull(cache.lookup(newer, "pdf", "pdf-v1", "pdf"))
        assertNull(cache.lookup(old, "pdf", "pdf-v1", "pdf"))
        assertTrue(kept.isFile)
        assertEquals("ok!", kept.readText())
        assertNotNull(cache.lookup(other, "pdf", "pdf-v1", "pdf"))

        val empty = file(id = "empty", size = 2L)
        val emptyResult = runCatching {
            cache.getOrProduce(empty, "pdf", "pdf-v1", "pdf") { work ->
                work.writeBytes(ByteArray(0))
            }
        }
        assertTrue(emptyResult.isFailure)
        assertNull(cache.lookup(empty, "pdf", "pdf-v1", "pdf"))
        assertFalse(File(root, "empty").exists())

        val recovered = cache.getOrProduce(newer, "pdf", "pdf-v1", "pdf") {
            it.writeBytes(bytes("fresh"))
        }
        assertEquals("fresh", recovered.readText())
        assertNotNull(cache.lookup(other, "pdf", "pdf-v1", "pdf"))
    }

    @Test
    fun lruEvictsOldestUnprotectedEntryAndKeepsCurrent() = runBlocking {
        val cache = cache(maxBytes = 150L)
        val a = file(id = "a", size = 60L)
        val b = file(id = "b", size = 60L)
        val c = file(id = "c", size = 60L)
        val payload = "x".repeat(60)
        now = BASE_TIME + 1_000L
        cache.getOrProduce(a, "pdf", "pdf-v1", "pdf") { it.writeBytes(bytes(payload)) }
        now = BASE_TIME + 2_000L
        cache.getOrProduce(b, "pdf", "pdf-v1", "pdf") { it.writeBytes(bytes(payload)) }
        now = BASE_TIME + 3_000L
        assertNotNull(cache.lookup(a, "pdf", "pdf-v1", "pdf"))
        now = BASE_TIME + 4_000L
        val cFile = cache.getOrProduce(c, "pdf", "pdf-v1", "pdf") { it.writeBytes(bytes(payload)) }
        assertTrue(cFile.isFile)
        assertEquals("x".repeat(60), cFile.readText())
        assertFalse(File(root, "b").exists())
        assertTrue(File(root, "a/data.pdf").isFile)
        assertTrue(File(root, "c/data.pdf").isFile)
        assertEquals(60L, File(root, "a/data.pdf").length())
        assertEquals(60L, File(root, "c/data.pdf").length())
    }

    @Test
    fun currentEntryIsNeverEvictedEvenWhenLargerThanLimit() = runBlocking {
        val cache = cache(maxBytes = 50L)
        val big = file(id = "big", size = 80L)
        val committed = cache.getOrProduce(big, "pdf", "pdf-v1", "pdf") { work ->
            work.writeBytes(bytes("x".repeat(80)))
        }
        assertTrue(committed.isFile)
        assertTrue(File(root, "big/data.pdf").isFile)
        assertNotNull(cache.lookup(big, "pdf", "pdf-v1", "pdf"))

        now += 1_000L
        val small = file(id = "small", size = 10L)
        cache.getOrProduce(small, "pdf", "pdf-v1", "pdf") { it.writeBytes(bytes("y".repeat(10))) }
        assertTrue(File(root, "small/data.pdf").isFile)
        assertFalse(File(root, "big").exists())
    }

    @Test
    fun cleanupRemovesStalePartsCorruptOrphansAndOldEntries() = runBlocking {
        val cache = cache()
        val valid = file(id = "valid", size = 3L)
        val validFile = cache.getOrProduce(valid, "pdf", "pdf-v1", "pdf") { it.writeBytes(bytes("abc")) }
        val entryDir = File(root, "valid")
        val oldPart = File(entryDir, "data.pdf.old.part").apply {
            writeBytes(bytes("old"))
            setLastModified(now - LibraryCachePolicy.STALE_TEMP_MS - 10_000L)
        }
        val freshPart = File(entryDir, "data.pdf.fresh.part").apply {
            writeBytes(bytes("fresh"))
            setLastModified(now)
        }
        val rootOldPart = File(root, "stray.part").apply {
            writeBytes(bytes("stray"))
            setLastModified(now - LibraryCachePolicy.STALE_TEMP_MS - 10_000L)
        }

        val orphanDir = File(root, "orphan").apply { mkdirs() }
        File(orphanDir, "data.pdf").writeBytes(bytes("orphan"))
        val corruptDir = File(root, "corrupt").apply { mkdirs() }
        File(corruptDir, "meta.json").writeText("not json")
        File(corruptDir, "data.pdf").writeBytes(bytes("bad"))
        val badExtDir = File(root, "badext").apply { mkdirs() }
        val badExtMeta = LibraryCacheMeta(
            fileId = "badext",
            kind = "pdf",
            pipeline = "pdf-v1",
            updatedAt = "t",
            ext = "../evil",
            cachedAtMs = now,
        )
        File(badExtDir, "meta.json").writeText(LibraryCachePolicy.encode(badExtMeta))
        File(badExtDir, "data.pdf").writeBytes(bytes("bad"))
        val oldVersionDir = File(root, "oldversion").apply { mkdirs() }
        val oldVersionMeta = LibraryCacheMeta(
            version = LibraryCachePolicy.VERSION + 1,
            fileId = "oldversion",
            kind = "pdf",
            pipeline = "pdf-v1",
            updatedAt = "t",
            ext = "pdf",
            cachedAtMs = now,
        )
        File(oldVersionDir, "meta.json").writeText(LibraryCachePolicy.encode(oldVersionMeta))
        File(oldVersionDir, "data.pdf").writeBytes(bytes("old-version"))

        val oldEntry = file(id = "old")
        cache.getOrProduce(oldEntry, "pdf", "pdf-v1", "pdf") { it.writeBytes(bytes("old!")) }
        File(root, "old/data.pdf").setLastModified(now - LibraryCachePolicy.MAX_AGE_MS - 10_000L)

        cache.cleanup()

        assertFalse(oldPart.exists())
        assertFalse(rootOldPart.exists())
        assertEquals("fresh", freshPart.readText())
        assertFalse(orphanDir.exists())
        assertFalse(corruptDir.exists())
        assertFalse(badExtDir.exists())
        assertFalse(oldVersionDir.exists())
        assertFalse(File(root, "old").exists())
        assertTrue(validFile.isFile)
        assertEquals("abc", validFile.readText())
        assertNotNull(cache.lookup(valid, "pdf", "pdf-v1", "pdf"))
    }

    @Test
    fun safeIdPreventsPathTraversalAndRejectsUnsafeExtOrEmptyId() = runBlocking {
        val cache = cache()
        val tricky = file(id = "../../evil\\dir/file")
        var produced: File? = null
        val result = cache.getOrProduce(tricky, "pdf", "pdf-v1", "pdf") { work ->
            produced = work
            work.writeBytes(bytes("safe"))
        }
        val expectedSafe = LibraryCachePolicy.safeId(tricky.id)
        assertEquals(expectedSafe, result.parentFile?.name)
        assertEquals(root.canonicalFile, result.parentFile?.parentFile?.canonicalFile)
        assertTrue(result.canonicalPath.startsWith(root.canonicalPath + File.separator))
        assertTrue(produced!!.canonicalPath.startsWith(root.canonicalPath + File.separator))
        assertEquals("safe", result.readText())
        assertNotNull(cache.lookup(tricky, "pdf", "pdf-v1", "pdf"))

        val emptyId = file(id = " ")
        assertNull(cache.lookup(emptyId, "pdf", "pdf-v1", "pdf"))
        val emptyFailure = runCatching {
            cache.getOrProduce(emptyId, "pdf", "pdf-v1", "pdf") { it.writeBytes(bytes("x")) }
        }
        assertTrue(emptyFailure.isFailure)

        val ok = file(id = "ok")
        val badExtFailure = runCatching {
            cache.getOrProduce(ok, "pdf", "pdf-v1", "../pdf") { it.writeBytes(bytes("x")) }
        }
        assertTrue(badExtFailure.isFailure)
        assertNull(cache.lookup(ok, "pdf", "pdf-v1", "../pdf"))
        assertFalse(File(root, "ok").exists())

        val valid = file(id = "tampered")
        cache.getOrProduce(valid, "pdf", "pdf-v1", "pdf") { it.writeBytes(bytes("ok")) }
        File(root, "tampered/data.pdf").renameTo(File(root, "tampered/data.ok"))
        val tamperedMeta = LibraryCacheMeta(
            fileId = "tampered",
            kind = "pdf",
            pipeline = "pdf-v1",
            updatedAt = valid.updatedAt,
            sha256 = valid.sha256,
            size = valid.size,
            ext = "../payload",
            cachedAtMs = now,
        )
        File(root, "tampered/meta.json").writeText(LibraryCachePolicy.encode(tamperedMeta))
        assertNull(cache.lookup(valid, "pdf", "pdf-v1", "pdf"))
        assertFalse(File(root, "tampered").exists())
    }

    companion object {
        private const val BASE_TIME = 1_700_000_000_000L
    }
}

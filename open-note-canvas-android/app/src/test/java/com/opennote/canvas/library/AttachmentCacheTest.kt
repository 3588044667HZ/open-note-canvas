package com.opennote.canvas.library

import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class AttachmentCacheTest {

    private lateinit var root: File
    private var now = BASE_TIME

    private val base = "http://192.168.1.10:5000"

    @Before
    fun setUp() {
        root = Files.createTempDirectory("attachment-cache-test").toFile()
        now = BASE_TIME
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    // ---------------------------------------------------------------- helpers

    private fun cache(
        maxBytes: Long = AttachmentCache.DEFAULT_MAX_BYTES,
        maxAgeMs: Long = AttachmentCache.DEFAULT_MAX_AGE_MS,
        clock: () -> Long = { now },
    ) = AttachmentCache(root, maxBytes = maxBytes, maxAgeMs = maxAgeMs, clockMs = clock)

    private fun png(size: Int = 32, fill: Byte = 0x11): ByteArray {
        val bytes = ByteArray(size.coerceAtLeast(8)) { fill }
        val magic = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        System.arraycopy(magic, 0, bytes, 0, magic.size)
        return bytes
    }

    private fun abs(id: String = "attach-1", query: String = "") =
        "$base/api/attachments/$id/download$query"

    private fun rel(id: String = "attach-1", query: String = "") =
        "/api/attachments/$id/download$query"

    private class RecordingFetcher(
        private val handler: (String, String) -> AttachmentFetchResponse?,
    ) : AttachmentFetcher {
        val calls = ArrayList<Pair<String, String>>()
        override suspend fun fetch(url: String, token: String): AttachmentFetchResponse? {
            calls.add(url to token)
            return handler(url, token)
        }
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
    )

    private class HttpResponse(
        val status: Int,
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray = ByteArray(0),
        val declaredLength: Long? = null,
    )

    /** Minimal loopback HTTP/1.1 GET server for testing [HttpAttachmentFetcher] without network. */
    private class TinyHttpServer(private val handler: (HttpRequest) -> HttpResponse) : Closeable {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val executor = Executors.newCachedThreadPool()
        @Volatile
        private var running = true

        val port: Int get() = server.localPort

        fun start() {
            val thread = Thread {
                while (running) {
                    val socket = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    executor.execute { handle(socket) }
                }
            }
            thread.isDaemon = true
            thread.start()
        }

        private fun handle(socket: Socket) {
            runCatching {
                socket.use { s ->
                    s.soTimeout = 5000
                    val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val requestLine = reader.readLine() ?: return
                    val parts = requestLine.split(" ")
                    val headers = HashMap<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            headers[line.substring(0, colon).trim().lowercase()] =
                                line.substring(colon + 1).trim()
                        }
                    }
                    val response = handler(
                        HttpRequest(
                            method = parts.getOrElse(0) { "" },
                            path = parts.getOrElse(1) { "" },
                            headers = headers,
                        ),
                    )
                    val out = s.getOutputStream()
                    val length = response.declaredLength ?: response.body.size.toLong()
                    val head = StringBuilder()
                    head.append("HTTP/1.1 ${response.status} ${if (response.status == 200) "OK" else "ERR"}\r\n")
                    for ((k, v) in response.headers) head.append("$k: $v\r\n")
                    head.append("Content-Length: $length\r\n")
                    head.append("Connection: close\r\n\r\n")
                    out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                    if (length == response.body.size.toLong()) out.write(response.body)
                    out.flush()
                }
            }
        }

        override fun close() {
            running = false
            runCatching { server.close() }
            executor.shutdownNow()
        }
    }

    // ------------------------------------------------------- URL validation

    @Test
    fun acceptsSameOriginAbsoluteAndRootRelativeUrls() {
        val a = normalizeAttachmentUrl(abs("abc-123"), base)
        assertNotNull(a)
        assertEquals("abc-123", a!!.attachId)
        assertEquals("/api/attachments/abc-123/download", a.pathQuery)
        assertEquals(sha256Hex(a.pathQuery), a.cacheKey)

        val r = normalizeAttachmentUrl(rel("abc-123"), base)
        assertEquals(a, r)
        assertEquals(a.cacheKey, r!!.cacheKey)
        assertEquals(a.pathQuery, normalizeAttachmentUrl(rel("abc-123"), base + "/")!!.pathQuery)
    }

    @Test
    fun acceptsOptionalSizeThumbQueryAndNormalizesKey() {
        val a = normalizeAttachmentUrl(abs("id_1", "?size=thumb"), base)!!
        assertEquals("/api/attachments/id_1/download?size=thumb", a.pathQuery)
        val r = normalizeAttachmentUrl(rel("id_1", "?size=thumb"), base)!!
        assertEquals(a, r)
        val plain = normalizeAttachmentUrl(rel("id_1"), base)!!
        assertFalse(a.cacheKey == plain.cacheKey)
    }

    @Test
    fun acceptsUuidStyleIdsAndDotDashUnderscore() {
        val uuid = "550e8400-e29b-41d4-a716-446655440000"
        assertEquals(uuid, normalizeAttachmentUrl(rel(uuid), base)!!.attachId)
        assertEquals("a.b_c-d", normalizeAttachmentUrl(rel("a.b_c-d"), base)!!.attachId)
        val maxLen = "a".repeat(128)
        assertEquals(maxLen, normalizeAttachmentUrl(rel(maxLen), base)!!.attachId)
        assertNull(normalizeAttachmentUrl(rel("a".repeat(129)), base))
    }

    @Test
    fun absoluteUrlIsCaseInsensitiveForSchemeAndHostButSameOrigin() {
        val a = normalizeAttachmentUrl("HTTP://192.168.1.10:5000/api/attachments/abc/download", base)
        assertNotNull(a)
        val b = normalizeAttachmentUrl("http://192.168.1.10:5000/api/attachments/abc/download", "HTTP://192.168.1.10:5000/")
        assertNotNull(b)
        assertEquals(a, b)
    }

    @Test
    fun acceptsAbsoluteUrlsWithDefaultOrExplicitPorts() {
        assertNotNull(normalizeAttachmentUrl("http://example.com/api/attachments/a/download", "http://example.com"))
        assertNotNull(normalizeAttachmentUrl("http://example.com:80/api/attachments/a/download", "http://example.com"))
        assertNotNull(normalizeAttachmentUrl("http://example.com/api/attachments/a/download", "http://example.com:80"))
        assertNotNull(normalizeAttachmentUrl("https://example.com/api/attachments/a/download", "https://example.com"))
        assertNotNull(normalizeAttachmentUrl("https://example.com:443/api/attachments/a/download", "https://example.com:443"))
        assertNotNull(normalizeAttachmentUrl("https://example.com/api/attachments/a/download", "https://example.com:443"))
        assertNotNull(normalizeAttachmentUrl("http://example.com:443/api/attachments/a/download", "http://example.com"))
        assertNotNull(normalizeAttachmentUrl("https://example.com:80/api/attachments/a/download", "https://example.com"))
    }

    @Test
    fun remapsDesktopAttachmentOriginToAndroidSessionBase() {
        val androidBase = "http://10.0.2.2:5000"
        val desktopUrl = "http://192.168.0.6:5000/api/attachments/6486ad4b-51ab-49c5-9d92-0db3a1c00ec5/download"
        val mapped = normalizeAttachmentUrl(desktopUrl, androidBase)
        assertNotNull(mapped)
        assertEquals("/api/attachments/6486ad4b-51ab-49c5-9d92-0db3a1c00ec5/download", mapped!!.pathQuery)
        assertEquals(mapped, normalizeAttachmentUrl(rel("6486ad4b-51ab-49c5-9d92-0db3a1c00ec5"), androidBase))
        assertEquals(mapped, normalizeAttachmentUrl(desktopUrl, "http://127.0.0.1:5055"))
    }

    @Test
    fun remappedOriginFetchesFromSessionBaseNotEmbeddedHost() = runBlocking {
        val androidBase = "http://10.0.2.2:5000"
        val desktopUrl = "http://192.168.0.6:5000/api/attachments/remote-id/download"
        val fetcher = RecordingFetcher { _, _ -> AttachmentFetchResponse(png(28), "ready") }
        val hit = cache().getOrFetch(desktopUrl, androidBase, "tok", fetcher)
        assertNotNull(hit)
        assertEquals(1, fetcher.calls.size)
        assertEquals("$androidBase/api/attachments/remote-id/download", fetcher.calls[0].first)
    }

    @Test
    fun rejectsUserinfoUnsupportedSchemesAndRelativePaths() {
        val rejected = listOf(
            "http://user:pass@192.168.1.10:5000/api/attachments/a/download",
            "http://user@192.168.1.10:5000/api/attachments/a/download",
            "http://192.168.1.10:5000@evil.example/api/attachments/a/download",
            "//192.168.1.10:5000/api/attachments/a/download",
            "//evil.example/api/attachments/a/download",
            "file:///api/attachments/a/download",
            "javascript:alert(1)",
            "data:image/png;base64,AAAA",
            "ftp://192.168.1.10:5000/api/attachments/a/download",
            "api/attachments/a/download",
            "../api/attachments/a/download",
            "/api/attachments/a/download#frag",
            "http://192.168.1.10:5000/api/attachments/a/download#frag",
            "http://192.168.1.10:5000/api/attachments/a/download#",
            "",
            "   ",
        )
        for (src in rejected) {
            assertNull("expected reject: $src", normalizeAttachmentUrl(src, base))
        }
    }

    @Test
    fun rejectsPathTraversalOtherApiPathsAndInvalidIds() {
        val rejected = listOf(
            "/api/attachments/../download",
            "/api/attachments/..%2Fdownload/download",
            "/api/attachments/%2e%2e/download",
            "/api/attachments/a%2Fb/download",
            "/api/attachments/a/../download",
            "/api/attachments/./download",
            "/api/attachments/a..b/download",
            "/api/attachments//download",
            "/api/attachments//download",
            "/api/attachments/a/download/extra",
            "/api/attachments/a/download/",
            "/api/attachments/a/thumb",
            "/api/attachments/a/content",
            "/api/library/files/a/content",
            "/api/attachments/download",
            "/api/attachments/a/downloadx",
            "/api/attachments/a%20b/download",
            "/api/attachments/a+b/download",
            "/api/attachments/a b/download",
            "/api/attachments//../download",
            "/api/attachments/" + "x".repeat(129) + "/download",
            "$base/api/attachments/../download",
            "$base/api/attachments/a/download/../b/download",
            "$base/api/library/files/a/content",
            "$base/api/attachments/a/download\\..\\b",
            "http://192.168.1.10:5000/api/attachments/a/download?",
            "/api/attachments/a/download?size=big",
            "/api/attachments/a/download?foo=bar",
            "/api/attachments/a/download?size=thumb&x=1",
            "/api/attachments/a/download?size=thumb&",
            "/api/attachments/a/download?size=",
            "/api/attachments/a/download??size=thumb",
            "/api/attachments/a/download?SIZE=THUMB",
        )
        for (src in rejected) {
            assertNull("expected reject: $src", normalizeAttachmentUrl(src, base))
        }
    }

    @Test
    fun rejectsInvalidBaseUrls() {
        assertNull(normalizeAttachmentUrl(rel(), ""))
        assertNull(normalizeAttachmentUrl(rel(), "ftp://192.168.1.10:5000"))
        assertNull(normalizeAttachmentUrl(rel(), "192.168.1.10:5000"))
        assertNull(normalizeAttachmentUrl(rel(), "http://192.168.1.10:99999"))
        assertNull(normalizeAttachmentUrl(rel(), "http://user@192.168.1.10:5000"))
        assertNull(normalizeAttachmentUrl(rel(), "http://192.168.1.10:5000/sub"))
    }

    // ------------------------------------------------------- MIME magic

    @Test
    fun mimeFromMagicCoversSupportedFormatsAndRejectsOthers() {
        assertEquals("image/png", imageMimeFromMagic(png()))
        assertEquals("image/jpeg", imageMimeFromMagic(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals("image/gif", imageMimeFromMagic("GIF87a123".toByteArray()))
        assertEquals("image/gif", imageMimeFromMagic("GIF89a123".toByteArray()))
        val webp = "RIFF".toByteArray() + byteArrayOf(1, 2, 3, 4) + "WEBP".toByteArray() + byteArrayOf(1, 2)
        assertEquals("image/webp", imageMimeFromMagic(webp))
        assertNull(imageMimeFromMagic(ByteArray(0)))
        assertNull(imageMimeFromMagic("<html>".toByteArray()))
        assertNull(imageMimeFromMagic("RIFF1234WAVE".toByteArray()))
        assertNull(imageMimeFromMagic("GIF88a".toByteArray()))
    }

    // ------------------------------------------------------- cache behavior

    @Test
    fun missDownloadsOnceThenHitsWithoutFetching() = runBlocking {
        val fetcher = RecordingFetcher { _, _ -> AttachmentFetchResponse(png(48), attachmentState = "ready") }
        val c = cache()
        val first = c.getOrFetch(abs(), base, "tok", fetcher)
        assertNotNull(first)
        assertEquals("image/png", first!!.mime)
        assertTrue(first.file.isFile)
        assertEquals(48L, first.file.length())
        assertEquals(1, fetcher.calls.size)
        assertEquals(abs(), fetcher.calls[0].first)
        assertEquals("tok", fetcher.calls[0].second)

        val second = c.getOrFetch(abs(), base, "tok", fetcher)
        assertNotNull(second)
        assertEquals(first.file.absolutePath, second!!.file.absolutePath)
        assertEquals("image/png", second.mime)
        assertEquals(1, fetcher.calls.size)
        assertEquals(1, root.listFiles()!!.size)
        assertTrue(root.listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test
    fun restartNewInstanceStillHitsOffline() = runBlocking {
        val fetcher = RecordingFetcher { _, _ -> AttachmentFetchResponse(png(40)) }
        val first = cache().getOrFetch(rel("offline-id"), base, "tok", fetcher)!!
        val offlineFetcher = RecordingFetcher { _, _ -> fail("offline hit must not fetch"); null }
        val restarted = cache()
        val hit = restarted.getOrFetch(rel("offline-id"), base, "tok", offlineFetcher)
        assertNotNull(hit)
        assertEquals(first.file.absolutePath, hit!!.file.absolutePath)
        assertEquals("image/png", hit.mime)
        assertEquals(0, offlineFetcher.calls.size)
        // Offline lookup without token also works.
        assertNotNull(restarted.lookup(rel("offline-id"), base))
    }

    @Test
    fun sameAbsoluteAndRootRelativeShareEntryAndRequestUsesBasePlusPathQuery() = runBlocking {
        val fetcher = RecordingFetcher { _, _ -> AttachmentFetchResponse(png(36), attachmentState = "ready") }
        val c = cache()
        val a = c.getOrFetch(abs("shared", "?size=thumb"), base, "tok", fetcher)!!
        val b = c.getOrFetch("$base/api/attachments/shared/download?size=thumb", base, "tok", fetcher)!!
        val r = c.getOrFetch(rel("shared", "?size=thumb"), base, "tok", fetcher)!!
        assertEquals(a.file.absolutePath, b.file.absolutePath)
        assertEquals(a.file.absolutePath, r.file.absolutePath)
        assertEquals(1, fetcher.calls.size)
        assertEquals("$base/api/attachments/shared/download?size=thumb", fetcher.calls[0].first)
    }

    @Test
    fun differentQueryKeysAreStoredSeparately() = runBlocking {
        val fetcher = RecordingFetcher { url, _ ->
            val bytes = if (url.endsWith("?size=thumb")) png(20, 0x22) else png(30, 0x33)
            AttachmentFetchResponse(bytes, attachmentState = "ready")
        }
        val c = cache()
        val plain = c.getOrFetch(rel("k"), base, "tok", fetcher)!!
        val thumb = c.getOrFetch(rel("k", "?size=thumb"), base, "tok", fetcher)!!
        assertFalse(plain.file.absolutePath == thumb.file.absolutePath)
        assertEquals(30L, plain.file.length())
        assertEquals(20L, thumb.file.length())
        assertEquals(2, fetcher.calls.size)
        assertEquals(2, root.listFiles()!!.count { it.name.endsWith(".att") })
        // Each key remains an independent cache hit.
        assertNotNull(c.getOrFetch(rel("k"), base, "tok", fetcher))
        assertNotNull(c.getOrFetch(rel("k", "?size=thumb"), base, "tok", fetcher))
        assertEquals(2, fetcher.calls.size)
    }

    @Test
    fun invalidUrlNeverFetchesOrCaches() = runBlocking {
        val fetcher = RecordingFetcher { _, _ -> fail("invalid URL must not fetch"); null }
        val c = cache()
        assertNull(c.getOrFetch("http://evil.example/api/attachments/a/thumb", base, "tok", fetcher))
        assertNull(c.getOrFetch("http://evil.example/api/library/files/a/content", base, "tok", fetcher))
        assertNull(c.getOrFetch("/api/library/files/a/content", base, "tok", fetcher))
        assertNull(c.getOrFetch("javascript:alert(1)", base, "tok", fetcher))
        assertEquals(0, fetcher.calls.size)
        assertNull(c.lookup(rel(), base))
    }

    @Test
    fun hitTouchesMtimeAndLruEvictionRemovesLeastRecentlyUsed() = runBlocking {
        val fetcher = RecordingFetcher { url, _ ->
            AttachmentFetchResponse(png(100), attachmentState = "ready", contentType = url)
        }
        // maxBytes fits exactly two 100-byte entries.
        val c = cache(maxBytes = 200)
        val a = c.getOrFetch(rel("a"), base, "tok", fetcher)!!
        assertEquals(BASE_TIME, a.file.lastModified())
        now += 60_000
        val b = c.getOrFetch(rel("b"), base, "tok", fetcher)!!
        assertEquals(BASE_TIME + 60_000, b.file.lastModified())
        assertEquals(BASE_TIME, a.file.lastModified())

        now += 60_000
        val aHit = c.getOrFetch(rel("a"), base, "tok", fetcher)!!
        assertEquals(a.file.absolutePath, aHit.file.absolutePath)
        assertEquals(BASE_TIME + 120_000, a.file.lastModified())
        assertEquals(2, fetcher.calls.size)

        now += 60_000
        val d = c.getOrFetch(rel("c"), base, "tok", fetcher)!!
        assertTrue(d.file.isFile)
        assertTrue("a should remain after touch", a.file.isFile)
        assertFalse("b should be evicted as LRU", b.file.isFile)
        assertEquals(2, root.listFiles()!!.count { it.name.endsWith(".att") })
    }

    @Test
    fun totalSizeLimitEvictsOldestEntries() = runBlocking {
        val fetcher = RecordingFetcher { _, _ -> AttachmentFetchResponse(png(60)) }
        val c = cache(maxBytes = 130)
        val e1 = c.getOrFetch(rel("one"), base, "tok", fetcher)!!
        now += 60_000
        val e2 = c.getOrFetch(rel("two"), base, "tok", fetcher)!!
        assertTrue(e1.file.isFile)
        assertTrue(e2.file.isFile)
        now += 60_000
        val e3 = c.getOrFetch(rel("three"), base, "tok", fetcher)!!
        assertTrue(e3.file.isFile)
        var total = 0L
        root.listFiles()!!.filter { it.name.endsWith(".att") }.forEach { total += it.length() }
        assertTrue("total $total should be <= 130", total <= 130L)
        assertTrue(e3.file.isFile)
        assertFalse(e1.file.isFile)
        assertTrue(e2.file.isFile)
    }

    @Test
    fun expiresEntriesAfterMaxAgeOnLookupAndCleanup() = runBlocking {
        val fetcher = RecordingFetcher { _, _ -> AttachmentFetchResponse(png(32)) }
        val c = cache()
        val entry = c.getOrFetch(rel("old"), base, "tok", fetcher)!!
        assertTrue(entry.file.isFile)

        now = BASE_TIME + AttachmentCache.DEFAULT_MAX_AGE_MS + 1_000
        assertNull(c.lookup(rel("old"), base))
        assertFalse(entry.file.isFile)

        now = BASE_TIME
        val entry2 = c.getOrFetch(rel("old2"), base, "tok", fetcher)!!
        assertTrue(entry2.file.isFile)
        // A restarted instance with clock past 30 days purges it during init cleanup.
        val future = BASE_TIME + 31L * 24L * 60L * 60L * 1000L
        val restarted = cache(clock = { future })
        assertNull(restarted.lookup(rel("old2"), base))
        assertFalse(entry2.file.isFile)
        assertEquals(2, fetcher.calls.size)
    }

    @Test
    fun cleanupRemovesStalePartsOrphansAndCorruptEntries() {
        val validKey = sha256Hex("/api/attachments/keep/download")
        val validFile = File(root, "$validKey.att")
        validFile.writeBytes(png(24))
        validFile.setLastModified(BASE_TIME)
        val stalePart = File(root, "abcdef.part").apply { writeBytes(png(16)) }
        val uuidPart = File(root, "${sha256Hex("x")}.${"11111111-1111-1111-1111-111111111111"}.part")
            .apply { writeBytes(png(16)) }
        val corruptFile = File(root, "${sha256Hex("/api/attachments/bad/download")}.att")
            .apply { writeBytes("not-an-image".toByteArray()) }
        val emptyFile = File(root, "${sha256Hex("/api/attachments/empty/download")}.att")
            .apply { writeBytes(ByteArray(0)) }
        val orphan = File(root, "random.tmp").apply { writeBytes(png(16)) }
        val orphanDir = File(root, "orphan-dir").apply { mkdirs(); File(this, "child").writeText("x") }

        val c = cache()
        assertTrue(validFile.isFile)
        assertFalse(stalePart.exists())
        assertFalse(uuidPart.exists())
        assertFalse(corruptFile.exists())
        assertFalse(emptyFile.exists())
        assertFalse(orphan.exists())
        assertFalse(orphanDir.exists())
        assertNotNull(c.lookup(rel("keep"), base))
    }

    @Test
    fun failedFetchesReturnNullCacheNothingAndLeaveNoTempFiles() = runBlocking {
        val c = cache()
        val cases: List<Pair<String, RecordingFetcher>> = listOf(
            "null" to RecordingFetcher { _, _ -> null },
            "throw" to RecordingFetcher { _, _ -> throw java.io.IOException("boom") },
            "empty" to RecordingFetcher { _, _ -> AttachmentFetchResponse(ByteArray(0), "ready") },
            "junk" to RecordingFetcher { _, _ -> AttachmentFetchResponse("<html>".toByteArray(), "ready") },
            "pending" to RecordingFetcher { _, _ -> AttachmentFetchResponse(png(24), "pending") },
            "missing" to RecordingFetcher { _, _ -> AttachmentFetchResponse(png(24), "missing") },
            "emptyState" to RecordingFetcher { _, _ -> AttachmentFetchResponse(png(24), "") },
            "oversized" to RecordingFetcher { _, _ ->
                val huge = ByteArray((AttachmentCache.MAX_FETCH_BYTES + 1).toInt())
                System.arraycopy(png(8), 0, huge, 0, 8)
                AttachmentFetchResponse(huge, "ready")
            },
        )
        for ((name, fetcher) in cases) {
            val id = "fail-$name"
            assertNull("expected null for $name", c.getOrFetch(rel(id), base, "tok", fetcher))
            assertNull("nothing cached for $name", c.lookup(rel(id), base))
        }
        val leftovers = root.listFiles()?.map { it.name } ?: emptyList()
        assertTrue("cache should be empty but had $leftovers", leftovers.isEmpty())
    }

    @Test
    fun unauthorizedApiExceptionPropagatesForApiWrapper() = runBlocking {
        val fetcher = RecordingFetcher { _, _ ->
            throw ApiException(ApiCode.UNAUTHORIZED, "HTTP 401", 401)
        }
        val c = cache()
        try {
            c.getOrFetch(rel("auth"), base, "tok", fetcher)
            fail("expected ApiException to propagate")
        } catch (e: ApiException) {
            assertEquals(ApiCode.UNAUTHORIZED, e.code)
            assertEquals(401, e.httpStatus)
        }
        assertTrue(root.listFiles()?.isEmpty() ?: true)

        val other = RecordingFetcher { _, _ ->
            throw ApiException(ApiCode.NOT_FOUND, "missing", 404)
        }
        assertNull(c.getOrFetch(rel("auth"), base, "tok", other))
    }

    @Test
    fun blankTokenOnMissReturnsNullButCacheHitStillWorks() = runBlocking {
        val fetcher = RecordingFetcher { _, _ -> AttachmentFetchResponse(png(24)) }
        val c = cache()
        assertNull(c.getOrFetch(rel("no-token"), base, "", fetcher))
        assertEquals(0, fetcher.calls.size)
        val hit = c.getOrFetch(rel("no-token"), base, "tok", fetcher)
        assertNotNull(hit)
        assertNotNull(c.getOrFetch(rel("no-token"), base, "", fetcher))
        assertEquals(1, fetcher.calls.size)
    }

    @Test
    fun concurrentRequestsForSameKeyFetchOnce() = runBlocking {
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val fetcher = RecordingFetcher { _, _ ->
            calls.incrementAndGet()
            Thread.sleep(80)
            AttachmentFetchResponse(png(40), "ready")
        }
        val c = cache()
        val results = coroutineScope {
            (1..4).map {
                async(Dispatchers.Default) {
                    c.getOrFetch(rel("race"), base, "tok", fetcher)
                }
            }.map { it.await() }
        }
        assertTrue(results.all { it != null })
        assertEquals(1, calls.get())
    }

    // --------------------------------------------------- HTTP fetcher (loopback)

    @Test
    fun httpFetcherSendsBearerChecksStateAndHandlesErrors() = runBlocking {
        val mode = AtomicReference("ready")
        val seenAuth = AtomicReference<String?>(null)
        val payload = png(64)
        val server = TinyHttpServer { request ->
            seenAuth.set(request.headers["authorization"])
            when (mode.get()) {
                "ready" -> HttpResponse(
                    status = 200,
                    headers = mapOf(
                        "X-Attachment-State" to "ready",
                        "Content-Type" to "image/png",
                    ),
                    body = payload,
                )
                "pending" -> {
                    val placeholder = "RIFF\u0004\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1)
                    HttpResponse(
                        status = 200,
                        headers = mapOf("X-Attachment-State" to "pending"),
                        body = placeholder,
                    )
                }
                "missing" -> HttpResponse(
                    status = 200,
                    headers = mapOf("X-Attachment-State" to "missing"),
                    body = payload,
                )
                "404" -> HttpResponse(status = 404)
                "401" -> HttpResponse(status = 401)
                "tooLarge" -> HttpResponse(
                    status = 200,
                    headers = mapOf("X-Attachment-State" to "ready"),
                    declaredLength = AttachmentCache.MAX_FETCH_BYTES + 1,
                )
                else -> HttpResponse(status = 500)
            }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.port}"
            val c = AttachmentCache(File(root, "http-cache"))
            val src = "/api/attachments/http-id/download"

            mode.set("ready")
            val ok = c.getOrFetch(src, baseUrl, "secret-token")
            assertNotNull(ok)
            assertEquals("image/png", ok!!.mime)
            assertEquals(payload.size.toLong(), ok.file.length())
            assertEquals("Bearer secret-token", seenAuth.get())

            mode.set("pending")
            assertNull(c.getOrFetch("/api/attachments/pending-id/download", baseUrl, "secret-token"))
            assertNull(c.lookup("/api/attachments/pending-id/download", baseUrl))

            mode.set("missing")
            assertNull(c.getOrFetch("/api/attachments/missing-id/download", baseUrl, "secret-token"))

            mode.set("404")
            assertNull(c.getOrFetch("/api/attachments/gone/download", baseUrl, "secret-token"))

            mode.set("tooLarge")
            assertNull(c.getOrFetch("/api/attachments/huge/download", baseUrl, "secret-token"))
            val files = File(root, "http-cache").listFiles()?.map { it.name } ?: emptyList()
            assertEquals(1, files.count { it.endsWith(".att") })
            assertTrue(files.none { it.endsWith(".part") })

            mode.set("401")
            try {
                c.getOrFetch("/api/attachments/unauth/download", baseUrl, "secret-token")
                fail("expected ApiException on HTTP 401")
            } catch (e: ApiException) {
                assertEquals(ApiCode.UNAUTHORIZED, e.code)
                assertEquals(401, e.httpStatus)
            }
        } finally {
            server.close()
        }
    }

    companion object {
        private const val BASE_TIME = 1_767_225_600_000L // 2026-01-01T00:00:00Z
    }
}

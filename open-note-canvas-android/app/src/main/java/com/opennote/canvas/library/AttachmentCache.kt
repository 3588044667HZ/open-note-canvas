package com.opennote.canvas.library

import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/** Locally cached Markdown attachment image (server download cached under cacheDir). */
data class MarkdownAttachment(
    val file: File,
    val mime: String,
)

/** Raw response returned by an [AttachmentFetcher] for one attachment download request. */
class AttachmentFetchResponse(
    val bytes: ByteArray,
    val attachmentState: String? = null,
    val contentType: String? = null,
)

/** Network transport used by [AttachmentCache] on cache miss; fakeable in JVM tests. */
fun interface AttachmentFetcher {
    suspend fun fetch(url: String, token: String): AttachmentFetchResponse?
}

/** Normalized attachment URL: request path + query and its stable cache key. */
data class NormalizedAttachmentUrl(
    val attachId: String,
    val pathQuery: String,
    val cacheKey: String,
)

private data class ParsedBase(
    val scheme: String,
    val host: String,
    val port: Int,
)

private val ATTACHMENT_PATH_RE = Regex("^/api/attachments/([A-Za-z0-9._-]{1,128})/download$")
private val HOST_CHARS_RE = Regex("^[A-Za-z0-9.-]+$")
private val PORT_RE = Regex("^[0-9]{1,5}$")
private val CACHE_FILE_RE = Regex("^([0-9a-f]{64})\\.att$")
private const val MAX_URL_LENGTH = 4096
private const val ATTACHMENT_QUERY_THUMB = "size=thumb"

/**
 * Validates and normalizes a Markdown attachment image URL against the current session base URL.
 * Allowed inputs: an absolute http(s) attachment URL on any host (other clients such as Desktop
 * embed their own server origin, e.g. a LAN IP while Android is paired through `10.0.2.2` or
 * `adb reverse`), or a root-relative path. Path must be `/api/attachments/<id>/download` with an
 * optional `?size=thumb`. The supplied host is never contacted: the normalized path is always
 * fetched from [baseUrl]. Everything else (other schemes, userinfo, fragment, path traversal,
 * other API paths, file/javascript/data/relative URLs) returns null.
 * The result's [NormalizedAttachmentUrl.pathQuery] is appended to the base URL for requests and
 * hashed with SHA-256 to form the local cache key.
 */
fun normalizeAttachmentUrl(src: String, baseUrl: String): NormalizedAttachmentUrl? {
    val raw = src.trim()
    if (raw.isEmpty() || raw.length > MAX_URL_LENGTH) return null
    for (ch in raw) {
        if (ch <= ' ' || ch == '\u007F' || ch == '\\' || ch == '#') return null
    }
    parseBaseUrl(baseUrl) ?: return null
    val tail: String
    val lower = raw.lowercase(Locale.ROOT)
    if (raw.startsWith("/")) {
        if (raw.startsWith("//")) return null
        tail = raw
    } else if (lower.startsWith("http://") || lower.startsWith("https://")) {
        val schemeEnd = raw.indexOf("://")
        if (schemeEnd <= 0) return null
        val scheme = raw.substring(0, schemeEnd).lowercase(Locale.ROOT)
        val rest = raw.substring(schemeEnd + 3)
        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' }
        if (authorityEnd <= 0) return null
        val authority = rest.substring(0, authorityEnd)
        parseAuthority(authority, scheme) ?: return null
        tail = rest.substring(authorityEnd)
        if (!tail.startsWith("/")) return null
    } else {
        return null
    }
    return parseAttachmentTail(tail)
}

private fun parseAttachmentTail(tail: String): NormalizedAttachmentUrl? {
    val q = tail.indexOf('?')
    val path = if (q < 0) tail else tail.substring(0, q)
    val query = if (q < 0) null else tail.substring(q + 1)
    val match = ATTACHMENT_PATH_RE.matchEntire(path) ?: return null
    val attachId = match.groupValues[1]
    if (attachId == "." || attachId == ".." || attachId.contains("..")) return null
    val normalizedQuery = when (query) {
        null -> ""
        ATTACHMENT_QUERY_THUMB -> "?$ATTACHMENT_QUERY_THUMB"
        else -> return null
    }
    val pathQuery = "/api/attachments/$attachId/download$normalizedQuery"
    return NormalizedAttachmentUrl(
        attachId = attachId,
        pathQuery = pathQuery,
        cacheKey = sha256Hex(pathQuery),
    )
}

private fun parseBaseUrl(baseUrl: String): ParsedBase? {
    val raw = baseUrl.trim()
    if (raw.isEmpty() || raw.length > MAX_URL_LENGTH) return null
    for (ch in raw) {
        if (ch <= ' ' || ch == '\u007F' || ch == '\\' || ch == '#' || ch == '?' || ch == '@') return null
    }
    val schemeEnd = raw.indexOf("://")
    if (schemeEnd <= 0) return null
    val scheme = raw.substring(0, schemeEnd).lowercase(Locale.ROOT)
    if (scheme != "http" && scheme != "https") return null
    val rest = raw.substring(schemeEnd + 3)
    val slash = rest.indexOf('/')
    val authority = if (slash < 0) rest else rest.substring(0, slash)
    val tail = if (slash < 0) "" else rest.substring(slash)
    if (tail.isNotEmpty() && tail != "/") return null
    val parsed = parseAuthority(authority, scheme) ?: return null
    return ParsedBase(scheme, parsed.first, parsed.second)
}

private fun parseAuthority(authority: String, scheme: String): Pair<String, Int>? {
    if (authority.isEmpty() || authority.length > 255) return null
    if ('@' in authority) return null
    for (ch in authority) {
        if (ch <= ' ' || ch == '\u007F' || ch == '\\' || ch == '/' || ch == '?' || ch == '#') return null
    }
    val host: String
    val portPart: String?
    if (authority.startsWith("[")) {
        val close = authority.indexOf(']')
        if (close <= 1) return null
        host = authority.substring(0, close + 1)
        val rest = authority.substring(close + 1)
        portPart = when {
            rest.isEmpty() -> null
            rest.startsWith(":") -> rest.substring(1)
            else -> return null
        }
        if (!host.substring(1, close).matches(Regex("^[0-9A-Fa-f:.]+$"))) return null
    } else {
        val colon = authority.indexOf(':')
        if (colon >= 0) {
            if (authority.indexOf(':', colon + 1) >= 0) return null
            host = authority.substring(0, colon)
            portPart = authority.substring(colon + 1)
        } else {
            host = authority
            portPart = null
        }
        if (host.isEmpty() || !HOST_CHARS_RE.matches(host)) return null
    }
    val lowerHost = host.lowercase(Locale.ROOT)
    val port = if (portPart == null) {
        defaultPort(scheme)
    } else {
        if (!PORT_RE.matches(portPart)) return null
        val parsedPort = portPart.toIntOrNull() ?: return null
        if (parsedPort !in 1..65535) return null
        parsedPort
    }
    return lowerHost to port
}

private fun defaultPort(scheme: String): Int = if (scheme == "https") 443 else 80

internal fun sha256Hex(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    val hex = "0123456789abcdef"
    val sb = StringBuilder(digest.size * 2)
    for (b in digest) {
        val v = b.toInt() and 0xFF
        sb.append(hex[v ushr 4]).append(hex[v and 0x0F])
    }
    return sb.toString()
}

/** Detects PNG / JPEG / GIF / WEBP from magic bytes; returns null for anything else. */
fun imageMimeFromMagic(bytes: ByteArray, length: Int = bytes.size): String? {
    val len = length.coerceAtMost(bytes.size)
    if (len <= 0) return null
    fun at(i: Int): Int = if (i < len) bytes[i].toInt() and 0xFF else -1
    if (len >= 8 &&
        at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47 &&
        at(4) == 0x0D && at(5) == 0x0A && at(6) == 0x1A && at(7) == 0x0A
    ) {
        return "image/png"
    }
    if (len >= 3 && at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF) return "image/jpeg"
    if (len >= 6 && at(0) == 0x47 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x38 &&
        (at(4) == 0x37 || at(4) == 0x39) && at(5) == 0x61
    ) {
        return "image/gif"
    }
    if (len >= 12 && at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 &&
        at(8) == 0x57 && at(9) == 0x45 && at(10) == 0x42 && at(11) == 0x50
    ) {
        return "image/webp"
    }
    return null
}

private fun mimeFromFile(file: File): String? = try {
    FileInputStream(file).use { input ->
        val header = ByteArray(12)
        var read = 0
        while (read < header.size) {
            val n = input.read(header, read, header.size - read)
            if (n < 0) break
            read += n
        }
        imageMimeFromMagic(header, read)
    }
} catch (_: Exception) {
    null
}

/**
 * Default fetcher for `GET base + /api/attachments/<id>/download(?size=thumb)`. Sends the device
 * Bearer token, disables redirects, enforces connect/read timeouts and the 20MB streaming cap,
 * and treats any `X-Attachment-State` other than `ready` (pending/missing placeholder webp) as
 * failure. HTTP 401 throws [ApiException] with [ApiCode.UNAUTHORIZED] so CloudLibraryState's `api`
 * wrapper can trigger the existing unpair flow. Never logs the token.
 */
object HttpAttachmentFetcher : AttachmentFetcher {
    const val CONNECT_TIMEOUT_MS = 10_000
    const val READ_TIMEOUT_MS = 20_000
    const val STATE_HEADER = "X-Attachment-State"

    override suspend fun fetch(url: String, token: String): AttachmentFetchResponse? {
        var connection: HttpURLConnection? = null
        try {
            val opened = URL(url).openConnection() as? HttpURLConnection ?: return null
            connection = opened
            opened.requestMethod = "GET"
            opened.connectTimeout = CONNECT_TIMEOUT_MS
            opened.readTimeout = READ_TIMEOUT_MS
            opened.instanceFollowRedirects = false
            opened.useCaches = false
            opened.setRequestProperty("Authorization", "Bearer $token")
            opened.setRequestProperty("Accept", "image/*,*/*;q=0.8")
            val status = opened.responseCode
            if (status == 401) {
                throw ApiException(ApiCode.UNAUTHORIZED, "HTTP 401", 401)
            }
            if (status !in 200..299) {
                runCatching { opened.errorStream?.close() }
                return null
            }
            val state = opened.getHeaderField(STATE_HEADER)
            if (state != null && !state.trim().equals("ready", ignoreCase = true)) {
                runCatching { opened.inputStream?.close() }
                return null
            }
            val contentLength = opened.contentLengthLong
            if (contentLength > AttachmentCache.MAX_FETCH_BYTES) return null
            val bytes = opened.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                var oversize = false
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > AttachmentCache.MAX_FETCH_BYTES) {
                        oversize = true
                        break
                    }
                    out.write(buffer, 0, n)
                }
                if (oversize) null else out.toByteArray()
            } ?: return null
            return AttachmentFetchResponse(
                bytes = bytes,
                attachmentState = state,
                contentType = opened.contentType,
            )
        } catch (e: ApiException) {
            if (e.code == ApiCode.UNAUTHORIZED || e.httpStatus == 401) throw e
            return null
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { connection?.disconnect() }
        }
    }
}

/**
 * Persistent local cache for Markdown attachment images (flat files `<sha256(pathQuery)>.att`
 * under [rootDir], typically `cacheDir/library-attachments`). No Android dependencies.
 *
 * Policy: entries must be non-empty, <= 20MB and have a valid image magic (PNG/JPEG/GIF/WEBP);
 * MIME is derived from the magic bytes. Hits touch the file mtime (LRU). Initialization and each
 * commit clean stale `*.part` files, orphan/corrupt entries, entries unused for [maxAgeMs]
 * (default 30 days) and evict least-recently-used entries above [maxBytes] (default 128MB).
 * Writes go to a temporary `.part` file and are atomically renamed into place. All failures
 * return null without caching or leave any temp files behind.
 */
class AttachmentCache(
    rootDir: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val rootDir: File = rootDir.absoluteFile
    private val canonicalRoot: File = runCatching { this.rootDir.canonicalFile }.getOrElse { this.rootDir }
    private val lock = Any()
    private val keyLocks = HashMap<String, Mutex>()
    private val activeParts = HashSet<String>()
    private val producing = HashSet<String>()

    init {
        runCatching { cleanup() }
    }

    /** Offline-only lookup (never touches the network); touches mtime on hit. */
    fun lookup(src: String, baseUrl: String): MarkdownAttachment? {
        val normalized = normalizeAttachmentUrl(src, baseUrl) ?: return null
        synchronized(lock) {
            return lookupLocked(normalized.cacheKey)
        }
    }

    /**
     * Returns the cached attachment for [src], downloading once via [fetcher] on a miss.
     * Invalid/foreign URLs, failed responses, non-ready states and non-image payloads yield null.
     * HTTP 401 [ApiException] (and coroutine cancellation) propagates to the caller so
     * CloudLibraryState can run its existing unauthorized handling.
     */
    suspend fun getOrFetch(
        src: String,
        baseUrl: String,
        token: String,
        fetcher: AttachmentFetcher = HttpAttachmentFetcher,
    ): MarkdownAttachment? {
        val normalized = normalizeAttachmentUrl(src, baseUrl) ?: return null
        synchronized(lock) {
            lookupLocked(normalized.cacheKey)?.let { return it }
        }
        val mutex = synchronized(lock) { keyLocks.getOrPut(normalized.cacheKey) { Mutex() } }
        return mutex.withLock {
            synchronized(lock) {
                lookupLocked(normalized.cacheKey)?.let { return@withLock it }
                producing.add(normalized.cacheKey)
            }
            try {
                if (token.isBlank()) return@withLock null
                val requestUrl = baseUrl.trim().trimEnd('/') + normalized.pathQuery
                val response = fetcher.fetch(requestUrl, token) ?: return@withLock null
                val state = response.attachmentState
                if (state != null && !state.trim().equals("ready", ignoreCase = true)) {
                    return@withLock null
                }
                val bytes = response.bytes
                if (bytes.isEmpty() || bytes.size.toLong() > MAX_FETCH_BYTES) return@withLock null
                val mime = imageMimeFromMagic(bytes) ?: return@withLock null
                val file = synchronized(lock) { commitLocked(normalized.cacheKey, bytes) }
                    ?: return@withLock null
                MarkdownAttachment(file, mime)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (e.code == ApiCode.UNAUTHORIZED || e.httpStatus == 401) throw e
                null
            } catch (_: Exception) {
                null
            } finally {
                synchronized(lock) { producing.remove(normalized.cacheKey) }
            }
        }
    }

    /** Removes stale temp files, orphans, corrupt entries, expired entries and LRU overflow. */
    fun cleanup() {
        synchronized(lock) { cleanupLocked(protectedKey = null) }
    }

    private fun lookupLocked(cacheKey: String): MarkdownAttachment? {
        val file = entryFile(cacheKey)
        if (!isInsideRoot(file) || !file.isFile) return null
        val size = file.length()
        if (size <= 0L || size > MAX_FETCH_BYTES) {
            runCatching { file.delete() }
            return null
        }
        val mime = mimeFromFile(file)
        if (mime == null) {
            runCatching { file.delete() }
            return null
        }
        val now = clockMs()
        val mtime = file.lastModified()
        if (mtime > 0L && now - mtime > maxAgeMs) {
            runCatching { file.delete() }
            return null
        }
        runCatching { file.setLastModified(now) }
        return MarkdownAttachment(file, mime)
    }

    private fun commitLocked(cacheKey: String, bytes: ByteArray): File? {
        val part = File(rootDir, "$cacheKey.${UUID.randomUUID()}.part")
        try {
            ensureRoot()
            activeParts.add(part.name)
            try {
                FileOutputStream(part).use { out ->
                    out.write(bytes)
                    out.flush()
                    runCatching { out.fd.sync() }
                }
                if (!part.isFile || part.length() != bytes.size.toLong()) return null
                val finalFile = entryFile(cacheKey)
                atomicMove(part, finalFile)
                runCatching { finalFile.setLastModified(clockMs()) }
                cleanupLocked(protectedKey = cacheKey)
                return finalFile
            } finally {
                activeParts.remove(part.name)
                runCatching { if (part.exists()) part.delete() }
            }
        } catch (_: Exception) {
            runCatching { part.delete() }
            return null
        }
    }

    private fun cleanupLocked(protectedKey: String?) {
        if (!rootDir.exists()) return
        val now = clockMs()
        val items = rootDir.listFiles() ?: return
        val entries = ArrayList<Entry>()
        for (item in items) {
            if (item.isDirectory) {
                if (isInsideRoot(item)) runCatching { item.deleteRecursively() }
                continue
            }
            if (!item.isFile) continue
            val name = item.name
            if (name.endsWith(PART_SUFFIX)) {
                if (name !in activeParts) runCatching { item.delete() }
                continue
            }
            val key = cacheKeyFromFileName(name)
            if (key == null) {
                runCatching { item.delete() }
                continue
            }
            val isProtected = key == protectedKey || key in producing
            val size = item.length()
            val mime = if (size in 1..MAX_FETCH_BYTES) mimeFromFile(item) else null
            if (mime == null) {
                if (!isProtected) runCatching { item.delete() }
                continue
            }
            val lastAccess = item.lastModified().takeIf { it > 0L } ?: 0L
            if (!isProtected && lastAccess > 0L && now - lastAccess > maxAgeMs) {
                runCatching { item.delete() }
                continue
            }
            entries.add(Entry(key, item, size, lastAccess, isProtected))
        }
        var total = 0L
        for (entry in entries) total += entry.size
        if (total <= maxBytes) return
        val candidates = entries
            .filterNot { it.protected }
            .sortedWith(compareBy<Entry> { it.lastAccess }.thenBy { it.key })
        for (entry in candidates) {
            if (total <= maxBytes) break
            runCatching { entry.file.delete() }
            total -= entry.size
        }
    }

    private fun ensureRoot() {
        if (!rootDir.exists() && !rootDir.mkdirs()) {
            throw java.io.IOException("Cannot create attachment cache directory")
        }
        if (!rootDir.isDirectory || !isInsideRoot(rootDir)) {
            throw java.io.IOException("Attachment cache root is invalid")
        }
    }

    private fun entryFile(cacheKey: String): File = File(rootDir, "$cacheKey$ENTRY_SUFFIX")

    private fun cacheKeyFromFileName(name: String): String? =
        CACHE_FILE_RE.matchEntire(name)?.groupValues?.get(1)

    private fun isInsideRoot(file: File): Boolean {
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        val rootPath = canonicalRoot.path
        val prefix = if (rootPath.endsWith(File.separator)) rootPath else rootPath + File.separator
        val path = canonical.path
        return path == rootPath || path.startsWith(prefix)
    }

    private fun atomicMove(source: File, target: File) {
        target.parentFile?.mkdirs()
        val src = source.toPath()
        val dst = target.toPath()
        try {
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.io.IOException) {
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private data class Entry(
        val key: String,
        val file: File,
        val size: Long,
        val lastAccess: Long,
        val protected: Boolean,
    )

    companion object {
        const val CACHE_DIR_NAME = "library-attachments"
        const val MAX_FETCH_BYTES: Long = 20L * 1024L * 1024L
        const val DEFAULT_MAX_BYTES: Long = 128L * 1024L * 1024L
        const val DEFAULT_MAX_AGE_MS: Long = 30L * 24L * 60L * 60L * 1000L
        private const val ENTRY_SUFFIX = ".att"
        private const val PART_SUFFIX = ".part"
    }
}

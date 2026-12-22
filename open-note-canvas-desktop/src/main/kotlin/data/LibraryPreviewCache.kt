package data

import com.opennote.canvas.core.LibraryCacheMeta
import com.opennote.canvas.core.LibraryCachePolicy
import com.opennote.canvas.core.LibraryFile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

const val PREVIEW_PIPELINE_PDF = "pdf-v1"
const val PREVIEW_PIPELINE_WORD = "word-v1"
const val PREVIEW_PIPELINE_PPTX = "pptx-v1"
const val PREVIEW_PIPELINE_TEXT = "text-v1"
const val PREVIEW_PIPELINE_MARKDOWN = "markdown-v1"
const val PREVIEW_EXT_PDF = "pdf"
const val PREVIEW_EXT_WORD = "docx"
const val PREVIEW_EXT_PPTX = "pptx"
const val PREVIEW_EXT_TEXT = "txt"
const val PREVIEW_EXT_MARKDOWN = "md"
const val MAX_TEXT_PREVIEW_BYTES = 4 * 1024 * 1024

fun previewPipelineFor(kind: String): String = when (kind.trim().lowercase()) {
    "pdf" -> PREVIEW_PIPELINE_PDF
    "word" -> PREVIEW_PIPELINE_WORD
    "pptx" -> PREVIEW_PIPELINE_PPTX
    "text" -> PREVIEW_PIPELINE_TEXT
    "markdown" -> PREVIEW_PIPELINE_MARKDOWN
    else -> kind.trim().lowercase().ifEmpty { "unknown" } + "-v1"
}

fun previewExtFor(kind: String): String = when (kind.trim().lowercase()) {
    "pdf" -> PREVIEW_EXT_PDF
    "word" -> PREVIEW_EXT_WORD
    "pptx" -> PREVIEW_EXT_PPTX
    "text" -> PREVIEW_EXT_TEXT
    "markdown" -> PREVIEW_EXT_MARKDOWN
    else -> "bin"
}

/**
 * Persistent on-disk cache for Cloud Library preview payloads.
 *
 * Layout: `<dir>/<safeId>/meta.json` + `<dir>/<safeId>/data.<ext>`.
 * Freshness follows [LibraryCachePolicy.isFresh] (server `LibraryFile.updatedAt` plus sha/size
 * guards, kind and pipeline version). Writes go through a `.part` file and are atomically renamed
 * into place, with `meta.json` written last. A hit touches the data file mtime for LRU ordering.
 */
class LibraryPreviewCache(
    val dir: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()

    /** Entry directory for [fileId], or null when the id has no filesystem-safe characters. */
    fun entryDirFor(fileId: String): File? {
        val key = LibraryCachePolicy.safeId(fileId)
        if (key.isEmpty()) return null
        return File(dir, key)
    }

    fun metaFileFor(fileId: String): File? = entryDirFor(fileId)?.let { File(it, META_FILE) }

    fun dataFileFor(fileId: String, ext: String): File? =
        entryDirFor(fileId)?.let { File(it, dataName(normalizeExt(ext))) }

    /**
     * Returns the cached data file when [meta] decodes, [LibraryCachePolicy.isFresh] holds, the
     * ext matches and the data file exists and is non-empty. On a hit the data file mtime is
     * touched. Corrupt/missing-data entries are cleared; stale entries are left untouched (and
     * never returned) so a failed re-download does not destroy the previous cached version.
     */
    fun lookup(file: LibraryFile, kind: String, pipeline: String, ext: String): File? = synchronized(lock) {
        val key = keyOrNull(file.id) ?: return null
        val now = clock()
        val entry = File(dir, key)
        if (!entry.isDirectory) return null
        val metaFile = File(entry, META_FILE)
        if (!metaFile.isFile) {
            clearCorruptLocked(key, now)
            return null
        }
        val meta = runCatching { metaFile.readText(Charsets.UTF_8) }.getOrNull()?.let { LibraryCachePolicy.decode(it) }
        if (meta == null) {
            clearCorruptLocked(key, now)
            return null
        }
        val extSafe = normalizeExt(ext)
        val data = File(entry, dataName(extSafe))
        if (!data.isFile || data.length() <= 0L) {
            clearCorruptLocked(key, now)
            return null
        }
        if (meta.ext != extSafe || !LibraryCachePolicy.isFresh(meta, file, kind, pipeline)) {
            return null
        }
        runCatching { data.setLastModified(now) }
        data
    }

    /**
     * Cache hit returns the existing file without calling [producer]; otherwise [producer] writes
     * to a fresh `.part` file in the entry directory and the result is committed atomically.
     * If [producer] fails (or produces an empty file) the part file is removed, the previous entry
     * (if any) is left untouched and the exception is rethrown.
     */
    suspend fun getOrPutFile(
        file: LibraryFile,
        kind: String,
        pipeline: String,
        ext: String,
        maxTotalBytes: Long = LibraryCachePolicy.DEFAULT_MAX_BYTES,
        producer: suspend (partFile: File) -> Unit,
    ): File {
        lookup(file, kind, pipeline, ext)?.let { return it }
        val key = keyOrNull(file.id) ?: throw IOException("Library file id is missing")
        val extSafe = normalizeExt(ext)
        val entry = synchronized(lock) { File(dir, key).apply { mkdirs() } }
        if (!entry.isDirectory) throw IOException("Could not create cache directory: ${entry.absolutePath}")
        val part = File(entry, "data.$extSafe.${uniqueToken()}$PART_SUFFIX")
        try {
            producer(part)
        } catch (e: Throwable) {
            runCatching { if (part.exists()) part.delete() }
            synchronized(lock) { removeEmptyEntryLocked(key) }
            throw e
        }
        if (!part.isFile || part.length() <= 0L) {
            runCatching { if (part.exists()) part.delete() }
            synchronized(lock) { removeEmptyEntryLocked(key) }
            throw IOException("Downloaded preview is empty")
        }
        return synchronized(lock) {
            commitPartLocked(file, key, kind, pipeline, extSafe, part, maxTotalBytes)
        }
    }

    /** Atomically stores non-empty [bytes] as an entry; returns the committed data file (or null for empty input). */
    fun storeBytes(
        file: LibraryFile,
        kind: String,
        pipeline: String,
        ext: String,
        bytes: ByteArray,
        maxTotalBytes: Long = LibraryCachePolicy.DEFAULT_MAX_BYTES,
    ): File? {
        if (bytes.isEmpty()) return null
        val key = keyOrNull(file.id) ?: return null
        val extSafe = normalizeExt(ext)
        return synchronized(lock) {
            val entry = File(dir, key).apply { mkdirs() }
            if (!entry.isDirectory) return null
            val part = File(entry, "data.$extSafe.${uniqueToken()}$PART_SUFFIX")
            try {
                FileOutputStream(part).use { out ->
                    out.write(bytes)
                    out.flush()
                }
                commitPartLocked(file, key, kind, pipeline, extSafe, part, maxTotalBytes)
            } catch (e: Throwable) {
                runCatching { if (part.exists()) part.delete() }
                removeEmptyEntryLocked(key)
                throw e
            }
        }
    }

    /** Removes the whole cache entry for [fileId] (used when a cached file turns out unreadable). */
    fun invalidate(fileId: String) {
        val key = keyOrNull(fileId) ?: return
        synchronized(lock) {
            runCatching { File(dir, key).deleteRecursively() }
        }
    }

    /** Removes stale `.part` files, corrupt meta, orphan entries, expired entries and LRU-evicts over [maxTotalBytes]. */
    fun cleanup(
        maxTotalBytes: Long = LibraryCachePolicy.DEFAULT_MAX_BYTES,
        currentFileId: String? = null,
    ) {
        synchronized(lock) {
            cleanupLocked(maxTotalBytes, currentFileId?.let { keyOrNull(it) }, clock())
        }
    }

    /** Total committed payload bytes currently stored in the cache. */
    fun totalBytes(): Long = synchronized(lock) {
        if (!dir.isDirectory) return 0L
        var total = 0L
        for (entry in dir.listFiles().orEmpty()) {
            if (!entry.isDirectory) continue
            val meta = runCatching { File(entry, META_FILE).readText(Charsets.UTF_8) }.getOrNull()
                ?.let { LibraryCachePolicy.decode(it) } ?: continue
            val data = File(entry, dataName(normalizeExt(meta.ext)))
            if (data.isFile && data.length() > 0L) total += data.length()
        }
        total
    }

    // ---------------------------------------------------------------- internals

    private fun commitPartLocked(
        file: LibraryFile,
        key: String,
        kind: String,
        pipeline: String,
        extSafe: String,
        part: File,
        maxTotalBytes: Long,
    ): File {
        val entry = File(dir, key)
        val data = File(entry, dataName(extSafe))
        val metaFile = File(entry, META_FILE)
        val metaPart = File(entry, "$META_FILE$PART_SUFFIX")
        var dataReplaced = false
        try {
            if (!entry.isDirectory && !entry.mkdirs()) {
                throw IOException("Could not create cache directory: ${entry.absolutePath}")
            }
            moveReplacing(part, data)
            dataReplaced = true
            // Drop payload files for a previous extension (kind change) once the new data is in place.
            entry.listFiles().orEmpty().forEach { f ->
                if (f.isFile && f.name.startsWith(DATA_PREFIX) && !f.name.endsWith(PART_SUFFIX) && f.name != data.name) {
                    runCatching { f.delete() }
                }
            }
            val now = clock()
            val meta = LibraryCacheMeta(
                version = LibraryCachePolicy.VERSION,
                fileId = file.id,
                kind = kind,
                pipeline = pipeline,
                updatedAt = file.updatedAt,
                sha256 = file.sha256,
                size = file.size,
                ext = extSafe,
                cachedAtMs = now,
            )
            runCatching { if (metaPart.exists()) metaPart.delete() }
            FileOutputStream(metaPart).use { out ->
                out.write(LibraryCachePolicy.encode(meta).toByteArray(Charsets.UTF_8))
                out.flush()
                runCatching { out.fd.sync() }
            }
            moveReplacing(metaPart, metaFile)
            runCatching { data.setLastModified(now) }
            cleanupLocked(maxTotalBytes, currentKey = key, nowMs = now)
            return data
        } catch (e: Throwable) {
            runCatching { if (part.exists()) part.delete() }
            runCatching { if (metaPart.exists()) metaPart.delete() }
            if (dataReplaced) {
                runCatching { if (metaFile.exists()) metaFile.delete() }
                runCatching { if (data.exists()) data.delete() }
                removeEmptyEntryLocked(key)
            }
            throw e
        }
    }

    /** Clears a corrupt/missing-data entry while preserving fresh `.part` files of an in-flight producer. */
    private fun clearCorruptLocked(key: String, nowMs: Long) {
        val entry = File(dir, key)
        if (!entry.isDirectory) return
        for (f in entry.listFiles().orEmpty()) {
            if (!f.isFile) continue
            if (f.name.endsWith(PART_SUFFIX) && nowMs - f.lastModified() <= LibraryCachePolicy.STALE_TEMP_MS) continue
            runCatching { f.delete() }
        }
        if (entry.listFiles().isNullOrEmpty()) runCatching { entry.delete() }
    }

    private fun removeEmptyEntryLocked(key: String) {
        val entry = File(dir, key)
        if (entry.isDirectory && entry.listFiles().isNullOrEmpty()) runCatching { entry.delete() }
    }

    private data class EntryStat(
        val key: String,
        val entry: File,
        val data: File,
        val metaFile: File,
        val sizeBytes: Long,
        val lastUsedMs: Long,
        val hasFreshParts: Boolean,
    )

    private fun cleanupLocked(maxTotalBytes: Long, currentKey: String?, nowMs: Long) {
        if (!dir.isDirectory) return
        // Stale .part files directly under the cache root (defensive; parts normally live in entry dirs).
        dir.listFiles().orEmpty().forEach { f ->
            if (f.isFile && f.name.endsWith(PART_SUFFIX) && nowMs - f.lastModified() > LibraryCachePolicy.STALE_TEMP_MS) {
                runCatching { f.delete() }
            }
        }
        val entries = dir.listFiles().orEmpty().filter { it.isDirectory }
        val stats = mutableListOf<EntryStat>()
        for (entry in entries) {
            val key = entry.name
            var freshParts = 0
            for (f in entry.listFiles().orEmpty()) {
                if (f.isFile && f.name.endsWith(PART_SUFFIX)) {
                    if (nowMs - f.lastModified() > LibraryCachePolicy.STALE_TEMP_MS) {
                        runCatching { f.delete() }
                    } else {
                        freshParts++
                    }
                }
            }
            val metaFile = File(entry, META_FILE)
            val meta = if (metaFile.isFile) {
                runCatching { metaFile.readText(Charsets.UTF_8) }.getOrNull()?.let { LibraryCachePolicy.decode(it) }
            } else {
                null
            }
            if (meta == null) {
                if (freshParts > 0) {
                    for (f in entry.listFiles().orEmpty()) {
                        if (f.isFile && !f.name.endsWith(PART_SUFFIX)) runCatching { f.delete() }
                    }
                } else {
                    runCatching { entry.deleteRecursively() }
                }
                continue
            }
            val data = File(entry, dataName(normalizeExt(meta.ext)))
            if (!data.isFile || data.length() <= 0L) {
                if (key == currentKey) continue
                runCatching { if (data.isFile) data.delete() }
                runCatching { if (metaFile.isFile) metaFile.delete() }
                for (f in entry.listFiles().orEmpty()) {
                    if (f.isFile && !f.name.endsWith(PART_SUFFIX)) runCatching { f.delete() }
                }
                if (freshParts == 0) removeEmptyEntryLocked(key)
                continue
            }
            for (f in entry.listFiles().orEmpty()) {
                if (f.isFile && !f.name.endsWith(PART_SUFFIX) && f.name != data.name && f.name != META_FILE) {
                    runCatching { f.delete() }
                }
            }
            val lastUsed = maxOf(data.lastModified(), meta.cachedAtMs)
            if (key != currentKey && freshParts == 0 && nowMs - lastUsed > LibraryCachePolicy.MAX_AGE_MS) {
                runCatching { entry.deleteRecursively() }
                continue
            }
            stats += EntryStat(key, entry, data, metaFile, data.length(), lastUsed, freshParts > 0)
        }
        var total = stats.sumOf { it.sizeBytes }
        val limit = maxTotalBytes.coerceAtLeast(0L)
        if (total <= limit) return
        val candidates = stats.filter { it.key != currentKey }
            .sortedWith(compareBy<EntryStat> { it.lastUsedMs }.thenBy { it.key })
        for (s in candidates) {
            if (total <= limit) break
            val removed = if (s.hasFreshParts) {
                runCatching {
                    val metaGone = !s.metaFile.exists() || s.metaFile.delete()
                    val dataGone = !s.data.exists() || s.data.delete()
                    metaGone && dataGone
                }.getOrDefault(false)
            } else {
                runCatching { s.entry.deleteRecursively() }.getOrDefault(false)
            }
            if (removed) total -= s.sizeBytes
        }
    }

    private fun keyOrNull(fileId: String): String? =
        LibraryCachePolicy.safeId(fileId).takeIf { it.isNotEmpty() }

    private fun normalizeExt(ext: String): String {
        val cleaned = ext.trim().trimStart('.').lowercase().filter { it.isLetterOrDigit() }
        return cleaned.ifEmpty { "bin" }
    }

    private fun dataName(extSafe: String): String = "$DATA_PREFIX$extSafe"

    private fun uniqueToken(): String {
        return UUID.randomUUID().toString().replace("-", "").take(12)
    }

    private fun moveReplacing(from: File, to: File) {
        to.parentFile?.mkdirs()
        val src = from.toPath()
        val dst = to.toPath()
        try {
            Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return
        } catch (_: AtomicMoveNotSupportedException) {
        } catch (_: IOException) {
            if (!Files.exists(src)) throw IOException("Could not move ${from.name}: source missing")
        }
        try {
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            if (to.exists()) runCatching { to.delete() }
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private const val META_FILE = "meta.json"
        private const val DATA_PREFIX = "data."
        private const val PART_SUFFIX = ".part"
    }
}

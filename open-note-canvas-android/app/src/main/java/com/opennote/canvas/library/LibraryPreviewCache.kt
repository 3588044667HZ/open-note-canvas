package com.opennote.canvas.library

import com.opennote.canvas.core.LibraryCacheMeta
import com.opennote.canvas.core.LibraryCachePolicy
import com.opennote.canvas.core.LibraryFile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Persistent local cache for Cloud Library previews: <root>/<safeId>/meta.json + data.<ext>.
 * Freshness follows [LibraryCachePolicy.isFresh] (server updatedAt, then sha256/size guards).
 * Producers write a *.part temp file inside the entry; commit renames data first and meta.json last.
 */
class LibraryPreviewCache(
    rootDir: File,
    private val maxBytes: Long = LibraryCachePolicy.DEFAULT_MAX_BYTES,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val rootDir: File = rootDir.absoluteFile
    private val canonicalRoot: File = runCatching { this.rootDir.canonicalFile }.getOrElse { this.rootDir }
    private val rootPrefix: String = canonicalRoot.path.let {
        if (it.endsWith(File.separator)) it else it + File.separator
    }

    private val lock = Any()
    private val entryLocks = HashMap<String, Mutex>()
    private val producing = HashSet<String>()

    init {
        runCatching { cleanup() }
    }

    fun lookup(file: LibraryFile, kind: String, pipeline: String, ext: String): File? {
        val safeId = validSafeId(file.id) ?: return null
        if (!isSafeExt(ext)) return null
        synchronized(lock) {
            return lookupEntryLocked(safeId, file, kind, pipeline, ext)
        }
    }

    suspend fun getOrProduce(
        file: LibraryFile,
        kind: String,
        pipeline: String,
        ext: String,
        onHit: (() -> Unit)? = null,
        producer: suspend (File) -> Unit,
    ): File {
        val safeId = validSafeId(file.id) ?: throw IOException("Invalid library file id for cache")
        require(isSafeExt(ext)) { "Invalid cache extension: $ext" }
        require(kind.isNotBlank() && pipeline.isNotBlank()) { "Invalid cache kind or pipeline" }
        val mutex = synchronized(lock) { entryLocks.getOrPut(safeId) { Mutex() } }
        return mutex.withLock {
            val hit = synchronized(lock) { lookupEntryLocked(safeId, file, kind, pipeline, ext) }
            if (hit != null) {
                onHit?.invoke()
                return@withLock hit
            }
            val entryDir = File(rootDir, safeId)
            val work = File(entryDir, "${dataFileName(ext)}.${UUID.randomUUID()}.part")
            synchronized(lock) { producing.add(safeId) }
            try {
                synchronized(lock) { ensureEntryDir(safeId, entryDir) }
                producer(work)
                if (!work.isFile || work.length() <= 0L) {
                    throw IOException("Preview cache entry is empty")
                }
                synchronized(lock) {
                    commitLocked(entryDir, safeId, work, file, kind, pipeline, ext)
                    cleanupLocked(protectedId = safeId)
                    File(entryDir, dataFileName(ext))
                }
            } catch (t: Throwable) {
                runCatching { work.delete() }
                synchronized(lock) {
                    runCatching {
                        if (entryDir.isDirectory && entryDir.listFiles()?.isEmpty() == true) entryDir.delete()
                    }
                }
                throw t
            } finally {
                synchronized(lock) { producing.remove(safeId) }
            }
        }
    }

    fun cleanup() {
        synchronized(lock) { cleanupLocked(protectedId = null) }
    }

    private fun lookupEntryLocked(
        safeId: String,
        file: LibraryFile,
        kind: String,
        pipeline: String,
        ext: String,
    ): File? {
        val entryDir = File(rootDir, safeId)
        if (!isInsideRoot(entryDir) || !entryDir.isDirectory) return null
        val meta = readMeta(File(entryDir, META_FILE))
        val data = meta
            ?.takeIf { it.ext == ext && isSafeExt(it.ext) && metaVersionValid(it) }
            ?.let { File(entryDir, dataFileName(it.ext)) }
        val hit = meta != null &&
            data != null &&
            LibraryCachePolicy.safeId(meta.fileId) == safeId &&
            LibraryCachePolicy.isFresh(meta, file, kind, pipeline) &&
            data.isFile &&
            data.length() > 0L
        if (!hit) {
            invalidateEntryLocked(entryDir, safeId)
            return null
        }
        runCatching { data!!.setLastModified(clockMs()) }
        return data
    }

    private fun invalidateEntryLocked(entryDir: File, safeId: String) {
        if (safeId in producing) return
        if (!isInsideRoot(entryDir)) return
        runCatching { entryDir.deleteRecursively() }
    }

    private fun ensureEntryDir(safeId: String, entryDir: File) {
        if (!entryDir.exists() && !entryDir.mkdirs()) {
            throw IOException("Cannot create cache directory")
        }
        if (!isInsideRoot(entryDir)) {
            throw IOException("Cache path escapes root")
        }
    }

    private fun commitLocked(
        entryDir: File,
        safeId: String,
        work: File,
        file: LibraryFile,
        kind: String,
        pipeline: String,
        ext: String,
    ) {
        ensureEntryDir(safeId, entryDir)
        val now = clockMs()
        val finalData = File(entryDir, dataFileName(ext))
        entryDir.listFiles()?.forEach { child ->
            if (child.isFile && child.name.startsWith("data.") &&
                child.name != finalData.name && !child.name.endsWith(PART_SUFFIX)
            ) {
                runCatching { child.delete() }
            }
        }
        atomicMove(work, finalData)
        runCatching { finalData.setLastModified(now) }
        val meta = LibraryCacheMeta(
            version = LibraryCachePolicy.VERSION,
            fileId = file.id,
            kind = kind,
            pipeline = pipeline,
            updatedAt = file.updatedAt,
            sha256 = file.sha256,
            size = file.size,
            ext = ext,
            cachedAtMs = now,
        )
        val metaFile = File(entryDir, META_FILE)
        val metaPart = File(entryDir, "$META_FILE.${UUID.randomUUID()}.part")
        try {
            metaPart.writeText(LibraryCachePolicy.encode(meta), Charsets.UTF_8)
            atomicMove(metaPart, metaFile)
        } catch (t: Throwable) {
            runCatching { metaPart.delete() }
            runCatching { finalData.delete() }
            throw t
        }
    }

    private fun cleanupLocked(protectedId: String?) {
        val now = clockMs()
        val items = rootDir.listFiles() ?: return
        val entries = ArrayList<Entry>()
        for (item in items) {
            if (item.isFile) {
                if (item.name.endsWith(PART_SUFFIX) && isStalePart(item, now)) {
                    runCatching { item.delete() }
                }
                continue
            }
            if (!item.isDirectory) continue
            val safeId = item.name
            item.listFiles()?.forEach { child ->
                if (child.isFile && child.name.endsWith(PART_SUFFIX) && isStalePart(child, now)) {
                    runCatching { child.delete() }
                }
            }
            val metaFile = File(item, META_FILE)
            val meta = if (metaFile.isFile) readMeta(metaFile) else null
            val validMeta = meta != null &&
                metaVersionValid(meta) &&
                isSafeExt(meta.ext) &&
                meta.kind.isNotBlank() &&
                meta.pipeline.isNotBlank() &&
                LibraryCachePolicy.safeId(meta.fileId) == safeId
            val data = if (validMeta) File(item, dataFileName(meta!!.ext)) else null
            val dataValid = data != null && data.isFile && data.length() > 0L
            val active = safeId in producing || safeId == protectedId
            if (active) {
                if (validMeta && dataValid) {
                    entries.add(
                        Entry(
                            dir = item,
                            safeId = safeId,
                            size = data!!.length(),
                            lastAccess = lastAccessMs(data, meta!!),
                            protected = true,
                        ),
                    )
                }
                continue
            }
            if (!validMeta || !dataValid) {
                deleteDir(item)
                continue
            }
            val lastAccess = lastAccessMs(data!!, meta!!)
            if (lastAccess > 0L && now - lastAccess > LibraryCachePolicy.MAX_AGE_MS) {
                deleteDir(item)
                continue
            }
            entries.add(Entry(item, safeId, data.length(), lastAccess, protected = false))
        }
        var total = 0L
        for (entry in entries) total += entry.size
        if (total <= maxBytes) return
        val candidates = entries
            .filterNot { it.protected }
            .sortedWith(compareBy<Entry> { it.lastAccess }.thenBy { it.safeId })
        for (entry in candidates) {
            if (total <= maxBytes) break
            deleteDir(entry.dir)
            total -= entry.size
        }
    }

    private fun readMeta(metaFile: File): LibraryCacheMeta? {
        if (!metaFile.isFile) return null
        return runCatching {
            LibraryCachePolicy.decode(metaFile.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    private fun metaVersionValid(meta: LibraryCacheMeta): Boolean =
        meta.version == LibraryCachePolicy.VERSION

    private fun lastAccessMs(data: File, meta: LibraryCacheMeta): Long {
        val mtime = data.lastModified()
        return if (mtime > 0L) mtime else meta.cachedAtMs
    }

    private fun isStalePart(file: File, now: Long): Boolean {
        val mtime = file.lastModified()
        return mtime > 0L && now - mtime > LibraryCachePolicy.STALE_TEMP_MS
    }

    private fun deleteDir(dir: File) {
        if (!isInsideRoot(dir)) return
        runCatching { dir.deleteRecursively() }
    }

    private fun isInsideRoot(file: File): Boolean {
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        val path = canonical.path
        return path == canonicalRoot.path || path.startsWith(rootPrefix)
    }

    private fun validSafeId(fileId: String): String? {
        if (fileId.isBlank()) return null
        val safe = LibraryCachePolicy.safeId(fileId)
        if (safe.isEmpty() || safe == "." || safe == "..") return null
        for (ch in safe) {
            if (ch == '/' || ch == '\\' || ch == '.' || ch == ':' || ch == '\u0000') return null
        }
        return safe
    }

    private fun atomicMove(source: File, target: File) {
        target.parentFile?.mkdirs()
        val src = source.toPath()
        val dst = target.toPath()
        try {
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private data class Entry(
        val dir: File,
        val safeId: String,
        val size: Long,
        val lastAccess: Long,
        val protected: Boolean,
    )

    companion object {
        const val CACHE_DIR_NAME = "library-cache"
        const val META_FILE = "meta.json"
        private const val PART_SUFFIX = ".part"
        private val EXT_REGEX = Regex("[a-z0-9]{1,16}")

        fun isSafeExt(ext: String): Boolean = EXT_REGEX.matches(ext)

        fun dataFileName(ext: String): String = "data.$ext"
    }
}

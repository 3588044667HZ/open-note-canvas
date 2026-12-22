package com.opennote.canvas.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Metadata stored next to a locally cached library preview file.
 *
 * Cache freshness is decided by comparing [updatedAt] (the server's file update time) with the
 * current `LibraryFile.updatedAt`; [sha256] and [size] act as extra guards and as a fallback when
 * a DTO has no update time. [kind] / [pipeline] invalidate entries when the preview type or the
 * client-side preprocessing pipeline changes.
 */
@Serializable
data class LibraryCacheMeta(
    val version: Int = LibraryCachePolicy.VERSION,
    val fileId: String = "",
    val kind: String = "",
    val pipeline: String = "",
    val updatedAt: String = "",
    val sha256: String = "",
    val size: Long = 0L,
    val ext: String = "",
    val cachedAtMs: Long = 0L,
)

object LibraryCachePolicy {
    const val VERSION = 1
    const val DEFAULT_MAX_BYTES = 256L * 1024L * 1024L
    const val STALE_TEMP_MS = 60L * 60L * 1000L
    const val MAX_AGE_MS = 30L * 24L * 60L * 60L * 1000L

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(meta: LibraryCacheMeta): String = json.encodeToString(meta)

    fun decode(text: String): LibraryCacheMeta? =
        runCatching { json.decodeFromString<LibraryCacheMeta>(text) }.getOrNull()

    /**
     * True when the cached [meta] describes the same file version as [file].
     * The primary rule is update-time equality: a changed (or missing on either side) update time
     * invalidates the cache. Content hash / size mismatches also invalidate it.
     */
    fun isFresh(
        meta: LibraryCacheMeta,
        file: LibraryFile,
        kind: String,
        pipeline: String,
    ): Boolean {
        if (meta.version != VERSION) return false
        if (meta.fileId != file.id) return false
        if (meta.kind != kind || meta.pipeline != pipeline) return false
        val fileUpdated = file.updatedAt.trim()
        val metaUpdated = meta.updatedAt.trim()
        if (fileUpdated.isNotEmpty() || metaUpdated.isNotEmpty()) {
            if (metaUpdated != fileUpdated) return false
        }
        if (file.sha256.isNotBlank() && meta.sha256.isNotBlank() && file.sha256 != meta.sha256) {
            return false
        }
        if (file.size > 0L && meta.size > 0L && file.size != meta.size) {
            return false
        }
        return true
    }

    /** Cache-directory/file-name-safe fragment for a library file id. */
    fun safeId(fileId: String): String = buildString(fileId.length) {
        for (ch in fileId) {
            append(if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_')
        }
    }
}

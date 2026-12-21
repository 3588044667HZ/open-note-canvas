package com.opennote.canvas.library

import android.content.Context
import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.effectivePreviewKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val RecentJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    isLenient = false
    prettyPrint = false
}

/**
 * Local-only "recent / continue" history models. Reading and notes histories are kept separately
 * and persisted as a small JSON document (SharedPreferences) on this device.
 */
@Serializable
data class ReadingEntry(
    val fileId: String = "",
    val name: String = "",
    val ext: String = "",
    val folderPath: String? = null,
    val sha256: String = "",
    val previewKind: String = "download",
    val mime: String = "",
    val size: Long = 0L,
    val pageIndex: Int = 0,
    val pageCount: Int = 0,
    val lastReadAt: Long = 0L,
    val folderId: String? = null,
    val fileRef: String = "",
    val originalName: String = "",
    val favorite: Boolean = false,
    val rev: Int = 1,
    val createdAt: String = "",
    val updatedAt: String = "",
) {
    /** Rebuilds a LibraryFile snapshot sufficient for the existing preview / reader open flow. */
    fun toLibraryFile(): LibraryFile = LibraryFile(
        id = fileId,
        folderId = folderId,
        name = name,
        ext = ext,
        mime = mime,
        size = size,
        sha256 = sha256,
        fileRef = fileRef,
        originalName = originalName,
        favorite = favorite,
        rev = rev,
        previewKind = previewKind,
        createdAt = createdAt,
        updatedAt = updatedAt,
        folderPath = folderPath,
    )

    val isPdf: Boolean
        get() = toLibraryFile().effectivePreviewKind.equals("pdf", ignoreCase = true)

    val typeLabel: String
        get() {
            val e = ext.trimStart('.').lowercase()
            return when (e) {
                "pdf" -> "PDF"
                "txt" -> "TXT"
                "md", "markdown" -> "MD"
                "docx" -> "DOCX"
                "pptx" -> "PPTX"
                "" -> previewKind.uppercase().ifBlank { "FILE" }
                else -> e.uppercase()
            }
        }

    /** e.g. "Page 3 / 12" (1-based); when page count is unknown only the page number is shown. */
    val progressLabel: String
        get() {
            val page = pageIndex.coerceAtLeast(0)
            return if (pageCount > 0) {
                "Page ${RecentLogic.clampPage(page, pageCount) + 1} / $pageCount"
            } else {
                "Page ${page + 1}"
            }
        }
}

@Serializable
data class NoteEntry(
    val notebookId: String = "",
    val sectionId: String = "",
    val pageId: String = "",
    val notebookTitle: String = "",
    val sectionTitle: String = "",
    val pageTitle: String = "",
    val lastOpenedAt: Long = 0L,
)

@Serializable
internal data class RecentSnapshot(
    val version: Int = 1,
    val reading: List<ReadingEntry> = emptyList(),
    val notes: List<NoteEntry> = emptyList(),
)

/** A recent-note row resolved against the current notebook tree (latest titles, deletions filtered). */
data class ResolvedNote(
    val notebookId: String,
    val sectionId: String,
    val pageId: String,
    val pageTitle: String,
    val notebookTitle: String,
    val sectionTitle: String,
    val lastOpenedAt: Long,
) {
    val path: String
        get() = "$notebookTitle / $sectionTitle"
}

/** Pure history logic: clamping, dedupe/move-to-front, ordering, caps, SHA reset, tree resolution. */
object RecentLogic {
    const val MAX_ENTRIES = 30
    const val HOME_LIMIT = 10

    fun clampPage(pageIndex: Int, pageCount: Int): Int {
        if (pageCount <= 0) return 0
        return pageIndex.coerceIn(0, pageCount - 1)
    }

    /** True only when both SHA values are present and differ (ignore case/whitespace). */
    fun shaChanged(existingSha: String, newSha: String): Boolean {
        val a = existingSha.trim()
        val b = newSha.trim()
        return a.isNotEmpty() && b.isNotEmpty() && !a.equals(b, ignoreCase = true)
    }

    fun sameSha(a: String, b: String): Boolean = !shaChanged(a, b)

    /** Saved PDF page for [sha256]; SHA change or missing entry resets to page 0. */
    fun initialPdfPage(existing: ReadingEntry?, sha256: String): Int {
        if (existing == null) return 0
        if (shaChanged(existing.sha256, sha256)) return 0
        return clampPage(existing.pageIndex, existing.pageCount)
    }

    fun entryFromFile(
        file: LibraryFile,
        pageIndex: Int = 0,
        pageCount: Int = 0,
        now: Long = 0L,
    ): ReadingEntry = ReadingEntry(
        fileId = file.id,
        name = file.name,
        ext = file.ext,
        folderPath = file.folderPath,
        sha256 = file.sha256,
        previewKind = file.previewKind,
        mime = file.mime,
        size = file.size,
        pageIndex = clampPage(pageIndex, pageCount),
        pageCount = pageCount.coerceAtLeast(0),
        lastReadAt = now,
        folderId = file.folderId,
        fileRef = file.fileRef,
        originalName = file.originalName,
        favorite = file.favorite,
        rev = file.rev,
        createdAt = file.createdAt,
        updatedAt = file.updatedAt,
    )

    fun sortAndCapReading(entries: List<ReadingEntry>, limit: Int = MAX_ENTRIES): List<ReadingEntry> =
        entries.filter { it.fileId.isNotBlank() }
            .sortedByDescending { it.lastReadAt }
            .take(limit.coerceAtLeast(0))

    fun sortAndCapNotes(entries: List<NoteEntry>, limit: Int = MAX_ENTRIES): List<NoteEntry> =
        entries.filter { it.pageId.isNotBlank() && it.notebookId.isNotBlank() && it.sectionId.isNotBlank() }
            .sortedByDescending { it.lastOpenedAt }
            .take(limit.coerceAtLeast(0))

    /** Dedupes by fileId, moves [entry] to the front and applies caps/order/SHA reset. */
    fun upsertReading(
        entries: List<ReadingEntry>,
        entry: ReadingEntry,
        limit: Int = MAX_ENTRIES,
    ): List<ReadingEntry> {
        if (entry.fileId.isBlank()) return entries
        val existing = entries.firstOrNull { it.fileId == entry.fileId }
        val normalized = when {
            existing != null && shaChanged(existing.sha256, entry.sha256) -> entry.copy(pageIndex = 0)
            else -> entry.copy(
                pageIndex = clampPage(entry.pageIndex, entry.pageCount),
                pageCount = entry.pageCount.coerceAtLeast(0),
            )
        }
        return sortAndCapReading(listOf(normalized) + entries.filterNot { it.fileId == entry.fileId }, limit)
    }

    /** Updates PDF progress for an existing entry; missing entry or invalid pageCount is ignored. */
    fun applyPdfProgress(
        entries: List<ReadingEntry>,
        fileId: String,
        sha256: String,
        pageIndex: Int,
        pageCount: Int,
        now: Long,
        limit: Int = MAX_ENTRIES,
    ): List<ReadingEntry>? {
        if (fileId.isBlank() || pageCount <= 0) return null
        val existing = entries.firstOrNull { it.fileId == fileId } ?: return null
        val changed = shaChanged(existing.sha256, sha256)
        val updated = existing.copy(
            sha256 = if (sha256.isNotBlank()) sha256 else existing.sha256,
            pageIndex = if (changed) 0 else clampPage(pageIndex, pageCount),
            pageCount = pageCount,
            lastReadAt = now,
        )
        return sortAndCapReading(
            listOf(updated) + entries.filterNot { it.fileId == fileId },
            limit,
        )
    }

    /** Dedupes notes by pageId, moves to front, refreshes snapshots, orders/caps. */
    fun upsertNote(
        entries: List<NoteEntry>,
        entry: NoteEntry,
        limit: Int = MAX_ENTRIES,
    ): List<NoteEntry> {
        if (entry.pageId.isBlank()) return entries
        return sortAndCapNotes(
            listOf(entry) + entries.filterNot { it.pageId == entry.pageId },
            limit,
        )
    }

    /**
     * Resolves stored note entries against [tree]: latest titles are read from the tree, and
     * entries whose notebook/section/page is missing or deleted are filtered out.
     */
    fun resolveRecentNotes(
        notes: List<NoteEntry>,
        tree: List<CanvasNotebook>,
        limit: Int = MAX_ENTRIES,
    ): List<ResolvedNote> {
        val out = ArrayList<ResolvedNote>()
        for (entry in notes.sortedByDescending { it.lastOpenedAt }) {
            if (out.size >= limit) break
            val nb = tree.firstOrNull { it.id == entry.notebookId && !it.deleted } ?: continue
            val sec = nb.sections.firstOrNull { it.id == entry.sectionId && !it.deleted } ?: continue
            val page = sec.pages.firstOrNull { it.id == entry.pageId && !it.deleted } ?: continue
            out.add(
                ResolvedNote(
                    notebookId = nb.id,
                    sectionId = sec.id,
                    pageId = page.id,
                    pageTitle = page.title.ifBlank { entry.pageTitle.ifBlank { "(untitled page)" } },
                    notebookTitle = nb.title.ifBlank { entry.notebookTitle.ifBlank { "(untitled notebook)" } },
                    sectionTitle = sec.title.ifBlank { entry.sectionTitle.ifBlank { "(untitled section)" } },
                    lastOpenedAt = entry.lastOpenedAt,
                ),
            )
        }
        return out
    }

    internal fun encode(reading: List<ReadingEntry>, notes: List<NoteEntry>): String =
        RecentJson.encodeToString(RecentSnapshot.serializer(), RecentSnapshot(reading = reading, notes = notes))

    internal fun decode(json: String?): RecentSnapshot? {
        val raw = json?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return runCatching { RecentJson.decodeFromString(RecentSnapshot.serializer(), raw) }.getOrNull()
    }
}

/** Pure PDF reader progress rules (initial-page clamp, page-change target, write-back guard). */
object PdfProgressRules {
    fun resolveInitialPage(savedPage: Int, pageCount: Int): Int {
        if (pageCount <= 0) return 0
        return savedPage.coerceIn(0, pageCount - 1)
    }

    /** Returns the clamped target page, or null when the page count is unknown or unchanged. */
    fun targetPage(currentPage: Int, requestedPage: Int, pageCount: Int): Int? {
        if (pageCount <= 0) return null
        val target = requestedPage.coerceIn(0, pageCount - 1)
        return if (target == currentPage) null else target
    }

    /** (clampedPageIndex, pageCount) to persist, or null for invalid/empty documents. */
    fun progressForPage(pageIndex: Int, pageCount: Int): Pair<Int, Int>? {
        if (pageCount <= 0) return null
        return pageIndex.coerceIn(0, pageCount - 1) to pageCount
    }
}

/** Tiny persistence boundary so the store's logic can be unit-tested without Android. */
interface RecentPersistence {
    fun read(): String?
    fun write(json: String)
}

class SharedPreferencesRecentPersistence(context: Context) : RecentPersistence {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(): String? = runCatching { prefs.getString(KEY_JSON, null) }.getOrNull()

    override fun write(json: String) {
        prefs.edit().putString(KEY_JSON, json).commit()
    }

    companion object {
        const val PREFS_NAME = "open_note_recent"
        const val KEY_JSON = "recent_json_v1"
    }
}

/**
 * Thread-safe local recent store: SharedPreferences + JSON, synchronous small writes, tolerant of
 * corrupt/missing data (falls back to empty lists) and write failures (never blocks features).
 */
class RecentStore(
    private val persistence: RecentPersistence,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val limit: Int = RecentLogic.MAX_ENTRIES,
    private val onChanged: () -> Unit = {},
) {
    private val lock = Any()
    private var reading: List<ReadingEntry> = emptyList()
    private var notes: List<NoteEntry> = emptyList()

    init {
        reload()
    }

    fun reload() {
        synchronized(lock) {
            val text = runCatching { persistence.read() }.getOrNull()
            val snapshot = RecentLogic.decode(text)
            reading = RecentLogic.sortAndCapReading(snapshot?.reading.orEmpty(), limit)
            notes = RecentLogic.sortAndCapNotes(snapshot?.notes.orEmpty(), limit)
        }
    }

    fun reading(limit: Int = this.limit): List<ReadingEntry> = synchronized(lock) {
        reading.take(limit.coerceAtLeast(0))
    }

    fun notes(limit: Int = this.limit): List<NoteEntry> = synchronized(lock) {
        notes.take(limit.coerceAtLeast(0))
    }

    fun findReading(fileId: String): ReadingEntry? = synchronized(lock) {
        reading.firstOrNull { it.fileId == fileId }
    }

    fun findNote(pageId: String): NoteEntry? = synchronized(lock) {
        notes.firstOrNull { it.pageId == pageId }
    }

    /**
     * Records opening a library file in the preview/reader. For an existing entry with the same
     * SHA the saved page (or [pageIndex]) is kept; a changed SHA resets the page to 0.
     */
    fun recordReadingOpen(
        file: LibraryFile,
        pageIndex: Int? = null,
        pageCount: Int? = null,
    ): ReadingEntry? {
        if (file.id.isBlank()) return null
        synchronized(lock) {
            val now = clock()
            val existing = reading.firstOrNull { it.fileId == file.id }
            val shaReset = existing != null && RecentLogic.shaChanged(existing.sha256, file.sha256)
            val sameContent = existing != null && !shaReset
            val isPdf = file.effectivePreviewKind.equals("pdf", ignoreCase = true)
            val resolvedCount = when {
                !isPdf -> 0
                pageCount != null -> pageCount.coerceAtLeast(0)
                sameContent -> existing!!.pageCount
                else -> 0
            }
            val resolvedIndex = when {
                !isPdf -> 0
                shaReset -> 0
                pageIndex != null -> RecentLogic.clampPage(pageIndex, resolvedCount)
                sameContent -> RecentLogic.clampPage(existing!!.pageIndex, resolvedCount)
                else -> 0
            }
            val incoming = ReadingEntry(
                fileId = file.id,
                name = file.name.ifBlank { existing?.name.orEmpty() },
                ext = file.ext,
                folderPath = file.folderPath,
                sha256 = file.sha256,
                previewKind = file.previewKind,
                mime = file.mime,
                size = file.size,
                pageIndex = resolvedIndex,
                pageCount = resolvedCount,
                lastReadAt = now,
                folderId = file.folderId,
                fileRef = file.fileRef,
                originalName = file.originalName,
                favorite = file.favorite,
                rev = file.rev,
                createdAt = file.createdAt,
                updatedAt = file.updatedAt,
            )
            reading = RecentLogic.upsertReading(reading, incoming, limit)
            persistLocked()
            notifyChanged()
            return reading.firstOrNull { it.fileId == file.id }
        }
    }

    /**
     * Persists PDF progress (pageIndex/pageCount + lastReadAt). Unknown fileId or non-positive
     * pageCount is ignored so deleted/failed reads never write bogus progress.
     */
    fun updatePdfProgress(fileId: String, sha256: String, pageIndex: Int, pageCount: Int): Boolean {
        synchronized(lock) {
            val next = RecentLogic.applyPdfProgress(
                entries = reading,
                fileId = fileId,
                sha256 = sha256,
                pageIndex = pageIndex,
                pageCount = pageCount,
                now = clock(),
                limit = limit,
            ) ?: return false
            reading = next
            persistLocked()
            notifyChanged()
            return true
        }
    }

    fun recordNoteOpen(
        notebookId: String,
        sectionId: String,
        pageId: String,
        notebookTitle: String = "",
        sectionTitle: String = "",
        pageTitle: String = "",
    ): NoteEntry? {
        if (notebookId.isBlank() || sectionId.isBlank() || pageId.isBlank()) return null
        synchronized(lock) {
            val existing = notes.firstOrNull { it.pageId == pageId }
            val entry = NoteEntry(
                notebookId = notebookId,
                sectionId = sectionId,
                pageId = pageId,
                notebookTitle = notebookTitle.ifBlank { existing?.notebookTitle.orEmpty() },
                sectionTitle = sectionTitle.ifBlank { existing?.sectionTitle.orEmpty() },
                pageTitle = pageTitle.ifBlank { existing?.pageTitle.orEmpty() },
                lastOpenedAt = clock(),
            )
            notes = RecentLogic.upsertNote(notes, entry, limit)
            persistLocked()
            notifyChanged()
            return notes.firstOrNull { it.pageId == pageId }
        }
    }

    fun removeReading(fileId: String): Boolean = synchronized(lock) {
        if (reading.none { it.fileId == fileId }) return false
        reading = reading.filterNot { it.fileId == fileId }
        persistLocked()
        notifyChanged()
        true
    }

    fun removeNote(pageId: String): Boolean = synchronized(lock) {
        if (notes.none { it.pageId == pageId }) return false
        notes = notes.filterNot { it.pageId == pageId }
        persistLocked()
        notifyChanged()
        true
    }

    private fun persistLocked() {
        val json = runCatching { RecentLogic.encode(reading, notes) }.getOrNull() ?: return
        runCatching { persistence.write(json) }
    }

    private fun notifyChanged() {
        runCatching { onChanged() }
    }
}

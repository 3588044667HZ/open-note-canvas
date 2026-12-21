package data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.opennote.canvas.core.CanvasJson
import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.effectivePreviewKind
import com.opennote.canvas.core.libraryExtOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

const val ACTIVITY_READING_LIMIT = 30
const val ACTIVITY_NOTES_LIMIT = 30
const val ACTIVITY_HOME_LIMIT = 10

/** Local "Continue Reading" history entry for a Cloud Library file (PDF progress lives here). */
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
    val rev: Int = 1,
) {
    fun toLibraryFile(): LibraryFile = LibraryFile(
        id = fileId,
        folderId = folderId,
        name = name,
        ext = ext.trimStart('.').ifBlank { libraryExtOf(name) },
        mime = mime,
        size = size,
        sha256 = sha256,
        rev = rev.coerceAtLeast(1),
        previewKind = previewKind.ifBlank { "download" },
        folderPath = folderPath,
        pageCount = pageCount,
    )
}

/** Local "Recent Notes" history entry for a Canvas page opened in the Editor. */
@Serializable
data class NoteEntry(
    val notebookId: String = "",
    val sectionId: String = "",
    val pageId: String = "",
    val notebookTitle: String? = null,
    val sectionTitle: String? = null,
    val pageTitle: String? = null,
    val lastOpenedAt: Long = 0L,
)

@Serializable
data class ActivitySnapshot(
    val version: Int = 1,
    val reading: List<ReadingEntry> = emptyList(),
    val notes: List<NoteEntry> = emptyList(),
)

/** A recent-note entry resolved against the current document tree (latest titles, deleted pages filtered). */
data class ResolvedNote(
    val entry: NoteEntry,
    val notebookId: String,
    val sectionId: String,
    val pageId: String,
    val pageTitle: String,
    val notebookTitle: String,
    val sectionTitle: String,
    val path: String,
    val lastOpenedAt: Long,
)

data class HomeData(
    val reading: List<ReadingEntry> = emptyList(),
    val notes: List<ResolvedNote> = emptyList(),
)

// ------------------------------------------------------------------ pure logic

fun clampPageIndex(pageIndex: Int, pageCount: Int): Int =
    if (pageCount <= 0) 0 else pageIndex.coerceIn(0, pageCount - 1)

fun readingShaChanged(prev: ReadingEntry?, newSha: String): Boolean {
    val old = prev?.sha256.orEmpty()
    return old.isNotBlank() && newSha.isNotBlank() && old != newSha
}

fun readingTypeLabel(entry: ReadingEntry): String =
    entry.ext.trimStart('.').uppercase().ifBlank {
        if (entry.previewKind.isNotBlank()) entry.previewKind.uppercase() else "FILE"
    }

fun readingIsPdf(entry: ReadingEntry): Boolean =
    entry.previewKind.equals("pdf", ignoreCase = true) ||
        entry.ext.trimStart('.').equals("pdf", ignoreCase = true) ||
        entry.name.endsWith(".pdf", ignoreCase = true)

fun readingProgressLabel(entry: ReadingEntry): String? {
    if (!readingIsPdf(entry)) return null
    val pageNumber = if (entry.pageCount > 0) {
        clampPageIndex(entry.pageIndex, entry.pageCount) + 1
    } else {
        entry.pageIndex.coerceAtLeast(0) + 1
    }
    return if (entry.pageCount > 0) "Page $pageNumber / ${entry.pageCount}" else "Page $pageNumber"
}

fun normalizeReading(entries: List<ReadingEntry>, cap: Int = ACTIVITY_READING_LIMIT): List<ReadingEntry> {
    val seen = HashSet<String>()
    val out = ArrayList<ReadingEntry>()
    for (e in entries.sortedByDescending { it.lastReadAt }) {
        if (e.fileId.isBlank()) continue
        if (!seen.add(e.fileId)) continue
        val count = e.pageCount.coerceAtLeast(0)
        out.add(e.copy(pageIndex = clampPageIndex(e.pageIndex, count), pageCount = count))
        if (out.size >= cap.coerceAtLeast(0)) break
    }
    return out
}

fun normalizeNotes(entries: List<NoteEntry>, cap: Int = ACTIVITY_NOTES_LIMIT): List<NoteEntry> {
    val seen = HashSet<String>()
    val out = ArrayList<NoteEntry>()
    for (e in entries.sortedByDescending { it.lastOpenedAt }) {
        if (e.pageId.isBlank() || e.notebookId.isBlank()) continue
        if (!seen.add(e.pageId)) continue
        out.add(e)
        if (out.size >= cap.coerceAtLeast(0)) break
    }
    return out
}

/** Page to restore when opening [fileId] with [sha256]: saved progress for the same content, else 0. */
fun savedPageIndex(
    entries: List<ReadingEntry>,
    fileId: String,
    sha256: String,
    initialPage: Int? = null,
    pageCount: Int = 0,
): Int {
    val prev = entries.firstOrNull { it.fileId == fileId }
    val changed = readingShaChanged(prev, sha256)
    val count = when {
        pageCount > 0 -> pageCount
        prev != null && !changed -> prev.pageCount
        else -> 0
    }
    val requested = when {
        changed -> 0
        initialPage != null -> initialPage
        prev != null -> prev.pageIndex
        else -> 0
    }
    return clampPageIndex(requested, count)
}

/** Records an opened library file (dedupe by fileId, newest first, capped). */
fun recordReading(
    entries: List<ReadingEntry>,
    file: LibraryFile,
    pageIndex: Int? = null,
    pageCount: Int = 0,
    now: Long = System.currentTimeMillis(),
    cap: Int = ACTIVITY_READING_LIMIT,
): List<ReadingEntry> {
    if (file.id.isBlank()) return entries
    val prev = entries.firstOrNull { it.fileId == file.id }
    val changed = readingShaChanged(prev, file.sha256)
    val resolvedCount = when {
        pageCount > 0 -> pageCount
        file.pageCount > 0 -> file.pageCount
        prev != null && !changed -> prev.pageCount
        else -> 0
    }
    val requested = when {
        changed -> 0
        pageIndex != null -> pageIndex
        prev != null -> prev.pageIndex
        else -> 0
    }
    val entry = ReadingEntry(
        fileId = file.id,
        name = file.name,
        ext = file.ext.trimStart('.').ifBlank { libraryExtOf(file.name) },
        folderPath = file.folderPath,
        sha256 = file.sha256,
        previewKind = file.effectivePreviewKind.ifBlank { "download" },
        mime = file.mime,
        size = file.size,
        pageIndex = clampPageIndex(requested, resolvedCount),
        pageCount = resolvedCount.coerceAtLeast(0),
        lastReadAt = now,
        folderId = file.folderId,
        rev = file.rev,
    )
    val merged = listOf(entry) + entries.filterNot { it.fileId == file.id }
    return merged.sortedByDescending { it.lastReadAt }.take(cap.coerceAtLeast(0))
}

/** Updates PDF progress for [fileId]; a changed sha256 resets the page index to 0 and adopts the new sha. */
fun updatePdfProgress(
    entries: List<ReadingEntry>,
    fileId: String,
    sha256: String,
    pageIndex: Int,
    pageCount: Int,
    now: Long = System.currentTimeMillis(),
    cap: Int = ACTIVITY_READING_LIMIT,
): List<ReadingEntry> {
    val prev = entries.firstOrNull { it.fileId == fileId } ?: return entries
    val changed = readingShaChanged(prev, sha256)
    val resolvedCount = when {
        pageCount > 0 -> pageCount
        changed -> 0
        else -> prev.pageCount
    }
    val resolvedIndex = if (changed) 0 else clampPageIndex(pageIndex, resolvedCount)
    val updated = prev.copy(
        sha256 = if (sha256.isNotBlank()) sha256 else prev.sha256,
        pageIndex = resolvedIndex,
        pageCount = resolvedCount.coerceAtLeast(0),
        lastReadAt = now,
    )
    val merged = listOf(updated) + entries.filterNot { it.fileId == fileId }
    return merged.sortedByDescending { it.lastReadAt }.take(cap.coerceAtLeast(0))
}

fun recordNote(
    entries: List<NoteEntry>,
    notebookId: String,
    sectionId: String,
    pageId: String,
    notebookTitle: String? = null,
    sectionTitle: String? = null,
    pageTitle: String? = null,
    now: Long = System.currentTimeMillis(),
    cap: Int = ACTIVITY_NOTES_LIMIT,
): List<NoteEntry> {
    if (pageId.isBlank() || notebookId.isBlank()) return entries
    val prev = entries.firstOrNull { it.pageId == pageId }
    val entry = NoteEntry(
        notebookId = notebookId,
        sectionId = sectionId,
        pageId = pageId,
        notebookTitle = notebookTitle ?: prev?.notebookTitle,
        sectionTitle = sectionTitle ?: prev?.sectionTitle,
        pageTitle = pageTitle ?: prev?.pageTitle,
        lastOpenedAt = now,
    )
    val merged = listOf(entry) + entries.filterNot { it.pageId == pageId }
    return merged.sortedByDescending { it.lastOpenedAt }.take(cap.coerceAtLeast(0))
}

/** Resolves recent notes against the current tree: deleted/missing notebooks, sections and pages are dropped. */
fun resolveRecentNotes(
    entries: List<NoteEntry>,
    tree: List<CanvasNotebook>,
    limit: Int = ACTIVITY_HOME_LIMIT,
): List<ResolvedNote> {
    val max = limit.coerceAtLeast(0)
    if (max == 0) return emptyList()
    val out = ArrayList<ResolvedNote>()
    for (e in entries.sortedByDescending { it.lastOpenedAt }) {
        if (out.size >= max) break
        if (e.pageId.isBlank()) continue
        val nb = tree.firstOrNull { it.id == e.notebookId && !it.deleted } ?: continue
        val sec = nb.sections.firstOrNull { s -> !s.deleted && s.pages.any { !it.deleted && it.id == e.pageId } } ?: continue
        val pg = sec.pages.firstOrNull { !it.deleted && it.id == e.pageId } ?: continue
        val nbTitle = nb.title.ifBlank { "Untitled notebook" }
        val secTitle = sec.title.ifBlank { "Untitled section" }
        val pageTitle = pg.title.ifBlank { e.pageTitle?.takeIf { it.isNotBlank() } ?: "Untitled page" }
        out.add(
            ResolvedNote(
                entry = e,
                notebookId = nb.id,
                sectionId = sec.id,
                pageId = pg.id,
                pageTitle = pageTitle,
                notebookTitle = nbTitle,
                sectionTitle = secTitle,
                path = "$nbTitle / $secTitle",
                lastOpenedAt = e.lastOpenedAt,
            ),
        )
    }
    return out
}

/** Home data: reading history and resolved notes, each newest-first and capped to [limit]. */
fun buildHomeData(
    reading: List<ReadingEntry>,
    notes: List<NoteEntry>,
    tree: List<CanvasNotebook>,
    limit: Int = ACTIVITY_HOME_LIMIT,
): HomeData {
    val max = limit.coerceAtLeast(0)
    return HomeData(
        reading = reading.sortedByDescending { it.lastReadAt }.take(max),
        notes = resolveRecentNotes(notes, tree, max),
    )
}

// --------------------------------------------------------------- persistence

fun encodeActivity(snapshot: ActivitySnapshot): String =
    CanvasJson.encodeToString(ActivitySnapshot.serializer(), snapshot)

/** Tolerant decoder: missing/corrupt JSON or malformed entries yield an empty/partial snapshot (never throws). */
fun decodeActivity(text: String?): ActivitySnapshot {
    if (text.isNullOrBlank()) return ActivitySnapshot()
    val root = runCatching { CanvasJson.parseToJsonElement(text) }.getOrNull() as? JsonObject
        ?: return ActivitySnapshot()
    val reading = (root["reading"] as? JsonArray)?.mapNotNull { el ->
        runCatching { CanvasJson.decodeFromJsonElement(ReadingEntry.serializer(), el) }.getOrNull()
    }.orEmpty()
    val notes = (root["notes"] as? JsonArray)?.mapNotNull { el ->
        runCatching { CanvasJson.decodeFromJsonElement(NoteEntry.serializer(), el) }.getOrNull()
    }.orEmpty()
    val version = (root["version"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 1
    return ActivitySnapshot(
        version = version,
        reading = normalizeReading(reading),
        notes = normalizeNotes(notes),
    )
}

/**
 * Local activity store backed by [file] (JSON under `paths.home`, e.g. `recent.json`).
 * Writes are atomic (temp file + replace) and failures never block the caller; corrupt/missing files load empty.
 */
class ActivityStore(
    val file: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()

    var readingEntries by mutableStateOf<List<ReadingEntry>>(emptyList())
        private set
    var noteEntries by mutableStateOf<List<NoteEntry>>(emptyList())
        private set

    init {
        reload()
    }

    fun reload() {
        synchronized(lock) {
            val snap = runCatching {
                if (file.isFile) decodeActivity(file.readText(Charsets.UTF_8)) else ActivitySnapshot()
            }.getOrElse { ActivitySnapshot() }
            readingEntries = snap.reading
            noteEntries = snap.notes
        }
    }

    fun reading(limit: Int = ACTIVITY_READING_LIMIT): List<ReadingEntry> =
        readingEntries.take(limit.coerceAtLeast(0))

    fun notes(limit: Int = ACTIVITY_NOTES_LIMIT): List<NoteEntry> =
        noteEntries.take(limit.coerceAtLeast(0))

    fun notePageIds(): Set<String> = noteEntries.map { it.pageId }.toSet()

    fun findReading(fileId: String): ReadingEntry? = readingEntries.firstOrNull { it.fileId == fileId }

    fun savedPageFor(file: LibraryFile, initialPage: Int? = null, pageCount: Int = 0): Int =
        savedPageIndex(readingEntries, file.id, file.sha256, initialPage, pageCount)

    fun homeData(tree: List<CanvasNotebook>, limit: Int = ACTIVITY_HOME_LIMIT): HomeData =
        buildHomeData(readingEntries, noteEntries, tree, limit)

    fun recordReadingOpen(file: LibraryFile, pageIndex: Int? = null, pageCount: Int = 0): ReadingEntry? {
        synchronized(lock) {
            val next = recordReading(readingEntries, file, pageIndex, pageCount, clock())
            if (next === readingEntries) return readingEntries.firstOrNull { it.fileId == file.id }
            readingEntries = next
            persist()
            return next.firstOrNull { it.fileId == file.id }
        }
    }

    fun updatePdfProgress(fileId: String, sha256: String, pageIndex: Int, pageCount: Int): Boolean {
        synchronized(lock) {
            val next = updatePdfProgress(readingEntries, fileId, sha256, pageIndex, pageCount, clock())
            if (next === readingEntries) return false
            readingEntries = next
            persist()
            return true
        }
    }

    fun recordNoteOpen(
        notebookId: String,
        sectionId: String,
        pageId: String,
        notebookTitle: String? = null,
        sectionTitle: String? = null,
        pageTitle: String? = null,
    ): NoteEntry? {
        synchronized(lock) {
            val next = recordNote(noteEntries, notebookId, sectionId, pageId, notebookTitle, sectionTitle, pageTitle, clock())
            if (next === noteEntries) return noteEntries.firstOrNull { it.pageId == pageId }
            noteEntries = next
            persist()
            return next.firstOrNull { it.pageId == pageId }
        }
    }

    fun removeReading(fileId: String) {
        synchronized(lock) {
            if (readingEntries.none { it.fileId == fileId }) return
            readingEntries = readingEntries.filterNot { it.fileId == fileId }
            persist()
        }
    }

    fun removeNote(pageId: String) {
        synchronized(lock) {
            if (noteEntries.none { it.pageId == pageId }) return
            noteEntries = noteEntries.filterNot { it.pageId == pageId }
            persist()
        }
    }

    private fun persist() {
        val text = runCatching { encodeActivity(ActivitySnapshot(reading = readingEntries, notes = noteEntries)) }.getOrNull() ?: return
        runCatching { writeAtomically(text) }
    }

    private fun writeAtomically(text: String) {
        val parent = file.absoluteFile.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent, file.name + ".tmp")
        try {
            tmp.writeText(text, Charsets.UTF_8)
            var moved = false
            runCatching {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                moved = true
            }
            if (!moved) {
                runCatching {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    moved = true
                }
            }
            if (!moved) {
                file.writeText(text, Charsets.UTF_8)
            }
        } finally {
            runCatching { if (tmp.exists()) tmp.delete() }
        }
    }
}

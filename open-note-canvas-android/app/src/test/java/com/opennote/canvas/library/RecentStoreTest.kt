package com.opennote.canvas.library

import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.CanvasPage
import com.opennote.canvas.core.CanvasSection
import com.opennote.canvas.core.LibraryFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentStoreTest {

    private class FakePersistence(
        var text: String? = null,
        var failWrites: Boolean = false,
        var failReads: Boolean = false,
    ) : RecentPersistence {
        var writes = 0
        override fun read(): String? {
            if (failReads) throw RuntimeException("read failed")
            return text
        }

        override fun write(json: String) {
            writes++
            if (failWrites) throw RuntimeException("disk full")
            text = json
        }
    }

    private fun file(
        id: String,
        name: String = "$id.pdf",
        ext: String = "pdf",
        sha: String = "sha-$id",
        previewKind: String = "pdf",
        folderPath: String? = "/docs",
        size: Long = 1234L,
        mime: String = "application/pdf",
    ) = LibraryFile(
        id = id,
        folderId = "folder-1",
        name = name,
        ext = ext,
        mime = mime,
        size = size,
        sha256 = sha,
        fileRef = "ref-$id",
        originalName = name,
        pageCount = 5,
        favorite = true,
        rev = 3,
        previewKind = previewKind,
        createdAt = "2026-01-01T00:00:00Z",
        updatedAt = "2026-01-02T00:00:00Z",
        folderPath = folderPath,
    )

    private fun pdf(id: String, sha: String = "sha-$id") = file(id = id, sha = sha)

    private fun tree(vararg notebooks: CanvasNotebook) = notebooks.toList()

    private fun page(id: String, title: String = "Page $id", deleted: Boolean = false) =
        CanvasPage(id = id, sectionId = "s1", title = title, deleted = deleted)

    private fun section(
        id: String,
        title: String,
        pages: List<CanvasPage>,
        deleted: Boolean = false,
    ) = CanvasSection(id = id, canvasId = "n1", title = title, pages = pages, deleted = deleted)

    private fun notebook(
        id: String,
        title: String,
        sections: List<CanvasSection>,
        deleted: Boolean = false,
    ) = CanvasNotebook(id = id, title = title, sections = sections, deleted = deleted)

    // ---------- clamp / pure progress rules ----------

    @Test
    fun clampPageHandlesBoundsAndUnknownCount() {
        assertEquals(0, RecentLogic.clampPage(-3, 5))
        assertEquals(0, RecentLogic.clampPage(0, 5))
        assertEquals(4, RecentLogic.clampPage(4, 5))
        assertEquals(4, RecentLogic.clampPage(99, 5))
        assertEquals(0, RecentLogic.clampPage(3, 0))
        assertEquals(0, RecentLogic.clampPage(3, -1))
    }

    @Test
    fun pdfProgressRulesGuardInitialPageTargetsAndWriteBacks() {
        assertEquals(0, PdfProgressRules.resolveInitialPage(-3, 10))
        assertEquals(5, PdfProgressRules.resolveInitialPage(5, 10))
        assertEquals(9, PdfProgressRules.resolveInitialPage(99, 10))
        assertEquals(0, PdfProgressRules.resolveInitialPage(4, 0))

        assertNull(PdfProgressRules.targetPage(currentPage = 2, requestedPage = 2, pageCount = 10))
        assertEquals(3, PdfProgressRules.targetPage(currentPage = 2, requestedPage = 3, pageCount = 10))
        assertEquals(9, PdfProgressRules.targetPage(currentPage = 2, requestedPage = 99, pageCount = 10))
        assertEquals(10, PdfProgressRules.targetPage(currentPage = 9, requestedPage = 10, pageCount = 15))
        assertNull(PdfProgressRules.targetPage(currentPage = 9, requestedPage = 15, pageCount = 10))
        assertNull(PdfProgressRules.targetPage(currentPage = 0, requestedPage = 1, pageCount = 0))

        assertEquals(5 to 10, PdfProgressRules.progressForPage(5, 10))
        assertEquals(9 to 10, PdfProgressRules.progressForPage(99, 10))
        assertEquals(0 to 10, PdfProgressRules.progressForPage(-4, 10))
        assertNull(PdfProgressRules.progressForPage(0, 0))
        assertNull(PdfProgressRules.progressForPage(1, -5))
    }

    @Test
    fun initialPdfPageRespectsShaAndClamps() {
        val existing = ReadingEntry(fileId = "f1", sha256 = "sha-1", pageIndex = 7, pageCount = 12)
        assertEquals(7, RecentLogic.initialPdfPage(existing, "sha-1"))
        assertEquals(7, RecentLogic.initialPdfPage(existing, " SHA-1 "))
        assertEquals(0, RecentLogic.initialPdfPage(existing, "sha-2"))
        assertEquals(0, RecentLogic.initialPdfPage(null, "sha-1"))

        val overflow = existing.copy(pageIndex = 99)
        assertEquals(11, RecentLogic.initialPdfPage(overflow, "sha-1"))

        // Blank SHA on either side is not treated as a change.
        assertEquals(7, RecentLogic.initialPdfPage(existing.copy(sha256 = ""), "sha-1"))
        assertEquals(7, RecentLogic.initialPdfPage(existing, ""))
    }

    // ---------- reading history ----------

    @Test
    fun recordReadingOpenDedupesMovesToFrontAndOrdersByTime() {
        val persistence = FakePersistence()
        var now = 100L
        val store = RecentStore(persistence, clock = { now })

        store.recordReadingOpen(pdf("a"), pageIndex = 1, pageCount = 5)
        now = 200L
        store.recordReadingOpen(file("b", name = "notes.txt", ext = "txt", previewKind = "text", mime = "text/plain"), 0, 0)
        now = 300L
        store.recordReadingOpen(pdf("a"), pageIndex = 1, pageCount = 5)

        val entries = store.reading()
        assertEquals(2, entries.size)
        assertEquals(listOf("a", "b"), entries.map { it.fileId })
        assertEquals(300L, entries[0].lastReadAt)
        assertEquals(200L, entries[1].lastReadAt)
        assertEquals("/docs", entries[0].folderPath)
        assertEquals("notes.txt", entries[1].name)
    }

    @Test
    fun readingHistoryCapsAtThirtyAndHomeLimitTakesTen() {
        val persistence = FakePersistence()
        var now = 0L
        val store = RecentStore(persistence, clock = { now })
        for (i in 1..35) {
            now = i * 1000L
            store.recordReadingOpen(pdf("f$i"))
        }
        val all = store.reading()
        assertEquals(30, all.size)
        assertEquals("f35", all.first().fileId)
        assertEquals("f6", all.last().fileId)
        assertTrue(all.none { it.fileId == "f5" })

        val home = store.reading(RecentLogic.HOME_LIMIT)
        assertEquals(10, home.size)
        assertEquals("f35", home.first().fileId)
        assertEquals("f26", home.last().fileId)

        val reloaded = RecentStore(persistence)
        assertEquals(30, reloaded.reading().size)
        assertEquals("f35", reloaded.reading().first().fileId)
    }

    @Test
    fun sameShaOpenKeepsProgressAndRefreshesNameAndPathSnapshot() {
        val persistence = FakePersistence()
        var now = 100L
        val store = RecentStore(persistence, clock = { now })

        store.recordReadingOpen(file("f1", name = "Old.pdf", folderPath = "/old", sha = "sha-1"), 3, 8)
        now = 200L
        store.recordReadingOpen(file("f1", name = "New.pdf", folderPath = "/moved", sha = "sha-1"), 3, 8)

        val entry = store.findReading("f1")!!
        assertEquals(1, store.reading().size)
        assertEquals("New.pdf", entry.name)
        assertEquals("/moved", entry.folderPath)
        assertEquals(3, entry.pageIndex)
        assertEquals(8, entry.pageCount)
        assertEquals(200L, entry.lastReadAt)

        // Re-opening without explicit page args keeps the saved progress on the same SHA.
        now = 300L
        val reopened = store.recordReadingOpen(file("f1", name = "New.pdf", folderPath = "/moved", sha = "sha-1"))!!
        assertEquals(3, reopened.pageIndex)
        assertEquals(8, reopened.pageCount)
        assertEquals(300L, reopened.lastReadAt)
    }

    @Test
    fun shaChangeResetsPageToZeroAndUpdatesSha() {
        val persistence = FakePersistence()
        var now = 100L
        val store = RecentStore(persistence, clock = { now })

        store.recordReadingOpen(pdf("f1", sha = "sha-old"), 4, 10)
        now = 200L
        val existing = store.findReading("f1")
        assertEquals(0, RecentLogic.initialPdfPage(existing, "sha-new"))

        // Even if a stale page is supplied, a SHA change resets the page.
        val updated = store.recordReadingOpen(pdf("f1", sha = "sha-new"), pageIndex = 4, pageCount = 10)!!
        assertEquals(0, updated.pageIndex)
        assertEquals(10, updated.pageCount)
        assertEquals("sha-new", updated.sha256)
        assertEquals(1, store.reading().size)

        // Same new SHA now keeps progress.
        now = 300L
        val next = store.recordReadingOpen(pdf("f1", sha = "sha-new"), pageIndex = 2, pageCount = 10)!!
        assertEquals(2, next.pageIndex)
        assertEquals(10, next.pageCount)
    }

    @Test
    fun updatePdfProgressClampsUpdatesTimestampAndIgnoresInvalidWrites() {
        val persistence = FakePersistence()
        var now = 100L
        val store = RecentStore(persistence, clock = { now })

        store.recordReadingOpen(pdf("f1"), 0, 0)
        now = 500L
        assertTrue(store.updatePdfProgress("f1", "sha-f1", 99, 12))
        var entry = store.findReading("f1")!!
        assertEquals(11, entry.pageIndex)
        assertEquals(12, entry.pageCount)
        assertEquals(500L, entry.lastReadAt)

        now = 600L
        assertTrue(store.updatePdfProgress("f1", "sha-f1", -5, 12))
        entry = store.findReading("f1")!!
        assertEquals(0, entry.pageIndex)
        assertEquals(600L, entry.lastReadAt)

        // Unknown file, zero page count and blank file id are ignored (no bogus progress).
        now = 700L
        assertFalse(store.updatePdfProgress("missing", "sha-x", 3, 10))
        assertFalse(store.updatePdfProgress("f1", "sha-f1", 3, 0))
        assertFalse(store.updatePdfProgress("f1", "sha-f1", 3, -2))
        assertFalse(store.updatePdfProgress("", "sha-f1", 3, 10))
        entry = store.findReading("f1")!!
        assertEquals(0, entry.pageIndex)
        assertEquals(12, entry.pageCount)
        assertEquals(600L, entry.lastReadAt)

        // A different SHA on progress update resets the page and adopts the new SHA.
        now = 800L
        assertTrue(store.updatePdfProgress("f1", "sha-replaced", 6, 15))
        entry = store.findReading("f1")!!
        assertEquals(0, entry.pageIndex)
        assertEquals(15, entry.pageCount)
        assertEquals("sha-replaced", entry.sha256)
        assertEquals(800L, entry.lastReadAt)
    }

    @Test
    fun updatePdfProgressMovesEntryToFront() {
        val persistence = FakePersistence()
        var now = 100L
        val store = RecentStore(persistence, clock = { now })
        store.recordReadingOpen(pdf("a"))
        now = 200L
        store.recordReadingOpen(pdf("b"))
        assertEquals(listOf("b", "a"), store.reading().map { it.fileId })

        now = 300L
        assertTrue(store.updatePdfProgress("a", "sha-a", 2, 5))
        assertEquals(listOf("a", "b"), store.reading().map { it.fileId })
        assertEquals(2, store.findReading("a")!!.pageIndex)
    }

    @Test
    fun nonPdfEntriesUseZeroProgressAndTypeLabels() {
        val persistence = FakePersistence()
        val store = RecentStore(persistence, clock = { 100L })

        val txt = file("t1", name = "readme.txt", ext = "txt", sha = "sha-t1", previewKind = "text", mime = "text/plain")
        val entry = store.recordReadingOpen(txt, pageIndex = 2, pageCount = 9)!!
        assertFalse(entry.isPdf)
        assertEquals("TXT", entry.typeLabel)
        assertEquals(0, entry.pageIndex)
        assertEquals(0, entry.pageCount)
        assertEquals("Page 1", entry.progressLabel)

        assertEquals("MD", file("m", ext = "md", previewKind = "markdown").let { RecentLogic.entryFromFile(it).typeLabel })
        assertEquals("DOCX", file("w", ext = "docx", previewKind = "word").let { RecentLogic.entryFromFile(it).typeLabel })
        assertEquals("PPTX", file("p", ext = "pptx", previewKind = "pptx").let { RecentLogic.entryFromFile(it).typeLabel })
        assertEquals("PDF", file("d", ext = "pdf", previewKind = "pdf").let { RecentLogic.entryFromFile(it).typeLabel })

        val pdfEntry = RecentLogic.entryFromFile(pdf("p1"), pageIndex = 2, pageCount = 12)
        assertTrue(pdfEntry.isPdf)
        assertEquals("Page 3 / 12", pdfEntry.progressLabel)
        assertEquals("Page 1 / 12", pdfEntry.copy(pageIndex = 0).progressLabel)
        assertEquals("Page 4", pdfEntry.copy(pageIndex = 3, pageCount = 0).progressLabel)
    }

    // ---------- notes history / tree resolution ----------

    @Test
    fun recordNoteOpenDedupesMovesToFrontUpdatesSnapshotsAndCaps() {
        val persistence = FakePersistence()
        var now = 100L
        val store = RecentStore(persistence, clock = { now })

        store.recordNoteOpen("n1", "s1", "p1", "NB", "Sec", "Old title")
        now = 200L
        store.recordNoteOpen("n1", "s1", "p2", "NB", "Sec", "Second")
        now = 300L
        store.recordNoteOpen("n1", "s1", "p1", "NB", "Sec", "New title")

        val notes = store.notes()
        assertEquals(2, notes.size)
        assertEquals(listOf("p1", "p2"), notes.map { it.pageId })
        assertEquals("New title", notes[0].pageTitle)
        assertEquals(300L, notes[0].lastOpenedAt)
        assertEquals(200L, notes[1].lastOpenedAt)

        // Invalid ids are ignored.
        assertNull(store.recordNoteOpen("", "s1", "p9"))
        assertNull(store.recordNoteOpen("n1", "s1", ""))

        // Blank titles keep the previous snapshot.
        now = 400L
        val kept = store.recordNoteOpen("n1", "s1", "p1", "", "", "")!!
        assertEquals("NB", kept.notebookTitle)
        assertEquals("Sec", kept.sectionTitle)
        assertEquals("New title", kept.pageTitle)

        // Cap at 30, newest first.
        for (i in 1..35) {
            now = 1000L + i
            store.recordNoteOpen("n2", "s2", "x$i", "NB2", "Sec2", "Page $i")
        }
        val capped = store.notes()
        assertEquals(30, capped.size)
        assertEquals("x35", capped.first().pageId)
        assertEquals("x6", capped.last().pageId)
        assertTrue(capped.none { it.pageId == "x5" })
    }

    @Test
    fun resolveRecentNotesUsesLatestTreeTitlesAndFiltersDeletedOrMissing() {
        val notebookTree = tree(
            notebook(
                id = "n1",
                title = "NB Latest",
                sections = listOf(
                    section(
                        id = "s1",
                        title = "Sec Latest",
                        pages = listOf(
                            page("p1", title = "Renamed Page"),
                            page("p2", title = "Deleted Page", deleted = true),
                        ),
                    ),
                    section(
                        id = "s2",
                        title = "Deleted Section",
                        pages = listOf(page("p3", title = "In deleted section")),
                        deleted = true,
                    ),
                ),
            ),
            notebook(
                id = "n2",
                title = "Deleted NB",
                sections = listOf(section("s3", "S", listOf(page("p4")))),
                deleted = true,
            ),
        )
        val stored = listOf(
            NoteEntry("n1", "s1", "p1", "Old NB", "Old Sec", "Old title", lastOpenedAt = 100L),
            NoteEntry("n1", "s1", "p2", "NB", "Sec", "Deleted Page", lastOpenedAt = 200L),
            NoteEntry("n1", "s2", "p3", "NB", "Deleted Section", "Hidden", lastOpenedAt = 300L),
            NoteEntry("n2", "s3", "p4", "Deleted NB", "S", "Hidden", lastOpenedAt = 400L),
            NoteEntry("n1", "s1", "missing", "NB", "Sec", "Missing", lastOpenedAt = 500L),
        )
        val resolved = RecentLogic.resolveRecentNotes(stored, notebookTree)
        assertEquals(1, resolved.size)
        val row = resolved[0]
        assertEquals("p1", row.pageId)
        assertEquals("n1", row.notebookId)
        assertEquals("s1", row.sectionId)
        assertEquals("Renamed Page", row.pageTitle)
        assertEquals("NB Latest", row.notebookTitle)
        assertEquals("Sec Latest", row.sectionTitle)
        assertEquals("NB Latest / Sec Latest", row.path)
        assertEquals(100L, row.lastOpenedAt)
    }

    @Test
    fun resolveRecentNotesFallsBackToSnapshotsForBlankTitlesAndHonorsLimit() {
        val notebookTree = tree(
            notebook(
                id = "n1",
                title = "  ",
                sections = listOf(
                    section(
                        id = "s1",
                        title = "",
                        pages = listOf(page("p1", title = ""), page("p2", title = "Second")),
                    ),
                ),
            ),
        )
        val stored = listOf(
            NoteEntry("n1", "s1", "p1", "Snap NB", "Snap Sec", "Snap Page", lastOpenedAt = 100L),
            NoteEntry("n1", "s1", "p2", "Snap NB", "Snap Sec", "Second", lastOpenedAt = 200L),
        )
        val resolved = RecentLogic.resolveRecentNotes(stored, notebookTree)
        assertEquals(listOf("p2", "p1"), resolved.map { it.pageId })
        val p1 = resolved.first { it.pageId == "p1" }
        assertEquals("Snap Page", p1.pageTitle)
        assertEquals("Snap NB", p1.notebookTitle)
        assertEquals("Snap Sec", p1.sectionTitle)

        val limited = RecentLogic.resolveRecentNotes(stored, notebookTree, limit = 1)
        assertEquals(1, limited.size)
        assertEquals("p2", limited[0].pageId)
    }

    // ---------- persistence / robustness ----------

    @Test
    fun jsonRoundTripRestoresReadingAndNotesWithLibrarySnapshot() {
        val persistence = FakePersistence()
        var now = 1000L
        val store = RecentStore(persistence, clock = { now })
        val original = file(
            id = "f1",
            name = "paper.pdf",
            ext = "pdf",
            sha = "sha-abc",
            previewKind = "pdf",
            folderPath = "/Research/2026",
            size = 4242L,
            mime = "application/pdf",
        )
        store.recordReadingOpen(original, 2, 10)
        now = 2000L
        assertTrue(store.updatePdfProgress("f1", "sha-abc", 6, 12))
        store.recordNoteOpen("n1", "s1", "p1", "Physics", "Mechanics", "Kinematics")

        val json = persistence.text
        assertNotNull(json)
        assertTrue(json!!.contains("\"reading\""))
        assertTrue(json.contains("\"notes\""))

        val reloaded = RecentStore(persistence)
        val entry = reloaded.findReading("f1")!!
        assertEquals("paper.pdf", entry.name)
        assertEquals("pdf", entry.ext)
        assertEquals("/Research/2026", entry.folderPath)
        assertEquals("sha-abc", entry.sha256)
        assertEquals("pdf", entry.previewKind)
        assertEquals("application/pdf", entry.mime)
        assertEquals(4242L, entry.size)
        assertEquals(6, entry.pageIndex)
        assertEquals(12, entry.pageCount)
        assertEquals(2000L, entry.lastReadAt)

        val snapshot: LibraryFile = entry.toLibraryFile()
        assertEquals(original.id, snapshot.id)
        assertEquals(original.folderId, snapshot.folderId)
        assertEquals(original.name, snapshot.name)
        assertEquals(original.ext, snapshot.ext)
        assertEquals(original.mime, snapshot.mime)
        assertEquals(original.size, snapshot.size)
        assertEquals(original.sha256, snapshot.sha256)
        assertEquals(original.fileRef, snapshot.fileRef)
        assertEquals(original.originalName, snapshot.originalName)
        assertEquals(original.favorite, snapshot.favorite)
        assertEquals(original.rev, snapshot.rev)
        assertEquals(original.previewKind, snapshot.previewKind)
        assertEquals(original.createdAt, snapshot.createdAt)
        assertEquals(original.updatedAt, snapshot.updatedAt)
        assertEquals(original.folderPath, snapshot.folderPath)

        val note = reloaded.notes().single()
        assertEquals("n1", note.notebookId)
        assertEquals("s1", note.sectionId)
        assertEquals("p1", note.pageId)
        assertEquals("Physics", note.notebookTitle)
        assertEquals("Mechanics", note.sectionTitle)
        assertEquals("Kinematics", note.pageTitle)
        assertEquals(2000L, note.lastOpenedAt)
    }

    @Test
    fun corruptEmptyOrUnreadablePersistenceFallsBackToEmptyAndRecovers() {
        val cases = listOf(
            null,
            "",
            "   ",
            "{not json",
            "{\"reading\":\"not-a-list\",\"notes\":[]}",
            "{\"reading\":[{\"fileId\":123}],\"notes\":[]}",
            "[]",
            "null",
        )
        for (bad in cases) {
            val persistence = FakePersistence(text = bad)
            val store = RecentStore(persistence, clock = { 50L })
            assertTrue("case=$bad", store.reading().isEmpty())
            assertTrue("case=$bad", store.notes().isEmpty())
            // Recording still works after a corrupt load.
            store.recordReadingOpen(pdf("f1"), 1, 3)
            assertEquals(1, store.reading().size)
            val recovered = RecentStore(persistence)
            assertEquals(1, recovered.reading().size)
            assertEquals(1, recovered.findReading("f1")!!.pageIndex)
        }

        val failingRead = FakePersistence(failReads = true)
        val failingStore = RecentStore(failingRead)
        assertTrue(failingStore.reading().isEmpty())
        assertTrue(failingStore.notes().isEmpty())
    }

    @Test
    fun writeFailureNeverBlocksRecordsOrMemoryState() {
        val persistence = FakePersistence(failWrites = true)
        var now = 10L
        val store = RecentStore(persistence, clock = { now })
        store.recordReadingOpen(pdf("f1"), 0, 0)
        now = 20L
        assertTrue(store.updatePdfProgress("f1", "sha-f1", 3, 9))
        store.recordNoteOpen("n1", "s1", "p1", "NB", "Sec", "Page")
        assertTrue(persistence.writes > 0)

        assertEquals(1, store.reading().size)
        assertEquals(3, store.findReading("f1")!!.pageIndex)
        assertEquals(9, store.findReading("f1")!!.pageCount)
        assertEquals(1, store.notes().size)
    }

    @Test
    fun readingAndNotesHistoriesAreIndependentAndRemovable() {
        val persistence = FakePersistence()
        var now = 100L
        val store = RecentStore(persistence, clock = { now })
        store.recordReadingOpen(pdf("f1"), 1, 4)
        store.recordNoteOpen("n1", "s1", "p1", "NB", "Sec", "Page")
        now = 200L
        assertTrue(store.updatePdfProgress("f1", "sha-f1", 2, 4))

        assertEquals(1, store.reading().size)
        assertEquals(1, store.notes().size)
        assertEquals("p1", store.notes().single().pageId)

        assertTrue(store.removeReading("f1"))
        assertFalse(store.removeReading("f1"))
        assertTrue(store.reading().isEmpty())
        assertEquals(1, store.notes().size)

        val reloaded = RecentStore(persistence)
        assertTrue(reloaded.reading().isEmpty())
        assertEquals(1, reloaded.notes().size)

        assertTrue(reloaded.removeNote("p1"))
        assertTrue(RecentStore(persistence).notes().isEmpty())
    }

    @Test
    fun historyWorksAcrossSimulatedAppRestart() {
        val persistence = FakePersistence()
        var now = 100L
        val first = RecentStore(persistence, clock = { now })
        first.recordReadingOpen(pdf("f1"), 0, 0)
        first.updatePdfProgress("f1", "sha-f1", 5, 20)
        first.recordNoteOpen("n1", "s1", "p1", "NB", "Sec", "Page")

        now = 999L
        val second = RecentStore(persistence, clock = { now })
        // Opening the same PDF+sha restores the saved page as initial page.
        val existing = second.findReading("f1")
        assertEquals(5, RecentLogic.initialPdfPage(existing, "sha-f1"))
        val reopened = second.recordReadingOpen(pdf("f1"), pageIndex = 5, pageCount = existing!!.pageCount)!!
        assertEquals(5, reopened.pageIndex)
        assertEquals(20, reopened.pageCount)
        assertEquals(999L, reopened.lastReadAt)
        assertEquals(1, second.notes().size)
        assertEquals(5, RecentStore(persistence).findReading("f1")!!.pageIndex)
    }
}

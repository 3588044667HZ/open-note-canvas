package com.opennote.canvas.library

import com.opennote.canvas.core.AnnotationKinds
import com.opennote.canvas.core.LibraryAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfAnnotationUxTest {

    private fun rectAnn(
        id: String,
        kind: String,
        vararg rects: NormRect,
        width: Double = 2.5,
    ) = LibraryAnnotation(
        id = id,
        kind = kind,
        pageIndex = 0,
        anchor = PdfAnnotationAnchors.rectsAnchor(rects.toList()),
        width = width,
    )

    private fun inkAnn(
        id: String,
        points: List<NormPoint>,
        width: Double = 2.5,
    ) = LibraryAnnotation(
        id = id,
        kind = AnnotationKinds.INK,
        pageIndex = 0,
        anchor = PdfAnnotationAnchors.strokeAnchor(points),
        width = width,
    )

    private fun noteAnn(id: String, x: Float, y: Float, note: String = "n") = LibraryAnnotation(
        id = id,
        kind = AnnotationKinds.NOTE,
        pageIndex = 0,
        anchor = PdfAnnotationAnchors.noteAnchor(x, y),
        note = note,
    )

    private fun bookmarkAnn(id: String) = LibraryAnnotation(
        id = id,
        kind = AnnotationKinds.BOOKMARK,
        pageIndex = 0,
        anchor = PdfAnnotationAnchors.EMPTY,
    )

    @Test
    fun eraserHitsRectInsideBoundaryToleranceAndOutside() {
        val highlight = rectAnn("h1", AnnotationKinds.HIGHLIGHT, NormRect(0.1f, 0.1f, 0.3f, 0.2f))
        val anns = listOf(highlight)
        assertSame(highlight, PdfEraser.hitTest(NormPoint(0.2f, 0.15f), anns))
        assertSame(highlight, PdfEraser.hitTest(NormPoint(0.1f, 0.1f), anns))
        assertSame(highlight, PdfEraser.hitTest(NormPoint(0.3f, 0.2f), anns))
        // Within the 0.004 tolerance outside the left edge.
        assertSame(highlight, PdfEraser.hitTest(NormPoint(0.098f, 0.15f), anns))
        assertNull(PdfEraser.hitTest(NormPoint(0.09f, 0.15f), anns))
        assertNull(PdfEraser.hitTest(NormPoint(0.2f, 0.21f), anns))
        assertNull(PdfEraser.hitTest(NormPoint(0.5f, 0.5f), anns))
    }

    @Test
    fun eraserHitsUnderlineAndStrikeoutRects() {
        val underline = rectAnn("u1", AnnotationKinds.UNDERLINE, NormRect(0.1f, 0.3f, 0.5f, 0.32f))
        val strikeout = rectAnn("s1", AnnotationKinds.STRIKEOUT, NormRect(0.1f, 0.5f, 0.5f, 0.52f))
        assertSame(underline, PdfEraser.hitTest(NormPoint(0.3f, 0.31f), listOf(underline, strikeout)))
        assertSame(strikeout, PdfEraser.hitTest(NormPoint(0.3f, 0.51f), listOf(underline, strikeout)))
        assertNull(PdfEraser.hitTest(NormPoint(0.3f, 0.4f), listOf(underline, strikeout)))
    }

    @Test
    fun eraserHitsInkNearFarAndRespectsWidthThreshold() {
        val ink = inkAnn("i1", listOf(NormPoint(0.2f, 0.5f), NormPoint(0.6f, 0.5f)))
        // pageWidthPt = 595, width = 2.5 -> threshold max(0.015, 0.0063) = 0.015.
        assertEquals(0.015f, PdfEraser.inkThreshold(2.5, 595f), 1e-6f)
        assertSame(ink, PdfEraser.hitTest(NormPoint(0.4f, 0.51f), listOf(ink), pageWidthPt = 595f))
        assertSame(ink, PdfEraser.hitTest(NormPoint(0.4f, 0.514f), listOf(ink), pageWidthPt = 595f))
        assertNull(PdfEraser.hitTest(NormPoint(0.4f, 0.52f), listOf(ink), pageWidthPt = 595f))
        assertNull(PdfEraser.hitTest(NormPoint(0.7f, 0.5f), listOf(ink), pageWidthPt = 595f))

        // Wide stroke on a narrow page: threshold = (12 / 200) * 1.5 = 0.09.
        val wide = inkAnn("i2", listOf(NormPoint(0.2f, 0.5f), NormPoint(0.6f, 0.5f)), width = 12.0)
        assertEquals(0.09f, PdfEraser.inkThreshold(12.0, 200f), 1e-5f)
        assertSame(wide, PdfEraser.hitTest(NormPoint(0.4f, 0.58f), listOf(wide), pageWidthPt = 200f))
        assertNull(PdfEraser.hitTest(NormPoint(0.4f, 0.6f), listOf(wide), pageWidthPt = 200f))
    }

    @Test
    fun eraserHitsNoteNearAndFar() {
        val note = noteAnn("n1", 0.5f, 0.5f)
        assertSame(note, PdfEraser.hitTest(NormPoint(0.52f, 0.52f), listOf(note)))
        assertSame(note, PdfEraser.hitTest(NormPoint(0.534f, 0.5f), listOf(note)))
        assertNull(PdfEraser.hitTest(NormPoint(0.54f, 0.5f), listOf(note)))
        assertNull(PdfEraser.hitTest(NormPoint(0.55f, 0.55f), listOf(note)))
    }

    @Test
    fun eraserIgnoresBookmark() {
        val bookmark = bookmarkAnn("b1")
        assertNull(PdfEraser.hitTest(NormPoint(0.5f, 0.5f), listOf(bookmark)))
        val note = noteAnn("n1", 0.5f, 0.5f)
        assertSame(note, PdfEraser.hitTest(NormPoint(0.5f, 0.5f), listOf(bookmark, note)))
    }

    @Test
    fun eraserPicksNearestAmongMultipleHits() {
        val first = noteAnn("n1", 0.20f, 0.20f)
        val second = noteAnn("n2", 0.23f, 0.20f)
        assertSame(second, PdfEraser.hitTest(NormPoint(0.225f, 0.20f), listOf(first, second)))
        assertSame(first, PdfEraser.hitTest(NormPoint(0.20f, 0.20f), listOf(first, second)))
        assertSame(second, PdfEraser.hitTest(NormPoint(0.22f, 0.20f), listOf(first, second)))

        val a = rectAnn("ra", AnnotationKinds.HIGHLIGHT, NormRect(0.1f, 0.1f, 0.35f, 0.3f))
        val b = rectAnn("rb", AnnotationKinds.HIGHLIGHT, NormRect(0.25f, 0.1f, 0.5f, 0.3f))
        // Both contain the point: nearest center wins.
        assertSame(a, PdfEraser.hitTest(NormPoint(0.27f, 0.2f), listOf(a, b)))
        assertSame(b, PdfEraser.hitTest(NormPoint(0.34f, 0.2f), listOf(a, b)))

        val ink = inkAnn("i1", listOf(NormPoint(0.1f, 0.8f), NormPoint(0.5f, 0.8f)))
        val nearNote = noteAnn("n3", 0.3f, 0.81f)
        // Ink segment distance 0 beats note distance 0.01.
        assertSame(ink, PdfEraser.hitTest(NormPoint(0.3f, 0.8f), listOf(nearNote, ink)))
    }

    @Test
    fun historyPushUndoRedoAndNewActionClearsRedo() {
        val history = AnnotationHistory()
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        val a1 = AnnotationHistoryAction.Create(noteAnn("a1", 0.1f, 0.1f, "one"))
        val a2 = AnnotationHistoryAction.EditNote("a1", "one", "two")
        history.push(a1)
        history.push(a2)
        assertEquals(2, history.undoSize)
        assertEquals(0, history.redoSize)
        assertTrue(history.canUndo)
        assertFalse(history.canRedo)

        // Peek does not change the stack (failure leaves history untouched).
        assertEquals(a2, history.peekUndo())
        assertEquals(a2, history.peekUndo())
        assertEquals(2, history.undoSize)

        assertEquals(a2, history.completeUndo())
        assertTrue(history.canRedo)
        assertEquals(1, history.undoSize)
        assertEquals(1, history.redoSize)
        assertEquals(a2, history.peekRedo())

        val a3 = AnnotationHistoryAction.Delete(noteAnn("a1", 0.1f, 0.1f, "two"))
        history.push(a3)
        assertFalse(history.canRedo)
        assertEquals(0, history.redoSize)
        assertEquals(2, history.undoSize)
        assertEquals(a3, history.peekUndo())

        // Redo round-trip.
        assertEquals(a3, history.completeUndo())
        assertEquals(a3, history.completeRedo())
        assertEquals(a3, history.peekUndo())
        assertFalse(history.canRedo)
    }

    @Test
    fun historyCapsAtFiftyAndDropsOldest() {
        val history = AnnotationHistory(AnnotationHistory.DEFAULT_MAX)
        assertEquals(50, AnnotationHistory.DEFAULT_MAX)
        for (i in 0 until 55) {
            history.push(AnnotationHistoryAction.Create(noteAnn("a$i", 0.1f, 0.1f, "n$i")))
        }
        assertEquals(50, history.undoSize)
        val newest = history.peekUndo() as AnnotationHistoryAction.Create
        assertEquals("a54", newest.snapshot.id)
        var count = 0
        while (history.canUndo) {
            val action = history.completeUndo() as AnnotationHistoryAction.Create
            if (count == 0) assertEquals("a54", action.snapshot.id)
            count++
        }
        assertEquals(50, count)
        val oldestKept = history.peekRedo() as AnnotationHistoryAction.Create
        assertEquals("a5", oldestKept.snapshot.id)
        assertEquals(50, history.redoSize)
    }

    @Test
    fun historyActionSequenceForCreateDeleteEditNote() {
        val history = AnnotationHistory()
        val snap = noteAnn("n1", 0.4f, 0.4f, "v2")
        val create = AnnotationHistoryAction.Create(snap.copy(note = "v1"))
        val edit = AnnotationHistoryAction.EditNote("n1", "v1", "v2")
        val delete = AnnotationHistoryAction.Delete(snap)
        history.push(create)
        history.push(edit)
        history.push(delete)

        assertTrue(delete.snapshot.note == "v2")
        assertEquals(delete, history.completeUndo())
        assertEquals(edit, history.completeUndo())
        assertEquals(create, history.completeUndo())
        assertFalse(history.canUndo)
        assertTrue(history.canRedo)
        assertEquals(create, history.completeRedo())
        assertEquals(edit, history.completeRedo())
        assertEquals(delete, history.completeRedo())
        assertFalse(history.canRedo)
        assertEquals(3, history.undoSize)

        history.clear()
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertEquals(0, history.undoSize)
        assertEquals(0, history.redoSize)
    }
}

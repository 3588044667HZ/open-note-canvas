package com.opennote.canvas.library

import com.opennote.canvas.core.AnnotationKinds
import com.opennote.canvas.core.LibraryAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfAnnotationsTest {

    private fun frag(text: String, x0: Float, y0: Float, x1: Float, y1: Float) =
        TextFragment(text, NormRect(x0, y0, x1, y1))

    @Test
    fun paletteAndDefaultsMatchContract() {
        assertEquals(
            listOf("#FFD85A", "#A8E6A3", "#9CCBFF", "#FFB3C7", "#FF8A80"),
            PdfAnnotationPalette.COLORS,
        )
        assertEquals("#FFD85A", PdfAnnotationPalette.DEFAULT_COLOR)
        assertEquals(0xFFFFD85AL, PdfAnnotationPalette.parseColor("#FFD85A"))
        assertEquals(0xFFFFD85AL, PdfAnnotationPalette.parseColor("not-a-color"))
        assertTrue(PdfAnnotationPalette.isValid("#9ccbff"))
        assertFalse(PdfAnnotationPalette.isValid("#9CCBF"))
        assertEquals(0.4, PdfAnnotationDefaults.HIGHLIGHT_OPACITY, 1e-9)
        assertEquals(1.0, PdfAnnotationDefaults.OPACITY, 1e-9)
        assertEquals(2.5, PdfAnnotationDefaults.WIDTH, 1e-9)

        val id = PdfAnnotationDefaults.newId()
        assertTrue(id.startsWith("an"))
        assertTrue(Regex("^[A-Za-z0-9_-]{4,80}$").matches(id))
        assertTrue(PdfAnnotationDefaults.isValidId(id))

        val tools = PdfReaderTool.entries
            .filter { it != PdfReaderTool.ERASER && it != PdfReaderTool.PAN }
            .map { it.kind }
        assertEquals(listOf("highlight", "underline", "strikeout", "ink", "note"), tools)
        assertTrue(PdfReaderTool.HIGHLIGHT.isTextSelection)
        assertFalse(PdfReaderTool.PEN.isTextSelection)
        assertEquals("Eraser", PdfReaderTool.ERASER.label)
        assertFalse(PdfReaderTool.ERASER.isTextSelection)
        assertEquals("Pan", PdfReaderTool.PAN.label)
        assertFalse(PdfReaderTool.PAN.isTextSelection)
    }

    @Test
    fun normalizeRectClampsAndRejectsDegenerate() {
        val r = PdfAnnotationGeometry.normalizeRect(0.8f, -0.2f, 0.2f, 1.3f)
        assertNotNull(r)
        assertEquals(0.2f, r!!.x0, 1e-6f)
        assertEquals(0f, r.y0, 1e-6f)
        assertEquals(0.8f, r.x1, 1e-6f)
        assertEquals(1f, r.y1, 1e-6f)
        assertNull(PdfAnnotationGeometry.normalizeRect(0.5f, 0.5f, 0.5f, 0.7f))
        val p = PdfAnnotationGeometry.normalizedPoint(-5f, 55f, 100f, 100f)
        assertEquals(0f, p!!.x, 1e-6f)
        assertEquals(0.55f, p.y, 1e-6f)
    }

    @Test
    fun textSelectionClustersLinesAndBuildsQuote() {
        val fragments = listOf(
            frag("world", 0.22f, 0.10f, 0.34f, 0.12f),
            frag("Hello", 0.10f, 0.10f, 0.20f, 0.12f),
            frag("line", 0.26f, 0.20f, 0.32f, 0.22f),
            frag("Second", 0.10f, 0.20f, 0.25f, 0.22f),
            frag("Other", 0.60f, 0.10f, 0.70f, 0.12f),
            frag("   ", 0.15f, 0.30f, 0.25f, 0.32f),
        )
        val selection = NormRect(0.05f, 0.05f, 0.50f, 0.30f)
        val result = PdfTextSelection.select(fragments, selection)
        assertEquals("Hello world\nSecond line", result.quote)
        assertEquals(2, result.rects.size)
        val first = result.rects[0]
        assertEquals(0.10f, first.x0, 1e-5f)
        assertEquals(0.10f, first.y0, 1e-5f)
        assertEquals(0.34f, first.x1, 1e-5f)
        assertEquals(0.12f, first.y1, 1e-5f)
        val second = result.rects[1]
        assertEquals(0.10f, second.x0, 1e-5f)
        assertEquals(0.20f, second.y0, 1e-5f)
        assertEquals(0.32f, second.x1, 1e-5f)
        assertEquals(0.22f, second.y1, 1e-5f)
    }

    @Test
    fun textSelectionUsesCenterContainmentAndSingleLine() {
        val fragments = listOf(
            frag("Alpha", 0.10f, 0.10f, 0.20f, 0.12f),
            frag("Beta", 0.22f, 0.10f, 0.30f, 0.12f),
            frag("Edge", 0.45f, 0.10f, 0.70f, 0.12f), // center 0.575 outside selection
            frag("Next", 0.10f, 0.20f, 0.20f, 0.22f),
        )
        val selection = NormRect(0.05f, 0.09f, 0.50f, 0.14f)
        val result = PdfTextSelection.select(fragments, selection)
        assertEquals("Alpha Beta", result.quote)
        assertEquals(1, result.rects.size)
        assertEquals(0.10f, result.rects[0].x0, 1e-5f)
        assertEquals(0.30f, result.rects[0].x1, 1e-5f)

        val empty = PdfTextSelection.select(fragments, NormRect(0.80f, 0.80f, 0.90f, 0.90f))
        assertTrue(empty.isEmpty)
        assertTrue(empty.rects.isEmpty())
        assertEquals("", empty.quote)
    }

    @Test
    fun textSelectionDoesNotAddSpacesBetweenCjkFragments() {
        val fragments = listOf(
            frag("中文", 0.10f, 0.10f, 0.20f, 0.12f),
            frag("笔记", 0.20f, 0.10f, 0.30f, 0.12f),
        )
        val result = PdfTextSelection.select(fragments, NormRect(0.05f, 0.05f, 0.35f, 0.20f))
        assertEquals("中文笔记", result.quote)
        assertEquals(1, result.rects.size)
    }

    @Test
    fun inkFilteringAndMinimumLength() {
        val dense = listOf(
            NormPoint(0.10f, 0.10f),
            NormPoint(0.1005f, 0.10f), // too close -> dropped
            NormPoint(0.2000f, 0.10f),
            NormPoint(0.3000f, 0.10f),
        )
        val stroke = PdfAnnotationGeometry.buildInkStroke(dense)
        assertEquals(3, stroke.size)
        assertEquals(0.10f, stroke[0].x, 1e-6f)
        assertEquals(0.20f, stroke[1].x, 1e-6f)
        assertEquals(0.30f, stroke[2].x, 1e-6f)

        assertTrue(PdfAnnotationGeometry.buildInkStroke(listOf(NormPoint(0.1f, 0.1f))).isEmpty())
        // 0.005 normalized length is shorter than the 0.012 minimum.
        assertTrue(
            PdfAnnotationGeometry.buildInkStroke(listOf(NormPoint(0.10f, 0.10f), NormPoint(0.105f, 0.10f))).isEmpty(),
        )
        // Clamping keeps points in 0..1.
        val clamped = PdfAnnotationGeometry.buildInkStroke(
            listOf(NormPoint(-0.1f, -0.1f), NormPoint(0.5f, 0.5f)),
        )
        assertEquals(0f, clamped.first().x, 1e-6f)
        assertEquals(0f, clamped.first().y, 1e-6f)
    }

    @Test
    fun anchorsRoundTripInContractShape() {
        val rects = listOf(NormRect(0.1f, 0.2f, 0.3f, 0.25f), NormRect(0.1f, 0.3f, 0.4f, 0.35f))
        val rectAnchor = PdfAnnotationAnchors.rectsAnchor(rects)
        assertTrue(rectAnchor.containsKey("rects"))
        val parsedRects = PdfAnnotationAnchors.parseRects(rectAnchor)
        assertEquals(2, parsedRects.size)
        assertEquals(0.1f, parsedRects[0].x0, 1e-4f)
        assertEquals(0.25f, parsedRects[0].y1, 1e-4f)
        assertEquals(0.4f, parsedRects[1].x1, 1e-4f)

        val points = listOf(NormPoint(0.1f, 0.1f), NormPoint(0.2f, 0.25f), NormPoint(0.35f, 0.4f))
        val inkAnchor = PdfAnnotationAnchors.strokeAnchor(points)
        assertTrue(inkAnchor.containsKey("strokes"))
        val strokes = PdfAnnotationAnchors.parseStrokes(inkAnchor)
        assertEquals(1, strokes.size)
        assertEquals(3, strokes[0].size)
        assertEquals(0.25f, strokes[0][1].y, 1e-4f)

        val noteAnchor = PdfAnnotationAnchors.noteAnchor(0.5f, 0.2f)
        val notePos = PdfAnnotationAnchors.parseNoteAnchor(noteAnchor)
        assertNotNull(notePos)
        assertEquals(0.5f, notePos!!.x, 1e-4f)
        assertEquals(0.2f, notePos.y, 1e-4f)
        assertNull(PdfAnnotationAnchors.parseNoteAnchor(PdfAnnotationAnchors.EMPTY))
        assertTrue(PdfAnnotationAnchors.parseRects(PdfAnnotationAnchors.EMPTY).isEmpty())
        assertTrue(PdfAnnotationAnchors.parseStrokes(PdfAnnotationAnchors.EMPTY).isEmpty())
    }

    @Test
    fun pageGeometryMapsRotationToDisplayedTopLeft() {
        val cropW = 600f
        val cropH = 800f
        // Unrotated crop-local top-left rect in points.
        val x0 = 60f
        val y0 = 80f
        val x1 = 160f
        val y1 = 100f

        val r0 = PdfPageGeometry.mapRectToNormalized(x0, y0, x1, y1, cropW, cropH, 0)!!
        assertEquals(0.1f, r0.x0, 1e-5f)
        assertEquals(0.1f, r0.y0, 1e-5f)
        assertEquals(160f / 600f, r0.x1, 1e-5f)
        assertEquals(0.125f, r0.y1, 1e-5f)

        assertEquals(800f to 600f, PdfPageGeometry.displaySize(cropW, cropH, 90))
        val r90 = PdfPageGeometry.mapRectToNormalized(x0, y0, x1, y1, cropW, cropH, 90)!!
        assertEquals(700f / 800f, r90.x0, 1e-5f) // cropH - y1
        assertEquals(60f / 600f, r90.y0, 1e-5f) // x0
        assertEquals(720f / 800f, r90.x1, 1e-5f) // cropH - y0
        assertEquals(160f / 600f, r90.y1, 1e-5f) // x1

        val r180 = PdfPageGeometry.mapRectToNormalized(x0, y0, x1, y1, cropW, cropH, 180)!!
        assertEquals(440f / 600f, r180.x0, 1e-5f)
        assertEquals(700f / 800f, r180.y0, 1e-5f)
        assertEquals(540f / 600f, r180.x1, 1e-5f)
        assertEquals(720f / 800f, r180.y1, 1e-5f)

        assertEquals(800f to 600f, PdfPageGeometry.displaySize(cropW, cropH, 270))
        val r270 = PdfPageGeometry.mapRectToNormalized(x0, y0, x1, y1, cropW, cropH, 270)!!
        assertEquals(80f / 800f, r270.x0, 1e-5f) // y0
        assertEquals(440f / 600f, r270.y0, 1e-5f) // cropW - x1
        assertEquals(100f / 800f, r270.x1, 1e-5f) // y1
        assertEquals(540f / 600f, r270.y1, 1e-5f) // cropW - x0

        // Point mapping is consistent with rect edges.
        val p = PdfPageGeometry.mapPointToNormalized(60f, 80f, cropW, cropH, 90)!!
        assertEquals(0.9f, p.x, 1e-5f) // (cropH - 80) / 800
        assertEquals(0.1f, p.y, 1e-5f) // 60 / 600

        // Non-multiple-of-90 rotation falls back to 0.
        val weird = PdfPageGeometry.mapRectToNormalized(x0, y0, x1, y1, cropW, cropH, 45)!!
        assertEquals(r0.x0, weird.x0, 1e-6f)
    }

    @Test
    fun annotationInfoSummariesAndSorting() {
        val highlight = LibraryAnnotation(
            id = "an1", kind = AnnotationKinds.HIGHLIGHT, pageIndex = 1,
            quote = "  quoted text  ", color = "#FFD85A", createdAt = "2026-12-20T00:00:02Z",
        )
        val ink = LibraryAnnotation(
            id = "an2", kind = AnnotationKinds.INK, pageIndex = 0,
            anchor = PdfAnnotationAnchors.strokeAnchor(listOf(NormPoint(0.1f, 0.1f), NormPoint(0.2f, 0.2f))),
            createdAt = "2026-12-20T00:00:03Z",
        )
        val note = LibraryAnnotation(
            id = "an3", kind = AnnotationKinds.NOTE, pageIndex = 0,
            note = "My note", createdAt = "2026-12-20T00:00:01Z",
        )
        val bookmark = LibraryAnnotation(
            id = "an4", kind = AnnotationKinds.BOOKMARK, pageIndex = 2,
            createdAt = "2026-12-20T00:00:01Z",
        )
        assertEquals("quoted text", PdfAnnotationInfo.summary(highlight))
        assertEquals("Highlight", PdfAnnotationInfo.kindLabel(highlight.kind))
        assertTrue(PdfAnnotationInfo.summary(ink).contains("1 stroke"))
        assertEquals("My note", PdfAnnotationInfo.summary(note))
        assertEquals("Bookmark", PdfAnnotationInfo.kindLabel(bookmark.kind))
        assertEquals("Page bookmark", PdfAnnotationInfo.summary(bookmark))

        val sorted = PdfAnnotationInfo.sort(listOf(highlight, bookmark, ink, note))
        assertEquals(listOf("an3", "an2", "an1", "an4"), sorted.map { it.id })
    }

    @Test
    fun strokeWidthPresetsClampAndFormatLabels() {
        assertEquals(listOf(1.5f, 2.5f, 4f, 6f), PdfStrokeWidths.PRESETS)
        assertEquals(2.5f, PdfStrokeWidths.DEFAULT, 1e-6f)
        assertEquals(PdfStrokeWidths.MIN, PdfStrokeWidths.clamp(-3f), 1e-6f)
        assertEquals(PdfStrokeWidths.MAX, PdfStrokeWidths.clamp(99f), 1e-6f)
        assertEquals(2.5f, PdfStrokeWidths.clamp(Float.NaN), 1e-6f)
        assertEquals(3.25f, PdfStrokeWidths.clamp(3.25f), 1e-6f)
        assertEquals("1.5", PdfStrokeWidths.label(1.5f))
        assertEquals("2.5", PdfStrokeWidths.label(2.5f))
        assertEquals("4", PdfStrokeWidths.label(4f))
        assertEquals("8", PdfStrokeWidths.label(99f))
        assertEquals("1", PdfStrokeWidths.label(0f))
    }
}

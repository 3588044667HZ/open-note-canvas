package com.opennote.canvas.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PdfExportTest {

    @Test
    fun exportAnnotatedNameStripsPdfCaseInsensitively() {
        assertEquals("Fancy_Word_MCP_Demo (annotated).pdf", exportAnnotatedName("Fancy_Word_MCP_Demo.pdf"))
        assertEquals("Report (annotated).pdf", exportAnnotatedName("Report.PDF"))
        assertEquals("Mixed (annotated).pdf", exportAnnotatedName("Mixed.PdF"))
        assertEquals("notes (annotated).pdf", exportAnnotatedName("notes"))
        assertEquals("archive.tar (annotated).pdf", exportAnnotatedName("archive.tar"))
        assertEquals("a (annotated).pdf", exportAnnotatedName("a.pdf"))
        assertEquals("v1.2.pdf (annotated).pdf", exportAnnotatedName("v1.2.pdf.pdf"))
    }

    @Test
    fun displayRectMapsBackToReaderNormalizedCoordsForAllRotations() {
        val llx = 20f
        val lly = 30f
        val cropW = 600f
        val cropH = 800f
        val urx = llx + cropW
        val ury = lly + cropH
        val rects = listOf(
            NormRect(0.10f, 0.10f, 0.30f, 0.20f),
            NormRect(0.0f, 0.0f, 1.0f, 1.0f),
            NormRect(0.55f, 0.72f, 0.90f, 0.95f),
        )
        for (rot in listOf(0, 90, 180, 270)) {
            for (rect in rects) {
                val user = PdfExportGeometry.displayRectToPdfUserSpace(rect, llx, lly, urx, ury, rot)
                assertNotNull("rot=$rot rect=$rect", user)
                // PDF user space -> crop-local top-left y-down points.
                val cx0 = user!!.x0 - llx
                val cx1 = user.x1 - llx
                val cyTop = ury - user.y1
                val cyBottom = ury - user.y0
                val back = PdfPageGeometry.mapRectToNormalized(cx0, cyTop, cx1, cyBottom, cropW, cropH, rot)!!
                assertEquals("rot=$rot x0", rect.x0, back.x0, 1e-4f)
                assertEquals("rot=$rot y0", rect.y0, back.y0, 1e-4f)
                assertEquals("rot=$rot x1", rect.x1, back.x1, 1e-4f)
                assertEquals("rot=$rot y1", rect.y1, back.y1, 1e-4f)
            }
        }
    }

    @Test
    fun displayRectMapsToExpectedUserSpaceValues() {
        // CropBox offset (20,30) size 600x800, /Rotate 90: display size is 800x600.
        val u = PdfExportGeometry.displayRectToPdfUserSpace(
            NormRect(0.10f, 0.10f, 0.30f, 0.20f), 20f, 30f, 620f, 830f, 90,
        )!!
        assertEquals(80f, u.x0, 1e-3f)
        assertEquals(110f, u.y0, 1e-3f)
        assertEquals(140f, u.x1, 1e-3f)
        assertEquals(270f, u.y1, 1e-3f)
        assertEquals(60f, u.width, 1e-3f)
        assertEquals(160f, u.height, 1e-3f)

        // Rotation 0 with the same crop offset: user x = llx + x*cropW, user y = ury - y*cropH.
        val u0 = PdfExportGeometry.displayRectToPdfUserSpace(
            NormRect(0.10f, 0.10f, 0.30f, 0.20f), 20f, 30f, 620f, 830f, 0,
        )!!
        assertEquals(80f, u0.x0, 1e-3f)
        assertEquals(670f, u0.y0, 1e-3f)
        assertEquals(200f, u0.x1, 1e-3f)
        assertEquals(750f, u0.y1, 1e-3f)
    }

    @Test
    fun displayPointMapsBackToReaderNormalizedCoordsForAllRotations() {
        val llx = 15f
        val lly = 25f
        val cropW = 500f
        val cropH = 700f
        val urx = llx + cropW
        val ury = lly + cropH
        val points = listOf(
            NormPoint(0.0f, 0.0f),
            NormPoint(0.25f, 0.75f),
            NormPoint(1.0f, 0.5f),
            NormPoint(0.13f, 0.012f),
        )
        for (rot in listOf(0, 90, 180, 270)) {
            for (p in points) {
                val user = PdfExportGeometry.displayPointToPdfUserSpace(p, llx, lly, urx, ury, rot)!!
                val cx = user.x - llx
                val cy = ury - user.y
                val back = PdfPageGeometry.mapPointToNormalized(cx, cy, cropW, cropH, rot)!!
                assertEquals("rot=$rot x", p.x, back.x, 1e-4f)
                assertEquals("rot=$rot y", p.y, back.y, 1e-4f)
            }
        }
        // Out-of-range points are clamped, unknown rotations fall back to 0.
        val clamped = PdfExportGeometry.displayPointToPdfUserSpace(NormPoint(-1f, 2f), 0f, 0f, 100f, 200f, 45)!!
        assertEquals(0f, clamped.x, 1e-4f)
        assertEquals(0f, clamped.y, 1e-4f)
        assertNull(PdfExportGeometry.displayRectToPdfUserSpace(NormRect(0.1f, 0.1f, 0.2f, 0.2f), 0f, 0f, 0f, 0f, 0))
    }

    @Test
    fun colorOpacityWidthAndBookmarkTitles() {
        val yellow = PdfExportGeometry.rgb01("#FFD85A")
        assertEquals(1f, yellow[0], 1e-4f)
        assertEquals(216f / 255f, yellow[1], 1e-4f)
        assertEquals(90f / 255f, yellow[2], 1e-4f)
        val red = PdfExportGeometry.rgb01("#FF8A80")
        assertEquals(1f, red[0], 1e-4f)
        assertEquals(138f / 255f, red[1], 1e-4f)
        assertEquals(128f / 255f, red[2], 1e-4f)
        // Invalid colors fall back to palette default yellow.
        val fallback = PdfExportGeometry.rgb01("bogus")
        assertEquals(yellow[0], fallback[0], 1e-6f)
        assertEquals(yellow[1], fallback[1], 1e-6f)
        assertEquals(yellow[2], fallback[2], 1e-6f)

        assertEquals(0.4f, PdfExportGeometry.opacity01(0.4), 1e-6f)
        assertEquals(0f, PdfExportGeometry.opacity01(-2.0), 1e-6f)
        assertEquals(1f, PdfExportGeometry.opacity01(3.0), 1e-6f)
        assertEquals(1f, PdfExportGeometry.opacity01(Double.NaN), 1e-6f)

        assertEquals(2.5f, PdfExportGeometry.strokeWidthPt(2.5), 1e-6f)
        assertEquals(1.2f, PdfExportGeometry.strokeWidthPt(0.5, 1.2f), 1e-6f)
        assertEquals(2.5f, PdfExportGeometry.strokeWidthPt(Double.NaN), 1e-6f)

        assertEquals("Bookmark p.3", PdfExportGeometry.bookmarkTitle(3, 1))
        assertEquals("Bookmark p.3 (2)", PdfExportGeometry.bookmarkTitle(3, 2))
        assertEquals("Bookmark p.1 (3)", PdfExportGeometry.bookmarkTitle(1, 3))
    }
}

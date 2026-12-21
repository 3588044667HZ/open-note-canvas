package com.opennote.canvas.library

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PdfNavigationTest {

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "pdf-nav-${System.nanoTime()}")
        dir.mkdirs()
        dir.deleteOnExit()
        return dir
    }

    // ---------- viewport / zoom / pan ----------

    @Test
    fun displayRectFitsAndCentersAtZoomOne() {
        // Page 500x1000 in a 1000x1000 viewport -> fit scale 1.0, 500x1000 centered at x=250.
        val rect = PdfViewport.displayRect(1000f, 1000f, 500f, 1000f, 1f, 0f, 0f)
        assertEquals(500f, rect.width, 1e-3f)
        assertEquals(1000f, rect.height, 1e-3f)
        assertEquals(250f, rect.x, 1e-3f)
        assertEquals(0f, rect.y, 1e-3f)

        // Zoom 2 -> 1000x2000 centered -> y=-500; pan (100,-50) -> (100,-550).
        val zoomed = PdfViewport.displayRect(1000f, 1000f, 500f, 1000f, 2f, 100f, -50f)
        assertEquals(1000f, zoomed.width, 1e-3f)
        assertEquals(2000f, zoomed.height, 1e-3f)
        assertEquals(100f, zoomed.x, 1e-3f)
        assertEquals(-550f, zoomed.y, 1e-3f)

        // Tall page fits by height.
        val tall = PdfViewport.displayRect(500f, 1000f, 500f, 1000f, 1f, 0f, 0f)
        assertEquals(500f, tall.width, 1e-3f)
        assertEquals(1000f, tall.height, 1e-3f)
        assertEquals(0f, tall.x, 1e-3f)

        // Landscape page fits by width.
        val wide = PdfViewport.displayRect(1000f, 500f, 1000f, 500f, 1f, 0f, 0f)
        assertEquals(1000f, wide.width, 1e-3f)
        assertEquals(500f, wide.height, 1e-3f)
    }

    @Test
    fun viewportToNormAtZoomOneMatchesNormalizedPageBox() {
        // Page 500x1000, viewport 1000x1000 -> rect (250,0)-(750,1000).
        val center = PdfViewport.viewportToNorm(500f, 500f, 1000f, 1000f, 500f, 1000f, 1f, 0f, 0f)
        assertEquals(0.5f, center.x, 1e-4f)
        assertEquals(0.5f, center.y, 1e-4f)

        val topLeft = PdfViewport.viewportToNorm(250f, 0f, 1000f, 1000f, 500f, 1000f, 1f, 0f, 0f)
        assertEquals(0f, topLeft.x, 1e-4f)
        assertEquals(0f, topLeft.y, 1e-4f)

        val quarter = PdfViewport.viewportToNorm(375f, 250f, 1000f, 1000f, 500f, 1000f, 1f, 0f, 0f)
        assertEquals(0.25f, quarter.x, 1e-4f)
        assertEquals(0.25f, quarter.y, 1e-4f)

        // Outside the page clamps to 0..1.
        val outside = PdfViewport.viewportToNorm(0f, 2000f, 1000f, 1000f, 500f, 1000f, 1f, 0f, 0f)
        assertEquals(0f, outside.x, 1e-4f)
        assertEquals(1f, outside.y, 1e-4f)
    }

    @Test
    fun zoomTwoWithPanMapsAndRoundTrips() {
        // Page 500x1000, viewport 1000x1000: fit 500x1000 at (250,0).
        // zoom=2 -> 1000x2000 centered at (0,-500); pan=(100,-50) -> rect origin (100,-550).
        val rect = PdfViewport.displayRect(1000f, 1000f, 500f, 1000f, 2f, 100f, -50f)
        assertEquals(1000f, rect.width, 1e-3f)
        assertEquals(2000f, rect.height, 1e-3f)
        assertEquals(100f, rect.x, 1e-3f)
        assertEquals(-550f, rect.y, 1e-3f)

        // Viewport point (600, 450) -> norm ((600-100)/1000, (450+550)/2000) = (0.5, 0.5).
        val norm = PdfViewport.viewportToNorm(600f, 450f, 1000f, 1000f, 500f, 1000f, 2f, 100f, -50f)
        assertEquals(0.5f, norm.x, 1e-4f)
        assertEquals(0.5f, norm.y, 1e-4f)

        // Viewport point (600, 50) -> ((500)/1000, (600)/2000) = (0.5, 0.3).
        val upper = PdfViewport.viewportToNorm(600f, 50f, 1000f, 1000f, 500f, 1000f, 2f, 100f, -50f)
        assertEquals(0.5f, upper.x, 1e-4f)
        assertEquals(0.3f, upper.y, 1e-4f)

        val back = PdfViewport.normToViewport(upper, 1000f, 1000f, 500f, 1000f, 2f, 100f, -50f)
        assertEquals(600f, back.x, 1e-3f)
        assertEquals(50f, back.y, 1e-3f)
    }

    @Test
    fun roundTripForMultipleZoomsAndPans() {
        val panX = 120f
        val panY = -80f
        for (zoom in listOf(1f, 1.25f, 2f, 3f, 4f)) {
            for (nx in listOf(0f, 0.1f, 0.37f, 0.5f, 0.9f, 1f)) {
                for (ny in listOf(0f, 0.2f, 0.5f, 0.75f, 1f)) {
                    val norm = NormPoint(nx, ny)
                    // Only points inside the viewport can round-trip (pan may push part of the page off-screen).
                    val screen = PdfViewport.normToViewport(norm, 1000f, 1000f, 595f, 842f, zoom, panX, panY)
                    if (screen.x < 0f || screen.x > 1000f || screen.y < 0f || screen.y > 1000f) continue
                    val back = PdfViewport.viewportToNorm(
                        screen.x, screen.y, 1000f, 1000f, 595f, 842f, zoom, panX, panY,
                    )
                    assertEquals("x zoom=$zoom nx=$nx", nx, back.x, 1e-3f)
                    assertEquals("y zoom=$zoom ny=$ny", ny, back.y, 1e-3f)
                }
            }
        }
    }

    @Test
    fun clampPanLimitsToZoomedOverflow() {
        // Page 500x800 in 1000x1000 viewport: fit scale 1.25 -> 625x1000.
        // zoom=2 -> 1250x2000: overflow 250 / 1000 -> max pan 125 / 500.
        val atTwo = PdfViewport.clampPan(999f, -999f, 1000f, 1000f, 500f, 800f, 2f)
        assertEquals(125f, atTwo.x, 1e-3f)
        assertEquals(-500f, atTwo.y, 1e-3f)
        val inside = PdfViewport.clampPan(100f, -300f, 1000f, 1000f, 500f, 800f, 2f)
        assertEquals(100f, inside.x, 1e-3f)
        assertEquals(-300f, inside.y, 1e-3f)

        // zoom=1 disables panning entirely.
        val atOne = PdfViewport.clampPan(50f, -50f, 1000f, 1000f, 500f, 800f, 1f)
        assertEquals(0f, atOne.x, 1e-4f)
        assertEquals(0f, atOne.y, 1e-4f)

        // zoom=4 -> 2500x4000: overflow 1500 / 3000 -> max pan 750 / 1500.
        val atFour = PdfViewport.clampPan(-5000f, 5000f, 1000f, 1000f, 500f, 800f, 4f)
        assertEquals(-750f, atFour.x, 1e-3f)
        assertEquals(1500f, atFour.y, 1e-3f)

        // Wide page in portrait viewport: vertical has no overflow at zoom=2 -> vertical pan 0.
        // 1000x500 page in 500x1000 viewport -> fit 500x250.
        val wideAtTwo = PdfViewport.clampPan(0f, 200f, 500f, 1000f, 1000f, 500f, 2f)
        assertEquals(0f, wideAtTwo.y, 1e-4f)
        // width 500*2=1000 -> maxX=250.
        assertEquals(250f, PdfViewport.clampPan(999f, 0f, 500f, 1000f, 1000f, 500f, 2f).x, 1e-3f)
    }

    @Test
    fun zoomClampAndStepsStayWithinRange() {
        assertEquals(1f, PdfZoom.MIN, 0f)
        assertEquals(4f, PdfZoom.MAX, 0f)
        assertEquals(1.25f, PdfZoom.STEP, 0f)

        assertEquals(1f, PdfZoom.clamp(0.2f), 0f)
        assertEquals(4f, PdfZoom.clamp(99f), 0f)
        assertEquals(1f, PdfZoom.clamp(Float.NaN), 0f)
        assertEquals(2.5f, PdfZoom.clamp(2.5f), 0f)

        assertEquals(1.25f, PdfZoom.zoomIn(1f), 1e-4f)
        assertEquals(2f, PdfZoom.zoomIn(1.6f), 1e-4f)
        assertEquals(4f, PdfZoom.zoomIn(3.9f), 1e-4f)
        assertEquals(4f, PdfZoom.zoomIn(4f), 1e-4f)

        assertEquals(1f, PdfZoom.zoomOut(1.25f), 1e-4f)
        assertEquals(1f, PdfZoom.zoomOut(1f), 1e-4f)
        assertEquals(1f, PdfZoom.zoomOut(1.1f), 1e-4f)

        assertEquals(100, PdfZoom.percent(1f))
        assertEquals(200, PdfZoom.percent(2f))
        assertEquals(400, PdfZoom.percent(4f))
    }

    @Test
    fun thumbnailConstantsStayInContractRange() {
        assertTrue(PdfSession.THUMB_WIDTH_PX in 120..160)
        assertTrue(PdfSession.THUMB_HEIGHT_PX >= PdfSession.THUMB_WIDTH_PX)
    }

    // ---------- outline model ----------

    private fun sampleOutline() = listOf(
        PdfOutlineEntry(
            title = "Chapter 1",
            pageIndex = 0,
            children = listOf(
                PdfOutlineEntry("Section 1.1", 1),
                PdfOutlineEntry("Section 1.2", 2, listOf(PdfOutlineEntry("Sub 1.2.1", 3))),
            ),
        ),
        PdfOutlineEntry("Chapter 2", 4),
    )

    @Test
    fun outlineFlattenIndentsAndCollapses() {
        val rows = PdfOutline.flatten(sampleOutline())
        assertEquals(5, rows.size)
        assertEquals(listOf(0, 1, 1, 2, 0), rows.map { it.depth })
        assertEquals("Chapter 1", rows[0].title)
        assertEquals("Section 1.1", rows[1].title)
        assertEquals(1, rows[1].pageIndex)
        assertTrue(rows[0].hasChildren)
        assertTrue(rows[2].hasChildren)
        assertEquals("Sub 1.2.1", rows[3].title)
        assertEquals(5, rows.map { it.key }.toSet().size)

        // Collapse "Chapter 1" -> hides its whole subtree.
        val collapsedRoot = PdfOutline.flatten(sampleOutline(), setOf("0"))
        assertEquals(listOf("Chapter 1", "Chapter 2"), collapsedRoot.map { it.title })
        assertEquals(listOf(0, 0), collapsedRoot.map { it.depth })

        // Collapse "Section 1.2" only.
        val collapsedSection = PdfOutline.flatten(sampleOutline(), setOf("0/1"))
        assertEquals(listOf("Chapter 1", "Section 1.1", "Section 1.2", "Chapter 2"), collapsedSection.map { it.title })
        assertEquals(1, collapsedSection.find { it.title == "Section 1.2" }!!.depth)
        assertEquals(0, collapsedSection.find { it.title == "Chapter 2" }!!.depth)
    }

    @Test
    fun outlineFlattenHandlesEmpty() {
        assertTrue(PdfOutline.flatten(emptyList()).isEmpty())
    }

    // ---------- outline parse (PdfBox-Android on JVM) ----------

    private fun writeOutlinePdf(file: File, withOutline: Boolean) {
        val doc = PDDocument()
        try {
            val pages = (0 until 4).map { PDPage(PDRectangle(0f, 0f, 595f, 842f)).also { p -> doc.addPage(p) } }
            if (withOutline) {
                val outline = PDDocumentOutline()
                doc.documentCatalog.documentOutline = outline

                val ch1 = PDOutlineItem()
                ch1.title = "Chapter 1"
                ch1.destination = PDPageFitDestination().apply { page = pages[0] }
                outline.addLast(ch1)

                val sec = PDOutlineItem()
                sec.title = "Section 1.1"
                sec.destination = PDPageFitDestination().apply { page = pages[2] }
                ch1.addLast(sec)

                val ch2 = PDOutlineItem()
                ch2.title = "Chapter 2"
                ch2.destination = PDPageFitDestination().apply { page = pages[3] }
                outline.addLast(ch2)
            }
            doc.save(file)
        } finally {
            doc.close()
        }
    }

    @Test
    fun parseOutlineReadsNestedTitlesAndPageIndexes() {
        val file = File(tempDir(), "with-outline.pdf")
        writeOutlinePdf(file, withOutline = true)
        val outline = PdfOutline.parse(file)
        assertEquals(2, outline.size)
        assertEquals("Chapter 1", outline[0].title)
        assertEquals(0, outline[0].pageIndex)
        assertEquals(1, outline[0].children.size)
        assertEquals("Section 1.1", outline[0].children[0].title)
        assertEquals(2, outline[0].children[0].pageIndex)
        assertTrue(outline[0].children[0].children.isEmpty())
        assertEquals("Chapter 2", outline[1].title)
        assertEquals(3, outline[1].pageIndex)
        file.delete()
    }

    @Test
    fun parseOutlineReturnsEmptyForNoOutlineOrInvalidFile() {
        val dir = tempDir()
        val noOutline = File(dir, "no-outline.pdf")
        writeOutlinePdf(noOutline, withOutline = false)
        assertTrue(PdfOutline.parse(noOutline).isEmpty())

        val garbage = File(dir, "garbage.pdf")
        garbage.writeText("not a pdf at all")
        assertTrue(PdfOutline.parse(garbage).isEmpty())

        val missing = File(dir, "missing.pdf")
        assertTrue(PdfOutline.parse(missing).isEmpty())

        val empty = File(dir, "empty.pdf")
        empty.writeBytes(ByteArray(0))
        assertTrue(PdfOutline.parse(empty).isEmpty())

        noOutline.delete()
        garbage.delete()
        empty.delete()
        dir.delete()
    }

    @Test
    fun parseOutlineSkipsEntryWithMissingDestination() {
        val dir = tempDir()
        val file = File(dir, "bad-dest.pdf")
        val doc = PDDocument()
        try {
            val pages = (0 until 2).map { PDPage(PDRectangle(0f, 0f, 595f, 842f)).also { p -> doc.addPage(p) } }
            val outline = PDDocumentOutline()
            doc.documentCatalog.documentOutline = outline
            val noDest = PDOutlineItem()
            noDest.title = "No destination"
            outline.addLast(noDest)
            val valid = PDOutlineItem()
            valid.title = "Valid"
            valid.destination = PDPageFitDestination().apply { page = pages[1] }
            outline.addLast(valid)
            doc.save(file)
        } finally {
            doc.close()
        }
        val outline = PdfOutline.parse(file)
        assertNotNull(outline)
        assertEquals(1, outline.size)
        assertEquals("Valid", outline[0].title)
        assertEquals(1, outline[0].pageIndex)
        file.delete()
        dir.delete()
    }
}

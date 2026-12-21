package com.opennote.canvas.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfNotebookImportTest {

    @Test
    fun titleStripsPdfExtensionCaseInsensitivelyAndTrims() {
        assertEquals("Annual Report", PdfNotebookImport.baseTitleFromPdfName("  Annual Report.PDF "))
        assertEquals("paper", PdfNotebookImport.baseTitleFromPdfName("paper.pdf"))
        assertEquals("already named", PdfNotebookImport.baseTitleFromPdfName("already named"))
        assertEquals("my.pdf.notes", PdfNotebookImport.baseTitleFromPdfName("my.pdf.notes.pdf"))
        assertEquals("a", PdfNotebookImport.baseTitleFromPdfName("a.pdf"))
    }

    @Test
    fun titleFallsBackWhenBlankOrOnlyExtension() {
        assertEquals("Imported PDF", PdfNotebookImport.baseTitleFromPdfName(""))
        assertEquals("Imported PDF", PdfNotebookImport.baseTitleFromPdfName("   "))
        assertEquals("Imported PDF", PdfNotebookImport.baseTitleFromPdfName(".pdf"))
        assertEquals("Imported PDF", PdfNotebookImport.baseTitleFromPdfName("   .PDF "))
        assertEquals("Imported PDF", PdfNotebookImport.baseTitleFromPdfName(null ?: ""))
        assertEquals("Imported PDF", PdfNotebookImport.FALLBACK_TITLE)
    }

    @Test
    fun notebookTitleDedupesWithNumericSuffix() {
        assertEquals("Report", PdfNotebookImport.notebookTitle("Report.pdf", emptySet()))
        assertEquals("Report (2)", PdfNotebookImport.notebookTitle("Report.pdf", setOf("Report")))
        assertEquals(
            "Report (3)",
            PdfNotebookImport.notebookTitle("Report.PDF", setOf("Report", "Report (2)")),
        )
        assertEquals(
            "Imported PDF (2)",
            PdfNotebookImport.notebookTitle("   ", setOf("Imported PDF")),
        )
    }

    @Test
    fun importPageCountCapsAt100AndRejectsEmpty() {
        assertEquals(0, PdfNotebookImport.importPageCount(0))
        assertEquals(0, PdfNotebookImport.importPageCount(-5))
        assertEquals(1, PdfNotebookImport.importPageCount(1))
        assertEquals(2, PdfNotebookImport.importPageCount(2))
        assertEquals(100, PdfNotebookImport.importPageCount(100))
        assertEquals(100, PdfNotebookImport.importPageCount(101))
        assertEquals(100, PdfNotebookImport.importPageCount(5000))
        assertEquals(100, PdfNotebookImport.MAX_IMPORT_PAGES)
    }

    @Test
    fun isTruncatedOnlyAbove100Pages() {
        assertFalse(PdfNotebookImport.isTruncated(0))
        assertFalse(PdfNotebookImport.isTruncated(100))
        assertTrue(PdfNotebookImport.isTruncated(101))
    }

    @Test
    fun pageTitlesAreNumberedFromOne() {
        assertEquals("Page 1", PdfNotebookImport.pageTitle(1))
        assertEquals("Page 2", PdfNotebookImport.pageTitle(2))
        assertEquals("Page 100", PdfNotebookImport.pageTitle(100))
        assertEquals("PDF", PdfNotebookImport.SECTION_TITLE)
    }

    @Test
    fun orderKeysIncreaseWithinBatch() {
        val keys = (0 until 100).map { i -> PdfNotebookImport.orderKeyFor(1767225600000L, 7L, i) }
        assertEquals(100, keys.distinct().size)
        assertEquals(keys.sorted(), keys)
        for (i in 1 until keys.size) {
            assertTrue(keys[i] > keys[i - 1])
        }
        assertTrue(keys[0].startsWith("1767225600000-0007-"))
        assertTrue(keys[0].endsWith("-0001"))
        assertTrue(keys[99].endsWith("-0100"))
        // A later batch always sorts after an earlier one.
        val later = PdfNotebookImport.orderKeyFor(1767225600001L, 1L, 0)
        assertTrue(later > keys.last())
    }

    @Test
    fun renderDimensionsKeeps1190WidthForA4() {
        assertEquals(1190 to 1684, PdfNotebookImport.renderDimensions(595, 842))
        val (w, h) = PdfNotebookImport.renderDimensions(612, 792)
        assertEquals(1190, w)
        assertTrue(h in 1535..1545)
    }

    @Test
    fun renderDimensionsClampsLongPagesToLimits() {
        val (w, h) = PdfNotebookImport.renderDimensions(100, 20000)
        assertTrue(w >= 1)
        assertTrue(h <= PdfNotebookImport.MAX_RENDER_LONG_SIDE)
        assertTrue(w.toLong() * h.toLong() <= PdfNotebookImport.MAX_RENDER_PIXELS)
        assertTrue(maxOf(w, h) <= PdfNotebookImport.MAX_RENDER_LONG_SIDE)

        val (w2, h2) = PdfNotebookImport.renderDimensions(3000, 1000)
        assertEquals(1190, w2)
        assertTrue(h2 < 1190)
        assertTrue(w2.toLong() * h2.toLong() <= PdfNotebookImport.MAX_RENDER_PIXELS)
    }

    @Test
    fun renderDimensionsFallsBackForInvalidSource() {
        assertEquals(
            PdfNotebookImport.RENDER_TARGET_WIDTH to PdfNotebookImport.FALLBACK_PAGE_HEIGHT,
            PdfNotebookImport.renderDimensions(0, 0),
        )
        assertEquals(
            PdfNotebookImport.RENDER_TARGET_WIDTH to PdfNotebookImport.FALLBACK_PAGE_HEIGHT,
            PdfNotebookImport.renderDimensions(-1, 800),
        )
        assertEquals(1190 to 2380, PdfNotebookImport.renderDimensions(1, 2))
    }

    @Test
    fun resultMessageHandlesSinglePluralAndTruncated() {
        assertEquals("Imported 1 page as notebook", PdfNotebookImport.resultMessage(1, 1))
        assertEquals("Imported 3 pages as notebook", PdfNotebookImport.resultMessage(3, 3))
        assertEquals(
            "Imported first 100 of 150 pages as notebook",
            PdfNotebookImport.resultMessage(100, 150),
        )
    }

    @Test
    fun isPdfFileChecksPreviewKindExtAndName() {
        assertTrue(PdfNotebookImport.isPdfFile("a.pdf", "pdf", "pdf"))
        assertTrue(PdfNotebookImport.isPdfFile("scan.bin", "PDF", ""))
        assertTrue(PdfNotebookImport.isPdfFile("Report.PDF", "", "download"))
        assertTrue(PdfNotebookImport.isPdfFile("noext", "", "pdf"))
        assertFalse(PdfNotebookImport.isPdfFile("notes.txt", "txt", "text"))
        assertFalse(PdfNotebookImport.isPdfFile("doc.docx", "docx", "word"))
        assertFalse(PdfNotebookImport.isPdfFile("pdf", "", "download"))
        assertFalse(PdfNotebookImport.isPdfFile("mypdf", "md", "markdown"))
    }
}

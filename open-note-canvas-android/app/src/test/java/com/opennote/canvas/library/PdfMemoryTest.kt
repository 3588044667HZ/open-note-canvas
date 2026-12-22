package com.opennote.canvas.library

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PdfMemoryTest {

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "pdf-memory-${System.nanoTime()}")
        dir.mkdirs()
        return dir
    }

    private fun writePdf(file: File, pageCount: Int, outlinePages: List<Pair<String, Int>> = emptyList()) {
        val doc = PDDocument()
        try {
            val pages = (0 until pageCount).map { index ->
                PDPage(PDRectangle(0f, 0f, 595f, 842f)).also { page ->
                    doc.addPage(page)
                }
            }
            if (outlinePages.isNotEmpty()) {
                val outline = PDDocumentOutline()
                doc.documentCatalog.documentOutline = outline
                for ((title, pageIndex) in outlinePages) {
                    val item = PDOutlineItem()
                    item.title = title
                    item.destination = PDPageFitDestination().apply { page = pages[pageIndex] }
                    outline.addLast(item)
                }
            }
            doc.save(file)
        } finally {
            doc.close()
        }
    }

    @Test
    fun memorySettingIsMixedBoundedAndUsesTempDir() {
        assertTrue(PdfBoxMemory.MAX_MAIN_MEMORY_BYTES in 16L * 1024L * 1024L..32L * 1024L * 1024L)
        val base = tempDir()
        try {
            val temp = PdfBoxMemory.newTempDir(base)
            assertTrue(temp.isDirectory)
            val setting = PdfBoxMemory.memorySetting(temp)
            assertTrue(setting.isMainMemoryRestricted)
            assertEquals(PdfBoxMemory.MAX_MAIN_MEMORY_BYTES, setting.getMaxMainMemoryBytes())
            assertEquals(temp, setting.getTempDir())
            assertTrue(setting.useMainMemory())
            assertTrue(setting.useTempFile())
        } finally {
            PdfBoxMemory.deleteRecursively(base)
        }
        assertFalse(base.exists())
    }

    @Test
    fun boundedLruCacheEvictsLeastRecentlyUsedAndStaysWithinLimit() {
        val cache = BoundedLruCache<Int, String>(3)
        cache.put(1, "one")
        cache.put(2, "two")
        cache.put(3, "three")
        assertEquals("one", cache.get(1))
        cache.put(4, "four")
        assertEquals(3, cache.size)
        assertNull(cache.get(2))
        assertNotNull(cache.get(1))
        assertNotNull(cache.get(3))
        assertNotNull(cache.get(4))
        for (i in 10 until 100) cache.put(i, "v$i")
        assertEquals(3, cache.size)
        cache.clear()
        assertEquals(0, cache.size)
    }

    @Test
    fun readerCacheLimitsStayBounded() {
        assertTrue(PdfReaderState.MAX_PAGE_TEXT_CACHE in 8..12)
        assertTrue(PdfReaderState.MAX_THUMBNAILS in 1..24)
        assertTrue(PdfReaderState.MAX_CONCURRENT_THUMBNAILS in 1..4)
        assertTrue(PdfTextLayer.MAX_PAGE_CACHE in 8..12)
    }

    @Test
    fun sharedDocumentServesOutlineAndPagesWithoutReopeningFile() {
        val base = tempDir()
        try {
            val source = File(base, "with-outline.pdf")
            writePdf(
                source,
                pageCount = 4,
                outlinePages = listOf("Chapter 1" to 0, "Chapter 2" to 3),
            )
            val docTemp = PdfBoxMemory.newTempDir(base)
            val layer = PdfTextLayer.openFile(source, docTemp)
            assertNotNull(layer)
            layer!!
            assertTrue("source file handle should be closed after loading", source.delete())
            assertEquals(4, layer.pageCount())
            val outline = layer.outline()
            assertEquals(2, outline.size)
            assertEquals("Chapter 1", outline[0].title)
            assertEquals(0, outline[0].pageIndex)
            assertEquals("Chapter 2", outline[1].title)
            assertEquals(3, outline[1].pageIndex)
            val page = layer.page(0)
            if (page != null) assertEquals(0, page.pageIndex)
            layer.close()
            assertFalse(docTemp.exists())
            assertTrue(layer.outline().isEmpty())
            assertNull(layer.page(0))
        } finally {
            PdfBoxMemory.deleteRecursively(base)
        }
    }

    @Test
    fun invalidFileDegradesAndCleansTempDir() {
        val base = tempDir()
        try {
            val garbage = File(base, "garbage.pdf").apply { writeText("not a pdf") }
            val docTemp = PdfBoxMemory.newTempDir(base)
            assertNull(PdfTextLayer.openFile(garbage, docTemp))
            assertFalse(docTemp.exists())
        } finally {
            PdfBoxMemory.deleteRecursively(base)
        }
    }

    @Test
    fun manyPagesExtractLazilyAndOutlineParsesFromSameLayer() {
        val base = tempDir()
        try {
            val pageCount = 80
            val source = File(base, "many-pages.pdf")
            writePdf(source, pageCount = pageCount, outlinePages = listOf("Start" to 0, "End" to pageCount - 1))
            val docTemp = PdfBoxMemory.newTempDir(base)
            val layer = PdfTextLayer.openFile(source, docTemp)
            assertNotNull(layer)
            layer!!
            assertEquals(pageCount, layer.pageCount())
            for (i in 0 until pageCount) {
                val page = layer.page(i)
                if (page != null) assertEquals(i, page.pageIndex)
                assertNull(layer.page(pageCount + i))
            }
            val outline = layer.outline()
            assertEquals(2, outline.size)
            assertEquals(pageCount - 1, outline[1].pageIndex)
            layer.close()
            assertFalse(docTemp.exists())
        } finally {
            PdfBoxMemory.deleteRecursively(base)
        }
    }

    @Test
    fun outlineParseUsesLimitedLoadAndCleansItsTempSubdir() {
        val base = tempDir()
        try {
            val source = File(base, "parse-outline.pdf")
            writePdf(source, pageCount = 2, outlinePages = listOf("Only" to 1))
            val tempBase = File(base, "pdfbox-tmp")
            val outline = PdfOutline.parse(source, tempBase)
            assertEquals(1, outline.size)
            assertEquals("Only", outline[0].title)
            assertEquals(1, outline[0].pageIndex)
            assertTrue(tempBase.listFiles().orEmpty().isEmpty())
        } finally {
            PdfBoxMemory.deleteRecursively(base)
        }
    }

}

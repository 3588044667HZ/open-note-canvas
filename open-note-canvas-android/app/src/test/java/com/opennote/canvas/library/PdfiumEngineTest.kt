package com.opennote.canvas.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class PdfiumEngineTest {

    // ---------- render sizing (pure) ----------

    @Test
    fun fitPlanPreservesAspectAndFitsViewport() {
        val plan = PdfiumRenderSizing.plan(
            595f, 842f, 1080, 1920,
            PdfiumRenderSizing.MAX_PIXELS_FIT, PdfiumRenderSizing.MAX_SIDE_FIT,
        )
        assertEquals(1080, plan.widthPx)
        assertTrue(plan.heightPx in 1520..1535)
        assertTrue(plan.widthPx * plan.heightPx <= 4_000_000)
        assertTrue(plan.widthPx <= 2400 && plan.heightPx <= 2400)
        val aspect = plan.widthPx.toFloat() / plan.heightPx.toFloat()
        assertTrue(abs(aspect - 595f / 842f) < 0.002f)
    }

    @Test
    fun fitPlanEnforcesPixelAndSideCaps() {
        val huge = PdfiumRenderSizing.plan(
            595f, 842f, 10000, 10000,
            PdfiumRenderSizing.MAX_PIXELS_FIT, PdfiumRenderSizing.MAX_SIDE_FIT,
        )
        assertTrue(huge.widthPx * huge.heightPx <= 4_000_000)
        assertTrue(huge.widthPx <= 2400 && huge.heightPx <= 2400)

        val tall = PdfiumRenderSizing.plan(
            100f, 5000f, 10000, 10000,
            PdfiumRenderSizing.MAX_PIXELS_FIT, PdfiumRenderSizing.MAX_SIDE_FIT,
        )
        assertEquals(2400, tall.heightPx)
        assertTrue(tall.widthPx >= 1 && tall.widthPx <= 2400)
        assertTrue(tall.widthPx * tall.heightPx <= 4_000_000)
    }

    @Test
    fun thumbnailPlanStaysBelowThumbnailCaps() {
        val plan = PdfiumRenderSizing.plan(
            595f, 842f, 132, 180,
            PdfiumRenderSizing.MAX_PIXELS_THUMB, PdfiumRenderSizing.MAX_SIDE_THUMB,
        )
        assertTrue(plan.widthPx in 1..132 && plan.heightPx in 1..180)
        assertTrue(plan.widthPx * plan.heightPx <= 300_000)
        assertTrue(plan.scale > 0f)
    }

    @Test
    fun planHandlesInvalidInputsWithSafeDefaults() {
        val plan = PdfiumRenderSizing.plan(0f, -5f, 0, 0, 4_000_000f, 2400f)
        assertTrue(plan.widthPx >= 1 && plan.heightPx >= 1)
        assertTrue(plan.widthPx * plan.heightPx <= 4_000_000)

        val widthOnly = PdfiumRenderSizing.plan(300f, 600f, 600, 0, 4_000_000f, 2400f)
        assertEquals(2f, widthOnly.scale, 1e-4f)
        assertEquals(600, widthOnly.widthPx)
        assertEquals(1200, widthOnly.heightPx)
    }

    @Test
    fun zoomedAvailScalesAndClampsZoom() {
        assertEquals(2000 to 1600, PdfiumRenderSizing.zoomedAvail(1000, 800, 2f))
        assertEquals(4000 to 3200, PdfiumRenderSizing.zoomedAvail(1000, 800, 99f))
        assertEquals(1000 to 800, PdfiumRenderSizing.zoomedAvail(1000, 800, 0.5f))
        assertEquals(1000 to 800, PdfiumRenderSizing.zoomedAvail(1000, 800, Float.NaN))
        assertEquals(0 to 1600, PdfiumRenderSizing.zoomedAvail(0, 800, 2f))
    }

    @Test
    fun engineLimitsAreBounded() {
        assertTrue(PdfiumTextLimits.MAX_FRAGMENTS_PER_PAGE in 500..4000)
        assertTrue(PdfiumTextLimits.MAX_CHARS_PER_PAGE in 5000..50_000)
        assertTrue(PdfiumRenderSizing.MAX_PIXELS_FIT <= 4_000_000f)
        assertTrue(PdfiumRenderSizing.MAX_SIDE_FIT <= 2400f)
        assertTrue(PdfiumRenderSizing.MAX_PIXELS_ZOOM <= 4_000_000f)
        assertTrue(PdfiumRenderSizing.MAX_SIDE_ZOOM <= 2400f)
    }

    // ---------- text fragment builder (pure) ----------

    @Test
    fun fragmentBuilderSplitsOnWhitespaceAndCombinesCharBoxes() {
        val builder = PdfiumFragmentBuilder(10, 1000) { x, y -> NormPoint(x, y) }
        builder.addChar('H', 0.10f, 0.10f, 0.12f, 0.20f)
        builder.addChar('i', 0.12f, 0.10f, 0.13f, 0.20f)
        builder.addChar(' ', 0f, 0f, 0f, 0f)
        builder.addChar('\n', 0f, 0f, 0f, 0f)
        builder.addChar('!', 0.20f, 0.50f, 0.22f, 0.60f)
        val fragments = builder.finish()
        assertEquals(2, fragments.size)
        assertEquals("Hi", fragments[0].text)
        assertEquals(0.10f, fragments[0].rect.x0, 1e-4f)
        assertEquals(0.10f, fragments[0].rect.y0, 1e-4f)
        assertEquals(0.13f, fragments[0].rect.x1, 1e-4f)
        assertEquals(0.20f, fragments[0].rect.y1, 1e-4f)
        assertEquals("!", fragments[1].text)
        assertEquals(0.50f, fragments[1].rect.y0, 1e-4f)
    }

    @Test
    fun fragmentBuilderRespectsFragmentAndCharLimits() {
        val limitedFragments = PdfiumFragmentBuilder(2, 1000) { x, y -> NormPoint(x, y) }
        for (i in 0 until 10) {
            limitedFragments.addChar('a', 0.1f, 0.1f, 0.2f, 0.2f)
            limitedFragments.addChar(' ', 0f, 0f, 0f, 0f)
        }
        val two = limitedFragments.finish()
        assertEquals(2, two.size)

        val limitedChars = PdfiumFragmentBuilder(100, 5) { x, y -> NormPoint(x, y) }
        for (word in listOf("abc", "def", "g", "hijk", "zz")) {
            for (ch in word) limitedChars.addChar(ch, 0.1f, 0.1f, 0.2f, 0.2f)
            limitedChars.addChar(' ', 0f, 0f, 0f, 0f)
        }
        val fragments = limitedChars.finish()
        assertTrue(fragments.sumOf { it.text.length } <= 5)
        assertEquals("abc", fragments[0].text)
    }

    @Test
    fun fragmentBuilderSkipsWhitespaceOnlyAndBadBoxes() {
        val empty = PdfiumFragmentBuilder(10, 100) { x, y -> NormPoint(x, y) }
        empty.addChar(' ', 0f, 0f, 0f, 0f)
        empty.addChar('\n', 0f, 0f, 0f, 0f)
        assertTrue(empty.finish().isEmpty())

        val bad = PdfiumFragmentBuilder(10, 100) { _, _ -> null }
        bad.addChar('x', 0.1f, 0.1f, 0.2f, 0.2f)
        assertTrue(bad.finish().isEmpty())

        val nonFinite = PdfiumFragmentBuilder(10, 100) { x, y -> NormPoint(x, y) }
        nonFinite.addChar('x', Float.NaN, 0.1f, 0.2f, 0.2f)
        assertTrue(nonFinite.finish().isEmpty())
    }

    @Test
    fun fragmentBuilderNormalizesNestedMappedBoxes() {
        // Simulates a 90-degree rotated mapping: (x,y) -> (1-y, x).
        val builder = PdfiumFragmentBuilder(10, 100) { x, y -> NormPoint(1f - y, x) }
        builder.addChar('A', 0.1f, 0.2f, 0.3f, 0.4f)
        val fragments = builder.finish()
        assertEquals(1, fragments.size)
        assertEquals(0.6f, fragments[0].rect.x0, 1e-4f)
        assertEquals(0.1f, fragments[0].rect.y0, 1e-4f)
        assertEquals(0.8f, fragments[0].rect.x1, 1e-4f)
        assertEquals(0.3f, fragments[0].rect.y1, 1e-4f)
    }

    // ---------- outline mapping (pure) ----------

    private fun bookmark(title: String?, page: Long, children: List<PdfiumBookmarkNode> = emptyList()) =
        PdfiumBookmarkNode(title, page, children)

    @Test
    fun outlineMapperKeepsNestedTitlesAndSkipsInvalidDestinations() {
        val tree = listOf(
            bookmark("  Chapter   1 ", 0L, listOf(
                bookmark("Section 1.1", 2L),
                bookmark("No destination", -1L),
            )),
            bookmark(" ", 3L),
            bookmark("Out of range", 99L),
            bookmark("Chapter 2", 4L),
        )
        val outline = PdfiumOutlineMapper.fromNodes(tree, pageCount = 5)
        assertEquals(3, outline.size)
        assertEquals("Chapter 1", outline[0].title)
        assertEquals(0, outline[0].pageIndex)
        assertEquals(1, outline[0].children.size)
        assertEquals("Section 1.1", outline[0].children[0].title)
        assertEquals(2, outline[0].children[0].pageIndex)
        assertEquals("(Untitled)", outline[1].title)
        assertEquals(3, outline[1].pageIndex)
        assertEquals("Chapter 2", outline[2].title)
        assertEquals(4, outline[2].pageIndex)
        assertTrue(PdfiumOutlineMapper.fromNodes(tree, pageCount = 0).isEmpty())
    }

    @Test
    fun outlineMapperEnforcesEntryAndDepthLimits() {
        val many = (0 until 600).map { bookmark("Entry $it", (it % 10).toLong()) }
        val capped = PdfiumOutlineMapper.fromNodes(many, pageCount = 10)
        assertEquals(PdfOutline.MAX_ENTRIES, capped.size)

        var node = bookmark("Leaf", 0L)
        for (i in 0 until 12) node = bookmark("Level $i", 0L, listOf(node))
        val deep = PdfiumOutlineMapper.fromNodes(listOf(node), pageCount = 3)
        var depth = 0
        var current: List<PdfOutlineEntry> = deep
        while (current.isNotEmpty()) {
            depth++
            current = current[0].children
        }
        assertEquals(PdfOutline.MAX_DEPTH, depth)
    }

    @Test
    fun outlineMapperHandlesCyclicChildrenWithinDepthLimit() {
        val children = ArrayList<PdfiumBookmarkNode>()
        val root = bookmark("Cycle", 0L, children)
        children.add(root)
        val outline = PdfiumOutlineMapper.fromNodes(listOf(root), pageCount = 2)
        assertEquals(1, outline.size)
        var depth = 0
        var current: PdfOutlineEntry? = outline[0]
        while (current != null) {
            depth++
            current = current.children.firstOrNull()
        }
        assertTrue(depth in 1..PdfOutline.MAX_DEPTH)
    }

    // ---------- degradation (no native library required) ----------

    @Test
    fun openDegradesToNullForMissingOrEmptyFiles() {
        val dir = File(System.getProperty("java.io.tmpdir"), "pdfium-open-${System.nanoTime()}")
        dir.mkdirs()
        try {
            assertNull(PdfiumEngine.open(File(dir, "missing.pdf")))
            val empty = File(dir, "empty.pdf").apply { writeBytes(ByteArray(0)) }
            assertNull(PdfiumEngine.open(empty))
        } finally {
            PdfBoxMemory.deleteRecursively(dir)
        }
    }

    @Test
    fun openDegradesToNullForGarbageWithoutCrashing() {
        val dir = File(System.getProperty("java.io.tmpdir"), "pdfium-garbage-${System.nanoTime()}")
        dir.mkdirs()
        try {
            val garbage = File(dir, "garbage.pdf").apply { writeText("not a pdf") }
            assertNull(PdfiumEngine.open(garbage))
        } finally {
            PdfBoxMemory.deleteRecursively(dir)
        }
    }
}

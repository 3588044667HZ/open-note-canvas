package data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import kotlin.math.max
import kotlin.math.min

/** Displayed page size in PDF points (crop box, swapped for 90/270 rotation). */
data class PdfPageGeometry(val widthPt: Float, val heightPt: Float) {
    val aspect: Float get() = if (heightPt > 0f) widthPt / heightPt else 0.7071f
}

/**
 * PDFBox 3 based text layer. Extracts per-page text fragments with normalized page
 * coordinates (origin top-left, y down) that match the rendered page image:
 * - crop box is used as the page frame
 * - TextPosition xDir/yDir are top-left based, but NOT rotation-adjusted in PDFBox 3,
 *   so the page /Rotate is applied explicitly when normalizing
 * - fragments are cached lazily per page
 */
class PdfTextLayer internal constructor(private val pdf: PdfDocument) {
    private val mutex = Mutex()
    private val geometries = mutableMapOf<Int, PdfPageGeometry>()
    private val cache = mutableMapOf<Int, List<TextFragment>>()

    /** Precomputes the display geometry for every page (cheap, no text parsing). */
    suspend fun prepare() {
        val sizes = pdf.withDocument { doc ->
            (0 until doc.numberOfPages).associateWith { idx ->
                pageGeometryOf(doc.getPage(idx))
            }
        }
        mutex.withLock { geometries.putAll(sizes) }
    }

    /** Geometry prepared by [prepare]; safe to read from the UI thread after preparation. */
    fun geometryFor(pageIndex: Int): PdfPageGeometry? = geometries[pageIndex]

    /** Lazily extracts and caches the text fragments of one page. Throws on extraction failure. */
    suspend fun fragments(pageIndex: Int): List<TextFragment> {
        mutex.withLock { cache[pageIndex] }?.let { return it }
        val extracted = pdf.withDocument { doc ->
            extractPage(doc, pageIndex)
        }
        mutex.withLock { cache[pageIndex] = extracted }
        return extracted
    }

    companion object {
        fun pageGeometryOf(page: PDPage): PdfPageGeometry {
            val box = page.cropBox ?: page.mediaBox
            val rotation = normalizeRotation(page.rotation)
            val w = box.width.toFloat().coerceAtLeast(1f)
            val h = box.height.toFloat().coerceAtLeast(1f)
            return if (rotation == 90 || rotation == 270) {
                PdfPageGeometry(h, w)
            } else {
                PdfPageGeometry(w, h)
            }
        }

        private fun normalizeRotation(rotation: Int): Int = ((rotation % 360) + 360) % 360

        private data class Glyph(
            val text: String,
            val x0: Float,
            val y0: Float,
            val x1: Float,
            val y1: Float,
            val baselineY: Float,
            val fontSize: Float,
        )

        private class GlyphCollector : PDFTextStripper() {
            val glyphs = mutableListOf<Glyph>()

            override fun writeString(text: String, textPositions: List<TextPosition>) {
                for (tp in textPositions) {
                    val unicode = tp.unicode ?: continue
                    if (unicode.isBlank()) continue
                    val fs = if (tp.fontSizeInPt > 0.1f) tp.fontSizeInPt else tp.heightDir.coerceAtLeast(1f)
                    val x0 = tp.xDirAdj
                    val x1 = x0 + max(tp.widthDirAdj, 0.2f)
                    val baseline = tp.yDirAdj
                    val ascent = max(tp.heightDir, fs * 0.85f)
                    val descent = fs * 0.25f
                    if (!x0.isFinite() || !x1.isFinite() || !baseline.isFinite() || !ascent.isFinite()) continue
                    glyphs.add(
                        Glyph(
                            text = unicode,
                            x0 = x0,
                            y0 = baseline - ascent,
                            x1 = x1,
                            y1 = baseline + descent,
                            baselineY = baseline,
                            fontSize = fs,
                        ),
                    )
                }
            }
        }

        internal fun extractPage(doc: PDDocument, pageIndex: Int): List<TextFragment> {
            val page = doc.getPage(pageIndex)
            val box = page.cropBox ?: page.mediaBox
            val pageWidthPt = box.width.toFloat().coerceAtLeast(1f)
            val pageHeightPt = box.height.toFloat().coerceAtLeast(1f)
            val rotation = normalizeRotation(page.rotation)

            val collector = GlyphCollector()
            collector.startPage = pageIndex + 1
            collector.endPage = pageIndex + 1
            collector.sortByPosition = true
            collector.getText(doc)

            val glyphs = collector.glyphs
            if (glyphs.isEmpty()) return emptyList()

            // Cluster glyphs into lines by baseline.
            val sorted = glyphs.sortedWith(compareBy({ it.baselineY }, { it.x0 }))
            data class Line(val baseline: Float, val fontSize: Float, val glyphs: MutableList<Glyph>)
            val lines = mutableListOf<Line>()
            for (g in sorted) {
                val line = lines.lastOrNull()
                val tolerance = max(1.0f, 0.45f * max(g.fontSize, line?.fontSize ?: 0f))
                if (line != null && kotlin.math.abs(g.baselineY - line.baseline) <= tolerance) {
                    line.glyphs.add(g)
                } else {
                    lines.add(Line(g.baselineY, g.fontSize, mutableListOf(g)))
                }
            }

            val out = mutableListOf<TextFragment>()
            for (line in lines) {
                val lineGlyphs = line.glyphs.sortedBy { it.x0 }
                var run = mutableListOf<Glyph>()
                var lastX1 = Float.NaN
                fun flush() {
                    if (run.isEmpty()) return
                    val text = run.joinToString("") { it.text }.trim()
                    if (text.isNotEmpty()) {
                        val ux0 = run.minOf { it.x0 }
                        val uy0 = run.minOf { it.y0 }
                        val ux1 = run.maxOf { it.x1 }
                        val uy1 = run.maxOf { it.y1 }
                        val rect = transformRect(ux0, uy0, ux1, uy1, pageWidthPt, pageHeightPt, rotation)
                        if (rect != null) out.add(TextFragment(text, rect.x0, rect.y0, rect.x1, rect.y1))
                    }
                    run = mutableListOf()
                }
                for (g in lineGlyphs) {
                    val spaceThreshold = max(0.5f, 0.16f * g.fontSize)
                    if (run.isNotEmpty() && g.x0 - lastX1 > spaceThreshold) flush()
                    run.add(g)
                    lastX1 = max(if (lastX1.isNaN()) g.x1 else lastX1, g.x1)
                }
                flush()
            }
            return out.sortedWith(compareBy({ it.y0 }, { it.x0 }))
        }

        private fun transformPoint(
            x: Float,
            y: Float,
            pageWidthPt: Float,
            pageHeightPt: Float,
            rotation: Int,
        ): Pair<Float, Float> {
            val nx = (x / pageWidthPt).coerceIn(0f, 1f)
            val ny = (y / pageHeightPt).coerceIn(0f, 1f)
            return when (rotation) {
                90 -> (1f - ny) to nx
                180 -> (1f - nx) to (1f - ny)
                270 -> ny to (1f - nx)
                else -> nx to ny
            }
        }

        private fun transformRect(
            x0: Float,
            y0: Float,
            x1: Float,
            y1: Float,
            pageWidthPt: Float,
            pageHeightPt: Float,
            rotation: Int,
        ): PdfRect? {
            val (ax, ay) = transformPoint(x0, y0, pageWidthPt, pageHeightPt, rotation)
            val (bx, by) = transformPoint(x1, y1, pageWidthPt, pageHeightPt, rotation)
            val rect = normalizedRect(ax, ay, bx, by)
            if (rect.width <= 1e-4f || rect.height <= 1e-4f) return null
            return rect
        }
    }
}

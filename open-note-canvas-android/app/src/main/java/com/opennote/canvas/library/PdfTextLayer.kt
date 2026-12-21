package com.opennote.canvas.library

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** Initializes PDFBox-Android resources once (fonts/cmaps/glyph lists live in the AAR assets). */
object PdfBoxResources {
    @Volatile
    private var initialized = false
    private val lock = Any()

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            PDFBoxResourceLoader.init(context.applicationContext)
            initialized = true
        }
    }
}

/** Extracted text layer of one page: displayed page size (points) and normalized fragments. */
data class PdfPageText(
    val pageIndex: Int,
    val displayWidthPt: Float,
    val displayHeightPt: Float,
    val rotation: Int,
    val fragments: List<TextFragment>,
)

/**
 * Text layer backed by PdfBox-Android 2.0.27.0 (text coordinates only; rendering stays with
 * android.graphics.pdf.PdfRenderer). Pages are extracted lazily and cached. All calls are
 * synchronized because a PDDocument is not thread-safe.
 */
class PdfTextLayer private constructor(
    private val document: PDDocument,
) {
    private val lock = Any()
    private val cache = HashMap<Int, PdfPageText>()
    private var closed = false

    /** Returns cached text fragments for [index]; null when the page is invalid/unreadable. */
    fun page(index: Int): PdfPageText? = synchronized(lock) {
        if (closed) return null
        cache[index]?.let { return it }
        val pageCount = runCatching { document.numberOfPages }.getOrDefault(0)
        if (index < 0 || index >= pageCount) return null
        val extracted = runCatching { extractPage(document, index) }.getOrNull()
        if (extracted != null) {
            cache[index] = extracted
            return extracted
        }
        return null
    }

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            cache.clear()
            runCatching { document.close() }
        }
    }

    companion object {
        /** Opens [file] for text extraction; returns null (degraded mode) on unsupported/failed PDFs. */
        fun open(context: Context, file: File): PdfTextLayer? {
            val document = try {
                PdfBoxResources.ensureInitialized(context)
                PDDocument.load(file)
            } catch (_: Throwable) {
                return null
            }
            return PdfTextLayer(document)
        }

        internal fun extractPage(document: PDDocument, pageIndex: Int): PdfPageText? {
            if (pageIndex < 0 || pageIndex >= document.numberOfPages) return null
            val page = document.getPage(pageIndex)
            val crop = page.cropBox
            val cropW = crop.width
            val cropH = crop.height
            if (cropW <= 0f || cropH <= 0f) return null
            val rotation = PdfPageGeometry.normalizeRotation(page.rotation)
            val (displayW, displayH) = PdfPageGeometry.displaySize(cropW, cropH, rotation)

            val stripper = FragmentStripper(cropW, cropH, rotation)
            stripper.sortByPosition = true
            stripper.startPage = pageIndex + 1
            stripper.endPage = pageIndex + 1
            stripper.getText(document)

            return PdfPageText(
                pageIndex = pageIndex,
                displayWidthPt = displayW,
                displayHeightPt = displayH,
                rotation = rotation,
                fragments = stripper.fragments,
            )
        }
    }
}

/**
 * Collects one fragment per word chunk. TextPosition.getXDirAdj()/getYDirAdj() are in unrotated
 * crop-local points with top-left origin (y down); the glyph top is yDirAdj - heightDir (yDirAdj
 * is the baseline). PdfPageGeometry then applies the page /Rotate to match the PdfRenderer bitmap.
 */
private class FragmentStripper(
    private val cropWidthPt: Float,
    private val cropHeightPt: Float,
    private val pageRotation: Int,
) : PDFTextStripper() {
    val fragments = ArrayList<TextFragment>()

    override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty() || textPositions.isNullOrEmpty()) return

        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var any = false
        for (tp in textPositions) {
            val x = tp.xDirAdj
            val baseline = tp.yDirAdj
            val h = tp.heightDir
            val w = tp.widthDirAdj
            if (!x.isFinite() || !baseline.isFinite()) continue
            // PDFBox's heightDir is roughly half an em; approximate the visual glyph box around
            // the baseline so selection/highlight boxes cover the rendered text.
            val fontPt = tp.fontSizeInPt.toFloat()
            val em = when {
                fontPt.isFinite() && fontPt > 0f -> fontPt
                h.isFinite() && h > 0f -> h * 2f
                else -> 0f
            }
            if (em <= 0f) continue
            val width = if (w.isFinite() && w > 0f) w else em * 0.5f
            val left = min(x, x + width)
            val right = max(x, x + width)
            val top = baseline - em * 1.05f
            val bottom = baseline + em * 0.25f
            minX = min(minX, left)
            maxX = max(maxX, right)
            minY = min(minY, top)
            maxY = max(maxY, bottom)
            any = true
        }
        if (!any) return

        val rect = PdfPageGeometry.mapRectToNormalized(
            minX,
            minY,
            maxX,
            maxY,
            cropWidthPt,
            cropHeightPt,
            pageRotation,
        ) ?: return
        val clean = raw.replace(Regex("\\s+"), " ").trim()
        if (clean.isNotEmpty()) fragments.add(TextFragment(clean, rect))
    }
}

package com.opennote.canvas.library

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure rules for "Open PDF as canvas note" (Android PdfRenderer import):
 * notebook naming/dedupe, 100-page cap, page titles, increasing order keys, render sizing and
 * result messages. Kept free of Android APIs so it can be unit tested on the JVM.
 */
object PdfNotebookImport {
    const val MAX_IMPORT_PAGES = 100
    const val SECTION_TITLE = "PDF"
    const val FALLBACK_TITLE = "Imported PDF"
    const val RENDER_TARGET_WIDTH = 1190
    const val MAX_RENDER_PIXELS = 8_000_000L
    const val MAX_RENDER_LONG_SIDE = 6000
    const val FALLBACK_PAGE_HEIGHT = 1684

    fun isPdfFile(name: String, ext: String, previewKind: String = ""): Boolean {
        if (previewKind.equals("pdf", ignoreCase = true)) return true
        if (ext.trim().trimStart('.').equals("pdf", ignoreCase = true)) return true
        return name.trim().endsWith(".pdf", ignoreCase = true)
    }

    /** Strips a trailing `.pdf` (case-insensitive) and trims; blank falls back to "Imported PDF". */
    fun baseTitleFromPdfName(fileName: String): String {
        val trimmed = fileName.trim()
        val withoutExt = if (trimmed.length >= 4 && trimmed.endsWith(".pdf", ignoreCase = true)) {
            trimmed.dropLast(4)
        } else {
            trimmed
        }
        return withoutExt.trim().ifBlank { FALLBACK_TITLE }
    }

    /** Appends " (2)", " (3)"… when a notebook with the same title already exists. */
    fun notebookTitle(fileName: String, existingTitles: Set<String>): String {
        val base = baseTitleFromPdfName(fileName)
        if (base !in existingTitles) return base
        var n = 2
        while ("$base ($n)" in existingTitles) n++
        return "$base ($n)"
    }

    /** Number of pages that will be imported: 0 for invalid/empty docs, otherwise capped at 100. */
    fun importPageCount(totalPages: Int): Int =
        if (totalPages <= 0) 0 else minOf(totalPages, MAX_IMPORT_PAGES)

    fun isTruncated(totalPages: Int): Boolean = totalPages > MAX_IMPORT_PAGES

    fun pageTitle(pageNumber: Int): String = "Page $pageNumber"

    /** Lexicographically increasing, zero-padded key shared by all pages of one import batch. */
    fun orderKeyFor(nowMillis: Long, sequence: Long, pageIndex: Int): String =
        nowMillis.toString().padStart(13, '0') + "-" +
            sequence.toString().padStart(4, '0') + "-" +
            (pageIndex + 1).toString().padStart(4, '0')

    /**
     * Bitmap size for a page rendered at [targetWidth] px wide, clamped to [maxLongSide] on the
     * longest side and [maxPixels] total pixels.
     */
    fun renderDimensions(
        srcWidth: Int,
        srcHeight: Int,
        targetWidth: Int = RENDER_TARGET_WIDTH,
        maxPixels: Long = MAX_RENDER_PIXELS,
        maxLongSide: Int = MAX_RENDER_LONG_SIDE,
    ): Pair<Int, Int> {
        val tw = targetWidth.coerceAtLeast(1)
        if (srcWidth <= 0 || srcHeight <= 0) return tw to FALLBACK_PAGE_HEIGHT
        var w = tw.toDouble()
        var h = (tw.toDouble() * srcHeight.toDouble() / srcWidth.toDouble()).coerceAtLeast(1.0)
        val longSide = maxOf(w, h)
        if (longSide > maxLongSide) {
            val k = maxLongSide.toDouble() / longSide
            w *= k
            h *= k
        }
        val pixels = w * h
        if (pixels > maxPixels.toDouble()) {
            val k = sqrt(maxPixels.toDouble() / pixels)
            w *= k
            h *= k
        }
        return w.roundToInt().coerceAtLeast(1) to h.roundToInt().coerceAtLeast(1)
    }

    fun resultMessage(importedPages: Int, totalPages: Int): String = when {
        importedPages <= 0 -> "Imported 0 pages as notebook"
        isTruncated(totalPages) -> "Imported first $importedPages of $totalPages pages as notebook"
        importedPages == 1 -> "Imported 1 page as notebook"
        else -> "Imported $importedPages pages as notebook"
    }
}

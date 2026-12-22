package com.opennote.canvas.library

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One rendered page: bitmap plus displayed page size in PDF points. */
data class PdfRenderedPage(
    val bitmap: Bitmap,
    val widthPt: Float,
    val heightPt: Float,
)

/**
 * PDF rendering session owning PdfRenderer + ParcelFileDescriptor + temp file.
 * Rendering is fit-to-viewport with pixel/side caps to avoid OOM; close() releases everything
 * and deletes the temporary file. All calls are serialized through one lock.
 */
class PdfSession private constructor(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    private val file: File,
    private val deleteOnClose: Boolean,
) {
    private val lock = Any()
    private var closed = false

    /** Temporary downloaded PDF owned by this session (read-only source for annotated export). */
    val sourceFile: File
        get() = file

    val pageCount: Int
        get() = synchronized(lock) { if (closed) 0 else runCatching { renderer.pageCount }.getOrDefault(0) }

    /** Page size in points at 72dpi (displayed orientation, after /Rotate). */
    fun pageSize(index: Int): Pair<Float, Float>? = synchronized(lock) {
        if (closed) return null
        val safe = index.coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
        val page = renderer.openPage(safe)
        try {
            page.width.coerceAtLeast(1).toFloat() to page.height.coerceAtLeast(1).toFloat()
        } finally {
            runCatching { page.close() }
        }
    }

    /** Renders [index] so the whole page fits into [availWidthPx] x [availHeightPx]. */
    fun renderPageFit(index: Int, availWidthPx: Int, availHeightPx: Int): PdfRenderedPage = synchronized(lock) {
        renderLocked(index, availWidthPx, availHeightPx, MAX_PIXELS_FIT, MAX_SIDE_FIT)
    }

    /**
     * Renders [index] for the current [zoom] (> 1): the fit viewport is scaled by [zoom] before
     * rendering so the zoomed page stays sharp, still capped by [MAX_SIDE_ZOOM] / [MAX_PIXELS_ZOOM].
     */
    fun renderPageForZoom(
        index: Int,
        availWidthPx: Int,
        availHeightPx: Int,
        zoom: Float,
    ): PdfRenderedPage = synchronized(lock) {
        val z = if (zoom.isFinite()) zoom.coerceIn(1f, 4f) else 1f
        val w = if (availWidthPx > 0) (availWidthPx * z).roundToInt().coerceAtLeast(1) else 0
        val h = if (availHeightPx > 0) (availHeightPx * z).roundToInt().coerceAtLeast(1) else 0
        renderLocked(index, w, h, MAX_PIXELS_ZOOM, MAX_SIDE_ZOOM)
    }

    /** Renders a small thumbnail bitmap for [index] (lazy navigation panel; capped size/pixels). */
    fun renderThumbnail(
        index: Int,
        targetWidthPx: Int = THUMB_WIDTH_PX,
        targetHeightPx: Int = THUMB_HEIGHT_PX,
    ): Bitmap = synchronized(lock) {
        val w = targetWidthPx.coerceIn(48, 320)
        val h = targetHeightPx.coerceIn(48, 480)
        renderLocked(index, w, h, MAX_PIXELS_THUMB, MAX_SIDE_THUMB).bitmap
    }

    private fun renderLocked(
        index: Int,
        availWidthPx: Int,
        availHeightPx: Int,
        maxPixels: Float,
        maxSide: Float,
    ): PdfRenderedPage {
        if (closed) throw IllegalStateException("PDF is closed")
        val safeIndex = index.coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
        val page = renderer.openPage(safeIndex)
        return try {
            val pw = page.width.coerceAtLeast(1)
            val ph = page.height.coerceAtLeast(1)
            var scale = when {
                availWidthPx > 0 && availHeightPx > 0 ->
                    min(availWidthPx.toFloat() / pw.toFloat(), availHeightPx.toFloat() / ph.toFloat())
                availWidthPx > 0 -> availWidthPx.toFloat() / pw.toFloat()
                availHeightPx > 0 -> availHeightPx.toFloat() / ph.toFloat()
                else -> 1200f / pw.toFloat()
            }
            if (!scale.isFinite() || scale <= 0f) scale = 1f
            val pixels = pw.toFloat() * scale * ph.toFloat() * scale
            if (pixels > maxPixels) scale *= sqrt(maxPixels / pixels)
            if (pw * scale > maxSide) scale = maxSide / pw
            if (ph * scale > maxSide) scale = maxSide / ph
            val w = (pw * scale).roundToInt().coerceAtLeast(1)
            val h = (ph * scale).roundToInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            PdfRenderedPage(bmp, pw.toFloat(), ph.toFloat())
        } finally {
            runCatching { page.close() }
        }
    }

    fun renderPage(index: Int, targetWidthPx: Int): Bitmap =
        renderPageFit(index, targetWidthPx, 0).bitmap

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            runCatching { renderer.close() }
            runCatching { pfd.close() }
            if (deleteOnClose) runCatching { file.delete() }
        }
    }

    companion object {
        const val THUMB_WIDTH_PX = 132
        const val THUMB_HEIGHT_PX = 180
        private const val MAX_PIXELS_FIT = 4_000_000f
        private const val MAX_SIDE_FIT = 2400f
        private const val MAX_PIXELS_ZOOM = 8_000_000f
        private const val MAX_SIDE_ZOOM = 3200f
        private const val MAX_PIXELS_THUMB = 300_000f
        private const val MAX_SIDE_THUMB = 512f

        fun open(file: File, deleteOnClose: Boolean = true): PdfSession {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            try {
                val renderer = PdfRenderer(pfd)
                return PdfSession(pfd, renderer, file, deleteOnClose)
            } catch (e: Exception) {
                runCatching { pfd.close() }
                throw e
            }
        }
    }
}

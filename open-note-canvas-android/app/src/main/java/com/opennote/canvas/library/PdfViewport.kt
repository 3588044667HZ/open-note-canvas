package com.opennote.canvas.library

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Screen-space rectangle (pixels, origin top-left of the viewport). */
data class ViewportRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

/**
 * Pure zoom / pan / viewport<->page-coordinate model for the PDF reader.
 * Page coordinates are the same normalized 0..1 top-left space used by annotations.
 */
object PdfZoom {
    const val MIN = 1f
    const val MAX = 4f
    const val STEP = 1.25f

    fun clamp(zoom: Float): Float = if (!zoom.isFinite()) MIN else zoom.coerceIn(MIN, MAX)

    fun zoomIn(zoom: Float): Float = clamp(clamp(zoom) * STEP)

    fun zoomOut(zoom: Float): Float = clamp(clamp(zoom) / STEP)

    fun percent(zoom: Float): Int = (clamp(zoom) * 100f).roundToInt()
}

object PdfViewport {
    /** Fit-to-viewport scale for a page of [pageWidthPt] x [pageHeightPt] in points. */
    fun fitScale(viewportW: Float, viewportH: Float, pageWidthPt: Float, pageHeightPt: Float): Float {
        if (!viewportW.isFinite() || !viewportH.isFinite() || !pageWidthPt.isFinite() || !pageHeightPt.isFinite()) return 0f
        if (viewportW <= 0f || viewportH <= 0f || pageWidthPt <= 0f || pageHeightPt <= 0f) return 0f
        return min(viewportW / pageWidthPt, viewportH / pageHeightPt)
    }

    /** Displayed page rectangle: fitSize * zoom, centered in the viewport and offset by pan. */
    fun displayRect(
        viewportW: Float,
        viewportH: Float,
        pageWidthPt: Float,
        pageHeightPt: Float,
        zoom: Float,
        panX: Float,
        panY: Float,
    ): ViewportRect {
        val scale = fitScale(viewportW, viewportH, pageWidthPt, pageHeightPt)
        if (scale <= 0f) return ViewportRect(0f, 0f, 0f, 0f)
        val z = PdfZoom.clamp(zoom)
        val w = pageWidthPt * scale * z
        val h = pageHeightPt * scale * z
        val px = if (panX.isFinite()) panX else 0f
        val py = if (panY.isFinite()) panY else 0f
        return ViewportRect(
            x = (viewportW - w) * 0.5f + px,
            y = (viewportH - h) * 0.5f + py,
            width = w,
            height = h,
        )
    }

    /**
     * Clamps pan so the zoomed page cannot be dragged too far: at zoom <= 1 pan is forced to 0,
     * otherwise each axis is limited to half the overflow of the zoomed page past the viewport.
     */
    fun clampPan(
        panX: Float,
        panY: Float,
        viewportW: Float,
        viewportH: Float,
        pageWidthPt: Float,
        pageHeightPt: Float,
        zoom: Float,
    ): NormPoint {
        val z = PdfZoom.clamp(zoom)
        val scale = fitScale(viewportW, viewportH, pageWidthPt, pageHeightPt)
        if (z <= PdfZoom.MIN || scale <= 0f) return NormPoint(0f, 0f)
        val maxX = max(0f, (pageWidthPt * scale * z - viewportW) * 0.5f)
        val maxY = max(0f, (pageHeightPt * scale * z - viewportH) * 0.5f)
        val x = if (panX.isFinite()) panX.coerceIn(-maxX, maxX) else 0f
        val y = if (panY.isFinite()) panY.coerceIn(-maxY, maxY) else 0f
        return NormPoint(x, y)
    }

    /** Maps a viewport pixel point to normalized page coordinates (clamped to 0..1). */
    fun viewportToNorm(
        px: Float,
        py: Float,
        viewportW: Float,
        viewportH: Float,
        pageWidthPt: Float,
        pageHeightPt: Float,
        zoom: Float,
        panX: Float,
        panY: Float,
    ): NormPoint {
        val rect = displayRect(viewportW, viewportH, pageWidthPt, pageHeightPt, zoom, panX, panY)
        if (rect.width <= 0f || rect.height <= 0f) return NormPoint(0f, 0f)
        val nx = (px - rect.x) / rect.width
        val ny = (py - rect.y) / rect.height
        return NormPoint(PdfAnnotationGeometry.clamp01(nx), PdfAnnotationGeometry.clamp01(ny))
    }

    /** Inverse of [viewportToNorm]: normalized page point -> viewport pixel point. */
    fun normToViewport(
        norm: NormPoint,
        viewportW: Float,
        viewportH: Float,
        pageWidthPt: Float,
        pageHeightPt: Float,
        zoom: Float,
        panX: Float,
        panY: Float,
    ): NormPoint {
        val rect = displayRect(viewportW, viewportH, pageWidthPt, pageHeightPt, zoom, panX, panY)
        val nx = PdfAnnotationGeometry.clamp01(norm.x)
        val ny = PdfAnnotationGeometry.clamp01(norm.y)
        return NormPoint(rect.x + nx * rect.width, rect.y + ny * rect.height)
    }
}

package com.opennote.canvas.library

/** Viewport + zoom/pan snapshot used by [PdfFullscreen.reflowViewport]. */
data class PdfViewportState(
    val widthPx: Int,
    val heightPx: Int,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
)

/**
 * Pure, unit-testable rules for the PDF reader fullscreen mode.
 *
 * Fullscreen is session-only UI state: it hides Reader Chrome and system bars but never changes
 * pageIndex, zoom, tool, color, annotations, history or caches. The page area may change size
 * when Chrome/bars are hidden or restored; [reflowViewport] mirrors [PdfReaderState.setViewport]
 * (store the new viewport size, re-clamp pan via [PdfViewport.clampPan] for the current zoom,
 * then let PdfReaderState re-render the current page at that zoom).
 */
object PdfFullscreen {
    /** Reader top bar (title/tool rows/palette/panel buttons/notices) is shown only outside fullscreen. */
    fun topBarVisible(fullscreen: Boolean): Boolean = !fullscreen

    /** Bottom tool hint line is shown only outside fullscreen. */
    fun hintVisible(fullscreen: Boolean): Boolean = !fullscreen

    /** Reader panel (Annotations/Pages/Outline) keeps its open state but is hidden in fullscreen. */
    fun panelVisible(fullscreen: Boolean, panelOpen: Boolean): Boolean = !fullscreen && panelOpen

    /** Minimal floating controls (Exit fullscreen, Prev, page n/N, Next) are shown in fullscreen. */
    fun floatingControlsVisible(fullscreen: Boolean): Boolean = fullscreen

    /** System status + navigation bars are hidden only while fullscreen. */
    fun systemBarsHidden(fullscreen: Boolean): Boolean = fullscreen

    /**
     * Effective page-layer tool: fullscreen hides annotation tools, so touches only pan a zoomed
     * page and never create/modify annotations by accident.
     */
    fun gestureTool(tool: PdfReaderTool, fullscreen: Boolean): PdfReaderTool =
        if (fullscreen) PdfReaderTool.PAN else tool

    /** Whether page gestures may create/modify annotations (highlighter/pen/note/eraser). */
    fun allowsAnnotationGestures(fullscreen: Boolean): Boolean = !fullscreen

    /** Clamps a page-area size to at least 1x1 pixels. */
    fun viewportSize(widthPx: Int, heightPx: Int): Pair<Int, Int> =
        widthPx.coerceAtLeast(1) to heightPx.coerceAtLeast(1)

    /**
     * Recomputes viewport + pan when the available page area changes (entering/exiting fullscreen,
     * rotation, bars showing/hiding). zoom is kept unchanged; pan is re-clamped for the new area.
     */
    fun reflowViewport(
        state: PdfViewportState,
        newWidthPx: Int,
        newHeightPx: Int,
        pageWidthPt: Float,
        pageHeightPt: Float,
    ): PdfViewportState {
        val (w, h) = viewportSize(newWidthPx, newHeightPx)
        val clamped = PdfViewport.clampPan(
            state.panX,
            state.panY,
            w.toFloat(),
            h.toFloat(),
            pageWidthPt,
            pageHeightPt,
            state.zoom,
        )
        return state.copy(widthPx = w, heightPx = h, panX = clamped.x, panY = clamped.y)
    }
}

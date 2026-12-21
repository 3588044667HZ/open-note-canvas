package com.opennote.canvas.library

/**
 * Pure, unit-testable rules for the Cloud Library non-PDF preview fullscreen mode
 * (TXT / Markdown / Word .docx / PowerPoint .pptx).
 *
 * Fullscreen is session-only UI state: it hides the regular preview top bar and the system bars,
 * but keeps the existing preview content instance (text/list scroll state, Word/PPTX downloaded
 * temp file, WebView, rendering phase and error/retry state) untouched.
 */
object PreviewFullscreen {
    /** What the system Back action does for a non-PDF preview. */
    enum class BackAction { EXIT_FULLSCREEN, CLOSE_PREVIEW }

    /** Regular preview top bar (Close/name/Fullscreen/Download) is shown only outside fullscreen. */
    fun topBarVisible(fullscreen: Boolean): Boolean = !fullscreen

    /** The Fullscreen toggle is available in the regular top bar only outside fullscreen. */
    fun fullscreenToggleVisible(fullscreen: Boolean): Boolean = !fullscreen

    /** Minimal floating controls are shown only in fullscreen. */
    fun floatingControlsVisible(fullscreen: Boolean): Boolean = fullscreen

    /** Exit fullscreen stays visible/clickable while fullscreen (even loading/error/unsupported). */
    fun exitControlVisible(fullscreen: Boolean): Boolean = fullscreen

    /** System status + navigation bars are hidden only while fullscreen. */
    fun systemBarsHidden(fullscreen: Boolean): Boolean = fullscreen

    /** Content keeps status/navigation bar padding only outside fullscreen (edge-to-edge when fullscreen). */
    fun contentHasSystemBarPadding(fullscreen: Boolean): Boolean = !fullscreen

    /** Back exits fullscreen first; only a non-fullscreen preview closes on Back. */
    fun backAction(fullscreen: Boolean): BackAction =
        if (fullscreen) BackAction.EXIT_FULLSCREEN else BackAction.CLOSE_PREVIEW

    /** The preview Dialog BackHandler is enabled only while fullscreen. */
    fun backHandlerEnabled(fullscreen: Boolean): Boolean = fullscreen
}

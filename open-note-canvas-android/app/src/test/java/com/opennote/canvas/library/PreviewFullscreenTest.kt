package com.opennote.canvas.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewFullscreenTest {

    @Test
    fun fullscreenHidesTopBarAndShowsFloatingExit() {
        assertTrue(PreviewFullscreen.topBarVisible(false))
        assertFalse(PreviewFullscreen.topBarVisible(true))
        assertTrue(PreviewFullscreen.fullscreenToggleVisible(false))
        assertFalse(PreviewFullscreen.fullscreenToggleVisible(true))
        assertTrue(PreviewFullscreen.floatingControlsVisible(true))
        assertFalse(PreviewFullscreen.floatingControlsVisible(false))
        assertTrue(PreviewFullscreen.exitControlVisible(true))
        assertFalse(PreviewFullscreen.exitControlVisible(false))
    }

    @Test
    fun systemBarsAndContentPaddingToggleWithFullscreen() {
        assertTrue(PreviewFullscreen.systemBarsHidden(true))
        assertFalse(PreviewFullscreen.systemBarsHidden(false))
        assertTrue(PreviewFullscreen.contentHasSystemBarPadding(false))
        assertFalse(PreviewFullscreen.contentHasSystemBarPadding(true))
    }

    @Test
    fun backExitsFullscreenOnlyWhenFullscreen() {
        assertEquals(PreviewFullscreen.BackAction.EXIT_FULLSCREEN, PreviewFullscreen.backAction(true))
        assertEquals(PreviewFullscreen.BackAction.CLOSE_PREVIEW, PreviewFullscreen.backAction(false))
        assertTrue(PreviewFullscreen.backHandlerEnabled(true))
        assertFalse(PreviewFullscreen.backHandlerEnabled(false))
    }

    @Test
    fun exitFullscreenRestoresRegularPreviewChrome() {
        assertTrue(PreviewFullscreen.topBarVisible(false))
        assertTrue(PreviewFullscreen.fullscreenToggleVisible(false))
        assertTrue(PreviewFullscreen.contentHasSystemBarPadding(false))
        assertFalse(PreviewFullscreen.floatingControlsVisible(false))
        assertFalse(PreviewFullscreen.exitControlVisible(false))
        assertFalse(PreviewFullscreen.systemBarsHidden(false))
        assertFalse(PreviewFullscreen.backHandlerEnabled(false))
        assertEquals(PreviewFullscreen.BackAction.CLOSE_PREVIEW, PreviewFullscreen.backAction(false))

        // While fullscreen the minimal exit control stays available and Back only exits.
        assertTrue(PreviewFullscreen.exitControlVisible(true))
        assertFalse(PreviewFullscreen.topBarVisible(true))
        assertTrue(PreviewFullscreen.floatingControlsVisible(true))
        assertTrue(PreviewFullscreen.systemBarsHidden(true))
        assertEquals(PreviewFullscreen.BackAction.EXIT_FULLSCREEN, PreviewFullscreen.backAction(true))
    }
}

package com.opennote.canvas.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfFullscreenTest {

    @Test
    fun fullscreenChromePolicyHidesChromeAndShowsMinimalControls() {
        assertTrue(PdfFullscreen.topBarVisible(false))
        assertFalse(PdfFullscreen.topBarVisible(true))
        assertTrue(PdfFullscreen.hintVisible(false))
        assertFalse(PdfFullscreen.hintVisible(true))

        assertTrue(PdfFullscreen.panelVisible(fullscreen = false, panelOpen = true))
        assertFalse(PdfFullscreen.panelVisible(fullscreen = false, panelOpen = false))
        // Panel open state is preserved but hidden while fullscreen.
        assertFalse(PdfFullscreen.panelVisible(fullscreen = true, panelOpen = true))
        assertFalse(PdfFullscreen.panelVisible(fullscreen = true, panelOpen = false))

        assertTrue(PdfFullscreen.floatingControlsVisible(true))
        assertFalse(PdfFullscreen.floatingControlsVisible(false))
        assertTrue(PdfFullscreen.systemBarsHidden(true))
        assertFalse(PdfFullscreen.systemBarsHidden(false))
    }

    @Test
    fun fullscreenGestureToolAllowsOnlyPan() {
        assertTrue(PdfFullscreen.allowsAnnotationGestures(false))
        assertFalse(PdfFullscreen.allowsAnnotationGestures(true))
        for (tool in PdfReaderTool.entries) {
            assertEquals(tool, PdfFullscreen.gestureTool(tool, fullscreen = false))
            assertEquals(PdfReaderTool.PAN, PdfFullscreen.gestureTool(tool, fullscreen = true))
            assertFalse(PdfFullscreen.gestureTool(tool, fullscreen = true).isTextSelection)
        }
    }

    @Test
    fun enteringFullscreenKeepsStateAndReclampsPanForLargerViewport() {
        // Page 500x800pt, viewport 1080x1600, zoom 2 -> fit 2.0 -> 2000x3200, max pan (460, 800).
        val before = PdfViewportState(widthPx = 1080, heightPx = 1600, zoom = 2f, panX = 400f, panY = -700f)
        // Fullscreen viewport 1080x2200 -> fit 2.16 -> at zoom 2 2160x3456, max pan (540, 628).
        val after = PdfFullscreen.reflowViewport(before, 1080, 2200, 500f, 800f)
        assertEquals(1080, after.widthPx)
        assertEquals(2200, after.heightPx)
        assertEquals(2f, after.zoom, 0f)
        assertEquals(400f, after.panX, 1e-3f)
        assertEquals(-628f, after.panY, 1e-3f)

        // When the fullscreen page area shrinks on an axis, pan is clamped on that axis only.
        val tallerPan = PdfViewportState(widthPx = 1080, heightPx = 1600, zoom = 2f, panX = 999f, panY = -999f)
        val reflowed = PdfFullscreen.reflowViewport(tallerPan, 1080, 2200, 500f, 800f)
        assertEquals(540f, reflowed.panX, 1e-3f)
        assertEquals(-628f, reflowed.panY, 1e-3f)
    }

    @Test
    fun reflowViewportAtFitZoomResetsPanToZero() {
        val atFit = PdfViewportState(widthPx = 1080, heightPx = 1600, zoom = 1f, panX = 50f, panY = -40f)
        val after = PdfFullscreen.reflowViewport(atFit, 1080, 1900, 500f, 800f)
        assertEquals(1f, after.zoom, 0f)
        assertEquals(0f, after.panX, 0f)
        assertEquals(0f, after.panY, 0f)
        assertEquals(1900, after.heightPx)
    }

    @Test
    fun viewportSizeNeverReturnsNonPositive() {
        assertEquals(1 to 1, PdfFullscreen.viewportSize(0, -10))
        assertEquals(1, PdfFullscreen.viewportSize(-5, 200).first)
        assertEquals(1080 to 2400, PdfFullscreen.viewportSize(1080, 2400))
        val reflowed = PdfFullscreen.reflowViewport(
            PdfViewportState(1080, 1600, zoom = 1f, panX = 100f, panY = 100f),
            newWidthPx = 0,
            newHeightPx = 0,
            pageWidthPt = 500f,
            pageHeightPt = 800f,
        )
        assertEquals(1, reflowed.widthPx)
        assertEquals(1, reflowed.heightPx)
        assertEquals(0f, reflowed.panX, 0f)
        assertEquals(0f, reflowed.panY, 0f)
    }

    @Test
    fun fullscreenReflowKeepsNormalizedAnnotationCoordinatesStable() {
        val pageW = 595f
        val pageH = 842f
        val before = PdfViewportState(widthPx = 1080, heightPx = 1600, zoom = 2f, panX = 120f, panY = -200f)
        val after = PdfFullscreen.reflowViewport(before, 1080, 2200, pageW, pageH)
        // Width-constrained page: fit is unchanged, zoom and pan stay valid.
        assertEquals(2f, after.zoom, 0f)
        assertEquals(120f, after.panX, 1e-3f)
        assertEquals(-200f, after.panY, 1e-3f)

        val rectBefore = PdfViewport.displayRect(
            before.widthPx.toFloat(), before.heightPx.toFloat(), pageW, pageH, before.zoom, before.panX, before.panY,
        )
        val rectAfter = PdfViewport.displayRect(
            after.widthPx.toFloat(), after.heightPx.toFloat(), pageW, pageH, after.zoom, after.panX, after.panY,
        )
        // The page is re-centered in the taller fullscreen viewport.
        assertEquals(rectBefore.width, rectAfter.width, 1e-3f)
        assertEquals(rectBefore.height, rectAfter.height, 1e-3f)
        assertEquals(rectBefore.y + 300f, rectAfter.y, 1e-2f)

        val samples = listOf(
            NormPoint(0f, 0f),
            NormPoint(0.25f, 0.25f),
            NormPoint(0.5f, 0.5f),
            NormPoint(0.75f, 0.62f),
            NormPoint(1f, 1f),
        )
        for (norm in samples) {
            val px = PdfViewport.normToViewport(
                norm, after.widthPx.toFloat(), after.heightPx.toFloat(), pageW, pageH, after.zoom, after.panX, after.panY,
            )
            val back = PdfViewport.viewportToNorm(
                px.x, px.y, after.widthPx.toFloat(), after.heightPx.toFloat(), pageW, pageH, after.zoom, after.panX, after.panY,
            )
            assertEquals("x ${norm.x},${norm.y}", norm.x, back.x, 1e-3f)
            assertEquals("y ${norm.x},${norm.y}", norm.y, back.y, 1e-3f)
        }
    }

    @Test
    fun exitFullscreenRestoresViewportAndChromeState() {
        val pageW = 500f
        val pageH = 800f
        val normal = PdfViewportState(widthPx = 1080, heightPx = 1600, zoom = 2f, panX = 100f, panY = -200f)
        val fullscreen = PdfFullscreen.reflowViewport(normal, 1080, 2200, pageW, pageH)
        assertEquals(1080, fullscreen.widthPx)
        assertEquals(2200, fullscreen.heightPx)
        assertEquals(100f, fullscreen.panX, 1e-3f)
        assertEquals(-200f, fullscreen.panY, 1e-3f)

        val restored = PdfFullscreen.reflowViewport(fullscreen, normal.widthPx, normal.heightPx, pageW, pageH)
        assertEquals(normal, restored)

        // Reader chrome state comes back after exiting fullscreen.
        assertTrue(PdfFullscreen.topBarVisible(false))
        assertTrue(PdfFullscreen.hintVisible(false))
        assertFalse(PdfFullscreen.floatingControlsVisible(false))
        assertFalse(PdfFullscreen.systemBarsHidden(false))
        assertTrue(PdfFullscreen.panelVisible(fullscreen = false, panelOpen = true))
    }

    @Test
    fun exitingFullscreenClampsPanForSmallerViewportAndKeepsZoom() {
        // Fullscreen viewport 1080x2200, zoom 3, pan (700, 1300) is valid there.
        val fullscreen = PdfFullscreen.reflowViewport(
            PdfViewportState(1080, 2200, zoom = 3f, panX = 700f, panY = 1300f), 1080, 2200, 500f, 800f,
        )
        assertEquals(700f, fullscreen.panX, 1e-3f)
        assertEquals(1300f, fullscreen.panY, 1e-3f)

        // Back to 1080x1300: fit 1.625 -> zoom 3 page 2437.5x3900 -> max pan (678.75, 1300).
        val restored = PdfFullscreen.reflowViewport(fullscreen, 1080, 1300, 500f, 800f)
        assertEquals(1080, restored.widthPx)
        assertEquals(1300, restored.heightPx)
        assertEquals(3f, restored.zoom, 0f)
        assertEquals(678.75f, restored.panX, 1e-3f)
        assertEquals(1300f, restored.panY, 1e-3f)
    }

    @Test
    fun reflowMirrorsSetViewportClampForSeveralZooms() {
        val pageW = 595f
        val pageH = 842f
        for (zoom in listOf(1f, 1.25f, 2f, 3f, 4f)) {
            val state = PdfViewportState(widthPx = 1080, heightPx = 2200, zoom = zoom, panX = 9999f, panY = -9999f)
            val reflowed = PdfFullscreen.reflowViewport(state, 900, 1400, pageW, pageH)
            val expected = PdfViewport.clampPan(9999f, -9999f, 900f, 1400f, pageW, pageH, zoom)
            assertEquals("zoom=$zoom", zoom, reflowed.zoom, 0f)
            assertEquals("panX zoom=$zoom", expected.x, reflowed.panX, 1e-3f)
            assertEquals("panY zoom=$zoom", expected.y, reflowed.panY, 1e-3f)
            if (zoom == 1f) {
                assertEquals(0f, reflowed.panX, 0f)
                assertEquals(0f, reflowed.panY, 0f)
            }
        }
    }
}

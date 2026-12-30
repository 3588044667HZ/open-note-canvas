package com.opennote.canvas.ui

import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasBitmapLayerTest {

    @Test
    fun viewportRenderSpecCoversVisibleWorldAndKeepsScreenDensity() {
        val scale = 2f
        val (rect, pxPerWorld) = CanvasBitmapLayer.viewportRenderSpec(
            scale = scale,
            offsetX = -100f,
            offsetY = -200f,
            viewportWidth = 1080f,
            viewportHeight = 1920f,
        )
        val visibleLeft = (0f + 100f) / scale
        val visibleTop = (0f + 200f) / scale
        val visibleRight = (1080f + 100f) / scale
        val visibleBottom = (1920f + 200f) / scale
        assertTrue(rect.left <= visibleLeft)
        assertTrue(rect.top <= visibleTop)
        assertTrue(rect.right >= visibleRight)
        assertTrue(rect.bottom >= visibleBottom)
        assertTrue(rect.width > visibleRight - visibleLeft)
        assertTrue(rect.height > visibleBottom - visibleTop)
        assertTrue(pxPerWorld == scale)
        val pixels = rect.width * pxPerWorld * rect.height * pxPerWorld
        assertTrue(pixels <= 6_100_000f)
    }

    @Test
    fun viewportRenderSpecCapsBitmapAreaForVeryLargeViewports() {
        val (rect, pxPerWorld) = CanvasBitmapLayer.viewportRenderSpec(
            scale = 8f,
            offsetX = 0f,
            offsetY = 0f,
            viewportWidth = 2400f,
            viewportHeight = 4200f,
        )
        val pixels = rect.width * pxPerWorld * rect.height * pxPerWorld
        assertTrue(pxPerWorld > 0f)
        assertTrue(pixels <= 6_100_000f)
        assertTrue(pxPerWorld < 8f)
    }
}

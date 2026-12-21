package data

import kotlin.math.min
import kotlin.math.roundToInt

const val READER_MIN_ZOOM = 1f
const val READER_MAX_ZOOM = 4f
const val READER_ZOOM_STEP = 1.25f

const val READER_RENDER_BASE_WIDTH_PX = 1600
const val READER_RENDER_MAX_SIDE_PX = 3200
const val READER_RENDER_MAX_PIXELS = 8_000_000
const val READER_RENDER_FIT_MAX_SIDE_PX = 2200
const val READER_RENDER_FIT_MAX_PIXELS = 4_000_000
const val READER_ZOOM_RENDER_DEBOUNCE_MS = 110L

/** Pixel offset of the zoomed page relative to its centered fit position. */
data class PanOffset(val x: Float, val y: Float) {
    companion object {
        val Zero = PanOffset(0f, 0f)
    }
}

/** A point in viewport pixel coordinates (origin top-left of the page stage). */
data class ViewportPoint(val x: Float, val y: Float)

/** Resolution request for rendering the current page at a given zoom. */
data class ReaderRenderSpec(
    val targetWidthPx: Int,
    val maxDimensionPx: Int,
    val maxPixels: Int,
)

/** Viewport-dependent layout snapshot of the reader stage (size + zoom + clamped pan). */
data class ReaderViewportState(
    val viewportWidth: Float,
    val viewportHeight: Float,
    val zoom: Float,
    val pan: PanOffset,
)

/**
 * Applies a stage size change (window resize or fullscreen enter/exit) without resetting zoom:
 * the zoom is kept and pan is clamped to the new viewport. Applying the original size again
 * restores the original layout for any pan that is still valid.
 */
fun resizeReaderViewport(
    state: ReaderViewportState,
    viewportWidth: Float,
    viewportHeight: Float,
    pageWidthPt: Float,
    pageHeightPt: Float,
): ReaderViewportState {
    if (!viewportWidth.isFinite() || !viewportHeight.isFinite() || viewportWidth <= 0f || viewportHeight <= 0f) return state
    val zoom = clampReaderZoom(state.zoom)
    val pan = clampPan(state.pan, viewportWidth, viewportHeight, pageWidthPt, pageHeightPt, zoom)
    return ReaderViewportState(viewportWidth, viewportHeight, zoom, pan)
}

fun clampReaderZoom(zoom: Float): Float =
    if (zoom.isFinite()) zoom.coerceIn(READER_MIN_ZOOM, READER_MAX_ZOOM) else READER_MIN_ZOOM

fun zoomInReader(zoom: Float): Float = clampReaderZoom(clampReaderZoom(zoom) * READER_ZOOM_STEP)

fun zoomOutReader(zoom: Float): Float = clampReaderZoom(clampReaderZoom(zoom) / READER_ZOOM_STEP)

/** True when [zoom] allows panning (strictly above fit). */
fun canPanAtZoom(zoom: Float): Boolean = clampReaderZoom(zoom) > READER_MIN_ZOOM + 1e-4f

/**
 * Pure layout model of the visible PDF page inside the reader stage.
 * At zoom=1 the page is fit entirely inside the viewport (centered, pan is zero).
 * At zoom>1 the page is scaled by [zoom] around the viewport center and then offset by [pan].
 * All page content (image + annotation overlay + gesture mapping) uses this rectangle.
 */
data class PageViewport(
    val viewportWidth: Float,
    val viewportHeight: Float,
    val pageWidthPt: Float,
    val pageHeightPt: Float,
    val zoom: Float = READER_MIN_ZOOM,
    val pan: PanOffset = PanOffset.Zero,
) {
    private val safeVw: Float get() = if (viewportWidth.isFinite() && viewportWidth > 0f) viewportWidth else 0f
    private val safeVh: Float get() = if (viewportHeight.isFinite() && viewportHeight > 0f) viewportHeight else 0f
    private val safePw: Float get() = if (pageWidthPt.isFinite() && pageWidthPt > 0f) pageWidthPt else 1f
    private val safePh: Float get() = if (pageHeightPt.isFinite() && pageHeightPt > 0f) pageHeightPt else 1f

    val safeZoom: Float get() = clampReaderZoom(zoom)
    val safePan: PanOffset
        get() = PanOffset(
            if (pan.x.isFinite()) pan.x else 0f,
            if (pan.y.isFinite()) pan.y else 0f,
        )
    val fitScale: Float
        get() = if (safeVw <= 0f || safeVh <= 0f) 0f else min(safeVw / safePw, safeVh / safePh)
    val fitWidth: Float get() = safePw * fitScale
    val fitHeight: Float get() = safePh * fitScale
    val displayWidth: Float get() = fitWidth * safeZoom
    val displayHeight: Float get() = fitHeight * safeZoom
    val pageLeft: Float get() = (safeVw - displayWidth) / 2f + safePan.x
    val pageTop: Float get() = (safeVh - displayHeight) / 2f + safePan.y
    val pageRight: Float get() = pageLeft + displayWidth
    val pageBottom: Float get() = pageTop + displayHeight

    /** Maps a viewport point to normalized page coordinates (origin top-left, clamped to 0..1). */
    fun toNorm(point: ViewportPoint): NormPoint {
        val w = displayWidth
        val h = displayHeight
        if (w <= 0f || h <= 0f) return NormPoint(0f, 0f)
        if (!point.x.isFinite() || !point.y.isFinite()) return NormPoint(0f, 0f)
        return normPoint((point.x - pageLeft) / w, (point.y - pageTop) / h)
    }

    /** Maps normalized page coordinates to viewport pixels. */
    fun toViewport(norm: NormPoint): ViewportPoint {
        val n = normPoint(norm.x, norm.y)
        return ViewportPoint(pageLeft + n.x * displayWidth, pageTop + n.y * displayHeight)
    }

    /** True when the viewport point lies on the visible page rectangle (inclusive edges). */
    fun contains(point: ViewportPoint): Boolean {
        if (displayWidth <= 0f || displayHeight <= 0f) return false
        return point.x >= pageLeft && point.x <= pageRight && point.y >= pageTop && point.y <= pageBottom
    }
}

/**
 * Clamps a pan offset so the zoomed page cannot be dragged away from the viewport:
 * - zoom <= 1: pan is forced to zero.
 * - zoom > 1: |pan.x| <= (displayWidth - viewportWidth) / 2, same for y (0 when the page
 *   is still narrower/shorter than the viewport on that axis).
 */
fun clampPan(
    pan: PanOffset,
    viewportWidth: Float,
    viewportHeight: Float,
    pageWidthPt: Float,
    pageHeightPt: Float,
    zoom: Float,
): PanOffset {
    val z = clampReaderZoom(zoom)
    if (z <= READER_MIN_ZOOM) return PanOffset.Zero
    val vw = if (viewportWidth.isFinite() && viewportWidth > 0f) viewportWidth else 0f
    val vh = if (viewportHeight.isFinite() && viewportHeight > 0f) viewportHeight else 0f
    if (vw <= 0f || vh <= 0f) return PanOffset.Zero
    val pw = if (pageWidthPt.isFinite() && pageWidthPt > 0f) pageWidthPt else 1f
    val ph = if (pageHeightPt.isFinite() && pageHeightPt > 0f) pageHeightPt else 1f
    val vp = PageViewport(vw, vh, pw, ph, z, PanOffset.Zero)
    val maxX = ((vp.displayWidth - vw) / 2f).coerceAtLeast(0f)
    val maxY = ((vp.displayHeight - vh) / 2f).coerceAtLeast(0f)
    val px = if (pan.x.isFinite()) pan.x else 0f
    val py = if (pan.y.isFinite()) pan.y else 0f
    return PanOffset(px.coerceIn(-maxX, maxX), py.coerceIn(-maxY, maxY))
}

fun viewportToNorm(
    point: ViewportPoint,
    viewportWidth: Float,
    viewportHeight: Float,
    pageWidthPt: Float,
    pageHeightPt: Float,
    zoom: Float,
    pan: PanOffset,
): NormPoint = PageViewport(viewportWidth, viewportHeight, pageWidthPt, pageHeightPt, zoom, pan).toNorm(point)

fun normToViewport(
    norm: NormPoint,
    viewportWidth: Float,
    viewportHeight: Float,
    pageWidthPt: Float,
    pageHeightPt: Float,
    zoom: Float,
    pan: PanOffset,
): ViewportPoint = PageViewport(viewportWidth, viewportHeight, pageWidthPt, pageHeightPt, zoom, pan).toViewport(norm)

/**
 * Render resolution for the current page at [zoom].
 * Fit (zoom=1) keeps the legacy 1600px / 2200px side / 4MP bounds;
 * zoomed rendering raises both the target width and the pixel caps (max side 3200, 8MP).
 */
fun readerRenderSpec(zoom: Float): ReaderRenderSpec {
    val z = clampReaderZoom(zoom)
    if (z <= READER_MIN_ZOOM + 1e-4f) {
        return ReaderRenderSpec(READER_RENDER_BASE_WIDTH_PX, READER_RENDER_FIT_MAX_SIDE_PX, READER_RENDER_FIT_MAX_PIXELS)
    }
    val target = (READER_RENDER_BASE_WIDTH_PX * z).roundToInt().coerceIn(READER_RENDER_BASE_WIDTH_PX, READER_RENDER_MAX_SIDE_PX)
    return ReaderRenderSpec(target, READER_RENDER_MAX_SIDE_PX, READER_RENDER_MAX_PIXELS)
}

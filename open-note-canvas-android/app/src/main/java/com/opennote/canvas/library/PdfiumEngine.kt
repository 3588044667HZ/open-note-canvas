package com.opennote.canvas.library

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfPage
import io.legere.pdfiumandroid.PdfTextPage
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.Bookmark
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One PDFium-rendered page: bitmap plus displayed page size in PDF points. */
data class PdfiumRenderedPage(
    val bitmap: Bitmap,
    val widthPt: Float,
    val heightPt: Float,
)

/** Target bitmap dimensions for a render request (pure value, JVM-testable). */
internal data class PdfiumRenderSize(
    val widthPx: Int,
    val heightPx: Int,
    val scale: Float,
)

/**
 * Pure sizing rules shared by fit / zoom / thumbnail rendering. Keeps the same pixel and side
 * caps as the legacy PdfRenderer session so memory per page stays bounded (<= 4M px, <= 2400 px).
 */
internal object PdfiumRenderSizing {
    const val MAX_PIXELS_FIT = 4_000_000f
    const val MAX_SIDE_FIT = 2400f
    const val MAX_PIXELS_ZOOM = 4_000_000f
    const val MAX_SIDE_ZOOM = 2400f
    const val MAX_PIXELS_THUMB = 300_000f
    const val MAX_SIDE_THUMB = 512f
    const val MAX_ZOOM = 4f

    fun plan(
        pageWidthPt: Float,
        pageHeightPt: Float,
        availWidthPx: Int,
        availHeightPx: Int,
        maxPixels: Float,
        maxSide: Float,
    ): PdfiumRenderSize {
        val pw = if (pageWidthPt.isFinite() && pageWidthPt > 0f) pageWidthPt else 1f
        val ph = if (pageHeightPt.isFinite() && pageHeightPt > 0f) pageHeightPt else 1f
        var scale = when {
            availWidthPx > 0 && availHeightPx > 0 -> min(availWidthPx.toFloat() / pw, availHeightPx.toFloat() / ph)
            availWidthPx > 0 -> availWidthPx.toFloat() / pw
            availHeightPx > 0 -> availHeightPx.toFloat() / ph
            else -> 1200f / pw
        }
        if (!scale.isFinite() || scale <= 0f) scale = 1f
        val pixels = pw * scale * ph * scale
        if (pixels > maxPixels) scale *= sqrt(maxPixels / pixels)
        if (pw * scale > maxSide) scale = maxSide / pw
        if (ph * scale > maxSide) scale = maxSide / ph
        val w = (pw * scale).roundToInt().coerceAtLeast(1)
        val h = (ph * scale).roundToInt().coerceAtLeast(1)
        return PdfiumRenderSize(w, h, scale)
    }

    fun zoomedAvail(availWidthPx: Int, availHeightPx: Int, zoom: Float): Pair<Int, Int> {
        val z = if (zoom.isFinite()) zoom.coerceIn(1f, MAX_ZOOM) else 1f
        val w = if (availWidthPx > 0) (availWidthPx * z).roundToInt().coerceAtLeast(1) else 0
        val h = if (availHeightPx > 0) (availHeightPx * z).roundToInt().coerceAtLeast(1) else 0
        return w to h
    }
}

/** Display box of a single PDFium page (points, after crop box and /Rotate). */
private data class PdfiumPageBox(
    val widthPt: Float,
    val heightPt: Float,
    val rotation: Int,
)

/**
 * Pure conversion of PDFium bookmarks into the reader's outline tree. Mirrors the legacy
 * PdfBox rules: entries without a valid destination page are skipped, titles are normalized,
 * blank titles become "(Untitled)", and entry/depth limits are enforced.
 */
internal data class PdfiumBookmarkNode(
    val title: String?,
    val pageIndex: Long,
    val children: List<PdfiumBookmarkNode> = emptyList(),
)

internal object PdfiumOutlineMapper {
    fun fromBookmarks(bookmarks: List<Bookmark>, pageCount: Int): List<PdfOutlineEntry> {
        return fromNodes(bookmarks.map { toNode(it, 0) }, pageCount)
    }

    fun fromNodes(bookmarks: List<PdfiumBookmarkNode>, pageCount: Int): List<PdfOutlineEntry> {
        if (pageCount <= 0) return emptyList()
        val counter = intArrayOf(0)
        return read(bookmarks, 0, pageCount, counter)
    }

    private fun toNode(bookmark: Bookmark, depth: Int): PdfiumBookmarkNode {
        val children = if (depth < PdfOutline.MAX_DEPTH) {
            bookmark.children.map { toNode(it, depth + 1) }
        } else {
            emptyList()
        }
        return PdfiumBookmarkNode(bookmark.title, bookmark.pageIdx, children)
    }

    private fun read(
        items: List<PdfiumBookmarkNode>,
        depth: Int,
        pageCount: Int,
        counter: IntArray,
    ): List<PdfOutlineEntry> {
        val out = ArrayList<PdfOutlineEntry>()
        var guard = 0
        for (bookmark in items) {
            if (counter[0] >= PdfOutline.MAX_ENTRIES || guard++ >= PdfOutline.MAX_ENTRIES * 2) break
            val rawIndex = bookmark.pageIndex
            if (rawIndex < 0L || rawIndex >= pageCount.toLong()) continue
            val title = (bookmark.title ?: "")
                .replace(Regex("\\s+"), " ")
                .trim()
                .ifBlank { "(Untitled)" }
            counter[0]++
            val children = if (depth < PdfOutline.MAX_DEPTH - 1) {
                read(bookmark.children, depth + 1, pageCount, counter)
            } else {
                emptyList()
            }
            out.add(PdfOutlineEntry(title = title, pageIndex = rawIndex.toInt(), children = children))
        }
        return out
    }
}

internal object PdfiumTextLimits {
    const val MAX_FRAGMENTS_PER_PAGE = 4000
    const val MAX_CHARS_PER_PAGE = 50_000
}

/**
 * Word-chunk builder for PDFium characters. Page coordinates are mapped to normalized display
 * coordinates by [mapPoint] (the engine uses PdfPage.mapPageCoordsToDevice so rotation and crop
 * are handled by PDFium); whitespace flushes a word. Fragment and character totals are capped.
 */
internal class PdfiumFragmentBuilder(
    private val maxFragments: Int,
    private val maxChars: Int,
    private val mapPoint: (Float, Float) -> NormPoint?,
) {
    private val fragments = ArrayList<TextFragment>()
    private val word = StringBuilder()
    private var totalChars = 0
    private var minX = Float.MAX_VALUE
    private var minY = Float.MAX_VALUE
    private var maxX = -Float.MAX_VALUE
    private var maxY = -Float.MAX_VALUE
    private var hasBox = false

    fun addChar(ch: Char, left: Float, bottom: Float, right: Float, top: Float) {
        if (ch.isWhitespace() || Character.isSpaceChar(ch)) {
            flush()
            return
        }
        if (fragments.size >= maxFragments || totalChars >= maxChars) return
        if (!left.isFinite() || !bottom.isFinite() || !right.isFinite() || !top.isFinite()) return
        val a = mapPoint(left, bottom) ?: return
        val b = mapPoint(right, top) ?: return
        if (!a.x.isFinite() || !a.y.isFinite() || !b.x.isFinite() || !b.y.isFinite()) return
        minX = min(minX, min(a.x, b.x))
        maxX = max(maxX, max(a.x, b.x))
        minY = min(minY, min(a.y, b.y))
        maxY = max(maxY, max(a.y, b.y))
        hasBox = true
        word.append(ch)
    }

    fun finish(): List<TextFragment> {
        flush()
        return fragments
    }

    private fun flush() {
        if (word.isEmpty() || !hasBox) {
            resetWord()
            return
        }
        val clean = word.toString().replace(Regex("\\s+"), " ").trim()
        if (clean.isNotEmpty() && fragments.size < maxFragments && totalChars + clean.length <= maxChars) {
            val rect = PdfAnnotationGeometry.sanitizeRect(minX, minY, maxX, maxY)
            if (rect != null) {
                fragments.add(TextFragment(clean, rect))
                totalChars += clean.length
            }
        }
        resetWord()
    }

    private fun resetWord() {
        word.setLength(0)
        minX = Float.MAX_VALUE
        minY = Float.MAX_VALUE
        maxX = -Float.MAX_VALUE
        maxY = -Float.MAX_VALUE
        hasBox = false
    }
}

/**
 * Our own wrapper over io.legere:pdfiumandroid. A [PdfiumDocument] owns one ParcelFileDescriptor
 * and one native document; every native call is serialized through its lock, page/text-page
 * handles are opened and closed per call (page first, text page first on close), and close()
 * releases native document then descriptor without deleting the file.
 */
object PdfiumEngine {
    internal const val INT_SIZE_SCALE = 10000

    private val coreLock = Any()
    @Volatile
    private var core: PdfiumCore? = null

    private fun obtainCore(): PdfiumCore? {
        core?.let { return it }
        synchronized(coreLock) {
            core?.let { return it }
            return try {
                PdfiumCore().also { core = it }
            } catch (_: Throwable) {
                null
            }
        }
    }

    /**
     * Opens [file] read-only with PDFium. Returns null (degrade to legacy renderer) when the file
     * is missing/empty, the native library or document cannot be opened (encrypted/corrupt), or
     * any Throwable/OutOfMemoryError occurs. Never leaks the descriptor.
     */
    fun open(file: File, password: String? = null): PdfiumDocument? {
        if (!file.isFile || file.length() <= 0L) return null
        val core = obtainCore() ?: return null
        val pfd = try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (_: Throwable) {
            return null
        }
        val document = try {
            core.newDocument(pfd, password)
        } catch (_: Throwable) {
            null
        }
        if (document == null) {
            runCatching { pfd.close() }
            return null
        }
        val pages = try {
            document.getPageCount()
        } catch (_: Throwable) {
            0
        }
        if (pages <= 0) {
            runCatching { document.close() }
            runCatching { pfd.close() }
            return null
        }
        return PdfiumDocument(core, document, pfd, file)
    }
}

class PdfiumDocument internal constructor(
    private val core: PdfiumCore,
    private val document: PdfDocument,
    private val pfd: ParcelFileDescriptor,
    val sourceFile: File,
) : Closeable {
    private val lock = Any()
    @Volatile
    private var closed = false

    val isClosed: Boolean
        get() = closed

    val pageCount: Int
        get() = synchronized(lock) {
            if (closed) 0 else runCatching { document.getPageCount() }.getOrDefault(0)
        }

    /** Displayed page size in points (crop box + /Rotate), or null when closed/unreadable. */
    fun pageSize(index: Int): Pair<Float, Float>? = synchronized(lock) {
        if (closed) return null
        val count = runCatching { document.getPageCount() }.getOrDefault(0)
        if (count <= 0) return null
        val safe = index.coerceIn(0, count - 1)
        try {
            val page = document.openPage(safe) ?: return null
            try {
                val box = pageBox(page) ?: return null
                box.widthPt to box.heightPt
            } finally {
                runCatching { page.close() }
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Renders page [index] for the current viewport. [zoom] > 1 scales the available box before
     * sizing; output is capped by maxPixels/maxSide. Tries RGB_565 first (2 bytes/px), falls back
     * to ARGB_8888 when the native renderer rejects it; a failed attempt recycles its bitmap.
     */
    fun renderPage(
        index: Int,
        availWidthPx: Int,
        availHeightPx: Int,
        zoom: Float = 1f,
        maxPixels: Float = PdfiumRenderSizing.MAX_PIXELS_FIT,
        maxSide: Float = PdfiumRenderSizing.MAX_SIDE_FIT,
    ): PdfiumRenderedPage {
        synchronized(lock) {
            if (closed) throw IllegalStateException("PDF is closed")
            val count = runCatching { document.getPageCount() }.getOrDefault(0)
            if (count <= 0) throw IOException("PDF has no displayable pages")
            val safe = index.coerceIn(0, count - 1)
            val page = try {
                document.openPage(safe)
            } catch (_: Throwable) {
                null
            } ?: throw IOException("Cannot open page ${safe + 1}")
            try {
                val box = pageBox(page) ?: throw IOException("Page ${safe + 1} has no displayable size")
                val (w, h) = if (zoom.isFinite() && zoom > 1f) {
                    PdfiumRenderSizing.zoomedAvail(availWidthPx, availHeightPx, zoom)
                } else {
                    availWidthPx to availHeightPx
                }
                val plan = PdfiumRenderSizing.plan(box.widthPt, box.heightPt, w, h, maxPixels, maxSide)
                val bitmap = renderBitmap(page, plan)
                return PdfiumRenderedPage(bitmap, box.widthPt, box.heightPt)
            } finally {
                runCatching { page.close() }
            }
        }
    }

    /** Built-in bookmarks via PDFium, converted to the reader outline tree; empty on failure. */
    fun outline(): List<PdfOutlineEntry> = synchronized(lock) {
        if (closed) return emptyList()
        try {
            val count = document.getPageCount()
            val toc = document.getTableOfContents() ?: return emptyList()
            PdfiumOutlineMapper.fromBookmarks(toc, count)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Extracts the text layer of [index] with PDFium char boxes mapped to normalized display
     * coordinates. Word chunks, total fragments (4000) and characters (50k) are bounded; returns
     * null on invalid page or any failure (never throws).
     */
    fun textPage(index: Int): PdfPageText? = synchronized(lock) {
        if (closed) return null
        val count = runCatching { document.getPageCount() }.getOrDefault(0)
        if (count <= 0 || index !in 0 until count) return null
        try {
            val page = document.openPage(index) ?: return null
            try {
                val box = pageBox(page) ?: return null
                val textPage: PdfTextPage = try {
                    page.openTextPage()
                } catch (_: Throwable) {
                    null
                } ?: return null
                try {
                    val builder = PdfiumFragmentBuilder(
                        maxFragments = PdfiumTextLimits.MAX_FRAGMENTS_PER_PAGE,
                        maxChars = PdfiumTextLimits.MAX_CHARS_PER_PAGE,
                    ) { x, y ->
                        try {
                            val pt = page.mapPageCoordsToDevice(
                                0, 0, PdfiumEngine.INT_SIZE_SCALE, PdfiumEngine.INT_SIZE_SCALE, 0,
                                x.toDouble(), y.toDouble(),
                            )
                            NormPoint(
                                (pt.x / PdfiumEngine.INT_SIZE_SCALE.toFloat()).coerceIn(0f, 1f),
                                (pt.y / PdfiumEngine.INT_SIZE_SCALE.toFloat()).coerceIn(0f, 1f),
                            )
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    val chars = runCatching { textPage.textPageCountChars() }.getOrDefault(0)
                        .coerceAtMost(PdfiumTextLimits.MAX_CHARS_PER_PAGE)
                    for (i in 0 until chars) {
                        val ch = runCatching { textPage.textPageGetUnicode(i) }.getOrNull() ?: continue
                        val rect = runCatching { textPage.textPageGetCharBox(i) }.getOrNull()
                        if (rect == null) {
                            if (ch.isWhitespace() || Character.isSpaceChar(ch)) builder.addChar(ch, 0f, 0f, 0f, 0f)
                            continue
                        }
                        builder.addChar(ch, rect.left, rect.bottom, rect.right, rect.top)
                    }
                    PdfPageText(
                        pageIndex = index,
                        displayWidthPt = box.widthPt,
                        displayHeightPt = box.heightPt,
                        rotation = box.rotation,
                        fragments = builder.finish(),
                    )
                } finally {
                    runCatching { textPage.close() }
                }
            } finally {
                runCatching { page.close() }
            }
        } catch (_: Throwable) {
            null
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            runCatching { document.close() }
            runCatching { pfd.close() }
        }
    }

    private fun renderBitmap(page: PdfPage, plan: PdfiumRenderSize): Bitmap {
        var lastError: Throwable? = null
        for (config in BITMAP_CONFIGS) {
            var bitmap: Bitmap? = null
            try {
                bitmap = Bitmap.createBitmap(plan.widthPx, plan.heightPx, config)
                    ?: throw IOException("Cannot allocate page bitmap")
                bitmap.eraseColor(Color.WHITE)
                page.renderPageBitmap(bitmap, 0, 0, plan.widthPx, plan.heightPx, true)
                return bitmap
            } catch (e: OutOfMemoryError) {
                runCatching { bitmap?.recycle() }
                throw e
            } catch (t: Throwable) {
                runCatching { bitmap?.recycle() }
                lastError = t
            }
        }
        throw IOException("Page render failed", lastError)
    }

    private fun pageBox(page: PdfPage): PdfiumPageBox? {
        val crop = runCatching { page.getPageCropBox() }.getOrNull()
        var width = crop?.width() ?: 0f
        var height = crop?.height() ?: 0f
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) {
            width = runCatching { page.getPageWidthPoint().toFloat() }.getOrDefault(0f)
            height = runCatching { page.getPageHeightPoint().toFloat() }.getOrDefault(0f)
        }
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return null
        val rotation = PdfPageGeometry.normalizeRotation(
            runCatching { page.getPageRotation() }.getOrDefault(0),
        )
        val (displayWidth, displayHeight) = PdfPageGeometry.displaySize(width, height, rotation)
        if (!displayWidth.isFinite() || !displayHeight.isFinite() || displayWidth <= 0f || displayHeight <= 0f) {
            return null
        }
        return PdfiumPageBox(displayWidth, displayHeight, rotation)
    }

    companion object {
        private val BITMAP_CONFIGS = arrayOf(Bitmap.Config.RGB_565, Bitmap.Config.ARGB_8888)
    }
}

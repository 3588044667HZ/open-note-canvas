package data

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import java.io.File
import kotlin.math.sqrt

const val THUMBNAIL_WIDTH_PX = 144
const val THUMBNAIL_MAX_DIMENSION_PX = 256
const val THUMBNAIL_MAX_PIXELS = 70_000

/**
 * Owns a PDFBox document backed by a temp file. All rendering happens on Dispatchers.IO
 * (serialized through a Mutex because PDFBox is not thread-safe) and is pixel-bounded.
 */
class PdfDocument private constructor(
    private val doc: PDDocument,
    private val file: File,
    private val keepFile: Boolean,
) : AutoCloseable {
    val pageCount: Int = doc.numberOfPages
    private val mutex = Mutex()
    private var renderer: PDFRenderer? = null

    suspend fun renderPage(
        pageIndex: Int,
        targetWidthPx: Int = 1200,
        maxDimensionPx: Int = 2200,
        maxPixels: Int = 4_000_000,
    ): ImageBitmap = mutex.withLock {
        withContext(Dispatchers.IO) {
            require(pageCount > 0) { "PDF has no pages" }
            val idx = pageIndex.coerceIn(0, pageCount - 1)
            val page = doc.getPage(idx)
            val box = page.cropBox ?: page.mediaBox
            val rotation = ((page.rotation % 360) + 360) % 360
            val wPt = (if (rotation == 90 || rotation == 270) box.height else box.width).coerceAtLeast(1f)
            val hPt = (if (rotation == 90 || rotation == 270) box.width else box.height).coerceAtLeast(1f)
            var scale = targetWidthPx.toFloat() / wPt
            val longSide = maxOf(wPt, hPt) * scale
            if (longSide > maxDimensionPx) scale *= maxDimensionPx / longSide
            val pixels = (wPt * scale) * (hPt * scale)
            if (pixels > maxPixels) scale *= sqrt(maxPixels / pixels)
            scale = scale.coerceIn(0.05f, 8f)
            val r = renderer ?: PDFRenderer(doc).also { renderer = it }
            val image = r.renderImage(idx, scale, ImageType.RGB)
            image.toComposeImageBitmap()
        }
    }

    /** Renders a small page thumbnail (about [THUMBNAIL_WIDTH_PX] px wide, aspect preserved, pixel-bounded). */
    suspend fun renderThumbnail(pageIndex: Int, targetWidthPx: Int = THUMBNAIL_WIDTH_PX): ImageBitmap =
        renderPage(
            pageIndex = pageIndex,
            targetWidthPx = targetWidthPx,
            maxDimensionPx = THUMBNAIL_MAX_DIMENSION_PX,
            maxPixels = THUMBNAIL_MAX_PIXELS,
        )

    /** Serialized access to the underlying PDFBox document (rendering/text extraction must not overlap). */
    internal suspend fun <T> withDocument(block: (PDDocument) -> T): T = mutex.withLock {
        withContext(Dispatchers.IO) { block(doc) }
    }

    /** Reads the original PDF bytes backing this document (read-only; never modifies the file). */
    internal suspend fun sourceBytes(): ByteArray = withContext(Dispatchers.IO) {
        if (!file.exists()) error("Source PDF is no longer available")
        file.readBytes()
    }

    override fun close() {
        runCatching { renderer = null }
        runCatching { doc.close() }
        if (!keepFile) runCatching { if (file.exists()) file.delete() }
    }

    companion object {
        suspend fun open(file: File, keepFile: Boolean = false): PdfDocument = withContext(Dispatchers.IO) {
            val doc = Loader.loadPDF(file)
            if (doc.numberOfPages <= 0) {
                runCatching { doc.close() }
                error("PDF has no pages")
            }
            PdfDocument(doc, file, keepFile)
        }
    }
}

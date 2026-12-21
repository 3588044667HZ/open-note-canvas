package data

import com.opennote.canvas.core.AnnotationKinds
import com.opennote.canvas.core.LibraryAnnotation
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.color.PDColor
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.max
import kotlin.math.min

// ------------------------------------------------------- naming/geometry

/** `name` without a trailing `.pdf` (case-insensitive) + ` (annotated).pdf`. */
fun exportAnnotatedName(name: String): String {
    val trimmed = name.trim()
    val base = if (trimmed.length >= 4 && trimmed.substring(trimmed.length - 4).equals(".pdf", ignoreCase = true)) {
        trimmed.substring(0, trimmed.length - 4)
    } else {
        trimmed
    }
    return "$base (annotated).pdf"
}

fun normalizePageRotation(rotation: Int): Int = ((rotation % 360) + 360) % 360

data class PdfUserPoint(val x: Float, val y: Float)

data class PdfUserRect(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    val width: Float get() = x1 - x0
    val height: Float get() = y1 - y0
}

/**
 * Converts a normalized display-page point (origin top-left, y down, 0..1, /Rotate applied)
 * into PDF default user space coordinates (origin bottom-left, y up) for a page whose visible
 * frame is the crop box `[cropX, cropX + cropW] x [cropY, cropY + cropH]` with clockwise
 * display rotation `rotation` (0/90/180/270).
 */
fun normPointToPdfUser(
    nx: Float,
    ny: Float,
    rotation: Int,
    cropX: Float,
    cropY: Float,
    cropW: Float,
    cropH: Float,
): PdfUserPoint {
    val x = clampNorm(nx)
    val y = clampNorm(ny)
    val w = cropW.coerceAtLeast(1f)
    val h = cropH.coerceAtLeast(1f)
    // Undo the viewer rotation: display (top-left origin) -> unrotated crop-box (top-left origin).
    val u: Float
    val v: Float
    when (normalizePageRotation(rotation)) {
        90 -> {
            u = y
            v = 1f - x
        }
        180 -> {
            u = 1f - x
            v = 1f - y
        }
        270 -> {
            u = 1f - y
            v = x
        }
        else -> {
            u = x
            v = y
        }
    }
    return PdfUserPoint(cropX + u * w, cropY + (1f - v) * h)
}

fun normRectToPdfUserSpace(
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    rotation: Int,
    cropX: Float,
    cropY: Float,
    cropW: Float,
    cropH: Float,
): PdfUserRect {
    val a = normPointToPdfUser(x0, y0, rotation, cropX, cropY, cropW, cropH)
    val b = normPointToPdfUser(x1, y1, rotation, cropX, cropY, cropW, cropH)
    return PdfUserRect(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
}

fun normRectToPdfUserSpace(rect: PdfRect, page: PDPage): PdfUserRect {
    val box = page.cropBox ?: page.mediaBox
    return normRectToPdfUserSpace(
        rect.x0, rect.y0, rect.x1, rect.y1,
        page.rotation, box.lowerLeftX, box.lowerLeftY, box.width, box.height,
    )
}

private class PageUserGeometry(
    val rotation: Int,
    val cropX: Float,
    val cropY: Float,
    val cropW: Float,
    val cropH: Float,
) {
    fun point(nx: Float, ny: Float): PdfUserPoint =
        normPointToPdfUser(nx, ny, rotation, cropX, cropY, cropW, cropH)

    fun rect(r: PdfRect): PdfUserRect =
        normRectToPdfUserSpace(r.x0, r.y0, r.x1, r.y1, rotation, cropX, cropY, cropW, cropH)

    companion object {
        fun of(page: PDPage): PageUserGeometry {
            val box = page.cropBox ?: page.mediaBox
            return PageUserGeometry(page.rotation, box.lowerLeftX, box.lowerLeftY, box.width, box.height)
        }
    }
}

// --------------------------------------------------------------- colors

data class RgbColor(val r: Float, val g: Float, val b: Float)

/** Parses `#RRGGBB` (or `#AARRGGBB`) into 0..1 RGB components; falls back to the default yellow. */
fun annotationColorRgb(hex: String): RgbColor {
    val clean = hex.trim().removePrefix("#")
    val value = when {
        clean.length == 6 -> clean.toLongOrNull(16)
        clean.length == 8 -> clean.substring(2).toLongOrNull(16)
        else -> null
    } ?: 0xFFD85AL
    return RgbColor(
        r = ((value shr 16) and 0xFF) / 255f,
        g = ((value shr 8) and 0xFF) / 255f,
        b = (value and 0xFF) / 255f,
    )
}

// ---------------------------------------------------------- public API

const val NOTE_MARKER_RADIUS_PT = 5f
private const val NOTE_MARKER_OUTER_RADIUS_PT = 6.2f
private const val NOTE_ANNOTATION_BOX_PT = 16f
private const val NOTE_TITLE = "Note"

fun exportAnnotatedPdf(input: File, annotations: List<LibraryAnnotation>, output: File) {
    if (sameFile(input, output)) {
        throw IllegalArgumentException("Output file must be different from the input PDF")
    }
    writeAtomically(output) { tmp ->
        Loader.loadPDF(input).use { doc ->
            applyAnnotations(doc, annotations)
            doc.save(tmp)
        }
    }
}

fun exportAnnotatedPdf(input: ByteArray, annotations: List<LibraryAnnotation>, output: File) {
    writeAtomically(output) { tmp ->
        Loader.loadPDF(input).use { doc ->
            applyAnnotations(doc, annotations)
            doc.save(tmp)
        }
    }
}

fun exportAnnotatedPdf(input: File, annotations: List<LibraryAnnotation>, output: OutputStream) {
    val bytes = renderExportedBytes(input, annotations)
    output.write(bytes)
    output.flush()
}

fun exportAnnotatedPdf(input: ByteArray, annotations: List<LibraryAnnotation>, output: OutputStream) {
    val bytes = renderExportedBytes(input, annotations)
    output.write(bytes)
    output.flush()
}

private fun renderExportedBytes(input: File, annotations: List<LibraryAnnotation>): ByteArray =
    Loader.loadPDF(input).use { doc ->
        applyAnnotations(doc, annotations)
        val out = ByteArrayOutputStream()
        doc.save(out)
        out.toByteArray()
    }

private fun renderExportedBytes(input: ByteArray, annotations: List<LibraryAnnotation>): ByteArray =
    Loader.loadPDF(input).use { doc ->
        applyAnnotations(doc, annotations)
        val out = ByteArrayOutputStream()
        doc.save(out)
        out.toByteArray()
    }

private fun sameFile(a: File, b: File): Boolean {
    val ca = runCatching { a.canonicalFile }.getOrElse { a.absoluteFile }
    val cb = runCatching { b.canonicalFile }.getOrElse { b.absoluteFile }
    return ca == cb
}

private fun writeAtomically(output: File, block: (File) -> Unit) {
    val target = output.absoluteFile
    val parent = target.parentFile ?: throw IOException("Output path has no parent directory: ${output.path}")
    if (!parent.exists() && !parent.mkdirs()) throw IOException("Cannot create output directory: ${parent.path}")
    val tmp = File.createTempFile(".onc-pdf-export-", ".tmp", parent)
    var moved = false
    try {
        block(tmp)
        if (!tmp.exists() || tmp.length() <= 0L) throw IOException("Export produced an empty PDF")
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        moved = true
    } finally {
        if (!moved || tmp.exists()) runCatching { tmp.delete() }
    }
}

// --------------------------------------------------------- overlay build

private fun applyAnnotations(doc: PDDocument, annotations: List<LibraryAnnotation>) {
    val pageCount = doc.numberOfPages
    if (pageCount <= 0) return
    val byPage = sortedAnnotations(annotations.filter { it.pageIndex in 0 until pageCount })
        .groupBy { it.pageIndex }
    if (byPage.isEmpty()) return

    val bookmarks = mutableListOf<Pair<Int, LibraryAnnotation>>()

    for (pageIndex in 0 until pageCount) {
        val pageAnns = byPage[pageIndex] ?: continue
        val page = doc.getPage(pageIndex)
        val geometry = PageUserGeometry.of(page)

        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            for (a in pageAnns) {
                val color = annotationColorRgb(a.color)
                val alpha = a.opacity.toFloat().let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f }
                when (a.kind) {
                    AnnotationKinds.HIGHLIGHT -> drawHighlight(cs, geometry, a, color, min(alpha, HIGHLIGHT_OPACITY.toFloat()))
                    AnnotationKinds.UNDERLINE -> drawTextLine(cs, geometry, a, color, alpha, underline = true)
                    AnnotationKinds.STRIKEOUT -> drawTextLine(cs, geometry, a, color, alpha, underline = false)
                    AnnotationKinds.INK -> drawInk(cs, geometry, a, color, alpha)
                    AnnotationKinds.NOTE -> drawNoteMarker(cs, geometry, a, color)
                    AnnotationKinds.BOOKMARK -> Unit
                    else -> Unit
                }
            }
        }

        for (a in pageAnns) {
            if (a.kind == AnnotationKinds.NOTE) addNoteAnnotation(page, geometry, a)
            if (a.kind == AnnotationKinds.BOOKMARK) bookmarks.add(pageIndex to a)
        }
    }

    if (bookmarks.isNotEmpty()) addBookmarksOutline(doc, bookmarks)
}

private fun drawHighlight(
    cs: PDPageContentStream,
    geometry: PageUserGeometry,
    a: LibraryAnnotation,
    color: RgbColor,
    alpha: Float,
) {
    val rects = parseRects(a.anchor)
    if (rects.isEmpty()) return
    cs.saveGraphicsState()
    try {
        applyAlpha(cs, alpha)
        cs.setNonStrokingColor(color.r, color.g, color.b)
        for (rect in rects) {
            val ur = geometry.rect(rect)
            if (ur.width <= 0f || ur.height <= 0f) continue
            cs.addRect(ur.x0, ur.y0, ur.width, ur.height)
            cs.fill()
        }
    } finally {
        cs.restoreGraphicsState()
    }
}

private fun drawTextLine(
    cs: PDPageContentStream,
    geometry: PageUserGeometry,
    a: LibraryAnnotation,
    color: RgbColor,
    alpha: Float,
    underline: Boolean,
) {
    val rects = parseRects(a.anchor)
    if (rects.isEmpty()) return
    val lineWidth = strokeWidthPt(a.width)
    cs.saveGraphicsState()
    try {
        applyAlpha(cs, alpha)
        cs.setStrokingColor(color.r, color.g, color.b)
        cs.setLineWidth(lineWidth)
        cs.setLineCapStyle(1)
        cs.setLineJoinStyle(1)
        for (rect in rects) {
            val y = if (underline) rect.y1 else rect.centerY
            val p0 = geometry.point(rect.x0, y)
            val p1 = geometry.point(rect.x1, y)
            cs.moveTo(p0.x, p0.y)
            cs.lineTo(p1.x, p1.y)
            cs.stroke()
        }
    } finally {
        cs.restoreGraphicsState()
    }
}

private fun drawInk(
    cs: PDPageContentStream,
    geometry: PageUserGeometry,
    a: LibraryAnnotation,
    color: RgbColor,
    alpha: Float,
) {
    val strokes = parseStrokes(a.anchor)
    if (strokes.isEmpty()) return
    val lineWidth = inkWidthPt(a.width)
    cs.saveGraphicsState()
    try {
        applyAlpha(cs, alpha)
        cs.setStrokingColor(color.r, color.g, color.b)
        cs.setLineWidth(lineWidth)
        cs.setLineCapStyle(1)
        cs.setLineJoinStyle(1)
        for (stroke in strokes) {
            if (stroke.size < 2) continue
            val first = geometry.point(stroke[0].x, stroke[0].y)
            cs.moveTo(first.x, first.y)
            for (i in 1 until stroke.size) {
                val p = geometry.point(stroke[i].x, stroke[i].y)
                cs.lineTo(p.x, p.y)
            }
            cs.stroke()
        }
    } finally {
        cs.restoreGraphicsState()
    }
}

private fun drawNoteMarker(
    cs: PDPageContentStream,
    geometry: PageUserGeometry,
    a: LibraryAnnotation,
    color: RgbColor,
) {
    val p = parseNotePoint(a.anchor) ?: return
    val c = geometry.point(p.x, p.y)
    val alpha = a.opacity.toFloat().let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f }
    cs.saveGraphicsState()
    try {
        applyAlpha(cs, alpha)
        cs.setNonStrokingColor(1f, 1f, 1f)
        fillCircle(cs, c.x, c.y, NOTE_MARKER_OUTER_RADIUS_PT)
        cs.setNonStrokingColor(color.r, color.g, color.b)
        fillCircle(cs, c.x, c.y, NOTE_MARKER_RADIUS_PT)
        cs.setStrokingColor(1f, 1f, 1f)
        cs.setLineWidth(1.4f)
        cs.setLineCapStyle(1)
        val r = NOTE_MARKER_RADIUS_PT
        cs.moveTo(c.x - r * 0.45f, c.y + r * 0.2f)
        cs.lineTo(c.x + r * 0.45f, c.y + r * 0.2f)
        cs.stroke()
        cs.moveTo(c.x - r * 0.45f, c.y - r * 0.2f)
        cs.lineTo(c.x, c.y - r * 0.2f)
        cs.stroke()
    } finally {
        cs.restoreGraphicsState()
    }
}

private fun addNoteAnnotation(page: PDPage, geometry: PageUserGeometry, a: LibraryAnnotation) {
    val p = parseNotePoint(a.anchor) ?: return
    val c = geometry.point(p.x, p.y)
    val color = annotationColorRgb(a.color)
    val annot = PDAnnotationText()
    val half = NOTE_ANNOTATION_BOX_PT / 2f
    annot.rectangle = PDRectangle(c.x - half, c.y - half, NOTE_ANNOTATION_BOX_PT, NOTE_ANNOTATION_BOX_PT)
    annot.contents = a.note
    annot.titlePopup = NOTE_TITLE
    annot.name = "Note"
    annot.setOpen(false)
    annot.color = PDColor(floatArrayOf(color.r, color.g, color.b), PDDeviceRGB.INSTANCE)
    page.annotations.add(annot)
}

private fun addBookmarksOutline(doc: PDDocument, bookmarks: List<Pair<Int, LibraryAnnotation>>) {
    val catalog = doc.documentCatalog
    val outline = catalog.documentOutline ?: PDDocumentOutline().also {
        catalog.documentOutline = it
    }
    outline.openNode()
    val totals = bookmarks.groupingBy { it.first }.eachCount()
    val seen = mutableMapOf<Int, Int>()
    for ((pageIndex, _) in bookmarks) {
        val seq = (seen[pageIndex] ?: 0) + 1
        seen[pageIndex] = seq
        val total = totals[pageIndex] ?: 1
        val title = if (total > 1) {
            "Bookmark p.${pageIndex + 1} ($seq)"
        } else {
            "Bookmark p.${pageIndex + 1}"
        }
        val item = PDOutlineItem()
        item.title = title
        val dest = PDPageFitDestination()
        dest.page = doc.getPage(pageIndex)
        item.destination = dest
        outline.addLast(item)
    }
}

private fun applyAlpha(cs: PDPageContentStream, alpha: Float) {
    val gs = PDExtendedGraphicsState()
    val a = alpha.coerceIn(0f, 1f)
    gs.setNonStrokingAlphaConstant(a)
    gs.setStrokingAlphaConstant(a)
    cs.setGraphicsStateParameters(gs)
}

private fun strokeWidthPt(width: Double): Float {
    val w = if (width.isFinite() && width > 0.0) width.toFloat() else DEFAULT_ANNOTATION_WIDTH.toFloat()
    return w.coerceAtLeast(1.2f)
}

private fun inkWidthPt(width: Double): Float {
    val w = if (width.isFinite() && width > 0.0) width.toFloat() else DEFAULT_ANNOTATION_WIDTH.toFloat()
    return w.coerceAtLeast(0.5f)
}

private fun fillCircle(cs: PDPageContentStream, cx: Float, cy: Float, radius: Float) {
    val k = 0.5522848f * radius
    cs.moveTo(cx + radius, cy)
    cs.curveTo(cx + radius, cy + k, cx + k, cy + radius, cx, cy + radius)
    cs.curveTo(cx - k, cy + radius, cx - radius, cy + k, cx - radius, cy)
    cs.curveTo(cx - radius, cy - k, cx - k, cy - radius, cx, cy - radius)
    cs.curveTo(cx + k, cy - radius, cx + radius, cy - k, cx + radius, cy)
    cs.closePath()
    cs.fill()
}

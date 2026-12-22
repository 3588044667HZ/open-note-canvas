package com.opennote.canvas.library

import android.content.Context
import com.opennote.canvas.core.AnnotationKinds
import com.opennote.canvas.core.LibraryAnnotation
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min

/**
 * Writes annotated PDF copies using PdfBox-Android 2.0.27.0 (PDFBox 2.x API), vector overlay:
 * page content streams are appended (original content/text stays untouched and extractable),
 * notes become visible drawn markers plus standard /Text annotations, bookmarks become outline items.
 * The input file is only read; the caller owns the output stream.
 */
object PdfAnnotatedExporter {

    private const val LINE_CAP_ROUND = 1
    private const val LINE_JOIN_ROUND = 1
    private const val NOTE_ICON_WHITE = 1f

    fun export(context: Context, inputPdf: File, annotations: List<LibraryAnnotation>, output: OutputStream) {
        PdfBoxResources.ensureInitialized(context)
        exportDocument(inputPdf, annotations, output, PdfBoxMemory.cacheBaseDir(context))
    }

    internal fun exportDocument(
        inputPdf: File,
        annotations: List<LibraryAnnotation>,
        output: OutputStream,
        tempBaseDir: File = PdfBoxMemory.defaultBaseDir(),
    ) {
        if (!inputPdf.isFile || inputPdf.length() <= 0L) throw IOException("PDF file is not available")
        val tempDir = PdfBoxMemory.newTempDir(tempBaseDir)
        try {
            FileInputStream(inputPdf).use { input ->
                PDDocument.load(input, PdfBoxMemory.memorySetting(tempDir)).use { doc ->
                    drawPageOverlays(doc, annotations)
                    addBookmarks(doc, annotations)
                    doc.save(output)
                    output.flush()
                }
            }
        } finally {
            PdfBoxMemory.deleteRecursively(tempDir)
        }
    }

    private fun drawPageOverlays(doc: PDDocument, annotations: List<LibraryAnnotation>) {
        val pageCount = doc.numberOfPages
        if (pageCount <= 0) return
        val byPage = annotations
            .filter { a ->
                val kind = a.kind.lowercase()
                a.pageIndex in 0 until pageCount && kind != AnnotationKinds.BOOKMARK
            }
            .groupBy { it.pageIndex }
        for ((pageIndex, list) in byPage) {
            val page = doc.getPage(pageIndex)
            val crop = page.cropBox ?: page.mediaBox
            if (crop == null || crop.width <= 0f || crop.height <= 0f) continue
            val rotation = PdfPageGeometry.normalizeRotation(page.rotation)
            val (displayW, displayH) = PdfPageGeometry.displaySize(crop.width, crop.height, rotation)
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                for (a in list) {
                    drawAnnotation(doc, page, cs, a, crop, rotation, displayW, displayH)
                }
            }
        }
    }

    private fun drawAnnotation(
        doc: PDDocument,
        page: PDPage,
        cs: PDPageContentStream,
        a: LibraryAnnotation,
        crop: PDRectangle,
        rotation: Int,
        displayW: Float,
        displayH: Float,
    ) {
        val llx = crop.lowerLeftX
        val lly = crop.lowerLeftY
        val urx = crop.upperRightX
        val ury = crop.upperRightY
        val rgb = PdfExportGeometry.rgb01(a.color)
        val alpha = PdfExportGeometry.opacity01(a.opacity)
        val widthPt = PdfExportGeometry.strokeWidthPt(a.width)

        when (a.kind.lowercase()) {
            AnnotationKinds.HIGHLIGHT -> {
                val rects = PdfAnnotationAnchors.parseRects(a.anchor)
                if (rects.isEmpty()) return
                val applied = applyAlpha(cs, alpha)
                cs.setNonStrokingColor(rgb[0], rgb[1], rgb[2])
                for (r in rects) {
                    val u = PdfExportGeometry.displayRectToPdfUserSpace(r, llx, lly, urx, ury, rotation) ?: continue
                    cs.addRect(u.x0, u.y0, u.width, u.height)
                }
                cs.fill()
                if (applied) resetAlpha(cs)
            }

            AnnotationKinds.UNDERLINE, AnnotationKinds.STRIKEOUT -> {
                val rects = PdfAnnotationAnchors.parseRects(a.anchor)
                if (rects.isEmpty()) return
                val strike = a.kind.lowercase() == AnnotationKinds.STRIKEOUT
                val applied = applyAlpha(cs, alpha)
                cs.setStrokingColor(rgb[0], rgb[1], rgb[2])
                cs.setLineWidth(PdfExportGeometry.strokeWidthPt(a.width, 1.2f))
                cs.setLineCapStyle(LINE_CAP_ROUND)
                var any = false
                for (r in rects) {
                    val y = if (strike) (r.y0 + r.y1) * 0.5f else r.y1
                    val p0 = PdfExportGeometry.displayPointToPdfUserSpace(
                        NormPoint(r.x0, y), llx, lly, urx, ury, rotation,
                    ) ?: continue
                    val p1 = PdfExportGeometry.displayPointToPdfUserSpace(
                        NormPoint(r.x1, y), llx, lly, urx, ury, rotation,
                    ) ?: continue
                    cs.moveTo(p0.x, p0.y)
                    cs.lineTo(p1.x, p1.y)
                    any = true
                }
                if (any) cs.stroke()
                if (applied) resetAlpha(cs)
            }

            AnnotationKinds.INK -> {
                val strokes = PdfAnnotationAnchors.parseStrokes(a.anchor)
                if (strokes.isEmpty()) return
                val applied = applyAlpha(cs, alpha)
                cs.setStrokingColor(rgb[0], rgb[1], rgb[2])
                cs.setLineWidth(widthPt)
                cs.setLineCapStyle(LINE_CAP_ROUND)
                cs.setLineJoinStyle(LINE_JOIN_ROUND)
                var any = false
                for (stroke in strokes) {
                    if (stroke.size < 2) continue
                    val mapped = stroke.map {
                        PdfExportGeometry.displayPointToPdfUserSpace(it, llx, lly, urx, ury, rotation)
                    }
                    if (mapped.any { it == null }) continue
                    val first = mapped[0]!!
                    cs.moveTo(first.x, first.y)
                    for (i in 1 until mapped.size) {
                        val p = mapped[i]!!
                        cs.lineTo(p.x, p.y)
                    }
                    any = true
                }
                if (any) cs.stroke()
                if (applied) resetAlpha(cs)
            }

            AnnotationKinds.NOTE -> {
                val p = PdfAnnotationAnchors.parseNoteAnchor(a.anchor) ?: return
                val center = PdfExportGeometry.displayPointToPdfUserSpace(p, llx, lly, urx, ury, rotation) ?: return
                val radius = (min(displayW, displayH) * 0.02f).coerceIn(4f, 12f)
                drawNoteMarker(cs, center, radius, rgb, alpha)
                addTextAnnotation(doc, page, a, p, radius, rgb, crop, rotation, displayW, displayH)
            }

            else -> Unit
        }
    }

    /** Returns true when an alpha graphics state (< 1) was set and must be reset to opaque. */
    private fun applyAlpha(cs: PDPageContentStream, alpha: Float): Boolean {
        if (alpha >= 0.999f) return false
        val gs = PDExtendedGraphicsState()
        gs.setStrokingAlphaConstant(alpha)
        gs.setNonStrokingAlphaConstant(alpha)
        cs.setGraphicsStateParameters(gs)
        return true
    }

    private fun resetAlpha(cs: PDPageContentStream) {
        val gs = PDExtendedGraphicsState()
        gs.setStrokingAlphaConstant(1f)
        gs.setNonStrokingAlphaConstant(1f)
        cs.setGraphicsStateParameters(gs)
    }

    private fun drawNoteMarker(
        cs: PDPageContentStream,
        center: NormPoint,
        radius: Float,
        rgb: FloatArray,
        alpha: Float,
    ) {
        val haloAlpha = alpha * 0.30f
        if (haloAlpha > 0.001f) {
            val applied = applyAlpha(cs, haloAlpha)
            cs.setNonStrokingColor(rgb[0], rgb[1], rgb[2])
            addCircle(cs, center.x, center.y, radius * 1.7f)
            cs.fill()
            if (applied) resetAlpha(cs)
        }

        val fillApplied = applyAlpha(cs, alpha)
        cs.setNonStrokingColor(rgb[0], rgb[1], rgb[2])
        addCircle(cs, center.x, center.y, radius)
        cs.fill()
        if (fillApplied) resetAlpha(cs)

        cs.setStrokingColor(NOTE_ICON_WHITE, NOTE_ICON_WHITE, NOTE_ICON_WHITE)
        cs.setLineWidth(max(1.2f, radius * 0.13f))
        cs.setLineCapStyle(LINE_CAP_ROUND)
        addCircle(cs, center.x, center.y, radius)
        cs.stroke()

        val lineW = max(1.2f, radius * 0.16f)
        cs.setLineWidth(lineW)
        val dx = radius * 0.45f
        val dy = radius * 0.22f
        cs.moveTo(center.x - dx, center.y + dy)
        cs.lineTo(center.x + dx, center.y + dy)
        cs.moveTo(center.x - dx, center.y - dy)
        cs.lineTo(center.x + dx * 0.45f, center.y - dy)
        cs.stroke()
    }

    private fun addCircle(cs: PDPageContentStream, cx: Float, cy: Float, r: Float) {
        val k = 0.5522848f * r
        cs.moveTo(cx + r, cy)
        cs.curveTo(cx + r, cy + k, cx + k, cy + r, cx, cy + r)
        cs.curveTo(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
        cs.curveTo(cx - r, cy - k, cx - k, cy - r, cx, cy - r)
        cs.curveTo(cx + k, cy - r, cx + r, cy - k, cx + r, cy)
        cs.closePath()
    }

    private fun addTextAnnotation(
        doc: PDDocument,
        page: PDPage,
        a: LibraryAnnotation,
        p: NormPoint,
        radius: Float,
        rgb: FloatArray,
        crop: PDRectangle,
        rotation: Int,
        displayW: Float,
        displayH: Float,
    ) {
        val rx = if (displayW > 0f) radius / displayW else 0f
        val ry = if (displayH > 0f) radius / displayH else 0f
        val markerRect = PdfAnnotationGeometry.normalizeRect(p.x - rx, p.y - ry, p.x + rx, p.y + ry) ?: return
        val u = PdfExportGeometry.displayRectToPdfUserSpace(
            markerRect, crop.lowerLeftX, crop.lowerLeftY, crop.upperRightX, crop.upperRightY, rotation,
        ) ?: return
        val text = a.note.trim().ifBlank { "Note" }
        try {
            val annot = PDAnnotationText()
            annot.setContents(text)
            annot.setName(PDAnnotationText.NAME_NOTE)
            annot.setPrinted(true)
            annot.setOpen(false)
            annot.setColor(PDColor(floatArrayOf(rgb[0], rgb[1], rgb[2]), PDDeviceRGB.INSTANCE))
            annot.setRectangle(PDRectangle(u.x0, u.y0, u.width, u.height))
            annot.cosObject.setString(COSName.T, "Note")
            annot.setSubject("Note")
            annot.setModifiedDate(Calendar.getInstance())
            page.annotations.add(annot)
        } catch (_: Throwable) {
            // The drawn marker above already keeps the note position visible; a failed standard
            // annotation object must not abort the whole export.
        }
    }

    private fun addBookmarks(doc: PDDocument, annotations: List<LibraryAnnotation>) {
        val pageCount = doc.numberOfPages
        if (pageCount <= 0) return
        val bookmarks = annotations
            .filter {
                it.kind.equals(AnnotationKinds.BOOKMARK, ignoreCase = true) &&
                    it.pageIndex in 0 until pageCount
            }
            .sortedWith(
                compareBy<LibraryAnnotation> { it.pageIndex }
                    .thenBy { it.createdAt.ifBlank { "\uFFFF" } }
                    .thenBy { it.id },
            )
        if (bookmarks.isEmpty()) return
        val catalog = doc.documentCatalog
        val outline = catalog.documentOutline ?: PDDocumentOutline().also { catalog.documentOutline = it }
        val perPage = HashMap<Int, Int>()
        for (b in bookmarks) {
            val count = (perPage[b.pageIndex] ?: 0) + 1
            perPage[b.pageIndex] = count
            val item = PDOutlineItem()
            item.title = PdfExportGeometry.bookmarkTitle(b.pageIndex + 1, count)
            item.setDestination(doc.getPage(b.pageIndex))
            outline.addLast(item)
        }
    }
}

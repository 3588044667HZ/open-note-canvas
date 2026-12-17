package data

import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

object PdfUtil {
    fun pageCount(bytes: ByteArray): Int = Loader.loadPDF(bytes).use { it.numberOfPages }

    fun pageSizePoints(bytes: ByteArray, pageIndex: Int): Pair<Float, Float> {
        Loader.loadPDF(bytes).use { doc ->
            val idx = pageIndex.coerceIn(0, maxOf(0, doc.numberOfPages - 1))
            val box = doc.getPage(idx).mediaBox
            val rotation = ((doc.getPage(idx).rotation % 360) + 360) % 360
            return if (rotation == 90 || rotation == 270) box.height to box.width else box.width to box.height
        }
    }

    /** Renders one PDF page to PNG bytes at ~96 DPI, clamped so very large pages stay memory-friendly. */
    fun renderPagePng(bytes: ByteArray, pageIndex: Int, dpi: Float = 96f): ByteArray {
        Loader.loadPDF(bytes).use { doc ->
            if (doc.numberOfPages <= 0) error("PDF has no pages")
            val idx = pageIndex.coerceIn(0, doc.numberOfPages - 1)
            val box = doc.getPage(idx).mediaBox
            val longSidePt = maxOf(box.width, box.height).coerceAtLeast(1f)
            var effectiveDpi = dpi
            val maxPixels = 2400f
            val projected = longSidePt * effectiveDpi / 72f
            if (projected > maxPixels) effectiveDpi = effectiveDpi * (maxPixels / projected)
            effectiveDpi = effectiveDpi.coerceAtLeast(24f)
            val image = PDFRenderer(doc).renderImageWithDPI(idx, effectiveDpi, ImageType.RGB)
            val out = ByteArrayOutputStream()
            ImageIO.write(image, "png", out)
            return out.toByteArray()
        }
    }

    private fun safeText(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when {
                ch == '\n' || ch == '\t' -> sb.append(ch)
                ch.code in 32..255 || ch == '\u2022' -> sb.append(ch)
                else -> sb.append('?')
            }
        }
        return sb.toString()
    }

    private fun wrapLines(text: String, maxWidth: Float, fontSize: Float, font: PDType1Font): List<String> {
        val out = mutableListOf<String>()
        for (rawLine in text.split('\n')) {
            val line = safeText(rawLine)
            if (line.isEmpty()) {
                out.add("")
                continue
            }
            val sb = StringBuilder()
            for (ch in line) {
                val candidate = if (sb.isEmpty()) ch.toString() else sb.toString() + ch
                val width = runCatching { font.getStringWidth(candidate) / 1000f * fontSize }.getOrElse { 0f }
                if (width > maxWidth && sb.isNotEmpty()) {
                    out.add(sb.toString())
                    sb.setLength(0)
                    sb.append(ch)
                } else {
                    sb.append(ch)
                }
            }
            if (sb.isNotEmpty()) out.add(sb.toString())
        }
        return out
    }

    private fun drawTextBlock(
        cs: PDPageContentStream,
        text: String,
        x: Float,
        topY: Float, // pdf coordinate of the top edge of the text block
        maxWidth: Float,
        maxHeight: Float,
        fontSize: Float,
        color: Rgb,
        bold: Boolean = false,
        italic: Boolean = false,
        underline: Boolean = false,
        highlight: String = "",
    ) {
        if (text.isBlank() || maxWidth <= 2f || maxHeight <= 2f) return
        val fontName = when {
            bold && italic -> Standard14Fonts.FontName.HELVETICA_BOLD_OBLIQUE
            bold -> Standard14Fonts.FontName.HELVETICA_BOLD
            italic -> Standard14Fonts.FontName.HELVETICA_OBLIQUE
            else -> Standard14Fonts.FontName.HELVETICA
        }
        val font = PDType1Font(fontName)
        val lineHeight = fontSize * 1.3f
        val lines = wrapLines(text, maxWidth, fontSize, font)
        val maxLines = maxOf(1, (maxHeight / lineHeight).toInt())
        val drawnLines = lines.take(maxLines)
        fun lineWidth(line: String): Float =
            runCatching { font.getStringWidth(line) / 1000f * fontSize }.getOrDefault(0f).coerceAtMost(maxWidth)
        cs.saveGraphicsState()
        if (highlight.isNotBlank()) {
            val cleaned = highlight.trim().removePrefix("#")
            val transparent = cleaned.length == 8 && cleaned.substring(0, 2).equals("00", ignoreCase = true)
            if (!transparent) {
                val hr = hexToRgb(highlight, Rgb(1f, 1f, 0f))
                cs.setNonStrokingColor(hr.r, hr.g, hr.b)
                for ((i, line) in drawnLines.withIndex()) {
                    if (line.isEmpty()) continue
                    val w = lineWidth(line)
                    if (w > 0f) {
                        val lineTop = topY - i * lineHeight
                        cs.addRect(x, lineTop - lineHeight, w, lineHeight)
                        cs.fill()
                    }
                }
            }
        }
        cs.setNonStrokingColor(color.r, color.g, color.b)
        cs.beginText()
        cs.setFont(font, fontSize)
        cs.setLeading(lineHeight)
        cs.newLineAtOffset(x, topY - fontSize)
        var count = 0
        for (line in lines) {
            if (count >= maxLines) break
            if (count > 0) cs.newLineAtOffset(0f, -lineHeight)
            if (line.isNotEmpty()) {
                runCatching { cs.showText(line) }
            }
            count++
        }
        cs.endText()
        if (underline) {
            cs.setStrokingColor(color.r, color.g, color.b)
            cs.setLineWidth((fontSize * 0.06f).coerceAtLeast(0.5f))
            for ((i, line) in drawnLines.withIndex()) {
                if (line.isEmpty()) continue
                val w = lineWidth(line)
                if (w <= 0f) continue
                val baselineY = topY - fontSize - i * lineHeight
                val underlineY = baselineY - fontSize * 0.12f
                cs.moveTo(x, underlineY)
                cs.lineTo(x + w, underlineY)
                cs.stroke()
            }
        }
        cs.restoreGraphicsState()
    }

    private fun drawTablePdf(cs: PDPageContentStream, payload: TablePayload, rect: com.opennote.canvas.core.RectI, worldH: Float) {
        val p = payload.normalized()
        val colEdges = FloatArray(p.cols + 1)
        for (i in 0 until p.cols) colEdges[i + 1] = colEdges[i] + (p.columns[i].width / 1.0).toFloat()
        val rowEdges = FloatArray(p.rows + 1)
        for (i in 0 until p.rows) rowEdges[i + 1] = rowEdges[i] + p.rowHeights[i].toFloat()
        val originX = rect.x.toFloat()
        val originY = rect.y.toFloat()
        val totalW = colEdges[p.cols]
        val totalH = rowEdges[p.rows]
        val cellMap = p.cells.associateBy { it.r to it.c }
        val baseColor = hexToRgb(p.color)
        cs.saveGraphicsState()
        cs.addRect(originX, worldH - (originY + totalH), totalW, totalH)
        cs.clip()
        for (r in 0 until p.rows) {
            for (c in 0 until p.cols) {
                val cell = cellMap[r to c]
                val style = cell?.style ?: CellStyle(color = "")
                val fillHex = when {
                    style.fill.isNotBlank() -> style.fill
                    r == 0 -> p.fills.header
                    else -> p.fills.body
                }
                val x = originX + colEdges[c]
                val yBottom = worldH - (originY + rowEdges[r + 1])
                val cw = colEdges[c + 1] - colEdges[c]
                val ch = rowEdges[r + 1] - rowEdges[r]
                if (fillHex.isNotBlank()) {
                    val rgb = hexToRgb(fillHex, Rgb(1f, 1f, 1f))
                    cs.setNonStrokingColor(rgb.r, rgb.g, rgb.b)
                    cs.addRect(x, yBottom, cw, ch)
                    cs.fill()
                }
                val text = cell?.text ?: ""
                if (text.isNotEmpty()) {
                    val pad = 6f
                    val innerW = cw - 2f * pad
                    val innerH = ch - 2f * pad
                    if (innerW > 2f && innerH > 2f) {
                        val cellRgb = if (style.color.isNotBlank()) hexToRgb(style.color, baseColor) else baseColor
                        val topPdfY = worldH - (originY + rowEdges[r]) - pad
                        drawTextBlock(
                            cs = cs,
                            text = text,
                            x = x + pad,
                            topY = topPdfY,
                            maxWidth = innerW,
                            maxHeight = innerH,
                            fontSize = p.fontSize.toFloat(),
                            color = cellRgb,
                            bold = r == 0 || style.bold,
                            italic = style.italic,
                        )
                    }
                }
            }
        }
        val borderRgb = hexToRgb(p.borders.color, Rgb(0.61f, 0.64f, 0.69f))
        cs.setStrokingColor(borderRgb.r, borderRgb.g, borderRgb.b)
        cs.setLineWidth(p.borders.width.toFloat().coerceAtLeast(0.5f))
        if (p.borders.style == "dashed") {
            runCatching { cs.setLineDashPattern(floatArrayOf(5f, 3f), 0f) }
        }
        val topPdf = worldH - originY
        val bottomPdf = worldH - (originY + totalH)
        for (c in 0..p.cols) {
            val x = originX + colEdges[c]
            cs.moveTo(x, bottomPdf)
            cs.lineTo(x, topPdf)
            cs.stroke()
        }
        for (r in 0..p.rows) {
            val y = worldH - (originY + rowEdges[r])
            cs.moveTo(originX, y)
            cs.lineTo(originX + totalW, y)
            cs.stroke()
        }
        cs.restoreGraphicsState()
    }

    private fun roundRectPath(cs: PDPageContentStream, x: Float, y: Float, w: Float, h: Float, radius: Float) {
        val r = radius.coerceIn(0f, min(w, h) / 2f)
        val c = r * 0.45f
        cs.moveTo(x + r, y)
        cs.lineTo(x + w - r, y)
        cs.curveTo(x + w - c, y, x + w, y + c, x + w, y + r)
        cs.lineTo(x + w, y + h - r)
        cs.curveTo(x + w, y + h - c, x + w - c, y + h, x + w - r, y + h)
        cs.lineTo(x + r, y + h)
        cs.curveTo(x + c, y + h, x, y + h - c, x, y + h - r)
        cs.lineTo(x, y + r)
        cs.curveTo(x, y + c, x + c, y, x + r, y)
        cs.closePath()
    }

    private fun drawChecklistBoxPdf(
        cs: PDPageContentStream,
        originX: Float,
        cursorTop: Float,
        lineHeight: Float,
        checked: Boolean,
        color: Rgb,
    ) {
        val box = 16f
        val bx = originX + 1f
        val by = cursorTop - (lineHeight + box) / 2f
        cs.saveGraphicsState()
        cs.setStrokingColor(color.r, color.g, color.b)
        cs.setNonStrokingColor(color.r, color.g, color.b)
        cs.setLineWidth(1.8f)
        roundRectPath(cs, bx, by, box, box, 3f)
        cs.stroke()
        if (checked) {
            cs.setLineWidth(2.2f)
            cs.setLineCapStyle(1)
            cs.setLineJoinStyle(1)
            cs.moveTo(bx + box * 0.22f, by + box * 0.48f)
            cs.lineTo(bx + box * 0.43f, by + box * 0.26f)
            cs.lineTo(bx + box * 0.80f, by + box * 0.72f)
            cs.stroke()
        }
        cs.restoreGraphicsState()
    }

    private fun drawListPdf(cs: PDPageContentStream, payload: ListPayload, rect: com.opennote.canvas.core.RectI, worldH: Float) {
        val originX = rect.x.toFloat()
        val originY = rect.y.toFloat()
        val w = rect.w.toFloat()
        val h = rect.h.toFloat()
        if (w <= 2f || h <= 2f) return
        val color = hexToRgb(payload.color)
        val fontSize = payload.fontSize.toFloat().coerceAtLeast(1f)
        val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
        val lineHeight = fontSize * 1.35f
        val spacing = payload.itemSpacing.toFloat()
        val markerW = 26f
        val textW = (w - markerW).coerceAtLeast(1f)
        val topPdf = worldH - originY
        val bottomPdf = worldH - (originY + h)
        val totalH = h
        cs.saveGraphicsState()
        cs.addRect(originX, bottomPdf, w, h)
        cs.clip()
        var cursorTop = topPdf
        for ((idx, item) in payload.items.withIndex()) {
            val usedTop = topPdf - cursorTop
            val available = totalH - usedTop
            if (available <= 1f) break
            val lines = if (item.isEmpty()) listOf("") else wrapLines(item, textW, fontSize, font)
            val itemHeight = maxOf(1, lines.size) * lineHeight
            if (payload.listStyle == "checklist") {
                drawChecklistBoxPdf(cs, originX, cursorTop, lineHeight, payload.checked.getOrNull(idx) == true, color)
            } else {
                val marker = if (payload.listStyle == "numbered") "${idx + 1}." else "•"
                drawTextBlock(cs, safeText(marker), originX, cursorTop, markerW, available.coerceAtMost(itemHeight + 2f), fontSize, color)
            }
            drawTextBlock(cs, item, originX + markerW, cursorTop, textW, available, fontSize, color)
            cursorTop -= itemHeight + spacing
        }
        cs.restoreGraphicsState()
    }

    private fun ellipsePath(cs: PDPageContentStream, x: Float, y: Float, w: Float, h: Float) {
        val k = 0.5522848f
        val cx = x + w / 2f
        val cy = y + h / 2f
        val rx = w / 2f
        val ry = h / 2f
        cs.moveTo(cx - rx, cy)
        cs.curveTo(cx - rx, cy + ry * k, cx - rx * k, cy + ry, cx, cy + ry)
        cs.curveTo(cx + rx * k, cy + ry, cx + rx, cy + ry * k, cx + rx, cy)
        cs.curveTo(cx + rx, cy - ry * k, cx + rx * k, cy - ry, cx, cy - ry)
        cs.curveTo(cx - rx * k, cy - ry, cx - rx, cy - ry * k, cx - rx, cy)
        cs.closePath()
    }

    /**
     * Draws a shape payload inside the PDF-space rect (x = left, y = bottom, w, h).
     * World tlbr line runs top-left -> bottom-right; trbl runs top-right -> bottom-left.
     */
    private fun drawShapePdf(cs: PDPageContentStream, payload: ShapePayload, x: Float, y: Float, w: Float, h: Float) {
        val stroke = hexToRgb(payload.stroke)
        val fillRgb = payload.fill?.let { hexToRgb(it) }
        val shape = payload.shape

        if (shape == "line" || shape == "arrow") {
            val trbl = payload.direction == "trbl"
            val sx = if (trbl) x + w else x
            val sy = y + h
            val ex = if (trbl) x else x + w
            val ey = y
            cs.saveGraphicsState()
            cs.setStrokingColor(stroke.r, stroke.g, stroke.b)
            cs.setLineWidth(payload.strokeWidth.toFloat().coerceAtLeast(0.5f))
            cs.setLineCapStyle(1)
            cs.moveTo(sx, sy)
            cs.lineTo(ex, ey)
            cs.stroke()
            if (shape == "arrow") {
                val dx = ex - sx
                val dy = ey - sy
                val len = kotlin.math.sqrt(dx * dx + dy * dy)
                if (len > 0.001f) {
                    val ux = dx / len
                    val uy = dy / len
                    val scale = (payload.strokeWidth.toFloat() / 2.5f).coerceAtLeast(0.6f)
                    val headLen = min(12f * scale, len * 0.55f)
                    val headHalf = headLen * 0.5f
                    val baseX = ex - ux * headLen
                    val baseY = ey - uy * headLen
                    val px = -uy
                    val py = ux
                    cs.setNonStrokingColor(stroke.r, stroke.g, stroke.b)
                    cs.moveTo(ex, ey)
                    cs.lineTo(baseX + px * headHalf, baseY + py * headHalf)
                    cs.lineTo(baseX - px * headHalf, baseY - py * headHalf)
                    cs.closePath()
                    cs.fill()
                }
            }
            cs.restoreGraphicsState()
            return
        }

        fun emitPath() {
            when (shape) {
                "ellipse" -> ellipsePath(cs, x, y, w, h)
                "triangle" -> {
                    cs.moveTo(x + w / 2f, y + h)
                    cs.lineTo(x + w, y)
                    cs.lineTo(x, y)
                    cs.closePath()
                }
                "diamond" -> {
                    cs.moveTo(x + w / 2f, y + h)
                    cs.lineTo(x + w, y + h / 2f)
                    cs.lineTo(x + w / 2f, y)
                    cs.lineTo(x, y + h / 2f)
                    cs.closePath()
                }
                "star" -> {
                    val cx = x + w / 2f
                    val cy = y + h / 2f
                    val rx = w / 2f
                    val ry = h / 2f
                    for (i in 0 until 10) {
                        val angle = Math.PI / 2.0 + i * Math.PI / 5.0
                        val radius = if (i % 2 == 0) 1.0 else 0.382
                        val px = cx + (cos(angle) * radius * rx).toFloat()
                        val py = cy + (sin(angle) * radius * ry).toFloat()
                        if (i == 0) cs.moveTo(px, py) else cs.lineTo(px, py)
                    }
                    cs.closePath()
                }
                else -> cs.addRect(x, y, w, h)
            }
        }
        cs.saveGraphicsState()
        if (fillRgb != null) {
            cs.setNonStrokingColor(fillRgb.r, fillRgb.g, fillRgb.b)
            emitPath()
            cs.fill()
        }
        cs.setStrokingColor(stroke.r, stroke.g, stroke.b)
        cs.setLineWidth(payload.strokeWidth.toFloat().coerceAtLeast(0.5f))
        emitPath()
        cs.stroke()
        cs.restoreGraphicsState()
    }

    /**
     * Exports a notebook to a PDF at [dest].
     * [assetBytes] maps asset sha256 -> raw bytes; [backgroundSize] optionally overrides the world frame size
     * for pages with a background image (world units -> PDF points 1:1).
     */
    fun exportNotebookPdf(
        notebookTitle: String,
        pages: List<com.opennote.canvas.core.CanvasPage>,
        assetBytes: (String) -> ByteArray?,
        assetPixelSize: (String) -> Pair<Int, Int>,
        dest: java.io.File,
    ) {
        val defaultW = 842f
        val defaultH = 595f
        PDDocument().use { doc ->
            val visiblePages = pages.filter { !it.deleted }
            if (visiblePages.isEmpty()) {
                doc.addPage(PDPage(PDRectangle(defaultW, defaultH)))
            }
            for (page in visiblePages) {
                val bgSha = page.backgroundAssetId
                val bgBytes = bgSha?.let { assetBytes(it) }
                val bgDims = bgSha?.let { assetPixelSize(it) }
                val worldW: Float
                val worldH: Float
                if (bgDims != null && bgDims.first > 0 && bgDims.second > 0) {
                    worldW = bgDims.first * 0.75f
                    worldH = bgDims.second * 0.75f
                } else {
                    worldW = defaultW
                    worldH = defaultH
                }
                val pdPage = PDPage(PDRectangle(worldW, worldH))
                doc.addPage(pdPage)
                PDPageContentStream(doc, pdPage).use { cs ->
                    cs.saveGraphicsState()
                    cs.addRect(0f, 0f, worldW, worldH)
                    cs.clip()
                    cs.setNonStrokingColor(1f, 1f, 1f)
                    cs.addRect(0f, 0f, worldW, worldH)
                    cs.fill()
                    if (bgBytes != null) {
                        runCatching {
                            val img = PDImageXObject.createFromByteArray(doc, bgBytes, "bg")
                            cs.drawImage(img, 0f, 0f, worldW, worldH)
                        }
                    }
                    val objects = com.opennote.canvas.core.sortObjectsByZ(page.objects.filter { !it.deleted })
                    for (obj in objects) {
                        val rect = obj.rect
                        when (obj.kind) {
                            com.opennote.canvas.core.ObjectKind.STROKE -> {
                                val payload = PayloadCodec.stroke(obj.payloadJson)
                                val pts = payload.points
                                if (pts.size >= 2) {
                                    val rgb = hexToRgb(payload.color)
                                    cs.setStrokingColor(rgb.r, rgb.g, rgb.b)
                                    cs.setLineWidth(payload.width.toFloat().coerceAtLeast(0.5f))
                                    cs.setLineCapStyle(1)
                                    cs.setLineJoinStyle(1)
                                    cs.moveTo(pts[0].x.toFloat(), worldH - pts[0].y.toFloat())
                                    for (i in 1 until pts.size) {
                                        cs.lineTo(pts[i].x.toFloat(), worldH - pts[i].y.toFloat())
                                    }
                                    cs.stroke()
                                } else if (pts.size == 1) {
                                    val rgb = hexToRgb(payload.color)
                                    cs.setNonStrokingColor(rgb.r, rgb.g, rgb.b)
                                    val r = (payload.width / 2.0).toFloat().coerceAtLeast(0.5f)
                                    ellipsePath(cs, pts[0].x.toFloat() - r, worldH - pts[0].y.toFloat() - r, r * 2, r * 2)
                                    cs.fill()
                                }
                            }
                            com.opennote.canvas.core.ObjectKind.TEXT -> {
                                if (rect != null) {
                                    val list = PayloadCodec.list(obj.payloadJson)
                                    if (list != null) {
                                        drawListPdf(cs, list, rect, worldH)
                                    } else {
                                        val payload = PayloadCodec.text(obj.payloadJson)
                                        val rgb = hexToRgb(payload.color)
                                        drawTextBlock(
                                            cs, payload.text,
                                            rect.x.toFloat(), worldH - rect.y.toFloat(),
                                            rect.w.toFloat(), rect.h.toFloat(),
                                            payload.fontSize.toFloat(), rgb,
                                            bold = payload.bold,
                                            italic = payload.italic,
                                            underline = payload.underline,
                                            highlight = payload.highlight,
                                        )
                                    }
                                }
                            }
                            com.opennote.canvas.core.ObjectKind.TABLE -> {
                                if (rect != null) {
                                    val payload = PayloadCodec.table(obj.payloadJson) ?: defaultTablePayload()
                                    drawTablePdf(cs, payload, rect, worldH)
                                }
                            }
                            com.opennote.canvas.core.ObjectKind.STICKY -> {
                                if (rect != null) {
                                    val payload = PayloadCodec.sticky(obj.payloadJson)
                                    val bg = hexToRgb(payload.color, Rgb(1f, 0.95f, 0.66f))
                                    val fg = hexToRgb(payload.textColor)
                                    cs.setNonStrokingColor(bg.r, bg.g, bg.b)
                                    cs.addRect(rect.x.toFloat(), worldH - (rect.y + rect.h).toFloat(), rect.w.toFloat(), rect.h.toFloat())
                                    cs.fill()
                                    drawTextBlock(
                                        cs, payload.text,
                                        rect.x.toFloat() + 10f, worldH - rect.y.toFloat() - 8f,
                                        (rect.w - 20).toFloat(), (rect.h - 16).toFloat(),
                                        15f, fg,
                                    )
                                }
                            }
                            com.opennote.canvas.core.ObjectKind.SHAPE -> {
                                if (rect != null) {
                                    val payload = PayloadCodec.shape(obj.payloadJson)
                                    val x = rect.x.toFloat()
                                    val y = worldH - (rect.y + rect.h).toFloat()
                                    val w = rect.w.toFloat()
                                    val h = rect.h.toFloat()
                                    drawShapePdf(cs, payload, x, y, w, h)
                                }
                            }
                            com.opennote.canvas.core.ObjectKind.IMAGE -> {
                                val sha = obj.asset?.sha256
                                val bytes = sha?.let { assetBytes(it) }
                                if (rect != null && bytes != null) {
                                    runCatching {
                                        val img = PDImageXObject.createFromByteArray(doc, bytes, "img")
                                        cs.drawImage(img, rect.x.toFloat(), worldH - (rect.y + rect.h).toFloat(), rect.w.toFloat(), rect.h.toFloat())
                                    }
                                }
                            }
                            else -> Unit
                        }
                    }
                    cs.restoreGraphicsState()
                }
            }
            dest.parentFile?.mkdirs()
            doc.save(dest)
        }
    }
}

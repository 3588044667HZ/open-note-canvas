package data

import org.apache.poi.EncryptedDocumentException
import org.apache.poi.sl.usermodel.PaintStyle
import org.apache.poi.sl.usermodel.ShapeType
import org.apache.poi.sl.usermodel.TextParagraph
import org.apache.poi.xslf.usermodel.XMLSlideShow
import org.apache.poi.xslf.usermodel.XSLFAutoShape
import org.apache.poi.xslf.usermodel.XSLFConnectorShape
import org.apache.poi.xslf.usermodel.XSLFGraphicFrame
import org.apache.poi.xslf.usermodel.XSLFGroupShape
import org.apache.poi.xslf.usermodel.XSLFPictureShape
import org.apache.poi.xslf.usermodel.XSLFShape
import org.apache.poi.xslf.usermodel.XSLFSimpleShape
import org.apache.poi.xslf.usermodel.XSLFSlide
import org.apache.poi.xslf.usermodel.XSLFTable
import org.apache.poi.xslf.usermodel.XSLFTextParagraph
import org.apache.poi.xslf.usermodel.XSLFTextRun
import org.apache.poi.xslf.usermodel.XSLFTextShape
import org.apache.poi.xslf.usermodel.XSLFTextBox
import java.awt.Color as AwtColor
import java.io.ByteArrayInputStream
import java.io.InputStream
import javax.imageio.ImageIO

class PptxParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

enum class PptxAlignment { LEFT, CENTER, RIGHT, JUSTIFY }

enum class PptxSimpleType { RECT, ROUND_RECT, ELLIPSE, LINE, TRIANGLE, DIAMOND, STAR, ARROW }

data class PptxRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val fontSizePt: Float? = null,
    val color: Int? = null,
    val fontFamily: String? = null,
    val hyperlinkUrl: String? = null,
)

data class PptxParagraph(
    val runs: List<PptxRun> = emptyList(),
    val alignment: PptxAlignment = PptxAlignment.LEFT,
    val level: Int = 0,
    val bullet: String? = null,
) {
    val text: String get() = runs.joinToString("") { it.text }
}

/** Anchor relative to the slide size (0..1 fractions); shapes may extend beyond the slide and are clipped when rendered. */
data class PptxAnchor(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = x + width
    val bottom: Float get() = y + height
    val isFinite: Boolean get() = x.isFinite() && y.isFinite() && width.isFinite() && height.isFinite()
    val isRenderable: Boolean get() = isFinite && width > 0f && height > 0f

    fun isWithinSlide(tolerance: Float = 0.001f): Boolean =
        isFinite && x >= -tolerance && y >= -tolerance && right <= 1f + tolerance && bottom <= 1f + tolerance
}

data class PptxTableCell(
    val paragraphs: List<PptxParagraph> = emptyList(),
    val fillColor: Int? = null,
) {
    val text: String get() = paragraphs.joinToString("\n") { it.text }.trim()
    val runs: List<PptxRun> get() = paragraphs.flatMap { it.runs }
}

data class PptxTableRow(val cells: List<PptxTableCell> = emptyList())

sealed interface PptxShape {
    val anchor: PptxAnchor

    data class Text(
        override val anchor: PptxAnchor,
        val paragraphs: List<PptxParagraph> = emptyList(),
        val fillColor: Int? = null,
        val lineColor: Int? = null,
        val lineWidthPt: Float? = null,
        val simpleType: PptxSimpleType? = null,
    ) : PptxShape {
        val text: String get() = paragraphs.joinToString("\n") { it.text }
    }

    data class Picture(
        override val anchor: PptxAnchor,
        val bytes: ByteArray,
        val mime: String,
        val pixelWidth: Int,
        val pixelHeight: Int,
        val cropLeft: Float = 0f,
        val cropTop: Float = 0f,
        val cropRight: Float = 0f,
        val cropBottom: Float = 0f,
    ) : PptxShape

    data class Table(
        override val anchor: PptxAnchor,
        val rows: List<PptxTableRow> = emptyList(),
        val columnWidths: List<Float> = emptyList(),
        val rowHeights: List<Float> = emptyList(),
    ) : PptxShape

    data class Simple(
        override val anchor: PptxAnchor,
        val type: PptxSimpleType = PptxSimpleType.RECT,
        val fillColor: Int? = null,
        val lineColor: Int? = null,
        val lineWidthPt: Float = 1f,
    ) : PptxShape
}

data class PptxSlide(
    val backgroundColor: Int? = null,
    val shapes: List<PptxShape> = emptyList(),
)

data class PptxDocument(
    val slideWidth: Float,
    val slideHeight: Float,
    val slides: List<PptxSlide> = emptyList(),
) {
    val slideCount: Int get() = slides.size
    val isEmpty: Boolean get() = slides.isEmpty()
    val aspectRatio: Float get() = if (slideHeight > 0f && slideHeight.isFinite()) slideWidth / slideHeight else 4f / 3f
}

/**
 * Client-side .pptx parser built on Apache POI XSLF (XMLSlideShow). Reads the OOXML deck into a
 * Compose-friendly model; it never fetches external content, runs macros/scripts or opens hyperlinks.
 * Slide size and anchors: slideWidth/slideHeight are in points (POI page size), shape anchors are
 * normalized 0..1 fractions of the slide dimensions.
 */
object PptxPreview {
    const val MAX_PREVIEW_BYTES: Long = 50L * 1024 * 1024
    const val MAX_SLIDES: Int = 200
    const val MAX_SHAPES_PER_SLIDE: Int = 500
    const val MAX_TOTAL_SHAPES: Int = 5000
    const val MAX_GROUP_DEPTH: Int = 8
    const val MAX_TABLE_ROWS: Int = 100
    const val MAX_TABLE_COLS: Int = 50
    const val MAX_PARAGRAPHS: Int = 200
    const val MAX_RUNS_PER_PARAGRAPH: Int = 200
    const val MAX_IMAGE_BYTES: Int = 20 * 1024 * 1024

    const val TOO_LARGE_MESSAGE: String = "Presentation is too large to preview online (over 50 MB). Please download it instead."
    const val EMPTY_BYTES_MESSAGE: String = "Presentation is empty or corrupted: no content"
    const val PROTECTED_OR_LEGACY_MESSAGE: String =
        "This presentation is password-protected, encrypted, or in a legacy binary format (.ppt) and cannot be previewed. Please download it instead."
    const val EMPTY_PRESENTATION_MESSAGE: String = "(Empty presentation)"
    const val BLANK_SLIDE_MESSAGE: String = "This slide has no visible content"

    private const val DEFAULT_SLIDE_WIDTH_PT = 720f
    private const val DEFAULT_SLIDE_HEIGHT_PT = 540f
    fun parse(bytes: ByteArray, maxSlides: Int = MAX_SLIDES): PptxDocument {
        if (bytes.isEmpty()) throw PptxParseException(EMPTY_BYTES_MESSAGE)
        if (bytes.size.toLong() > MAX_PREVIEW_BYTES) throw PptxParseException(TOO_LARGE_MESSAGE)
        if (looksLikeOle2(bytes)) throw PptxParseException(PROTECTED_OR_LEGACY_MESSAGE)
        return parse(ByteArrayInputStream(bytes), maxSlides)
    }

    fun parse(input: InputStream, maxSlides: Int = MAX_SLIDES): PptxDocument {
        try {
            XMLSlideShow(input).use { show ->
                return parseShow(show, maxSlides)
            }
        } catch (e: PptxParseException) {
            throw e
        } catch (e: Throwable) {
            if (isProtectedError(e)) {
                throw PptxParseException(PROTECTED_OR_LEGACY_MESSAGE, e)
            }
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            throw PptxParseException("Could not parse presentation (corrupted or not a valid .pptx): $detail", e)
        }
    }

    private fun looksLikeOle2(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        val magic = intArrayOf(0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1)
        return magic.indices.all { (bytes[it].toInt() and 0xFF) == magic[it] }
    }

    private fun isProtectedError(e: Throwable): Boolean {
        if (e is EncryptedDocumentException) return true
        val cls = e.javaClass.simpleName.lowercase()
        if (cls.contains("encrypt")) return true
        val msg = e.message?.lowercase().orEmpty()
        return msg.contains("encrypt") || msg.contains("password")
    }

    // ------------------------------------------------------------------ parse

    private class ParseCtx(
        val slideWidth: Float,
        val slideHeight: Float,
        val maxShapes: Int,
    ) {
        val shapes = ArrayList<PptxShape>()
    }

    private data class RectF(val x: Float, val y: Float, val w: Float, val h: Float)

    private data class Transform(
        val scaleX: Float = 1f,
        val scaleY: Float = 1f,
        val tx: Float = 0f,
        val ty: Float = 0f,
    ) {
        fun apply(r: RectF): RectF = RectF(r.x * scaleX + tx, r.y * scaleY + ty, r.w * scaleX, r.h * scaleY)

        /** Returns [outer] applied after this transform (this maps child -> parent, outer maps parent -> slide). */
        fun andThen(outer: Transform): Transform = Transform(
            scaleX = scaleX * outer.scaleX,
            scaleY = scaleY * outer.scaleY,
            tx = tx * outer.scaleX + outer.tx,
            ty = ty * outer.scaleY + outer.ty,
        )

        companion object {
            val Identity = Transform()
        }
    }

    private fun parseShow(show: XMLSlideShow, maxSlides: Int): PptxDocument {
        val pageSize = runCatching { show.pageSize }.getOrNull()
        val slideW = pageSize?.width?.toFloat()?.takeIf { it > 0f && it.isFinite() } ?: DEFAULT_SLIDE_WIDTH_PT
        val slideH = pageSize?.height?.toFloat()?.takeIf { it > 0f && it.isFinite() } ?: DEFAULT_SLIDE_HEIGHT_PT
        val slides = runCatching { show.slides }.getOrNull().orEmpty()
        val cap = maxSlides.coerceIn(0, MAX_SLIDES)
        val limit = minOf(slides.size, cap)
        val out = ArrayList<PptxSlide>(limit)
        var totalShapes = 0
        for (i in 0 until limit) {
            val slide = slides[i]
            val bg = runCatching { backgroundColor(slide) }.getOrNull()
            val budget = (minOf(MAX_SHAPES_PER_SLIDE, MAX_TOTAL_SHAPES - totalShapes)).coerceAtLeast(0)
            val ctx = ParseCtx(slideW, slideH, budget)
            runCatching { parseContainer(slide, ctx, Transform.Identity, 0) }
            totalShapes += ctx.shapes.size
            out.add(PptxSlide(backgroundColor = bg, shapes = ctx.shapes))
        }
        return PptxDocument(slideWidth = slideW, slideHeight = slideH, slides = out)
    }

    private fun parseContainer(container: Iterable<XSLFShape>, ctx: ParseCtx, parent: Transform, depth: Int) {
        val children = runCatching { container.toList() }.getOrNull().orEmpty()
        for (shape in children) {
            if (ctx.shapes.size >= ctx.maxShapes) return
            runCatching { parseShape(shape, ctx, parent, depth) }
        }
    }

    private fun parseShape(shape: XSLFShape, ctx: ParseCtx, parent: Transform, depth: Int) {
        if (ctx.shapes.size >= ctx.maxShapes) return
        when (shape) {
            is XSLFGroupShape -> parseGroup(shape, ctx, parent, depth)
            is XSLFTable -> parseTable(shape, ctx, parent)?.let { ctx.shapes.add(it) }
            is XSLFPictureShape -> parsePicture(shape, ctx, parent)?.let { ctx.shapes.add(it) }
            is XSLFTextShape -> {
                val paragraphs = runCatching { parseParagraphs(shape) }.getOrNull().orEmpty()
                if (hasVisibleText(paragraphs)) {
                    parseTextShape(shape, paragraphs, ctx, parent)?.let { ctx.shapes.add(it) }
                } else if (shape is XSLFAutoShape && shape !is XSLFTextBox) {
                    val st = runCatching { shape.shapeType }.getOrNull()
                    parseSimple(shape, mapShapeType(st), ctx, parent)?.let { ctx.shapes.add(it) }
                }
            }
            is XSLFConnectorShape -> {
                val st = runCatching { shape.shapeType }.getOrNull()
                val type = if (st == null || st == ShapeType.NOT_PRIMITIVE) PptxSimpleType.LINE else mapShapeType(st)
                parseSimple(shape, if (type == PptxSimpleType.RECT) PptxSimpleType.LINE else type, ctx, parent)?.let { ctx.shapes.add(it) }
            }
            is XSLFSimpleShape -> {
                val st = runCatching { shape.shapeType }.getOrNull()
                parseSimple(shape, mapShapeType(st), ctx, parent)?.let { ctx.shapes.add(it) }
            }
            else -> Unit
        }
    }

    private fun parseGroup(group: XSLFGroupShape, ctx: ParseCtx, parent: Transform, depth: Int) {
        if (depth >= MAX_GROUP_DEPTH) return
        val childTransform = runCatching {
            val outer = group.anchor
            val inner = group.interiorAnchor
            if (outer == null || inner == null || inner.width <= 0.0 || inner.height <= 0.0) {
                parent
            } else {
                val sx = (outer.width / inner.width).toFloat()
                val sy = (outer.height / inner.height).toFloat()
                if (!sx.isFinite() || !sy.isFinite() || sx <= 0f || sy <= 0f) {
                    parent
                } else {
                    Transform(
                        scaleX = sx,
                        scaleY = sy,
                        tx = (outer.x - inner.x * sx).toFloat(),
                        ty = (outer.y - inner.y * sy).toFloat(),
                    ).andThen(parent)
                }
            }
        }.getOrDefault(parent)
        val children = runCatching { group.shapes }.getOrNull().orEmpty()
        for (child in children) {
            if (ctx.shapes.size >= ctx.maxShapes) return
            runCatching { parseShape(child, ctx, childTransform, depth + 1) }
        }
    }

    // ------------------------------------------------------------------- text

    private fun hasVisibleText(paragraphs: List<PptxParagraph>): Boolean =
        paragraphs.any { p -> p.runs.any { it.text.isNotBlank() } }

    private fun parseParagraphs(shape: XSLFTextShape): List<PptxParagraph> {
        val out = ArrayList<PptxParagraph>()
        val paragraphs = runCatching { shape.textParagraphs }.getOrNull().orEmpty()
        for (para in paragraphs) {
            if (out.size >= MAX_PARAGRAPHS) break
            val parsed = runCatching { parseParagraph(para) }.getOrNull() ?: continue
            out.add(parsed)
        }
        return out
    }

    private fun parseParagraph(para: XSLFTextParagraph): PptxParagraph {
        val alignment = runCatching { mapAlignment(para.textAlign) }.getOrDefault(PptxAlignment.LEFT)
        val level = runCatching { para.indentLevel }.getOrDefault(0).coerceIn(0, 8)
        val bullet = runCatching { bulletPrefix(para) }.getOrNull()
        val runs = ArrayList<PptxRun>()
        val textRuns = runCatching { para.textRuns }.getOrNull().orEmpty()
        for (tr in textRuns) {
            if (runs.size >= MAX_RUNS_PER_PARAGRAPH) break
            val run = runCatching { parseRun(tr) }.getOrNull() ?: continue
            if (run.text.isEmpty()) continue
            runs.add(run)
        }
        return PptxParagraph(runs = runs, alignment = alignment, level = level, bullet = bullet)
    }

    private fun parseRun(r: XSLFTextRun): PptxRun {
        val text = runCatching { r.rawText }.getOrNull().orEmpty()
        val size = runCatching { r.fontSize }.getOrNull()
            ?.takeIf { it > 0.0 && it.isFinite() && it < 2000.0 }
            ?.toFloat()
        val color = colorToArgb(runCatching { paintColor(r.fontColor) }.getOrNull())
        val family = runCatching { r.fontFamily }.getOrNull()?.takeIf { it.isNotBlank() }
        val link = runCatching { r.hyperlink?.address }.getOrNull()?.takeIf { it.isNotBlank() }
        return PptxRun(
            text = text,
            bold = runCatching { r.isBold }.getOrDefault(false),
            italic = runCatching { r.isItalic }.getOrDefault(false),
            underline = runCatching { r.isUnderlined }.getOrDefault(false),
            fontSizePt = size,
            color = color,
            fontFamily = family,
            hyperlinkUrl = link,
        )
    }

    private fun mapAlignment(raw: TextParagraph.TextAlign?): PptxAlignment = when (raw) {
        TextParagraph.TextAlign.CENTER -> PptxAlignment.CENTER
        TextParagraph.TextAlign.RIGHT -> PptxAlignment.RIGHT
        TextParagraph.TextAlign.JUSTIFY, TextParagraph.TextAlign.JUSTIFY_LOW,
        TextParagraph.TextAlign.DIST, TextParagraph.TextAlign.THAI_DIST -> PptxAlignment.JUSTIFY
        else -> PptxAlignment.LEFT
    }

    private fun bulletPrefix(para: XSLFTextParagraph): String? {
        val scheme = runCatching { para.autoNumberingScheme }.getOrNull()
        if (scheme != null) return "1. "
        val ch = runCatching { para.bulletCharacter }.getOrNull()
        val isBullet = runCatching { para.isBullet }.getOrDefault(false)
        if (!isBullet && ch.isNullOrEmpty()) return null
        return ch?.takeIf { it.isNotBlank() } ?: "• "
    }

    private fun parseTextShape(
        shape: XSLFTextShape,
        paragraphs: List<PptxParagraph>,
        ctx: ParseCtx,
        parent: Transform,
    ): PptxShape.Text? {
        val anchor = anchorOf(shape, ctx, parent) ?: return null
        val fill = colorToArgb(runCatching { shape.fillColor }.getOrNull())
        val line = colorToArgb(runCatching { shape.lineColor }.getOrNull())
        val lineWidth = runCatching { shape.lineWidth.toFloat() }.getOrNull()?.takeIf { it > 0f && it.isFinite() }
        val simpleType = if (shape is XSLFAutoShape && shape !is XSLFTextBox) {
            runCatching { mapShapeType(shape.shapeType) }.getOrNull()
        } else {
            null
        }
        return PptxShape.Text(
            anchor = anchor,
            paragraphs = paragraphs,
            fillColor = fill,
            lineColor = line,
            lineWidthPt = lineWidth,
            simpleType = simpleType,
        )
    }

    // ------------------------------------------------------------------ table

    private fun parseTable(table: XSLFTable, ctx: ParseCtx, parent: Transform): PptxShape.Table? {
        val anchor = anchorOf(table, ctx, parent) ?: return null
        val tableRows = runCatching { table.rows }.getOrNull().orEmpty()
        if (tableRows.isEmpty()) return null
        val colCount = runCatching { table.numberOfColumns }.getOrDefault(0).coerceIn(0, MAX_TABLE_COLS)
        if (colCount <= 0) return null
        val rows = ArrayList<PptxTableRow>(minOf(tableRows.size, MAX_TABLE_ROWS))
        val rowHeights = ArrayList<Float>(minOf(tableRows.size, MAX_TABLE_ROWS))
        for (row in tableRows.take(MAX_TABLE_ROWS)) {
            val cells = runCatching { row.cells }.getOrNull().orEmpty()
            val parsedCells = ArrayList<PptxTableCell>(minOf(cells.size, MAX_TABLE_COLS))
            for (cell in cells.take(MAX_TABLE_COLS)) {
                val paragraphs = runCatching { parseParagraphs(cell) }.getOrNull().orEmpty()
                val fill = colorToArgb(runCatching { cell.fillColor }.getOrNull())
                parsedCells.add(PptxTableCell(paragraphs = paragraphs, fillColor = fill))
            }
            rows.add(PptxTableRow(cells = parsedCells))
            rowHeights.add(runCatching { row.height.toFloat() }.getOrNull()?.takeIf { it > 0f && it.isFinite() } ?: 0f)
        }
        val columnWidths = (0 until colCount).map { i ->
            runCatching { table.getColumnWidth(i).toFloat() }.getOrNull()?.takeIf { it > 0f && it.isFinite() } ?: 0f
        }
        return PptxShape.Table(
            anchor = anchor,
            rows = rows,
            columnWidths = normalizeWeights(columnWidths, colCount),
            rowHeights = normalizeWeights(rowHeights, rows.size),
        )
    }

    private fun normalizeWeights(values: List<Float>, count: Int): List<Float> {
        if (count <= 0) return emptyList()
        val raw = (0 until count).map { i -> values.getOrNull(i)?.takeIf { it > 0f && it.isFinite() } ?: 0f }
        val sum = raw.sum()
        return if (sum > 0f) raw.map { it / sum } else List(count) { 1f / count }
    }

    // ---------------------------------------------------------------- picture

    private fun parsePicture(shape: XSLFPictureShape, ctx: ParseCtx, parent: Transform): PptxShape.Picture? {
        val anchor = anchorOf(shape, ctx, parent) ?: return null
        val pd = runCatching { shape.pictureData }.getOrNull() ?: return null
        val bytes = runCatching { pd.data }.getOrNull() ?: return null
        if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return null
        val dims = runCatching { imageDimensions(bytes) }.getOrNull() ?: return null
        val mime = runCatching { pd.type.contentType }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: runCatching { pd.contentType }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "application/octet-stream"
        val crop = runCatching { pictureCrop(shape) }.getOrDefault(floatArrayOf(0f, 0f, 0f, 0f))
        return PptxShape.Picture(
            anchor = anchor,
            bytes = bytes,
            mime = mime,
            pixelWidth = dims.first,
            pixelHeight = dims.second,
            cropLeft = crop[0],
            cropTop = crop[1],
            cropRight = crop[2],
            cropBottom = crop[3],
        )
    }

    private fun imageDimensions(bytes: ByteArray): Pair<Int, Int>? {
        val iis = ImageIO.createImageInputStream(ByteArrayInputStream(bytes)) ?: return null
        iis.use { stream ->
            val readers = ImageIO.getImageReaders(stream)
            if (!readers.hasNext()) return null
            val reader = readers.next()
            try {
                reader.input = stream
                val w = reader.getWidth(0)
                val h = reader.getHeight(0)
                return if (w > 0 && h > 0) w to h else null
            } finally {
                runCatching { reader.dispose() }
            }
        }
    }

    private fun pictureCrop(pic: XSLFPictureShape): FloatArray {
        val out = floatArrayOf(0f, 0f, 0f, 0f)
        runCatching {
            val ct = pic.xmlObject as? org.openxmlformats.schemas.presentationml.x2006.main.CTPicture ?: return@runCatching
            val fill = ct.blipFill ?: return@runCatching
            val rect = fill.srcRect ?: return@runCatching
            fun frac(v: Any?): Float = ((v as? Number)?.toFloat() ?: 0f) / 100000f
            out[0] = frac(rect.l).coerceIn(0f, 0.95f)
            out[1] = frac(rect.t).coerceIn(0f, 0.95f)
            out[2] = frac(rect.r).coerceIn(0f, 0.95f)
            out[3] = frac(rect.b).coerceIn(0f, 0.95f)
        }
        if (out[0] + out[2] >= 0.95f) {
            out[0] = 0f
            out[2] = 0f
        }
        if (out[1] + out[3] >= 0.95f) {
            out[1] = 0f
            out[3] = 0f
        }
        return out
    }

    // ----------------------------------------------------------- simple shape

    private fun parseSimple(shape: XSLFSimpleShape, type: PptxSimpleType, ctx: ParseCtx, parent: Transform): PptxShape.Simple? {
        val isLine = type == PptxSimpleType.LINE
        val anchor = anchorOf(shape, ctx, parent, allowZero = isLine) ?: return null
        val fill = colorToArgb(runCatching { shape.fillColor }.getOrNull())
        val line = colorToArgb(runCatching { shape.lineColor }.getOrNull())
        if (!isLine && fill == null && line == null) return null
        val lineWidth = runCatching { shape.lineWidth.toFloat() }.getOrNull()?.takeIf { it > 0f && it.isFinite() } ?: 1f
        return PptxShape.Simple(
            anchor = anchor,
            type = type,
            fillColor = fill,
            lineColor = line,
            lineWidthPt = lineWidth,
        )
    }

    private fun mapShapeType(t: ShapeType?): PptxSimpleType = when (t) {
        ShapeType.ELLIPSE, ShapeType.DONUT, ShapeType.PIE, ShapeType.PIE_WEDGE,
        ShapeType.BLOCK_ARC, ShapeType.CHORD, ShapeType.ARC, ShapeType.SMILEY_FACE,
        ShapeType.SUN, ShapeType.MOON, ShapeType.NO_SMOKING -> PptxSimpleType.ELLIPSE
        ShapeType.ROUND_RECT, ShapeType.ROUND_1_RECT, ShapeType.ROUND_2_SAME_RECT,
        ShapeType.ROUND_2_DIAG_RECT, ShapeType.SNIP_ROUND_RECT, ShapeType.SNIP_1_RECT,
        ShapeType.SNIP_2_SAME_RECT, ShapeType.SNIP_2_DIAG_RECT -> PptxSimpleType.ROUND_RECT
        ShapeType.LINE, ShapeType.LINE_INV, ShapeType.STRAIGHT_CONNECTOR_1,
        ShapeType.BENT_CONNECTOR_2, ShapeType.BENT_CONNECTOR_3, ShapeType.BENT_CONNECTOR_4,
        ShapeType.BENT_CONNECTOR_5, ShapeType.CURVED_CONNECTOR_2, ShapeType.CURVED_CONNECTOR_3,
        ShapeType.CURVED_CONNECTOR_4, ShapeType.CURVED_CONNECTOR_5 -> PptxSimpleType.LINE
        ShapeType.TRIANGLE, ShapeType.RT_TRIANGLE -> PptxSimpleType.TRIANGLE
        ShapeType.DIAMOND -> PptxSimpleType.DIAMOND
        ShapeType.STAR_4, ShapeType.STAR_5, ShapeType.STAR_6, ShapeType.STAR_7, ShapeType.STAR_8,
        ShapeType.STAR_10, ShapeType.STAR_12, ShapeType.STAR_16, ShapeType.STAR_24,
        ShapeType.STAR_32 -> PptxSimpleType.STAR
        ShapeType.RIGHT_ARROW, ShapeType.LEFT_ARROW, ShapeType.UP_ARROW, ShapeType.DOWN_ARROW,
        ShapeType.LEFT_RIGHT_ARROW, ShapeType.UP_DOWN_ARROW, ShapeType.NOTCHED_RIGHT_ARROW,
        ShapeType.STRIPED_RIGHT_ARROW, ShapeType.BENT_ARROW, ShapeType.CIRCULAR_ARROW -> PptxSimpleType.ARROW
        else -> PptxSimpleType.RECT
    }

    // ------------------------------------------------------------------ common

    private fun anchorOf(shape: XSLFShape, ctx: ParseCtx, parent: Transform, allowZero: Boolean = false): PptxAnchor? {
        val raw = when (shape) {
            is XSLFSimpleShape -> runCatching { shape.anchor }.getOrNull()
            is XSLFGraphicFrame -> runCatching { shape.anchor }.getOrNull()
            else -> null
        } ?: return null
        if (raw.width < 0.0 || raw.height < 0.0) return null
        val r = parent.apply(RectF(raw.x.toFloat(), raw.y.toFloat(), raw.width.toFloat(), raw.height.toFloat()))
        if (!r.x.isFinite() || !r.y.isFinite() || !r.w.isFinite() || !r.h.isFinite()) return null
        if (r.w < 0f || r.h < 0f) return null
        if (allowZero) {
            if (r.w <= 0f && r.h <= 0f) return null
        } else if (r.w <= 0f || r.h <= 0f) {
            return null
        }
        val sw = ctx.slideWidth
        val sh = ctx.slideHeight
        if (sw <= 0f || sh <= 0f) return null
        val nx = (r.x / sw).coerceIn(-4f, 5f)
        val ny = (r.y / sh).coerceIn(-4f, 5f)
        val nw = (r.w / sw).coerceIn(0f, 9f)
        val nh = (r.h / sh).coerceIn(0f, 9f)
        return PptxAnchor(nx, ny, nw, nh)
    }

    private fun backgroundColor(slide: XSLFSlide): Int? {
        val bg = runCatching { slide.background }.getOrNull() ?: return null
        return colorToArgb(runCatching { bg.fillColor }.getOrNull())
    }

    private fun paintColor(paint: PaintStyle?): AwtColor? = when (paint) {
        is PaintStyle.SolidPaint -> runCatching { paint.solidColor?.color }.getOrNull()
        else -> null
    }

    private fun colorToArgb(color: AwtColor?): Int? {
        color ?: return null
        val a = runCatching { color.alpha }.getOrDefault(255)
        val r = runCatching { color.red }.getOrDefault(0)
        val g = runCatching { color.green }.getOrDefault(0)
        val b = runCatching { color.blue }.getOrDefault(0)
        return ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }
}

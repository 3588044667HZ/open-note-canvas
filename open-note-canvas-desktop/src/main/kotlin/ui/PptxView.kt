package ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.PptxAlignment
import data.PptxAnchor
import data.PptxDocument
import data.PptxParagraph
import data.PptxPreview
import data.PptxShape
import data.PptxSimpleType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private val PptxDefaultText = Color(0xFF111827)
private val PptxDefaultLine = Color(0xFF475569)
private val PptxTableBorder = Color(0xFF94A3B8)
private const val PPTX_DEFAULT_FONT_PT = 18f

/**
 * Native Compose renderer for a parsed [PptxDocument]. Renders one slide at a time on a fitted
 * stage (preserving slide aspect ratio, centered on a light-gray backdrop) with shape anchors
 * projected from 0..1 slide fractions. Hyperlinks are rendered as styled text only and are never
 * opened; the caller provides slide navigation (page n / N).
 */
@Composable
fun PptxView(
    doc: PptxDocument,
    slideIndex: Int = 0,
    modifier: Modifier = Modifier,
    edgePadding: Dp = 14.dp,
) {
    if (doc.slides.isEmpty()) {
        Box(modifier.fillMaxSize().background(Color.White), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(PptxPreview.EMPTY_PRESENTATION_MESSAGE, color = MutedText, fontSize = 15.sp)
                Spacer(Modifier.height(4.dp))
                Text("This presentation has no slides.", color = MutedText, fontSize = 12.sp)
            }
        }
        return
    }
    val index = slideIndex.coerceIn(0, doc.slides.lastIndex)
    val slide = doc.slides[index]
    BoxWithConstraints(modifier.fillMaxSize().background(CanvasBg), contentAlignment = Alignment.Center) {
        val slideWpt = doc.slideWidth.takeIf { it > 0f && it.isFinite() } ?: 720f
        val slideHpt = doc.slideHeight.takeIf { it > 0f && it.isFinite() } ?: 540f
        val availW = (maxWidth - edgePadding * 2).value.coerceAtLeast(80f)
        val availH = (maxHeight - edgePadding * 2).value.coerceAtLeast(60f)
        val ptsToDp = min(availW / slideWpt, availH / slideHpt).coerceAtLeast(0.01f)
        val stageW = (slideWpt * ptsToDp).dp
        val stageH = (slideHpt * ptsToDp).dp
        val bg = slide.backgroundColor?.let { Color(it) } ?: Color.White
        Box(
            modifier = Modifier
                .size(stageW, stageH)
                .background(bg)
                .border(1.dp, PanelBorder)
                .clipToBounds(),
        ) {
            slide.shapes.forEach { shape ->
                PptxShapeView(shape, stageW.value, stageH.value, ptsToDp)
            }
            if (slide.shapes.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(PptxPreview.BLANK_SLIDE_MESSAGE, color = Color(0xFF94A3B8), fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun PptxShapeView(shape: PptxShape, stageW: Float, stageH: Float, ptsToDp: Float) {
    val a: PptxAnchor = shape.anchor
    if (!a.isFinite) return
    val left = (a.x * stageW).dp
    val top = (a.y * stageH).dp
    val width = (a.width * stageW).dp
    val height = (a.height * stageH).dp
    when (shape) {
        is PptxShape.Text -> PptxTextShapeView(shape, left, top, width, height, ptsToDp)
        is PptxShape.Picture -> PptxPictureShapeView(shape, left, top, width, height)
        is PptxShape.Table -> PptxTableShapeView(shape, left, top, width, height, ptsToDp)
        is PptxShape.Simple -> PptxSimpleShapeView(shape, left, top, width, height, ptsToDp)
    }
}

// ------------------------------------------------------------------- text

@Composable
private fun PptxTextShapeView(
    shape: PptxShape.Text,
    left: Dp,
    top: Dp,
    width: Dp,
    height: Dp,
    ptsToDp: Float,
) {
    if (width.value <= 0f || height.value <= 0f) return
    val fill = shape.fillColor?.let { Color(it) }
    val stroke = shape.lineColor?.let { Color(it) }
    val corner: Shape = shape.simpleType.toCornerShape(width.value, height.value)
    val borderW = ((shape.lineWidthPt ?: 1f) * ptsToDp).coerceIn(0.75f, 8f).dp
    val padH = (4f * ptsToDp).coerceIn(0f, 18f).dp
    val padV = (2.5f * ptsToDp).coerceIn(0f, 12f).dp
    Box(
        modifier = Modifier
            .offset(left, top)
            .size(width, height)
            .then(if (fill != null) Modifier.background(fill, corner) else Modifier)
            .then(if (stroke != null) Modifier.border(borderW, stroke, corner) else Modifier)
            .clipToBounds()
            .padding(horizontal = padH, vertical = padV),
    ) {
        Column(Modifier.fillMaxSize()) {
            shape.paragraphs.forEach { para ->
                PptxParagraphView(para, ptsToDp)
            }
        }
    }
}

@Composable
private fun PptxParagraphView(p: PptxParagraph, ptsToDp: Float) {
    val runs = p.runs
    val hasText = runs.any { it.text.isNotEmpty() }
    val bullet = p.bullet
    val maxSizePt = (runs.mapNotNull { it.fontSizePt }.maxOrNull() ?: PPTX_DEFAULT_FONT_PT).coerceIn(4f, 400f)
    if (!hasText && bullet == null) {
        Spacer(Modifier.height((maxSizePt * 0.85f * ptsToDp).coerceIn(1f, 80f).dp))
        return
    }
    val indentLevel = p.level.coerceIn(0, 8)
    val indent = (indentLevel * 16f * ptsToDp).coerceIn(0f, 120f).dp
    val annotated = remember(p, ptsToDp) { buildPptxParagraphText(p, ptsToDp) }
    val fontSize = (maxSizePt * ptsToDp).coerceIn(3f, 220f).sp
    Text(
        text = annotated,
        fontSize = fontSize,
        lineHeight = (fontSize.value * 1.22f).sp,
        color = PptxDefaultText,
        textAlign = p.alignment.toTextAlign(),
        softWrap = true,
        modifier = Modifier.fillMaxWidth().padding(start = indent),
    )
}

private fun buildPptxParagraphText(p: PptxParagraph, ptsToDp: Float): AnnotatedString = buildAnnotatedString {
    val defaultSize = ((p.runs.mapNotNull { it.fontSizePt }.maxOrNull() ?: PPTX_DEFAULT_FONT_PT) * ptsToDp)
        .coerceIn(3f, 220f).sp
    val prefix = p.bullet
    if (!prefix.isNullOrEmpty()) {
        val first = p.runs.firstOrNull()
        val prefixSize = ((first?.fontSizePt ?: PPTX_DEFAULT_FONT_PT) * ptsToDp).coerceIn(3f, 220f).sp
        withStyle(SpanStyle(color = PptxDefaultLine, fontWeight = FontWeight.Medium, fontSize = prefixSize)) {
            append(prefix)
        }
    }
    for (run in p.runs) {
        val size = ((run.fontSizePt ?: PPTX_DEFAULT_FONT_PT) * ptsToDp)
            .coerceIn(3f, 220f).sp
        val isLink = !run.hyperlinkUrl.isNullOrBlank()
        val color = when {
            run.color != null -> Color(run.color)
            isLink -> Color(0xFF1D4ED8)
            else -> PptxDefaultText
        }
        val decoration = if (run.underline || isLink) TextDecoration.Underline else null
        withStyle(
            SpanStyle(
                color = color,
                fontSize = size,
                fontWeight = if (run.bold) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (run.italic) FontStyle.Italic else FontStyle.Normal,
                textDecoration = decoration,
                fontFamily = pptxFontFamily(run.fontFamily),
            ),
        ) {
            append(run.text)
        }
    }
    if (length == 0) {
        withStyle(SpanStyle(color = PptxDefaultText, fontSize = defaultSize)) { append(" ") }
    }
}

private fun pptxFontFamily(name: String?): FontFamily {
    val n = name?.trim()?.lowercase().orEmpty()
    if (n.isEmpty()) return FontFamily.Default
    return when {
        n.contains("mono") || n.contains("courier") || n.contains("consolas") || n.contains("menlo") -> FontFamily.Monospace
        n.contains("times") || n.contains("georgia") || n.contains("garamond") || n.contains("serif") ||
            n.contains("song") || n.contains("simsun") || n.contains("ming") || n.contains("宋") -> FontFamily.Serif
        else -> FontFamily.Default
    }
}

private fun PptxAlignment.toTextAlign(): TextAlign = when (this) {
    PptxAlignment.LEFT -> TextAlign.Start
    PptxAlignment.CENTER -> TextAlign.Center
    PptxAlignment.RIGHT -> TextAlign.End
    PptxAlignment.JUSTIFY -> TextAlign.Justify
}

// ------------------------------------------------------------------ table

@Composable
private fun PptxTableShapeView(
    shape: PptxShape.Table,
    left: Dp,
    top: Dp,
    width: Dp,
    height: Dp,
    ptsToDp: Float,
) {
    val rows = shape.rows
    if (rows.isEmpty() || width.value <= 0f || height.value <= 0f) return
    val colCount = rows.maxOf { it.cells.size }
    if (colCount <= 0) return
    val colWeights = (0 until colCount).map { i ->
        shape.columnWidths.getOrNull(i)?.takeIf { it > 0f && it.isFinite() } ?: 1f
    }
    val rowWeights = rows.indices.map { i ->
        shape.rowHeights.getOrNull(i)?.takeIf { it > 0f && it.isFinite() } ?: 1f
    }
    val padH = (4f * ptsToDp).coerceIn(1f, 12f).dp
    val padV = (2.5f * ptsToDp).coerceIn(1f, 8f).dp
    Column(
        Modifier
            .offset(left, top)
            .size(width, height)
            .background(Color.White)
            .border(1.dp, PptxTableBorder)
            .clipToBounds(),
    ) {
        rows.forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth().weight(rowWeights.getOrElse(r) { 1f })) {
                for (c in 0 until colCount) {
                    val cell = row.cells.getOrNull(c)
                    val bg = cell?.fillColor?.let { Color(it) } ?: Color.White
                    Box(
                        Modifier
                            .weight(colWeights.getOrElse(c) { 1f })
                            .fillMaxHeight()
                            .background(bg)
                            .border(0.5.dp, PptxTableBorder)
                            .clipToBounds()
                            .padding(horizontal = padH, vertical = padV),
                    ) {
                        val paragraphs = cell?.paragraphs.orEmpty()
                        if (paragraphs.isNotEmpty()) {
                            Column(Modifier.fillMaxSize()) {
                                paragraphs.forEach { p -> PptxParagraphView(p, ptsToDp) }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- picture

@Composable
private fun PptxPictureShapeView(shape: PptxShape.Picture, left: Dp, top: Dp, width: Dp, height: Dp) {
    if (width.value <= 0f || height.value <= 0f) return
    val bitmap = remember(shape.bytes) {
        runCatching { org.jetbrains.skia.Image.makeFromEncoded(shape.bytes).toComposeImageBitmap() }.getOrNull()
    }
    Box(
        modifier = Modifier.offset(left, top).size(width, height).clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap == null) {
            Box(Modifier.fillMaxSize().background(Color(0xFFE2E8F0)), contentAlignment = Alignment.Center) {
                Text("Image unavailable", color = MutedText, fontSize = 10.sp)
            }
        } else {
            Canvas(Modifier.fillMaxSize()) {
                val iw = bitmap.width
                val ih = bitmap.height
                if (iw <= 0 || ih <= 0) return@Canvas
                val cl = shape.cropLeft.coerceIn(0f, 0.95f)
                val ct = shape.cropTop.coerceIn(0f, 0.95f)
                val cr = shape.cropRight.coerceIn(0f, 0.95f)
                val cb = shape.cropBottom.coerceIn(0f, 0.95f)
                val sx = (cl * iw).roundToInt().coerceIn(0, iw - 1)
                val sy = (ct * ih).roundToInt().coerceIn(0, ih - 1)
                val sw = (iw * (1f - cl - cr)).roundToInt().coerceAtLeast(1).coerceAtMost(iw - sx)
                val sh = (ih * (1f - ct - cb)).roundToInt().coerceAtLeast(1).coerceAtMost(ih - sy)
                val dw = size.width.roundToInt().coerceAtLeast(1)
                val dh = size.height.roundToInt().coerceAtLeast(1)
                drawImage(
                    image = bitmap,
                    srcOffset = IntOffset(sx, sy),
                    srcSize = IntSize(sw, sh),
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(dw, dh),
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
    }
}

// ----------------------------------------------------------- simple shapes

@Composable
private fun PptxSimpleShapeView(
    shape: PptxShape.Simple,
    left: Dp,
    top: Dp,
    width: Dp,
    height: Dp,
    ptsToDp: Float,
) {
    val w = width.value.coerceAtLeast(0f)
    val h = height.value.coerceAtLeast(0f)
    val fill = shape.fillColor?.let { Color(it) }
    val stroke = shape.lineColor?.let { Color(it) }
    val strokeDp = ((shape.lineWidthPt.takeIf { it > 0f && it.isFinite() } ?: 1f) * ptsToDp)
        .coerceIn(0.75f, 12f)
    when (shape.type) {
        PptxSimpleType.LINE -> {
            if (w <= 0f && h <= 0f) return
            val boxW = maxOf(w, strokeDp)
            val boxH = maxOf(h, strokeDp)
            Box(Modifier.offset(left, top).size(boxW.dp, boxH.dp)) {
                Canvas(Modifier.fillMaxSize()) {
                    val sw = strokeDp.dp.toPx().coerceAtMost(min(size.width, size.height).coerceAtLeast(1f))
                    val half = sw / 2f
                    drawLine(
                        color = stroke ?: PptxDefaultLine,
                        start = Offset(half, half),
                        end = Offset((size.width - half).coerceAtLeast(half), (size.height - half).coerceAtLeast(half)),
                        strokeWidth = sw,
                    )
                }
            }
        }
        PptxSimpleType.RECT, PptxSimpleType.ROUND_RECT, PptxSimpleType.ELLIPSE -> {
            if (w <= 0f || h <= 0f) return
            val corner = shape.type.toCornerShape(w, h)
            Box(
                Modifier
                    .offset(left, top)
                    .size(width, height)
                    .then(if (fill != null) Modifier.background(fill, corner) else Modifier)
                    .then(if (stroke != null) Modifier.border(strokeDp.dp, stroke, corner) else Modifier),
            )
        }
        else -> {
            if (w <= 0f || h <= 0f) return
            if (fill == null && stroke == null) return
            Box(Modifier.offset(left, top).size(width, height)) {
                Canvas(Modifier.fillMaxSize()) {
                    val path = buildPptxPath(shape.type, size.width, size.height)
                    if (fill != null) drawPath(path, fill)
                    if (stroke != null) drawPath(path, stroke, style = Stroke(width = strokeDp.dp.toPx()))
                }
            }
        }
    }
}

private fun PptxSimpleType?.toCornerShape(w: Float, h: Float): Shape = when (this) {
    PptxSimpleType.ROUND_RECT -> RoundedCornerShape(min(w, h).times(0.16f).coerceIn(0f, 28f).dp)
    PptxSimpleType.ELLIPSE -> RoundedCornerShape(50)
    else -> RoundedCornerShape(0.dp)
}

private fun buildPptxPath(type: PptxSimpleType, w: Float, h: Float): Path = Path().apply {
    when (type) {
        PptxSimpleType.TRIANGLE -> {
            moveTo(w / 2f, 0f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        PptxSimpleType.DIAMOND -> {
            moveTo(w / 2f, 0f)
            lineTo(w, h / 2f)
            lineTo(w / 2f, h)
            lineTo(0f, h / 2f)
            close()
        }
        PptxSimpleType.STAR -> {
            val cx = w / 2f
            val cy = h / 2f
            val rx = w / 2f
            val ry = h / 2f
            val inner = 0.42f
            for (i in 0 until 10) {
                val angle = -PI / 2.0 + i * PI / 5.0
                val factor = if (i % 2 == 0) 1f else inner
                val px = cx + (rx * factor * cos(angle)).toFloat()
                val py = cy + (ry * factor * sin(angle)).toFloat()
                if (i == 0) moveTo(px, py) else lineTo(px, py)
            }
            close()
        }
        PptxSimpleType.ARROW -> {
            moveTo(0f, h * 0.25f)
            lineTo(w * 0.6f, h * 0.25f)
            lineTo(w * 0.6f, 0f)
            lineTo(w, h * 0.5f)
            lineTo(w * 0.6f, h)
            lineTo(w * 0.6f, h * 0.75f)
            lineTo(0f, h * 0.75f)
            close()
        }
        else -> {
            moveTo(0f, 0f)
            lineTo(w, 0f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
    }
}

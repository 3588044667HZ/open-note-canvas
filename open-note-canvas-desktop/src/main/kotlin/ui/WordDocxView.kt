package ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.DocxAlignment
import data.DocxBlock
import data.DocxDocument
import data.DocxImage
import data.DocxPreview

private val WordTextColor = Color(0xFF1F2937)
private val WordTableBorder = Color(0xFFCBD5E1)
private val WordHeaderBg = Color(0xFFF1F5F9)
private const val BASE_FONT_SP = 14.5f

@Composable
fun WordDocxView(
    doc: DocxDocument,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    topExtraPadding: Dp = 0.dp,
) {
    if (doc.isEmpty) {
        Box(modifier.fillMaxSize().background(Color.White), contentAlignment = Alignment.Center) {
            Text(DocxPreview.EMPTY_MESSAGE, color = MutedText)
        }
        return
    }
    BoxWithConstraints(modifier.fillMaxSize().background(CanvasBg)) {
        val pageWidth = (maxWidth - 24.dp).coerceAtMost(880.dp).coerceAtLeast(280.dp)
        val horizontalPad = if (pageWidth < 520.dp) 20.dp else 44.dp
        val contentWidth = (pageWidth - horizontalPad * 2).coerceAtLeast(160.dp)
        Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(vertical = 12.dp)
                .width(pageWidth)
                .fillMaxHeight(),
            color = Color.White,
            shape = RoundedCornerShape(6.dp),
            border = BorderStroke(1.dp, PanelBorder),
            shadowElevation = 2.dp,
        ) {
            LazyColumn(
                state = state,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = horizontalPad,
                    end = horizontalPad,
                    top = 28.dp + topExtraPadding,
                    bottom = 28.dp,
                ),
            ) {
                itemsIndexed(doc.blocks) { _, block ->
                    when (block) {
                        is DocxBlock.Paragraph -> ParagraphBlock(block, contentWidth)
                        is DocxBlock.Table -> TableBlock(block, contentWidth)
                    }
                }
            }
        }
    }
}

@Composable
private fun ParagraphBlock(p: DocxBlock.Paragraph, contentWidth: Dp) {
    val top = if (p.spacingBeforeTwips > 0) twipsToDp(p.spacingBeforeTwips) else 3.dp
    val bottom = if (p.spacingAfterTwips > 0) twipsToDp(p.spacingAfterTwips) else 3.dp
    val indent = twipsToDp(p.indentLeftTwips)
    val baseModifier = Modifier.fillMaxWidth().padding(start = indent, top = top, bottom = bottom)
    if (p.isEmpty) {
        Spacer(baseModifier.height(10.dp))
        return
    }
    Column(baseModifier) {
        if (p.text.isNotEmpty() || !p.listPrefix.isNullOrEmpty()) {
            val annotated = remember(p) { buildParagraphText(p, forceBold = false) }
            val metrics = remember(p) { paragraphMetrics(p, forceBold = false) }
            SelectionContainer {
                Text(
                    text = annotated,
                    fontSize = metrics.fontSize,
                    lineHeight = metrics.lineHeight,
                    textAlign = p.alignment.toTextAlign(),
                    color = WordTextColor,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        p.images.forEach { image ->
            DocxImageView(image, contentWidth)
        }
    }
}

@Composable
private fun DocxImageView(image: DocxImage, maxWidth: Dp) {
    val density = LocalDensity.current
    val intrinsicW = with(density) { image.widthPx.toDp() }
    val targetW = minOf(intrinsicW, maxWidth).coerceAtLeast(24.dp)
    val targetH = targetW * (image.heightPx.toFloat() / image.widthPx.toFloat()).coerceAtLeast(0.05f)
    Image(
        bitmap = image.bitmap,
        contentDescription = "Word image",
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .padding(top = 4.dp, bottom = 6.dp)
            .width(targetW)
            .height(targetH),
    )
}

@Composable
private fun TableBlock(table: DocxBlock.Table, contentWidth: Dp) {
    if (table.rows.isEmpty() || table.columnCount <= 0) return
    val cols = table.columnCount
    val wide = cols > 4
    val scroll = rememberScrollState()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .border(1.dp, WordTableBorder, RoundedCornerShape(2.dp)),
    ) {
        table.rows.forEach { row ->
            val rowModifier = if (wide) {
                Modifier.fillMaxWidth().horizontalScroll(scroll)
            } else {
                Modifier.fillMaxWidth().height(IntrinsicSize.Min)
            }
            Row(rowModifier) {
                for (col in 0 until cols) {
                    val cell = row.cells.getOrNull(col)
                    val cellWidth = if (wide) 176.dp else null
                    val cellModifier = (if (cellWidth != null) Modifier.width(cellWidth) else Modifier.weight(1f))
                        .fillMaxHeight()
                        .background(if (row.isHeader) WordHeaderBg else Color.White)
                        .border(0.5.dp, WordTableBorder)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                    Box(cellModifier) {
                        SelectionContainer {
                            Column(Modifier.fillMaxWidth()) {
                                val paragraphs = cell?.blocks.orEmpty()
                                if (paragraphs.isEmpty()) {
                                    Text(" ", fontSize = 12.sp, color = WordTextColor)
                                } else {
                                    val cellImageMax = if (wide) 150.dp else (contentWidth / cols - 20.dp).coerceAtLeast(40.dp)
                                    paragraphs.forEach { p ->
                                        CellParagraph(p, row.isHeader, cellImageMax)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CellParagraph(p: DocxBlock.Paragraph, header: Boolean, imageMaxWidth: Dp) {
    if (p.isEmpty) {
        Spacer(Modifier.height(6.dp))
        return
    }
    val annotated = remember(p, header) { buildParagraphText(p, forceBold = header) }
    val metrics = remember(p, header) { paragraphMetrics(p, forceBold = header, compact = true) }
    Text(
        text = annotated,
        fontSize = metrics.fontSize,
        lineHeight = metrics.lineHeight,
        textAlign = p.alignment.toTextAlign(),
        color = WordTextColor,
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
    )
    p.images.forEach { image ->
        DocxImageView(image, imageMaxWidth)
    }
}

private data class ParagraphMetrics(val fontSize: androidx.compose.ui.unit.TextUnit, val lineHeight: androidx.compose.ui.unit.TextUnit)

private fun headingFontSp(level: Int?): Float? = when (level) {
    1 -> 26f
    2 -> 22f
    3 -> 18f
    4 -> 16f
    5 -> 15f
    6 -> 14f
    else -> null
}

private fun paragraphMetrics(p: DocxBlock.Paragraph, forceBold: Boolean, compact: Boolean = false): ParagraphMetrics {
    val heading = headingFontSp(p.headingLevel)
    val sizes = p.runs.map { run ->
        when {
            run.fontSizePt != null -> (run.fontSizePt * 1.333f).coerceIn(8f, 48f)
            heading != null -> heading
            compact -> 12.5f
            else -> BASE_FONT_SP
        }
    }
    val maxSize = if (sizes.isEmpty()) (heading ?: if (compact) 12.5f else BASE_FONT_SP) else sizes.max()
    val fontSize = maxSize.coerceIn(8f, 48f).sp
    val lineHeight = (fontSize.value * 1.45f).sp
    return ParagraphMetrics(fontSize, lineHeight)
}

private fun buildParagraphText(p: DocxBlock.Paragraph, forceBold: Boolean): AnnotatedString {
    val heading = headingFontSp(p.headingLevel)
    return buildAnnotatedString {
        p.listPrefix?.let { prefix ->
            withStyle(SpanStyle(color = MutedText, fontWeight = FontWeight.Medium)) { append(prefix) }
        }
        for (run in p.runs) {
            val sizeSp = when {
                run.fontSizePt != null -> (run.fontSizePt * 1.333f).coerceIn(8f, 48f)
                heading != null -> heading
                else -> BASE_FONT_SP
            }
            val isBold = run.bold || forceBold || p.headingLevel != null
            val color = when {
                run.hyperlink -> InkBlue
                run.color != null -> Color(run.color)
                else -> WordTextColor
            }
            val decorations = buildList {
                if (run.underline || run.hyperlink) add(TextDecoration.Underline)
                if (run.strike) add(TextDecoration.LineThrough)
            }
            val decoration = when {
                decorations.isEmpty() -> null
                decorations.size == 1 -> decorations[0]
                else -> TextDecoration.combine(decorations)
            }
            val background = run.highlight?.let { Color(it) }
            val finalColor = if (background != null && isDark(background) && run.color == null && !run.hyperlink) {
                Color.White
            } else {
                color
            }
            val span = SpanStyle(
                fontWeight = if (isBold) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (run.italic) FontStyle.Italic else FontStyle.Normal,
                textDecoration = decoration,
                color = finalColor,
                fontSize = sizeSp.sp,
                background = background ?: Color.Unspecified,
                fontFamily = if (run.math) FontFamily.Serif else null,
            )
            withStyle(span) { append(run.text) }
        }
    }
}

private fun isDark(color: Color): Boolean {
    val luminance = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
    return luminance < 0.45f
}

private fun DocxAlignment.toTextAlign(): TextAlign = when (this) {
    DocxAlignment.LEFT -> TextAlign.Start
    DocxAlignment.CENTER -> TextAlign.Center
    DocxAlignment.RIGHT -> TextAlign.End
    DocxAlignment.JUSTIFY -> TextAlign.Justify
}

/** Word twips (1/1440 inch) mapped to dp for screen display (~96 dp per inch). */
private fun twipsToDp(twips: Int): Dp {
    if (twips <= 0) return 0.dp
    return (twips / 15f).coerceIn(0f, 400f).dp
}

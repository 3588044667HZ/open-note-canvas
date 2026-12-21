package data

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.apache.poi.xwpf.usermodel.IRunElement
import org.apache.poi.xwpf.usermodel.ParagraphAlignment
import org.apache.poi.xwpf.usermodel.UnderlinePatterns
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFHyperlinkRun
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.apache.poi.xwpf.usermodel.XWPFTable
import java.io.ByteArrayInputStream
import java.io.InputStream

class DocxParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

enum class DocxAlignment { LEFT, CENTER, RIGHT, JUSTIFY }

data class DocxRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val color: Int? = null,
    val fontSizePt: Float? = null,
    val highlight: Int? = null,
    val fontFamily: String? = null,
    val hyperlink: Boolean = false,
)

data class DocxImage(
    val bitmap: ImageBitmap,
    val widthPx: Int = bitmap.width,
    val heightPx: Int = bitmap.height,
)

sealed interface DocxBlock {
    data class Paragraph(
        val runs: List<DocxRun> = emptyList(),
        val headingLevel: Int? = null,
        val alignment: DocxAlignment = DocxAlignment.LEFT,
        val indentLeftTwips: Int = 0,
        val spacingBeforeTwips: Int = 0,
        val spacingAfterTwips: Int = 0,
        val listPrefix: String? = null,
        val images: List<DocxImage> = emptyList(),
    ) : DocxBlock {
        val text: String get() = runs.joinToString("") { it.text }
        val isEmpty: Boolean get() = runs.none { it.text.isNotBlank() } && images.isEmpty()
    }

    data class Table(
        val rows: List<DocxTableRow> = emptyList(),
        val columnCount: Int = 0,
    ) : DocxBlock
}

data class DocxTableRow(
    val cells: List<DocxTableCell> = emptyList(),
    val isHeader: Boolean = false,
)

data class DocxTableCell(
    val blocks: List<DocxBlock.Paragraph> = emptyList(),
) {
    val text: String get() = blocks.joinToString("\n") { it.text }.trim()
}

data class DocxDocument(
    val blocks: List<DocxBlock>,
    val paragraphCount: Int,
    val tableCount: Int,
    val imageCount: Int,
) {
    val isEmpty: Boolean get() = blocks.all { it is DocxBlock.Paragraph && it.isEmpty }
}

/**
 * Client-side .docx parser built on Apache POI. It only reads the OOXML body into a
 * Compose-friendly model; hyperlinks are kept as plain text and external images are never fetched.
 */
object DocxPreview {
    const val MAX_PREVIEW_BYTES: Long = 50L * 1024 * 1024
    const val TOO_LARGE_MESSAGE: String = "Document is too large to preview online; please download it instead."
    const val EMPTY_MESSAGE: String = "(Empty document)"

    private val headingRe = Regex("""(?:heading|标题|標題)\s*([1-6])""", RegexOption.IGNORE_CASE)

    fun parse(bytes: ByteArray): DocxDocument {
        if (bytes.isEmpty()) throw DocxParseException("Word document is empty or corrupted: no content")
        return parse(ByteArrayInputStream(bytes))
    }

    fun parse(input: InputStream): DocxDocument {
        try {
            XWPFDocument(input).use { doc ->
                return parseDocument(doc)
            }
        } catch (e: DocxParseException) {
            throw e
        } catch (e: Throwable) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            throw DocxParseException("Could not parse Word document (corrupted or not a valid .docx): $detail", e)
        }
    }

    private fun parseDocument(doc: XWPFDocument): DocxDocument {
        val blocks = mutableListOf<DocxBlock>()
        var paragraphCount = 0
        var tableCount = 0
        var imageCount = 0

        for (element in doc.bodyElements) {
            when (element) {
                is XWPFParagraph -> {
                    paragraphCount++
                    val block = parseParagraph(doc, element, inTable = false)
                    imageCount += block.images.size
                    blocks.add(block)
                }
                is XWPFTable -> {
                    tableCount++
                    val rows = mutableListOf<DocxTableRow>()
                    var columns = 0
                    element.rows.forEachIndexed { rowIdx, row ->
                        val cells = mutableListOf<DocxTableCell>()
                        row.tableCells.forEach { cell ->
                            val paras = mutableListOf<DocxBlock.Paragraph>()
                            for (p in cell.paragraphs) {
                                val parsed = parseParagraph(doc, p, inTable = true)
                                imageCount += parsed.images.size
                                paras.add(parsed)
                            }
                            cells.add(DocxTableCell(paras))
                        }
                        columns = maxOf(columns, cells.size)
                        rows.add(DocxTableRow(cells, isHeader = rowIdx == 0))
                    }
                    blocks.add(DocxBlock.Table(rows, columns))
                }
                else -> Unit
            }
        }
        return DocxDocument(
            blocks = blocks,
            paragraphCount = paragraphCount,
            tableCount = tableCount,
            imageCount = imageCount,
        )
    }

    private fun styleName(doc: XWPFDocument, styleId: String?): String? {
        if (styleId.isNullOrBlank()) return null
        return runCatching { doc.styles?.getStyle(styleId)?.name }.getOrNull()
    }

    private fun detectHeadingLevel(styleId: String?, styleName: String?, text: String, uniformFontPt: Float?): Int? {
        for (raw in listOfNotNull(styleId, styleName)) {
            val m = headingRe.find(raw) ?: continue
            val level = m.groupValues[1].toIntOrNull() ?: continue
            return level.coerceIn(1, 6)
        }
        val lowerName = styleName?.lowercase().orEmpty()
        if (lowerName == "title") return 1
        if (lowerName == "subtitle") return 2
        // Fallback: map prominent, uniform font sizes to heading levels when no style is present.
        if (text.isNotBlank() && text.length <= 80 && (styleId.isNullOrBlank() || styleId.equals("Normal", true))) {
            val pt = uniformFontPt ?: return null
            return when {
                pt >= 22f -> 1
                pt >= 18f -> 2
                else -> null
            }
        }
        return null
    }

    private fun parseAlignment(raw: ParagraphAlignment?): DocxAlignment = when (raw) {
        ParagraphAlignment.CENTER -> DocxAlignment.CENTER
        ParagraphAlignment.RIGHT -> DocxAlignment.RIGHT
        ParagraphAlignment.BOTH, ParagraphAlignment.DISTRIBUTE -> DocxAlignment.JUSTIFY
        else -> DocxAlignment.LEFT
    }

    private fun parseParagraph(doc: XWPFDocument, p: XWPFParagraph, inTable: Boolean): DocxBlock.Paragraph {
        val runs = mutableListOf<DocxRun>()
        val images = mutableListOf<DocxImage>()

        val iruns: List<IRunElement> = runCatching { p.getIRuns() }.getOrNull().orEmpty()
        if (iruns.isNotEmpty()) {
            for (element in iruns) {
                if (element is XWPFRun) {
                    collectRun(element, element is XWPFHyperlinkRun, runs, images)
                }
            }
        } else {
            for (run in runCatching { p.runs }.getOrNull().orEmpty()) {
                collectRun(run, false, runs, images)
            }
        }

        val styleId = runCatching { p.styleID ?: p.style }.getOrNull()
        val sName = styleName(doc, styleId)
        val text = runs.joinToString("") { it.text }
        val maxFontPt = runs.mapNotNull { it.fontSizePt }.maxOrNull()
        val textSizes = runs.filter { it.text.isNotBlank() }.mapNotNull { it.fontSizePt }
        val uniformFontPt = if (textSizes.isNotEmpty() && maxFontPt != null && (maxFontPt - textSizes.min()) < 1f) maxFontPt else null
        val headingLevel = if (inTable) null else detectHeadingLevel(styleId, sName, text, uniformFontPt)
        val listPrefix = if (inTable) null else listPrefixFor(p, styleId, sName)

        return DocxBlock.Paragraph(
            runs = runs,
            headingLevel = headingLevel,
            alignment = parseAlignment(runCatching { p.alignment }.getOrNull()),
            indentLeftTwips = runCatching { p.indentationLeft }.getOrDefault(0).coerceAtLeast(0),
            spacingBeforeTwips = runCatching { p.spacingBefore }.getOrDefault(0).coerceAtLeast(0),
            spacingAfterTwips = runCatching { p.spacingAfter }.getOrDefault(0).coerceAtLeast(0),
            listPrefix = listPrefix,
            images = images,
        )
    }

    private fun listPrefixFor(p: XWPFParagraph, styleId: String?, styleName: String?): String? {
        val styleKey = listOfNotNull(styleId, styleName).joinToString(" ").lowercase()
        val numId = runCatching { p.numID }.getOrNull()
        val numFmt = runCatching { p.numFmt }.getOrNull()?.lowercase()
        val isListStyle = styleKey.contains("listbullet") || styleKey.contains("listnumber") ||
            styleKey.contains("listparagraph") || styleKey.contains("列表")
        if (numId == null && !isListStyle) return null
        val ordered = when {
            numFmt != null && numFmt != "bullet" && numFmt != "none" -> true
            styleKey.contains("number") || styleKey.contains("decimal") -> true
            else -> false
        }
        return if (ordered) "1. " else "• "
    }

    private fun collectRun(
        run: XWPFRun,
        hyperlink: Boolean,
        runs: MutableList<DocxRun>,
        images: MutableList<DocxImage>,
    ) {
        val text = runCatching { run.text() }.getOrNull().orEmpty()
        if (text.isNotEmpty()) {
            val bold = runCatching { run.isBold }.getOrDefault(false)
            val italic = runCatching { run.isItalic }.getOrDefault(false)
            val strike = runCatching { run.isStrikeThrough }.getOrDefault(false)
            val underline = runCatching {
                val u = run.underline
                u != null && u != UnderlinePatterns.NONE
            }.getOrDefault(false)
            val color = runCatching { run.color }.getOrNull()?.let(::parseDocxHexColor)
            val fontSize = runCatching {
                run.fontSizeAsDouble
            }.getOrNull()?.takeIf { it > 0.0 }?.toFloat()
            val highlight = runCatching {
                val enumName = run.getCTR().rPr?.getHighlightArray()?.firstOrNull()?.getVal()?.toString()
                highlightColor(enumName)
            }.getOrNull()
            val fontFamily = runCatching { run.fontFamily }.getOrNull()?.takeIf { it.isNotBlank() }
            runs.add(
                DocxRun(
                    text = text,
                    bold = bold,
                    italic = italic,
                    underline = underline,
                    strike = strike,
                    color = color,
                    fontSizePt = fontSize,
                    highlight = highlight,
                    fontFamily = fontFamily,
                    hyperlink = hyperlink,
                ),
            )
        }
        val pictures = runCatching { run.embeddedPictures }.getOrNull().orEmpty()
        for (pic in pictures) {
            val data = runCatching { pic.pictureData?.data }.getOrNull() ?: continue
            if (data.isEmpty()) continue
            val bmp = runCatching {
                org.jetbrains.skia.Image.makeFromEncoded(data).toComposeImageBitmap()
            }.getOrNull() ?: continue
            if (bmp.width > 0 && bmp.height > 0) {
                images.add(DocxImage(bmp, bmp.width, bmp.height))
            }
        }
    }

    private fun parseDocxHexColor(raw: String?): Int? {
        val s = raw?.trim().orEmpty().removePrefix("#")
        if (s.length != 6) return null
        val rgb = s.toLongOrNull(16) ?: return null
        return (0xFF000000L or rgb).toInt()
    }

    private fun highlightColor(raw: String?): Int? {
        val key = raw?.trim()?.lowercase()?.replace("_", "").orEmpty()
        return when (key) {
            "yellow" -> 0xFFFFFF00.toInt()
            "green" -> 0xFF00FF00.toInt()
            "cyan" -> 0xFF00FFFF.toInt()
            "magenta" -> 0xFFFF00FF.toInt()
            "blue" -> 0xFF0000FF.toInt()
            "red" -> 0xFFFF0000.toInt()
            "darkblue" -> 0xFF000080.toInt()
            "darkcyan" -> 0xFF008080.toInt()
            "darkgreen" -> 0xFF008000.toInt()
            "darkmagenta" -> 0xFF800080.toInt()
            "darkred" -> 0xFF800000.toInt()
            "darkyellow" -> 0xFF808000.toInt()
            "darkgray" -> 0xFF808080.toInt()
            "lightgray" -> 0xFFC0C0C0.toInt()
            "black" -> 0xFF000000.toInt()
            "white" -> 0xFFFFFFFF.toInt()
            else -> null
        }
    }
}

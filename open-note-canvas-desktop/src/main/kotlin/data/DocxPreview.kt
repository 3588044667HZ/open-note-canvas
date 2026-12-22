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
import org.w3c.dom.Element
import org.w3c.dom.Node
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
    val math: Boolean = false,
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
        val isTocEntry: Boolean = false,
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
 * Paragraph content is read in XML DOM order so Word OMML equations are linearized inline with
 * normal runs; list labels come from numbering.xml (numId/abstractNum/lvl/startOverride).
 */
object DocxPreview {
    const val MAX_PREVIEW_BYTES: Long = 50L * 1024 * 1024
    const val TOO_LARGE_MESSAGE: String = "Document is too large to preview online; please download it instead."
    const val EMPTY_MESSAGE: String = "(Empty document)"

    private val headingRe = Regex("""(?:heading|标题|標題)\s*([1-6])""", RegexOption.IGNORE_CASE)
    private val tocStyleRe = Regex("""(?:^|\s)(?:toc|目录|目錄)\s*[1-9](?:\s|$)""", RegexOption.IGNORE_CASE)
    private val mathTextRe = Regex("""<m:t(?:\s[^>]*)?>(.*?)</m:t>""", RegexOption.DOT_MATCHES_ALL)
    private val xmlEntityRe = Regex("""&(#x[0-9a-fA-F]+|#[0-9]+|lt|gt|amp|quot|apos);""")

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

        val numbering = runCatching {
            doc.numbering?.packagePart?.inputStream?.use { stream ->
                DocxNumbering.parseXml(stream.readBytes().toString(Charsets.UTF_8))
            }
        }.getOrNull()
        val numberer = DocxListNumberer(numbering)

        for (element in doc.bodyElements) {
            when (element) {
                is XWPFParagraph -> {
                    paragraphCount++
                    val block = parseParagraph(doc, element, inTable = false, numberer = numberer)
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
                                val parsed = parseParagraph(doc, p, inTable = true, numberer = numberer)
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

    private fun parseParagraph(
        doc: XWPFDocument,
        p: XWPFParagraph,
        inTable: Boolean,
        numberer: DocxListNumberer,
    ): DocxBlock.Paragraph {
        val runs = mutableListOf<DocxRun>()
        val images = mutableListOf<DocxImage>()

        val iruns: List<IRunElement> = runCatching { p.getIRuns() }.getOrNull().orEmpty()
        val runElements: List<XWPFRun> = if (iruns.isNotEmpty()) {
            iruns.filterIsInstance<XWPFRun>()
        } else {
            runCatching { p.runs }.getOrNull().orEmpty()
        }
        for (run in runElements) collectRunImages(run, images)

        val domRuns = mutableListOf<DocxRun>()
        val domOk = runCatching { collectParagraphDom(p, domRuns) }.getOrDefault(false)
        if (domOk) {
            runs.addAll(domRuns)
        } else {
            for (element in iruns) {
                if (element is XWPFRun) collectRunText(element, element is XWPFHyperlinkRun, runs)
            }
            if (iruns.isEmpty()) {
                for (run in runElements) collectRunText(run, false, runs)
            }
            val fallbackMath = runCatching { fallbackMathText(p) }.getOrNull().orEmpty()
            if (fallbackMath.isNotEmpty()) runs.add(DocxRun(text = fallbackMath, math = true))
        }

        val styleId = runCatching { p.styleID ?: p.style }.getOrNull()
        val sName = styleName(doc, styleId)
        val text = runs.joinToString("") { it.text }
        val maxFontPt = runs.mapNotNull { it.fontSizePt }.maxOrNull()
        val textSizes = runs.filter { it.text.isNotBlank() }.mapNotNull { it.fontSizePt }
        val uniformFontPt = if (textSizes.isNotEmpty() && maxFontPt != null && (maxFontPt - textSizes.min()) < 1f) maxFontPt else null
        val headingLevel = if (inTable) null else detectHeadingLevel(styleId, sName, text, uniformFontPt)

        val rawIndent = runCatching { p.indentationLeft }.getOrDefault(0).coerceAtLeast(0)
        val numId = runCatching { p.numID?.toString() }.getOrNull()
        val ilvl = runCatching { p.numIlvl?.toInt() }.getOrNull() ?: 0
        val numFmt = runCatching { p.numFmt }.getOrNull()
        val styleKey = listOfNotNull(styleId, sName).joinToString(" ").lowercase()
        val tocEntryStyle = !inTable && tocStyleRe.containsMatchIn(styleKey)
        val listPrefix = if (inTable) null else numberer.prefixFor(numId, ilvl, numFmt, styleKey)
        val listIndent = if (listPrefix != null && rawIndent == 0) numberer.indentTwips(numId, ilvl) else 0

        return DocxBlock.Paragraph(
            runs = runs,
            headingLevel = headingLevel,
            alignment = parseAlignment(runCatching { p.alignment }.getOrNull()),
            indentLeftTwips = if (rawIndent > 0) rawIndent else listIndent,
            spacingBeforeTwips = runCatching { p.spacingBefore }.getOrDefault(0).coerceAtLeast(0),
            spacingAfterTwips = runCatching { p.spacingAfter }.getOrDefault(0).coerceAtLeast(0),
            listPrefix = listPrefix,
            images = images,
            isTocEntry = tocEntryStyle,
        )
    }

    // ------------------------------------------------------------------ XML DOM paragraph extraction

    private data class DomRunStyle(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val strike: Boolean = false,
        val color: Int? = null,
        val fontSizePt: Float? = null,
        val highlight: Int? = null,
        val fontFamily: String? = null,
    )

    private fun collectParagraphDom(p: XWPFParagraph, out: MutableList<DocxRun>): Boolean {
        val rootNode = runCatching { p.getCTP().getDomNode() }.getOrNull() ?: return false
        val root = rootNode as? Element ?: return false
        walkParagraphNode(root, out, inHyperlink = false)
        return true
    }

    private fun isMathNamespace(el: Element): Boolean {
        val ns = runCatching { el.namespaceURI }.getOrNull()
        if (ns == DocxOmml.MATH_NS) return true
        val prefix = runCatching { el.prefix }.getOrNull()
            ?: runCatching { el.nodeName?.substringBefore(':', "") }.getOrNull().orEmpty()
        if (prefix == "m") return true
        if (!ns.isNullOrEmpty()) return false
        val name = localNameOf(el)
        return name == "oMath" || name == "oMathPara"
    }

    private fun forEachChildElement(el: Element, action: (Element) -> Unit) {
        val kids = el.childNodes ?: return
        for (i in 0 until kids.length) {
            val k = kids.item(i) ?: continue
            if (k.nodeType == Node.ELEMENT_NODE) action(k as Element)
        }
    }

    private fun firstChildElement(el: Element, name: String): Element? {
        val kids = el.childNodes ?: return null
        for (i in 0 until kids.length) {
            val k = kids.item(i) ?: continue
            if (k.nodeType != Node.ELEMENT_NODE) continue
            val child = k as Element
            if (localNameOf(child) == name) return child
        }
        return null
    }

    private fun textOfDom(el: Element): String {
        val kids = el.childNodes
        if (kids == null || kids.length == 0) return runCatching { el.textContent }.getOrNull().orEmpty()
        val sb = StringBuilder()
        for (i in 0 until kids.length) {
            val k = kids.item(i) ?: continue
            when (k.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> sb.append(k.nodeValue.orEmpty())
                Node.ELEMENT_NODE -> sb.append(textOfDom(k as Element))
            }
        }
        return sb.toString()
    }

    private fun walkParagraphNode(node: Element, out: MutableList<DocxRun>, inHyperlink: Boolean) {
        val name = localNameOf(node)
        if (isMathNamespace(node)) {
            val text = runCatching { DocxOmml.linearize(node) }.getOrDefault("")
            if (text.isNotEmpty()) out.add(DocxRun(text = text, math = true))
            return
        }
        if (name.endsWith("Pr")) return
        when (name) {
            "r" -> parseRunDom(node, inHyperlink, out)
            "hyperlink" -> forEachChildElement(node) { walkParagraphNode(it, out, true) }
            "del", "moveFrom", "instrText", "delText", "fldChar", "drawing", "pict", "object",
            "bookmarkStart", "bookmarkEnd", "proofErr", "commentRangeStart", "commentRangeEnd",
            "commentReference", "footnoteReference", "endnoteReference", "sectPr" -> Unit
            "t" -> {
                val text = textOfDom(node)
                if (text.isNotEmpty()) out.add(DocxRun(text = text, hyperlink = inHyperlink))
            }
            "tab" -> out.add(DocxRun(text = "\t", hyperlink = inHyperlink))
            "br", "cr" -> out.add(DocxRun(text = "\n", hyperlink = inHyperlink))
            else -> forEachChildElement(node) { child ->
                val cn = localNameOf(child)
                if (isMathNamespace(child)) {
                    val text = runCatching { DocxOmml.linearize(child) }.getOrDefault("")
                    if (text.isNotEmpty()) out.add(DocxRun(text = text, math = true))
                } else if (!cn.endsWith("Pr")) {
                    walkParagraphNode(child, out, inHyperlink)
                }
            }
        }
    }

    private fun parseRunDom(runEl: Element, hyperlink: Boolean, out: MutableList<DocxRun>) {
        val style = parseRunStyleDom(runEl)
        val sb = StringBuilder()
        forEachChildElement(runEl) { child ->
            val cn = localNameOf(child)
            when {
                cn.endsWith("Pr") -> Unit
                isMathNamespace(child) -> sb.append(runCatching { DocxOmml.linearize(child) }.getOrDefault(""))
                cn == "t" -> sb.append(textOfDom(child))
                cn == "tab" -> sb.append('\t')
                cn == "br" || cn == "cr" -> sb.append('\n')
                cn == "instrText" || cn == "delText" || cn == "fldChar" || cn == "drawing" ||
                    cn == "pict" || cn == "object" || cn == "lastRenderedPageBreak" -> Unit
                cn == "noBreakHyphen" -> sb.append('-')
                cn == "softHyphen" -> Unit
                cn == "sym" -> appendSymbol(child, sb)
                else -> collectNestedRunText(child, sb)
            }
        }
        if (sb.isNotEmpty()) {
            out.add(
                DocxRun(
                    text = sb.toString(),
                    bold = style.bold,
                    italic = style.italic,
                    underline = style.underline,
                    strike = style.strike,
                    color = style.color,
                    fontSizePt = style.fontSizePt,
                    highlight = style.highlight,
                    fontFamily = style.fontFamily,
                    hyperlink = hyperlink,
                    math = false,
                ),
            )
        }
    }

    private fun collectNestedRunText(el: Element, sb: StringBuilder) {
        val name = localNameOf(el)
        when {
            name.endsWith("Pr") -> return
            isMathNamespace(el) -> {
                sb.append(runCatching { DocxOmml.linearize(el) }.getOrDefault(""))
                return
            }
            name == "t" -> {
                sb.append(textOfDom(el))
                return
            }
            name == "tab" -> {
                sb.append('\t')
                return
            }
            name == "br" || name == "cr" -> {
                sb.append('\n')
                return
            }
            name == "instrText" || name == "delText" || name == "fldChar" || name == "drawing" ||
                name == "pict" || name == "object" || name == "del" || name == "moveFrom" -> return
        }
        forEachChildElement(el) { collectNestedRunText(it, sb) }
    }

    private fun appendSymbol(el: Element, sb: StringBuilder) {
        val raw = attrByLocalName(el, "char")?.trim() ?: return
        val code = raw.toIntOrNull(16) ?: return
        if (code in 1..0xFFFF) sb.append(code.toChar())
    }

    private fun parseOnOffAttr(el: Element): Boolean {
        val raw = attrByLocalName(el, "val")?.trim()?.lowercase()
        if (raw.isNullOrEmpty()) return true
        return raw != "0" && raw != "false" && raw != "off" && raw != "none"
    }

    private fun parseRunStyleDom(runEl: Element): DomRunStyle {
        val rPr = firstChildElement(runEl, "rPr") ?: return DomRunStyle()
        var b: Boolean? = null
        var bCs: Boolean? = null
        var i: Boolean? = null
        var iCs: Boolean? = null
        var underline = false
        var strike = false
        var color: Int? = null
        var fontSize: Float? = null
        var highlight: Int? = null
        var fontFamily: String? = null
        forEachChildElement(rPr) { child ->
            when (localNameOf(child)) {
                "b" -> b = parseOnOffAttr(child)
                "bCs" -> bCs = parseOnOffAttr(child)
                "i" -> i = parseOnOffAttr(child)
                "iCs" -> iCs = parseOnOffAttr(child)
                "u" -> {
                    val v = attrByLocalName(child, "val")?.trim()?.lowercase()
                    underline = v == null || v.isEmpty() || (v != "none" && v != "0" && v != "false" && v != "nil")
                }
                "strike" -> if (parseOnOffAttr(child)) strike = true
                "dstrike" -> if (parseOnOffAttr(child)) strike = true
                "color" -> {
                    val raw = attrByLocalName(child, "val")
                    if (!raw.isNullOrBlank() && !raw.equals("auto", ignoreCase = true)) {
                        parseDocxHexColor(raw)?.let { color = it }
                    }
                }
                "sz" -> parseHalfPointSize(child)?.let { fontSize = it }
                "szCs" -> if (fontSize == null) parseHalfPointSize(child)?.let { fontSize = it }
                "highlight" -> highlightColor(attrByLocalName(child, "val"))?.let { highlight = it }
                "rFonts" -> {
                    val picked = listOf("ascii", "hAnsi", "eastAsia", "cs")
                        .mapNotNull { attrByLocalName(child, it)?.trim()?.takeIf { v -> v.isNotEmpty() } }
                        .firstOrNull()
                    if (picked != null) fontFamily = picked
                }
            }
        }
        return DomRunStyle(
            bold = b == true || bCs == true,
            italic = i == true || iCs == true,
            underline = underline,
            strike = strike,
            color = color,
            fontSizePt = fontSize,
            highlight = highlight,
            fontFamily = fontFamily,
        )
    }

    private fun parseHalfPointSize(el: Element): Float? {
        val raw = attrByLocalName(el, "val")?.trim() ?: return null
        val halfPoints = raw.toFloatOrNull() ?: return null
        if (halfPoints <= 0f) return null
        return halfPoints / 2f
    }

    private fun fallbackMathText(p: XWPFParagraph): String {
        val xml = runCatching { p.getCTP().xmlText() }.getOrNull() ?: return ""
        if (!xml.contains("oMath")) return ""
        return mathTextRe.findAll(xml).joinToString("") { decodeXmlEntities(it.groupValues[1]) }
    }

    private fun decodeXmlEntities(s: String): String {
        if (!s.contains('&')) return s
        return xmlEntityRe.replace(s) { m ->
            val e = m.groupValues[1]
            when {
                e.startsWith("#x", ignoreCase = true) -> e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
                e.startsWith("#") -> e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
                e == "lt" -> "<"
                e == "gt" -> ">"
                e == "amp" -> "&"
                e == "quot" -> "\""
                e == "apos" -> "'"
                else -> m.value
            }
        }
    }

    // ------------------------------------------------------------------ POI run fallback + images

    private fun collectRunText(
        run: XWPFRun,
        hyperlink: Boolean,
        runs: MutableList<DocxRun>,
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
                    math = false,
                ),
            )
        }
    }

    private fun collectRunImages(run: XWPFRun, images: MutableList<DocxImage>) {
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

package ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class CodeBlock(val language: String, val code: String) : MdBlock
    data class ListBlock(val ordered: Boolean, val items: List<MdItem>) : MdBlock
    data class MdItem(val depth: Int, val text: String, val number: Int?) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Table(val header: List<String>, val alignments: List<MdAlign>, val rows: List<List<String>>) : MdBlock
    data class Image(
        val alt: String,
        val src: String,
        val title: String? = null,
        val width: MdLength? = null,
        val height: MdLength? = null,
    ) : MdBlock
    data object Rule : MdBlock
}

enum class MdAlign { LEFT, CENTER, RIGHT }

data class InlineResult(val text: AnnotatedString, val links: List<String>)

/** Only http/https links are allowed; anything else (javascript:, file:, data:, ...) is rendered as plain text. */
fun isSafeHttpUrl(url: String): Boolean {
    val u = url.trim()
    if (!u.startsWith("http://", ignoreCase = true) && !u.startsWith("https://", ignoreCase = true)) return false
    if (u.any { it.isWhitespace() || it.code < 32 || it.code == 127 }) return false
    return u.substringAfter("://").isNotBlank()
}

/** Lightweight, safe, read-only Markdown parser. Raw HTML is never interpreted; it is shown literally. */
object MdParser {
    private val hrRe = Regex("""^ {0,3}(?:(?:\*[ \t]*){3,}|(?:-[ \t]*){3,}|(?:_[ \t]*){3,})$""")
    private val listRe = Regex("""^([ \t]*)([-*+]|\d+[.)])[ \t]+(.*)$""")
    private val quoteRe = Regex("""^ {0,3}>[ \t]?(.*)$""")

    private fun fenceMarker(trimmed: String): Pair<String, String>? = when {
        markdownFenceMarker(trimmed) != null -> markdownFenceMarker(trimmed)!! to trimmed.drop(3).trim()
        else -> null
    }

    private fun isClosingFence(trimmed: String, marker: String): Boolean =
        trimmed.startsWith(marker) && trimmed.drop(marker.length).trim().isEmpty()

    private fun splitTableRow(line: String): List<String>? {
        val t = line.trim()
        if (!t.contains('|')) return null
        val cells = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < t.length) {
            val c = t[i]
            if (c == '\\' && i + 1 < t.length) {
                cur.append(c).append(t[i + 1])
                i += 2
                continue
            }
            if (c == '|') {
                cells.add(cur.toString().trim())
                cur.setLength(0)
                i++
                continue
            }
            cur.append(c)
            i++
        }
        cells.add(cur.toString().trim())
        if (t.startsWith("|") && cells.isNotEmpty()) cells.removeAt(0)
        if (t.endsWith("|") && !t.endsWith("\\|") && cells.isNotEmpty()) cells.removeAt(cells.size - 1)
        return cells
    }

    private fun parseTableDelimiters(line: String): List<MdAlign>? {
        val cells = splitTableRow(line) ?: return null
        if (cells.isEmpty()) return null
        val aligns = ArrayList<MdAlign>(cells.size)
        for (cell in cells) {
            val s = cell.trim()
            if (!Regex("^:?-+:?$").matches(s)) return null
            val left = s.startsWith(":")
            val right = s.endsWith(":")
            aligns.add(
                when {
                    left && right -> MdAlign.CENTER
                    right -> MdAlign.RIGHT
                    else -> MdAlign.LEFT
                },
            )
        }
        return aligns
    }

    fun parse(markdown: String, mathTokens: Map<String, MathFormula> = emptyMap()): List<MdBlock> {
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ").split('\n')
        val blocks = mutableListOf<MdBlock>()
        var i = 0
        val n = lines.size
        while (i < n) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                i++
                continue
            }
            val fence = fenceMarker(trimmed)
            if (fence != null) {
                val marker = fence.first
                val lang = fence.second
                i++
                val code = StringBuilder()
                while (i < n && !isClosingFence(lines[i].trim(), marker)) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[i])
                    i++
                }
                if (i < n) i++
                blocks.add(MdBlock.CodeBlock(lang, code.toString()))
                continue
            }
            if (hrRe.matches(line)) {
                blocks.add(MdBlock.Rule)
                i++
                continue
            }
            if (trimmed.startsWith("!") && trimmed.length >= 2 && trimmed[1] == '[') {
                val image = parseMdImageAt(trimmed, 0)?.takeIf { it.end == trimmed.length }
                if (image != null) {
                    val cleanedAlt = cleanImageAlt(image.alt, mathTokens)
                    val displayAlt = cleanedAlt.ifBlank { "Image" }
                    val src = image.src.trim()
                    i++
                    if (isSafeImageTarget(src)) {
                        blocks.add(MdBlock.Image(displayAlt, src, image.title, image.width, image.height))
                    } else {
                        blocks.add(MdBlock.Paragraph(displayAlt))
                    }
                    continue
                }
            }
            val heading = parseMarkdownAtxHeading(line)
            if (heading != null) {
                if (heading.title.isNotEmpty()) blocks.add(MdBlock.Heading(heading.level, heading.title))
                i++
                continue
            }
            val tableHeader = splitTableRow(line)
            if (tableHeader != null && i + 1 < n) {
                val aligns = parseTableDelimiters(lines[i + 1])
                if (aligns != null && aligns.size == tableHeader.size) {
                    val rows = mutableListOf<List<String>>()
                    i += 2
                    while (i < n) {
                        val cur = lines[i]
                        if (cur.trim().isEmpty()) break
                        if (fenceMarker(cur.trim()) != null || hrRe.matches(cur) ||
                            parseMarkdownAtxHeading(cur) != null || quoteRe.containsMatchIn(cur)
                        ) break
                        val cells = splitTableRow(cur) ?: break
                        rows.add(List(aligns.size) { idx -> cells.getOrElse(idx) { "" } })
                        i++
                    }
                    blocks.add(MdBlock.Table(tableHeader, aligns, rows))
                    continue
                }
            }
            if (quoteRe.containsMatchIn(line)) {
                val qlines = mutableListOf<String>()
                while (i < n) {
                    val m = quoteRe.find(lines[i]) ?: break
                    qlines.add(m.groupValues[1])
                    i++
                }
                blocks.add(MdBlock.Quote(qlines.joinToString("\n").trimEnd()))
                continue
            }
            val firstList = listRe.find(line)
            if (firstList != null) {
                val ordered = firstList.groupValues[2].first().isDigit()
                val items = mutableListOf<MdBlock.MdItem>()
                while (i < n) {
                    val cur = lines[i]
                    val m = listRe.find(cur)
                    if (m != null) {
                        val isOrdered = m.groupValues[2].first().isDigit()
                        if (isOrdered != ordered) break
                        val indent = m.groupValues[1].length
                        val depth = (indent / 2).coerceIn(0, 6)
                        val num = if (isOrdered) m.groupValues[2].dropLast(1).toIntOrNull() else null
                        items.add(MdBlock.MdItem(depth, m.groupValues[3].trim(), num))
                        i++
                    } else if (cur.trim().isEmpty()) {
                        var j = i + 1
                        while (j < n && lines[j].trim().isEmpty()) j++
                        val next = if (j < n) listRe.find(lines[j]) else null
                        if (next != null && next.groupValues[2].first().isDigit() == ordered) {
                            i = j
                        } else {
                            break
                        }
                    } else if (cur.startsWith("  ") && items.isNotEmpty()) {
                        val last = items.removeAt(items.size - 1)
                        items.add(last.copy(text = last.text + "\n" + cur.trim()))
                        i++
                    } else {
                        break
                    }
                }
                blocks.add(MdBlock.ListBlock(ordered, items))
                continue
            }
            val para = mutableListOf<String>()
            var setextLevel: Int? = null
            while (i < n) {
                val cur = lines[i]
                val t = cur.trim()
                if (t.isEmpty()) break
                if (para.isNotEmpty()) {
                    val setext = markdownSetextUnderlineLevel(cur)
                    if (setext != null) {
                        setextLevel = setext
                        i++
                        break
                    }
                }
                if (fenceMarker(t) != null || hrRe.matches(cur) || parseMarkdownAtxHeading(cur) != null ||
                    quoteRe.containsMatchIn(cur) || listRe.containsMatchIn(cur)
                ) break
                if (para.isNotEmpty() && t.startsWith("!") && t.length >= 2 && t[1] == '[') {
                    val image = parseMdImageAt(t, 0)
                    if (image != null && image.end == t.length) break
                }
                para.add(t)
                i++
            }
            if (para.isEmpty()) {
                i++
            } else if (setextLevel != null) {
                val title = para.joinToString("\n").trim()
                if (title.isNotEmpty()) blocks.add(MdBlock.Heading(setextLevel, title))
            } else {
                blocks.add(MdBlock.Paragraph(para.joinToString("\n")))
            }
        }
        return blocks
    }

    fun parseInline(text: String): InlineResult {
        val links = mutableListOf<String>()
        val builder = AnnotatedString.Builder()
        appendInline(builder, text, links, null, null)
        return InlineResult(builder.toAnnotatedString(), links)
    }

    internal fun parseInline(
        text: String,
        mathTokens: Map<String, MathFormula>,
        onMath: (AnnotatedString.Builder, MathFormula) -> Unit,
    ): InlineResult {
        val links = mutableListOf<String>()
        val builder = AnnotatedString.Builder()
        appendInline(builder, text, links, mathTokens, onMath)
        return InlineResult(builder.toAnnotatedString(), links)
    }

    private fun findMathTokenAt(text: String, index: Int, tokens: Map<String, MathFormula>): MathFormula? {
        if (tokens.isEmpty()) return null
        for ((token, formula) in tokens) {
            if (text.startsWith(token, index)) return formula
        }
        return null
    }

    private data class LinkParse(val label: String, val url: String, val end: Int)

    private fun parseLink(text: String, start: Int): LinkParse? {
        var i = start + 1
        val label = StringBuilder()
        var closed = -1
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\\' && i + 1 < text.length) {
                label.append(ch).append(text[i + 1])
                i += 2
                continue
            }
            if (ch == '[') return null
            if (ch == ']') {
                closed = i
                break
            }
            label.append(ch)
            i++
        }
        if (closed < 0 || closed + 1 >= text.length || text[closed + 1] != '(') return null
        val closeParen = text.indexOf(')', closed + 2)
        if (closeParen < 0) return null
        val rawUrl = text.substring(closed + 2, closeParen).trim()
        if (rawUrl.isEmpty()) return null
        return LinkParse(label.toString(), rawUrl, closeParen + 1)
    }

    private fun findClosingDouble(text: String, start: Int, delim: String): Int {
        var i = start
        while (i <= text.length - delim.length) {
            if (text[i] == '\\') {
                i += 2
                continue
            }
            if (text.startsWith(delim, i)) return if (i > start) i else -1
            i++
        }
        return -1
    }

    private fun findClosingSingle(text: String, start: Int, delim: Char): Int {
        var i = start
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (ch == delim && i > start && !text[i - 1].isWhitespace()) {
                if (i + 1 >= text.length || !text[i + 1].isLetterOrDigit()) return i
            }
            i++
        }
        return -1
    }

    private fun appendInline(
        b: AnnotatedString.Builder,
        text: String,
        links: MutableList<String>,
        mathTokens: Map<String, MathFormula>?,
        onMath: ((AnnotatedString.Builder, MathFormula) -> Unit)?,
    ) {
        var i = 0
        val n = text.length
        while (i < n) {
            if (mathTokens != null) {
                val formula = findMathTokenAt(text, i, mathTokens)
                if (formula != null) {
                    if (onMath != null) onMath(b, formula) else b.append(formula.raw)
                    i += formula.token.length
                    continue
                }
            }
            val c = text[i]
            if (c == '!' && i + 1 < n && text[i + 1] == '[') {
                val image = parseMdImageAt(text, i)
                if (image != null) {
                    val alt = cleanImageAlt(image.alt, mathTokens ?: emptyMap())
                    b.append(alt.ifBlank { "Image" })
                    i = image.end
                    continue
                }
            }
            if (c == '\\' && i + 1 < n) {
                b.append(text[i + 1])
                i += 2
                continue
            }
            if (c == '`') {
                var run = 0
                while (i + run < n && text[i + run] == '`') run++
                val delim = "`".repeat(run)
                val close = text.indexOf(delim, i + run)
                if (close >= 0) {
                    val code = text.substring(i + run, close).trim()
                    b.pushStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = Color(0xFFF1F5F9),
                            fontSize = 13.sp,
                        ),
                    )
                    b.append(code)
                    b.pop()
                    i = close + run
                    continue
                }
            }
            if (c == '[') {
                val link = parseLink(text, i)
                if (link != null) {
                    if (isSafeHttpUrl(link.url)) {
                        links.add(link.url)
                        b.pushLink(
                            LinkAnnotation.Url(
                                url = link.url,
                                styles = TextLinkStyles(
                                    style = SpanStyle(color = InkBlue, textDecoration = TextDecoration.Underline),
                                ),
                            ),
                        )
                        appendInline(b, link.label, links, mathTokens, onMath)
                        b.pop()
                    } else {
                        b.append(text.substring(i, link.end))
                    }
                    i = link.end
                    continue
                }
            }
            if (c == '*') {
                if (text.startsWith("***", i)) {
                    val close = findClosingDouble(text, i + 3, "***")
                    if (close > 0) {
                        b.pushStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic))
                        appendInline(b, text.substring(i + 3, close), links, mathTokens, onMath)
                        b.pop()
                        i = close + 3
                        continue
                    }
                }
                if (text.startsWith("**", i)) {
                    val close = findClosingDouble(text, i + 2, "**")
                    if (close > 0) {
                        b.pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                        appendInline(b, text.substring(i + 2, close), links, mathTokens, onMath)
                        b.pop()
                        i = close + 2
                        continue
                    }
                }
                val close = findClosingSingle(text, i + 1, '*')
                if (close > 0) {
                    b.pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    appendInline(b, text.substring(i + 1, close), links, mathTokens, onMath)
                    b.pop()
                    i = close + 1
                    continue
                }
                b.append(c)
                i++
                continue
            }
            if (c == '_' && (i == 0 || !text[i - 1].isLetterOrDigit())) {
                if (text.startsWith("__", i)) {
                    val close = findClosingDouble(text, i + 2, "__")
                    if (close > 0 && (close + 2 >= n || !text[close + 2].isLetterOrDigit())) {
                        b.pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                        appendInline(b, text.substring(i + 2, close), links, mathTokens, onMath)
                        b.pop()
                        i = close + 2
                        continue
                    }
                }
                val close = findClosingSingle(text, i + 1, '_')
                if (close > 0) {
                    b.pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    appendInline(b, text.substring(i + 1, close), links, mathTokens, onMath)
                    b.pop()
                    i = close + 1
                    continue
                }
            }
            b.append(c)
            i++
        }
    }
}

private data class MathInlineBinding(
    val text: AnnotatedString,
    val inlineContent: Map<String, InlineTextContent>,
)

@Composable
private fun rememberMathInlineBinding(
    text: String,
    formulaByToken: Map<String, MathFormula>,
    fontSize: TextUnit,
    color: Color,
): MathInlineBinding {
    val density = LocalDensity.current
    val unitScale = (density.density * density.fontScale).coerceAtLeast(0.01f)
    val sizePx = (fontSize.value * unitScale).coerceIn(6f, 96f)
    val colorArgb = color.toArgb()
    return remember(text, formulaByToken, sizePx, colorArgb, density.density, density.fontScale) {
        if (formulaByToken.isEmpty()) {
            MathInlineBinding(MdParser.parseInline(text).text, emptyMap())
        } else {
            val inlineMap = LinkedHashMap<String, InlineTextContent>()
            val result = MdParser.parseInline(text, formulaByToken) { b, formula ->
                val rendered = MarkdownMathRenderer.render(formula.tex, sizePx, colorArgb, formula.display)
                val wSp = (rendered.widthPx / unitScale).coerceAtLeast(1f).sp
                val hSp = (rendered.heightPx / unitScale).coerceAtLeast(1f).sp
                val id = formula.token
                inlineMap[id] = InlineTextContent(
                    Placeholder(
                        width = wSp,
                        height = hSp,
                        placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                    ),
                ) {
                    Image(
                        bitmap = rendered.bitmap,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                }
                b.appendInlineContent(alternateText = formula.raw, id = id)
            }
            MathInlineBinding(result.text, inlineMap)
        }
    }
}

@Composable
private fun MarkdownMathBlock(
    formula: MathFormula,
    fontSize: TextUnit,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val unitScale = (density.density * density.fontScale).coerceAtLeast(0.01f)
    val sizePx = (fontSize.value * unitScale).coerceIn(6f, 96f)
    val colorArgb = color.toArgb()
    val rendered = remember(formula.tex, sizePx, colorArgb, formula.display) {
        MarkdownMathRenderer.render(formula.tex, sizePx, colorArgb, formula.display)
    }
    val widthDp = (rendered.widthPx / density.density).dp
    val heightDp = (rendered.heightPx / density.density).dp
    Box(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 6.dp),
    ) {
        Image(
            bitmap = rendered.bitmap,
            contentDescription = formula.raw,
            modifier = Modifier.width(widthDp).height(heightDp),
            contentScale = ContentScale.Fit,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 0.dp,
    headingRequesters: List<BringIntoViewRequester>? = null,
    imageResolver: MarkdownImageResolver? = null,
) {
    val extracted = remember(markdown) { MarkdownMath.extract(markdown) }
    val formulaByToken = remember(extracted) { extracted.formulaMap() }
    val blocks = remember(extracted, formulaByToken) { MdParser.parse(extracted.withPlaceholders, formulaByToken) }
    val headingOrdinals = remember(blocks) {
        var next = 0
        IntArray(blocks.size) { idx -> if (blocks[idx] is MdBlock.Heading) next++ else -1 }
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        blocks.forEachIndexed { blockIdx, block ->
            when (block) {
                is MdBlock.Heading -> {
                    val size = when (block.level) {
                        1 -> 26.sp
                        2 -> 22.sp
                        3 -> 19.sp
                        4 -> 17.sp
                        5 -> 15.sp
                        else -> 14.sp
                    }
                    val inline = rememberMathInlineBinding(block.text, formulaByToken, size, InkSlate)
                    val requester = headingRequesters?.getOrNull(headingOrdinals[blockIdx])
                    Text(
                        text = inline.text,
                        inlineContent = inline.inlineContent,
                        fontSize = size,
                        fontWeight = FontWeight.Bold,
                        color = InkSlate,
                        lineHeight = (size.value * 1.35f).sp,
                        modifier = Modifier
                            .padding(start = horizontalPadding)
                            .padding(top = if (block.level <= 2) 8.dp else 2.dp)
                            .then(if (requester != null) Modifier.bringIntoViewRequester(requester) else Modifier),
                    )
                }
                is MdBlock.Paragraph -> {
                    val displayFormula = formulaByToken[block.text.trim()]?.takeIf { it.display }
                    if (displayFormula != null) {
                        MarkdownMathBlock(
                            formula = displayFormula,
                            fontSize = 18.sp,
                            color = InkSlate,
                            modifier = Modifier.padding(start = horizontalPadding),
                        )
                    } else {
                        val inline = rememberMathInlineBinding(block.text, formulaByToken, 16.sp, InkSlate)
                        Text(
                            text = inline.text,
                            inlineContent = inline.inlineContent,
                            style = MaterialTheme.typography.bodyLarge,
                            color = InkSlate,
                            lineHeight = 25.sp,
                            modifier = Modifier.padding(start = horizontalPadding),
                        )
                    }
                }
                is MdBlock.CodeBlock -> {
                    Column(
                        modifier = Modifier
                            .padding(start = horizontalPadding)
                            .fillMaxWidth()
                            .background(Color(0xFFF1F5F9), RoundedCornerShape(8.dp))
                            .border(1.dp, PanelBorder, RoundedCornerShape(8.dp))
                            .padding(12.dp),
                    ) {
                        if (block.language.isNotBlank()) {
                            Text(block.language, fontSize = 11.sp, color = MutedText, modifier = Modifier.padding(bottom = 6.dp))
                        }
                        Text(
                            text = block.code,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            color = InkSlate,
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                        )
                    }
                }
                is MdBlock.ListBlock -> {
                    Column(
                        modifier = Modifier.padding(start = horizontalPadding),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        block.items.forEachIndexed { idx, item ->
                            Row(verticalAlignment = Alignment.Top) {
                                Box(Modifier.width((24 + item.depth * 18).dp)) {
                                    Text(
                                        text = if (block.ordered) "${item.number ?: (idx + 1)}." else "•",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MutedText,
                                    )
                                }
                                val inline = rememberMathInlineBinding(item.text, formulaByToken, 16.sp, InkSlate)
                                Text(
                                    text = inline.text,
                                    inlineContent = inline.inlineContent,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = InkSlate,
                                    lineHeight = 24.sp,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                is MdBlock.Quote -> {
                    Row(
                        modifier = Modifier.padding(start = horizontalPadding).fillMaxWidth(),
                    ) {
                        Box(
                            Modifier
                                .width(3.dp)
                                .height(20.dp)
                                .background(InkBlue, RoundedCornerShape(2.dp)),
                        )
                        val inline = rememberMathInlineBinding(block.text, formulaByToken, 16.sp, MutedText)
                        Text(
                            text = inline.text,
                            inlineContent = inline.inlineContent,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MutedText,
                            lineHeight = 24.sp,
                            modifier = Modifier.padding(start = 10.dp).weight(1f),
                        )
                    }
                }
                is MdBlock.Table -> {
                    val cols = block.header.size
                    val allRows = listOf(block.header) + block.rows
                    Column(
                        modifier = Modifier
                            .padding(start = horizontalPadding)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, PanelBorder, RoundedCornerShape(8.dp)),
                    ) {
                        allRows.forEachIndexed { rIdx, row ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (rIdx == 0) PanelBg else Color.Transparent),
                            ) {
                                for (c in 0 until cols) {
                                    val cell = row.getOrElse(c) { "" }
                                    val binding = rememberMathInlineBinding(cell, formulaByToken, 15.sp, InkSlate)
                                    Text(
                                        text = binding.text,
                                        inlineContent = binding.inlineContent,
                                        modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 7.dp),
                                        fontSize = 15.sp,
                                        lineHeight = 22.sp,
                                        fontWeight = if (rIdx == 0) FontWeight.SemiBold else FontWeight.Normal,
                                        color = InkSlate,
                                        textAlign = when (block.alignments.getOrElse(c) { MdAlign.LEFT }) {
                                            MdAlign.LEFT -> TextAlign.Start
                                            MdAlign.CENTER -> TextAlign.Center
                                            MdAlign.RIGHT -> TextAlign.End
                                        },
                                    )
                                }
                            }
                            if (rIdx < allRows.size - 1) HorizontalDivider(color = PanelBorder)
                        }
                    }
                }
                is MdBlock.Image -> {
                    MarkdownImageBlock(
                        image = block,
                        formulaByToken = formulaByToken,
                        imageResolver = imageResolver,
                        modifier = Modifier.padding(start = horizontalPadding),
                    )
                }
                MdBlock.Rule -> HorizontalDivider(color = PanelBorder, modifier = Modifier.padding(start = horizontalPadding, top = 4.dp, bottom = 4.dp))
                else -> Unit
            }
        }
    }
}

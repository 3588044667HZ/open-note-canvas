package ui

import data.DocxBlock
import data.DocxDocument
import data.PdfOutlineEntry
import data.flattenPdfOutline

/** One row shown in the generic outline drawer (already flattened; level is 0-based indentation). */
data class OutlineDrawerEntry(
    val title: String,
    val level: Int = 0,
    val hint: String? = null,
)

/**
 * One Markdown heading found in the raw draft. Offsets are character offsets into the original
 * text (so the editor can move its cursor/selection straight to the heading line/title).
 */
data class MarkdownOutlineEntry(
    val title: String,
    val level: Int,
    val line: Int,
    val startOffset: Int,
    val titleStartOffset: Int,
    val titleEndOffset: Int,
) {
    val indent: Int get() = (level - 1).coerceIn(0, 5)
}

/** One heading of a parsed Word document; [blockIndex] is the index into `DocxDocument.blocks`. */
data class WordOutlineEntry(
    val title: String,
    val level: Int,
    val blockIndex: Int,
) {
    val indent: Int get() = (level - 1).coerceIn(0, 5)
}

internal data class MarkdownAtxHeading(
    val level: Int,
    val title: String,
    val titleStart: Int,
    val titleEnd: Int,
)

/**
 * Parses one commonmark-style ATX heading line (`# Title`, up to 3 leading spaces, 1..6 `#`
 * followed by whitespace or end-of-line, optional closing `#` run preceded by whitespace).
 * Returns null when [line] is not an ATX heading.
 */
internal fun parseMarkdownAtxHeading(line: String): MarkdownAtxHeading? {
    var i = 0
    while (i < line.length && i < 3 && line[i] == ' ') i++
    val hashStart = i
    while (i < line.length && line[i] == '#') i++
    val level = i - hashStart
    if (level !in 1..6) return null
    if (i < line.length && line[i] != ' ' && line[i] != '\t') return null
    var contentStart = i
    while (contentStart < line.length && (line[contentStart] == ' ' || line[contentStart] == '\t')) contentStart++
    var contentEnd = line.length
    while (contentEnd > contentStart && (line[contentEnd - 1] == ' ' || line[contentEnd - 1] == '\t')) contentEnd--
    // Optional closing sequence: a run of '#' that is the whole content or preceded by whitespace.
    var hashRunStart = contentEnd
    while (hashRunStart > contentStart && line[hashRunStart - 1] == '#') hashRunStart--
    if (hashRunStart < contentEnd) {
        if (hashRunStart == contentStart) {
            contentEnd = contentStart
        } else if (line[hashRunStart - 1] == ' ' || line[hashRunStart - 1] == '\t') {
            contentEnd = hashRunStart
            while (contentEnd > contentStart && (line[contentEnd - 1] == ' ' || line[contentEnd - 1] == '\t')) contentEnd--
        }
    }
    return MarkdownAtxHeading(level, line.substring(contentStart, contentEnd), contentStart, contentEnd)
}

/** Returns the precedence for a Setext underline line: 1 for `===`, 2 for `---`, null otherwise. */
internal fun markdownSetextUnderlineLevel(line: String): Int? {
    var i = 0
    while (i < line.length && i < 3 && line[i] == ' ') i++
    if (i >= line.length) return null
    val ch = line[i]
    if (ch != '=' && ch != '-') return null
    var j = i
    while (j < line.length && line[j] == ch) j++
    if (j == i) return null
    while (j < line.length && (line[j] == ' ' || line[j] == '\t')) j++
    if (j != line.length) return null
    return if (ch == '=') 1 else 2
}

/** Fence marker (``` or ~~~) of a trimmed line, or null. Shared with [MdParser] for consistency. */
internal fun markdownFenceMarker(trimmed: String): String? = when {
    trimmed.startsWith("```") -> "```"
    trimmed.startsWith("~~~") -> "~~~"
    else -> null
}

/**
 * Pure Kotlin Markdown outline parser: ATX `#`..`######` headings (ignoring fenced code blocks,
 * stripping optional closing hashes) plus single/multi-line Setext headings (`===`/`---` directly
 * under a paragraph). Thematic breaks (`---` after a blank line, `- - -`, `***`, `___`) are never
 * treated as headings. Empty headings are omitted. Line numbers are 1-based.
 */
object MarkdownOutline {
    private val hrRe = Regex("""^ {0,3}(?:(?:\*[ \t]*){3,}|(?:-[ \t]*){3,}|(?:_[ \t]*){3,})$""")
    private val quoteRe = Regex("""^ {0,3}>""")
    private val listRe = Regex("""^[ \t]*(?:[-*+]|\d+[.)])[ \t]+""")

    private data class Line(val number: Int, val start: Int, val text: String)

    private fun splitLines(markdown: String): List<Line> {
        val lines = ArrayList<Line>()
        var pos = 0
        var number = 1
        while (true) {
            val nl = markdown.indexOf('\n', pos)
            val end = if (nl < 0) markdown.length else nl
            var textEnd = end
            if (textEnd > pos && markdown[textEnd - 1] == '\r') textEnd--
            lines.add(Line(number, pos, markdown.substring(pos, textEnd)))
            if (nl < 0) break
            pos = nl + 1
            number++
        }
        return lines
    }

    fun parse(markdown: String): List<MarkdownOutlineEntry> {
        if (markdown.isEmpty()) return emptyList()
        val out = ArrayList<MarkdownOutlineEntry>()
        val lines = splitLines(markdown)
        var fence: String? = null
        val para = ArrayList<Line>()
        for (line in lines) {
            val trimmed = line.text.trim()
            if (fence != null) {
                if (trimmed.startsWith(fence) && trimmed.drop(fence.length).trim().isEmpty()) fence = null
                continue
            }
            if (trimmed.isEmpty()) {
                para.clear()
                continue
            }
            val marker = markdownFenceMarker(trimmed)
            if (marker != null) {
                para.clear()
                fence = marker
                continue
            }
            if (para.isNotEmpty()) {
                val setext = markdownSetextUnderlineLevel(line.text)
                if (setext != null) {
                    emitSetext(out, para, setext)
                    para.clear()
                    continue
                }
            }
            val atx = parseMarkdownAtxHeading(line.text)
            if (atx != null) {
                para.clear()
                if (atx.title.isNotBlank()) {
                    out.add(
                        MarkdownOutlineEntry(
                            title = atx.title,
                            level = atx.level,
                            line = line.number,
                            startOffset = line.start,
                            titleStartOffset = (line.start + atx.titleStart).coerceAtMost(markdown.length),
                            titleEndOffset = (line.start + atx.titleEnd).coerceAtMost(markdown.length),
                        ),
                    )
                }
                continue
            }
            if (hrRe.matches(line.text)) {
                para.clear()
                continue
            }
            if (quoteRe.containsMatchIn(line.text)) {
                para.clear()
                continue
            }
            if (listRe.containsMatchIn(line.text)) {
                para.clear()
                continue
            }
            para.add(line)
        }
        return out
    }

    private fun emitSetext(out: MutableList<MarkdownOutlineEntry>, para: List<Line>, level: Int) {
        val title = para.joinToString(" ") { it.text.trim() }.trim()
        if (title.isEmpty()) return
        val first = para.first()
        val last = para.last()
        var lead = 0
        while (lead < first.text.length && first.text[lead].isWhitespace()) lead++
        var end = last.text.length
        while (end > 0 && last.text[end - 1].isWhitespace()) end--
        out.add(
            MarkdownOutlineEntry(
                title = title,
                level = level,
                line = first.number,
                startOffset = first.start,
                titleStartOffset = first.start + lead,
                titleEndOffset = last.start + end,
            ),
        )
    }
}

/** Extracts a flat heading outline (level 1..6) from parsed Word blocks, skipping TOC/empty titles. */
object WordOutline {
    private val whitespaceRe = Regex("""\s+""")
    private val tocLineRe = Regex("""(?:\.{3,}|…{2,}|·{2,}|_{3,})\s*\d+\s*$""")

    fun displayTitle(raw: String): String = raw.replace(whitespaceRe, " ").trim()

    fun isTocLikeTitle(title: String): Boolean = tocLineRe.containsMatchIn(title)

    fun extract(blocks: List<DocxBlock>): List<WordOutlineEntry> {
        val out = ArrayList<WordOutlineEntry>()
        blocks.forEachIndexed { index, block ->
            if (block !is DocxBlock.Paragraph) return@forEachIndexed
            if (block.isTocEntry) return@forEachIndexed
            val level = block.headingLevel?.takeIf { it in 1..6 } ?: return@forEachIndexed
            val title = displayTitle(block.text)
            if (title.isEmpty() || isTocLikeTitle(title)) return@forEachIndexed
            out.add(WordOutlineEntry(title = title, level = level, blockIndex = index))
        }
        return out
    }

    fun extract(doc: DocxDocument): List<WordOutlineEntry> = extract(doc.blocks)
}

fun buildWordOutline(blocks: List<DocxBlock>): List<WordOutlineEntry> = WordOutline.extract(blocks)

fun buildWordOutline(doc: DocxDocument): List<WordOutlineEntry> = WordOutline.extract(doc)

fun pdfOutlineDrawerEntries(entries: List<PdfOutlineEntry>): List<OutlineDrawerEntry> =
    flattenPdfOutline(entries).map { row ->
        OutlineDrawerEntry(
            title = row.entry.title,
            level = row.depth.coerceIn(0, 7),
            hint = "p.${row.entry.pageIndex + 1}",
        )
    }

fun markdownOutlineDrawerEntries(entries: List<MarkdownOutlineEntry>): List<OutlineDrawerEntry> =
    entries.map { OutlineDrawerEntry(title = it.title, level = it.indent, hint = "L${it.line}") }

fun wordOutlineDrawerEntries(entries: List<WordOutlineEntry>): List<OutlineDrawerEntry> =
    entries.map { OutlineDrawerEntry(title = it.title, level = it.indent) }

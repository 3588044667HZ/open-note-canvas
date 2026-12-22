package com.opennote.canvas.library

/**
 * One outline entry shared by the PDF / Word / Markdown outline drawers.
 *
 * [level] is 1-based (1 = top level). [pageIndex] is 0-based and used by PDF entries.
 * [line] (0-based line number) and [offset] (0-based char offset of the heading line start in the
 * source text) are used by Markdown entries for cursor/preview jumps.
 */
data class OutlineEntry(
    val id: String,
    val title: String,
    val level: Int,
    val pageIndex: Int? = null,
    val line: Int? = null,
    val offset: Int? = null,
)

/**
 * Pure Kotlin Markdown outline parser.
 *
 * Supports ATX headings (`#`..`######`, optional closing hashes), optional Setext headings
 * (`===` / `---` immediately below a paragraph line) and ignores lines inside ``` / ~~~ fenced
 * code blocks. Line/offset rules mirror `parseCloudMarkdown` in CloudLibraryMarkdown.kt so the
 * n-th outline entry maps to the n-th rendered heading block.
 */
object MarkdownOutline {
    const val MAX_ENTRIES = 500

    private val ATX_RE = Regex("^ {0,3}(#{1,6})(?:[ \\t]+(.*?))?[ \\t]*$")
    private val CLOSING_HASHES_RE = Regex("^(.*?)[ \\t]+#+$")
    private val SETEXT_RE = Regex("^ {0,3}(=+|-+)[ \\t]*$")
    private val HR_RE = Regex("^([-*_])(\\s*\\1){2,}$")
    private val UL_RE = Regex("^(\\s*)([-*+])\\s+(.*)$")
    private val OL_RE = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")

    /**
     * Parses one raw line as an ATX heading, returning `(level, title)` or null. Closing hash
     * runs are stripped only when preceded by whitespace (CommonMark); the title is trimmed but
     * internal whitespace is preserved.
     */
    fun parseAtxHeading(line: String): Pair<Int, String>? {
        val m = ATX_RE.matchEntire(line) ?: return null
        val level = m.groupValues[1].length
        val raw = m.groupValues[2]
        return level to stripClosingHashes(raw)
    }

    /** Returns 1 for `===`, 2 for `---` (Setext underline), or null. Never treats `***` as Setext. */
    fun parseSetextLevel(line: String): Int? {
        val m = SETEXT_RE.matchEntire(line) ?: return null
        return if (m.groupValues[1][0] == '=') 1 else 2
    }

    private fun stripClosingHashes(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.all { it == '#' }) return ""
        val m = CLOSING_HASHES_RE.matchEntire(trimmed)
        return if (m != null) m.groupValues[1].trimEnd() else trimmed
    }

    /** Parses [source] into outline entries in document order (max [maxEntries], default 500). */
    fun parse(source: String, maxEntries: Int = MAX_ENTRIES): List<OutlineEntry> {
        if (source.isEmpty() || maxEntries <= 0) return emptyList()
        val lines = splitLines(source)
        val out = ArrayList<OutlineEntry>()
        val para = ArrayList<String>()
        var paraStartLine = 0
        var paraStartOffset = 0
        var i = 0
        while (i < lines.size) {
            val sl = lines[i]
            val line = sl.text
            val trimmed = line.trim()

            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                val fence = trimmed.take(3)
                para.clear()
                i++
                while (i < lines.size && !lines[i].text.trim().startsWith(fence)) i++
                if (i < lines.size) i++
                continue
            }
            if (trimmed.isEmpty()) {
                para.clear()
                i++
                continue
            }

            val atx = parseAtxHeading(line)
            if (atx != null) {
                para.clear()
                addEntry(out, maxEntries, atx.first, atx.second, sl.number, sl.start)
                i++
                continue
            }

            if (para.isNotEmpty()) {
                val setext = parseSetextLevel(line)
                if (setext != null) {
                    val title = para.joinToString(" ").trim()
                    val lineNo = paraStartLine
                    val offset = paraStartOffset
                    para.clear()
                    addEntry(out, maxEntries, setext, title, lineNo, offset)
                    i++
                    continue
                }
            }

            if (HR_RE.matches(trimmed)) {
                para.clear()
                i++
                continue
            }
            if (trimmed.startsWith(">")) {
                para.clear()
                while (i < lines.size && lines[i].text.trim().startsWith(">")) i++
                continue
            }
            if (UL_RE.find(line) != null) {
                para.clear()
                i++
                continue
            }
            if (OL_RE.find(line) != null) {
                para.clear()
                i++
                continue
            }

            if (para.isEmpty()) {
                paraStartLine = sl.number
                paraStartOffset = sl.start
            }
            para.add(trimmed)
            i++
        }
        return out
    }

    private fun addEntry(
        out: MutableList<OutlineEntry>,
        maxEntries: Int,
        level: Int,
        rawTitle: String,
        line: Int,
        offset: Int,
    ) {
        if (out.size >= maxEntries) return
        val title = rawTitle.trim()
        if (title.isEmpty()) return
        out.add(
            OutlineEntry(
                id = "md-${out.size}",
                title = title,
                level = level.coerceIn(1, 6),
                line = line,
                offset = offset,
            ),
        )
    }

    private data class SourceLine(val text: String, val start: Int, val number: Int)

    private fun splitLines(source: String): List<SourceLine> {
        val lines = ArrayList<SourceLine>()
        var start = 0
        var number = 0
        while (true) {
            var end = start
            while (end < source.length && source[end] != '\n' && source[end] != '\r') end++
            lines.add(SourceLine(source.substring(start, end), start, number))
            number++
            if (end >= source.length) break
            start = if (source[end] == '\r' && end + 1 < source.length && source[end + 1] == '\n') {
                end + 2
            } else {
                end + 1
            }
        }
        return lines
    }
}

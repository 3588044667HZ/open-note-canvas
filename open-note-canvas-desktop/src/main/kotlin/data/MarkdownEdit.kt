package data

import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException

/** Maximum UTF-8 byte size of a Markdown document that may be edited online (4 MB). */
const val MAX_MD_EDIT_BYTES: Long = 4L * 1024L * 1024L

const val MD_EDIT_TOO_LARGE_MESSAGE =
    "文件过大，暂不支持在线编辑，请下载后修改 (File is too large to edit online; please download it instead)"
const val MD_EDIT_EMPTY_MESSAGE =
    "文档不能为空，至少输入一个字符 (Document cannot be empty)"
const val MD_EDIT_CONFLICT_MESSAGE =
    "文件已在其他设备修改，未覆盖服务器内容。请重新加载最新内容（将放弃本地修改） (File was modified on another device; reload the latest version to continue)"
const val MD_EDIT_FOLDER_GONE_MESSAGE =
    "文件或其所在文件夹已不存在，请关闭后重新打开 (The file or its folder no longer exists; please close and reopen it from the library)"

const val MD_TABLE_TEMPLATE =
    "| Column 1 | Column 2 |\n| --- | --- |\n|  |  |\n|  |  |"
const val MD_LINK_DEFAULT_TEXT = "链接文字"
const val MD_LINK_DEFAULT_URL = "https://"

enum class MdToolbarAction(val label: String) {
    HEADING("Heading"),
    BOLD("Bold"),
    ITALIC("Italic"),
    INLINE_CODE("Code"),
    CODE_BLOCK("Code block"),
    QUOTE("Quote"),
    BULLET_LIST("Bullet"),
    NUMBERED_LIST("Numbered"),
    TASK_LIST("Task"),
    LINK("Link"),
    TABLE("Table"),
    DIVIDER("Divider"),
}

data class MdEditResult(
    val text: String,
    val selectionStart: Int,
    val selectionEnd: Int,
)

data class MdStats(val chars: Int, val words: Int, val lines: Int)

data class MdFileNameResult(val normalizedName: String?, val error: String?)

data class MdLineSpan(val start: Int, val end: Int)

data class MdLineEdit(val body: String, val oldMarkerLen: Int, val newMarkerLen: Int)

// ------------------------------------------------------------------ filename

/**
 * Validates and normalizes a new Markdown file name:
 * - plain name rules (non-empty, no `/` `\` or control chars, <= 255)
 * - a missing extension gets `.md` appended; trailing-dot names get `md` appended
 * - existing extensions other than `.md` / `.markdown` are rejected
 */
fun normalizeMarkdownFileName(raw: String): MdFileNameResult {
    val t = raw.trim()
    if (t.isEmpty()) return MdFileNameResult(null, "Name cannot be empty")
    if (t == "." || t == "..") return MdFileNameResult(null, "Invalid name")
    if (t.any { it == '/' || it == '\\' || it.code < 32 || it.code == 127 }) {
        return MdFileNameResult(null, "Name cannot contain / \\ or control characters")
    }
    if (t.length > 255) return MdFileNameResult(null, "Name is too long (max 255 characters)")
    val lastDot = t.lastIndexOf('.')
    val normalized: String
    if (lastDot <= 0) {
        if (t.startsWith(".") && t.lowercase() in setOf(".md", ".markdown")) {
            return MdFileNameResult(null, "Name cannot be empty")
        }
        normalized = "$t.md"
    } else {
        val ext = t.substring(lastDot + 1).lowercase()
        normalized = when {
            ext.isEmpty() -> t + "md"
            ext == "md" || ext == "markdown" -> t
            else -> return MdFileNameResult(
                null,
                "仅支持 .md/.markdown 文件 (only .md / .markdown files are supported)",
            )
        }
    }
    val baseDot = normalized.lastIndexOf('.')
    val base = if (baseDot > 0) normalized.substring(0, baseDot) else normalized
    if (base.isBlank() || base == "." || base == "..") return MdFileNameResult(null, "Name cannot be empty")
    if (normalized.length > 255) return MdFileNameResult(null, "Name is too long (max 255 characters)")
    return MdFileNameResult(normalized, null)
}

/** Template used for newly created Markdown files: `# <name without extension>\n\n`. */
fun markdownTemplate(fileName: String): String {
    val trimmed = fileName.trim()
    val lastDot = trimmed.lastIndexOf('.')
    val base = if (lastDot > 0) trimmed.substring(0, lastDot) else trimmed
    val title = base.trim().ifBlank { "Untitled" }
    return "# $title\n\n"
}

// ------------------------------------------------------------- dirty / limits

fun isMarkdownDirty(text: String, baseline: String): Boolean = text != baseline

fun encodeMarkdownText(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)

/** UTF-8 (BOM stripped) -> GB18030 -> tolerant UTF-8 fallback, same as preview decoding. */
fun decodeMarkdownBytes(bytes: ByteArray): String = decodeTextBytes(bytes)

fun isMarkdownWithinEditLimit(byteSize: Long): Boolean = byteSize in 0..MAX_MD_EDIT_BYTES

/** Returns a user-facing reason when [text] cannot be saved, or null when it is valid. */
fun markdownSaveBlockReason(text: String): String? {
    if (text.isEmpty()) return MD_EDIT_EMPTY_MESSAGE
    val bytes = encodeMarkdownText(text)
    if (bytes.isEmpty()) return MD_EDIT_EMPTY_MESSAGE
    if (bytes.size.toLong() > MAX_MD_EDIT_BYTES) return MD_EDIT_TOO_LARGE_MESSAGE
    return null
}

/** A 409 from replace init/complete means the server file changed (stale rev) or another conflict. */
fun isMarkdownConflictError(e: Throwable): Boolean =
    e is ApiException && (e.code == ApiCode.CONFLICT || e.httpStatus == 409)

fun markdownStats(text: String): MdStats {
    var words = 0
    var inWord = false
    for (ch in text) {
        if (ch.isWhitespace()) {
            inWord = false
        } else if (!inWord) {
            words++
            inWord = true
        }
    }
    val lines = if (text.isEmpty()) 0 else text.count { it == '\n' } + 1
    return MdStats(chars = text.length, words = words, lines = lines)
}

// ----------------------------------------------------------- toolbar actions

fun applyMdToolbarAction(
    text: String,
    selectionStart: Int,
    selectionEnd: Int,
    action: MdToolbarAction,
): MdEditResult {
    val len = text.length
    var start = selectionStart.coerceIn(0, len)
    var end = selectionEnd.coerceIn(0, len)
    if (start > end) {
        val t = start
        start = end
        end = t
    }
    return when (action) {
        MdToolbarAction.BOLD -> applyBold(text, start, end)
        MdToolbarAction.ITALIC -> applyItalic(text, start, end)
        MdToolbarAction.INLINE_CODE -> applyInlineCode(text, start, end)
        MdToolbarAction.LINK -> applyLink(text, start, end)
        MdToolbarAction.CODE_BLOCK -> applyCodeBlock(text, start, end)
        MdToolbarAction.TABLE -> applyBlockInsert(text, start, end, MD_TABLE_TEMPLATE)
        MdToolbarAction.DIVIDER -> applyBlockInsert(text, start, end, "---")
        MdToolbarAction.HEADING -> applyHeading(text, start, end)
        MdToolbarAction.QUOTE -> applyQuote(text, start, end)
        MdToolbarAction.BULLET_LIST -> applyList(text, start, end, MdListKind.BULLET)
        MdToolbarAction.NUMBERED_LIST -> applyList(text, start, end, MdListKind.NUMBERED)
        MdToolbarAction.TASK_LIST -> applyList(text, start, end, MdListKind.TASK)
    }
}

// ------------------------------------------------------------- line helpers

fun mdLineSpans(text: String): List<MdLineSpan> {
    val out = ArrayList<MdLineSpan>()
    var start = 0
    for (i in text.indices) {
        if (text[i] == '\n') {
            out.add(MdLineSpan(start, i))
            start = i + 1
        }
    }
    out.add(MdLineSpan(start, text.length))
    return out
}

private fun lineIndexAt(spans: List<MdLineSpan>, pos: Int): Int {
    var idx = 0
    for (i in spans.indices) {
        if (spans[i].start <= pos) idx = i
    }
    return idx
}

private fun selectedLineRange(text: String, start: Int, end: Int, spans: List<MdLineSpan>): Pair<Int, Int> {
    val first = lineIndexAt(spans, start)
    val effEnd = if (end > start) end - 1 else end
    val last = lineIndexAt(spans, effEnd.coerceIn(0, text.length))
    return first to last
}

private fun splitIndent(line: String): Pair<String, String> {
    var i = 0
    while (i < line.length && (line[i] == ' ' || line[i] == '\t')) i++
    return line.substring(0, i) to line.substring(i)
}

private fun applyLineEdits(
    text: String,
    spans: List<MdLineSpan>,
    edits: Map<Int, MdLineEdit>,
    selStart: Int,
    selEnd: Int,
): MdEditResult {
    val oldPrefix = IntArray(spans.size)
    val newPrefix = IntArray(spans.size)
    val bodies = ArrayList<String>(spans.size)
    for (i in spans.indices) {
        val e = edits[i]
        if (e == null) {
            bodies.add(text.substring(spans[i].start, spans[i].end))
        } else {
            oldPrefix[i] = e.oldMarkerLen
            newPrefix[i] = e.newMarkerLen
            bodies.add(e.body)
        }
    }
    val newStarts = IntArray(spans.size)
    val sb = StringBuilder()
    for (i in spans.indices) {
        newStarts[i] = sb.length
        sb.append(bodies[i])
        if (i < spans.size - 1) sb.append('\n')
    }
    val newText = sb.toString()
    fun mapPos(raw: Int): Int {
        val q = raw.coerceIn(0, text.length)
        var idx = 0
        for (i in spans.indices) {
            if (spans[i].start <= q && q <= spans[i].end) idx = i
        }
        val sp = spans[idx]
        val offset = (q - sp.start - oldPrefix[idx]).coerceAtLeast(0)
        return (newStarts[idx] + newPrefix[idx] + offset).coerceIn(0, newText.length)
    }
    return MdEditResult(newText, mapPos(selStart), mapPos(selEnd))
}

// --------------------------------------------------------------- inline ops

private fun applyBold(text: String, start: Int, end: Int): MdEditResult {
    if (start == end) {
        val insert = "****"
        val nt = text.substring(0, start) + insert + text.substring(start)
        return MdEditResult(nt, start + 2, start + 2)
    }
    val sel = text.substring(start, end)
    if (sel.length >= 4 && sel.startsWith("**") && sel.endsWith("**")) {
        val inner = sel.substring(2, sel.length - 2)
        val nt = text.substring(0, start) + inner + text.substring(end)
        return MdEditResult(nt, start, start + inner.length)
    }
    if (start >= 2 && end + 2 <= text.length &&
        text.substring(start - 2, start) == "**" && text.substring(end, end + 2) == "**"
    ) {
        val nt = text.substring(0, start - 2) + sel + text.substring(end + 2)
        return MdEditResult(nt, start - 2, end - 2)
    }
    val nt = text.substring(0, start) + "**" + sel + "**" + text.substring(end)
    return MdEditResult(nt, start + 2, end + 2)
}

private fun applyItalic(text: String, start: Int, end: Int): MdEditResult {
    if (start == end) {
        val nt = text.substring(0, start) + "**" + text.substring(start)
        return MdEditResult(nt, start + 1, start + 1)
    }
    val sel = text.substring(start, end)
    if (sel.length >= 2 && sel.startsWith("*") && sel.endsWith("*") &&
        !sel.startsWith("**") && !sel.endsWith("**")
    ) {
        val inner = sel.substring(1, sel.length - 1)
        val nt = text.substring(0, start) + inner + text.substring(end)
        return MdEditResult(nt, start, start + inner.length)
    }
    val singleBefore = start >= 1 && text[start - 1] == '*' && (start < 2 || text[start - 2] != '*')
    val singleAfter = end + 1 <= text.length && text[end] == '*' && (end + 1 >= text.length || text[end + 1] != '*')
    if (singleBefore && singleAfter) {
        val nt = text.substring(0, start - 1) + sel + text.substring(end + 1)
        return MdEditResult(nt, start - 1, end - 1)
    }
    val nt = text.substring(0, start) + "*" + sel + "*" + text.substring(end)
    return MdEditResult(nt, start + 1, end + 1)
}

private fun applyInlineCode(text: String, start: Int, end: Int): MdEditResult {
    if (start == end) {
        val nt = text.substring(0, start) + "``" + text.substring(start)
        return MdEditResult(nt, start + 1, start + 1)
    }
    val sel = text.substring(start, end)
    if (sel.length >= 2 && sel.startsWith("`") && sel.endsWith("`") &&
        !(sel.length >= 4 && sel.startsWith("``") && sel.endsWith("``"))
    ) {
        val inner = sel.substring(1, sel.length - 1)
        val nt = text.substring(0, start) + inner + text.substring(end)
        return MdEditResult(nt, start, start + inner.length)
    }
    val singleBefore = start >= 1 && text[start - 1] == '`' && (start < 2 || text[start - 2] != '`')
    val singleAfter = end + 1 <= text.length && text[end] == '`' && (end + 1 >= text.length || text[end + 1] != '`')
    if (singleBefore && singleAfter) {
        val nt = text.substring(0, start - 1) + sel + text.substring(end + 1)
        return MdEditResult(nt, start - 1, end - 1)
    }
    val nt = text.substring(0, start) + "`" + sel + "`" + text.substring(end)
    return MdEditResult(nt, start + 1, end + 1)
}

private fun applyLink(text: String, start: Int, end: Int): MdEditResult {
    if (start == end) {
        val insert = "[$MD_LINK_DEFAULT_TEXT]($MD_LINK_DEFAULT_URL)"
        val nt = text.substring(0, start) + insert + text.substring(start)
        return MdEditResult(nt, start + 1, start + 1 + MD_LINK_DEFAULT_TEXT.length)
    }
    val sel = text.substring(start, end)
    val insert = "[$sel]($MD_LINK_DEFAULT_URL)"
    val nt = text.substring(0, start) + insert + text.substring(end)
    return MdEditResult(nt, start + 1, start + 1 + sel.length)
}

// ---------------------------------------------------------------- block ops

private fun applyCodeBlock(text: String, start: Int, end: Int): MdEditResult {
    val spans = mdLineSpans(text)
    if (start == end) {
        val idx = lineIndexAt(spans, start)
        val sp = spans[idx]
        val before = text.substring(sp.start, start)
        val after = text.substring(start, sp.end)
        val prefix = if (before.isNotBlank()) "\n" else ""
        val suffix = if (after.isNotBlank()) "\n" else ""
        val insert = prefix + "```\n\n```" + suffix
        val nt = text.substring(0, start) + insert + text.substring(start)
        val cursor = start + prefix.length + 4
        return MdEditResult(nt, cursor, cursor)
    }
    val (first, last) = selectedLineRange(text, start, end, spans)
    val ls = spans[first].start
    val le = spans[last].end
    val region = text.substring(ls, le)
    val lines = region.split('\n')
    if (lines.size >= 2 && lines.first().trim().startsWith("```") && lines.last().trim() == "```") {
        val inner = lines.subList(1, lines.size - 1).joinToString("\n")
        val nt = text.substring(0, ls) + inner + text.substring(le)
        return MdEditResult(nt, ls, ls + inner.length)
    }
    val wrapped = "```\n" + region + "\n```"
    val nt = text.substring(0, ls) + wrapped + text.substring(le)
    return MdEditResult(nt, ls + 4, ls + 4 + region.length)
}

private fun applyBlockInsert(text: String, start: Int, end: Int, block: String): MdEditResult {
    val spans = mdLineSpans(text)
    val pos = if (start == end) {
        start
    } else {
        val (_, last) = selectedLineRange(text, start, end, spans)
        spans[last].end
    }
    val idx = lineIndexAt(spans, pos)
    val sp = spans[idx]
    val before = text.substring(sp.start, pos)
    val after = text.substring(pos, sp.end)
    val insert = (if (before.isNotBlank()) "\n" else "") + block + (if (after.isNotBlank()) "\n" else "")
    val nt = text.substring(0, pos) + insert + text.substring(pos)
    val cursor = pos + insert.length
    return MdEditResult(nt, cursor, cursor)
}

// -------------------------------------------------------------- prefix ops

private val headingPrefixRe = Regex("^(#{1,6})[ \\t]+")
private val quotePrefixRe = Regex("^> ?")
private val taskPrefixRe = Regex("^[-*+] \\[[ xX]\\] ")
private val bulletPrefixRe = Regex("^[-*+] ")
private val numberedPrefixRe = Regex("^\\d+[.)] ")

private fun headingLevel(rest: String): Int = headingPrefixRe.find(rest)?.groupValues?.get(1)?.length ?: 0

private fun headingPrefixLen(rest: String): Int = headingPrefixRe.find(rest)?.value?.length ?: 0

private fun listMarkerLen(rest: String): Int =
    taskPrefixRe.find(rest)?.value?.length
        ?: bulletPrefixRe.find(rest)?.value?.length
        ?: numberedPrefixRe.find(rest)?.value?.length
        ?: 0

private fun targetLineIndices(text: String, spans: List<MdLineSpan>, first: Int, last: Int): List<Int> {
    val all = (first..last).toList()
    val nonBlank = all.filter { text.substring(spans[it].start, spans[it].end).isNotBlank() }
    return if (nonBlank.isNotEmpty()) nonBlank else all
}

private fun applyHeading(text: String, start: Int, end: Int): MdEditResult {
    val spans = mdLineSpans(text)
    val (first, last) = selectedLineRange(text, start, end, spans)
    val targets = targetLineIndices(text, spans, first, last)
    val firstLevel = headingLevel(splitIndent(text.substring(spans[targets.first()].start, spans[targets.first()].end)).second)
    val nextLevel = when {
        firstLevel == 0 -> 1
        firstLevel == 1 -> 2
        firstLevel == 2 -> 3
        else -> 0
    }
    val edits = HashMap<Int, MdLineEdit>()
    for (i in targets) {
        val line = text.substring(spans[i].start, spans[i].end)
        val (indent, rest) = splitIndent(line)
        val oldLen = headingPrefixLen(rest)
        val content = rest.substring(oldLen)
        val newPrefix = if (nextLevel > 0) "#".repeat(nextLevel) + " " else ""
        edits[i] = MdLineEdit(indent + newPrefix + content, indent.length + oldLen, indent.length + newPrefix.length)
    }
    return applyLineEdits(text, spans, edits, start, end)
}

private fun applyQuote(text: String, start: Int, end: Int): MdEditResult {
    val spans = mdLineSpans(text)
    val (first, last) = selectedLineRange(text, start, end, spans)
    val targets = targetLineIndices(text, spans, first, last)
    val parts = targets.associateWith { i ->
        splitIndent(text.substring(spans[i].start, spans[i].end))
    }
    val allQuoted = targets.all { i -> quotePrefixRe.containsMatchIn(parts.getValue(i).second) }
    val edits = HashMap<Int, MdLineEdit>()
    for (i in targets) {
        val (indent, rest) = parts.getValue(i)
        val m = quotePrefixRe.find(rest)
        if (allQuoted) {
            val oldLen = m?.value?.length ?: 0
            edits[i] = MdLineEdit(indent + rest.substring(oldLen), indent.length + oldLen, indent.length)
        } else if (m == null) {
            edits[i] = MdLineEdit(indent + "> " + rest, indent.length, indent.length + 2)
        }
    }
    return applyLineEdits(text, spans, edits, start, end)
}

private enum class MdListKind { BULLET, NUMBERED, TASK }

private fun applyList(text: String, start: Int, end: Int, kind: MdListKind): MdEditResult {
    val spans = mdLineSpans(text)
    val (first, last) = selectedLineRange(text, start, end, spans)
    val targets = targetLineIndices(text, spans, first, last)
    val parts = targets.associateWith { i ->
        splitIndent(text.substring(spans[i].start, spans[i].end))
    }
    val isKind: (String) -> Boolean = when (kind) {
        MdListKind.BULLET -> { rest ->
            bulletPrefixRe.containsMatchIn(rest) && !taskPrefixRe.containsMatchIn(rest)
        }
        MdListKind.NUMBERED -> { rest -> numberedPrefixRe.containsMatchIn(rest) }
        MdListKind.TASK -> { rest -> taskPrefixRe.containsMatchIn(rest) }
    }
    val allSame = targets.all { i -> isKind(parts.getValue(i).second) }
    val edits = HashMap<Int, MdLineEdit>()
    var counter = 1
    for (i in targets) {
        val (indent, rest) = parts.getValue(i)
        if (allSame) {
            val oldLen = listMarkerLen(rest)
            edits[i] = MdLineEdit(indent + rest.substring(oldLen), indent.length + oldLen, indent.length)
        } else if (kind == MdListKind.TASK && isKind(rest)) {
            // Mixed selection keeps already-task lines untouched.
            continue
        } else {
            val oldLen = listMarkerLen(rest)
            val content = rest.substring(oldLen)
            val marker = when (kind) {
                MdListKind.BULLET -> "- "
                MdListKind.TASK -> "- [ ] "
                MdListKind.NUMBERED -> "${counter}. "
            }
            if (kind == MdListKind.NUMBERED) counter++
            edits[i] = MdLineEdit(indent + marker + content, indent.length + oldLen, indent.length + marker.length)
        }
    }
    return applyLineEdits(text, spans, edits, start, end)
}

package com.opennote.canvas.library

import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.LibraryFile
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Maximum editable Markdown file size (bytes). Larger files open read-only / download only. */
const val MAX_MD_EDIT_BYTES: Int = 4 * 1024 * 1024

/** Editor mode: plain source editing or live rendered preview of the current draft. */
enum class MarkdownEditorMode { EDIT, PREVIEW }

/** Formatting toolbar actions (shared semantics with the contract). */
enum class MarkdownTool(val label: String) {
    HEADING("Heading"),
    BOLD("Bold"),
    ITALIC("Italic"),
    INLINE_CODE("Code"),
    CODE_BLOCK("Code block"),
    QUOTE("Quote"),
    BULLET("Bullet"),
    NUMBERED("Numbered"),
    TASK("Task"),
    LINK("Link"),
    TABLE("Table"),
    DIVIDER("Divider"),
}

/** Result of a toolbar transform: the new document text plus the new selection/cursor range. */
data class MarkdownEditResult(
    val text: String,
    val selectionStart: Int,
    val selectionEnd: Int,
)

sealed interface MarkdownFileNameResult {
    data class Valid(val name: String) : MarkdownFileNameResult
    data class Invalid(val message: String) : MarkdownFileNameResult
}

/**
 * Pure logic for the Cloud Library Markdown editor: toolbar transforms (selection / empty
 * selection / multi-line + cursor placement), file name normalization, dirty tracking, size
 * limits, UTF-8/GB18030 decoding + UTF-8 encoding, create template and save merge helpers.
 */
object MarkdownEdit {
    const val MAX_EDIT_BYTES: Int = MAX_MD_EDIT_BYTES

    const val EMPTY_CONTENT_MESSAGE = "文档不能为空，至少输入一个字符"
    const val TOO_LARGE_MESSAGE = "文件过大，暂不支持在线编辑，请下载后修改"
    const val CONFLICT_MESSAGE = "文件已在其他设备修改"
    const val EXTENSION_MESSAGE = "仅支持 .md/.markdown"
    const val INVALID_NAME_MESSAGE = "文件名不能为空"
    const val FORBIDDEN_CHARS_MESSAGE = "文件名不能包含 / \\ 或控制字符"
    const val NAME_TOO_LONG_MESSAGE = "文件名过长"
    const val MAX_FILE_NAME_LENGTH = 255

    const val LINK_URL = "https://"
    const val LINK_PLACEHOLDER = "链接文字"
    const val TABLE_HEADER_FIRST_CELL = "Column 1"
    const val TABLE_TEMPLATE =
        "| Column 1 | Column 2 | Column 3 |\n" +
            "| --- | --- | --- |\n" +
            "| Cell 1 | Cell 2 | Cell 3 |\n" +
            "| Cell 4 | Cell 5 | Cell 6 |"

    private const val FENCE = "```"

    // ---------------------------------------------------------------- toolbar

    /** Applies [tool] to [text] with the given selection (order-independent offsets). */
    fun apply(tool: MarkdownTool, text: String, selectionStart: Int, selectionEnd: Int): MarkdownEditResult {
        val s = selectionStart.coerceIn(0, text.length)
        val e = selectionEnd.coerceIn(0, text.length)
        val start = minOf(s, e)
        val end = maxOf(s, e)
        return when (tool) {
            MarkdownTool.HEADING -> applyHeading(text, start, end)
            MarkdownTool.BOLD -> toggleInlineWrap(text, start, end, "**", allowDoubleMarker = true)
            MarkdownTool.ITALIC -> toggleInlineWrap(text, start, end, "*", allowDoubleMarker = false)
            MarkdownTool.INLINE_CODE -> toggleInlineWrap(text, start, end, "`", allowDoubleMarker = false)
            MarkdownTool.CODE_BLOCK -> toggleCodeBlock(text, start, end)
            MarkdownTool.QUOTE -> toggleLinePrefix(text, start, end, LinePrefixKind.QUOTE)
            MarkdownTool.BULLET -> toggleLinePrefix(text, start, end, LinePrefixKind.BULLET)
            MarkdownTool.NUMBERED -> toggleLinePrefix(text, start, end, LinePrefixKind.NUMBERED)
            MarkdownTool.TASK -> toggleLinePrefix(text, start, end, LinePrefixKind.TASK)
            MarkdownTool.LINK -> applyLink(text, start, end)
            MarkdownTool.TABLE -> insertTable(text, start, end)
            MarkdownTool.DIVIDER -> insertDivider(text, start, end)
        }
    }

    private fun toggleInlineWrap(
        text: String,
        start: Int,
        end: Int,
        marker: String,
        allowDoubleMarker: Boolean,
    ): MarkdownEditResult {
        val selected = text.substring(start, end)
        if (start < end && selected.startsWith(marker) && selected.endsWith(marker) &&
            selected.length >= marker.length * 2 &&
            (allowDoubleMarker || !selected.startsWith(marker + marker)) &&
            (allowDoubleMarker || !selected.endsWith(marker + marker))
        ) {
            val inner = selected.substring(marker.length, selected.length - marker.length)
            val newText = text.substring(0, start) + inner + text.substring(end)
            return MarkdownEditResult(newText, start, start + inner.length)
        }
        val before = text.substring(0, start)
        val after = text.substring(end)
        if (start < end && isWrappedBefore(before, marker, allowDoubleMarker) && isWrappedAfter(after, marker, allowDoubleMarker)) {
            val newText = text.removeRange(end, end + marker.length).removeRange(start - marker.length, start)
            val newStart = start - marker.length
            return MarkdownEditResult(newText, newStart, end - marker.length)
        }
        val newText = text.substring(0, start) + marker + selected + marker + text.substring(end)
        val newStart = start + marker.length
        return MarkdownEditResult(newText, newStart, end + marker.length)
    }

    private fun isWrappedBefore(before: String, marker: String, allowDoubleMarker: Boolean): Boolean {
        if (!before.endsWith(marker)) return false
        if (allowDoubleMarker) return true
        // Single '*' / '`' must not be part of a double marker (e.g. bold ** or `` code ``).
        return before.length == marker.length || before[before.length - marker.length - 1] != marker[0]
    }

    private fun isWrappedAfter(after: String, marker: String, allowDoubleMarker: Boolean): Boolean {
        if (!after.startsWith(marker)) return false
        if (allowDoubleMarker) return true
        return after.length == marker.length || after[marker.length] != marker[0]
    }

    private val HEADING_PREFIX_RE = Regex("^(#{1,6})\\s+")
    private val NUMBERED_PREFIX_RE = Regex("^\\d+\\.\\s")
    private val FENCED_BLOCK_RE = Regex("^```[^\\n]*\\n([\\s\\S]*?)\\n?```$")

    private fun headingLevel(line: String): Int =
        HEADING_PREFIX_RE.find(line)?.groupValues?.get(1)?.length ?: 0

    private fun stripHeading(line: String): String {
        val match = HEADING_PREFIX_RE.find(line) ?: return line
        return line.substring(match.range.last + 1)
    }

    /** Cycles heading level for the selected lines: none -> # -> ## -> ### -> none. */
    private fun applyHeading(text: String, start: Int, end: Int): MarkdownEditResult {
        return applyLineEdits(text, start, end) { oldLines ->
            val current = headingLevel(oldLines.firstOrNull().orEmpty())
            val target = when {
                current == 0 -> 1
                current == 1 -> 2
                current == 2 -> 3
                current == 3 -> 0
                else -> 1
            }
            oldLines.map { line ->
                val content = stripHeading(line)
                if (target == 0) content else "#".repeat(target) + " " + content
            }
        }
    }

    private enum class LinePrefixKind { QUOTE, BULLET, NUMBERED, TASK }

    private fun toggleLinePrefix(text: String, start: Int, end: Int, kind: LinePrefixKind): MarkdownEditResult {
        return applyLineEdits(text, start, end) { oldLines ->
            when (kind) {
                LinePrefixKind.QUOTE -> {
                    val allQuoted = oldLines.all { it.startsWith("> ") || it == ">" }
                    if (allQuoted) {
                        oldLines.map { line ->
                            when {
                                line.startsWith("> ") -> line.substring(2)
                                line == ">" -> ""
                                else -> line
                            }
                        }
                    } else {
                        oldLines.map { line ->
                            if (line.startsWith("> ") || line == ">") line else "> $line"
                        }
                    }
                }
                LinePrefixKind.BULLET -> {
                    val allBullets = oldLines.all { isBulletLine(it) }
                    if (allBullets) {
                        oldLines.map { it.removePrefix("- ") }
                    } else {
                        oldLines.map { line -> if (line.startsWith("- ")) line else "- $line" }
                    }
                }
                LinePrefixKind.TASK -> {
                    val allTasks = oldLines.all { it.startsWith("- [ ] ") }
                    if (allTasks) {
                        oldLines.map { it.removePrefix("- [ ] ") }
                    } else {
                        oldLines.map { line ->
                            when {
                                line.startsWith("- [ ] ") -> line
                                line.startsWith("- ") -> "- [ ] " + line.substring(2)
                                else -> "- [ ] $line"
                            }
                        }
                    }
                }
                LinePrefixKind.NUMBERED -> {
                    val allNumbered = oldLines.all { NUMBERED_PREFIX_RE.containsMatchIn(it) }
                    if (allNumbered) {
                        oldLines.map { it.replaceFirst(NUMBERED_PREFIX_RE, "") }
                    } else {
                        oldLines.mapIndexed { idx, line ->
                            "${idx + 1}. " + line.replaceFirst(NUMBERED_PREFIX_RE, "")
                        }
                    }
                }
            }
        }
    }

    private fun isBulletLine(line: String): Boolean =
        line.startsWith("- ") && !line.startsWith("- [ ] ")

    private data class LineInfo(val start: Int, val end: Int)

    /** Lines touched by [start, end); an empty selection targets the line containing [start]. */
    private fun selectedLines(text: String, start: Int, end: Int): List<LineInfo> {
        val effectiveEnd = if (end > start && text[end - 1] == '\n') end - 1 else end
        val firstStart = lineStartOf(text, start)
        val lastStart = lineStartOf(text, effectiveEnd)
        val out = ArrayList<LineInfo>()
        var lineStart = firstStart
        while (true) {
            val lineEnd = lineEndOf(text, lineStart)
            out.add(LineInfo(lineStart, lineEnd))
            if (lineStart >= lastStart || lineEnd >= text.length) break
            lineStart = lineEnd + 1
        }
        return out
    }

    private fun lineStartOf(text: String, index: Int): Int {
        if (index <= 0) return 0
        val nl = text.lastIndexOf('\n', index - 1)
        return if (nl < 0) 0 else nl + 1
    }

    private fun lineEndOf(text: String, index: Int): Int {
        val nl = text.indexOf('\n', index)
        return if (nl < 0) text.length else nl
    }

    /**
     * Replaces the selected lines using [transform] and maps the original selection/cursor onto the
     * edited text: prefix insertions move the caret after the inserted prefix, removals keep the
     * caret on the same content (clamped to the line start for empty selections).
     */
    private fun applyLineEdits(
        text: String,
        start: Int,
        end: Int,
        transform: (List<String>) -> List<String>,
    ): MarkdownEditResult {
        val lines = selectedLines(text, start, end)
        val oldTexts = lines.map { text.substring(it.start, it.end) }
        val newTexts = transform(oldTexts)
        if (newTexts.size != oldTexts.size) return MarkdownEditResult(text, start, end)
        val deltas = IntArray(lines.size) { idx -> newTexts[idx].length - oldTexts[idx].length }
        val sb = StringBuilder(text)
        for (idx in lines.indices.reversed()) {
            sb.replace(lines[idx].start, lines[idx].end, newTexts[idx])
        }
        val newText = sb.toString()
        if (start == end) {
            val lineStart = lines.first().start
            val lineEnd = lineStart + newTexts.first().length
            val cursor = if (start == lineStart) {
                (lineStart + leadingPrefixLength(newTexts.first())).coerceIn(lineStart, lineEnd)
            } else {
                (start + deltas.first()).coerceIn(lineStart, lineEnd)
            }
            return MarkdownEditResult(newText, cursor, cursor)
        }
        val newStart = (start + deltas.first()).coerceIn(lines.first().start, newText.length)
        val newEnd = (end + deltas.sum()).coerceIn(newStart, newText.length)
        return MarkdownEditResult(newText, newStart, newEnd)
    }

    private val LINE_PREFIX_ANY_RE = Regex("^(?:- \\[ \\] |- |#{1,6}\\s+|>\\s?|\\d+\\.\\s)")

    private fun leadingPrefixLength(line: String): Int =
        LINE_PREFIX_ANY_RE.find(line)?.value?.length ?: 0

    private fun toggleCodeBlock(text: String, start: Int, end: Int): MarkdownEditResult {
        val selected = text.substring(start, end)
        if (start < end) {
            val fenced = FENCED_BLOCK_RE.matchEntire(selected)
            if (fenced != null) {
                val inner = fenced.groupValues[1]
                val newText = text.substring(0, start) + inner + text.substring(end)
                return MarkdownEditResult(newText, start, start + inner.length)
            }
            val block = "$FENCE\n$selected\n$FENCE"
            return insertBlock(text, start, end, block, innerOffset = FENCE.length + 1, innerLength = selected.length)
        }
        val block = "$FENCE\n\n$FENCE"
        return insertBlock(text, start, end, block, innerOffset = FENCE.length + 1, innerLength = 0)
    }

    private fun applyLink(text: String, start: Int, end: Int): MarkdownEditResult {
        if (start == end) {
            val inserted = "[$LINK_PLACEHOLDER]($LINK_URL)"
            val newText = text.substring(0, start) + inserted + text.substring(end)
            return MarkdownEditResult(
                newText,
                start + 1,
                start + 1 + LINK_PLACEHOLDER.length,
            )
        }
        val selected = text.substring(start, end)
        val inserted = "[$selected]($LINK_URL)"
        val newText = text.substring(0, start) + inserted + text.substring(end)
        val urlStart = start + selected.length + 3
        return MarkdownEditResult(newText, urlStart, urlStart + LINK_URL.length)
    }

    private fun insertTable(text: String, start: Int, end: Int): MarkdownEditResult {
        val innerOffset = 2 // "| "
        return insertBlock(
            text,
            start,
            end,
            TABLE_TEMPLATE,
            innerOffset = innerOffset,
            innerLength = TABLE_HEADER_FIRST_CELL.length,
        )
    }

    private fun insertDivider(text: String, start: Int, end: Int): MarkdownEditResult {
        return insertBlock(text, start, end, "---\n", innerOffset = 4, innerLength = 0)
    }

    /**
     * Replaces [start, end) with [block] on its own line(s): inserts a leading newline when [start]
     * is mid-line, and a trailing newline when the block has none and text follows on the same line.
     */
    private fun insertBlock(
        text: String,
        start: Int,
        end: Int,
        block: String,
        innerOffset: Int,
        innerLength: Int,
    ): MarkdownEditResult {
        val prefix = if (start > 0 && text[start - 1] != '\n') "\n" else ""
        val suffix = if (!block.endsWith("\n") && end < text.length && text[end] != '\n') "\n" else ""
        val newText = text.substring(0, start) + prefix + block + suffix + text.substring(end)
        val innerStart = start + prefix.length + innerOffset
        return MarkdownEditResult(newText, innerStart, innerStart + innerLength)
    }

    // --------------------------------------------------------------- file name

    /** Validates a new Markdown file name: auto-appends `.md`, rejects other extensions/illegal chars. */
    fun normalizeFileName(raw: String): MarkdownFileNameResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") {
            return MarkdownFileNameResult.Invalid(INVALID_NAME_MESSAGE)
        }
        for (ch in trimmed) {
            if (ch == '/' || ch == '\\' || ch.code < 32 || ch.code == 127) {
                return MarkdownFileNameResult.Invalid(FORBIDDEN_CHARS_MESSAGE)
            }
        }
        var name = trimmed
        val lastDot = name.lastIndexOf('.')
        when {
            lastDot < 0 -> name = "$name.md"
            lastDot == name.length - 1 -> {
                val stem = name.trimEnd('.')
                if (stem.isEmpty()) return MarkdownFileNameResult.Invalid(INVALID_NAME_MESSAGE)
                name = "$stem.md"
            }
            else -> {
                val ext = name.substring(lastDot + 1)
                val isMd = ext.equals("md", ignoreCase = true) || ext.equals("markdown", ignoreCase = true)
                if (!isMd) return MarkdownFileNameResult.Invalid(EXTENSION_MESSAGE)
                if (name.substring(0, lastDot).isBlank()) {
                    return MarkdownFileNameResult.Invalid(INVALID_NAME_MESSAGE)
                }
            }
        }
        if (name.length > MAX_FILE_NAME_LENGTH) {
            return MarkdownFileNameResult.Invalid(NAME_TOO_LONG_MESSAGE)
        }
        return MarkdownFileNameResult.Valid(name)
    }

    /** Stem of a `.md` / `.markdown` file name (extension removed, original case kept). */
    fun markdownStem(fileName: String): String {
        val trimmed = fileName.trim()
        val lastDot = trimmed.lastIndexOf('.')
        if (lastDot >= 0) {
            val ext = trimmed.substring(lastDot + 1)
            if (ext.equals("md", ignoreCase = true) || ext.equals("markdown", ignoreCase = true)) {
                return trimmed.substring(0, lastDot)
            }
        }
        return trimmed
    }

    /** Initial non-empty create template: `# <name without extension>\n\n`. */
    fun markdownTemplate(fileName: String): String {
        val stem = markdownStem(fileName).trim().ifBlank { "Untitled" }
        return "# $stem\n\n"
    }

    // ----------------------------------------------------------------- dirty

    /** Dirty = current draft differs from the last loaded/saved baseline text. */
    fun isDirty(current: String, baseline: String): Boolean = current != baseline

    // ---------------------------------------------------------- limits/bytes

    fun exceedsEditLimit(byteCount: Long): Boolean = byteCount > MAX_EDIT_BYTES.toLong()

    fun utf8Bytes(text: String): ByteArray = text.encodeToByteArray()

    /** UTF-8 without BOM (the only save encoding). */
    fun encodeUtf8(text: String): ByteArray = text.encodeToByteArray()

    fun isWithinEditLimit(bytes: ByteArray): Boolean = bytes.size <= MAX_EDIT_BYTES

    // --------------------------------------------------------------- decoding

    /** Decodes Markdown bytes: UTF-8 (BOM stripped) -> GB18030 -> lenient UTF-8 fallback. */
    fun decodeBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val data = if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            bytes.copyOfRange(3, bytes.size)
        } else {
            bytes
        }
        decodeStrict(data, Charsets.UTF_8)?.let { return it }
        decodeStrict(data, Charset.forName("GB18030"))?.let { return it }
        return String(data, Charsets.UTF_8)
    }

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? = try {
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    // ----------------------------------------------------------- save helpers

    /** Any HTTP/envelope 409 from replace init/complete means the file changed elsewhere. */
    fun isConflictError(error: ApiException): Boolean =
        error.httpStatus == 409 || error.code == ApiCode.CONFLICT || error.code == 409

    /**
     * Merges the server's replace response into the editor's file snapshot. Keeps folder/name
     * identity even when the response body is missing and bumps rev/sha/size locally as fallback.
     */
    fun mergeSavedFile(
        base: LibraryFile,
        response: LibraryFile,
        byteCount: Int,
        sha256: String? = null,
    ): LibraryFile {
        val fromServer = response.id.isNotBlank() && response.id == base.id
        if (fromServer) {
            return response.copy(
                folderId = base.folderId,
                folderPath = base.folderPath,
                previewKind = response.previewKind.ifBlank { base.previewKind },
                sha256 = response.sha256.ifBlank { sha256?.takeIf { it.isNotBlank() } ?: base.sha256 },
                size = if (response.size > 0L) response.size else byteCount.toLong(),
            )
        }
        return base.copy(
            rev = base.rev + 1,
            sha256 = sha256?.takeIf { it.isNotBlank() } ?: base.sha256,
            size = byteCount.toLong(),
        )
    }
}

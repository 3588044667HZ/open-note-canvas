package com.opennote.canvas.library

import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.LibraryFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class MarkdownEditTest {

    // ------------------------------------------------------------ bold/italic/code

    @Test
    fun boldWrapsSelectionAndKeepsInnerSelection() {
        val r = MarkdownEdit.apply(MarkdownTool.BOLD, "hello world", 0, 5)
        assertEquals("**hello** world", r.text)
        assertEquals(2, r.selectionStart)
        assertEquals(7, r.selectionEnd)
    }

    @Test
    fun boldEmptySelectionInsertsPairAndMovesCursorBetween() {
        val r = MarkdownEdit.apply(MarkdownTool.BOLD, "hello world", 5, 5)
        assertEquals("hello**** world", r.text)
        assertEquals(7, r.selectionStart)
        assertEquals(7, r.selectionEnd)
    }

    @Test
    fun boldTogglesOffWhenSelectionIsWrappedOrIncludesMarkers() {
        val inner = MarkdownEdit.apply(MarkdownTool.BOLD, "**bold**", 2, 6)
        assertEquals("bold", inner.text)
        assertEquals(0, inner.selectionStart)
        assertEquals(4, inner.selectionEnd)

        val whole = MarkdownEdit.apply(MarkdownTool.BOLD, "**bold**", 0, 8)
        assertEquals("bold", whole.text)
        assertEquals(0, whole.selectionStart)
        assertEquals(4, whole.selectionEnd)
    }

    @Test
    fun italicWrapsEmptyAndUnwrapsSingleMarker() {
        val wrapped = MarkdownEdit.apply(MarkdownTool.ITALIC, "hello", 0, 5)
        assertEquals("*hello*", wrapped.text)
        assertEquals(1, wrapped.selectionStart)
        assertEquals(6, wrapped.selectionEnd)

        val empty = MarkdownEdit.apply(MarkdownTool.ITALIC, "hello", 2, 2)
        assertEquals("he**llo", empty.text)
        assertEquals(3, empty.selectionStart)
        assertEquals(3, empty.selectionEnd)

        val unwrapped = MarkdownEdit.apply(MarkdownTool.ITALIC, "*it*", 1, 3)
        assertEquals("it", unwrapped.text)
        assertEquals(0, unwrapped.selectionStart)
        assertEquals(2, unwrapped.selectionEnd)
    }

    @Test
    fun italicDoesNotMistakeBoldMarkersForItalicWrap() {
        val r = MarkdownEdit.apply(MarkdownTool.ITALIC, "**bold**", 2, 6)
        assertEquals("***bold***", r.text)
        assertEquals(3, r.selectionStart)
        assertEquals(7, r.selectionEnd)
    }

    @Test
    fun inlineCodeWrapsAndUnwraps() {
        val wrapped = MarkdownEdit.apply(MarkdownTool.INLINE_CODE, "x = 1", 0, 5)
        assertEquals("`x = 1`", wrapped.text)
        assertEquals(1, wrapped.selectionStart)
        assertEquals(6, wrapped.selectionEnd)

        val empty = MarkdownEdit.apply(MarkdownTool.INLINE_CODE, "", 0, 0)
        assertEquals("``", empty.text)
        assertEquals(1, empty.selectionStart)
        assertEquals(1, empty.selectionEnd)

        val unwrapped = MarkdownEdit.apply(MarkdownTool.INLINE_CODE, "`code`", 1, 5)
        assertEquals("code", unwrapped.text)
        assertEquals(0, unwrapped.selectionStart)
        assertEquals(4, unwrapped.selectionEnd)
    }

    @Test
    fun inlineWrapHandlesMultilineSelectionAndReversedOffsets() {
        val r = MarkdownEdit.apply(MarkdownTool.BOLD, "a\nb", 3, 0)
        assertEquals("**a\nb**", r.text)
        assertEquals(2, r.selectionStart)
        assertEquals(5, r.selectionEnd)
    }

    // ------------------------------------------------------------------ heading

    @Test
    fun headingCyclesEmptyDocumentThroughLevelsAndBack() {
        val h1 = MarkdownEdit.apply(MarkdownTool.HEADING, "", 0, 0)
        assertEquals("# ", h1.text)
        assertEquals(2, h1.selectionStart)
        assertEquals(2, h1.selectionEnd)

        val h2 = MarkdownEdit.apply(MarkdownTool.HEADING, h1.text, h1.selectionStart, h1.selectionEnd)
        assertEquals("## ", h2.text)
        assertEquals(3, h2.selectionStart)

        val h3 = MarkdownEdit.apply(MarkdownTool.HEADING, h2.text, h2.selectionStart, h2.selectionEnd)
        assertEquals("### ", h3.text)
        assertEquals(4, h3.selectionStart)

        val plain = MarkdownEdit.apply(MarkdownTool.HEADING, h3.text, h3.selectionStart, h3.selectionEnd)
        assertEquals("", plain.text)
        assertEquals(0, plain.selectionStart)
    }

    @Test
    fun headingAddsPrefixToCurrentLineAndKeepsCursorOffset() {
        val r = MarkdownEdit.apply(MarkdownTool.HEADING, "title", 3, 3)
        assertEquals("# title", r.text)
        assertEquals(5, r.selectionStart)
        assertEquals(5, r.selectionEnd)
    }

    @Test
    fun headingAppliesToAllSelectedLines() {
        val r = MarkdownEdit.apply(MarkdownTool.HEADING, "a\nb\nc", 0, 5)
        assertEquals("# a\n# b\n# c", r.text)
        assertEquals(2, r.selectionStart)
        assertEquals(11, r.selectionEnd)
    }

    @Test
    fun headingUpgradesExistingHeadingLevel() {
        val r = MarkdownEdit.apply(MarkdownTool.HEADING, "text\n## sub", 0, 0)
        assertEquals("# text\n## sub", r.text)

        val sub = MarkdownEdit.apply(MarkdownTool.HEADING, "## sub", 0, 0)
        assertEquals("### sub", sub.text)
        assertEquals(4, sub.selectionStart)
    }

    // -------------------------------------------------------------- line prefixes

    @Test
    fun quoteTogglesOnSingleLineAndMultiLine() {
        val single = MarkdownEdit.apply(MarkdownTool.QUOTE, "hello", 5, 5)
        assertEquals("> hello", single.text)
        assertEquals(7, single.selectionStart)

        val multi = MarkdownEdit.apply(MarkdownTool.QUOTE, "a\nb", 0, 3)
        assertEquals("> a\n> b", multi.text)
        assertEquals(2, multi.selectionStart)
        assertEquals(7, multi.selectionEnd)

        val off = MarkdownEdit.apply(MarkdownTool.QUOTE, "> a\n> b", 0, 7)
        assertEquals("a\nb", off.text)
        assertEquals(0, off.selectionStart)
        assertEquals(3, off.selectionEnd)
    }

    @Test
    fun bulletListAddsAndRemovesPrefixPerSelectedLine() {
        val on = MarkdownEdit.apply(MarkdownTool.BULLET, "a\nb", 0, 3)
        assertEquals("- a\n- b", on.text)
        assertEquals(2, on.selectionStart)
        assertEquals(7, on.selectionEnd)

        val off = MarkdownEdit.apply(MarkdownTool.BULLET, "- a\n- b", 2, 7)
        assertEquals("a\nb", off.text)
        assertEquals(0, off.selectionStart)
        assertEquals(3, off.selectionEnd)
    }

    @Test
    fun bulletOnEmptyLineInsertsPrefixAndMovesCursorAfterIt() {
        val r = MarkdownEdit.apply(MarkdownTool.BULLET, "", 0, 0)
        assertEquals("- ", r.text)
        assertEquals(2, r.selectionStart)
        assertEquals(2, r.selectionEnd)

        val back = MarkdownEdit.apply(MarkdownTool.BULLET, "- ", 2, 2)
        assertEquals("", back.text)
        assertEquals(0, back.selectionStart)
    }

    @Test
    fun bulletDoesNotDoublePrefixTaskLines() {
        val r = MarkdownEdit.apply(MarkdownTool.BULLET, "- [ ] task", 3, 3)
        assertEquals("- [ ] task", r.text)
    }

    @Test
    fun numberedListNumbersLinesStartingAtOneAndTogglesOff() {
        val on = MarkdownEdit.apply(MarkdownTool.NUMBERED, "a\nb\nc", 0, 5)
        assertEquals("1. a\n2. b\n3. c", on.text)
        assertEquals(3, on.selectionStart)
        assertEquals(14, on.selectionEnd)

        val off = MarkdownEdit.apply(MarkdownTool.NUMBERED, "1. a\n2. b\n3. c", 0, 14)
        assertEquals("a\nb\nc", off.text)
        assertEquals(0, off.selectionStart)
        assertEquals(5, off.selectionEnd)
    }

    @Test
    fun numberedListRenumbersMixedSelection() {
        val r = MarkdownEdit.apply(MarkdownTool.NUMBERED, "1. a\nb", 0, 6)
        assertEquals("1. a\n2. b", r.text)
    }

    @Test
    fun taskListAddsCheckboxAndConvertsBullets() {
        val on = MarkdownEdit.apply(MarkdownTool.TASK, "a\nb", 0, 3)
        assertEquals("- [ ] a\n- [ ] b", on.text)
        assertEquals(6, on.selectionStart)
        assertEquals(15, on.selectionEnd)

        val off = MarkdownEdit.apply(MarkdownTool.TASK, "- [ ] a\n- [ ] b", 6, 15)
        assertEquals("a\nb", off.text)
        assertEquals(0, off.selectionStart)
        assertEquals(3, off.selectionEnd)

        val converted = MarkdownEdit.apply(MarkdownTool.TASK, "- a\n- b", 0, 7)
        assertEquals("- [ ] a\n- [ ] b", converted.text)
    }

    @Test
    fun prefixOperationsIgnoreTrailingLineWhenSelectionEndsAfterNewline() {
        val r = MarkdownEdit.apply(MarkdownTool.BULLET, "- a\n- b", 0, 4)
        assertEquals("a\n- b", r.text)
        assertEquals(0, r.selectionStart)
        assertEquals(2, r.selectionEnd)
    }

    // ------------------------------------------------------- code block/link/etc

    @Test
    fun codeBlockInsertsFenceAndPlacesCursorInside() {
        val r = MarkdownEdit.apply(MarkdownTool.CODE_BLOCK, "", 0, 0)
        assertEquals("```\n\n```", r.text)
        assertEquals(4, r.selectionStart)
        assertEquals(4, r.selectionEnd)
    }

    @Test
    fun codeBlockWrapsSelectionAndUnwrapsFencedSelection() {
        val wrapped = MarkdownEdit.apply(MarkdownTool.CODE_BLOCK, "x\ny", 0, 3)
        assertEquals("```\nx\ny\n```", wrapped.text)
        assertEquals(4, wrapped.selectionStart)
        assertEquals(7, wrapped.selectionEnd)

        val unwrapped = MarkdownEdit.apply(MarkdownTool.CODE_BLOCK, "```\ncode\n```", 0, 12)
        assertEquals("code", unwrapped.text)
        assertEquals(0, unwrapped.selectionStart)
        assertEquals(4, unwrapped.selectionEnd)
    }

    @Test
    fun linkWrapsSelectionWithHttpsPlaceholderAndSelectsUrl() {
        val r = MarkdownEdit.apply(MarkdownTool.LINK, "abc", 0, 3)
        assertEquals("[abc](https://)", r.text)
        assertEquals("[abc](https://)".indexOf("https://"), r.selectionStart)
        assertEquals(r.selectionStart + "https://".length, r.selectionEnd)
    }

    @Test
    fun linkWithEmptySelectionInsertsPlaceholderAndSelectsLabel() {
        val r = MarkdownEdit.apply(MarkdownTool.LINK, "", 0, 0)
        assertEquals("[链接文字](https://)", r.text)
        assertEquals(1, r.selectionStart)
        assertEquals(5, r.selectionEnd)
    }

    @Test
    fun tableInsertsTemplateAndSelectsFirstHeaderCell() {
        val r = MarkdownEdit.apply(MarkdownTool.TABLE, "", 0, 0)
        assertEquals(MarkdownEdit.TABLE_TEMPLATE, r.text)
        assertEquals("Column 1", r.text.substring(r.selectionStart, r.selectionEnd))
        assertTrue(r.text.contains("| --- | --- | --- |"))
        assertEquals(4, r.text.lines().size)
        assertTrue(r.text.lines().all { it.startsWith("|") && it.endsWith("|") })
    }

    @Test
    fun tableAndDividerInsertedMidLineGoOnOwnLines() {
        val table = MarkdownEdit.apply(MarkdownTool.TABLE, "ab", 1, 1)
        assertTrue(table.text.startsWith("a\n" + MarkdownEdit.TABLE_TEMPLATE + "\nb"))
        assertEquals("Column 1", table.text.substring(table.selectionStart, table.selectionEnd))

        val divider = MarkdownEdit.apply(MarkdownTool.DIVIDER, "abc", 3, 3)
        assertEquals("abc\n---\n", divider.text)
        assertEquals(divider.text.length, divider.selectionStart)
    }

    @Test
    fun dividerInsertsOnEmptyDocument() {
        val r = MarkdownEdit.apply(MarkdownTool.DIVIDER, "", 0, 0)
        assertEquals("---\n", r.text)
        assertEquals(4, r.selectionStart)
    }

    // ---------------------------------------------------------------- file names

    @Test
    fun fileNameAppendsMdWhenExtensionMissing() {
        assertEquals(MarkdownFileNameResult.Valid("notes.md"), MarkdownEdit.normalizeFileName("notes"))
        assertEquals(MarkdownFileNameResult.Valid("notes.md"), MarkdownEdit.normalizeFileName("  notes  "))
        assertEquals(MarkdownFileNameResult.Valid("notes.md"), MarkdownEdit.normalizeFileName("notes."))
        assertEquals(
            MarkdownFileNameResult.Invalid(MarkdownEdit.EXTENSION_MESSAGE),
            MarkdownEdit.normalizeFileName("a.b"),
        )
    }

    @Test
    fun fileNameAcceptsMdAndMarkdownExtensionsCaseInsensitive() {
        assertEquals(MarkdownFileNameResult.Valid("notes.md"), MarkdownEdit.normalizeFileName("notes.md"))
        assertEquals(MarkdownFileNameResult.Valid("notes.MD"), MarkdownEdit.normalizeFileName("notes.MD"))
        assertEquals(MarkdownFileNameResult.Valid("notes.markdown"), MarkdownEdit.normalizeFileName("notes.markdown"))
    }

    @Test
    fun fileNameRejectsOtherExtensionsAndIllegalCharacters() {
        assertEquals(
            MarkdownFileNameResult.Invalid(MarkdownEdit.EXTENSION_MESSAGE),
            MarkdownEdit.normalizeFileName("notes.txt"),
        )
        assertEquals(
            MarkdownFileNameResult.Invalid(MarkdownEdit.EXTENSION_MESSAGE),
            MarkdownEdit.normalizeFileName("notes.docx"),
        )
        assertEquals(
            MarkdownFileNameResult.Invalid(MarkdownEdit.FORBIDDEN_CHARS_MESSAGE),
            MarkdownEdit.normalizeFileName("a/b.md"),
        )
        assertEquals(
            MarkdownFileNameResult.Invalid(MarkdownEdit.FORBIDDEN_CHARS_MESSAGE),
            MarkdownEdit.normalizeFileName("a\\b.md"),
        )
        assertEquals(
            MarkdownFileNameResult.Invalid(MarkdownEdit.FORBIDDEN_CHARS_MESSAGE),
            MarkdownEdit.normalizeFileName("a\tb.md"),
        )
        assertEquals(
            MarkdownFileNameResult.Invalid(MarkdownEdit.FORBIDDEN_CHARS_MESSAGE),
            MarkdownEdit.normalizeFileName("a${Char(127)}b.md"),
        )
        assertEquals(
            MarkdownFileNameResult.Invalid(MarkdownEdit.INVALID_NAME_MESSAGE),
            MarkdownEdit.normalizeFileName("   "),
        )
        assertEquals(
            MarkdownFileNameResult.Invalid(MarkdownEdit.INVALID_NAME_MESSAGE),
            MarkdownEdit.normalizeFileName(".."),
        )
        assertEquals(
            MarkdownFileNameResult.Invalid(MarkdownEdit.INVALID_NAME_MESSAGE),
            MarkdownEdit.normalizeFileName(".md"),
        )
    }

    @Test
    fun fileNameLengthLimitIs255() {
        val ok = "a".repeat(252) + ".md"
        assertEquals(MarkdownFileNameResult.Valid(ok), MarkdownEdit.normalizeFileName(ok))
        val tooLong = "a".repeat(253) + ".md"
        assertEquals(
            MarkdownFileNameResult.Invalid(MarkdownEdit.NAME_TOO_LONG_MESSAGE),
            MarkdownEdit.normalizeFileName(tooLong),
        )
        val autoMdTooLong = "a".repeat(253)
        assertEquals(
            MarkdownFileNameResult.Invalid(MarkdownEdit.NAME_TOO_LONG_MESSAGE),
            MarkdownEdit.normalizeFileName(autoMdTooLong),
        )
    }

    @Test
    fun templateUsesStemWithoutExtensionAndIsNonEmpty() {
        assertEquals("# notes\n\n", MarkdownEdit.markdownTemplate("notes.md"))
        assertEquals("# My Notes\n\n", MarkdownEdit.markdownTemplate("My Notes.markdown"))
        assertEquals("# v1.2\n\n", MarkdownEdit.markdownTemplate("v1.2.md"))
        val fallback = MarkdownEdit.markdownTemplate(".md")
        assertTrue(fallback.isNotBlank())
        assertEquals("# Untitled\n\n", fallback)
        assertTrue(MarkdownEdit.encodeUtf8(MarkdownEdit.markdownTemplate("a.md")).isNotEmpty())
    }

    // ------------------------------------------------------------- dirty/limits

    @Test
    fun dirtyIsExactTextComparisonWithoutTrimming() {
        assertFalse(MarkdownEdit.isDirty("same", "same"))
        assertTrue(MarkdownEdit.isDirty("changed", "same"))
        assertTrue(MarkdownEdit.isDirty("same ", "same"))
        assertTrue(MarkdownEdit.isDirty("same\n", "same"))
        assertFalse(MarkdownEdit.isDirty("", ""))
    }

    @Test
    fun editLimitIsFourMegabytes() {
        assertEquals(4 * 1024 * 1024, MAX_MD_EDIT_BYTES)
        assertEquals(MAX_MD_EDIT_BYTES, MarkdownEdit.MAX_EDIT_BYTES)
        assertFalse(MarkdownEdit.exceedsEditLimit(MAX_MD_EDIT_BYTES.toLong()))
        assertTrue(MarkdownEdit.exceedsEditLimit(MAX_MD_EDIT_BYTES.toLong() + 1L))
        assertFalse(MarkdownEdit.exceedsEditLimit(0L))
        assertTrue(MarkdownEdit.isWithinEditLimit(ByteArray(16)))
        val max = "a".repeat(MAX_MD_EDIT_BYTES)
        assertTrue(MarkdownEdit.isWithinEditLimit(MarkdownEdit.encodeUtf8(max)))
        assertFalse(MarkdownEdit.isWithinEditLimit(MarkdownEdit.encodeUtf8(max + "a")))
        // Multi-byte UTF-8: 4MB limit is byte-based, not char-based.
        val cjk = "中".repeat(MAX_MD_EDIT_BYTES / 3 + 1)
        assertTrue(MarkdownEdit.exceedsEditLimit(MarkdownEdit.utf8Bytes(cjk).size.toLong()))
    }

    @Test
    fun emptyContentIsByteLengthZero() {
        assertEquals(0, MarkdownEdit.encodeUtf8("").size)
        assertEquals(MarkdownEdit.EMPTY_CONTENT_MESSAGE, "文档不能为空，至少输入一个字符")
    }

    // ----------------------------------------------------------------- encoding

    @Test
    fun decodeStripsUtf8BomAndDecodesUtf8() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val bytes = bom + "# 标题\n\n正文".toByteArray(Charsets.UTF_8)
        assertEquals("# 标题\n\n正文", MarkdownEdit.decodeBytes(bytes))
        assertEquals("", MarkdownEdit.decodeBytes(ByteArray(0)))
        assertEquals("plain", MarkdownEdit.decodeBytes("plain".toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun decodeFallsBackToGb18030() {
        val gb = "中文内容\r\n第二行".toByteArray(Charset.forName("GB18030"))
        assertEquals("中文内容\r\n第二行", MarkdownEdit.decodeBytes(gb))
    }

    @Test
    fun decodeFallsBackToLenientUtf8WhenNeitherStrictDecoderSucceeds() {
        val invalid = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0xFF.toByte())
        val decoded = MarkdownEdit.decodeBytes(invalid)
        assertTrue(decoded.contains('\uFFFD'))
    }

    @Test
    fun encodeUtf8HasNoBomAndRoundTrips() {
        val text = "# Hello 世界\r\nline2\n"
        val bytes = MarkdownEdit.encodeUtf8(text)
        assertArrayEquals(text.toByteArray(Charsets.UTF_8), bytes)
        assertFalse(bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte())
        assertEquals(text, MarkdownEdit.decodeBytes(bytes))
    }

    // ----------------------------------------------------------- save/merge

    @Test
    fun mergeSavedFileUsesServerMetadataAndKeepsFolderIdentity() {
        val base = LibraryFile(
            id = "f1",
            folderId = "d1",
            folderPath = "/docs",
            name = "notes.md",
            ext = "md",
            sha256 = "old-sha",
            size = 10,
            rev = 2,
            previewKind = "markdown",
        )
        val response = LibraryFile(
            id = "f1",
            name = "notes.md",
            ext = "md",
            sha256 = "new-sha",
            size = 42,
            rev = 3,
            updatedAt = "2026-12-21T10:00:00Z",
            previewKind = "markdown",
        )
        val merged = MarkdownEdit.mergeSavedFile(base, response, byteCount = 42)
        assertEquals("f1", merged.id)
        assertEquals("d1", merged.folderId)
        assertEquals("/docs", merged.folderPath)
        assertEquals(3, merged.rev)
        assertEquals("new-sha", merged.sha256)
        assertEquals(42L, merged.size)
        assertEquals("2026-12-21T10:00:00Z", merged.updatedAt)
        assertEquals("notes.md", merged.name)
    }

    @Test
    fun mergeSavedFileFallsBackWhenServerResponseMissing() {
        val base = LibraryFile(
            id = "f1",
            folderId = "d1",
            name = "a.md",
            ext = "md",
            sha256 = "old",
            size = 5,
            rev = 4,
            previewKind = "markdown",
        )
        val merged = MarkdownEdit.mergeSavedFile(base, LibraryFile(), byteCount = 9, sha256 = "local-sha")
        assertEquals("f1", merged.id)
        assertEquals(5, merged.rev)
        assertEquals("local-sha", merged.sha256)
        assertEquals(9L, merged.size)
        assertEquals("a.md", merged.name)
        assertEquals("d1", merged.folderId)
    }

    @Test
    fun conflictClassificationCoversHttpAndEnvelope409() {
        assertTrue(MarkdownEdit.isConflictError(ApiException(409, "Conflict: file rev mismatch", 409)))
        assertTrue(MarkdownEdit.isConflictError(ApiException(10400, "conflict", 409)))
        assertTrue(MarkdownEdit.isConflictError(ApiException(409, "conflict", 0)))
        assertFalse(MarkdownEdit.isConflictError(ApiException(10400, "bad request", 400)))
        assertFalse(MarkdownEdit.isConflictError(ApiException(10404, "not found", 404)))
    }
}

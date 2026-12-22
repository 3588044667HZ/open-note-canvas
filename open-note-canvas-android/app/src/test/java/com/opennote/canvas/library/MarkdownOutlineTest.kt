package com.opennote.canvas.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownOutlineTest {

    @Test
    fun parsesAtxHeadingLevelsAndOffsets() {
        val source = "# One\n## Two\n### Three\n#### Four\n##### Five\n###### Six\n"
        val entries = MarkdownOutline.parse(source)
        assertEquals(6, entries.size)
        for (i in 0 until 6) {
            assertEquals(i + 1, entries[i].level)
            assertEquals(i, entries[i].line)
            assertEquals("md-$i", entries[i].id)
            assertNull(entries[i].pageIndex)
        }
        assertEquals(listOf("One", "Two", "Three", "Four", "Five", "Six"), entries.map { it.title })
        assertEquals(source.indexOf("# One"), entries[0].offset)
        assertEquals(source.indexOf("## Two"), entries[1].offset)
        assertEquals(source.indexOf("### Three"), entries[2].offset)
        assertEquals(source.indexOf("#### Four"), entries[3].offset)
        assertEquals(source.indexOf("##### Five"), entries[4].offset)
        assertEquals(source.indexOf("###### Six"), entries[5].offset)
    }

    @Test
    fun atxRequiresSpaceAndAtMostSixHashes() {
        val source = "#NoSpace\n####### Seven\n   # Indented\n    # Code\n#\n#   \n"
        val entries = MarkdownOutline.parse(source)
        assertEquals(1, entries.size)
        assertEquals("Indented", entries[0].title)
        assertEquals(1, entries[0].level)
        assertEquals(2, entries[0].line)
        assertEquals(source.indexOf("   # Indented"), entries[0].offset)
    }

    @Test
    fun ignoresHeadingsInsideFencedCodeBlocks() {
        val source = buildString {
            append("# Real\n")
            append("```md\n")
            append("# Not a heading\n")
            append("## Also not\n")
            append("```\n")
            append("~~~\n")
            append("### Tilde hidden\n")
            append("~~~\n")
            append("## After\n")
        }
        val entries = MarkdownOutline.parse(source)
        assertEquals(listOf("Real", "After"), entries.map { it.title })
        assertEquals(listOf(1, 2), entries.map { it.level })
        assertEquals(listOf(0, 8), entries.map { it.line })
        assertEquals(source.indexOf("## After"), entries[1].offset)
    }

    @Test
    fun stripsOptionalClosingHashes() {
        val source = "# Title #\n## Sub ##  \n### Keep#\n#### ###\n##### A # #\n"
        val entries = MarkdownOutline.parse(source)
        assertEquals(listOf("Title", "Sub", "Keep#", "A #"), entries.map { it.title })
        assertEquals(listOf(1, 2, 3, 5), entries.map { it.level })
    }

    @Test
    fun parsesSetextHeadingsAndDoesNotMistakeHorizontalRules() {
        val source = buildString {
            append("Setext One\n")
            append("===\n")
            append("\n")
            append("Setext Two\n")
            append("---\n")
            append("---\n")
            append("***\n")
            append("Para\n")
            append("***\n")
            append("---\n")
            append("# H\n")
            append("---\n")
        }
        val entries = MarkdownOutline.parse(source)
        assertEquals(listOf("Setext One", "Setext Two", "H"), entries.map { it.title })
        assertEquals(listOf(1, 2, 1), entries.map { it.level })
        assertEquals(listOf(0, 3, 10), entries.map { it.line })
        assertEquals(0, entries[0].offset)
        assertEquals(source.indexOf("Setext Two"), entries[1].offset)
        assertEquals(source.indexOf("# H"), entries[2].offset)
    }

    @Test
    fun setextHeadingJoinsParagraphLines() {
        val source = "Line A\nLine B\n===\n"
        val entries = MarkdownOutline.parse(source)
        assertEquals(1, entries.size)
        assertEquals("Line A Line B", entries[0].title)
        assertEquals(1, entries[0].level)
        assertEquals(0, entries[0].line)
        assertEquals(0, entries[0].offset)
    }

    @Test
    fun setextAndHorizontalRuleHelpers() {
        assertEquals(1, MarkdownOutline.parseSetextLevel("==="))
        assertEquals(1, MarkdownOutline.parseSetextLevel("  ="))
        assertEquals(2, MarkdownOutline.parseSetextLevel("---"))
        assertEquals(2, MarkdownOutline.parseSetextLevel("----"))
        assertNull(MarkdownOutline.parseSetextLevel("***"))
        assertNull(MarkdownOutline.parseSetextLevel("- - -"))
        assertNull(MarkdownOutline.parseSetextLevel("-- --"))
        assertEquals(1 to "x#", MarkdownOutline.parseAtxHeading("# x#"))
        assertEquals(1 to "x", MarkdownOutline.parseAtxHeading("# x #"))
        assertNull(MarkdownOutline.parseAtxHeading("#no-space"))
    }

    @Test
    fun ignoresHeadingsInQuotesAndListItems() {
        val source = "> # Quoted\n- # List\n* # Bullet\n1. # Ordered\n"
        val entries = MarkdownOutline.parse(source)
        assertTrue(entries.isEmpty())
    }

    @Test
    fun offsetsAndLinesHandleCrlf() {
        val source = "# A\r\n\r\n## B\r\nBody\r\n### C"
        val entries = MarkdownOutline.parse(source)
        assertEquals(listOf("A", "B", "C"), entries.map { it.title })
        assertEquals(listOf(0, 2, 4), entries.map { it.line })
        assertEquals(listOf(0, 7, 19), entries.map { it.offset })
        assertEquals("# A", source.substring(entries[0].offset!!, entries[0].offset!! + 3))
    }

    @Test
    fun preservesInternalWhitespaceAndTrimsEnds() {
        val entries = MarkdownOutline.parse("#  A   B  \n")
        assertEquals(1, entries.size)
        assertEquals("A   B", entries[0].title)
    }

    @Test
    fun skipsEmptyTitles() {
        assertTrue(MarkdownOutline.parse("").isEmpty())
        assertTrue(MarkdownOutline.parse("#\n##   \n### ###\n").isEmpty())
        assertTrue(MarkdownOutline.parse("   \n\n\t\n").isEmpty())
    }

    @Test
    fun capsEntriesAtMax() {
        val source = buildString {
            repeat(600) { append("# H$it\n") }
        }
        val entries = MarkdownOutline.parse(source)
        assertEquals(MarkdownOutline.MAX_ENTRIES, entries.size)
        assertEquals("H0", entries.first().title)
        assertEquals("H499", entries.last().title)
        assertEquals(entries.size, entries.map { it.id }.toSet().size)
    }
}

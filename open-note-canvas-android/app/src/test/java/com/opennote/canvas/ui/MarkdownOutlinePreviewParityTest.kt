package com.opennote.canvas.ui

import androidx.compose.ui.graphics.Color
import com.opennote.canvas.library.MarkdownOutline
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownOutlinePreviewParityTest {

    @Test
    fun previewHeadingOrderMatchesOutlineOrder() {
        val source = buildString {
            append("# **Bold** Title #\n")
            append("Intro text\n")
            append("\n")
            append("Setext Two\n")
            append("---\n")
            append("```\n")
            append("# Hidden in code\n")
            append("```\n")
            append("## Closing##\n")
            append("> # Quoted\n")
            append("- # List\n")
            append("Para\n")
            append("***\n")
            append("### ###\n")
            append("### Last ###\n")
        }
        val blocks = parseCloudMarkdown(source, Color.Black)
        val previewHeadings = blocks.mapIndexedNotNull { index, block ->
            if (block is CloudMdBlock.Heading && block.text.text.isNotBlank()) index to block else null
        }
        val outline = MarkdownOutline.parse(source)
        assertEquals(outline.size, previewHeadings.size)
        assertEquals(
            outline.map { it.level },
            previewHeadings.map { it.second.level },
        )
        assertEquals(
            listOf("Bold Title", "Setext Two", "Closing##", "Last"),
            previewHeadings.map { it.second.text.text },
        )
        assertEquals(listOf("**Bold** Title", "Setext Two", "Closing##", "Last"), outline.map { it.title })
    }
}

package com.opennote.canvas.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorToolIconsTest {

    @Test
    fun allToolsMapToExpectedBootstrapIcons() {
        val expected = mapOf(
            Tool.PEN to Bi.VECTOR_PEN,
            Tool.TEXT to Bi.TYPE,
            Tool.STICKY to Bi.STICKY,
            Tool.TABLE to Bi.TABLE,
            Tool.LIST to Bi.LIST_UL,
            Tool.TODO to Bi.UI_CHECKS,
            Tool.RECT to Bi.SQUARE,
            Tool.OVAL to Bi.CIRCLE,
            Tool.LINE to Bi.SLASH,
            Tool.ARROW to Bi.ARROW_UP_RIGHT,
            Tool.TRIANGLE to Bi.TRIANGLE,
            Tool.DIAMOND to Bi.DIAMOND,
            Tool.STAR to Bi.STAR,
            Tool.ERASER to Bi.ERASER_FILL,
            Tool.SELECT to Bi.CURSOR,
            Tool.PAN to Bi.ARROWS_MOVE,
        )
        assertEquals(Tool.entries.toSet(), expected.keys)
        for (tool in Tool.entries) {
            assertEquals("icon for $tool", expected.getValue(tool), toolIcon(tool))
        }
    }

    @Test
    fun allToolsHaveDistinctIconsAndKeepLabelsForAccessibility() {
        val icons = Tool.entries.map { toolIcon(it) }
        assertEquals(16, Tool.entries.size)
        assertEquals(Tool.entries.size, icons.toSet().size)
        for (tool in Tool.entries) {
            val description = toolContentDescription(tool)
            assertEquals(tool.label, description)
            assertTrue(description.isNotBlank())
        }
    }
}

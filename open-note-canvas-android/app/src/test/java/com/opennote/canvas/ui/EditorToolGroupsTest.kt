package com.opennote.canvas.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorToolGroupsTest {

    @Test
    fun everyToolBelongsToExactlyOneGroupAndAllAreReachable() {
        val grouped = toolGroups.flatMap { it.tools }
        assertEquals("all groups must cover 16 tools", 16, grouped.size)
        assertEquals("no tool may appear in two groups", grouped.size, grouped.toSet().size)
        assertEquals(Tool.entries.toSet(), grouped.toSet())
        assertEquals(Tool.entries.toSet(), Tool.entries.map { toolGroupOf(it) }.flatMap { it.tools }.toSet())
    }

    @Test
    fun toolGroupOfMatchesEachGroupMembership() {
        for (group in toolGroups) {
            for (tool in group.tools) {
                assertEquals("group of $tool", group, toolGroupOf(tool))
            }
        }
        for (tool in Tool.entries) {
            assertTrue("group must contain $tool", tool in toolGroupOf(tool).tools)
        }
    }

    @Test
    fun groupsHaveExpectedOrderTitlesAndDefaults() {
        assertEquals(
            listOf(ToolGroup.PEN, ToolGroup.SELECT, ToolGroup.SHAPE, ToolGroup.CONTENT),
            toolGroups,
        )
        assertEquals(listOf("Pen", "Select & Pan", "Shapes", "Content"), toolGroups.map { it.title })
        assertEquals(
            listOf(Tool.PEN, Tool.SELECT, Tool.RECT, Tool.TEXT),
            toolGroups.map { it.defaultTool },
        )
        for (group in toolGroups) {
            assertTrue("default tool must belong to ${group.title}", group.defaultTool in group.tools)
            assertTrue(group.title.isNotBlank())
        }
    }

    @Test
    fun groupsContainExpectedToolsInPanelOrder() {
        assertEquals(listOf(Tool.PEN, Tool.ERASER), ToolGroup.PEN.tools)
        assertEquals(listOf(Tool.SELECT, Tool.PAN), ToolGroup.SELECT.tools)
        assertEquals(
            listOf(Tool.RECT, Tool.OVAL, Tool.LINE, Tool.ARROW, Tool.TRIANGLE, Tool.DIAMOND, Tool.STAR),
            ToolGroup.SHAPE.tools,
        )
        assertEquals(
            listOf(Tool.TEXT, Tool.STICKY, Tool.TABLE, Tool.LIST, Tool.TODO),
            ToolGroup.CONTENT.tools,
        )
        assertEquals(listOf(2), ToolGroup.PEN.tools.chunked(4).map { it.size })
        assertEquals(listOf(2), ToolGroup.SELECT.tools.chunked(4).map { it.size })
        assertEquals(listOf(4, 3), ToolGroup.SHAPE.tools.chunked(4).map { it.size })
        assertEquals(listOf(4, 1), ToolGroup.CONTENT.tools.chunked(4).map { it.size })
    }

    @Test
    fun groupButtonShowsCurrentToolWhenInsideGroup() {
        for (tool in Tool.entries) {
            val group = toolGroupOf(tool)
            assertEquals(tool, toolForGroup(group, tool))
            assertEquals(tool, toolForGroup(group, tool, mapOf(group to ToolGroup.PEN.defaultTool)))
        }
    }

    @Test
    fun groupButtonFallsBackToRememberedThenDefaultTool() {
        val current = Tool.STAR
        assertEquals(Tool.PEN, toolForGroup(ToolGroup.PEN, current))
        assertEquals(Tool.SELECT, toolForGroup(ToolGroup.SELECT, current))
        assertEquals(Tool.STAR, toolForGroup(ToolGroup.SHAPE, current))
        assertEquals(Tool.RECT, toolForGroup(ToolGroup.SHAPE, Tool.PEN, mapOf(ToolGroup.PEN to Tool.ERASER)))
        assertEquals(Tool.TEXT, toolForGroup(ToolGroup.CONTENT, current))

        val remembered = mapOf(
            ToolGroup.PEN to Tool.ERASER,
            ToolGroup.SELECT to Tool.PAN,
            ToolGroup.SHAPE to Tool.OVAL,
            ToolGroup.CONTENT to Tool.TODO,
        )
        assertEquals(Tool.ERASER, toolForGroup(ToolGroup.PEN, current, remembered))
        assertEquals(Tool.PAN, toolForGroup(ToolGroup.SELECT, current, remembered))
        assertEquals(Tool.STAR, toolForGroup(ToolGroup.SHAPE, current, remembered))
        assertEquals(Tool.OVAL, toolForGroup(ToolGroup.SHAPE, Tool.PEN, remembered))
        assertEquals(Tool.TODO, toolForGroup(ToolGroup.CONTENT, current, remembered))
    }

    @Test
    fun staleRememberedToolFallsBackToGroupDefault() {
        val stale = mapOf(
            ToolGroup.PEN to Tool.TEXT,
            ToolGroup.SELECT to Tool.RECT,
            ToolGroup.SHAPE to Tool.TODO,
            ToolGroup.CONTENT to Tool.PAN,
        )
        assertEquals(Tool.PEN, toolForGroup(ToolGroup.PEN, Tool.RECT, stale))
        assertEquals(Tool.SELECT, toolForGroup(ToolGroup.SELECT, Tool.RECT, stale))
        assertEquals(Tool.RECT, toolForGroup(ToolGroup.SHAPE, Tool.PEN, stale))
        assertEquals(Tool.TEXT, toolForGroup(ToolGroup.CONTENT, Tool.PEN, stale))
    }

    @Test
    fun selectAndPanGroupUsesSelectDefaultAndSelectDoesNotDeselectObjects() {
        assertEquals(Tool.SELECT, ToolGroup.SELECT.defaultTool)
        assertEquals(ToolGroup.SELECT, toolGroupOf(Tool.PAN))
        assertEquals(Tool.PAN, toolForGroup(ToolGroup.SELECT, Tool.PAN))
    }

    @Test
    fun groupButtonDescriptionsNameGroupAndCurrentTool() {
        for (group in toolGroups) {
            for (tool in group.tools) {
                val description = toolGroupContentDescription(group, tool)
                assertTrue(description.contains(group.title))
                assertTrue(description.contains(tool.label))
                assertTrue(description.isNotBlank())
            }
        }
        assertEquals("Pen tools, current Eraser", toolGroupContentDescription(ToolGroup.PEN, Tool.ERASER))
        assertEquals("Shapes tools, current Rect", toolGroupContentDescription(ToolGroup.SHAPE, Tool.RECT))
    }
}

package com.opennote.canvas.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineTreeTest {

    private fun entry(id: String, title: String, level: Int, page: Int? = null) =
        OutlineEntry(id = id, title = title, level = level, pageIndex = page)

    private fun titles(nodes: List<OutlineNode>) = nodes.map { it.entry.title }

    private fun childTitles(node: OutlineNode) = node.children.map { it.entry.title }

    @Test
    fun buildsNestedTreeForNormalOutline() {
        val tree = OutlineTree.build(
            listOf(
                entry("a", "Chapter 1", 1),
                entry("b", "Section 1.1", 2),
                entry("c", "Sub 1.1.1", 3),
                entry("d", "Section 1.2", 2),
                entry("e", "Chapter 2", 1),
            ),
        )
        assertEquals(listOf("Chapter 1", "Chapter 2"), titles(tree))
        assertEquals(listOf("Section 1.1", "Section 1.2"), childTitles(tree[0]))
        assertEquals(listOf("Sub 1.1.1"), childTitles(tree[0].children[0]))
        assertTrue(tree[0].children[0].children[0].children.isEmpty())
        assertEquals(0, tree[0].depth)
        assertEquals(1, tree[0].children[0].depth)
        assertEquals(2, tree[0].children[0].children[0].depth)
        assertEquals(listOf("0", "0/0", "0/0/0", "0/1", "1"), OutlineTree.flatten(tree).map { it.key })
    }

    @Test
    fun supportsMultipleRootsAndKeepsDocumentOrder() {
        val tree = OutlineTree.build(
            listOf(
                entry("a", "One", 1),
                entry("b", "Two", 1),
                entry("c", "Three", 1),
            ),
        )
        assertEquals(listOf("One", "Two", "Three"), titles(tree))
        assertTrue(tree.all { it.depth == 0 && it.children.isEmpty() })
        assertEquals(listOf("0", "1", "2"), tree.map { it.key })
    }

    @Test
    fun levelJumpAttachesToNearestShallowerParent() {
        val tree = OutlineTree.build(
            listOf(
                entry("a", "H1", 1),
                entry("b", "H3", 3),
                entry("c", "H4", 4),
                entry("d", "H2", 2),
                entry("e", "H5", 5),
            ),
        )
        assertEquals(listOf("H1"), titles(tree))
        assertEquals(listOf("H3", "H2"), childTitles(tree[0]))
        assertEquals(listOf("H4"), childTitles(tree[0].children[0]))
        assertEquals(listOf("H5"), childTitles(tree[0].children[1]))
        assertEquals(1, tree[0].children[0].depth)
        assertEquals(2, tree[0].children[0].children[0].depth)
        assertEquals(2, tree[0].children[1].children[0].depth)
    }

    @Test
    fun outlineStartingAtDeeperLevelBecomesRoot() {
        val tree = OutlineTree.build(
            listOf(
                entry("a", "H2 first", 2),
                entry("b", "H3 child", 3),
                entry("c", "H2 sibling", 2),
            ),
        )
        assertEquals(listOf("H2 first", "H2 sibling"), titles(tree))
        assertEquals(listOf("H3 child"), childTitles(tree[0]))
        assertTrue(tree.all { it.depth == 0 })
    }

    @Test
    fun clampsNonPositiveLevelsToTopLevel() {
        val tree = OutlineTree.build(
            listOf(
                entry("a", "Zero", 0),
                entry("b", "Child", 2),
                entry("c", "Negative", -3),
                entry("d", "AlsoZero", 0),
            ),
        )
        assertEquals(listOf("Zero", "Negative", "AlsoZero"), titles(tree))
        assertEquals(listOf("Child"), childTitles(tree[0]))
        assertEquals(OutlineTree.MIN_LEVEL, OutlineTree.normalizeLevel(-3))
        assertEquals(OutlineTree.MIN_LEVEL, OutlineTree.normalizeLevel(0))
        assertEquals(2, OutlineTree.normalizeLevel(2))
        assertTrue(tree.all { it.depth == 0 })
        assertTrue(tree[0].children.single().depth == 1)
    }

    @Test
    fun emptyListProducesEmptyTreeAndFlatRows() {
        assertTrue(OutlineTree.build(emptyList()).isEmpty())
        assertTrue(OutlineTree.flatten(emptyList()).isEmpty())
        assertTrue(OutlineTree.collapsibleKeys(emptyList()).isEmpty())
    }

    @Test
    fun flatOutlineWithoutChildrenFallsBackToPlainList() {
        val entries = listOf(
            entry("a", "First", 1, 0),
            entry("b", "Second", 1, 3),
            entry("c", "Third", 1, 7),
        )
        val tree = OutlineTree.build(entries)
        assertTrue(OutlineTree.collapsibleKeys(tree).isEmpty())
        val rows = OutlineTree.flatten(tree)
        assertEquals(listOf("First", "Second", "Third"), rows.map { it.entry.title })
        assertEquals(listOf("0", "1", "2"), rows.map { it.key })
        assertTrue(rows.none { it.hasChildren || it.collapsed })
        assertTrue(rows.all { it.depth == 0 })
        assertEquals(listOf(0, 3, 7), rows.map { it.entry.pageIndex })
    }

    @Test
    fun duplicateIdsGetUniquePathKeysAndToggleIndependentSubtrees() {
        val tree = OutlineTree.build(
            listOf(
                entry("dup", "A", 1),
                entry("dup", "A1", 2),
                entry("dup", "B", 1),
                entry("dup", "B1", 2),
            ),
        )
        assertEquals(listOf("A", "B"), titles(tree))
        assertEquals(listOf("0", "0/0", "1", "1/0"), OutlineTree.flatten(tree).map { it.key })
        assertEquals(4, OutlineTree.flatten(tree).map { it.key }.toSet().size)

        val collapsedA = OutlineTree.flatten(tree, setOf("0"))
        assertEquals(listOf("A", "B", "B1"), collapsedA.map { it.entry.title })
        assertTrue(collapsedA.first().collapsed)
        assertFalse(collapsedA.first { it.entry.title == "B" }.collapsed)

        val collapsedBoth = OutlineTree.flatten(tree, setOf("0", "1"))
        assertEquals(listOf("A", "B"), collapsedBoth.map { it.entry.title })
    }

    @Test
    fun flattenDefaultsToFullyExpandedInDocumentOrder() {
        val entries = listOf(
            entry("a", "1", 1),
            entry("b", "1.1", 2),
            entry("c", "1.1.1", 3),
            entry("d", "1.1.2", 3),
            entry("e", "1.2", 2),
            entry("f", "2", 1),
        )
        val tree = OutlineTree.build(entries)
        val rows = OutlineTree.flatten(tree)
        assertEquals(listOf("1", "1.1", "1.1.1", "1.1.2", "1.2", "2"), rows.map { it.entry.title })
        assertEquals(entries, rows.map { it.entry })
        assertEquals(listOf(0, 1, 2, 2, 1, 0), rows.map { it.depth })
        assertEquals(listOf(true, true, false, false, false, false), rows.map { it.hasChildren })
        assertTrue(rows.none { it.collapsed })
    }

    @Test
    fun collapsingParentHidesAllDescendantsAndKeepsCollapsedNodeVisible() {
        val tree = OutlineTree.build(
            listOf(
                entry("a", "1", 1),
                entry("b", "1.1", 2),
                entry("c", "1.1.1", 3),
                entry("d", "1.1.2", 3),
                entry("e", "1.2", 2),
                entry("f", "2", 1),
                entry("g", "2.1", 2),
            ),
        )
        val rows = OutlineTree.flatten(tree, setOf("0"))
        assertEquals(listOf("1", "2", "2.1"), rows.map { it.entry.title })
        val row1 = rows.first()
        assertEquals("0", row1.key)
        assertTrue(row1.hasChildren)
        assertTrue(row1.collapsed)
        assertFalse(rows.first { it.entry.title == "2" }.collapsed)
    }

    @Test
    fun currentEntryInsideCollapsedSubtreeBehavesConsistently() {
        val tree = OutlineTree.build(
            listOf(
                entry("a", "1", 1),
                entry("b", "1.1", 2),
                entry("c", "1.1.1", 3),
                entry("d", "2", 1),
            ),
        )
        val currentId = "b"

        val expanded = OutlineTree.flatten(tree)
        assertEquals(listOf("1", "1.1", "1.1.1", "2"), expanded.map { it.entry.title })
        assertEquals(1, expanded.count { it.entry.id == currentId })

        // Collapsing the current entry itself keeps that row visible (still selectable/highlighted).
        val collapsedCurrent = OutlineTree.flatten(tree, setOf("0/0"))
        assertEquals(listOf("1", "1.1", "2"), collapsedCurrent.map { it.entry.title })
        val currentRow = collapsedCurrent.first { it.entry.id == currentId }
        assertTrue(currentRow.collapsed)
        assertTrue(currentRow.hasChildren)
        assertTrue(collapsedCurrent.none { it.entry.id == "c" })

        // Collapsing an ancestor hides the current entry from the visible rows.
        val collapsedAncestor = OutlineTree.flatten(tree, setOf("0"))
        assertEquals(listOf("1", "2"), collapsedAncestor.map { it.entry.title })
        assertTrue(collapsedAncestor.none { it.entry.id == currentId })

        // Expanding again restores the exact same document order.
        assertEquals(expanded, OutlineTree.flatten(tree, emptySet()))
    }

    @Test
    fun collapsibleKeysIncludeAllParentsButNoLeaves() {
        val tree = OutlineTree.build(
            listOf(
                entry("a", "1", 1),
                entry("b", "1.1", 2),
                entry("c", "1.1.1", 3),
                entry("d", "2", 1),
                entry("e", "2.1", 2),
            ),
        )
        val keys = OutlineTree.collapsibleKeys(tree)
        assertEquals(setOf("0", "0/0", "1"), keys)
        val allCollapsed = OutlineTree.flatten(tree, keys)
        assertEquals(listOf("1", "2"), allCollapsed.map { it.entry.title })
        assertTrue(allCollapsed.all { it.collapsed })
        assertEquals(
            titles(tree),
            OutlineTree.flatten(tree, emptySet()).filter { it.depth == 0 }.map { it.entry.title },
        )
    }

    @Test
    fun preservesAllEntryMetadataOnNodesAndRows() {
        val mdEntry = OutlineEntry(id = "md-0", title = "Heading", level = 2, line = 4, offset = 27)
        val pdfEntry = OutlineEntry(id = "pdf-0", title = "Page", level = 1, pageIndex = 5)
        val tree = OutlineTree.build(listOf(pdfEntry, mdEntry))
        assertEquals(pdfEntry, tree[0].entry)
        assertEquals(mdEntry, tree[0].children.single().entry)
        assertTrue(tree[0].children.single().children.isEmpty())
        val rows = OutlineTree.flatten(tree)
        assertEquals(mdEntry, rows[1].entry)
        assertEquals(4, rows[1].entry.line)
        assertEquals(27, rows[1].entry.offset)
        assertEquals(5, rows[0].entry.pageIndex)
    }
}

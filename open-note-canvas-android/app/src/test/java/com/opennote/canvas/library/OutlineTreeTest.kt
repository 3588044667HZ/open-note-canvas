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

    private fun nestedTree() = OutlineTree.build(
        listOf(
            entry("a", "1", 1),
            entry("b", "1.1", 2),
            entry("c", "1.1.1", 3),
            entry("d", "1.2", 2),
            entry("e", "2", 1),
            entry("f", "2.1", 2),
        ),
    )

    @Test
    fun keyPathAndAncestorKeysReturnRootToTargetPaths() {
        val tree = nestedTree()
        assertEquals(listOf("0", "0/0", "0/0/0"), OutlineTree.keyPath(tree, "0/0/0"))
        assertEquals(listOf("0", "0/0"), OutlineTree.ancestorKeys(tree, "0/0/0").toList())
        assertEquals(listOf("0", "0/0"), OutlineTree.keyPath(tree, "0/0"))
        assertEquals(setOf("0"), OutlineTree.ancestorKeys(tree, "0/0"))
        assertEquals(listOf("1", "1/0"), OutlineTree.keyPath(tree, "1/0"))
        assertEquals(setOf("1"), OutlineTree.ancestorKeys(tree, "1/0"))

        // Root: path is itself, no ancestors.
        assertEquals(listOf("1"), OutlineTree.keyPath(tree, "1"))
        assertTrue(OutlineTree.ancestorKeys(tree, "1").isEmpty())

        // Missing key / empty tree never throws.
        assertTrue(OutlineTree.keyPath(tree, "9/9").isEmpty())
        assertTrue(OutlineTree.keyPath(tree, "").isEmpty())
        assertTrue(OutlineTree.ancestorKeys(tree, "9/9").isEmpty())
        assertTrue(OutlineTree.keyPath(emptyList(), "0").isEmpty())
        assertTrue(OutlineTree.ancestorKeys(emptyList(), "0").isEmpty())
    }

    @Test
    fun expandToCurrentExpandsOnlyAncestorsAndKeepsUnrelatedBranchesCollapsed() {
        val tree = nestedTree()
        val allCollapsed = OutlineTree.collapsibleKeys(tree)
        assertEquals(setOf("0", "0/0", "1"), allCollapsed)

        val expanded = OutlineTree.expandToCurrent(tree, allCollapsed, "c")
        assertEquals(setOf("1"), expanded)
        val rows = OutlineTree.flatten(tree, expanded)
        assertEquals(listOf("1", "1.1", "1.1.1", "1.2", "2"), rows.map { it.entry.title })
        assertTrue(rows.first { it.entry.id == "e" }.collapsed)
        assertTrue(rows.filter { it.entry.id != "e" }.none { it.collapsed })

        // Target "d" only needs ancestor "0"; sibling branch "1" stays collapsed.
        val expandedD = OutlineTree.expandToCurrent(tree, allCollapsed, "d")
        assertEquals(setOf("0/0", "1"), expandedD)
        val rowsD = OutlineTree.flatten(tree, expandedD)
        assertEquals(listOf("1", "1.1", "1.2", "2"), rowsD.map { it.entry.title })
        assertTrue(rowsD.first { it.entry.title == "1.1" }.collapsed)
        assertTrue(rowsD.first { it.entry.title == "2" }.collapsed)
    }

    @Test
    fun expandToCurrentKeepsCollapsedCurrentEntryButOpensItsAncestors() {
        val tree = nestedTree()
        val collapsed = setOf("0", "0/0")
        val expanded = OutlineTree.expandToCurrent(tree, collapsed, "b")
        // "b" is itself collapsed and stays so; only its ancestor "0" is removed.
        assertEquals(setOf("0/0"), expanded)
        val rows = OutlineTree.flatten(tree, expanded)
        assertEquals(listOf("1", "1.1", "1.2", "2", "2.1"), rows.map { it.entry.title })
        assertTrue(rows.first { it.entry.id == "b" }.collapsed)
        assertTrue(rows.none { it.entry.id == "c" })
    }

    @Test
    fun expandToCurrentHandlesNullMissingRootLeafAndEmptyInputs() {
        val tree = nestedTree()
        val collapsed = setOf("0", "0/0", "1")

        assertEquals(collapsed, OutlineTree.expandToCurrent(tree, collapsed, null))
        assertEquals(collapsed, OutlineTree.expandToCurrent(tree, collapsed, "missing"))
        assertEquals(collapsed, OutlineTree.expandToCurrent(tree, collapsed, ""))

        // Root has no ancestors; leaf "f" only has root "1" as ancestor.
        assertEquals(collapsed, OutlineTree.expandToCurrent(tree, collapsed, "a"))
        assertEquals(setOf("0", "0/0"), OutlineTree.expandToCurrent(tree, collapsed, "f"))
        assertEquals(setOf("1"), OutlineTree.expandToCurrent(tree, collapsed, "c"))

        assertEquals(emptySet<String>(), OutlineTree.expandToCurrent(tree, emptySet(), "c"))
        assertEquals(collapsed, OutlineTree.expandToCurrent(emptyList(), collapsed, "a"))
    }

    @Test
    fun expandToCurrentExpandsAncestorsOfAllDuplicateIds() {
        val tree = OutlineTree.build(
            listOf(
                entry("dup", "A", 1),
                entry("dup", "A1", 2),
                entry("dup", "B", 1),
                entry("dup", "B1", 2),
                entry("other", "C", 1),
            ),
        )
        val collapsed = setOf("0", "1", "2")
        assertEquals(
            listOf(listOf("0"), listOf("0", "0/0"), listOf("1"), listOf("1", "1/0")),
            OutlineTree.keyPathsForEntryId(tree, "dup"),
        )
        assertEquals(setOf("0", "1"), OutlineTree.ancestorKeysForEntryId(tree, "dup"))
        assertEquals(setOf("2"), OutlineTree.expandToCurrent(tree, collapsed, "dup"))

        // Duplicate id leaf under one parent and root in another still expands every match.
        val mixed = OutlineTree.build(
            listOf(
                entry("x", "RootDup", 1),
                entry("y", "Other", 1),
                entry("x", "ChildDup", 2),
            ),
        )
        assertEquals(setOf("1"), OutlineTree.ancestorKeysForEntryId(mixed, "x"))
        assertEquals(setOf("0"), OutlineTree.expandToCurrent(mixed, setOf("0", "1"), "x"))
    }

    @Test
    fun expandToCurrentSupportsMultiRootLevelJumpsAndExpandToKey() {
        val tree = OutlineTree.build(
            listOf(
                entry("r1", "R1", 1),
                entry("j3", "Jump3", 3),
                entry("j4", "Jump4", 4),
                entry("r2", "R2", 1),
                entry("r2c", "R2C", 2),
            ),
        )
        val collapsed = OutlineTree.collapsibleKeys(tree)
        assertEquals(setOf("0", "0/0", "1"), collapsed)
        val expanded = OutlineTree.expandToCurrent(tree, collapsed, "j4")
        assertEquals(setOf("1"), expanded)
        assertEquals(
            listOf("R1", "Jump3", "Jump4", "R2"),
            OutlineTree.flatten(tree, expanded).map { it.entry.title },
        )

        assertEquals(setOf("0/0", "1"), OutlineTree.expandToKey(tree, collapsed, "0/0"))
        assertEquals(collapsed, OutlineTree.expandToKey(tree, collapsed, "0/9"))
        assertEquals(collapsed, OutlineTree.expandToKey(tree, collapsed, null))
        assertEquals(setOf("0", "0/0"), OutlineTree.expandToKey(tree, collapsed, "1/0"))
    }

    @Test
    fun indexOfKeyAndIndexOfEntryIdFindVisibleRowsOnly() {
        val tree = nestedTree()
        val expandedRows = OutlineTree.flatten(tree)
        assertEquals(0, OutlineTree.indexOfKey(expandedRows, "0"))
        assertEquals(2, OutlineTree.indexOfKey(expandedRows, "0/0/0"))
        assertEquals(5, OutlineTree.indexOfKey(expandedRows, "1/0"))
        assertEquals(-1, OutlineTree.indexOfKey(expandedRows, "9/9"))

        val rows = OutlineTree.flatten(tree, setOf("0"))
        assertEquals(listOf("1", "2", "2.1"), rows.map { it.entry.title })
        assertEquals(-1, OutlineTree.indexOfKey(rows, "0/0/0"))
        assertEquals(-1, OutlineTree.indexOfEntryId(rows, "c"))
        assertEquals(1, OutlineTree.indexOfEntryId(rows, "e"))
        assertEquals(2, OutlineTree.indexOfEntryId(rows, "f"))
        assertEquals(-1, OutlineTree.indexOfEntryId(rows, "missing"))
        assertEquals(-1, OutlineTree.indexOfEntryId(rows, null))

        // After expanding the current entry's ancestors the target is locatable again.
        val expanded = OutlineTree.expandToCurrent(tree, setOf("0"), "c")
        val rowsAfterExpand = OutlineTree.flatten(tree, expanded)
        assertEquals(2, OutlineTree.indexOfEntryId(rowsAfterExpand, "c"))
    }

    @Test
    fun keyPathsForEntryIdHandlesNullAndUnknown() {
        val tree = nestedTree()
        assertTrue(OutlineTree.keyPathsForEntryId(tree, null).isEmpty())
        assertTrue(OutlineTree.keyPathsForEntryId(tree, "missing").isEmpty())
        assertTrue(OutlineTree.ancestorKeysForEntryId(tree, null).isEmpty())
        assertTrue(OutlineTree.ancestorKeysForEntryId(tree, "missing").isEmpty())
        assertEquals(listOf(listOf("1", "1/0")), OutlineTree.keyPathsForEntryId(tree, "f"))
    }
}

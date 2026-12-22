package com.opennote.canvas.library

/**
 * One node of the outline hierarchy built from the flat, document-ordered [OutlineEntry] list.
 *
 * [key] is a stable path key ("0", "0/1", "2/0/1", ...) derived from sibling positions instead of
 * [OutlineEntry.id], so duplicate ids never collide in tree state or LazyColumn keys. [depth] is
 * the tree depth (0 = root) used for indentation; [entry.level] keeps the original source level.
 */
data class OutlineNode(
    val entry: OutlineEntry,
    val key: String,
    val depth: Int,
    val children: List<OutlineNode> = emptyList(),
) {
    val hasChildren: Boolean get() = children.isNotEmpty()
}

/**
 * One visible row after applying collapsed parent keys. [depth] is the tree depth, [collapsed]
 * is true only for parent rows whose children are currently hidden.
 */
data class OutlineRow(
    val entry: OutlineEntry,
    val key: String,
    val depth: Int,
    val hasChildren: Boolean,
    val collapsed: Boolean,
)

/**
 * Pure outline tree building and expand/collapse flattening shared by the universal outline drawer
 * (PDF / Word / Markdown) and unit tests.
 *
 * Flat entries are expected in document order. A stack of open ancestors finds each entry's parent
 * as the nearest preceding entry with a strictly smaller effective level, so multiple roots, level
 * jumps (1 -> 3) and outlines starting at a deeper level all work. Non-positive levels are clamped
 * to [MIN_LEVEL]; entries without a shallower ancestor become roots.
 */
object OutlineTree {
    const val MIN_LEVEL = 1
    const val MAX_LEVEL = 32

    private class BuilderNode(
        val entry: OutlineEntry,
        val key: String,
        val depth: Int,
        val level: Int,
        val children: MutableList<BuilderNode> = ArrayList(),
    ) {
        fun freeze(): OutlineNode = OutlineNode(
            entry = entry,
            key = key,
            depth = depth,
            children = children.map { it.freeze() },
        )
    }

    fun normalizeLevel(level: Int): Int = level.coerceIn(MIN_LEVEL, MAX_LEVEL)

    fun build(entries: List<OutlineEntry>): List<OutlineNode> {
        if (entries.isEmpty()) return emptyList()
        val roots = ArrayList<BuilderNode>()
        val stack = ArrayList<BuilderNode>()
        for (entry in entries) {
            val level = normalizeLevel(entry.level)
            while (stack.isNotEmpty() && stack.last().level >= level) {
                stack.removeAt(stack.size - 1)
            }
            val parent = stack.lastOrNull()
            val depth = if (parent == null) 0 else parent.depth + 1
            val key = if (parent == null) {
                roots.size.toString()
            } else {
                "${parent.key}/${parent.children.size}"
            }
            val node = BuilderNode(entry = entry, key = key, depth = depth, level = level)
            if (parent == null) roots.add(node) else parent.children.add(node)
            stack.add(node)
        }
        return roots.map { it.freeze() }
    }

    /** All tree keys that have children, i.e. every key that can be collapsed. */
    fun collapsibleKeys(nodes: List<OutlineNode>): Set<String> {
        val out = LinkedHashSet<String>()
        fun walk(list: List<OutlineNode>) {
            for (node in list) {
                if (node.hasChildren) {
                    out.add(node.key)
                    walk(node.children)
                }
            }
        }
        walk(nodes)
        return out
    }

    /**
     * Flattens [nodes] depth-first in document order, hiding all descendants of keys in
     * [collapsed]. A collapsed node itself stays visible as a row.
     */
    fun flatten(nodes: List<OutlineNode>, collapsed: Set<String> = emptySet()): List<OutlineRow> {
        val out = ArrayList<OutlineRow>()
        fun walk(list: List<OutlineNode>) {
            for (node in list) {
                val isCollapsed = node.hasChildren && node.key in collapsed
                out.add(
                    OutlineRow(
                        entry = node.entry,
                        key = node.key,
                        depth = node.depth,
                        hasChildren = node.hasChildren,
                        collapsed = isCollapsed,
                    ),
                )
                if (node.hasChildren && !isCollapsed) walk(node.children)
            }
        }
        walk(nodes)
        return out
    }
}

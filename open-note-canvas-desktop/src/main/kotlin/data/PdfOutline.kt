package data

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.util.IdentityHashMap

const val PDF_OUTLINE_MAX_ENTRIES = 500
const val PDF_OUTLINE_MAX_DEPTH = 12
const val PDF_OUTLINE_MAX_TITLE = 300

/** One entry of the PDF's built-in document outline (table of contents). */
data class PdfOutlineEntry(
    val title: String,
    val pageIndex: Int,
    val children: List<PdfOutlineEntry> = emptyList(),
)

/** Flattened row used by the outline panel (depth = nesting level, 0-based). */
data class PdfOutlineRow(
    val entry: PdfOutlineEntry,
    val depth: Int,
    val key: String,
    val hasChildren: Boolean,
    val collapsed: Boolean,
)

/**
 * Parses the PDF document outline into a bounded tree.
 * - title from [PDOutlineItem.getTitle]
 * - page index resolved through PDFBox destinations (invalid/missing/external targets are skipped;
 *   children of a skipped item are promoted to its level so valid descendants stay reachable)
 * - guards against cycles, excessive depth and huge entry counts
 * - any failure degrades to an empty list
 */
fun parsePdfOutline(doc: PDDocument): List<PdfOutlineEntry> =
    parsePdfOutline(doc, PDF_OUTLINE_MAX_ENTRIES, PDF_OUTLINE_MAX_DEPTH)

internal fun parsePdfOutline(doc: PDDocument, maxEntries: Int, maxDepth: Int): List<PdfOutlineEntry> {
    val entryLimit = maxEntries.coerceAtLeast(0)
    val depthLimit = maxDepth.coerceAtLeast(0)
    if (entryLimit == 0) return emptyList()
    return runCatching {
        val catalog = doc.documentCatalog ?: return emptyList()
        val root = catalog.documentOutline ?: return emptyList()
        val pageIndex = IdentityHashMap<Any, Int>()
        val pageCount = doc.numberOfPages
        for (i in 0 until pageCount) {
            val key = runCatching { doc.getPage(i).cosObject }.getOrNull() ?: continue
            pageIndex[key] = i
        }
        val visited = IdentityHashMap<Any, Boolean>()
        val counter = intArrayOf(0)
        collectOutline(
            first = runCatching { root.firstChild }.getOrNull(),
            doc = doc,
            pageIndex = pageIndex,
            depth = 0,
            depthLimit = depthLimit,
            entryLimit = entryLimit,
            counter = counter,
            visited = visited,
        )
    }.getOrElse { emptyList() }
}

private fun collectOutline(
    first: PDOutlineItem?,
    doc: PDDocument,
    pageIndex: IdentityHashMap<Any, Int>,
    depth: Int,
    depthLimit: Int,
    entryLimit: Int,
    counter: IntArray,
    visited: IdentityHashMap<Any, Boolean>,
): List<PdfOutlineEntry> {
    val out = mutableListOf<PdfOutlineEntry>()
    var item = first
    var guard = 0
    while (item != null && counter[0] < entryLimit && guard < entryLimit + 1) {
        guard++
        if (visited.put(item, true) != null) break
        val next = runCatching { item.nextSibling }.getOrNull()
        val children = if (depth < depthLimit) {
            collectOutline(
                first = runCatching { item.firstChild }.getOrNull(),
                doc = doc,
                pageIndex = pageIndex,
                depth = depth + 1,
                depthLimit = depthLimit,
                entryLimit = entryLimit,
                counter = counter,
                visited = visited,
            )
        } else {
            emptyList()
        }
        val target = resolveOutlinePageIndex(item, doc, pageIndex)
        if (target != null) {
            if (counter[0] < entryLimit) {
                counter[0]++
                out.add(
                    PdfOutlineEntry(
                        title = outlineTitle(item),
                        pageIndex = target,
                        children = children,
                    ),
                )
            }
        } else if (children.isNotEmpty()) {
            out.addAll(children)
        }
        item = next
    }
    return out
}

private fun outlineTitle(item: PDOutlineItem): String {
    val raw = runCatching { item.title }.getOrNull()?.trim().orEmpty()
    val title = raw.ifEmpty { "(untitled)" }
    return if (title.length > PDF_OUTLINE_MAX_TITLE) title.take(PDF_OUTLINE_MAX_TITLE - 1) + "…" else title
}

private fun resolveOutlinePageIndex(
    item: PDOutlineItem,
    doc: PDDocument,
    pageIndex: IdentityHashMap<Any, Int>,
): Int? {
    val pageCount = doc.numberOfPages
    if (pageCount <= 0) return null
    val page = runCatching { item.findDestinationPage(doc) }.getOrNull()
    if (page != null) {
        val key = runCatching { page.cosObject }.getOrNull()
        if (key != null) {
            val idx = pageIndex[key]
            if (idx != null && idx in 0 until pageCount) return idx
        }
        for (i in 0 until pageCount) {
            val candidate = runCatching { doc.getPage(i) }.getOrNull() ?: continue
            if (candidate === page) return i
        }
    }
    val dest = runCatching { item.destination }.getOrNull()
    if (dest is PDPageDestination) {
        val num = runCatching { dest.retrievePageNumber() }.getOrNull() ?: -1
        if (num in 0 until pageCount) return num
    }
    return null
}

/**
 * Flattens an outline tree into display rows. Children of entries whose key is in
 * [collapsedKeys] are omitted (the entry itself stays visible with `collapsed = true`).
 */
fun flattenPdfOutline(
    entries: List<PdfOutlineEntry>,
    collapsedKeys: Set<String> = emptySet(),
): List<PdfOutlineRow> {
    val rows = mutableListOf<PdfOutlineRow>()
    fun visit(list: List<PdfOutlineEntry>, depth: Int, prefix: String) {
        for ((i, e) in list.withIndex()) {
            val key = if (prefix.isEmpty()) "$i" else "$prefix.$i"
            val hasChildren = e.children.isNotEmpty()
            val collapsed = hasChildren && key in collapsedKeys
            rows.add(PdfOutlineRow(e, depth, key, hasChildren, collapsed))
            if (hasChildren && !collapsed) visit(e.children, depth + 1, key)
        }
    }
    visit(entries, 0, "")
    return rows
}

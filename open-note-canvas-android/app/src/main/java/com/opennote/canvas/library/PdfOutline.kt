package com.opennote.canvas.library

import android.content.Context
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import java.io.File
import java.io.FileInputStream

/** One PDF built-in outline (bookmark/table-of-contents) entry with nested children. */
data class PdfOutlineEntry(
    val title: String,
    val pageIndex: Int,
    val children: List<PdfOutlineEntry> = emptyList(),
)

/** Flattened outline row for indented display. */
data class PdfOutlineRow(
    val key: String,
    val title: String,
    val pageIndex: Int,
    val depth: Int,
    val hasChildren: Boolean,
)

/**
 * PdfBox-Android outline parsing and pure flattening helpers. Parsing runs on IO, closes the
 * document and silently degrades to an empty list for missing/unsupported/malformed outlines.
 */
object PdfOutline {
    const val MAX_ENTRIES = 500
    const val MAX_DEPTH = 8

    /** Flattens the tree into indented rows; entries whose key is in [collapsed] hide children. */
    fun flatten(entries: List<PdfOutlineEntry>, collapsed: Set<String> = emptySet()): List<PdfOutlineRow> {
        val rows = ArrayList<PdfOutlineRow>()
        fun walk(list: List<PdfOutlineEntry>, depth: Int, prefix: String) {
            for ((i, e) in list.withIndex()) {
                if (rows.size >= MAX_ENTRIES) return
                val key = if (prefix.isEmpty()) "$i" else "$prefix/$i"
                val hasChildren = e.children.isNotEmpty()
                rows.add(PdfOutlineRow(key, e.title, e.pageIndex, depth, hasChildren))
                if (hasChildren && key !in collapsed) walk(e.children, depth + 1, key)
            }
        }
        walk(entries, 0, "")
        return rows
    }

    /** Parses the document outline on IO (blocking); never throws. */
    fun load(context: Context, file: File): List<PdfOutlineEntry> {
        runCatching { PdfBoxResources.ensureInitialized(context) }
        return parse(file, PdfBoxMemory.cacheBaseDir(context))
    }

    /** JVM-testable entry point: opens [file], parses the outline and always closes the document. */
    internal fun parse(file: File): List<PdfOutlineEntry> = parse(file, PdfBoxMemory.defaultBaseDir())

    internal fun parse(file: File, tempBaseDir: File): List<PdfOutlineEntry> {
        if (!file.isFile) return emptyList()
        val tempDir = PdfBoxMemory.newTempDir(tempBaseDir)
        val document = try {
            FileInputStream(file).use { input ->
                PDDocument.load(input, PdfBoxMemory.memorySetting(tempDir))
            }
        } catch (_: Throwable) {
            PdfBoxMemory.deleteRecursively(tempDir)
            return emptyList()
        }
        return try {
            parseDocument(document)
        } catch (_: Throwable) {
            emptyList()
        } finally {
            runCatching { document.close() }
            PdfBoxMemory.deleteRecursively(tempDir)
        }
    }

    internal fun parseDocument(document: PDDocument): List<PdfOutlineEntry> {
        return try {
            val outline = document.documentCatalog?.documentOutline ?: return emptyList()
            parseOutlineNode(outline, document)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun parseOutlineNode(root: PDOutlineNode, document: PDDocument): List<PdfOutlineEntry> {
        val pageCount = runCatching { document.numberOfPages }.getOrDefault(0)
        if (pageCount <= 0) return emptyList()
        val counter = intArrayOf(0)
        return readChildren(root, 0, document, pageCount, counter)
    }

    private fun readChildren(
        node: PDOutlineNode,
        depth: Int,
        document: PDDocument,
        pageCount: Int,
        counter: IntArray,
    ): List<PdfOutlineEntry> {
        val out = ArrayList<PdfOutlineEntry>()
        var child = runCatching { node.firstChild }.getOrNull()
        var guard = 0
        while (child != null && counter[0] < MAX_ENTRIES && guard++ < MAX_ENTRIES * 2) {
            val current = child
            val next = runCatching { current.nextSibling }.getOrNull()
            val pageIndex = resolvePageIndex(current, document, pageCount)
            if (pageIndex != null) {
                val rawTitle = runCatching { current.title }.getOrNull().orEmpty()
                val title = rawTitle.replace(Regex("\\s+"), " ").trim().ifBlank { "(Untitled)" }
                counter[0]++
                val children = if (depth < MAX_DEPTH - 1) {
                    readChildren(current, depth + 1, document, pageCount, counter)
                } else {
                    emptyList()
                }
                out.add(PdfOutlineEntry(title = title, pageIndex = pageIndex, children = children))
            }
            child = next
        }
        return out
    }

    private fun resolvePageIndex(item: PDOutlineItem, document: PDDocument, pageCount: Int): Int? {
        val page = runCatching { item.findDestinationPage(document) }.getOrNull()
        if (page != null) {
            val idx = runCatching { document.pages.indexOf(page) }.getOrDefault(-1)
            if (idx in 0 until pageCount) return idx
        }
        val dest = runCatching { item.destination }.getOrNull()
            ?: runCatching { (item.action as? PDActionGoTo)?.destination }.getOrNull()
        val pageDest = dest as? PDPageDestination ?: return null
        val num = runCatching { pageDest.retrievePageNumber() }.getOrDefault(-1)
        return if (num in 0 until pageCount) num else null
    }
}

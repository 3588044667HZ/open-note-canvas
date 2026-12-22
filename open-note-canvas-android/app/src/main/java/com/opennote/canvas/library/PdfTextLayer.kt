package com.opennote.canvas.library

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

/** Initializes PDFBox-Android resources once (fonts/cmaps/glyph lists live in the AAR assets). */
object PdfBoxResources {
    @Volatile
    private var initialized = false
    private val lock = Any()

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            PDFBoxResourceLoader.init(context.applicationContext)
            initialized = true
        }
    }
}

/** Shared PdfBox load settings so large PDFs keep only a bounded window in heap and spill to disk. */
object PdfBoxMemory {
    const val MAX_MAIN_MEMORY_BYTES = 24L * 1024L * 1024L
    const val CACHE_TEMP_DIR_NAME = "pdfbox-tmp"

    private val counter = AtomicLong(0L)

    fun cacheBaseDir(context: Context): File =
        File(context.applicationContext.cacheDir, CACHE_TEMP_DIR_NAME)

    fun defaultBaseDir(): File =
        File(System.getProperty("java.io.tmpdir") ?: ".", CACHE_TEMP_DIR_NAME)

    fun newTempDir(baseDir: File): File {
        runCatching { baseDir.mkdirs() }
        val dir = File(baseDir, "doc-${System.currentTimeMillis()}-${counter.incrementAndGet()}")
        runCatching { dir.mkdirs() }
        return dir
    }

    fun memorySetting(tempDir: File): MemoryUsageSetting {
        runCatching { tempDir.mkdirs() }
        return MemoryUsageSetting.setupMixed(MAX_MAIN_MEMORY_BYTES).setTempDir(tempDir)
    }

    fun deleteRecursively(dir: File?) {
        if (dir == null) return
        runCatching {
            if (dir.exists()) {
                dir.listFiles()?.forEach { child ->
                    if (child.isDirectory) deleteRecursively(child) else child.delete()
                }
                dir.delete()
            }
        }
    }
}

internal class BoundedLruCache<K, V>(private val maxEntries: Int) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val map = object : LinkedHashMap<K, V>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > maxEntries
    }

    val size: Int
        get() = map.size

    fun get(key: K): V? = map[key]

    fun put(key: K, value: V): V? = map.put(key, value)

    fun clear() = map.clear()
}

/** Extracted text layer of one page: displayed page size (points) and normalized fragments. */
data class PdfPageText(
    val pageIndex: Int,
    val displayWidthPt: Float,
    val displayHeightPt: Float,
    val rotation: Int,
    val fragments: List<TextFragment>,
)

/**
 * Text layer for one PDF. Reader sessions use the shared [PdfiumDocument] (no PdfBox load,
 * pages extracted lazily and cached). PdfBox-Android remains only as a fallback / JVM test
 * path via [open]/[openFile], with mixed-memory settings. All calls are synchronized.
 */
class PdfTextLayer private constructor(
    private val document: PDDocument?,
    private val tempDir: File?,
    private val pdfium: PdfiumDocument?,
) {
    private val lock = Any()
    private val cache = BoundedLruCache<Int, PdfPageText>(MAX_PAGE_CACHE)
    private var closed = false

    /** Returns cached text fragments for [index]; null when the page is invalid/unreadable. */
    fun page(index: Int): PdfPageText? = synchronized(lock) {
        if (closed) return null
        cache.get(index)?.let { return it }
        val engine = pdfium
        val extracted = if (engine != null) {
            runCatching { engine.textPage(index) }.getOrNull()
        } else {
            val doc = document ?: return null
            val pageCount = runCatching { doc.numberOfPages }.getOrDefault(0)
            if (index < 0 || index >= pageCount) return null
            runCatching { extractPage(doc, index) }.getOrNull()
        }
        if (extracted != null) {
            cache.put(index, extracted)
            return extracted
        }
        return null
    }

    fun pageCount(): Int = synchronized(lock) {
        if (closed) {
            0
        } else if (pdfium != null) {
            pdfium.pageCount
        } else {
            runCatching { document?.numberOfPages ?: 0 }.getOrDefault(0)
        }
    }

    fun outline(): List<PdfOutlineEntry> = synchronized(lock) {
        if (closed) return emptyList()
        val engine = pdfium
        if (engine != null) {
            return runCatching { engine.outline() }.getOrDefault(emptyList())
        }
        val doc = document ?: return emptyList()
        try {
            PdfOutline.parseDocument(doc)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            cache.clear()
            if (pdfium == null) {
                runCatching { document?.close() }
                PdfBoxMemory.deleteRecursively(tempDir)
            }
        }
    }

    companion object {
        const val MAX_PAGE_CACHE = 10

        /** Opens [file] for text extraction; returns null (degraded mode) on unsupported/failed PDFs. */
        fun open(context: Context, file: File): PdfTextLayer? {
            return try {
                PdfBoxResources.ensureInitialized(context)
                val tempDir = PdfBoxMemory.newTempDir(PdfBoxMemory.cacheBaseDir(context))
                openFile(file, tempDir)
            } catch (_: Throwable) {
                null
            }
        }

        /** Wraps an already-open PDFium document; the caller keeps ownership of [document]. */
        internal fun fromPdfium(document: PdfiumDocument): PdfTextLayer = PdfTextLayer(null, null, document)

        internal fun openFile(file: File, tempDir: File): PdfTextLayer? {
            val document = try {
                FileInputStream(file).use { input ->
                    PDDocument.load(input, PdfBoxMemory.memorySetting(tempDir))
                }
            } catch (_: Throwable) {
                PdfBoxMemory.deleteRecursively(tempDir)
                return null
            }
            return PdfTextLayer(document, tempDir, null)
        }

        internal fun extractPage(document: PDDocument, pageIndex: Int): PdfPageText? {
            if (pageIndex < 0 || pageIndex >= document.numberOfPages) return null
            val page = document.getPage(pageIndex)
            val crop = page.cropBox
            val cropW = crop.width
            val cropH = crop.height
            if (cropW <= 0f || cropH <= 0f) return null
            val rotation = PdfPageGeometry.normalizeRotation(page.rotation)
            val (displayW, displayH) = PdfPageGeometry.displaySize(cropW, cropH, rotation)

            val stripper = FragmentStripper(cropW, cropH, rotation)
            stripper.sortByPosition = true
            stripper.startPage = pageIndex + 1
            stripper.endPage = pageIndex + 1
            stripper.getText(document)

            return PdfPageText(
                pageIndex = pageIndex,
                displayWidthPt = displayW,
                displayHeightPt = displayH,
                rotation = rotation,
                fragments = stripper.fragments,
            )
        }
    }
}

/**
 * Collects one fragment per word chunk. TextPosition.getXDirAdj()/getYDirAdj() are in unrotated
 * crop-local points with top-left origin (y down); the glyph top is yDirAdj - heightDir (yDirAdj
 * is the baseline). PdfPageGeometry then applies the page /Rotate to match the PdfRenderer bitmap.
 */
private class FragmentStripper(
    private val cropWidthPt: Float,
    private val cropHeightPt: Float,
    private val pageRotation: Int,
) : PDFTextStripper() {
    val fragments = ArrayList<TextFragment>()
    private var totalChars = 0

    override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty() || textPositions.isNullOrEmpty()) return

        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var any = false
        for (tp in textPositions) {
            val x = tp.xDirAdj
            val baseline = tp.yDirAdj
            val h = tp.heightDir
            val w = tp.widthDirAdj
            if (!x.isFinite() || !baseline.isFinite()) continue
            // PDFBox's heightDir is roughly half an em; approximate the visual glyph box around
            // the baseline so selection/highlight boxes cover the rendered text.
            val fontPt = tp.fontSizeInPt.toFloat()
            val em = when {
                fontPt.isFinite() && fontPt > 0f -> fontPt
                h.isFinite() && h > 0f -> h * 2f
                else -> 0f
            }
            if (em <= 0f) continue
            val width = if (w.isFinite() && w > 0f) w else em * 0.5f
            val left = min(x, x + width)
            val right = max(x, x + width)
            val top = baseline - em * 1.05f
            val bottom = baseline + em * 0.25f
            minX = min(minX, left)
            maxX = max(maxX, right)
            minY = min(minY, top)
            maxY = max(maxY, bottom)
            any = true
        }
        if (!any) return
        if (fragments.size >= MAX_FRAGMENTS_PER_PAGE) return

        val rect = PdfPageGeometry.mapRectToNormalized(
            minX,
            minY,
            maxX,
            maxY,
            cropWidthPt,
            cropHeightPt,
            pageRotation,
        ) ?: return
        val clean = raw.replace(Regex("\\s+"), " ").trim()
        if (clean.isNotEmpty() && totalChars + clean.length <= MAX_CHARS_PER_PAGE) {
            fragments.add(TextFragment(clean, rect))
            totalChars += clean.length
        }
    }

    companion object {
        const val MAX_FRAGMENTS_PER_PAGE = 4000
        const val MAX_CHARS_PER_PAGE = 50_000
    }
}

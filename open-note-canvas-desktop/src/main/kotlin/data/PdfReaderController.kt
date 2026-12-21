package data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.opennote.canvas.core.AnnotationKinds
import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.LibraryAnnotation
import com.opennote.canvas.core.LibraryApi
import com.opennote.canvas.core.LibraryFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import kotlin.math.abs

const val PDF_CONTENT_CHANGED_MESSAGE =
    "File content has been updated on the server. Please go back and refresh the library; annotations are disabled for this stale view."

const val THUMBNAIL_MAX_CONCURRENT = 3
const val THUMBNAIL_CACHE_LIMIT = 160
const val THUMBNAIL_KEEP_RADIUS = 6

enum class PdfReaderTool(val label: String) {
    HIGHLIGHT("Highlighter"),
    UNDERLINE("Underline"),
    STRIKEOUT("Strikeout"),
    PEN("Pen"),
    NOTE("Note"),
    ERASER("Eraser"),
    PAN("Pan"),
}

enum class ReaderLoadState { LOADING, READY, ERROR }

/**
 * State + coroutines for the Cloud Library PDF annotation reader (desktop).
 * Network/IO work runs on Dispatchers.IO through [CloudLibraryController.readerApi].
 */
class PdfReaderController(
    private val cloud: CloudLibraryController,
    val file: LibraryFile,
    val initialPage: Int? = null,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var progressSha: String = file.sha256

    private var loadJob: Job? = null
    private var renderJob: Job? = null
    private var textJob: Job? = null
    private var annotationsJob: Job? = null
    private var exportJob: Job? = null
    private var outlineJob: Job? = null
    private var renderGen = 0
    private var textGen = 0
    private var annGen = 0
    private var outlineGen = 0
    private var thumbGen = 0

    private val thumbnails = mutableStateMapOf<Int, ImageBitmap>()
    private val thumbnailFailures = mutableStateMapOf<Int, Boolean>()
    private val thumbnailJobs = mutableMapOf<Int, Job>()
    private val thumbnailQueue = ArrayDeque<Int>()
    private var viewportWidthPx = 0f
    private var viewportHeightPx = 0f

    private var pdfDoc: PdfDocument? = null
    private var textLayer: PdfTextLayer? = null
    private var tmpFile: File? = null

    var loadState by mutableStateOf(ReaderLoadState.LOADING)
    var loadProgress by mutableStateOf<String?>(null)
    var loadError by mutableStateOf<String?>(null)
    var reloadKey by mutableStateOf(0)

    var pageCount by mutableStateOf(0)
    var pageIndex by mutableStateOf(0)
    var pageGeometry by mutableStateOf(PdfPageGeometry(612f, 792f))
    var bitmap by mutableStateOf<ImageBitmap?>(null)
    var rendering by mutableStateOf(false)
    var renderError by mutableStateOf<String?>(null)

    var zoom by mutableStateOf(READER_MIN_ZOOM)
        private set
    var pan by mutableStateOf(PanOffset.Zero)
        private set

    var outline by mutableStateOf<List<PdfOutlineEntry>>(emptyList())
    var outlineLoading by mutableStateOf(false)

    var textLoading by mutableStateOf(false)
    var textExtractionError by mutableStateOf<String?>(null)
    var fragments by mutableStateOf<List<TextFragment>>(emptyList())

    var annotationsLoading by mutableStateOf(false)
    var annotationsError by mutableStateOf<String?>(null)
    var annotations by mutableStateOf<List<LibraryAnnotation>>(emptyList())
    var annotationsLoaded by mutableStateOf(false)
    var contentChanged by mutableStateOf(false)
    var pendingOps by mutableStateOf(0)
    var bookmarkBusy by mutableStateOf(false)

    var tool by mutableStateOf(PdfReaderTool.HIGHLIGHT)
    var colorHex by mutableStateOf(DEFAULT_ANNOTATION_COLOR)
    var message by mutableStateOf<String?>(null)
    var errorMessage by mutableStateOf<String?>(null)

    var downloading by mutableStateOf(false)
    var downloadStatus by mutableStateOf<String?>(null)

    var exporting by mutableStateOf(false)

    val saving: Boolean get() = pendingOps > 0

    val canZoomIn: Boolean get() = zoom < READER_MAX_ZOOM - 1e-4f
    val canZoomOut: Boolean get() = zoom > READER_MIN_ZOOM + 1e-4f
    val canPan: Boolean get() = canPanAtZoom(zoom) && pan != PanOffset.Zero

    val canAnnotate: Boolean
        get() = loadState == ReaderLoadState.READY &&
            annotationsLoaded && !annotationsLoading && !contentChanged && annotationsError == null

    private val history = AnnotationHistory(ANNOTATION_HISTORY_LIMIT)
    var historyVersion by mutableStateOf(0)
        private set

    val canUndo: Boolean
        get() {
            historyVersion
            return canAnnotate && !saving && history.canUndo
        }

    val canRedo: Boolean
        get() {
            historyVersion
            return canAnnotate && !saving && history.canRedo
        }

    val historyUndoSize: Int
        get() {
            historyVersion
            return history.undoSize
        }

    val historyRedoSize: Int
        get() {
            historyVersion
            return history.redoSize
        }

    val currentBookmark: LibraryAnnotation?
        get() = annotations.firstOrNull { it.kind == AnnotationKinds.BOOKMARK && it.pageIndex == pageIndex }

    fun reload() {
        reloadKey += 1
    }

    fun load() {
        loadJob?.cancel()
        loadJob = scope.launch { doLoad() }
    }

    private fun releaseDocument() {
        renderJob?.cancel()
        textJob?.cancel()
        annotationsJob?.cancel()
        outlineJob?.cancel()
        renderGen++
        textGen++
        annGen++
        outlineGen++
        thumbGen++
        thumbnailJobs.values.forEach { runCatching { it.cancel() } }
        thumbnailJobs.clear()
        thumbnailQueue.clear()
        thumbnails.clear()
        thumbnailFailures.clear()
        rendering = false
        textLoading = false
        annotationsLoading = false
        outlineLoading = false
        outline = emptyList()
        runCatching { pdfDoc?.close() }
        pdfDoc = null
        textLayer = null
        runCatching { if (tmpFile?.exists() == true) tmpFile?.delete() }
        tmpFile = null
    }

    private suspend fun doLoad() {
        loadState = ReaderLoadState.LOADING
        loadProgress = null
        loadError = null
        renderError = null
        message = null
        errorMessage = null
        bitmap = null
        fragments = emptyList()
        textExtractionError = null
        annotations = emptyList()
        annotationsError = null
        annotationsLoaded = false
        contentChanged = false
        annotationsLoading = false
        pendingOps = 0
        bookmarkBusy = false
        clearHistory()
        pageIndex = 0
        pageCount = 0
        progressSha = file.sha256
        zoom = READER_MIN_ZOOM
        pan = PanOffset.Zero
        releaseDocument()

        var openedDoc: PdfDocument? = null
        var createdTmp: File? = null
        try {
            cloud.recordOpenQuietly(file.id)
            loadProgress = "Downloading PDF…"
            val dir = cloud.app.paths.tmpDir.apply { mkdirs() }
            val tmp = File.createTempFile("onc-library-reader-", ".pdf", dir)
            createdTmp = tmp
            tmpFile = tmp
            var lastTick = 0L
            cloud.downloadPreviewTemp(file.id, tmp) { done, total ->
                val now = System.currentTimeMillis()
                if (now - lastTick >= 80 || (total > 0 && done >= total)) {
                    lastTick = now
                    val txt = if (total > 0) "Downloading PDF… ${done * 100 / total}%" else "Downloading PDF… ${formatCloudSize(done)}"
                    scope.launch { loadProgress = txt }
                }
            }
            loadProgress = "Opening PDF…"
            val doc = PdfDocument.open(tmp, keepFile = false)
            openedDoc = doc
            tmpFile = null
            val layer = PdfTextLayer(doc)
            runCatching { layer.prepare() }
            pdfDoc = doc
            textLayer = layer
            val total = doc.pageCount
            val store = cloud.app.activityStore
            val startIndex = store.savedPageFor(file, initialPage, total)
            pageCount = total
            pageIndex = startIndex
            pageGeometry = layer.geometryFor(startIndex) ?: PdfPageGeometry(612f, 792f)
            store.recordReadingOpen(file, pageIndex = startIndex, pageCount = total)
            loadState = ReaderLoadState.READY
            loadProgress = null
            renderCurrent()
            loadTextForPage(startIndex)
            loadAnnotations()
            loadOutline()
        } catch (e: CancellationException) {
            if (loadState != ReaderLoadState.READY) {
                runCatching { openedDoc?.close() }
                runCatching { createdTmp?.delete() }
            }
            throw e
        } catch (e: Throwable) {
            runCatching { openedDoc?.close() }
            runCatching { if (createdTmp?.exists() == true) createdTmp?.delete() }
            tmpFile = null
            pdfDoc = null
            textLayer = null
            loadError = cloud.handleApiError(e)
            loadState = ReaderLoadState.ERROR
            loadProgress = null
        }
    }

    // ------------------------------------------------------------- rendering

    fun renderCurrent() {
        startRender(debounceMs = 0L)
    }

    /**
     * Renders the current page at the resolution implied by [zoom]. A new generation number
     * invalidates any older render (its result is discarded when it returns late).
     */
    private fun startRender(debounceMs: Long) {
        val doc = pdfDoc ?: return
        renderJob?.cancel()
        val gen = ++renderGen
        val idx = pageIndex
        val spec = readerRenderSpec(zoom)
        rendering = true
        renderError = null
        renderJob = scope.launch {
            try {
                if (debounceMs > 0L) delay(debounceMs)
                val bmp = doc.renderPage(
                    pageIndex = idx,
                    targetWidthPx = spec.targetWidthPx,
                    maxDimensionPx = spec.maxDimensionPx,
                    maxPixels = spec.maxPixels,
                )
                if (gen == renderGen && idx == pageIndex) bitmap = bmp
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen == renderGen) renderError = "Page render failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                if (gen == renderGen) rendering = false
            }
        }
    }

    // ------------------------------------------------------------ zoom and pan

    /** Viewport size in pixels of the page stage; used to clamp panning. */
    fun updateViewport(width: Float, height: Float) {
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return
        if (viewportWidthPx == width && viewportHeightPx == height) return
        val next = resizeReaderViewport(
            ReaderViewportState(viewportWidthPx, viewportHeightPx, zoom, pan),
            width,
            height,
            pageGeometry.widthPt,
            pageGeometry.heightPt,
        )
        viewportWidthPx = next.viewportWidth
        viewportHeightPx = next.viewportHeight
        pan = next.pan
    }

    private fun clampPanNow(value: PanOffset): PanOffset =
        clampPan(value, viewportWidthPx, viewportHeightPx, pageGeometry.widthPt, pageGeometry.heightPt, zoom)

    fun applyZoom(value: Float) {
        if (loadState != ReaderLoadState.READY) return
        val next = clampReaderZoom(value)
        if (next == zoom) return
        zoom = next
        pan = if (next <= READER_MIN_ZOOM) PanOffset.Zero else clampPanNow(pan)
        startRender(debounceMs = READER_ZOOM_RENDER_DEBOUNCE_MS)
    }

    fun zoomIn() {
        applyZoom(zoomInReader(zoom))
    }

    fun zoomOut() {
        applyZoom(zoomOutReader(zoom))
    }

    /** Resets to whole-page fit (zoom=1, pan=0) and re-renders at fit resolution. */
    fun resetZoom() {
        if (loadState != ReaderLoadState.READY) return
        if (zoom == READER_MIN_ZOOM && pan == PanOffset.Zero) return
        zoom = READER_MIN_ZOOM
        pan = PanOffset.Zero
        startRender(debounceMs = 0L)
    }

    fun applyPan(value: PanOffset) {
        val clamped = clampPanNow(value)
        if (clamped != pan) pan = clamped
    }

    /** Pans by a viewport-pixel delta (clamped; no effect at fit zoom). */
    fun panBy(dx: Float, dy: Float) {
        if (!canPanAtZoom(zoom)) return
        if (!dx.isFinite() || !dy.isFinite()) return
        applyPan(PanOffset(pan.x + dx, pan.y + dy))
    }

    // ------------------------------------------------------------------ outline

    private fun loadOutline() {
        val doc = pdfDoc ?: return
        outlineJob?.cancel()
        val gen = ++outlineGen
        outline = emptyList()
        outlineLoading = true
        outlineJob = scope.launch {
            try {
                val parsed = runCatching { doc.withDocument { d -> parsePdfOutline(d) } }.getOrElse { emptyList() }
                if (gen == outlineGen) outline = parsed
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen == outlineGen) outline = emptyList()
            } finally {
                if (gen == outlineGen) outlineLoading = false
            }
        }
    }

    // --------------------------------------------------------------- thumbnails

    /** Cached thumbnail for [index], or null when not generated yet / failed. */
    fun thumbnailFor(index: Int): ImageBitmap? = thumbnails[index]

    fun thumbnailFailedFor(index: Int): Boolean = thumbnailFailures[index] == true

    /**
     * Requests [index]'s thumbnail lazily (deduplicated, bounded concurrency, serialized by the
     * document mutex). Results are cached until the document is released.
     */
    fun requestThumbnail(index: Int) {
        if (pdfDoc == null) return
        if (index !in 0 until pageCount) return
        if (thumbnails.containsKey(index) || thumbnailFailures.containsKey(index)) return
        if (thumbnailJobs.containsKey(index) || thumbnailQueue.contains(index)) return
        thumbnailQueue.addLast(index)
        pumpThumbnailQueue()
    }

    private fun pumpThumbnailQueue() {
        val doc = pdfDoc ?: return
        while (thumbnailJobs.size < THUMBNAIL_MAX_CONCURRENT && thumbnailQueue.isNotEmpty()) {
            val idx = thumbnailQueue.removeFirst()
            if (thumbnails.containsKey(idx) || thumbnailFailures.containsKey(idx) || thumbnailJobs.containsKey(idx)) continue
            val gen = thumbGen
            val job = scope.launch {
                try {
                    val bmp = doc.renderThumbnail(idx)
                    if (gen == thumbGen) {
                        storeThumbnail(idx, bmp)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (gen == thumbGen) thumbnailFailures[idx] = true
                } finally {
                    if (gen == thumbGen) {
                        thumbnailJobs.remove(idx)
                        pumpThumbnailQueue()
                    }
                }
            }
            thumbnailJobs[idx] = job
        }
    }

    private fun storeThumbnail(index: Int, bmp: ImageBitmap) {
        if (thumbnailFailures.containsKey(index)) thumbnailFailures.remove(index)
        if (thumbnails.size >= THUMBNAIL_CACHE_LIMIT) {
            val victim = thumbnails.keys
                .filter { abs(it - pageIndex) > THUMBNAIL_KEEP_RADIUS }
                .maxByOrNull { abs(it - pageIndex) }
            if (victim != null) thumbnails.remove(victim)
        }
        thumbnails[index] = bmp
    }

    private fun loadTextForPage(index: Int) {
        val layer = textLayer ?: return
        textJob?.cancel()
        val gen = ++textGen
        textLoading = true
        textJob = scope.launch {
            try {
                val list = layer.fragments(index)
                if (gen == textGen && index == pageIndex) {
                    fragments = list
                    textExtractionError = null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen == textGen && index == pageIndex) {
                    fragments = emptyList()
                    textExtractionError = "Text selection unavailable for this page (${e.message ?: e.javaClass.simpleName}). Reading, ink, notes and bookmarks still work."
                }
            } finally {
                if (gen == textGen) textLoading = false
            }
        }
    }

    fun goToPage(index: Int) {
        if (loadState != ReaderLoadState.READY || pageCount <= 0) return
        val idx = index.coerceIn(0, pageCount - 1)
        if (idx == pageIndex) return
        pageIndex = idx
        cloud.app.activityStore.updatePdfProgress(file.id, progressSha, idx, pageCount)
        zoom = READER_MIN_ZOOM
        pan = PanOffset.Zero
        bitmap = null
        renderError = null
        fragments = emptyList()
        textExtractionError = null
        pageGeometry = textLayer?.geometryFor(idx) ?: pageGeometry
        renderCurrent()
        loadTextForPage(idx)
    }

    fun nextPage() = goToPage(pageIndex + 1)

    fun previousPage() = goToPage(pageIndex - 1)

    // ----------------------------------------------------------- annotations

    fun loadAnnotations() {
        if (annotationsLoading || saving) return
        val gen = ++annGen
        annotationsLoading = true
        annotationsError = null
        clearHistory()
        annotationsJob = scope.launch {
            try {
                val res = cloud.readerApi { b, t -> LibraryApi.annotations(b, t, file.id) }
                if (gen != annGen) return@launch
                if (res.sha256.isNotBlank() && res.sha256 != file.sha256) {
                    contentChanged = true
                    annotations = emptyList()
                    annotationsError = null
                    message = null
                    errorMessage = null
                    if (res.sha256 != progressSha) {
                        progressSha = res.sha256
                        if (pageIndex != 0) {
                            goToPage(0)
                        } else {
                            cloud.app.activityStore.updatePdfProgress(file.id, progressSha, 0, pageCount)
                        }
                    }
                } else {
                    contentChanged = false
                    annotations = sortedAnnotations(res.annotations)
                    annotationsError = null
                }
                annotationsLoaded = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen == annGen) {
                    annotationsError = cloud.handleApiError(e)
                    annotationsLoaded = true
                }
            } finally {
                if (gen == annGen) annotationsLoading = false
            }
        }
    }

    private fun blockEditMessage(): String? = when {
        contentChanged -> PDF_CONTENT_CHANGED_MESSAGE
        loadState != ReaderLoadState.READY -> "The PDF is not ready yet."
        saving -> "Another annotation change is still in progress. Please wait."
        !annotationsLoaded || annotationsLoading -> "Annotations are still loading. Please try again."
        annotationsError != null -> "Annotations could not be loaded. Use Retry annotations before editing."
        else -> null
    }

    private fun reportBlocked(blocked: String) {
        if (contentChanged) message = blocked else errorMessage = blocked
    }

    private fun clearHistory() {
        history.clear()
        historyVersion++
    }

    private fun pushHistory(action: AnnotationAction) {
        history.push(action)
        historyVersion++
    }

    private fun replaceAnnotation(saved: LibraryAnnotation) {
        annotations = sortedAnnotations(annotations.filterNot { it.id == saved.id } + saved)
        annotationsError = null
    }

    private fun handleAnnotationFailure(e: Throwable) {
        if (e is ApiException && (e.code == ApiCode.CONFLICT || e.httpStatus == 409)) {
            val serverMsg = e.message?.takeIf { it.isNotBlank() } ?: "Conflict"
            errorMessage = "Conflict (409): $serverMsg. Refresh annotations and try again."
            return
        }
        if (e is ApiException && (e.code == ApiCode.NOT_FOUND || e.httpStatus == 404)) {
            errorMessage = "File or annotation was not found (404). It may have been deleted or replaced; go back and refresh the library."
            return
        }
        errorMessage = cloud.handleApiError(e)
    }

    private suspend fun saveAnnotationDto(
        base: String,
        token: String,
        a: LibraryAnnotation,
        rev: Int?,
        note: String = a.note,
    ): LibraryAnnotation = LibraryApi.saveAnnotation(
        baseUrl = base,
        token = token,
        id = a.id,
        fileId = a.fileId,
        sha256 = a.sha256,
        kind = a.kind,
        pageIndex = a.pageIndex,
        anchor = a.anchor,
        quote = a.quote,
        note = note,
        color = a.color,
        opacity = a.opacity,
        width = a.width,
        rev = rev,
    )

    private fun saveNew(
        kind: String,
        page: Int,
        anchor: JsonObject,
        quote: String = "",
        note: String = "",
        opacity: Double = DEFAULT_ANNOTATION_OPACITY,
        width: Double = DEFAULT_ANNOTATION_WIDTH,
        onComplete: (() -> Unit)? = null,
    ) {
        val blocked = blockEditMessage()
        if (blocked != null) {
            reportBlocked(blocked)
            onComplete?.invoke()
            return
        }
        val id = newAnnotationId()
        val color = colorHex
        pendingOps++
        errorMessage = null
        scope.launch {
            try {
                val saved = cloud.readerApi { b, t ->
                    LibraryApi.saveAnnotation(
                        baseUrl = b,
                        token = t,
                        id = id,
                        fileId = file.id,
                        sha256 = file.sha256,
                        kind = kind,
                        pageIndex = page,
                        anchor = anchor,
                        quote = quote,
                        note = note,
                        color = color,
                        opacity = opacity,
                        width = width,
                        rev = null,
                    )
                }
                annotations = sortedAnnotations(annotations.filterNot { it.id == saved.id } + saved)
                annotationsError = null
                pushHistory(AnnotationAction.Create(saved))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                handleAnnotationFailure(e)
            } finally {
                pendingOps--
                onComplete?.invoke()
            }
        }
    }

    fun createTextAnnotation(selectionTool: PdfReaderTool, selection: PdfRect) {
        val blocked = blockEditMessage()
        if (blocked != null) {
            reportBlocked(blocked)
            return
        }
        val kind = when (selectionTool) {
            PdfReaderTool.HIGHLIGHT -> AnnotationKinds.HIGHLIGHT
            PdfReaderTool.UNDERLINE -> AnnotationKinds.UNDERLINE
            PdfReaderTool.STRIKEOUT -> AnnotationKinds.STRIKEOUT
            else -> return
        }
        if (textExtractionError != null) {
            message = "Text selection is unavailable for this PDF. You can still read, draw ink, add notes and bookmarks."
            return
        }
        if (textLoading) {
            message = "Text layer is still loading. Please try again."
            return
        }
        val sel = selectTextFragments(fragments, selection)
        if (sel.rects.isEmpty() || sel.quote.isBlank()) {
            message = "No text selected. Drag across text to create an annotation."
            return
        }
        val opacity = if (kind == AnnotationKinds.HIGHLIGHT) HIGHLIGHT_OPACITY else DEFAULT_ANNOTATION_OPACITY
        saveNew(
            kind = kind,
            page = pageIndex,
            anchor = rectsAnchor(sel.rects),
            quote = sel.quote,
            opacity = opacity,
            width = DEFAULT_ANNOTATION_WIDTH,
        )
    }

    fun createInkAnnotation(rawPoints: List<NormPoint>) {
        val blocked = blockEditMessage()
        if (blocked != null) {
            reportBlocked(blocked)
            return
        }
        val pts = processInkStroke(rawPoints)
        if (pts.size < 2) {
            message = "Stroke too short to save."
            return
        }
        saveNew(
            kind = AnnotationKinds.INK,
            page = pageIndex,
            anchor = inkAnchor(pts),
            opacity = DEFAULT_ANNOTATION_OPACITY,
            width = DEFAULT_ANNOTATION_WIDTH,
        )
    }

    fun createNote(page: Int, x: Float, y: Float, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val blocked = blockEditMessage()
        if (blocked != null) {
            reportBlocked(blocked)
            return
        }
        val p = normPoint(x, y)
        saveNew(
            kind = AnnotationKinds.NOTE,
            page = page.coerceIn(0, (pageCount - 1).coerceAtLeast(0)),
            anchor = noteAnchor(p.x, p.y),
            note = clean,
            opacity = DEFAULT_ANNOTATION_OPACITY,
            width = DEFAULT_ANNOTATION_WIDTH,
        )
    }

    fun deleteAnnotation(a: LibraryAnnotation, onComplete: (() -> Unit)? = null) {
        val blocked = blockEditMessage()
        if (blocked != null) {
            reportBlocked(blocked)
            onComplete?.invoke()
            return
        }
        pendingOps++
        errorMessage = null
        scope.launch {
            try {
                cloud.readerApi { b, t -> LibraryApi.deleteAnnotation(b, t, a.id) }
                annotations = annotations.filterNot { it.id == a.id }
                pushHistory(AnnotationAction.Delete(a))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                handleAnnotationFailure(e)
            } finally {
                pendingOps--
                onComplete?.invoke()
            }
        }
    }

    fun toggleBookmark() {
        val blocked = blockEditMessage()
        if (blocked != null) {
            reportBlocked(blocked)
            return
        }
        if (bookmarkBusy) return
        val existing = currentBookmark
        bookmarkBusy = true
        if (existing != null) {
            deleteAnnotation(existing) { bookmarkBusy = false }
        } else {
            saveNew(
                kind = AnnotationKinds.BOOKMARK,
                page = pageIndex,
                anchor = bookmarkAnchor(),
                opacity = DEFAULT_ANNOTATION_OPACITY,
                width = DEFAULT_ANNOTATION_WIDTH,
            ) { bookmarkBusy = false }
        }
    }

    fun clearAll() {
        val blocked = blockEditMessage()
        if (blocked != null) {
            reportBlocked(blocked)
            return
        }
        pendingOps++
        errorMessage = null
        scope.launch {
            try {
                val res = cloud.readerApi { b, t -> LibraryApi.clearAnnotations(b, t, file.id) }
                annotations = emptyList()
                clearHistory()
                message = if (res.removed > 0) "Cleared ${res.removed} annotation(s)." else "No annotations to clear."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                handleAnnotationFailure(e)
            } finally {
                pendingOps--
            }
        }
    }

    fun updateNoteText(note: LibraryAnnotation, newText: String) {
        val blocked = blockEditMessage()
        if (blocked != null) {
            reportBlocked(blocked)
            return
        }
        if (note.kind != AnnotationKinds.NOTE) return
        val clean = newText.trim()
        if (clean.isEmpty()) {
            message = "Note text cannot be empty."
            return
        }
        val current = annotations.firstOrNull { it.id == note.id }
        if (current == null) {
            message = "Note no longer exists. Refresh annotations."
            return
        }
        if (current.kind != AnnotationKinds.NOTE) return
        if (clean == current.note) return
        pendingOps++
        errorMessage = null
        scope.launch {
            try {
                val saved = cloud.readerApi { b, t -> saveAnnotationDto(b, t, current, current.rev, clean) }
                replaceAnnotation(saved)
                pushHistory(AnnotationAction.EditNote(current.id, current.note, clean))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                handleAnnotationFailure(e)
            } finally {
                pendingOps--
            }
        }
    }

    fun eraseAt(x: Float, y: Float) {
        val blocked = blockEditMessage()
        if (blocked != null) {
            reportBlocked(blocked)
            return
        }
        val p = normPoint(x, y)
        val geom = pageGeometry
        val pageAnns = annotations.filter { it.pageIndex == pageIndex }
        val hit = eraseHitTest(p, pageAnns, geom.widthPt, geom.heightPt)
        if (hit == null) {
            message = "No annotation at this position."
            return
        }
        deleteAnnotation(hit)
    }

    fun undo() {
        val blocked = blockEditMessage()
        if (blocked != null) {
            reportBlocked(blocked)
            return
        }
        val action = history.peekUndo() ?: return
        pendingOps++
        errorMessage = null
        scope.launch {
            try {
                if (applyUndo(action)) {
                    history.commitUndo()
                    historyVersion++
                } else {
                    errorMessage = "Could not undo: the annotation is no longer available. Refresh annotations."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                handleAnnotationFailure(e)
            } finally {
                pendingOps--
            }
        }
    }

    fun redo() {
        val blocked = blockEditMessage()
        if (blocked != null) {
            reportBlocked(blocked)
            return
        }
        val action = history.peekRedo() ?: return
        pendingOps++
        errorMessage = null
        scope.launch {
            try {
                if (applyRedo(action)) {
                    history.commitRedo()
                    historyVersion++
                } else {
                    errorMessage = "Could not redo: the annotation is no longer available. Refresh annotations."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                handleAnnotationFailure(e)
            } finally {
                pendingOps--
            }
        }
    }

    private suspend fun applyUndo(action: AnnotationAction): Boolean = when (action) {
        is AnnotationAction.Create -> {
            cloud.readerApi { b, t -> LibraryApi.deleteAnnotation(b, t, action.snapshot.id) }
            annotations = annotations.filterNot { it.id == action.snapshot.id }
            true
        }
        is AnnotationAction.Delete -> {
            val saved = cloud.readerApi { b, t -> saveAnnotationDto(b, t, action.snapshot, rev = null) }
            replaceAnnotation(saved)
            true
        }
        is AnnotationAction.EditNote -> {
            val cur = annotations.firstOrNull { it.id == action.id }
            if (cur == null) {
                false
            } else {
                val saved = cloud.readerApi { b, t -> saveAnnotationDto(b, t, cur, rev = cur.rev, note = action.beforeNote) }
                replaceAnnotation(saved)
                true
            }
        }
    }

    private suspend fun applyRedo(action: AnnotationAction): Boolean = when (action) {
        is AnnotationAction.Create -> {
            val saved = cloud.readerApi { b, t -> saveAnnotationDto(b, t, action.snapshot, rev = null) }
            replaceAnnotation(saved)
            true
        }
        is AnnotationAction.Delete -> {
            cloud.readerApi { b, t -> LibraryApi.deleteAnnotation(b, t, action.snapshot.id) }
            annotations = annotations.filterNot { it.id == action.snapshot.id }
            true
        }
        is AnnotationAction.EditNote -> {
            val cur = annotations.firstOrNull { it.id == action.id }
            if (cur == null) {
                false
            } else {
                val saved = cloud.readerApi { b, t -> saveAnnotationDto(b, t, cur, rev = cur.rev, note = action.afterNote) }
                replaceAnnotation(saved)
                true
            }
        }
    }

    // --------------------------------------------------------------- download

    fun startDownload(dest: File) {
        if (downloading) return
        downloading = true
        downloadStatus = "Downloading…"
        scope.launch {
            try {
                var lastTick = 0L
                cloud.downloadForPreview(file, dest) { done, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastTick >= 80 || (total > 0 && done >= total)) {
                        lastTick = now
                        val msg = if (total > 0) "Downloading… ${done * 100 / total}%" else "Downloading… ${formatCloudSize(done)}"
                        scope.launch { downloadStatus = msg }
                    }
                }
                downloadStatus = "Saved to ${dest.absolutePath}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                downloadStatus = "Download failed: ${cloud.handleApiError(e)}"
            } finally {
                downloading = false
            }
        }
    }

    // -------------------------------------------------------------- export

    /** Returns why export is currently blocked, or null when the loaded PDF + annotations can be exported. */
    fun exportBlockedMessage(): String? = when {
        contentChanged -> PDF_CONTENT_CHANGED_MESSAGE
        loadState != ReaderLoadState.READY ->
            if (loadError != null) "The PDF could not be loaded. Please retry before exporting." else "The PDF is not ready yet."
        exporting -> "An export is already in progress."
        !annotationsLoaded || annotationsLoading -> "Annotations are still loading. Please try again."
        annotationsError != null -> "Annotations could not be loaded. Use Retry annotations before exporting."
        else -> null
    }

    /** Exports the loaded PDF plus the currently loaded annotations to [dest] on a background thread. */
    fun exportAnnotatedPdfTo(dest: File) {
        if (exporting) return
        val blocked = exportBlockedMessage()
        if (blocked != null) {
            if (contentChanged) message = blocked else errorMessage = blocked
            return
        }
        val doc = pdfDoc
        if (doc == null) {
            errorMessage = "The PDF is not ready yet."
            return
        }
        val snapshot = annotations.toList()
        exporting = true
        errorMessage = null
        exportJob = scope.launch {
            try {
                val inputBytes = doc.sourceBytes()
                withContext(Dispatchers.IO) {
                    exportAnnotatedPdf(inputBytes, snapshot, dest)
                }
                message = "Annotated PDF saved to ${dest.absolutePath}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                errorMessage = "Export failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                exporting = false
            }
        }
    }

    fun close() {
        loadJob?.cancel()
        exportJob?.cancel()
        clearHistory()
        scope.cancel()
        releaseDocument()
    }
}

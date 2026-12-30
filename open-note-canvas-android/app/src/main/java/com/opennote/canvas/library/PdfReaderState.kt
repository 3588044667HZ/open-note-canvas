package com.opennote.canvas.library

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.opennote.canvas.core.AnnotationKinds
import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.LibraryAnnotation
import com.opennote.canvas.core.LibraryAnnotationDeleteResult
import com.opennote.canvas.core.LibraryAnnotationsClearResult
import com.opennote.canvas.core.LibraryAnnotationsResult
import com.opennote.canvas.core.LibraryFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicLong

enum class TextLayerStatus { LOADING, READY, UNAVAILABLE }

enum class PdfPanelTab(val label: String) {
    ANNOTATIONS("Annotations"),
    PAGES("Pages"),
    OUTLINE("Outline"),
}

data class PdfReaderUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val loadProgress: Float? = null,
    val pageCount: Int = 0,
    val pageIndex: Int = 0,
    val bitmap: Bitmap? = null,
    val pageLoading: Boolean = false,
    val pageError: String? = null,
    val pageWidthPt: Float = 1f,
    val pageHeightPt: Float = 1f,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val outline: List<PdfOutlineEntry> = emptyList(),
    val outlineLoading: Boolean = false,
    val thumbnails: Map<Int, Bitmap> = emptyMap(),
    val thumbnailFailed: Set<Int> = emptySet(),
    val panelTab: PdfPanelTab = PdfPanelTab.ANNOTATIONS,
    val annotations: List<LibraryAnnotation> = emptyList(),
    val annotationsLoading: Boolean = false,
    val annotationsError: String? = null,
    val annotationsLoaded: Boolean = false,
    val shaMismatch: Boolean = false,
    val tool: PdfReaderTool = PdfReaderTool.HIGHLIGHT,
    val lastTool: PdfReaderTool = PdfReaderTool.HIGHLIGHT,
    val color: String = PdfAnnotationPalette.DEFAULT_COLOR,
    val strokeWidth: Float = PdfStrokeWidths.DEFAULT,
    val panelOpen: Boolean = false,
    val textLayerStatus: TextLayerStatus = TextLayerStatus.LOADING,
    val textFragments: List<TextFragment> = emptyList(),
    val savingCount: Int = 0,
    val bookmarkBusy: Boolean = false,
    val deletingIds: Set<String> = emptySet(),
    val clearing: Boolean = false,
    val annotationOpBusy: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val notice: String? = null,
    val exporting: Boolean = false,
    val exportNotice: String? = null,
    val exportError: String? = null,
    val pageEditNotice: String? = null,
)

/**
 * State holder for the PDF annotation reader (Compose mutableStateOf + own coroutine scope).
 * Network calls are routed through CloudLibraryState helpers (core LibraryApi + 401 -> unpair);
 * PDF download/render and PdfBox text extraction all run on [io].
 */
class PdfReaderState(
    private val context: Context,
    val file: LibraryFile,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val downloadPdf: suspend (onProgress: (Long, Long) -> Unit) -> File,
    private val fetchAnnotations: suspend () -> LibraryAnnotationsResult,
    private val saveAnnotationRemote: suspend (
        id: String,
        kind: String,
        pageIndex: Int,
        anchor: JsonObject,
        quote: String,
        note: String,
        color: String,
        opacity: Double,
        width: Double,
        rev: Int?,
    ) -> LibraryAnnotation,
    private val deleteAnnotationRemote: suspend (id: String) -> LibraryAnnotationDeleteResult,
    private val clearAnnotationsRemote: suspend () -> LibraryAnnotationsClearResult,
    private val onToast: (String) -> Unit,
    private val initialPage: Int = 0,
    private val onPageChanged: (Int, Int) -> Unit = { _, _ -> },
) {
    var ui by mutableStateOf(PdfReaderUiState())
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var closed = false

    private var session: PdfSession? = null
    private var textLayer: PdfTextLayer? = null
    private var textLayerOpenJob: Job? = null
    private var layerCloseJob: Job? = null
    private val pdfBoxMutex = Mutex()
    private val textMutex = Mutex()
    private var postFirstRenderStarted = false
    private var pdfFileForLayer: File? = null
    private val pageTextCache = BoundedLruCache<Int, List<TextFragment>>(MAX_PAGE_TEXT_CACHE)
    private val thumbSemaphore = Semaphore(MAX_CONCURRENT_THUMBNAILS)

    private var loadJob: Job? = null
    private var renderJob: Job? = null
    private var annotationsJob: Job? = null
    private var pageTextJob: Job? = null
    private var exportJob: Job? = null
    private var outlineJob: Job? = null
    private val thumbJobs = HashMap<Int, Job>()
    private val thumbInFlight = HashSet<Int>()
    private var loadSeq = 0
    private var renderSeq = 0
    private var viewportW = 0
    private var viewportH = 0
    private val lastProgressEmit = AtomicLong(0L)
    private val history = AnnotationHistory(AnnotationHistory.DEFAULT_MAX)
    private var resumePage: Int = initialPage.coerceAtLeast(0)

    init {
        start()
    }

    private fun update(transform: (PdfReaderUiState) -> PdfReaderUiState) {
        if (!closed) ui = transform(ui)
    }

    private fun isBusy(st: PdfReaderUiState = ui): Boolean =
        st.annotationOpBusy || st.savingCount > 0 || st.bookmarkBusy ||
            st.deletingIds.isNotEmpty() || st.clearing

    private fun syncHistory() {
        update { it.copy(canUndo = history.canUndo, canRedo = history.canRedo) }
    }

    /** Loads (or reloads after an error) the PDF file + annotations + text layer. */
    fun start() {
        if (closed) return
        loadJob?.cancel()
        annotationsJob?.cancel()
        pageTextJob?.cancel()
        exportJob?.cancel()
        exportJob = null
        outlineJob?.cancel()
        outlineJob = null
        for (job in thumbJobs.values) job.cancel()
        thumbJobs.clear()
        thumbInFlight.clear()
        renderJob?.cancel()
        renderSeq++
        ++loadSeq
        val oldSession = session
        session = null
        if (oldSession != null) {
            CoroutineScope(io).launch { runCatching { oldSession.close() } }
        }
        textLayerOpenJob?.cancel()
        textLayerOpenJob = null
        val oldLayer = textLayer
        textLayer = null
        if (oldLayer != null) {
            val prevClose = layerCloseJob
            layerCloseJob = CoroutineScope(io).launch {
                runCatching { prevClose?.join() }
                pdfBoxMutex.withLock { runCatching { oldLayer.close() } }
            }
        }
        postFirstRenderStarted = false
        pdfFileForLayer = null
        pageTextCache.clear()
        history.clear()

        val prev = ui
        ui = PdfReaderUiState(
            tool = prev.tool,
            color = prev.color,
            panelOpen = prev.panelOpen,
            panelTab = prev.panelTab,
        )

        loadJob = scope.launch {
            try {
                var lastEmit = 0L
                val pdfFile = downloadPdf { written, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 100L || (total > 0L && written >= total)) {
                        lastEmit = now
                        val progress = if (total > 0L) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                        scope.launch { update { if (it.loading) it.copy(loadProgress = progress) else it } }
                    }
                }
                if (closed) {
                    return@launch
                }

                pdfFileForLayer = pdfFile

                val opened = withContext(io) { PdfSession.open(pdfFile, deleteOnClose = false) }
                val count = withContext(io) { opened.pageCount }
                if (count <= 0) {
                    withContext(io) { opened.close() }
                    throw IOException("PDF has no displayable pages")
                }
                session = opened
                val attachedLayer = withContext(io) { opened.openTextLayer() }
                textLayer = attachedLayer
                val startPage = PdfProgressRules.resolveInitialPage(resumePage, count)
                resumePage = startPage
                val size = withContext(io) { opened.pageSize(startPage) }
                update {
                    it.copy(
                        loading = false,
                        error = null,
                        loadProgress = null,
                        pageCount = count,
                        pageIndex = startPage,
                        bitmap = null,
                        pageLoading = true,
                        pageError = null,
                        pageWidthPt = size?.first ?: 1f,
                        pageHeightPt = size?.second ?: 1f,
                        zoom = 1f,
                        panX = 0f,
                        panY = 0f,
                        textLayerStatus = if (attachedLayer != null) TextLayerStatus.READY else TextLayerStatus.LOADING,
                        outlineLoading = true,
                    )
                }
                notifyPageChanged(startPage, count)
                if (viewportW > 0 && viewportH > 0) renderCurrent()
                refreshAnnotations()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
                // 401 already unpaired and reset Cloud Library (which disposes this reader).
            } catch (e: Throwable) {
                if (closed) return@launch
                textLayerOpenJob?.cancel()
                textLayerOpenJob = null
                outlineJob?.cancel()
                outlineJob = null
                pdfFileForLayer = null
                val openedSession = session
                session = null
                val openedLayer = textLayer
                textLayer = null
                withContext(NonCancellable) {
                    withContext(io) {
                        runCatching { openedLayer?.close() }
                        runCatching { openedSession?.close() }
                    }
                }
                val message = when (e) {
                    is OutOfMemoryError -> "Out of memory while opening this PDF"
                    is IOException -> e.message?.takeIf { it.isNotBlank() }
                        ?: "Cannot open PDF (corrupted or encrypted)"
                    else -> e.toLibraryMessage().ifBlank { "Cannot open PDF" }
                }
                update { it.copy(loading = false, error = message, loadProgress = null) }
            }
        }
    }

    /** UI page box size in pixels; triggers a render of the current page at the current zoom. */
    fun setViewport(widthPx: Int, heightPx: Int) {
        if (closed || widthPx <= 0 || heightPx <= 0) return
        if (widthPx == viewportW && heightPx == viewportH) return
        viewportW = widthPx
        viewportH = heightPx
        if (ui.zoom > PdfZoom.MIN) {
            val clamped = PdfViewport.clampPan(
                ui.panX, ui.panY, widthPx.toFloat(), heightPx.toFloat(), ui.pageWidthPt, ui.pageHeightPt, ui.zoom,
            )
            if (clamped.x != ui.panX || clamped.y != ui.panY) {
                update { it.copy(panX = clamped.x, panY = clamped.y) }
            }
        }
        if (!ui.loading && ui.error == null && session != null && ui.pageCount > 0) {
            renderCurrent()
        }
    }

    private fun renderCurrent() {
        val s = session ?: return
        val index = ui.pageIndex
        val zoom = ui.zoom
        val seq = ++renderSeq
        renderJob?.cancel()
        update { it.copy(pageLoading = true, pageError = null) }
        renderJob = scope.launch {
            try {
                val w = if (viewportW > 0) viewportW else 1080
                val h = if (viewportH > 0) viewportH else 1440
                val page = withContext(io) {
                    if (zoom > PdfZoom.MIN) s.renderPageForZoom(index, w, h, zoom)
                    else s.renderPageFit(index, w, h)
                }
                if (closed || seq != renderSeq) {
                    runCatching { page.bitmap.recycle() }
                    return@launch
                }
                update {
                    it.copy(
                        bitmap = page.bitmap,
                        pageWidthPt = page.widthPt.coerceAtLeast(1f),
                        pageHeightPt = page.heightPt.coerceAtLeast(1f),
                        pageLoading = false,
                        pageError = null,
                    )
                }
                scheduleDeferredPdfBoxLoad()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (closed || seq != renderSeq) return@launch
                val message = when (e) {
                    is OutOfMemoryError -> "Out of memory while rendering this page"
                    else -> e.toLibraryMessage().ifBlank { "Page render failed" }
                }
                update {
                    it.copy(
                        pageLoading = false,
                        pageError = message,
                        bitmap = null,
                        outlineLoading = if (postFirstRenderStarted) it.outlineLoading else false,
                    )
                }
            }
        }
    }

    private fun scheduleDeferredPdfBoxLoad() {
        if (closed || postFirstRenderStarted) return
        if (ui.loading || ui.error != null) return
        if (pdfFileForLayer == null) return
        postFirstRenderStarted = true
        val gen = loadSeq
        preloadCurrentPageText()
        startOutlineLoad(gen)
    }

    fun retryPage() {
        renderCurrent()
    }

    fun goToPage(index: Int) {
        if (closed) return
        val count = ui.pageCount
        if (count <= 0) {
            update { it.copy(panelOpen = false) }
            return
        }
        val target = PdfProgressRules.targetPage(ui.pageIndex, index, count)
        if (target == null) {
            update { it.copy(panelOpen = false) }
            return
        }
        renderSeq++
        resumePage = target
        update {
            it.copy(
                pageIndex = target,
                bitmap = null,
                pageLoading = true,
                pageError = null,
                panelOpen = false,
                textFragments = emptyList(),
                zoom = 1f,
                panX = 0f,
                panY = 0f,
            )
        }
        renderCurrent()
        if (postFirstRenderStarted) preloadCurrentPageText()
        notifyPageChanged(target, count)
    }

    private fun notifyPageChanged(pageIndex: Int, pageCount: Int) {
        val progress = PdfProgressRules.progressForPage(pageIndex, pageCount) ?: return
        runCatching { onPageChanged(progress.first, progress.second) }
    }

    fun previousPage() = goToPage(ui.pageIndex - 1)

    fun nextPage() = goToPage(ui.pageIndex + 1)

    // ---------- zoom / pan ----------

    fun zoomIn() = applyZoom(PdfZoom.zoomIn(ui.zoom))

    fun zoomOut() = applyZoom(PdfZoom.zoomOut(ui.zoom))

    /** Fit: resets zoom to 1.0 and pan to (0, 0). */
    fun resetZoom() {
        if (closed) return
        if (ui.zoom == PdfZoom.MIN && ui.panX == 0f && ui.panY == 0f) return
        update { it.copy(zoom = PdfZoom.MIN, panX = 0f, panY = 0f) }
        if (!ui.loading && ui.error == null && session != null && ui.pageCount > 0) renderCurrent()
    }

    private fun applyZoom(target: Float) {
        if (closed) return
        val z = PdfZoom.clamp(target)
        if (z == ui.zoom) return
        val clamped = PdfViewport.clampPan(
            ui.panX, ui.panY, viewportW.toFloat(), viewportH.toFloat(), ui.pageWidthPt, ui.pageHeightPt, z,
        )
        update { it.copy(zoom = z, panX = clamped.x, panY = clamped.y) }
        if (!ui.loading && ui.error == null && session != null && ui.pageCount > 0) renderCurrent()
    }

    fun panBy(dx: Float, dy: Float) {
        if (closed) return
        if (ui.zoom <= PdfZoom.MIN) return
        if (!dx.isFinite() || !dy.isFinite()) return
        val clamped = PdfViewport.clampPan(
            ui.panX + dx, ui.panY + dy, viewportW.toFloat(), viewportH.toFloat(),
            ui.pageWidthPt, ui.pageHeightPt, ui.zoom,
        )
        if (clamped.x != ui.panX || clamped.y != ui.panY) {
            update { it.copy(panX = clamped.x, panY = clamped.y) }
        }
    }

    // ---------- outline / thumbnails ----------

    private fun startOutlineLoad(gen: Int) {
        outlineJob?.cancel()
        if (closed || gen != loadSeq) return
        outlineJob = scope.launch {
            update { it.copy(outlineLoading = true) }
            val entries = try {
                val layer = ensureTextLayer()
                if (layer == null) emptyList() else withContext(io) { layer.outline() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
            if (closed || gen != loadSeq) return@launch
            update {
                it.copy(
                    outline = entries,
                    outlineLoading = false,
                )
            }
        }
    }

    /** Lazily renders and caches a small thumbnail for [index]; safe to call repeatedly. */
    fun requestThumbnail(index: Int) {
        if (closed) return
        val st = ui
        if (index < 0 || index >= st.pageCount) return
        if (st.thumbnails.containsKey(index) || st.thumbnailFailed.contains(index)) return
        if (thumbInFlight.contains(index)) return
        val s = session ?: return
        thumbInFlight.add(index)
        val gen = loadSeq
        val job = scope.launch {
            try {
                val bmp = withContext(io) {
                    try {
                        thumbSemaphore.withPermit {
                            s.renderThumbnail(index, PdfSession.THUMB_WIDTH_PX, PdfSession.THUMB_HEIGHT_PX)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        null
                    }
                }
                if (closed || gen != loadSeq) return@launch
                update { state ->
                    if (bmp == null) {
                        state.copy(thumbnailFailed = state.thumbnailFailed + index)
                    } else {
                        val next = LinkedHashMap(state.thumbnails)
                        next.remove(index)
                        next[index] = bmp
                        while (next.size > MAX_THUMBNAILS) {
                            val it = next.keys.iterator()
                            if (it.hasNext()) {
                                it.next()
                                it.remove()
                            } else {
                                break
                            }
                        }
                        state.copy(
                            thumbnails = next,
                            thumbnailFailed = state.thumbnailFailed - index,
                        )
                    }
                }
            } finally {
                if (gen == loadSeq) {
                    thumbInFlight.remove(index)
                    thumbJobs.remove(index)
                }
            }
        }
        thumbJobs[index] = job
    }

    // ---------- tools / palette / panel ----------

    fun setTool(tool: PdfReaderTool) {
        update {
            if (tool == PdfReaderTool.PAN || tool == PdfReaderTool.ERASER) it.copy(tool = tool)
            else it.copy(tool = tool, lastTool = tool)
        }
    }

    /** Top-bar eye/pen toggle: reading mode uses Pan, annotation mode restores the last tool. */
    fun toggleReadingMode() {
        update {
            if (it.tool == PdfReaderTool.PAN) it.copy(tool = it.lastTool)
            else it.copy(tool = PdfReaderTool.PAN)
        }
    }

    fun setColor(hex: String) {
        val clean = hex.trim().uppercase()
        if (PdfAnnotationPalette.isValid(clean)) update { it.copy(color = clean) }
    }

    fun setStrokeWidth(width: Float) {
        val clean = PdfStrokeWidths.clamp(width)
        update { it.copy(strokeWidth = clean) }
    }

    fun setPanelOpen(open: Boolean) {
        update { it.copy(panelOpen = open) }
    }

    fun setPanelTab(tab: PdfPanelTab) {
        update { it.copy(panelTab = tab) }
    }

    fun notifyUser(message: String) {
        if (message.isNotBlank()) onToast(message)
    }

    fun clearNotice() {
        update { it.copy(notice = null) }
    }

    fun clearExportMessages() {
        update { it.copy(exportNotice = null, exportError = null) }
    }

    // ---------- annotated PDF export ----------

    /**
     * Exports the currently loaded annotations into a new PDF saved under Downloads/MyCloudLibrary
     * via DownloadHelper. Requires a loaded PDF, successfully loaded annotations and matching sha.
     * Runs on [io]; the source temp PDF is only read and never modified.
     */
    fun exportAnnotatedPdf() {
        if (closed || ui.exporting) return
        val st = ui
        val sourceSession = session
        val sourceFile = sourceSession?.sourceFile
        val blocked = when {
            st.loading || st.error != null || st.pageCount <= 0 || sourceSession == null ||
                sourceFile == null || !sourceFile.isFile ->
                "PDF is not ready yet. Wait until loading finishes."
            st.shaMismatch -> MISMATCH_MESSAGE
            !st.annotationsLoaded || st.annotationsLoading ->
                "Annotations are still loading. Wait or refresh before exporting."
            st.annotationsError != null ->
                "Annotations failed to load. Refresh annotations before exporting."
            else -> null
        }
        if (blocked != null || sourceFile == null) {
            val message = blocked ?: "PDF is not ready yet."
            update { it.copy(exportNotice = null, exportError = message) }
            onToast(message)
            return
        }
        val snapshot = st.annotations
        val exportName = DownloadHelper.safeFileName(exportAnnotatedName(file.name))
        update { it.copy(exporting = true, exportNotice = null, exportError = null) }
        exportJob?.cancel()
        exportJob = scope.launch {
            val result = withContext(io) {
                saveAnnotatedExport(context, sourceFile, snapshot, exportName)
            }
            if (closed) return@launch
            if (result.isSuccess) {
                val savedName = result.getOrDefault(exportName)
                val message = "已导出到 Downloads/$EXPORT_SUBDIR/$savedName"
                update { it.copy(exporting = false, exportNotice = message, exportError = null) }
                onToast(message)
            } else {
                val err = result.exceptionOrNull()
                val detail = when (err) {
                    null -> "Unknown error"
                    is OutOfMemoryError -> "Out of memory"
                    else -> err.toLibraryMessage()
                }
                val message = "导出失败：$detail"
                update { it.copy(exporting = false, exportNotice = null, exportError = message) }
                onToast(message)
            }
        }
    }

    private fun saveAnnotatedExport(
        context: Context,
        sourceFile: File,
        annotations: List<LibraryAnnotation>,
        exportName: String,
    ): Result<String> = runCatching {
        val saveName = DownloadHelper.uniqueLegacyName(exportName, EXPORT_SUBDIR)
        var out: OutputStream? = null
        var uri: Uri? = null
        try {
            val pair = DownloadHelper.openDownloadStream(context, saveName, "application/pdf", EXPORT_SUBDIR)
            out = pair.first
            uri = pair.second
            PdfAnnotatedExporter.export(context, sourceFile, annotations, out)
            out.flush()
            out.close()
            out = null
            DownloadHelper.finishMediaStore(context, uri)
        } catch (t: Throwable) {
            runCatching { out?.close() }
            DownloadHelper.abortMediaStore(context, uri)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                runCatching { DownloadHelper.legacyDownloadFile(saveName, EXPORT_SUBDIR).delete() }
            }
            throw t
        }
        saveName
    }

    // ---------- page editing ----------

    /** Local cached PDF file used as the source for page editing; null while not ready. */
    fun sourcePdfFile(): File? {
        if (closed) return null
        val source = session?.sourceFile ?: return null
        return source.takeIf { it.isFile && it.length() > 0L }
    }

    /**
     * Renders a small thumbnail for original page [originalIndex] for the page-edit sheet,
     * reusing this reader's [PdfSession] (serialized with the main page render by the session
     * lock; bounded size/pixels). Returns null on failure or when the reader is closed.
     */
    suspend fun renderEditThumbnail(
        originalIndex: Int,
        targetSidePx: Int = EDIT_THUMB_SIDE_PX,
    ): Bitmap? {
        if (closed) return null
        val s = session ?: return null
        return withContext(io) {
            try {
                s.renderThumbnail(originalIndex, targetSidePx, targetSidePx)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
    }

    fun onPageEditSaved(copyName: String) {
        if (closed) return
        val message = "Saved copy: ${copyName.trim().ifBlank { "Edited PDF" }}"
        update { it.copy(pageEditNotice = message) }
        onToast(message)
    }

    fun clearPageEditNotice() {
        update { it.copy(pageEditNotice = null) }
    }

    // ---------- annotations load / sync ----------

    fun refreshAnnotations() {
        if (closed || isBusy()) return
        history.clear()
        syncHistory()
        annotationsJob?.cancel()
        annotationsJob = scope.launch {
            update { it.copy(annotationsLoading = true, annotationsError = null) }
            try {
                val result = fetchAnnotations()
                if (closed) return@launch
                val serverSha = result.sha256.trim()
                val localSha = file.sha256.trim()
                val mismatch = serverSha.isNotEmpty() && !serverSha.equals(localSha, ignoreCase = true)
                if (mismatch) {
                    val firstNotice = !ui.shaMismatch
                    update {
                        it.copy(
                            annotationsLoading = false,
                            annotationsLoaded = true,
                            annotationsError = null,
                            shaMismatch = true,
                            annotations = emptyList(),
                            notice = MISMATCH_MESSAGE,
                        )
                    }
                    if (firstNotice) onToast(MISMATCH_MESSAGE)
                } else {
                    update {
                        it.copy(
                            annotationsLoading = false,
                            annotationsLoaded = true,
                            annotationsError = null,
                            shaMismatch = false,
                            annotations = PdfAnnotationInfo.sort(result.annotations),
                            notice = if (it.notice == MISMATCH_MESSAGE) null else it.notice,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
                // 401 handled by CloudLibraryState.
            } catch (e: Throwable) {
                if (closed) return@launch
                update {
                    it.copy(
                        annotationsLoading = false,
                        annotationsError = e.toLibraryMessage(),
                    )
                }
            }
        }
    }

    // ---------- annotations create ----------

    private fun isContentChanged(e: Throwable): Boolean {
        if (e !is ApiException) return false
        if (e.httpStatus != 409 && e.code != ApiCode.CONFLICT && e.code != ApiCode.CONFLICT_OP) return false
        val m = e.message.orEmpty().lowercase()
        return m.contains("content changed") || m.contains("file content") || m.contains("sha256")
    }

    private fun saveErrorMessage(e: Throwable, contentChanged: Boolean): String {
        if (contentChanged) return MISMATCH_MESSAGE
        if (e is ApiException && (e.httpStatus == 409 || e.code == ApiCode.CONFLICT || e.code == ApiCode.CONFLICT_OP)) {
            return "Save conflict: ${e.toLibraryMessage()}"
        }
        return "Save failed: ${e.toLibraryMessage()}"
    }

    private suspend fun saveNewAnnotation(
        kind: String,
        pageIndex: Int,
        anchor: JsonObject,
        quote: String,
        note: String,
        color: String,
        opacity: Double,
        width: Double,
    ): Boolean {
        if (closed) return false
        if (ui.shaMismatch) {
            onToast(MISMATCH_MESSAGE)
            return false
        }
        if (file.sha256.isBlank()) {
            update { it.copy(shaMismatch = true, notice = MISMATCH_MESSAGE) }
            onToast(MISMATCH_MESSAGE)
            return false
        }
        val id = PdfAnnotationDefaults.newId()
        update { it.copy(savingCount = it.savingCount + 1) }
        try {
            val saved = saveAnnotationRemote(
                id, kind, pageIndex, anchor, quote.take(PdfAnnotationDefaults.MAX_QUOTE_CHARS),
                note.take(PdfAnnotationDefaults.MAX_NOTE_CHARS), color, opacity, width, null,
            )
            if (closed) return false
            update { st ->
                st.copy(
                    annotations = PdfAnnotationInfo.sort(st.annotations.filterNot { it.id == saved.id } + saved),
                    savingCount = (st.savingCount - 1).coerceAtLeast(0),
                )
            }
            history.push(AnnotationHistoryAction.Create(saved))
            syncHistory()
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (_: CloudUnauthorizedException) {
            update { it.copy(savingCount = (it.savingCount - 1).coerceAtLeast(0)) }
            return false
        } catch (e: Throwable) {
            if (closed) return false
            val contentChanged = isContentChanged(e)
            update {
                it.copy(
                    savingCount = (it.savingCount - 1).coerceAtLeast(0),
                    shaMismatch = it.shaMismatch || contentChanged,
                    annotations = if (contentChanged) emptyList() else it.annotations,
                    notice = if (contentChanged) MISMATCH_MESSAGE else it.notice,
                )
            }
            onToast(saveErrorMessage(e, contentChanged))
            return false
        }
    }

    /**
     * Applies the drag rectangle to the current page text layer and saves a highlight/underline/
     * strikeout annotation when the selection contains text.
     */
    fun commitTextSelection(pageIndex: Int, selection: NormRect) {
        if (closed) return
        if (isBusy()) return
        val tool = ui.tool
        if (!tool.isTextSelection) return
        if (ui.shaMismatch) {
            onToast(MISMATCH_MESSAGE)
            return
        }
        val color = ui.color
        val width = ui.strokeWidth.toDouble()
        update { it.copy(annotationOpBusy = true) }
        scope.launch {
            try {
                val layer = ensureTextLayer()
                if (layer == null) {
                    notifyUser("Text selection unavailable for this PDF. You can still use Pen or Note.")
                    return@launch
                }
                val fragments = pageFragments(layer, pageIndex)
                val result = PdfTextSelection.select(fragments, selection)
                if (result.isEmpty) {
                    notifyUser(
                        if (fragments.isEmpty()) "No selectable text on this page"
                        else "No text selected in the selection",
                    )
                    return@launch
                }
                val kind = when (tool) {
                    PdfReaderTool.HIGHLIGHT -> AnnotationKinds.HIGHLIGHT
                    PdfReaderTool.UNDERLINE -> AnnotationKinds.UNDERLINE
                    PdfReaderTool.STRIKEOUT -> AnnotationKinds.STRIKEOUT
                    else -> return@launch
                }
                saveNewAnnotation(
                    kind = kind,
                    pageIndex = pageIndex,
                    anchor = PdfAnnotationAnchors.rectsAnchor(result.rects),
                    quote = result.quote,
                    note = "",
                    color = color,
                    opacity = if (kind == AnnotationKinds.HIGHLIGHT) PdfAnnotationDefaults.HIGHLIGHT_OPACITY
                    else PdfAnnotationDefaults.OPACITY,
                    width = width,
                )
            } finally {
                if (!closed) update { it.copy(annotationOpBusy = false) }
            }
        }
    }

    fun commitInk(pageIndex: Int, rawPoints: List<NormPoint>) {
        if (closed) return
        if (isBusy()) return
        if (ui.shaMismatch) {
            onToast(MISMATCH_MESSAGE)
            return
        }
        val stroke = PdfAnnotationGeometry.buildInkStroke(rawPoints)
        if (stroke.size < 2) {
            notifyUser("Stroke too short")
            return
        }
        val color = ui.color
        val width = ui.strokeWidth.toDouble()
        update { it.copy(annotationOpBusy = true) }
        scope.launch {
            try {
                saveNewAnnotation(
                    kind = AnnotationKinds.INK,
                    pageIndex = pageIndex,
                    anchor = PdfAnnotationAnchors.strokeAnchor(stroke),
                    quote = "",
                    note = "",
                    color = color,
                    opacity = PdfAnnotationDefaults.OPACITY,
                    width = width,
                )
            } finally {
                if (!closed) update { it.copy(annotationOpBusy = false) }
            }
        }
    }

    fun createNote(pageIndex: Int, x: Float, y: Float, text: String) {
        if (closed) return
        if (isBusy()) return
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (ui.shaMismatch) {
            onToast(MISMATCH_MESSAGE)
            return
        }
        val color = ui.color
        val anchor = PdfAnnotationAnchors.noteAnchor(x, y)
        update { it.copy(annotationOpBusy = true) }
        scope.launch {
            try {
                saveNewAnnotation(
                    kind = AnnotationKinds.NOTE,
                    pageIndex = pageIndex,
                    anchor = anchor,
                    quote = "",
                    note = clean.take(PdfAnnotationDefaults.MAX_NOTE_CHARS),
                    color = color,
                    opacity = PdfAnnotationDefaults.OPACITY,
                    width = PdfAnnotationDefaults.WIDTH,
                )
            } finally {
                if (!closed) update { it.copy(annotationOpBusy = false) }
            }
        }
    }

    fun toggleBookmark(pageIndex: Int) {
        if (closed || isBusy()) return
        if (ui.shaMismatch) {
            onToast(MISMATCH_MESSAGE)
            return
        }
        val existing = ui.annotations.firstOrNull {
            it.kind == AnnotationKinds.BOOKMARK && it.pageIndex == pageIndex
        }
        val color = ui.color
        update { it.copy(bookmarkBusy = true) }
        scope.launch {
            try {
                if (existing != null) {
                    try {
                        deleteAnnotationRemote(existing.id)
                        if (closed) return@launch
                        update { st ->
                            st.copy(
                                annotations = st.annotations.filterNot { it.id == existing.id },
                                bookmarkBusy = false,
                            )
                        }
                        history.push(AnnotationHistoryAction.Delete(existing))
                        syncHistory()
                        onToast("Bookmark removed")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: CloudUnauthorizedException) {
                    } catch (e: Throwable) {
                        if (closed) return@launch
                        update { it.copy(bookmarkBusy = false) }
                        onToast("Remove bookmark failed: ${e.toLibraryMessage()}")
                    }
                } else {
                    val saved = saveNewAnnotation(
                        kind = AnnotationKinds.BOOKMARK,
                        pageIndex = pageIndex,
                        anchor = PdfAnnotationAnchors.EMPTY,
                        quote = "",
                        note = "",
                        color = color,
                        opacity = PdfAnnotationDefaults.OPACITY,
                        width = PdfAnnotationDefaults.WIDTH,
                    )
                    if (saved) onToast("Bookmark added")
                }
            } finally {
                if (!closed) update { it.copy(bookmarkBusy = false) }
            }
        }
    }

    // ---------- annotations delete / clear ----------

    fun deleteAnnotation(annotation: LibraryAnnotation) {
        if (closed || isBusy()) return
        if (annotation.id.isBlank()) return
        if (!requireAnnotationsReadyForMutation()) return
        beginDelete(annotation)
    }

    private fun beginDelete(annotation: LibraryAnnotation) {
        val snapshot = ui.annotations.firstOrNull { it.id == annotation.id } ?: annotation
        update { it.copy(annotationOpBusy = true, deletingIds = it.deletingIds + snapshot.id) }
        scope.launch {
            try {
                deleteAnnotationRemote(snapshot.id)
                if (closed) return@launch
                update { st ->
                    st.copy(
                        annotations = st.annotations.filterNot { it.id == snapshot.id },
                        deletingIds = st.deletingIds - snapshot.id,
                    )
                }
                history.push(AnnotationHistoryAction.Delete(snapshot))
                onToast("Annotation deleted")
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Throwable) {
                if (closed) return@launch
                onToast("Delete failed: ${e.toLibraryMessage()}")
            } finally {
                if (!closed) {
                    update { it.copy(annotationOpBusy = false, deletingIds = it.deletingIds - snapshot.id) }
                    syncHistory()
                }
            }
        }
    }

    fun clearAllAnnotations() {
        if (closed || isBusy()) return
        if (ui.shaMismatch) {
            onToast(MISMATCH_MESSAGE)
            return
        }
        update { it.copy(clearing = true) }
        scope.launch {
            try {
                val result = clearAnnotationsRemote()
                if (closed) return@launch
                history.clear()
                update { it.copy(annotations = emptyList(), clearing = false, canUndo = false, canRedo = false) }
                onToast("Cleared ${result.removed} annotation(s)")
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Throwable) {
                if (closed) return@launch
                update { it.copy(clearing = false) }
                onToast("Clear failed: ${e.toLibraryMessage()}")
            }
        }
    }

    // ---------- undo / redo / edit note / eraser ----------

    private fun requireAnnotationsReadyForMutation(): Boolean {
        val st = ui
        if (st.shaMismatch) {
            onToast(MISMATCH_MESSAGE)
            return false
        }
        if (file.sha256.isBlank()) {
            update { it.copy(shaMismatch = true, notice = MISMATCH_MESSAGE) }
            onToast(MISMATCH_MESSAGE)
            return false
        }
        if (!st.annotationsLoaded || st.annotationsLoading) {
            onToast("Annotations are still loading. Wait a moment.")
            return false
        }
        if (st.annotationsError != null) {
            onToast("Annotations failed to load. Refresh annotations first.")
            return false
        }
        return true
    }

    private fun mutationErrorMessage(e: Throwable): String {
        val contentChanged = isContentChanged(e)
        if (contentChanged) return MISMATCH_MESSAGE
        if (e is ApiException && (e.httpStatus == 409 || e.code == ApiCode.CONFLICT || e.code == ApiCode.CONFLICT_OP)) {
            return "Save conflict (409): ${e.toLibraryMessage()}. Refresh and try again."
        }
        return "Operation failed: ${e.toLibraryMessage()}"
    }

    private fun handleMutationFailure(e: Throwable) {
        val contentChanged = isContentChanged(e)
        if (contentChanged) history.clear()
        update {
            it.copy(
                shaMismatch = it.shaMismatch || contentChanged,
                annotations = if (contentChanged) emptyList() else it.annotations,
                notice = if (contentChanged) MISMATCH_MESSAGE else it.notice,
            )
        }
        syncHistory()
        onToast(mutationErrorMessage(e))
    }

    private fun upsertAnnotation(saved: LibraryAnnotation) {
        update { st ->
            st.copy(annotations = PdfAnnotationInfo.sort(st.annotations.filterNot { it.id == saved.id } + saved))
        }
    }

    private suspend fun replaySave(snapshot: LibraryAnnotation, note: String, rev: Int?): LibraryAnnotation =
        saveAnnotationRemote(
            snapshot.id,
            snapshot.kind,
            snapshot.pageIndex,
            snapshot.anchor,
            snapshot.quote,
            note.take(PdfAnnotationDefaults.MAX_NOTE_CHARS),
            snapshot.color,
            snapshot.opacity,
            snapshot.width,
            rev,
        )

    fun undo() {
        if (closed || isBusy()) return
        if (!requireAnnotationsReadyForMutation()) return
        val action = history.peekUndo() ?: return
        runHistoryAction(action, undo = true)
    }

    fun redo() {
        if (closed || isBusy()) return
        if (!requireAnnotationsReadyForMutation()) return
        val action = history.peekRedo() ?: return
        runHistoryAction(action, undo = false)
    }

    private fun runHistoryAction(action: AnnotationHistoryAction, undo: Boolean) {
        update { it.copy(annotationOpBusy = true) }
        scope.launch {
            var succeeded = false
            try {
                when (action) {
                    is AnnotationHistoryAction.Create -> {
                        if (undo) {
                            deleteAnnotationRemote(action.snapshot.id)
                            if (closed) return@launch
                            update { st ->
                                st.copy(annotations = st.annotations.filterNot { it.id == action.snapshot.id })
                            }
                            succeeded = true
                        } else {
                            val saved = replaySave(action.snapshot, action.snapshot.note, null)
                            if (closed) return@launch
                            upsertAnnotation(saved)
                            succeeded = true
                        }
                    }

                    is AnnotationHistoryAction.Delete -> {
                        if (undo) {
                            val saved = replaySave(action.snapshot, action.snapshot.note, null)
                            if (closed) return@launch
                            upsertAnnotation(saved)
                            succeeded = true
                        } else {
                            deleteAnnotationRemote(action.snapshot.id)
                            if (closed) return@launch
                            update { st ->
                                st.copy(annotations = st.annotations.filterNot { it.id == action.snapshot.id })
                            }
                            succeeded = true
                        }
                    }

                    is AnnotationHistoryAction.EditNote -> {
                        val local = ui.annotations.firstOrNull { it.id == action.id }
                        if (local == null) {
                            onToast("Note is no longer available")
                            return@launch
                        }
                        val targetNote = if (undo) action.beforeNote else action.afterNote
                        val saved = replaySave(local, targetNote, local.rev)
                        if (closed) return@launch
                        upsertAnnotation(saved)
                        succeeded = true
                    }
                }
                if (succeeded) {
                    if (undo) history.completeUndo() else history.completeRedo()
                    onToast(if (undo) "Undone" else "Redone")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Throwable) {
                if (closed) return@launch
                handleMutationFailure(e)
            } finally {
                if (!closed) {
                    update { it.copy(annotationOpBusy = false) }
                    syncHistory()
                }
            }
        }
    }

    fun editNote(annotation: LibraryAnnotation, newText: String) {
        if (closed || isBusy()) return
        val clean = newText.trim()
        if (clean.isEmpty()) {
            onToast("Note cannot be empty")
            return
        }
        val current = ui.annotations.firstOrNull { it.id == annotation.id } ?: annotation
        if (!current.kind.equals(AnnotationKinds.NOTE, ignoreCase = true)) return
        if (!requireAnnotationsReadyForMutation()) return
        val updatedText = clean.take(PdfAnnotationDefaults.MAX_NOTE_CHARS)
        if (updatedText == current.note) return
        update { it.copy(annotationOpBusy = true) }
        scope.launch {
            try {
                val saved = replaySave(current, updatedText, current.rev)
                if (closed) return@launch
                upsertAnnotation(saved)
                history.push(AnnotationHistoryAction.EditNote(current.id, current.note, updatedText))
                onToast("Note updated")
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Throwable) {
                if (closed) return@launch
                handleMutationFailure(e)
            } finally {
                if (!closed) {
                    update { it.copy(annotationOpBusy = false) }
                    syncHistory()
                }
            }
        }
    }

    fun eraseAt(x: Float, y: Float) {
        if (closed || isBusy()) return
        if (!requireAnnotationsReadyForMutation()) return
        val point = PdfAnnotationGeometry.normalizePoint(x, y)
        val pageAnnotations = ui.annotations.filter { it.pageIndex == ui.pageIndex }
        val hit = PdfEraser.hitTest(
            point = point,
            annotations = pageAnnotations,
            pageWidthPt = ui.pageWidthPt,
            pageHeightPt = ui.pageHeightPt,
        )
        if (hit == null) {
            onToast("该位置没有标注 / No annotation here")
            return
        }
        beginDelete(hit)
    }

    // ---------- text layer ----------

    private fun launchTextLayerOpen(file: File, gen: Int) {
        if (closed || gen != loadSeq) return
        if (textLayerOpenJob?.isActive == true) return
        val prevClose = layerCloseJob
        textLayerOpenJob = scope.launch {
            val opened = try {
                runCatching { prevClose?.join() }
                pdfBoxMutex.lock()
                try {
                    if (closed || gen != loadSeq) {
                        null
                    } else {
                        val layer = withContext(NonCancellable + io) {
                            if (closed || gen != loadSeq) {
                                null
                            } else {
                                try {
                                    PdfTextLayer.open(context, file)
                                } catch (_: Throwable) {
                                    null
                                }
                            }
                        }
                        if (layer != null &&
                            (closed || gen != loadSeq || !currentCoroutineContext().isActive)
                        ) {
                            withContext(NonCancellable + io) { runCatching { layer.close() } }
                            null
                        } else {
                            layer
                        }
                    }
                } finally {
                    pdfBoxMutex.unlock()
                }
            } catch (_: CancellationException) {
                null
            } catch (_: Throwable) {
                null
            }
            if (closed || gen != loadSeq) {
                if (opened != null) {
                    withContext(NonCancellable + io) { runCatching { opened.close() } }
                }
                return@launch
            }
            if (opened == null) {
                update {
                    it.copy(
                        textLayerStatus = TextLayerStatus.UNAVAILABLE,
                        textFragments = emptyList(),
                        outlineLoading = false,
                    )
                }
            } else {
                val existing = textLayer
                if (existing == null) {
                    textLayer = opened
                    update { it.copy(textLayerStatus = TextLayerStatus.READY) }
                } else {
                    withContext(NonCancellable + io) { runCatching { opened.close() } }
                }
            }
        }
    }

    private suspend fun ensureTextLayer(): PdfTextLayer? {
        if (closed) return null
        textLayer?.let { return it }
        if (ui.textLayerStatus == TextLayerStatus.UNAVAILABLE) return null
        val file = pdfFileForLayer ?: return null
        val gen = loadSeq
        if (textLayerOpenJob?.isActive != true) {
            launchTextLayerOpen(file, gen)
        }
        try {
            textLayerOpenJob?.join()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return null
        }
        if (closed || gen != loadSeq) return null
        return textLayer
    }

    private suspend fun pageFragments(layer: PdfTextLayer, pageIndex: Int): List<TextFragment> =
        textMutex.withLock {
            pageTextCache.get(pageIndex)?.let { return@withLock it }
            val page = withContext(io) {
                try {
                    layer.page(pageIndex)
                } catch (_: Throwable) {
                    null
                }
            }
            val fragments = page?.fragments ?: emptyList()
            pageTextCache.put(pageIndex, fragments)
            fragments
        }

    private fun preloadCurrentPageText() {
        pageTextJob?.cancel()
        val index = ui.pageIndex
        if (ui.textLayerStatus == TextLayerStatus.UNAVAILABLE) {
            update { it.copy(textFragments = emptyList()) }
            return
        }
        pageTextJob = scope.launch {
            val layer = ensureTextLayer()
            if (layer == null) {
                if (!closed && ui.pageIndex == index) update { it.copy(textFragments = emptyList()) }
                return@launch
            }
            val fragments = pageFragments(layer, index)
            if (!closed && ui.pageIndex == index) update { it.copy(textFragments = fragments) }
        }
    }

    /** Releases the PDFium/PdfRenderer session and text layer; cached PDF files are kept; cancels every coroutine. */
    fun close() {
        if (closed) return
        closed = true
        history.clear()
        renderSeq++
        loadJob?.cancel()
        renderJob?.cancel()
        annotationsJob?.cancel()
        pageTextJob?.cancel()
        textLayerOpenJob?.cancel()
        textLayerOpenJob = null
        exportJob?.cancel()
        exportJob = null
        outlineJob?.cancel()
        outlineJob = null
        loadSeq++
        for (job in thumbJobs.values) job.cancel()
        thumbJobs.clear()
        thumbInFlight.clear()
        scope.cancel()
        val s = session
        session = null
        val tl = textLayer
        textLayer = null
        val prevClose = layerCloseJob
        layerCloseJob = CoroutineScope(Dispatchers.IO).launch {
            runCatching { prevClose?.join() }
            pdfBoxMutex.withLock { runCatching { tl?.close() } }
            runCatching { s?.close() }
        }
    }

    companion object {
        const val MISMATCH_MESSAGE = "File content has changed. Go back and refresh."
        const val EXPORT_SUBDIR = "MyCloudLibrary"
        const val MAX_THUMBNAILS = 24
        const val MAX_PAGE_TEXT_CACHE = 10
        const val MAX_CONCURRENT_THUMBNAILS = 2
        const val EDIT_THUMB_SIDE_PX = 240
    }
}

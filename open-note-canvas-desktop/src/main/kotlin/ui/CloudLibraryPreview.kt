package ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.rememberDialogState
import androidx.compose.ui.window.rememberWindowState
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryLimits
import com.opennote.canvas.core.effectivePreviewKind
import data.CloudLibraryController
import data.CloudPreviewTooLargeException
import data.DocxDocument
import data.DocxParseException
import data.DocxPreview
import data.MAX_TEXT_PREVIEW_BYTES
import data.PREVIEW_EXT_PDF
import data.PREVIEW_PIPELINE_PDF
import data.PdfDocument
import data.PptxDocument
import data.PptxParseException
import data.PptxPreview
import data.decodeTextBytes
import data.formatCloudSize
import data.previewExtFor
import data.previewPipelineFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal data class PreviewFullscreenChrome(
    val showSlideNav: Boolean,
    val slideLabel: String?,
    val canPrev: Boolean,
    val canNext: Boolean,
)

internal fun previewFullscreenChrome(
    kind: String,
    slideIndex: Int,
    totalSlides: Int,
    loading: Boolean,
): PreviewFullscreenChrome {
    if (kind != "pptx") {
        return PreviewFullscreenChrome(showSlideNav = false, slideLabel = null, canPrev = false, canNext = false)
    }
    val label = when {
        totalSlides > 0 -> "Slide ${slideIndex.coerceIn(0, totalSlides - 1) + 1} / $totalSlides"
        loading -> "Loading slides…"
        else -> "No slides"
    }
    return PreviewFullscreenChrome(
        showSlideNav = true,
        slideLabel = label,
        canPrev = totalSlides > 0 && slideIndex > 0 && !loading,
        canNext = totalSlides > 0 && slideIndex < totalSlides - 1 && !loading,
    )
}

/**
 * Hoisted preview session state shared by the normal preview dialog and its fullscreen window.
 * Switching fullscreen must not re-download or re-parse content, so the loaded bytes/documents,
 * loading/error flags, slide index and scroll/list positions all live here.
 */
class CloudPreviewState(
    private val controller: CloudLibraryController,
    val file: LibraryFile,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val kind = file.effectivePreviewKind.lowercase()

    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var pdfDoc by mutableStateOf<PdfDocument?>(null)
    var pageCount by mutableStateOf(0)
    var pageIndex by mutableStateOf(0)
    var bitmap by mutableStateOf<ImageBitmap?>(null)
    var rendering by mutableStateOf(false)
    var textContent by mutableStateOf<String?>(null)
    var markdownContent by mutableStateOf<String?>(null)
    var docxDoc by mutableStateOf<DocxDocument?>(null)
    var pptxDoc by mutableStateOf<PptxDocument?>(null)
    var slideIndex by mutableStateOf(0)
    var downloading by mutableStateOf(false)
    var downloadStatus by mutableStateOf<String?>(null)
    var loadProgress by mutableStateOf<String?>(null)
    var reloadKey by mutableStateOf(0)
    var outlineOpen by mutableStateOf(false)

    val vScroll = ScrollState(0)
    val hScroll = ScrollState(0)
    val textScroll = ScrollState(0)
    val mdScroll = ScrollState(0)
    val textListState = LazyListState()
    val wordListState = LazyListState()

    fun reload() {
        reloadKey += 1
    }

    suspend fun load() {
        loading = true
        error = null
        loadProgress = null
        runCatching { pdfDoc?.close() }
        pdfDoc = null
        bitmap = null
        pageCount = 0
        pageIndex = 0
        textContent = null
        markdownContent = null
        docxDoc = null
        pptxDoc = null
        slideIndex = 0
        downloadStatus = null
        outlineOpen = false
        try {
            if ((kind == "word" || kind == "pptx") && file.size > LibraryLimits.MAX_PREVIEW_BYTES) {
                error = if (kind == "pptx") PptxPreview.TOO_LARGE_MESSAGE else DocxPreview.TOO_LARGE_MESSAGE
            } else {
                // Cache hits return immediately (offline-safe); misses record "/open" inside the controller.
                when (kind) {
                    "pdf" -> {
                        val cached = controller.cachedPreviewFile(
                            file = file,
                            kind = "pdf",
                            pipeline = PREVIEW_PIPELINE_PDF,
                            ext = PREVIEW_EXT_PDF,
                            onProgress = { done, total ->
                                val msg = if (total > 0) "Downloading PDF… ${done * 100 / total}%" else "Downloading PDF… ${formatCloudSize(done)}"
                                scope.launch { loadProgress = msg }
                            },
                        )
                        val doc = PdfDocument.open(cached, keepFile = true)
                        pdfDoc = doc
                        pageCount = doc.pageCount
                        pageIndex = 0
                    }
                    "text", "markdown" -> {
                        loadProgress = "Reading content…"
                        val text = withContext(Dispatchers.IO) {
                            val bytes = controller.cachedPreviewBytes(
                                file = file,
                                kind = kind,
                                maxBytes = MAX_TEXT_PREVIEW_BYTES,
                                pipeline = previewPipelineFor(kind),
                                ext = previewExtFor(kind),
                                truncate = true,
                            )
                            decodeTextBytes(bytes)
                        }
                        if (kind == "markdown") markdownContent = text else textContent = text
                    }
                    "word" -> {
                        loadProgress = "Downloading Word document…"
                        val bytes = withContext(Dispatchers.IO) {
                            controller.cachedPreviewBytes(
                                file = file,
                                kind = "word",
                                maxBytes = LibraryLimits.MAX_PREVIEW_BYTES.toInt(),
                            ) { done, total ->
                                val msg = if (total > 0) {
                                    "Downloading Word document… ${done * 100 / total}%"
                                } else {
                                    "Downloading Word document… ${formatCloudSize(done)}"
                                }
                                scope.launch { loadProgress = msg }
                            }
                        }
                        loadProgress = "Parsing Word document…"
                        docxDoc = withContext(Dispatchers.IO) { DocxPreview.parse(bytes) }
                    }
                    "pptx" -> {
                        loadProgress = "Downloading presentation…"
                        val bytes = withContext(Dispatchers.IO) {
                            controller.cachedPreviewBytes(
                                file = file,
                                kind = "pptx",
                                maxBytes = LibraryLimits.MAX_PREVIEW_BYTES.toInt(),
                            ) { done, total ->
                                val msg = if (total > 0) {
                                    "Downloading presentation… ${done * 100 / total}%"
                                } else {
                                    "Downloading presentation… ${formatCloudSize(done)}"
                                }
                                scope.launch { loadProgress = msg }
                            }
                        }
                        loadProgress = "Parsing presentation…"
                        val parsed = withContext(Dispatchers.IO) { PptxPreview.parse(bytes) }
                        pptxDoc = parsed
                        slideIndex = 0
                    }
                    else -> error = "This file type is download-only"
                }
            }
            if (error == null) {
                when (kind) {
                    "pdf" -> controller.app.activityStore.recordReadingOpen(file, pageIndex = 0, pageCount = pageCount)
                    "text", "markdown", "word", "pptx" ->
                        controller.app.activityStore.recordReadingOpen(file, pageIndex = 0, pageCount = 0)
                }
            }
            loading = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = when {
                e is CloudPreviewTooLargeException -> e.message ?: "File is too large to preview"
                kind == "word" && e is DocxParseException -> e.message ?: "Could not parse Word document"
                kind == "pptx" && e is PptxParseException -> e.message ?: "Could not parse presentation"
                else -> controller.handleApiError(e)
            }
            loading = false
        }
    }

    fun startPreviewDownload() {
        if (downloading) return
        val defaultFile = File(cloudDownloadDir(), file.name)
        val dest = CloudFilePick.saveAs("Save ${file.name}", defaultFile) ?: return
        downloading = true
        downloadStatus = "Downloading…"
        scope.launch {
            try {
                controller.downloadForPreview(file, dest) { done, total ->
                    val msg = if (total > 0) "Downloading… ${done * 100 / total}%" else "Downloading… ${formatCloudSize(done)}"
                    scope.launch { downloadStatus = msg }
                }
                downloadStatus = "Saved to ${dest.absolutePath}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                downloadStatus = "Download failed: ${controller.handleApiError(e)}"
            } finally {
                downloading = false
            }
        }
    }

    fun close() {
        scope.cancel()
        runCatching { pdfDoc?.close() }
        pdfDoc = null
    }
}

@Composable
fun CloudPreviewDialog(
    controller: CloudLibraryController,
    file: LibraryFile,
    onDismiss: () -> Unit,
    onOpenAsNotebook: (() -> Unit)? = null,
    initialPage: Int? = null,
) {
    if (file.effectivePreviewKind.equals("pdf", ignoreCase = true)) {
        PdfAnnotationReaderDialog(
            controller = controller,
            file = file,
            onDismiss = onDismiss,
            onOpenAsNotebook = onOpenAsNotebook,
            initialPage = initialPage,
        )
        return
    }
    if (file.effectivePreviewKind.equals("markdown", ignoreCase = true)) {
        MarkdownEditorDialog(
            controller = controller,
            file = file,
            onDismiss = onDismiss,
        )
        return
    }
    val state = remember(file.id) { CloudPreviewState(controller, file) }
    DisposableEffect(state) {
        onDispose { state.close() }
    }
    LaunchedEffect(state, state.reloadKey) {
        state.load()
    }
    var isFullscreen by remember { mutableStateOf(false) }
    val dialogState = rememberDialogState(width = 1040.dp, height = 820.dp)
    val fullscreenWindowRef = remember { arrayOfNulls<java.awt.Window>(1) }
    val enterFullscreen: () -> Unit = { isFullscreen = true }
    val exitFullscreen: () -> Unit = {
        val window = fullscreenWindowRef[0]
        fullscreenWindowRef[0] = null
        clearPreviewFullscreenWindow(window)
        isFullscreen = false
    }

    DialogWindow(
        onCloseRequest = onDismiss,
        title = "Preview - ${file.name}",
        state = dialogState,
        visible = !isFullscreen,
        onPreviewKeyEvent = { ev ->
            if (ev.type == KeyEventType.KeyDown && ev.key == Key.F11) {
                enterFullscreen()
                true
            } else {
                false
            }
        },
    ) {
        OpenNoteTheme {
            Surface(modifier = Modifier.fillMaxSize(), color = Color.White) {
                if (!isFullscreen) {
                    CloudPreviewContent(
                        state = state,
                        onDismiss = onDismiss,
                        fullscreen = false,
                        onToggleFullscreen = enterFullscreen,
                    )
                }
            }
        }
    }

    if (isFullscreen) {
        val fullscreenState = rememberWindowState(placement = WindowPlacement.Fullscreen)
        Window(
            onCloseRequest = onDismiss,
            state = fullscreenState,
            title = "Preview - ${file.name}",
            undecorated = true,
            resizable = false,
            onPreviewKeyEvent = { ev ->
                if (ev.type == KeyEventType.KeyDown && (ev.key == Key.Escape || ev.key == Key.F11)) {
                    exitFullscreen()
                    true
                } else {
                    false
                }
            },
        ) {
            val frameWindow = window
            DisposableEffect(frameWindow) {
                fullscreenWindowRef[0] = frameWindow
                onDispose {
                    if (fullscreenWindowRef[0] === frameWindow) fullscreenWindowRef[0] = null
                    clearPreviewFullscreenWindow(frameWindow)
                }
            }
            OpenNoteTheme {
                Surface(Modifier.fillMaxSize(), color = Color.White) {
                    CloudPreviewContent(
                        state = state,
                        onDismiss = onDismiss,
                        fullscreen = true,
                        onToggleFullscreen = exitFullscreen,
                    )
                }
            }
        }
    }
}

private fun clearPreviewFullscreenWindow(window: java.awt.Window?) {
    if (window == null) return
    runCatching {
        val device = window.graphicsConfiguration?.device
        if (device?.fullScreenWindow === window) device.fullScreenWindow = null
    }
}

@Composable
internal fun CloudPreviewFullscreenPreview(state: CloudPreviewState) {
    CloudPreviewContent(
        state = state,
        onDismiss = {},
        fullscreen = true,
        onToggleFullscreen = {},
    )
}

@Composable
private fun CloudPreviewContent(
    state: CloudPreviewState,
    onDismiss: () -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
) {
    val file = state.file
    val kind = state.kind
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(fullscreen) {
        if (fullscreen) runCatching { focusRequester.requestFocus() }
    }

    val fullscreenKeyModifier = if (fullscreen) {
        Modifier
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    when {
                        ev.key == Key.Escape -> {
                            if (state.outlineOpen) state.outlineOpen = false else onToggleFullscreen()
                            true
                        }
                        ev.key == Key.F11 -> {
                            onToggleFullscreen()
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
    } else {
        Modifier
    }

    Surface(modifier = Modifier.fillMaxSize().then(fullscreenKeyModifier), color = Color.White) {
        Box(Modifier.fillMaxSize()) {
            if (fullscreen) {
                Box(Modifier.fillMaxSize()) {
                    CloudPreviewBody(state = state, fullscreen = true, onDismiss = onDismiss)
                    CloudPreviewFullscreenOverlay(state = state, onExitFullscreen = onToggleFullscreen)
                }
            } else {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FileBadge(file, height = 34.dp)
                    Column(Modifier.weight(1f)) {
                        Text(
                            file.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = InkSlate,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${previewKindLabel(file)} · ${formatCloudSize(file.size)} · version ${file.rev}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedText,
                        )
                    }
                    if (kind == "pdf" && state.pageCount > 0 && state.error == null) {
                        OutlinedButton(
                            onClick = { if (state.pageIndex > 0) state.pageIndex -= 1 },
                            enabled = state.pageIndex > 0 && !state.loading,
                        ) { Text("Previous") }
                        Text(
                            "Page ${state.pageIndex + 1} / ${state.pageCount}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkSlate,
                        )
                        OutlinedButton(
                            onClick = { if (state.pageIndex < state.pageCount - 1) state.pageIndex += 1 },
                            enabled = state.pageIndex < state.pageCount - 1 && !state.loading,
                        ) { Text("Next") }
                    }
                    if (kind == "pptx" && state.error == null) {
                        val total = state.pptxDoc?.slides?.size ?: 0
                        OutlinedButton(
                            onClick = { if (state.slideIndex > 0) state.slideIndex -= 1 },
                            enabled = total > 0 && state.slideIndex > 0 && !state.loading,
                        ) { Text("Previous") }
                        Text(
                            when {
                                total > 0 -> "Slide ${state.slideIndex.coerceIn(0, total - 1) + 1} / $total"
                                state.loading -> "Loading slides…"
                                else -> "No slides"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkSlate,
                        )
                        OutlinedButton(
                            onClick = { if (state.slideIndex < total - 1) state.slideIndex += 1 },
                            enabled = total > 0 && state.slideIndex < total - 1 && !state.loading,
                        ) { Text("Next") }
                    }
                    if (kind == "word" && state.error == null) {
                        OutlinedButton(onClick = { state.outlineOpen = true }) {
                            BiIcon(Bi.LIST, contentDescription = null, tint = InkBlue, size = 15.sp)
                            Spacer(Modifier.width(5.dp))
                            Text("Outline", maxLines = 1)
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    OutlinedButton(onClick = { state.startPreviewDownload() }, enabled = !state.downloading) {
                        Text(if (state.downloading) "Downloading…" else "Download")
                    }
                    OutlinedButton(onClick = onToggleFullscreen) { Text("Fullscreen", maxLines = 1) }
                    Button(onClick = onDismiss) { Text("Close") }
                }
                HorizontalDivider(color = PanelBorder)
                if (state.downloadStatus != null) {
                    Box(Modifier.fillMaxWidth().background(SoftBlueBg).padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text(state.downloadStatus ?: "", style = MaterialTheme.typography.bodySmall, color = InkSlate)
                    }
                }
                CloudPreviewBody(state = state, fullscreen = false, onDismiss = onDismiss)
            }
        }
            if (kind == "word" && state.outlineOpen) {
                val doc = state.docxDoc
                val entries = remember(doc) { doc?.let { buildWordOutline(it.blocks) }.orEmpty() }
                DocumentOutlineDrawer(
                    entries = wordOutlineDrawerEntries(entries),
                    loading = state.loading,
                    loadingText = "Parsing Word document…",
                    emptyHint = "Headings (levels 1–6) from this Word document will appear here.",
                    onSelect = { index ->
                        state.outlineOpen = false
                        entries.getOrNull(index)?.let { entry ->
                            state.scope.launch { runCatching { state.wordListState.scrollToItem(entry.blockIndex) } }
                        }
                    },
                    onDismiss = { state.outlineOpen = false },
                )
            }
        }
    }
}

@Composable
private fun CloudPreviewFullscreenOverlay(
    state: CloudPreviewState,
    onExitFullscreen: () -> Unit,
) {
    val total = state.pptxDoc?.slides?.size ?: 0
    val chrome = previewFullscreenChrome(state.kind, state.slideIndex, total, state.loading)
    Box(
        modifier = Modifier.fillMaxSize().padding(top = 8.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.94f))
                .border(1.dp, PanelBorder, RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PreviewChip("Exit fullscreen", onClick = onExitFullscreen)
            if (state.kind == "word") {
                PreviewToolDivider()
                PreviewChip("Outline", icon = Bi.LIST, onClick = { state.outlineOpen = true })
            }
            if (chrome.showSlideNav) {
                PreviewToolDivider()
                PreviewChip("‹ Prev", enabled = chrome.canPrev) {
                    if (state.slideIndex > 0) state.slideIndex -= 1
                }
                Text(
                    chrome.slideLabel ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = InkSlate,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                PreviewChip("Next ›", enabled = chrome.canNext) {
                    if (total > 0 && state.slideIndex < total - 1) state.slideIndex += 1
                }
            }
        }
    }
}

@Composable
private fun PreviewChip(
    label: String,
    enabled: Boolean = true,
    icon: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White)
            .border(1.dp, PanelBorder, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            BiIcon(icon, contentDescription = null, tint = if (enabled) InkSlate else Color(0xFFCBD5E1), size = 13.sp)
            if (label.isNotEmpty()) Spacer(Modifier.width(5.dp))
        }
        Text(
            label,
            color = if (enabled) InkSlate else Color(0xFFCBD5E1),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun PreviewToolDivider() {
    Box(Modifier.width(1.dp).height(22.dp).background(PanelBorder))
}

@Composable
private fun CloudPreviewBody(
    state: CloudPreviewState,
    fullscreen: Boolean,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val file = state.file
    val kind = state.kind
    BoxWithConstraints(
        Modifier.fillMaxSize().background(
            when {
                kind == "pdf" || kind == "pptx" -> CanvasBg
                kind == "word" && fullscreen -> CanvasBg
                else -> Color.White
            }
        )
    ) {
        val maxWidthDp = maxWidth
        val maxWidthPx = with(density) { maxWidthDp.toPx() }.toInt()
        val targetWidthPx = (maxWidthPx - with(density) { 32.dp.toPx() }.toInt()).coerceIn(480, 1800)

        LaunchedEffect(state.pdfDoc, state.pageIndex, targetWidthPx) {
            val doc = state.pdfDoc ?: return@LaunchedEffect
            state.rendering = true
            try {
                state.bitmap = doc.renderPage(state.pageIndex, targetWidthPx = targetWidthPx)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                state.error = "Page render failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                state.rendering = false
            }
        }

        when {
            state.loading -> Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text(state.loadProgress ?: "Loading preview…", color = MutedText, style = MaterialTheme.typography.bodyMedium)
            }
            state.error != null -> Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Preview failed", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = DangerRed)
                Spacer(Modifier.height(8.dp))
                Text(state.error ?: "", color = MutedText, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { state.reload() }) { Text("Retry") }
                    OutlinedButton(onClick = onDismiss) { Text("Close") }
                }
            }
            kind == "pdf" -> {
                val bmp = state.bitmap
                if (bmp == null) {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(10.dp))
                        Text("Rendering page…", color = MutedText, style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Box(
                        Modifier.fillMaxSize().verticalScroll(state.vScroll).horizontalScroll(state.hScroll),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        if (bmp.width > 0 && bmp.height > 0) {
                            val intrinsicW = with(density) { bmp.width.toDp() }
                            val finalW = minOf(intrinsicW, (maxWidthDp - 32.dp).coerceAtLeast(240.dp))
                            val finalH = finalW * (bmp.height.toFloat() / bmp.width.toFloat())
                            Image(
                                bitmap = bmp,
                                contentDescription = "PDF page ${state.pageIndex + 1}",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.padding(16.dp).size(finalW, finalH),
                            )
                        }
                    }
                    if (state.rendering) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                    }
                }
            }
            kind == "text" -> {
                val content = state.textContent.orEmpty()
                if (content.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("(Empty file)", color = MutedText)
                    }
                } else {
                    val lines = remember(content) { content.split('\n') }
                    if (lines.size <= 400) {
                        SelectionContainer {
                            Box(
                                Modifier.fillMaxSize().verticalScroll(state.textScroll).padding(
                                    start = 20.dp,
                                    end = 20.dp,
                                    top = if (fullscreen) 56.dp else 20.dp,
                                    bottom = 20.dp,
                                )
                            ) {
                                Text(
                                    text = content,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    lineHeight = 21.sp,
                                    color = InkSlate,
                                )
                            }
                        }
                    } else {
                        val chunks = remember(content) { lines.chunked(200).map { it.joinToString("\n") } }
                        LazyColumn(
                            state = state.textListState,
                            modifier = Modifier.fillMaxSize().padding(
                                start = 20.dp,
                                end = 20.dp,
                                top = if (fullscreen) 48.dp else 12.dp,
                                bottom = 12.dp,
                            ),
                        ) {
                            items(chunks.size) { idx ->
                                SelectionContainer {
                                    Text(
                                        text = chunks[idx],
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        lineHeight = 21.sp,
                                        color = InkSlate,
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            kind == "markdown" -> {
                val content = state.markdownContent.orEmpty()
                if (content.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("(Empty file)", color = MutedText)
                    }
                } else {
                    SelectionContainer {
                        Box(
                            Modifier.fillMaxSize().verticalScroll(state.mdScroll).padding(
                                start = 32.dp,
                                end = 32.dp,
                                top = if (fullscreen) 56.dp else 24.dp,
                                bottom = 24.dp,
                            )
                        ) {
                            MarkdownView(content, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            kind == "word" -> {
                val doc = state.docxDoc
                if (doc == null) {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(10.dp))
                        Text("Parsing Word document…", color = MutedText, style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    WordDocxView(
                        doc = doc,
                        modifier = Modifier.fillMaxSize(),
                        state = state.wordListState,
                        topExtraPadding = if (fullscreen) 44.dp else 0.dp,
                    )
                }
            }
            kind == "pptx" -> {
                val doc = state.pptxDoc
                if (doc == null) {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(10.dp))
                        Text("Parsing presentation…", color = MutedText, style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    PptxView(
                        doc = doc,
                        slideIndex = state.slideIndex,
                        modifier = Modifier.fillMaxSize(),
                        edgePadding = if (fullscreen) 8.dp else 14.dp,
                    )
                }
            }
            else -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("This file type is download-only", color = MutedText)
                }
            }
        }
    }
}

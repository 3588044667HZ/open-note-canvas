package ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.rememberDialogState
import androidx.compose.ui.window.rememberWindowState
import com.opennote.canvas.core.AnnotationKinds
import com.opennote.canvas.core.LibraryAnnotation
import com.opennote.canvas.core.LibraryFile
import data.AnnotationPalette
import data.CloudLibraryController
import data.DEFAULT_ANNOTATION_WIDTH
import data.INK_MIN_POINT_DISTANCE
import data.NormPoint
import data.PDF_CONTENT_CHANGED_MESSAGE
import data.PanOffset
import data.PageViewport
import data.PdfOutlineRow
import data.PdfReaderController
import data.PdfReaderTool
import data.READER_MAX_ZOOM
import data.READER_MIN_ZOOM
import data.ReaderLoadState
import data.ViewportPoint
import data.annotationColorArgb
import data.annotationKindLabel
import data.annotationSummary
import data.canPanAtZoom
import data.exportAnnotatedName
import data.flattenPdfOutline
import data.formatCloudSize
import data.normalizedRect
import data.parseNotePoint
import data.parseRects
import data.parseStrokes
import kotlinx.coroutines.CancellationException
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun PdfAnnotationReaderDialog(
    controller: CloudLibraryController,
    file: LibraryFile,
    onDismiss: () -> Unit,
    onOpenAsNotebook: (() -> Unit)? = null,
    initialPage: Int? = null,
) {
    val state = remember(file.id, initialPage) { PdfReaderController(controller, file, initialPage) }
    DisposableEffect(state) {
        onDispose { state.close() }
    }
    LaunchedEffect(state, state.reloadKey) {
        state.load()
    }
    var isFullscreen by remember { mutableStateOf(false) }
    val chrome = remember { ReaderChromeState() }
    val dialogState = rememberDialogState(width = 1320.dp, height = 860.dp)
    val fullscreenWindowRef = remember { arrayOfNulls<java.awt.Window>(1) }
    val enterFullscreen: () -> Unit = { isFullscreen = true }
    val exitFullscreen: () -> Unit = {
        val window = fullscreenWindowRef[0]
        fullscreenWindowRef[0] = null
        clearFullscreenWindow(window)
        isFullscreen = false
    }

    DialogWindow(
        onCloseRequest = onDismiss,
        title = "Reader - ${file.name}",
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
            Surface(Modifier.fillMaxSize(), color = Color.White) {
                if (!isFullscreen) {
                    PdfReaderContent(
                        state = state,
                        onDismiss = onDismiss,
                        onOpenAsNotebook = onOpenAsNotebook,
                        fullscreen = false,
                        onToggleFullscreen = enterFullscreen,
                        chrome = chrome,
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
            title = "Reader - ${file.name}",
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
                    clearFullscreenWindow(frameWindow)
                }
            }
            OpenNoteTheme {
                Surface(Modifier.fillMaxSize(), color = Color.White) {
                    PdfReaderContent(
                        state = state,
                        onDismiss = onDismiss,
                        onOpenAsNotebook = onOpenAsNotebook,
                        fullscreen = true,
                        onToggleFullscreen = exitFullscreen,
                        chrome = chrome,
                    )
                }
            }
        }
    }
}

private class ReaderChromeState {
    var panelOpen by mutableStateOf(true)
    var panelTab by mutableStateOf(ReaderPanelTab.ANNOTATIONS)
    var outlineDrawerOpen by mutableStateOf(false)
}

private fun clearFullscreenWindow(window: java.awt.Window?) {
    if (window == null) return
    runCatching {
        val device = window.graphicsConfiguration?.device
        if (device?.fullScreenWindow === window) device.fullScreenWindow = null
    }
}

@Composable
internal fun PdfReaderFullscreenPreview(state: PdfReaderController) {
    val chrome = remember { ReaderChromeState() }
    PdfReaderContent(
        state = state,
        onDismiss = {},
        onOpenAsNotebook = null,
        fullscreen = true,
        onToggleFullscreen = {},
        chrome = chrome,
    )
}

private data class NoteDraft(val pageIndex: Int, val x: Float, val y: Float)

@Composable
private fun PdfReaderContent(
    state: PdfReaderController,
    onDismiss: () -> Unit,
    onOpenAsNotebook: (() -> Unit)? = null,
    fullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    chrome: ReaderChromeState,
) {
    val file = state.file
    var noteDraft by remember { mutableStateOf<NoteDraft?>(null) }
    val focusRequester = remember { FocusRequester() }

    fun togglePanel(tab: ReaderPanelTab) {
        if (chrome.panelOpen && chrome.panelTab == tab) {
            chrome.panelOpen = false
        } else {
            chrome.panelOpen = true
            chrome.panelTab = tab
        }
    }

    LaunchedEffect(fullscreen) {
        runCatching { focusRequester.requestFocus() }
    }

    fun startDownload() {
        if (state.downloading) return
        val defaultFile = File(cloudDownloadDir(), file.name)
        val dest = CloudFilePick.saveAs("Save ${file.name}", defaultFile) ?: return
        state.startDownload(dest)
    }

    fun startExportAnnotated() {
        if (state.exporting) return
        val blocked = state.exportBlockedMessage()
        if (blocked != null) {
            if (state.contentChanged) state.message = blocked else state.errorMessage = blocked
            return
        }
        val dest = FilePick.saveFile("Export annotated PDF", exportAnnotatedName(file.name), listOf("pdf")) ?: return
        state.exportAnnotatedPdfTo(dest)
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    when {
                        ev.key == Key.Escape && fullscreen -> {
                            if (chrome.outlineDrawerOpen) {
                                chrome.outlineDrawerOpen = false
                            } else {
                                onToggleFullscreen()
                            }
                            true
                        }
                        ev.key == Key.Escape && chrome.outlineDrawerOpen -> {
                            chrome.outlineDrawerOpen = false
                            true
                        }
                        ev.key == Key.F11 -> {
                            onToggleFullscreen()
                            true
                        }
                        ev.isCtrlPressed && ev.key == Key.Z && ev.isShiftPressed -> {
                            if (state.canRedo) state.redo()
                            true
                        }
                        ev.isCtrlPressed && ev.key == Key.Z -> {
                            if (state.canUndo) state.undo()
                            true
                        }
                        ev.isCtrlPressed && ev.key == Key.Y -> {
                            if (state.canRedo) state.redo()
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            },
        color = Color.White,
    ) {
        Box(Modifier.fillMaxSize()) {
            if (fullscreen) {
                Box(Modifier.fillMaxSize().background(CanvasBg)) {
                    ReaderStageHost(
                        state = state,
                        onDismiss = onDismiss,
                        onNoteClick = { x, y -> noteDraft = NoteDraft(state.pageIndex, x, y) },
                        fullscreen = true,
                    )
                    ReaderFullscreenOverlay(state = state, onExitFullscreen = onToggleFullscreen)
                }
            } else {
            Column(Modifier.fillMaxSize()) {
            // ---------------------------------------------------- title bar
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = onDismiss) { Text("Back") }
                FileBadge(file, height = 32.dp)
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
                        "PDF Reader · ${formatCloudSize(file.size)} · version ${file.rev}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                    )
                }
                OutlinedButton(onClick = { chrome.outlineDrawerOpen = true }) {
                    BiIcon(Bi.LIST, contentDescription = null, tint = InkBlue, size = 15.sp)
                    Spacer(Modifier.width(5.dp))
                    Text("Outline")
                }
                OutlinedButton(onClick = { state.undo() }, enabled = state.canUndo) {
                    Text("Undo")
                }
                OutlinedButton(onClick = { state.redo() }, enabled = state.canRedo) {
                    Text("Redo")
                }
                OutlinedButton(onClick = { startDownload() }, enabled = !state.downloading) {
                    Text(if (state.downloading) "Downloading…" else "Download")
                }
                OutlinedButton(
                    onClick = { startExportAnnotated() },
                    enabled = state.loadState == ReaderLoadState.READY && !state.exporting,
                ) {
                    Text(if (state.exporting) "Exporting…" else "Export PDF", maxLines = 1)
                }
                if (onOpenAsNotebook != null) {
                    OutlinedButton(onClick = { onOpenAsNotebook() }) {
                        Text("Open as canvas note", maxLines = 1)
                    }
                }
                OutlinedButton(onClick = onToggleFullscreen) { Text("Fullscreen", maxLines = 1) }
                Button(onClick = onDismiss) { Text("Close") }
            }
            HorizontalDivider(color = PanelBorder)

            // ---------------------------------------------------- tool bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val ready = state.loadState == ReaderLoadState.READY
                ReaderChip("‹ Prev", enabled = ready && state.pageIndex > 0) { state.previousPage() }
                Text(
                    "Page ${if (state.pageCount > 0) state.pageIndex + 1 else 0} / ${state.pageCount}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = InkSlate,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                ReaderChip("Next ›", enabled = ready && state.pageIndex < state.pageCount - 1) { state.nextPage() }
                ReaderToolDivider()
                val zoomPct = (state.zoom * 100f).roundToInt()
                ReaderChip("−", enabled = ready && state.canZoomOut) { state.zoomOut() }
                Text(
                    "$zoomPct%",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = InkSlate,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
                ReaderChip("+", enabled = ready && state.canZoomIn) { state.zoomIn() }
                ReaderChip(
                    label = "Fit",
                    selected = state.zoom == READER_MIN_ZOOM && state.pan == PanOffset.Zero,
                    enabled = ready && (state.zoom != READER_MIN_ZOOM || state.pan != PanOffset.Zero),
                ) { state.resetZoom() }
                ReaderToolDivider()
                val textToolsAvailable = state.textExtractionError == null && !state.textLoading
                val editable = state.canAnnotate && !state.saving
                PdfReaderTool.values().forEach { tool ->
                    val isTextTool = tool == PdfReaderTool.HIGHLIGHT || tool == PdfReaderTool.UNDERLINE || tool == PdfReaderTool.STRIKEOUT
                    val toolEnabled = if (tool == PdfReaderTool.PAN) ready else editable && (!isTextTool || textToolsAvailable)
                    ReaderChip(
                        label = tool.label,
                        selected = state.tool == tool,
                        enabled = toolEnabled,
                        onClick = { state.tool = tool },
                    )
                }
                if (state.tool == PdfReaderTool.ERASER) {
                    Text(
                        "Click an annotation on the page to erase it",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                if (state.tool == PdfReaderTool.PAN) {
                    Text(
                        if (canPanAtZoom(state.zoom)) "Drag the page to pan" else "Zoom in (− / + or Ctrl+wheel), then drag to pan",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                ReaderToolDivider()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AnnotationPalette.forEach { entry ->
                        val selected = state.colorHex.equals(entry.hex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(annotationColorArgb(entry.hex)))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) InkBlue else PanelBorder,
                                    shape = CircleShape,
                                )
                                .clickable { state.colorHex = entry.hex },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(InkSlate))
                            }
                        }
                    }
                }
                ReaderToolDivider()
                val marked = state.currentBookmark != null
                ReaderChip(
                    label = if (marked) "Bookmarked" else "Bookmark",
                    selected = marked,
                    enabled = editable && !state.bookmarkBusy,
                    accent = AmberText,
                    onClick = { state.toggleBookmark() },
                )
                ReaderChip(
                    label = "Annotations (${state.annotations.size})",
                    selected = chrome.panelOpen && chrome.panelTab == ReaderPanelTab.ANNOTATIONS,
                    onClick = { togglePanel(ReaderPanelTab.ANNOTATIONS) },
                )
                ReaderChip(
                    label = "Pages",
                    selected = chrome.panelOpen && chrome.panelTab == ReaderPanelTab.PAGES,
                    onClick = { togglePanel(ReaderPanelTab.PAGES) },
                )
                ReaderChip(
                    label = "Outline",
                    selected = chrome.panelOpen && chrome.panelTab == ReaderPanelTab.OUTLINE,
                    onClick = { togglePanel(ReaderPanelTab.OUTLINE) },
                )
                ReaderChip(
                    label = "Refresh annotations",
                    enabled = ready && !state.annotationsLoading && !state.saving,
                    onClick = { state.loadAnnotations() },
                )
            }
            HorizontalDivider(color = PanelBorder)

            // ---------------------------------------------------- banners
            if (state.exporting) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = InkBlue)
                ReaderBanner(
                    text = "Exporting annotated PDF…",
                    bg = SoftBlueBg,
                    fg = InkSlate,
                )
            }
            if (state.downloadStatus != null) {
                ReaderBanner(
                    text = state.downloadStatus ?: "",
                    bg = SoftBlueBg,
                    fg = InkSlate,
                    onDismiss = { state.downloadStatus = null },
                )
            }
            if (state.annotationsLoading) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = InkBlue)
            }
            if (state.contentChanged) {
                ReaderBanner(
                    text = PDF_CONTENT_CHANGED_MESSAGE,
                    bg = SoftAmberBg,
                    fg = AmberText,
                )
            }
            state.annotationsError?.let { err ->
                ReaderBanner(
                    text = "Could not load annotations: $err",
                    bg = SoftRedBg,
                    fg = RedText,
                    actionLabel = if (state.annotationsLoading) null else "Retry",
                    onAction = { state.loadAnnotations() },
                )
            }
            state.textExtractionError?.let { err ->
                ReaderBanner(text = err, bg = SoftAmberBg, fg = AmberText)
            }
            state.renderError?.let { err ->
                ReaderBanner(
                    text = err,
                    bg = SoftRedBg,
                    fg = RedText,
                    actionLabel = "Retry",
                    onAction = { state.renderCurrent() },
                )
            }
            state.errorMessage?.let { err ->
                ReaderBanner(text = err, bg = SoftRedBg, fg = RedText, onDismiss = { state.errorMessage = null })
            }
            state.message?.let { msg ->
                ReaderBanner(text = msg, bg = SoftBlueBg, fg = InkSlate, onDismiss = { state.message = null })
            }

            // ---------------------------------------------------- body
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight().background(CanvasBg)) {
                    ReaderStageHost(
                        state = state,
                        onDismiss = onDismiss,
                        onNoteClick = { x, y -> noteDraft = NoteDraft(state.pageIndex, x, y) },
                        fullscreen = false,
                    )
                }
                if (chrome.panelOpen) {
                    Box(Modifier.width(1.dp).fillMaxHeight().background(PanelBorder))
                    ReaderSidePanel(
                        state = state,
                        tab = chrome.panelTab,
                        onSelectTab = { chrome.panelTab = it },
                        modifier = Modifier.width(300.dp).fillMaxHeight(),
                        onClose = { chrome.panelOpen = false },
                    )
                }
            }
            }
            }
            if (chrome.outlineDrawerOpen) {
                val outlineRows = flattenPdfOutline(state.outline)
                DocumentOutlineDrawer(
                    entries = pdfOutlineDrawerEntries(state.outline),
                    loading = state.outlineLoading,
                    emptyHint = "This PDF has no built-in table of contents.",
                    selectedIndex = outlineRows.indexOfFirst { it.entry.pageIndex == state.pageIndex }.takeIf { it >= 0 },
                    onSelect = { index ->
                        chrome.outlineDrawerOpen = false
                        outlineRows.getOrNull(index)?.let { row -> state.goToPage(row.entry.pageIndex) }
                    },
                    onDismiss = { chrome.outlineDrawerOpen = false },
                )
            }
        }
    }

    noteDraft?.let { draft ->
        NoteInputDialog(
            pageIndex = draft.pageIndex,
            onDismiss = { noteDraft = null },
            onSave = { text ->
                state.createNote(draft.pageIndex, draft.x, draft.y, text)
            },
        )
    }
}

@Composable
private fun ReaderStageHost(
    state: PdfReaderController,
    onDismiss: () -> Unit,
    onNoteClick: (Float, Float) -> Unit,
    fullscreen: Boolean,
) {
    when (state.loadState) {
        ReaderLoadState.LOADING -> Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Text(
                state.loadProgress ?: "Loading PDF…",
                color = MutedText,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        ReaderLoadState.ERROR -> Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Could not open PDF", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = DangerRed)
            Spacer(Modifier.height(8.dp))
            Text(state.loadError ?: "", color = MutedText, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { state.reload() }) { Text("Retry") }
                OutlinedButton(onClick = onDismiss) { Text("Close") }
            }
        }
        ReaderLoadState.READY -> PdfPageStage(
            state = state,
            onNoteClick = onNoteClick,
            fullscreen = fullscreen,
        )
    }
}

@Composable
private fun ReaderFullscreenOverlay(
    state: PdfReaderController,
    onExitFullscreen: () -> Unit,
) {
    val ready = state.loadState == ReaderLoadState.READY
    Box(
        modifier = Modifier.fillMaxSize().padding(10.dp),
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
            ReaderChip("Exit fullscreen", onClick = onExitFullscreen)
            ReaderToolDivider()
            ReaderChip("‹ Prev", enabled = ready && state.pageIndex > 0) { state.previousPage() }
            Text(
                "Page ${if (state.pageCount > 0) state.pageIndex + 1 else 0} / ${state.pageCount}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = InkSlate,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            ReaderChip("Next ›", enabled = ready && state.pageIndex < state.pageCount - 1) { state.nextPage() }
        }
    }
}

@Composable
private fun ReaderToolDivider() {
    Box(Modifier.width(1.dp).height(22.dp).background(PanelBorder))
}

@Composable
private fun ReaderChip(
    label: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    accent: Color = InkBlue,
    onClick: () -> Unit,
) {
    val bg = if (selected) accent.copy(alpha = 0.14f) else Color.White
    val border = if (selected) accent else PanelBorder
    val fg = when {
        !enabled -> Color(0xFFCBD5E1)
        selected -> accent
        else -> InkSlate
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = fg,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun ReaderBanner(
    text: String,
    bg: Color,
    fg: Color,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 3.dp)
            .background(bg, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = fg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        if (actionLabel != null && onAction != null) {
            CloudAction(actionLabel, color = fg, onClick = onAction)
        }
        if (onDismiss != null) {
            CloudAction("Dismiss", color = fg, onClick = onDismiss)
        }
    }
}

// ------------------------------------------------------------------ stage

@Composable
private fun PdfPageStage(
    state: PdfReaderController,
    onNoteClick: (Float, Float) -> Unit,
    fullscreen: Boolean = false,
) {
    val density = LocalDensity.current
    val zoom = state.zoom
    val pan = state.pan
    val geometry = state.pageGeometry
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(if (fullscreen) 0.dp else 16.dp)
            .clipToBounds()
            .pointerInput(state) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Scroll && event.keyboardModifiers.isCtrlPressed) {
                            val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                            if (dy < 0f) state.zoomIn() else if (dy > 0f) state.zoomOut()
                            if (dy != 0f) event.changes.forEach { it.consume() }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val availW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val availH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val viewport = PageViewport(
            viewportWidth = availW,
            viewportHeight = availH,
            pageWidthPt = geometry.widthPt.coerceAtLeast(1f),
            pageHeightPt = geometry.heightPt.coerceAtLeast(1f),
            zoom = zoom,
            pan = pan,
        )
        val pageW = with(density) { viewport.displayWidth.coerceAtLeast(1f).toDp() }
        val pageH = with(density) { viewport.displayHeight.coerceAtLeast(1f).toDp() }
        val panX = with(density) { pan.x.toDp() }
        val panY = with(density) { pan.y.toDp() }
        val currentPage = state.pageIndex
        var viewportSize by remember { mutableStateOf(IntSize.Zero) }
        val selState = remember(currentPage) { mutableStateOf<Pair<NormPoint, NormPoint>?>(null) }
        val inkState = remember(currentPage) { mutableStateOf<List<NormPoint>>(emptyList()) }

        Box(
            modifier = Modifier
                .offset(x = panX, y = panY)
                .wrapContentSize(Alignment.Center, unbounded = true)
                .size(pageW, pageH)
                .background(Color.White)
                .border(1.dp, PanelBorder),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = state.bitmap
            if (bmp == null) {
                if (state.renderError == null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                        Spacer(Modifier.height(8.dp))
                        Text("Rendering page…", color = MutedText, style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else {
                Image(
                    bitmap = bmp,
                    contentDescription = "PDF page ${currentPage + 1}",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.matchParentSize(),
                )

                Canvas(Modifier.matchParentSize()) {
                    val w = size.width
                    val h = size.height
                    val pageWidthPt = state.pageGeometry.widthPt.coerceAtLeast(1f)
                    if (w <= 0f || h <= 0f) return@Canvas

                    if (!state.contentChanged) {
                        val pageAnns = state.annotations.filter { it.pageIndex == currentPage }
                        for (a in pageAnns) {
                            val color = Color(annotationColorArgb(a.color))
                            val alpha = a.opacity.toFloat().coerceIn(0f, 1f)
                            when (a.kind) {
                                AnnotationKinds.HIGHLIGHT -> {
                                    val rects = parseRects(a.anchor)
                                    val highlightAlpha = alpha.coerceAtMost(data.HIGHLIGHT_OPACITY.toFloat())
                                    for (r in rects) {
                                        drawRect(
                                            color = color.copy(alpha = highlightAlpha),
                                            topLeft = Offset(r.x0 * w, r.y0 * h),
                                            size = Size((r.x1 - r.x0) * w, (r.y1 - r.y0) * h),
                                        )
                                    }
                                }
                                AnnotationKinds.UNDERLINE -> {
                                    val strokePx = max(1.5f, (a.width.toFloat() * w / pageWidthPt))
                                    for (r in parseRects(a.anchor)) {
                                        val y = (r.y1 * h).coerceIn(0f, h)
                                        drawLine(
                                            color = color.copy(alpha = alpha),
                                            start = Offset(r.x0 * w, y),
                                            end = Offset(r.x1 * w, y),
                                            strokeWidth = strokePx,
                                            cap = StrokeCap.Round,
                                        )
                                    }
                                }
                                AnnotationKinds.STRIKEOUT -> {
                                    val strokePx = max(1.5f, (a.width.toFloat() * w / pageWidthPt))
                                    for (r in parseRects(a.anchor)) {
                                        val y = ((r.y0 + r.y1) / 2f * h).coerceIn(0f, h)
                                        drawLine(
                                            color = color.copy(alpha = alpha),
                                            start = Offset(r.x0 * w, y),
                                            end = Offset(r.x1 * w, y),
                                            strokeWidth = strokePx,
                                            cap = StrokeCap.Round,
                                        )
                                    }
                                }
                                AnnotationKinds.INK -> {
                                    val strokePx = max(1.5f, (a.width.toFloat() * w / pageWidthPt))
                                    for (stroke in parseStrokes(a.anchor)) {
                                        if (stroke.size < 2) continue
                                        val path = Path()
                                        path.moveTo(stroke[0].x * w, stroke[0].y * h)
                                        for (i in 1 until stroke.size) {
                                            path.lineTo(stroke[i].x * w, stroke[i].y * h)
                                        }
                                        drawPath(
                                            path = path,
                                            color = color.copy(alpha = alpha),
                                            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                        )
                                    }
                                }
                                AnnotationKinds.NOTE -> {
                                    val p = parseNotePoint(a.anchor) ?: continue
                                    val c = Offset(p.x * w, p.y * h)
                                    val r = 9.dp.toPx()
                                    drawCircle(Color.White, radius = r + 1.5.dp.toPx(), center = c)
                                    drawCircle(color, radius = r, center = c)
                                    val lw = 1.6.dp.toPx()
                                    drawLine(
                                        Color.White,
                                        Offset(c.x - r * 0.45f, c.y - r * 0.2f),
                                        Offset(c.x + r * 0.45f, c.y - r * 0.2f),
                                        strokeWidth = lw,
                                        cap = StrokeCap.Round,
                                    )
                                    drawLine(
                                        Color.White,
                                        Offset(c.x - r * 0.45f, c.y + r * 0.2f),
                                        Offset(c.x, c.y + r * 0.2f),
                                        strokeWidth = lw,
                                        cap = StrokeCap.Round,
                                    )
                                }
                            }
                        }
                    }

                    // Transient selection rectangle (normalized page coordinates)
                    selState.value?.let { (a, b) ->
                        val l = min(a.x, b.x) * w
                        val t = min(a.y, b.y) * h
                        val r = max(a.x, b.x) * w
                        val bt = max(a.y, b.y) * h
                        drawRect(
                            color = InkBlue.copy(alpha = 0.16f),
                            topLeft = Offset(l, t),
                            size = Size(r - l, bt - t),
                        )
                        drawRect(
                            color = InkBlue,
                            topLeft = Offset(l, t),
                            size = Size(r - l, bt - t),
                            style = Stroke(width = 1.5.dp.toPx()),
                        )
                    }

                    // Transient ink stroke (normalized page coordinates)
                    val tmpInk = inkState.value
                    if (tmpInk.size >= 2) {
                        val strokePx = max(1.5f, (DEFAULT_ANNOTATION_WIDTH.toFloat() * w / pageWidthPt))
                        val path = Path()
                        path.moveTo(tmpInk[0].x * w, tmpInk[0].y * h)
                        for (i in 1 until tmpInk.size) path.lineTo(tmpInk[i].x * w, tmpInk[i].y * h)
                        drawPath(
                            path = path,
                            color = Color(annotationColorArgb(state.colorHex)).copy(alpha = 0.85f),
                            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                }

            }
        }

        // Transparent gesture layer spanning the whole viewport; pointer positions are in
        // viewport pixels and are mapped to normalized page coordinates through PageViewport.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged {
                    viewportSize = it
                    state.updateViewport(it.width.toFloat(), it.height.toFloat())
                }
                .pointerInput(state.pageIndex, state.tool, state.canAnnotate, viewportSize) {
                    val w = viewportSize.width.toFloat()
                    val h = viewportSize.height.toFloat()
                    if (w <= 0f || h <= 0f) return@pointerInput
                    fun viewportNow(): PageViewport = PageViewport(
                        viewportWidth = w,
                        viewportHeight = h,
                        pageWidthPt = state.pageGeometry.widthPt.coerceAtLeast(1f),
                        pageHeightPt = state.pageGeometry.heightPt.coerceAtLeast(1f),
                        zoom = state.zoom,
                        pan = state.pan,
                    )
                    fun vpPoint(pos: Offset): ViewportPoint = ViewportPoint(pos.x, pos.y)
                    fun toNorm(pos: Offset): NormPoint = viewportNow().toNorm(vpPoint(pos))
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val activeTool = state.tool
                            if (activeTool == PdfReaderTool.PAN) {
                                if (!canPanAtZoom(state.zoom)) continue
                                down.consume()
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.pressed) {
                                        val dx = change.position.x - change.previousPosition.x
                                        val dy = change.position.y - change.previousPosition.y
                                        if (dx != 0f || dy != 0f) state.panBy(dx, dy)
                                        change.consume()
                                    } else {
                                        change.consume()
                                        break
                                    }
                                }
                                continue
                            }
                            if (!state.canAnnotate || state.saving) continue
                            val downVp = viewportNow()
                            if (!downVp.contains(vpPoint(down.position))) continue
                            down.consume()
                            if (activeTool == PdfReaderTool.ERASER) {
                                val p = downVp.toNorm(vpPoint(down.position))
                                state.eraseAt(p.x, p.y)
                                continue
                            }
                            if (activeTool == PdfReaderTool.NOTE) {
                                val p = downVp.toNorm(vpPoint(down.position))
                                onNoteClick(p.x, p.y)
                                continue
                            }
                            if (activeTool == PdfReaderTool.PEN) {
                                val raw = mutableListOf<NormPoint>()
                                val first = toNorm(down.position)
                                raw.add(first)
                                var lastAccepted = first
                                inkState.value = listOf(first)
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    change.consume()
                                    if (change.pressed) {
                                        val np = toNorm(change.position)
                                        inkState.value = inkState.value + np
                                        if (hypot(np.x - lastAccepted.x, np.y - lastAccepted.y) >= INK_MIN_POINT_DISTANCE) {
                                            raw.add(np)
                                            lastAccepted = np
                                        }
                                    } else {
                                        raw.add(toNorm(change.position))
                                        inkState.value = emptyList()
                                        state.createInkAnnotation(raw.toList())
                                        break
                                    }
                                }
                                inkState.value = emptyList()
                            } else {
                                val first = toNorm(down.position)
                                selState.value = first to first
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    change.consume()
                                    if (change.pressed) {
                                        selState.value = first to toNorm(change.position)
                                    } else {
                                        val end = toNorm(change.position)
                                        selState.value = null
                                        state.createTextAnnotation(activeTool, normalizedRect(first.x, first.y, end.x, end.y))
                                        break
                                    }
                                }
                                selState.value = null
                            }
                        }
                    }
                },
        )

        if (state.rendering) {
            LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }
}

// ------------------------------------------------------------- side panel

private enum class ReaderPanelTab(val label: String) {
    ANNOTATIONS("Annotations"),
    PAGES("Pages"),
    OUTLINE("Outline"),
}

@Composable
private fun ReaderSidePanel(
    state: PdfReaderController,
    tab: ReaderPanelTab,
    onSelectTab: (ReaderPanelTab) -> Unit,
    modifier: Modifier,
    onClose: () -> Unit,
) {
    Column(modifier.background(Color.White)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            ReaderPanelTab.values().forEach { t ->
                PanelTabButton(label = t.label, selected = tab == t, onClick = { onSelectTab(t) })
            }
            Spacer(Modifier.weight(1f))
            CloudAction("Hide", color = MutedText, onClick = onClose)
        }
        HorizontalDivider(color = PanelBorder)
        when (tab) {
            ReaderPanelTab.ANNOTATIONS -> AnnotationsPanelBody(state, Modifier.fillMaxSize())
            ReaderPanelTab.PAGES -> PagesPanelBody(state, Modifier.fillMaxSize())
            ReaderPanelTab.OUTLINE -> OutlinePanelBody(state, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun PanelTabButton(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) InkBlue else MutedText,
            maxLines = 1,
        )
        Spacer(Modifier.height(3.dp))
        Box(
            Modifier
                .width(18.dp)
                .height(2.dp)
                .background(if (selected) InkBlue else Color.Transparent, RoundedCornerShape(1.dp)),
        )
    }
}

@Composable
private fun AnnotationsPanelBody(
    state: PdfReaderController,
    modifier: Modifier,
) {
    var confirmClear by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<LibraryAnnotation?>(null) }
    Column(modifier) {
        if (state.annotations.isNotEmpty() && !state.contentChanged) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "${state.annotations.size} annotation(s)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedText,
                )
                Spacer(Modifier.weight(1f))
                CloudAction(
                    "Clear all",
                    color = DangerRed,
                    enabled = state.canAnnotate && !state.saving,
                    onClick = { confirmClear = true },
                )
            }
        }

        when {
            state.contentChanged -> Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), contentAlignment = Alignment.TopCenter) {
                Text(
                    PDF_CONTENT_CHANGED_MESSAGE,
                    color = RedText,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            }
            state.annotationsLoading && state.annotations.isEmpty() -> Column(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 3.dp)
                Spacer(Modifier.height(8.dp))
                Text("Loading annotations…", color = MutedText, style = MaterialTheme.typography.bodySmall)
            }
            state.annotationsError != null && state.annotations.isEmpty() -> Column(
                Modifier.weight(1f).fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Could not load annotations", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = DangerRed)
                Spacer(Modifier.height(6.dp))
                Text(state.annotationsError ?: "", style = MaterialTheme.typography.bodySmall, color = MutedText, textAlign = TextAlign.Center)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { state.loadAnnotations() }) { Text("Retry") }
            }
            state.annotations.isEmpty() -> Column(
                Modifier.weight(1f).fillMaxWidth().padding(22.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("No annotations yet", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = InkSlate)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Use Highlighter, Underline, Strikeout, Pen, Note, Eraser or Bookmark to annotate this PDF. Annotations sync to Cloud Library for the current file content.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedText,
                    textAlign = TextAlign.Center,
                )
            }
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(state.annotations, key = { it.id }) { a ->
                    AnnotationRow(
                        annotation = a,
                        onClick = { state.goToPage(a.pageIndex) },
                        onDelete = { state.deleteAnnotation(a) },
                        onEdit = if (a.kind == AnnotationKinds.NOTE) ({ editingNote = a }) else null,
                        deleteEnabled = state.canAnnotate && !state.saving,
                    )
                    HorizontalDivider(color = PanelBorder)
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all annotations", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Remove all annotations for the current content of this file? This cannot be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkSlate,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    state.clearAll()
                }) { Text("Clear all", color = DangerRed, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }

    editingNote?.let { note ->
        NoteInputDialog(
            pageIndex = note.pageIndex,
            initialText = note.note,
            editing = true,
            onDismiss = { editingNote = null },
            onSave = { text ->
                state.updateNoteText(note, text)
            },
        )
    }
}

// ------------------------------------------------------------------- pages

@Composable
private fun PagesPanelBody(state: PdfReaderController, modifier: Modifier) {
    if (state.pageCount <= 0) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("No pages to preview", color = MutedText, style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    LazyColumn(modifier) {
        items(count = state.pageCount, key = { it }) { index ->
            PageThumbnailRow(state = state, index = index)
            HorizontalDivider(color = PanelBorder)
        }
    }
}

@Composable
private fun PageThumbnailRow(state: PdfReaderController, index: Int) {
    LaunchedEffect(state, index) { state.requestThumbnail(index) }
    val bmp = state.thumbnailFor(index)
    val failed = state.thumbnailFailedFor(index)
    val current = state.pageIndex == index
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (current) SoftBlueBg else Color.White)
            .clickable { state.goToPage(index) }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .width(96.dp)
                .height(124.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFFF8FAFC))
                .border(
                    width = if (current) 2.dp else 1.dp,
                    color = if (current) InkBlue else PanelBorder,
                    shape = RoundedCornerShape(6.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            when {
                bmp != null -> Image(
                    bitmap = bmp,
                    contentDescription = "Page ${index + 1} thumbnail",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(2.dp),
                )
                failed -> Text(
                    "Page ${index + 1}\nunavailable",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedText,
                    textAlign = TextAlign.Center,
                )
                else -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                "Page ${index + 1}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                color = if (current) InkBlue else InkSlate,
            )
            Text(
                if (current) "Current page" else "Click to open",
                style = MaterialTheme.typography.bodySmall,
                color = if (current) InkBlue else MutedText,
            )
        }
    }
}

// ----------------------------------------------------------------- outline

@Composable
private fun OutlinePanelBody(state: PdfReaderController, modifier: Modifier) {
    when {
        state.outlineLoading && state.outline.isEmpty() -> Column(
            modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            Spacer(Modifier.height(8.dp))
            Text("Loading outline…", color = MutedText, style = MaterialTheme.typography.bodySmall)
        }
        state.outline.isEmpty() -> Column(
            modifier.fillMaxSize().padding(22.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("No outline", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = InkSlate)
            Spacer(Modifier.height(6.dp))
            Text(
                "This PDF has no built-in table of contents. Use Pages to jump to a page, or add bookmarks from the toolbar.",
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
                textAlign = TextAlign.Center,
            )
        }
        else -> {
            val collapsed = remember(state.outline) { mutableStateMapOf<String, Boolean>() }
            val rows = flattenPdfOutline(state.outline, collapsed.filterValues { it }.keys)
            LazyColumn(modifier) {
                items(rows, key = { it.key }) { row ->
                    OutlineItemRow(
                        row = row,
                        currentPage = state.pageIndex,
                        onClick = { state.goToPage(row.entry.pageIndex) },
                        onToggle = { collapsed[row.key] = !(collapsed[row.key] ?: false) },
                    )
                }
            }
        }
    }
}

@Composable
private fun OutlineItemRow(
    row: PdfOutlineRow,
    currentPage: Int,
    onClick: () -> Unit,
    onToggle: () -> Unit,
) {
    val current = row.entry.pageIndex == currentPage
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (current) SoftBlueBg else Color.White)
            .clickable(onClick = onClick)
            .padding(start = (8 + min(row.depth, 8) * 14).dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (row.hasChildren) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (row.collapsed) "▸" else "▾", color = MutedText, fontSize = 13.sp)
            }
        } else {
            Spacer(Modifier.width(20.dp))
        }
        Text(
            row.entry.title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (row.depth == 0) FontWeight.SemiBold else FontWeight.Normal,
            color = if (current) InkBlue else InkSlate,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "p.${row.entry.pageIndex + 1}",
            style = MaterialTheme.typography.bodySmall,
            color = if (current) InkBlue else MutedText,
        )
    }
}

// ------------------------------------------------------------- annotations

@Composable
private fun AnnotationRow(
    annotation: LibraryAnnotation,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onEdit: (() -> Unit)? = null,
    deleteEnabled: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier
                    .size(11.dp)
                    .clip(CircleShape)
                    .background(Color(annotationColorArgb(annotation.color))),
            )
            Text(
                annotationKindLabel(annotation.kind),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = InkSlate,
            )
            Text(
                "· Page ${annotation.pageIndex + 1}",
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
            )
            Spacer(Modifier.weight(1f))
            if (onEdit != null) {
                CloudAction("Edit", color = InkBlue, enabled = deleteEnabled, onClick = onEdit)
            }
            CloudAction("Delete", color = DangerRed, enabled = deleteEnabled, onClick = onDelete)
        }
        val summary = annotationSummary(annotation)
        if (summary.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = if (annotation.kind == AnnotationKinds.INK) MutedText else InkSlate,
                maxLines = if (annotation.kind == AnnotationKinds.NOTE) 5 else 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun NoteInputDialog(
    pageIndex: Int,
    initialText: String = "",
    editing: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (editing) "Edit note · Page ${pageIndex + 1}" else "Add note · Page ${pageIndex + 1}",
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Note") },
                    placeholder = { Text("Write a note for this spot…") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 130.dp),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "An empty note is not saved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedText,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.trim().isNotEmpty(),
                onClick = {
                    val clean = text
                    onDismiss()
                    onSave(clean)
                },
            ) { Text(if (editing) "Save changes" else "Save note") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

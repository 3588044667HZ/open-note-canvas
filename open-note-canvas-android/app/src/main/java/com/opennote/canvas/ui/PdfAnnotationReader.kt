package com.opennote.canvas.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.ViewParent
import android.view.Window
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.opennote.canvas.core.AnnotationKinds
import com.opennote.canvas.core.LibraryAnnotation
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.library.CloudLibraryState
import com.opennote.canvas.library.NormPoint
import com.opennote.canvas.library.NormRect
import com.opennote.canvas.library.OutlineEntry
import com.opennote.canvas.library.PdfAnnotationAnchors
import com.opennote.canvas.library.PdfAnnotationDefaults
import com.opennote.canvas.library.PdfAnnotationGeometry
import com.opennote.canvas.library.PdfAnnotationInfo
import com.opennote.canvas.library.PdfAnnotationPalette
import com.opennote.canvas.library.PdfBoxMemory
import com.opennote.canvas.library.PdfEditPlan
import com.opennote.canvas.library.PdfFullscreen
import com.opennote.canvas.library.PdfOutline
import com.opennote.canvas.library.PdfOutlineRow
import com.opennote.canvas.library.PdfPageEditor
import com.opennote.canvas.library.PdfPanelTab
import com.opennote.canvas.library.PdfReaderState
import com.opennote.canvas.library.PdfReaderTool
import com.opennote.canvas.library.PdfReaderUiState
import com.opennote.canvas.library.PdfViewport
import com.opennote.canvas.library.PdfZoom
import com.opennote.canvas.library.TextLayerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-screen PDF annotation reader overlay for Cloud Library PDFs.
 * Rendering: android.graphics.pdf.PdfRenderer (whole-page fit + Prev/Next).
 * Text layer: PdfBox-Android (normalized fragments cached per page).
 * Annotations: independent overlay persisted via core LibraryApi (see PdfReaderState).
 */
@Composable
fun PdfAnnotationReaderOverlay(
    file: LibraryFile,
    state: CloudLibraryState,
    onClose: () -> Unit,
    onOpenAsCanvasNote: ((LibraryFile) -> Unit)? = null,
    pdfImporting: Boolean = false,
    initialPage: Int = 0,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val reader = remember(file.id, initialPage) {
        PdfReaderState(
            context = context.applicationContext,
            file = file,
            downloadPdf = { onProgress -> state.readerDownloadPdf(file, onProgress) },
            fetchAnnotations = { state.readerFetchAnnotations(file) },
            saveAnnotationRemote = { id, kind, pageIndex, anchor, quote, note, color, opacity, width, rev ->
                state.readerSaveAnnotation(file, id, kind, pageIndex, anchor, quote, note, color, opacity, width, rev)
            },
            deleteAnnotationRemote = { id -> state.readerDeleteAnnotation(id) },
            clearAnnotationsRemote = { state.readerClearAnnotations(file) },
            onToast = { message -> state.postMessage(message) },
            initialPage = initialPage,
            onPageChanged = { pageIndex, pageCount ->
                state.onReaderPageChanged(file, pageIndex, pageCount)
            },
        )
    }
    DisposableEffect(reader) {
        onDispose {
            reader.close()
            restoreActivitySystemBars(activity)
        }
    }

    val ui = reader.ui
    var fullscreen by rememberSaveable(file.id) { mutableStateOf(false) }
    var outlineOpen by remember(file.id) { mutableStateOf(false) }
    var editPagesOpen by remember(file.id) { mutableStateOf(false) }
    var notePoint by remember(file.id) { mutableStateOf<NormPoint?>(null) }
    var editingNote by remember(file.id) { mutableStateOf<LibraryAnnotation?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(ui.pageEditNotice) {
        if (ui.pageEditNotice != null) {
            delay(4000L)
            reader.clearPageEditNotice()
        }
    }
    val outlineEntries = remember(ui.outline) {
        PdfOutline.flatten(ui.outline, emptySet()).map { row ->
            OutlineEntry(
                id = "pdf-${row.key}",
                title = row.title,
                level = row.depth + 1,
                pageIndex = row.pageIndex,
            )
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogView = LocalView.current
        val dialogActivity = remember(dialogView, activity) {
            dialogView.context.findActivity() ?: activity
        }
        BackHandler(enabled = fullscreen && !outlineOpen) { fullscreen = false }
        DisposableEffect(fullscreen, dialogView, dialogActivity) {
            val controllers = collectSystemBarControllers(dialogView, dialogActivity)
            applySystemBars(controllers, fullscreen)
            onDispose { restoreSystemBars(controllers) }
        }
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Box(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (PdfFullscreen.topBarVisible(fullscreen)) {
                                Modifier.statusBarsPadding().navigationBarsPadding()
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    if (PdfFullscreen.topBarVisible(fullscreen)) {
                        ReaderTopBar(
                            reader = reader,
                            ui = ui,
                            onClose = onClose,
                            onDownload = { state.download(file) },
                            onOpenAsCanvasNote = onOpenAsCanvasNote?.let { callback -> { callback(file) } },
                            pdfImporting = pdfImporting,
                            onFullscreen = { fullscreen = true },
                            onOutline = { outlineOpen = true },
                            onEdit = {
                                reader.setPanelOpen(false)
                                outlineOpen = false
                                editPagesOpen = true
                            },
                        )
                        if (ui.exporting) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        ui.pageEditNotice?.let { msg ->
                            NoticeBanner(text = msg)
                        }
                        ui.exportNotice?.let { msg ->
                            NoticeBanner(text = msg)
                        }
                        ui.exportError?.let { err ->
                            NoticeBanner(text = err, isError = true)
                        }
                        if (ui.annotationsLoading) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        if (ui.shaMismatch) {
                            NoticeBanner(text = PdfReaderState.MISMATCH_MESSAGE, isError = true)
                        }
                        if (ui.textLayerStatus == TextLayerStatus.UNAVAILABLE) {
                            NoticeBanner(text = "Text selection unavailable for this PDF. Pen, Note and Bookmark still work.")
                        }
                        ui.annotationsError?.let { err ->
                            NoticeBanner(
                                text = "Annotations failed to load: $err",
                                isError = true,
                                onRetry = { reader.refreshAnnotations() },
                            )
                        }
                    }
                    when {
                        ui.loading -> CloudLoadingBox(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            hint = loadingHint(ui),
                        )
                        ui.error != null -> CloudErrorBox(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            message = ui.error!!,
                        ) { reader.start() }
                        else -> PdfPageArea(
                            reader = reader,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            fullscreen = fullscreen,
                            onTapForNote = { notePoint = it },
                        )
                    }
                    if (PdfFullscreen.hintVisible(fullscreen)) {
                        Text(
                            text = toolHint(ui),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 3.dp),
                        )
                    }
                }

                if (PdfFullscreen.panelVisible(fullscreen, ui.panelOpen)) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(Color.Black.copy(alpha = 0.28f))
                            .clickable { reader.setPanelOpen(false) },
                    )
                    ReaderPanel(
                        reader = reader,
                        onRequestClear = { confirmClear = true },
                        onEditNote = { editingNote = it },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding(),
                    )
                }

                if (PdfFullscreen.floatingControlsVisible(fullscreen)) {
                    ReaderFullscreenControls(
                        reader = reader,
                        ui = ui,
                        onExitFullscreen = { fullscreen = false },
                        onOutline = { outlineOpen = true },
                    )
                }
                if (outlineOpen) {
                    DocumentOutlineDrawer(
                        entries = outlineEntries,
                        loading = ui.outlineLoading,
                        currentId = outlineEntries.firstOrNull { it.pageIndex == ui.pageIndex }?.id,
                        onDismiss = { outlineOpen = false },
                        onSelect = { entry ->
                            entry.pageIndex?.let { reader.goToPage(it) }
                            outlineOpen = false
                        },
                    )
                }
                if (editPagesOpen) {
                    PdfPageEditSheet(
                        pageCount = ui.pageCount,
                        originalFileName = file.name,
                        onRenderThumbnail = { originalIndex ->
                            reader.renderEditThumbnail(originalIndex)
                        },
                        onSaveCopy = { plan ->
                            savePageEditedCopy(context, reader, state, file, plan)
                        },
                        onClose = { editPagesOpen = false },
                        onSaved = { created ->
                            editPagesOpen = false
                            reader.onPageEditSaved(created.name)
                        },
                    )
                }
            }
        }

        if (confirmClear) {
            AlertDialog(
                onDismissRequest = { confirmClear = false },
                title = { Text("Clear all annotations") },
                text = { Text("Delete all annotations for this file on the current content? This cannot be undone.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmClear = false
                        reader.clearAllAnnotations()
                    }) { Text("Clear all", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
                },
            )
        }

        val target = notePoint
        if (target != null) {
            NoteInputDialog(
                colorHex = ui.color,
                onDismiss = { notePoint = null },
                onConfirm = { text ->
                    val page = reader.ui.pageIndex
                    notePoint = null
                    reader.createNote(page, target.x, target.y, text)
                },
            )
        }

        val editing = editingNote
        if (editing != null) {
            NoteInputDialog(
                colorHex = editing.color,
                initialText = editing.note,
                title = "Edit note",
                onDismiss = { editingNote = null },
                onConfirm = { text ->
                    editingNote = null
                    reader.editNote(editing, text)
                },
            )
        }
    }
}

private fun loadingHint(ui: PdfReaderUiState): String {
    val p = ui.loadProgress
    return if (p != null) "Downloading PDF... ${(p * 100).toInt()}%" else "Loading PDF..."
}

private fun toolHint(ui: PdfReaderUiState): String = when {
    ui.tool == PdfReaderTool.ERASER -> "Eraser: tap an annotation on this page to delete it"
    ui.tool == PdfReaderTool.PEN -> "Pen: drag on the page to draw ink"
    ui.tool == PdfReaderTool.NOTE -> "Note: tap the page to add a note"
    ui.tool == PdfReaderTool.PAN ->
        if (ui.zoom > PdfZoom.MIN) "Pan: drag to move the zoomed page" else "Pan: zoom in with + first, then drag to pan"
    ui.textLayerStatus == TextLayerStatus.UNAVAILABLE ->
        "Text selection unavailable on this PDF — use Pen or Note (or Bookmark)"
    ui.tool == PdfReaderTool.HIGHLIGHT -> "Highlighter: drag a box across text to highlight"
    ui.tool == PdfReaderTool.UNDERLINE -> "Underline: drag a box across text"
    else -> "Strikeout: drag a box across text"
}

// ---------- top bar ----------

@Composable
private fun ReaderTopBar(
    reader: PdfReaderState,
    ui: PdfReaderUiState,
    onClose: () -> Unit,
    onDownload: () -> Unit,
    onOpenAsCanvasNote: (() -> Unit)? = null,
    pdfImporting: Boolean = false,
    onFullscreen: () -> Unit = {},
    onOutline: () -> Unit = {},
    onEdit: () -> Unit = {},
) {
    val file = reader.file
    val bookmarked = ui.annotations.any {
        it.kind == AnnotationKinds.BOOKMARK && it.pageIndex == ui.pageIndex
    }
    val ready = !ui.loading && ui.error == null && ui.pageCount > 0
    val bookmarkEnabled = ready && !ui.bookmarkBusy && !ui.shaMismatch &&
        ui.annotationsLoaded && !ui.annotationsLoading
    val busy = ui.annotationOpBusy || ui.savingCount > 0 || ui.deletingIds.isNotEmpty() ||
        ui.clearing || ui.bookmarkBusy
    val historyEnabled = ready && !ui.shaMismatch && ui.annotationsLoaded && !ui.annotationsLoading &&
        ui.annotationsError == null && !busy
    val undoEnabled = historyEnabled && ui.canUndo
    val redoEnabled = historyEnabled && ui.canRedo

    Surface(tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onClose,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text("Close", fontSize = 12.sp) }
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                )
                TextButton(
                    onClick = onFullscreen,
                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text("Fullscreen", fontSize = 11.sp, maxLines = 1) }
                TextButton(
                    onClick = { reader.exportAnnotatedPdf() },
                    enabled = ready && !ui.exporting,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text(if (ui.exporting) "Exporting…" else "Export PDF", fontSize = 11.sp, maxLines = 1) }
                if (onOpenAsCanvasNote != null) {
                    TextButton(
                        onClick = onOpenAsCanvasNote,
                        enabled = ready && !pdfImporting,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) { Text(if (pdfImporting) "Importing…" else "Open as note", fontSize = 11.sp, maxLines = 1) }
                }
                TextButton(
                    onClick = onDownload,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text("Download", fontSize = 12.sp) }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { reader.previousPage() },
                    enabled = ready && ui.pageIndex > 0,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text("Prev", fontSize = 12.sp) }
                Text(
                    text = "${if (ui.pageCount > 0) ui.pageIndex + 1 else 0} / ${ui.pageCount.coerceAtLeast(1)}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(
                    onClick = { reader.nextPage() },
                    enabled = ready && ui.pageIndex < ui.pageCount - 1,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text("Next", fontSize = 12.sp) }
                TextButton(
                    onClick = onOutline,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    BiIcon(Bi.LIST_NESTED, contentDescription = "Outline", size = 15.sp)
                    Text("Outline", fontSize = 12.sp, maxLines = 1)
                }
                TextButton(
                    onClick = onEdit,
                    enabled = ready && reader.sourcePdfFile() != null && !ui.exporting,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    BiIcon(Bi.PENCIL_SQUARE, contentDescription = "Edit pages", size = 14.sp)
                    Spacer(Modifier.width(3.dp))
                    Text("Edit", fontSize = 12.sp, maxLines = 1)
                }
                Spacer(Modifier.width(6.dp))
                TextButton(
                    onClick = { reader.zoomOut() },
                    enabled = ready && ui.zoom > PdfZoom.MIN + 1e-4f,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text("−", fontSize = 16.sp) }
                Text(
                    text = "${PdfZoom.percent(ui.zoom)}%",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(
                    onClick = { reader.zoomIn() },
                    enabled = ready && ui.zoom < PdfZoom.MAX - 1e-4f,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text("+", fontSize = 16.sp) }
                TextButton(
                    onClick = { reader.resetZoom() },
                    enabled = ready && (ui.zoom > PdfZoom.MIN + 1e-4f || ui.panX != 0f || ui.panY != 0f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text("Fit", fontSize = 12.sp) }
                Spacer(Modifier.width(6.dp))
                TextButton(
                    onClick = { reader.toggleBookmark(ui.pageIndex) },
                    enabled = bookmarkEnabled,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    val color = if (bookmarked) Color(0xFFF9A825) else MaterialTheme.colorScheme.primary
                    Text(
                        text = if (bookmarked) "★ Bookmark" else "☆ Bookmark",
                        fontSize = 12.sp,
                        color = if (bookmarkEnabled) color else color.copy(alpha = 0.5f),
                    )
                }
                TextButton(
                    onClick = { reader.setPanelOpen(!ui.panelOpen) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text("Panels (${ui.annotations.size})", fontSize = 12.sp, maxLines = 1) }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(
                    onClick = { reader.undo() },
                    enabled = undoEnabled,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp),
                ) { Text("Undo", fontSize = 12.sp, maxLines = 1) }
                TextButton(
                    onClick = { reader.redo() },
                    enabled = redoEnabled,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp),
                ) { Text("Redo", fontSize = 12.sp, maxLines = 1) }
                for (tool in PdfReaderTool.entries) {
                    if (ui.tool == tool) {
                        FilledTonalButton(
                            onClick = { reader.setTool(tool) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text(tool.label, fontSize = 12.sp, maxLines = 1) }
                    } else {
                        TextButton(
                            onClick = { reader.setTool(tool) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text(tool.label, fontSize = 12.sp, maxLines = 1) }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Color",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                for (hex in PdfAnnotationPalette.COLORS) {
                    val selected = ui.color.equals(hex, ignoreCase = true)
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color(PdfAnnotationPalette.parseColor(hex)))
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color(0xFFB0BEC5),
                                shape = CircleShape,
                            )
                            .clickable { reader.setColor(hex) },
                    )
                }
                Spacer(Modifier.weight(1f))
                if (ui.exporting) {
                    Text(
                        text = "Exporting PDF...",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else if (busy) {
                    Text(
                        text = "Saving...",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun NoticeBanner(
    text: String,
    isError: Boolean = false,
    onRetry: (() -> Unit)? = null,
) {
    val container = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
    val content = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
    Surface(color = container, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = content,
                modifier = Modifier.weight(1f),
            )
            if (onRetry != null) {
                TextButton(
                    onClick = onRetry,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp),
                ) { Text("Retry", fontSize = 11.sp, color = content) }
            }
        }
    }
}

// ---------- fullscreen floating controls ----------

private val ReaderPageBackground = Color(0xFFEFE8D4)
private val ReaderFullscreenBackground = Color(0xFF121518)
private val ReaderFullscreenControlBackground = Color(0xD9101418)

@Composable
private fun ReaderFullscreenControls(
    reader: PdfReaderState,
    ui: PdfReaderUiState,
    onExitFullscreen: () -> Unit,
    onOutline: () -> Unit = {},
) {
    val ready = !ui.loading && ui.error == null && ui.pageCount > 0
    val controlColors = ButtonDefaults.textButtonColors(
        contentColor = Color.White,
        disabledContentColor = Color.White.copy(alpha = 0.38f),
    )
    // Layout-only overlay: only the two compact Surface bars (and their buttons) take touches, so
    // the rest of the page keeps receiving pan gestures underneath.
    Box(Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(8.dp),
            shape = RoundedCornerShape(20.dp),
            color = ReaderFullscreenControlBackground,
            contentColor = Color.White,
            tonalElevation = 0.dp,
            shadowElevation = 2.dp,
        ) {
            TextButton(
                onClick = onExitFullscreen,
                colors = controlColors,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp),
            ) { Text("Exit fullscreen", fontSize = 12.sp, maxLines = 1) }
        }
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            shape = RoundedCornerShape(22.dp),
            color = ReaderFullscreenControlBackground,
            contentColor = Color.White,
            tonalElevation = 0.dp,
            shadowElevation = 2.dp,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                TextButton(
                    onClick = { reader.previousPage() },
                    enabled = ready && ui.pageIndex > 0,
                    colors = controlColors,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(40.dp),
                ) { Text("Prev", fontSize = 13.sp, maxLines = 1) }
                Text(
                    text = "${if (ui.pageCount > 0) ui.pageIndex + 1 else 0} / ${ui.pageCount.coerceAtLeast(1)}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                TextButton(
                    onClick = { reader.nextPage() },
                    enabled = ready && ui.pageIndex < ui.pageCount - 1,
                    colors = controlColors,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(40.dp),
                ) { Text("Next", fontSize = 13.sp, maxLines = 1) }
                TextButton(
                    onClick = onOutline,
                    colors = controlColors,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(40.dp),
                ) {
                    BiIcon(Bi.LIST_NESTED, contentDescription = "Outline", tint = Color.White, size = 16.sp)
                    Spacer(Modifier.width(4.dp))
                    Text("Outline", fontSize = 13.sp, maxLines = 1)
                }
            }
        }
    }
}

// ---------- page + annotation overlay ----------

@Composable
private fun PdfPageArea(
    reader: PdfReaderState,
    modifier: Modifier = Modifier,
    fullscreen: Boolean = false,
    onTapForNote: (NormPoint) -> Unit,
) {
    val ui = reader.ui
    val density = LocalDensity.current
    val gestureTool = PdfFullscreen.gestureTool(ui.tool, fullscreen)
    var selectionStart by remember(ui.pageIndex) { mutableStateOf<NormPoint?>(null) }
    var selectionEnd by remember(ui.pageIndex) { mutableStateOf<NormPoint?>(null) }
    var livePen by remember(ui.pageIndex) { mutableStateOf<List<NormPoint>>(emptyList()) }

    LaunchedEffect(ui.pageIndex, ui.tool, fullscreen) {
        selectionStart = null
        selectionEnd = null
        livePen = emptyList()
    }

    val pageBackground = if (fullscreen) ReaderFullscreenBackground else ReaderPageBackground
    BoxWithConstraints(modifier.background(pageBackground).clipToBounds()) {
        val availWpx = with(density) { maxWidth.toPx() }.toInt().coerceAtLeast(1)
        val availHpx = with(density) { maxHeight.toPx() }.toInt().coerceAtLeast(1)
        LaunchedEffect(availWpx, availHpx, reader, ui.pageIndex) {
            reader.setViewport(availWpx, availHpx)
        }
        val bmp = ui.bitmap
        val pageError = ui.pageError
        when {
            pageError != null -> CloudErrorBox(Modifier.fillMaxSize(), pageError) { reader.retryPage() }
            bmp == null -> CloudLoadingBox(Modifier.fillMaxSize(), hint = "Rendering page...")
            else -> {
                val rect = PdfViewport.displayRect(
                    viewportW = availWpx.toFloat(),
                    viewportH = availHpx.toFloat(),
                    pageWidthPt = ui.pageWidthPt,
                    pageHeightPt = ui.pageHeightPt,
                    zoom = ui.zoom,
                    panX = ui.panX,
                    panY = ui.panY,
                )
                val boxW = with(density) { rect.width.coerceAtLeast(1f).toDp() }
                val boxH = with(density) { rect.height.coerceAtLeast(1f).toDp() }
                Box(
                    modifier = Modifier
                        .offset { IntOffset(rect.x.roundToInt(), rect.y.roundToInt()) }
                        .size(boxW, boxH)
                        .background(Color.White),
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Page ${ui.pageIndex + 1}",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize(),
                    )
                    PageAnnotationCanvas(
                        reader = reader,
                        selectionStart = selectionStart,
                        selectionEnd = selectionEnd,
                        livePen = livePen,
                    )
                    if (ui.pageLoading) {
                        LinearProgressIndicator(
                            Modifier.fillMaxWidth().align(Alignment.TopCenter),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(gestureTool, ui.pageIndex, reader, fullscreen) {
                            fun norm(offset: Offset): NormPoint? {
                                val st = reader.ui
                                if (st.pageWidthPt <= 0f || st.pageHeightPt <= 0f) return null
                                if (size.width <= 0 || size.height <= 0) return null
                                return PdfViewport.viewportToNorm(
                                    px = offset.x,
                                    py = offset.y,
                                    viewportW = size.width.toFloat(),
                                    viewportH = size.height.toFloat(),
                                    pageWidthPt = st.pageWidthPt,
                                    pageHeightPt = st.pageHeightPt,
                                    zoom = st.zoom,
                                    panX = st.panX,
                                    panY = st.panY,
                                )
                            }

                            if (!PdfFullscreen.allowsAnnotationGestures(fullscreen)) {
                                // Fullscreen hides annotation tools: drags only pan a zoomed page and
                                // never create/modify marks by accident.
                                detectDragGestures(
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        reader.panBy(dragAmount.x, dragAmount.y)
                                    },
                                )
                            } else when (gestureTool) {
                                PdfReaderTool.PAN -> detectDragGestures(
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        reader.panBy(dragAmount.x, dragAmount.y)
                                    },
                                )

                                PdfReaderTool.NOTE -> detectTapGestures { offset ->
                                    norm(offset)?.let(onTapForNote)
                                }

                                PdfReaderTool.ERASER -> detectTapGestures { offset ->
                                    norm(offset)?.let { reader.eraseAt(it.x, it.y) }
                                }

                                PdfReaderTool.PEN -> detectDragGestures(
                                    onDragStart = { offset ->
                                        val p = norm(offset)
                                        livePen = if (p == null) emptyList() else listOf(p)
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val p = norm(change.position)
                                        if (p != null) {
                                            livePen = PdfAnnotationGeometry.addInkPoint(livePen, p)
                                        }
                                    },
                                    onDragEnd = {
                                        val points = livePen
                                        livePen = emptyList()
                                        if (points.isNotEmpty()) reader.commitInk(ui.pageIndex, points)
                                    },
                                    onDragCancel = { livePen = emptyList() },
                                )

                                else -> detectDragGestures(
                                    onDragStart = { offset ->
                                        val p = norm(offset)
                                        selectionStart = p
                                        selectionEnd = p
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val p = norm(change.position)
                                        if (p != null) selectionEnd = p
                                    },
                                    onDragEnd = {
                                        val s = selectionStart
                                        val e = selectionEnd
                                        selectionStart = null
                                        selectionEnd = null
                                        if (s != null && e != null) {
                                            val rect = PdfAnnotationGeometry.normalizeRect(s.x, s.y, e.x, e.y)
                                            if (rect == null || rect.width < 0.002f || rect.height < 0.002f) {
                                                reader.notifyUser("Drag across text to select")
                                            } else if (gestureTool.isTextSelection) {
                                                reader.commitTextSelection(ui.pageIndex, rect)
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        selectionStart = null
                                        selectionEnd = null
                                    },
                                )
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun PageAnnotationCanvas(
    reader: PdfReaderState,
    selectionStart: NormPoint?,
    selectionEnd: NormPoint?,
    livePen: List<NormPoint>,
) {
    val ui = reader.ui
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val ptToPx = w / ui.pageWidthPt.coerceAtLeast(1f)

        for (a in ui.annotations) {
            if (a.pageIndex != ui.pageIndex) continue
            val color = Color(PdfAnnotationPalette.parseColor(a.color))
            val alpha = a.opacity.toFloat().coerceIn(0f, 1f)
            when (a.kind) {
                AnnotationKinds.HIGHLIGHT -> {
                    for (r in PdfAnnotationAnchors.parseRects(a.anchor)) {
                        drawRect(
                            color = color.copy(alpha = alpha),
                            topLeft = Offset(r.x0 * w, r.y0 * h),
                            size = Size(r.width * w, r.height * h),
                        )
                    }
                }

                AnnotationKinds.UNDERLINE -> {
                    val stroke = (a.width.toFloat() * ptToPx).coerceAtLeast(1.5f)
                    for (r in PdfAnnotationAnchors.parseRects(a.anchor)) {
                        val y = (r.y1 * h - stroke / 2f).coerceIn(0f, h)
                        drawLine(
                            color = color.copy(alpha = alpha),
                            start = Offset(r.x0 * w, y),
                            end = Offset(r.x1 * w, y),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                    }
                }

                AnnotationKinds.STRIKEOUT -> {
                    val stroke = (a.width.toFloat() * ptToPx).coerceAtLeast(1.5f)
                    for (r in PdfAnnotationAnchors.parseRects(a.anchor)) {
                        val y = ((r.y0 + r.y1) * 0.5f * h).coerceIn(0f, h)
                        drawLine(
                            color = color.copy(alpha = alpha),
                            start = Offset(r.x0 * w, y),
                            end = Offset(r.x1 * w, y),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                    }
                }

                AnnotationKinds.INK -> {
                    val stroke = (a.width.toFloat() * ptToPx).coerceAtLeast(1f)
                    for (points in PdfAnnotationAnchors.parseStrokes(a.anchor)) {
                        if (points.size < 2) continue
                        val path = Path()
                        path.moveTo(points[0].x * w, points[0].y * h)
                        for (i in 1 until points.size) {
                            path.lineTo(points[i].x * w, points[i].y * h)
                        }
                        drawPath(
                            path = path,
                            color = color.copy(alpha = alpha),
                            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                }

                AnnotationKinds.NOTE -> {
                    val p = PdfAnnotationAnchors.parseNoteAnchor(a.anchor) ?: continue
                    val cx = p.x * w
                    val cy = p.y * h
                    val radius = 10.dp.toPx().coerceIn(5f, (w * 0.06f).coerceAtLeast(5f))
                    drawCircle(
                        color = color.copy(alpha = 0.30f * alpha),
                        radius = radius * 1.7f,
                        center = Offset(cx, cy),
                    )
                    drawCircle(color = color.copy(alpha = alpha), radius = radius, center = Offset(cx, cy))
                    drawCircle(
                        color = Color.White,
                        radius = radius,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                    val lineW = 1.5.dp.toPx()
                    drawLine(
                        color = Color.White,
                        start = Offset(cx - radius * 0.45f, cy - radius * 0.22f),
                        end = Offset(cx + radius * 0.45f, cy - radius * 0.22f),
                        strokeWidth = lineW,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = Color.White,
                        start = Offset(cx - radius * 0.45f, cy + radius * 0.22f),
                        end = Offset(cx + radius * 0.2f, cy + radius * 0.22f),
                        strokeWidth = lineW,
                        cap = StrokeCap.Round,
                    )
                }

                else -> Unit
            }
        }

        val s = selectionStart
        val e = selectionEnd
        if (s != null && e != null) {
            val x0 = min(s.x, e.x) * w
            val x1 = max(s.x, e.x) * w
            val y0 = min(s.y, e.y) * h
            val y1 = max(s.y, e.y) * h
            val selColor = Color(PdfAnnotationPalette.parseColor(ui.color))
            drawRect(
                color = selColor.copy(alpha = 0.18f),
                topLeft = Offset(x0, y0),
                size = Size(x1 - x0, y1 - y0),
            )
            drawRect(
                color = selColor.copy(alpha = 0.9f),
                topLeft = Offset(x0, y0),
                size = Size(x1 - x0, y1 - y0),
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }

        if (livePen.size >= 2) {
            val stroke = (PdfAnnotationDefaults.WIDTH.toFloat() * ptToPx).coerceAtLeast(1.5f)
            val path = Path()
            path.moveTo(livePen[0].x * w, livePen[0].y * h)
            for (i in 1 until livePen.size) {
                path.lineTo(livePen[i].x * w, livePen[i].y * h)
            }
            drawPath(
                path = path,
                color = Color(PdfAnnotationPalette.parseColor(ui.color)),
                style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

// ---------- reader panel (Annotations | Pages | Outline) ----------

@Composable
private fun ReaderPanel(
    reader: PdfReaderState,
    onRequestClear: () -> Unit,
    onEditNote: (LibraryAnnotation) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui = reader.ui
    val interaction = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight(0.68f)
            .clickable(interactionSource = interaction, indication = null) {},
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp,
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (tab in PdfPanelTab.entries) {
                        val selected = ui.panelTab == tab
                        val label = if (tab == PdfPanelTab.ANNOTATIONS) {
                            "Annotations (${ui.annotations.size})"
                        } else {
                            tab.label
                        }
                        if (selected) {
                            FilledTonalButton(
                                onClick = { reader.setPanelTab(tab) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp),
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        } else {
                            TextButton(
                                onClick = { reader.setPanelTab(tab) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp),
                            ) { Text(label, fontSize = 12.sp, maxLines = 1) }
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
                TextButton(
                    onClick = { reader.setPanelOpen(false) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) { Text("Close", fontSize = 12.sp) }
            }
            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            Spacer(Modifier.height(6.dp))
            when (ui.panelTab) {
                PdfPanelTab.ANNOTATIONS -> AnnotationsTab(
                    reader = reader,
                    onRequestClear = onRequestClear,
                    onEditNote = onEditNote,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )

                PdfPanelTab.PAGES -> PagesTab(
                    reader = reader,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )

                PdfPanelTab.OUTLINE -> OutlineTab(
                    reader = reader,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun AnnotationsTab(
    reader: PdfReaderState,
    onRequestClear: () -> Unit,
    onEditNote: (LibraryAnnotation) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui = reader.ui
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            TextButton(
                onClick = { reader.refreshAnnotations() },
                enabled = !ui.annotationsLoading && !ui.annotationOpBusy &&
                    ui.deletingIds.isEmpty() && !ui.clearing && !ui.bookmarkBusy && ui.savingCount == 0,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp),
            ) { Text("Refresh", fontSize = 12.sp) }
            TextButton(
                onClick = onRequestClear,
                enabled = ui.annotations.isNotEmpty() && !ui.clearing && !ui.shaMismatch &&
                    !ui.annotationOpBusy && !ui.bookmarkBusy,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp),
            ) { Text("Clear all", fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
        }
        if (ui.annotationsLoading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (ui.shaMismatch) {
            Text(
                text = PdfReaderState.MISMATCH_MESSAGE,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }
        ui.annotationsError?.let { err ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Failed to load: $err",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { reader.refreshAnnotations() },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) { Text("Retry", fontSize = 12.sp) }
            }
        }
        when {
            ui.annotations.isEmpty() && ui.annotationsLoading -> CloudLoadingBox(
                Modifier.weight(1f).fillMaxWidth(),
                hint = "Loading annotations...",
            )
            ui.annotations.isEmpty() -> Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = when {
                        ui.shaMismatch -> "Annotations are hidden because the file content changed."
                        !ui.annotationsLoaded && ui.annotationsError == null -> "Annotations not loaded."
                        else -> "No annotations yet."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            else -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(ui.annotations, key = { it.id }) { a ->
                    AnnotationRow(reader, a, onEditNote = { onEditNote(a) })
                }
            }
        }
    }
}

@Composable
private fun PagesTab(
    reader: PdfReaderState,
    modifier: Modifier = Modifier,
) {
    val ui = reader.ui
    if (ui.pageCount <= 0) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                text = "No pages.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(ui.pageCount, key = { index -> index }) { index ->
            ThumbnailCell(reader, index)
        }
    }
}

@Composable
private fun ThumbnailCell(reader: PdfReaderState, index: Int) {
    val ui = reader.ui
    val bmp = ui.thumbnails[index]
    val failed = ui.thumbnailFailed.contains(index)
    val current = index == ui.pageIndex
    LaunchedEffect(index, bmp != null, failed) {
        if (bmp == null && !failed) reader.requestThumbnail(index)
    }
    val borderColor = if (current) MaterialTheme.colorScheme.primary else Color(0xFFD8CFBD)
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                if (current) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            )
            .border(if (current) 2.dp else 1.dp, borderColor, shape)
            .clickable { reader.goToPage(index) }
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(160.dp)
                .background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Page ${index + 1}",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = if (failed) "No preview" else "Loading...",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Page ${index + 1}",
            fontSize = 12.sp,
            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun OutlineTab(
    reader: PdfReaderState,
    modifier: Modifier = Modifier,
) {
    val ui = reader.ui
    var collapsed by remember(ui.outline) { mutableStateOf(emptySet<String>()) }
    val rows = remember(ui.outline, collapsed) { PdfOutline.flatten(ui.outline, collapsed) }
    when {
        ui.outlineLoading && ui.outline.isEmpty() -> CloudLoadingBox(
            modifier,
            hint = "Loading outline...",
        )

        rows.isEmpty() -> Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                text = "No outline in this PDF",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        else -> LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            items(rows, key = { it.key }) { row ->
                OutlineRow(
                    row = row,
                    current = row.pageIndex == ui.pageIndex,
                    collapsed = row.key in collapsed,
                    onToggle = {
                        collapsed = if (row.key in collapsed) collapsed - row.key else collapsed + row.key
                    },
                    onClick = { reader.goToPage(row.pageIndex) },
                )
            }
        }
    }
}

@Composable
private fun OutlineRow(
    row: PdfOutlineRow,
    current: Boolean,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                if (current) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                else Color.Transparent,
            )
            .clickable(onClick = onClick)
            .padding(start = (4 + row.depth * 16).dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.hasChildren) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (collapsed) "▸" else "▾",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Spacer(Modifier.size(32.dp))
        }
        Text(
            text = row.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "p.${row.pageIndex + 1}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
}

@Composable
private fun AnnotationRow(reader: PdfReaderState, a: LibraryAnnotation, onEditNote: () -> Unit) {
    val ui = reader.ui
    val deleting = ui.deletingIds.contains(a.id)
    val busy = ui.annotationOpBusy || ui.savingCount > 0 || ui.bookmarkBusy ||
        ui.deletingIds.isNotEmpty() || ui.clearing
    val isNote = a.kind.equals(AnnotationKinds.NOTE, ignoreCase = true)
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .clickable(enabled = !deleting) { reader.goToPage(a.pageIndex) }
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(Color(PdfAnnotationPalette.parseColor(a.color))),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = PdfAnnotationInfo.kindLabel(a.kind),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Page ${a.pageIndex + 1}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isNote) {
                TextButton(
                    onClick = onEditNote,
                    enabled = !busy && !ui.shaMismatch && ui.annotationsLoaded,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text(
                        text = "Edit",
                        fontSize = 12.sp,
                    )
                }
            }
            TextButton(
                onClick = { reader.deleteAnnotation(a) },
                enabled = !deleting && !busy,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp),
            ) {
                Text(
                    text = if (deleting) "Deleting..." else "Delete",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        val summary = PdfAnnotationInfo.summary(a)
        if (summary.isNotBlank()) {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodyMedium,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }
}

// ---------- note dialog ----------

@Composable
private fun NoteInputDialog(
    colorHex: String,
    initialText: String = "",
    title: String = "Add note",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(Color(PdfAnnotationPalette.parseColor(colorHex))),
                )
                Spacer(Modifier.size(8.dp))
                Text(title)
            }
        },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.length <= PdfAnnotationDefaults.MAX_NOTE_CHARS) text = it },
                label = { Text("Note") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmed = text.trim()
                    if (trimmed.isNotEmpty()) onConfirm(trimmed)
                },
                enabled = text.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/**
 * Applies [plan] to the reader's cached source PDF with PdfBox into a temporary file under
 * cacheDir/pdf-edit-*, uploads it as a NEW Cloud Library copy via [CloudLibraryState], and always
 * removes the temporary output (success or failure). The original PDF and annotations are not
 * modified; failures are rethrown so the edit sheet can keep the plan and offer retry.
 */
private suspend fun savePageEditedCopy(
    context: Context,
    reader: PdfReaderState,
    state: CloudLibraryState,
    file: LibraryFile,
    plan: PdfEditPlan,
): LibraryFile {
    val source = reader.sourcePdfFile() ?: throw IOException("PDF is not ready yet")
    val baseDir = File(context.cacheDir, "pdf-edit")
    val workDir = File(baseDir, "edit-${System.currentTimeMillis()}-${System.nanoTime()}")
    if (!workDir.mkdirs() && !workDir.isDirectory) throw IOException("Cannot create temp folder")
    val output = File(workDir, "edited.pdf")
    try {
        return withContext(Dispatchers.IO) {
            output.outputStream().use { out ->
                PdfPageEditor.apply(context, source, plan, out)
            }
            if (!output.isFile || output.length() <= 0L) throw IOException("Edited PDF is empty")
            state.saveEditedPdfCopy(file, output)
        }
    } finally {
        runCatching { PdfBoxMemory.deleteRecursively(workDir) }
        runCatching { if (baseDir.isDirectory && baseDir.list()?.isEmpty() == true) baseDir.delete() }
    }
}

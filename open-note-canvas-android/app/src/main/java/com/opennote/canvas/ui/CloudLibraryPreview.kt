package com.opennote.canvas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.effectivePreviewKind
import com.opennote.canvas.library.CloudLibraryState
import com.opennote.canvas.library.CloudTextPreview
import com.opennote.canvas.library.OutlineEntry
import com.opennote.canvas.library.PreviewFullscreen
import com.opennote.canvas.library.toLibraryMessage
import kotlinx.coroutines.CancellationException

/**
 * Full-screen preview layer: PDF opens the annotation PDF Reader (PdfRenderer paging + annotation
 * overlay), Markdown opens the Markdown editor overlay (Edit / Preview of the same draft; the
 * read-only Compose renderer is used for its Preview mode), TXT (decoded, scroll/copy), Word .docx
 * (offline WebView + docx-preview), PowerPoint .pptx (offline WebView + bundled office renderer).
 * Legacy .doc and .ppt are download-only.
 */
@Composable
fun CloudLibraryPreviewOverlay(
    file: LibraryFile,
    state: CloudLibraryState,
    onClose: () -> Unit,
    onOpenAsCanvasNote: ((LibraryFile) -> Unit)? = null,
    pdfImporting: Boolean = false,
    initialPage: Int = 0,
) {
    when (file.effectivePreviewKind) {
        "pdf" -> PdfAnnotationReaderOverlay(
            file = file,
            state = state,
            onClose = onClose,
            onOpenAsCanvasNote = onOpenAsCanvasNote,
            pdfImporting = pdfImporting,
            initialPage = initialPage,
        )
        "markdown" -> MarkdownEditorOverlay(
            file = file,
            state = state,
            onClose = onClose,
        )
        else -> CloudDocumentPreviewDialog(
            file = file,
            state = state,
            onClose = onClose,
        )
    }
}

private val PreviewFullscreenBackground = Color(0xFF121518)
private val PreviewFullscreenControlBackground = Color(0xD9101418)

/**
 * Compose Dialog hosting the non-PDF previews with fullscreen support.
 *
 * The content (TextDocumentPreview / CloudWordPreviewContent / CloudPptxPreviewContent) is always
 * invoked from the same slot in the same tree; toggling fullscreen only changes the outer chrome,
 * system-bar padding, background and available size, so text/list scroll state, downloaded temp
 * files, WebViews, rendering phases and error/retry state are preserved (no re-download/reload).
 */
@Composable
private fun CloudDocumentPreviewDialog(
    file: LibraryFile,
    state: CloudLibraryState,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var fullscreen by rememberSaveable(file.id) { mutableStateOf(false) }
    val kind = file.effectivePreviewKind
    var wordOutline by remember(file.id) { mutableStateOf<List<OutlineEntry>>(emptyList()) }
    var outlineOpen by remember(file.id) { mutableStateOf(false) }
    var wordScrollNonce by remember(file.id) { mutableIntStateOf(0) }
    var wordScrollRequest by remember(file.id) { mutableStateOf<WordOutlineScrollRequest?>(null) }
    val closePreview = {
        restoreActivitySystemBars(activity)
        onClose()
    }
    DisposableEffect(activity) {
        onDispose { restoreActivitySystemBars(activity) }
    }

    Dialog(
        onDismissRequest = closePreview,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogView = LocalView.current
        val dialogActivity = remember(dialogView, activity) {
            dialogView.context.findActivity() ?: activity
        }
        BackHandler(enabled = PreviewFullscreen.backHandlerEnabled(fullscreen) && !outlineOpen) {
            fullscreen = false
        }
        DisposableEffect(fullscreen, dialogView, dialogActivity) {
            val controllers = collectSystemBarControllers(dialogView, dialogActivity)
            applySystemBars(controllers, fullscreen)
            onDispose { restoreSystemBars(controllers) }
        }
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = previewSurfaceColor(kind, fullscreen),
        ) {
            Box(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (PreviewFullscreen.contentHasSystemBarPadding(fullscreen)) {
                                Modifier.statusBarsPadding().navigationBarsPadding()
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    CloudPreviewTopBarSlot(
                        file = file,
                        fullscreen = fullscreen,
                        onClose = closePreview,
                        onFullscreen = { fullscreen = true },
                        onDownload = { state.download(file) },
                        onOutline = if (kind == "word") ({ outlineOpen = true }) else null,
                    )
                    CloudPreviewBody(
                        file = file,
                        state = state,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        onWordOutline = { wordOutline = it },
                        wordScrollRequest = wordScrollRequest,
                    )
                }
                if (PreviewFullscreen.floatingControlsVisible(fullscreen)) {
                    PreviewFullscreenControls(
                        onExitFullscreen = { fullscreen = false },
                        onOutline = if (kind == "word") ({ outlineOpen = true }) else null,
                    )
                }
                if (outlineOpen && kind == "word") {
                    DocumentOutlineDrawer(
                        entries = wordOutline,
                        onDismiss = { outlineOpen = false },
                        onSelect = { entry ->
                            wordScrollNonce++
                            wordScrollRequest = WordOutlineScrollRequest(entry.id, wordScrollNonce)
                            outlineOpen = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun previewSurfaceColor(kind: String, fullscreen: Boolean): Color {
    if (fullscreen && (kind == "word" || kind == "pptx")) return PreviewFullscreenBackground
    return MaterialTheme.colorScheme.background
}

@Composable
private fun CloudPreviewTopBarSlot(
    file: LibraryFile,
    fullscreen: Boolean,
    onClose: () -> Unit,
    onFullscreen: () -> Unit,
    onDownload: () -> Unit,
    onOutline: (() -> Unit)? = null,
) {
    if (!PreviewFullscreen.topBarVisible(fullscreen)) return
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onClose,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            modifier = Modifier.height(34.dp),
        ) { Text("Close", fontSize = 12.sp) }
        Text(
            text = file.name,
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (onOutline != null) {
            TextButton(
                onClick = onOutline,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp),
            ) {
                BiIcon(Bi.LIST, contentDescription = "Outline", size = 15.sp)
                Text("Outline", fontSize = 11.sp, maxLines = 1)
            }
        }
        if (PreviewFullscreen.fullscreenToggleVisible(fullscreen)) {
            TextButton(
                onClick = onFullscreen,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp),
            ) { Text("Fullscreen", fontSize = 11.sp, maxLines = 1) }
        }
        TextButton(
            onClick = onDownload,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            modifier = Modifier.height(34.dp),
        ) { Text("Download", fontSize = 12.sp) }
    }
}

@Composable
private fun CloudPreviewBody(
    file: LibraryFile,
    state: CloudLibraryState,
    modifier: Modifier = Modifier,
    onWordOutline: (List<OutlineEntry>) -> Unit = {},
    wordScrollRequest: WordOutlineScrollRequest? = null,
) {
    when (file.effectivePreviewKind) {
        "text" -> TextDocumentPreview(file, state, modifier = modifier)
        "word" -> CloudWordPreviewContent(
            file = file,
            state = state,
            modifier = modifier,
            onOutline = onWordOutline,
            scrollRequest = wordScrollRequest,
        )
        "pptx" -> CloudPptxPreviewContent(file, state, modifier)
        else -> Box(modifier, contentAlignment = Alignment.Center) {
            Text("Preview is not supported for this file type", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Minimal fullscreen overlay: layout-only Box so touches outside the pill pass through to the
 * preview content underneath; only the Exit fullscreen button consumes clicks.
 */
@Composable
private fun PreviewFullscreenControls(
    onExitFullscreen: () -> Unit,
    onOutline: (() -> Unit)? = null,
) {
    val controlColors = ButtonDefaults.textButtonColors(
        contentColor = Color.White,
        disabledContentColor = Color.White.copy(alpha = 0.38f),
    )
    Box(Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(8.dp),
            shape = RoundedCornerShape(20.dp),
            color = PreviewFullscreenControlBackground,
            contentColor = Color.White,
            tonalElevation = 0.dp,
            shadowElevation = 2.dp,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 2.dp),
            ) {
                TextButton(
                    onClick = onExitFullscreen,
                    colors = controlColors,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) { Text("Exit fullscreen", fontSize = 12.sp, maxLines = 1) }
                if (onOutline != null) {
                    TextButton(
                        onClick = onOutline,
                        colors = controlColors,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        BiIcon(Bi.LIST, contentDescription = "Outline", tint = Color.White, size = 15.sp)
                        Text("Outline", fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

// ---------- shared state boxes ----------

@Composable
internal fun CloudLoadingBox(modifier: Modifier = Modifier, hint: String = "Loading...") {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(Modifier.padding(8.dp), strokeWidth = 3.dp)
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
internal fun CloudErrorBox(modifier: Modifier = Modifier, message: String, onRetry: () -> Unit) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(20.dp),
        ) {
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onRetry) { Text("Retry") }
        }
    }
}

// ---------- TXT ----------

private sealed interface TextPreviewLoad {
    data object Loading : TextPreviewLoad
    data class Success(val data: CloudTextPreview) : TextPreviewLoad
    data class Error(val message: String) : TextPreviewLoad
}

@Composable
private fun TextDocumentPreview(
    file: LibraryFile,
    state: CloudLibraryState,
    modifier: Modifier = Modifier,
) {
    var retry by remember(file.id) { mutableIntStateOf(0) }
    var loadState by remember(file.id) { mutableStateOf<TextPreviewLoad>(TextPreviewLoad.Loading) }
    // Hoisted so entering/exiting fullscreen keeps the reading position for the same file.
    val listState = rememberLazyListState()
    LaunchedEffect(file.id, retry) {
        loadState = TextPreviewLoad.Loading
        loadState = try {
            TextPreviewLoad.Success(state.loadTextPreview(file))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TextPreviewLoad.Error(e.toLibraryMessage())
        }
    }
    Box(modifier.fillMaxWidth()) {
        when (val s = loadState) {
            TextPreviewLoad.Loading -> CloudLoadingBox(Modifier.fillMaxSize(), hint = "Loading document...")
            is TextPreviewLoad.Error -> CloudErrorBox(Modifier.fillMaxSize(), s.message) { retry++ }
            is TextPreviewLoad.Success -> {
                Column(Modifier.fillMaxSize()) {
                    if (s.data.truncated) {
                        Text(
                            text = "Content is large; showing the first part only",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
                    TextPreviewBody(s.data.text, Modifier.weight(1f), listState)
                }
            }
        }
    }
}

@Composable
private fun TextPreviewBody(
    text: String,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
) {
    if (text.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Empty document", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val chunks = remember(text) { chunkForPreview(text, 4000) }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        state = state,
        contentPadding = PaddingValues(16.dp),
    ) {
        itemsIndexed(chunks) { _, chunk ->
            SelectionContainer {
                Text(
                    text = chunk,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                )
            }
        }
    }
}

private fun chunkForPreview(text: String, maxChars: Int): List<String> {
    if (text.length <= maxChars) return listOf(text)
    val out = ArrayList<String>(text.length / maxChars + 2)
    var start = 0
    while (start < text.length) {
        var end = minOf(start + maxChars, text.length)
        if (end < text.length) {
            val nl = text.lastIndexOf('\n', end - 1)
            if (nl > start + maxChars / 2) end = nl + 1
        }
        out.add(text.substring(start, end))
        start = end
    }
    return out
}

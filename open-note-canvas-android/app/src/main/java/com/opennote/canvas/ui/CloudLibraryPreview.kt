package com.opennote.canvas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.opennote.canvas.library.toLibraryMessage
import kotlinx.coroutines.CancellationException

/**
 * Full-screen preview layer: PDF opens the annotation PDF Reader (PdfRenderer paging + annotation
 * overlay), TXT (decoded, scroll/copy), Markdown (read-only Compose renderer), Word .docx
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
    if (file.effectivePreviewKind == "pdf") {
        PdfAnnotationReaderOverlay(
            file = file,
            state = state,
            onClose = onClose,
            onOpenAsCanvasNote = onOpenAsCanvasNote,
            pdfImporting = pdfImporting,
            initialPage = initialPage,
        )
    } else {
        Dialog(
            onDismissRequest = onClose,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding(),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onClose) { Text("Close") }
                        Text(
                            text = file.name,
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { state.download(file) }) { Text("Download") }
                    }
                    when (file.effectivePreviewKind) {
                        "text" -> TextDocumentPreview(file, state, markdown = false, modifier = Modifier.weight(1f))
                        "markdown" -> TextDocumentPreview(file, state, markdown = true, modifier = Modifier.weight(1f))
                        "word" -> CloudWordPreviewContent(file, state, Modifier.weight(1f))
                        "pptx" -> CloudPptxPreviewContent(file, state, Modifier.weight(1f))
                        else -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("Preview is not supported for this file type", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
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

// ---------- TXT / Markdown ----------

private sealed interface TextPreviewLoad {
    data object Loading : TextPreviewLoad
    data class Success(val data: CloudTextPreview) : TextPreviewLoad
    data class Error(val message: String) : TextPreviewLoad
}

@Composable
private fun TextDocumentPreview(
    file: LibraryFile,
    state: CloudLibraryState,
    markdown: Boolean,
    modifier: Modifier = Modifier,
) {
    var retry by remember(file.id) { mutableIntStateOf(0) }
    var loadState by remember(file.id) { mutableStateOf<TextPreviewLoad>(TextPreviewLoad.Loading) }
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
                if (markdown) {
                    CloudMarkdownView(
                        markdown = s.data.text,
                        modifier = Modifier.fillMaxSize(),
                        truncated = s.data.truncated,
                    )
                } else {
                    Column(Modifier.fillMaxSize()) {
                        if (s.data.truncated) {
                            Text(
                                text = "Content is large; showing the first part only",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                        TextPreviewBody(s.data.text, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun TextPreviewBody(text: String, modifier: Modifier = Modifier) {
    if (text.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Empty document", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val chunks = remember(text) { chunkForPreview(text, 4000) }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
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

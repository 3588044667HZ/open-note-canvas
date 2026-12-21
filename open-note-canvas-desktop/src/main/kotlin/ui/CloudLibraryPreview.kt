package ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryLimits
import com.opennote.canvas.core.effectivePreviewKind
import data.CloudLibraryController
import data.CloudPreviewTooLargeException
import data.DocxDocument
import data.DocxParseException
import data.DocxPreview
import data.PdfDocument
import data.PptxDocument
import data.PptxParseException
import data.PptxPreview
import data.decodeTextBytes
import data.formatCloudSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
    DialogWindow(
        onCloseRequest = onDismiss,
        title = "Preview - ${file.name}",
        state = rememberDialogState(width = 1040.dp, height = 820.dp),
    ) {
        OpenNoteTheme {
            Surface(modifier = Modifier.fillMaxSize(), color = Color.White) {
                CloudPreviewContent(controller, file, onDismiss)
            }
        }
    }
}

@Composable
private fun CloudPreviewContent(controller: CloudLibraryController, file: LibraryFile, onDismiss: () -> Unit) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val kind = file.effectivePreviewKind.lowercase()
    var loading by remember(file.id) { mutableStateOf(true) }
    var error by remember(file.id) { mutableStateOf<String?>(null) }
    var pdfDoc by remember(file.id) { mutableStateOf<PdfDocument?>(null) }
    var tmpFile by remember(file.id) { mutableStateOf<File?>(null) }
    var pageCount by remember(file.id) { mutableStateOf(0) }
    var pageIndex by remember(file.id) { mutableStateOf(0) }
    var bitmap by remember(file.id) { mutableStateOf<ImageBitmap?>(null) }
    var rendering by remember(file.id) { mutableStateOf(false) }
    var textContent by remember(file.id) { mutableStateOf<String?>(null) }
    var markdownContent by remember(file.id) { mutableStateOf<String?>(null) }
    var docxDoc by remember(file.id) { mutableStateOf<DocxDocument?>(null) }
    var pptxDoc by remember(file.id) { mutableStateOf<PptxDocument?>(null) }
    var slideIndex by remember(file.id) { mutableStateOf(0) }
    var downloading by remember(file.id) { mutableStateOf(false) }
    var downloadStatus by remember(file.id) { mutableStateOf<String?>(null) }
    var loadProgress by remember(file.id) { mutableStateOf<String?>(null) }
    var reloadKey by remember(file.id) { mutableStateOf(0) }
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    val textScroll = rememberScrollState()
    val mdScroll = rememberScrollState()

    DisposableEffect(file.id) {
        onDispose {
            runCatching { pdfDoc?.close() }
            pdfDoc = null
            runCatching { tmpFile?.delete() }
            tmpFile = null
        }
    }

    LaunchedEffect(file.id, reloadKey) {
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
        try {
            if ((kind == "word" || kind == "pptx") && file.size > LibraryLimits.MAX_PREVIEW_BYTES) {
                error = if (kind == "pptx") PptxPreview.TOO_LARGE_MESSAGE else DocxPreview.TOO_LARGE_MESSAGE
            } else {
                // Record "/open" before previewing; failures never block preview.
                controller.recordOpenQuietly(file.id)
                when (kind) {
                    "pdf" -> {
                        val dir = controller.app.paths.tmpDir.apply { mkdirs() }
                        val tmp = File.createTempFile("onc-library-preview-", ".pdf", dir)
                        tmpFile = tmp
                        withContext(Dispatchers.IO) {
                            controller.downloadPreviewTemp(file.id, tmp) { done, total ->
                                val msg = if (total > 0) "Downloading PDF… ${done * 100 / total}%" else "Downloading PDF… ${formatCloudSize(done)}"
                                scope.launch { loadProgress = msg }
                            }
                        }
                        val doc = PdfDocument.open(tmp, keepFile = false)
                        tmpFile = null
                        pdfDoc = doc
                        pageCount = doc.pageCount
                        pageIndex = 0
                    }
                    "text", "markdown" -> {
                        loadProgress = "Reading content…"
                        val text = withContext(Dispatchers.IO) {
                            val bytes = controller.fetchPreviewBytes(file.id)
                            decodeTextBytes(bytes)
                        }
                        if (kind == "markdown") markdownContent = text else textContent = text
                    }
                    "word" -> {
                        loadProgress = "Downloading Word document…"
                        val bytes = withContext(Dispatchers.IO) {
                            controller.fetchPreviewBytes(
                                fileId = file.id,
                                maxBytes = LibraryLimits.MAX_PREVIEW_BYTES,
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
                            controller.fetchPreviewBytes(
                                fileId = file.id,
                                maxBytes = LibraryLimits.MAX_PREVIEW_BYTES,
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
            runCatching { tmpFile?.delete() }
            tmpFile = null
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

    Surface(Modifier.fillMaxSize(), color = Color.White) {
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
                if (kind == "pdf" && pageCount > 0 && error == null) {
                    OutlinedButton(
                        onClick = { if (pageIndex > 0) pageIndex -= 1 },
                        enabled = pageIndex > 0 && !loading,
                    ) { Text("Previous") }
                    Text(
                        "Page ${pageIndex + 1} / $pageCount",
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkSlate,
                    )
                    OutlinedButton(
                        onClick = { if (pageIndex < pageCount - 1) pageIndex += 1 },
                        enabled = pageIndex < pageCount - 1 && !loading,
                    ) { Text("Next") }
                }
                if (kind == "pptx" && error == null) {
                    val total = pptxDoc?.slides?.size ?: 0
                    OutlinedButton(
                        onClick = { if (slideIndex > 0) slideIndex -= 1 },
                        enabled = total > 0 && slideIndex > 0 && !loading,
                    ) { Text("Previous") }
                    Text(
                        when {
                            total > 0 -> "Slide ${slideIndex.coerceIn(0, total - 1) + 1} / $total"
                            loading -> "Loading slides…"
                            else -> "No slides"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkSlate,
                    )
                    OutlinedButton(
                        onClick = { if (slideIndex < total - 1) slideIndex += 1 },
                        enabled = total > 0 && slideIndex < total - 1 && !loading,
                    ) { Text("Next") }
                }
                Spacer(Modifier.width(4.dp))
                OutlinedButton(onClick = { startPreviewDownload() }, enabled = !downloading) {
                    Text(if (downloading) "Downloading…" else "Download")
                }
                Button(onClick = onDismiss) { Text("Close") }
            }
            HorizontalDivider(color = PanelBorder)
            if (downloadStatus != null) {
                Box(Modifier.fillMaxWidth().background(SoftBlueBg).padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text(downloadStatus ?: "", style = MaterialTheme.typography.bodySmall, color = InkSlate)
                }
            }

            BoxWithConstraints(Modifier.fillMaxSize().background(if (kind == "pdf" || kind == "pptx") CanvasBg else Color.White)) {
                val maxWidthDp = maxWidth
                val maxWidthPx = with(density) { maxWidthDp.toPx() }.toInt()
                val targetWidthPx = (maxWidthPx - with(density) { 32.dp.toPx() }.toInt()).coerceIn(480, 1800)

                LaunchedEffect(pdfDoc, pageIndex, targetWidthPx) {
                    val doc = pdfDoc ?: return@LaunchedEffect
                    rendering = true
                    try {
                        bitmap = doc.renderPage(pageIndex, targetWidthPx = targetWidthPx)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        error = "Page render failed: ${e.message ?: e.javaClass.simpleName}"
                    } finally {
                        rendering = false
                    }
                }

                when {
                    loading -> Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text(loadProgress ?: "Loading preview…", color = MutedText, style = MaterialTheme.typography.bodyMedium)
                    }
                    error != null -> Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("Preview failed", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = DangerRed)
                        Spacer(Modifier.height(8.dp))
                        Text(error ?: "", color = MutedText, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { reloadKey += 1 }) { Text("Retry") }
                            OutlinedButton(onClick = onDismiss) { Text("Close") }
                        }
                    }
                    kind == "pdf" -> {
                        if (bitmap == null) {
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
                                Modifier.fillMaxSize().verticalScroll(vScroll).horizontalScroll(hScroll),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                val bmp = bitmap
                                if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                                    val intrinsicW = with(density) { bmp.width.toDp() }
                                    val finalW = minOf(intrinsicW, (maxWidthDp - 32.dp).coerceAtLeast(240.dp))
                                    val finalH = finalW * (bmp.height.toFloat() / bmp.width.toFloat())
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = "PDF page ${pageIndex + 1}",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.padding(16.dp).size(finalW, finalH),
                                    )
                                }
                            }
                            if (rendering) {
                                LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                            }
                        }
                    }
                    kind == "text" -> {
                        val content = textContent.orEmpty()
                        if (content.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("(Empty file)", color = MutedText)
                            }
                        } else {
                            val lines = remember(content) { content.split('\n') }
                            if (lines.size <= 400) {
                                SelectionContainer {
                                    Box(Modifier.fillMaxSize().verticalScroll(textScroll).padding(20.dp)) {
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
                                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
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
                        val content = markdownContent.orEmpty()
                        if (content.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("(Empty file)", color = MutedText)
                            }
                        } else {
                            SelectionContainer {
                                Box(Modifier.fillMaxSize().verticalScroll(mdScroll).padding(horizontal = 32.dp, vertical = 24.dp)) {
                                    MarkdownView(content, Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                    kind == "word" -> {
                        val doc = docxDoc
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
                            WordDocxView(doc, Modifier.fillMaxSize())
                        }
                    }
                    kind == "pptx" -> {
                        val doc = pptxDoc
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
                            PptxView(doc, slideIndex, Modifier.fillMaxSize())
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
    }
}

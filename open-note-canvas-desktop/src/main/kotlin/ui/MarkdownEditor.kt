package ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.rememberDialogState
import androidx.compose.ui.window.rememberWindowState
import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.LibraryApi
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryLimits
import data.CloudLibraryController
import data.CloudPreviewTooLargeException
import data.MAX_MD_EDIT_BYTES
import data.MD_EDIT_CONFLICT_MESSAGE
import data.MD_EDIT_EMPTY_MESSAGE
import data.MD_EDIT_FOLDER_GONE_MESSAGE
import data.MD_EDIT_TOO_LARGE_MESSAGE
import data.MdToolbarAction
import data.UploadedMarkdownImage
import data.applyMdToolbarAction
import data.decodeMarkdownBytes
import data.formatCloudSize
import data.isMarkdownConflictError
import data.isMarkdownDirty
import data.markdownSaveBlockReason
import data.markdownStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class MarkdownEditorMode(val label: String) {
    EDIT("Edit"),
    SPLIT("Split"),
    PREVIEW("Preview"),
}

internal const val MARKDOWN_IMAGE_CACHE_LIMIT = 256

/**
 * Maps a scroll position from one pane to the other by fraction. Returns null when either side has
 * no scrollable range yet (maxValue == 0: layout not measured or content shorter than viewport).
 */
internal fun splitScrollTarget(sourceValue: Int, sourceMax: Int, targetMax: Int): Int? {
    if (sourceMax <= 0 || targetMax <= 0) return null
    val clamped = sourceValue.coerceIn(0, sourceMax)
    val fraction = clamped.toDouble() / sourceMax.toDouble()
    return kotlin.math.round(fraction * targetMax.toDouble()).toInt().coerceIn(0, targetMax)
}

internal enum class SplitScrollSide { EDITOR, PREVIEW }

internal data class SplitScrollSnapshot(
    val editorValue: Int = 0,
    val editorMax: Int = 0,
    val previewValue: Int = 0,
    val previewMax: Int = 0,
)

internal data class SplitScrollAction(
    val side: SplitScrollSide,
    val value: Int,
    val fromValue: Int,
)

/**
 * State machine for Split view scroll syncing. Tracks which pane is the driver, emits at most one
 * programmatic scroll action per snapshot and ignores the resulting echo so the two panes never
 * feed back into each other. When a pane's maxValue becomes available/changes, the current driver
 * re-aligns the other pane.
 */
internal class SplitScrollSync {
    private var last: SplitScrollSnapshot? = null
    private var driver: SplitScrollSide = SplitScrollSide.EDITOR
    private var ignoreEditor: Int? = null
    private var ignorePreview: Int? = null

    fun onSnapshot(s: SplitScrollSnapshot): SplitScrollAction? {
        val prev = last
        last = s
        if (prev == null) {
            if (s.editorMax <= 0 || s.previewMax <= 0 || s.editorValue == s.previewValue) return null
            return when {
                s.editorValue > 0 && s.previewValue == 0 -> drive(s, SplitScrollSide.EDITOR)
                s.previewValue > 0 && s.editorValue == 0 -> drive(s, SplitScrollSide.PREVIEW)
                else -> null
            }
        }
        var editorChanged = s.editorValue != prev.editorValue
        var previewChanged = s.previewValue != prev.previewValue
        val ignoredEditor = ignoreEditor
        if (ignoredEditor != null) {
            ignoreEditor = null
            if (s.editorValue == ignoredEditor) editorChanged = false
        }
        val ignoredPreview = ignorePreview
        if (ignoredPreview != null) {
            ignorePreview = null
            if (s.previewValue == ignoredPreview) previewChanged = false
        }
        val maxChanged = s.editorMax != prev.editorMax || s.previewMax != prev.previewMax
        if (editorChanged && previewChanged) return drive(s, driver)
        if (editorChanged) {
            driver = SplitScrollSide.EDITOR
            return drive(s, SplitScrollSide.EDITOR)
        }
        if (previewChanged) {
            driver = SplitScrollSide.PREVIEW
            return drive(s, SplitScrollSide.PREVIEW)
        }
        if (maxChanged) return drive(s, driver)
        return null
    }

    private fun drive(s: SplitScrollSnapshot, side: SplitScrollSide): SplitScrollAction? = when (side) {
        SplitScrollSide.EDITOR -> {
            val target = splitScrollTarget(s.editorValue, s.editorMax, s.previewMax) ?: return null
            if (target == s.previewValue) null else SplitScrollAction(SplitScrollSide.PREVIEW, target, s.previewValue)
        }
        SplitScrollSide.PREVIEW -> {
            val target = splitScrollTarget(s.previewValue, s.previewMax, s.editorMax) ?: return null
            if (target == s.editorValue) null else SplitScrollAction(SplitScrollSide.EDITOR, target, s.editorValue)
        }
    }

    fun onApplied(action: SplitScrollAction, actualValue: Int) {
        when (action.side) {
            SplitScrollSide.EDITOR -> ignoreEditor = actualValue
            SplitScrollSide.PREVIEW -> ignorePreview = actualValue
        }
    }
}

/** Small LRU cache for resolved Markdown images; stores null failures too to avoid retry storms. */
internal class MarkdownImageCache(private val limit: Int = MARKDOWN_IMAGE_CACHE_LIMIT) {
    private val entries = LinkedHashMap<String, ImageBitmap?>(16, 0.75f, true)

    @Synchronized
    fun lookup(key: String): Pair<Boolean, ImageBitmap?> {
        if (!entries.containsKey(key)) return false to null
        return true to entries[key]
    }

    @Synchronized
    fun put(key: String, bitmap: ImageBitmap?) {
        entries[key] = bitmap
        val it = entries.entries.iterator()
        while (entries.size > limit && it.hasNext()) {
            it.next()
            it.remove()
        }
    }

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun clear() {
        entries.clear()
    }
}

/**
 * Hoisted Markdown editor session state shared by the normal editor dialog and its fullscreen
 * window. Draft text + selection, baseline/dirty, mode, metadata, conflict/error state and scroll
 * positions all live here so switching mode/fullscreen never loses work or re-downloads content.
 */
class MarkdownEditorState(
    private val controller: CloudLibraryController,
    initialFile: LibraryFile,
    initialMode: MarkdownEditorMode = MarkdownEditorMode.SPLIT,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var file by mutableStateOf(initialFile)
        private set
    var textFieldValue by mutableStateOf(TextFieldValue(""))
    var baseline by mutableStateOf("")
        private set
    var mode by mutableStateOf(initialMode)
    var outlineOpen by mutableStateOf(false)
    var loading by mutableStateOf(true)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    var tooLarge by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var conflict by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var reloadingLatest by mutableStateOf(false)
        private set
    var downloading by mutableStateOf(false)
        private set
    var downloadStatus by mutableStateOf<String?>(null)
        private set
    var uploadingImage by mutableStateOf(false)
        private set
    var imageUploadStatus by mutableStateOf<String?>(null)
        private set
    var editorFocusSerial by mutableStateOf(0)
        private set
    var readOnlyPreview by mutableStateOf(false)
        private set
    var readOnlyContent by mutableStateOf("")
        private set
    var readOnlyLoading by mutableStateOf(false)
        private set

    val editorScroll = ScrollState(0)
    val previewScroll = ScrollState(0)
    private val imageCache = MarkdownImageCache()

    val text: String get() = textFieldValue.text
    val dirty: Boolean get() = isMarkdownDirty(text, baseline)
    val editable: Boolean get() = !loading && loadError == null && !tooLarge && !readOnlyPreview

    /** Offscreen preview/smoke helper: marks the state as loaded with [content] without network. */
    internal fun loadForPreview(content: String) {
        loading = false
        loadError = null
        tooLarge = false
        baseline = content
        textFieldValue = TextFieldValue(content, selection = TextRange(0, 0))
    }

    fun updateText(value: TextFieldValue) {
        textFieldValue = value
        if (message != null) message = null
    }

    /** Resolves a Markdown image URL via the Cloud Library controller with an in-memory LRU cache. */
    suspend fun resolveMarkdownImage(src: String): ImageBitmap? {
        val key = file.id + "\u0000" + src
        val cached = imageCache.lookup(key)
        if (cached.first) return cached.second
        val bitmap = try {
            controller.resolveMarkdownImage(file, src)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        imageCache.put(key, bitmap)
        return bitmap
    }

    internal fun markdownImageCacheSize(): Int = imageCache.size()

    fun selectMode(newMode: MarkdownEditorMode) {
        mode = newMode
    }

    /** Moves the editor cursor/selection to the heading title of an outline entry. */
    fun moveCursorToOutline(entry: MarkdownOutlineEntry) {
        val length = textFieldValue.text.length
        val start = entry.titleStartOffset.coerceIn(0, length)
        val end = entry.titleEndOffset.coerceIn(start, length)
        textFieldValue = textFieldValue.copy(selection = TextRange(start, end))
    }

    fun applyToolbar(action: MdToolbarAction) {
        if (!editable || mode == MarkdownEditorMode.PREVIEW) return
        val r = applyMdToolbarAction(text, textFieldValue.selection.start, textFieldValue.selection.end, action)
        textFieldValue = TextFieldValue(r.text, selection = TextRange(r.selectionStart, r.selectionEnd))
        if (message != null) message = null
    }

    /**
     * Uploads [imageFile] as a note attachment and inserts the resulting `![alt](url)` Markdown
     * image at the current cursor/selection. Editing/saving stay responsive while uploading; the
     * draft is kept on failure and the error is surfaced via [error].
     */
    suspend fun uploadAndInsertImage(imageFile: File): UploadedMarkdownImage? {
        if (uploadingImage) return null
        if (!editable) {
            error = "Cannot insert an image while the editor is not editable."
            return null
        }
        uploadingImage = true
        imageUploadStatus = "Uploading ${imageFile.name}…"
        error = null
        message = null
        var uploaded: UploadedMarkdownImage? = null
        try {
            val result = withContext(Dispatchers.IO) {
                controller.uploadAttachmentImage(file.id, imageFile)
            }
            uploaded = result
            val current = textFieldValue
            val fallbackAlt = imageFile.nameWithoutExtension.ifBlank { imageFile.name }
            val inserted = insertMarkdownImage(
                text = current.text,
                selectionStart = current.selection.start,
                selectionEnd = current.selection.end,
                alt = fallbackAlt,
                url = result.url,
            )
            textFieldValue = TextFieldValue(
                inserted.text,
                selection = TextRange(inserted.selectionStart, inserted.selectionEnd),
            )
            message = "Uploaded image: ${imageFile.name}"
            editorFocusSerial += 1
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = if (e is IllegalArgumentException) {
                e.message ?: "Unsupported image file"
            } else {
                "Image upload failed: ${controller.handleApiError(e)}"
            }
            message = null
            uploaded = null
        } finally {
            uploadingImage = false
            imageUploadStatus = null
        }
        return uploaded
    }

    fun dismissError() {
        error = null
    }

    fun dismissMessage() {
        message = null
    }

    suspend fun load() {
        loading = true
        loadError = null
        tooLarge = false
        conflict = null
        error = null
        message = null
        readOnlyPreview = false
        readOnlyContent = ""
        try {
            // Record "/open" first; failures never block opening the editor.
            controller.recordOpenQuietly(file.id)
            if (file.size > MAX_MD_EDIT_BYTES) {
                tooLarge = true
                loading = false
                return
            }
            val decoded = withContext(Dispatchers.IO) {
                val bytes = controller.fetchPreviewBytes(fileId = file.id, maxBytes = MAX_MD_EDIT_BYTES)
                decodeMarkdownBytes(bytes)
            }
            baseline = decoded
            textFieldValue = TextFieldValue(decoded, selection = TextRange(0, 0))
            loading = false
            controller.app.activityStore.recordReadingOpen(file, pageIndex = 0, pageCount = 0)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (e is CloudPreviewTooLargeException) {
                tooLarge = true
                loadError = null
            } else {
                loadError = controller.handleApiError(e)
            }
            loading = false
        }
    }

    fun retryLoad() {
        if (loading) return
        scope.launch { load() }
    }

    fun requestSave() {
        if (saving) return
        scope.launch { save() }
    }

    fun requestReloadLatest() {
        if (reloadingLatest) return
        scope.launch { reloadLatest() }
    }

    /**
     * Saves the current draft via replace upload. Returns true on success. On 409 the draft is
     * kept and [conflict] is set; on other failures the draft/dirty state is kept and [error] set.
     */
    suspend fun save(): Boolean {
        if (saving) return false
        if (!editable) {
            if (tooLarge) error = MD_EDIT_TOO_LARGE_MESSAGE
            return false
        }
        val block = markdownSaveBlockReason(text)
        if (block != null) {
            error = block
            message = null
            return false
        }
        saving = true
        error = null
        message = null
        val snapshot = text
        try {
            val updated = withContext(Dispatchers.IO) { controller.replaceMarkdownContent(file, snapshot) }
            val merged = updated.copy(
                folderPath = updated.folderPath ?: file.folderPath,
                folderId = updated.folderId ?: file.folderId,
            )
            file = merged
            baseline = snapshot
            conflict = null
            message = "Saved \"${merged.name}\" (version ${merged.rev})"
            saving = false
            controller.onMarkdownSaved(merged)
            return true
        } catch (e: CancellationException) {
            saving = false
            throw e
        } catch (e: Throwable) {
            saving = false
            if (isMarkdownConflictError(e)) {
                conflict = MD_EDIT_CONFLICT_MESSAGE
                error = null
            } else if (e is IllegalArgumentException) {
                error = e.message ?: MD_EDIT_EMPTY_MESSAGE
            } else {
                error = "Save failed: ${controller.handleApiError(e)}"
            }
            message = null
            return false
        }
    }

    /**
     * Reloads the latest server file metadata + content after a conflict (discarding the local
     * draft), then resets baseline/dirty. Keeps the draft when the file/folder is gone or fails.
     */
    suspend fun reloadLatest(): Boolean {
        if (reloadingLatest || saving) return false
        reloadingLatest = true
        error = null
        message = null
        try {
            val folderId = file.folderId
            val latest = try {
                withContext(Dispatchers.IO) {
                    controller.readerApi { b, t -> LibraryApi.list(b, t, folderId) }
                }.files.firstOrNull { it.id == file.id }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (e.code == ApiCode.NOT_FOUND || e.httpStatus == 404) null else throw e
            }
            if (latest == null) {
                error = MD_EDIT_FOLDER_GONE_MESSAGE
                return false
            }
            val decoded = try {
                withContext(Dispatchers.IO) {
                    decodeMarkdownBytes(controller.fetchPreviewBytes(fileId = file.id, maxBytes = MAX_MD_EDIT_BYTES))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudPreviewTooLargeException) {
                tooLarge = true
                error = MD_EDIT_TOO_LARGE_MESSAGE
                return false
            }
            val merged = latest.copy(
                folderPath = latest.folderPath ?: file.folderPath,
                folderId = latest.folderId ?: file.folderId,
            )
            file = merged
            baseline = decoded
            textFieldValue = TextFieldValue(decoded, selection = TextRange(0, 0))
            conflict = null
            error = null
            message = "Reloaded latest content (version ${merged.rev})"
            controller.onMarkdownReloaded(merged)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = "Reload failed: ${controller.handleApiError(e)}"
            return false
        } finally {
            reloadingLatest = false
        }
    }

    fun requestReadOnlyPreview() {
        if (readOnlyLoading) return
        readOnlyLoading = true
        error = null
        scope.launch {
            try {
                val decoded = withContext(Dispatchers.IO) {
                    decodeMarkdownBytes(
                        controller.fetchPreviewBytes(fileId = file.id, maxBytes = LibraryLimits.MAX_PREVIEW_BYTES),
                    )
                }
                readOnlyContent = decoded
                readOnlyPreview = true
                controller.app.activityStore.recordReadingOpen(file, pageIndex = 0, pageCount = 0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = if (e is CloudPreviewTooLargeException) {
                    e.message ?: MD_EDIT_TOO_LARGE_MESSAGE
                } else {
                    controller.handleApiError(e)
                }
            } finally {
                readOnlyLoading = false
            }
        }
    }

    fun startDownload(dest: File) {
        if (downloading) return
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
        imageCache.clear()
        scope.cancel()
    }
}

@Composable
fun MarkdownEditorDialog(
    controller: CloudLibraryController,
    file: LibraryFile,
    onDismiss: () -> Unit,
) {
    val state = remember(file.id) { MarkdownEditorState(controller, file) }
    DisposableEffect(state) {
        onDispose { state.close() }
    }
    LaunchedEffect(state) {
        state.load()
    }
    var isFullscreen by remember { mutableStateOf(false) }
    var closePrompt by remember { mutableStateOf(false) }
    var reloadPrompt by remember { mutableStateOf(false) }
    val dialogState = rememberDialogState(width = 1080.dp, height = 840.dp)
    val fullscreenWindowRef = remember { arrayOfNulls<java.awt.Window>(1) }
    val editorFocus = remember { FocusRequester() }
    val enterFullscreen: () -> Unit = { isFullscreen = true }
    val exitFullscreen: () -> Unit = {
        val window = fullscreenWindowRef[0]
        fullscreenWindowRef[0] = null
        clearMarkdownFullscreenWindow(window)
        isFullscreen = false
    }
    val requestClose: () -> Unit = {
        if (state.dirty) closePrompt = true else onDismiss()
    }
    val handleKey: (KeyEvent) -> Boolean = { ev ->
        if (ev.type != KeyEventType.KeyDown) {
            false
        } else {
            when {
                ev.key == Key.F11 -> {
                    if (isFullscreen) exitFullscreen() else enterFullscreen()
                    true
                }
                ev.key == Key.Escape -> {
                    when {
                        state.outlineOpen -> {
                            state.outlineOpen = false
                            true
                        }
                        isFullscreen -> {
                            exitFullscreen()
                            true
                        }
                        closePrompt || reloadPrompt -> false
                        else -> {
                            requestClose()
                            true
                        }
                    }
                }
                ev.isCtrlPressed && ev.key == Key.S -> {
                    state.requestSave()
                    true
                }
                ev.isCtrlPressed && ev.key == Key.B -> {
                    state.applyToolbar(MdToolbarAction.BOLD)
                    true
                }
                ev.isCtrlPressed && ev.key == Key.I -> {
                    state.applyToolbar(MdToolbarAction.ITALIC)
                    true
                }
                else -> false
            }
        }
    }

    DialogWindow(
        onCloseRequest = { requestClose() },
        title = "${if (state.dirty) "● " else ""}${state.file.name} - Markdown Editor",
        state = dialogState,
        visible = !isFullscreen,
        onPreviewKeyEvent = { ev -> handleKey(ev) },
    ) {
        OpenNoteTheme {
            Surface(modifier = Modifier.fillMaxSize(), color = Color.White) {
                if (!isFullscreen) {
                    MarkdownEditorContent(
                        state = state,
                        fullscreen = false,
                        editorFocus = editorFocus,
                        onRequestClose = { requestClose() },
                        onToggleFullscreen = enterFullscreen,
                        onReloadLatest = { reloadPrompt = true },
                        onKey = handleKey,
                    )
                    MarkdownEditorDialogs(
                        state = state,
                        closePrompt = closePrompt,
                        reloadPrompt = reloadPrompt,
                        onClosePromptChange = { closePrompt = it },
                        onReloadPromptChange = { reloadPrompt = it },
                        onSaveAndClose = {
                            state.scope.launch {
                                val ok = state.save()
                                closePrompt = false
                                if (ok) onDismiss()
                            }
                        },
                        onReloadLatest = {
                            reloadPrompt = false
                            state.requestReloadLatest()
                        },
                        onDismiss = onDismiss,
                    )
                }
            }
        }
    }

    if (isFullscreen) {
        val fullscreenState = rememberWindowState(placement = WindowPlacement.Fullscreen)
        Window(
            onCloseRequest = { requestClose() },
            state = fullscreenState,
            title = "${state.file.name} - Markdown Editor",
            undecorated = true,
            resizable = false,
            onPreviewKeyEvent = { ev -> handleKey(ev) },
        ) {
            val frameWindow = window
            DisposableEffect(frameWindow) {
                fullscreenWindowRef[0] = frameWindow
                onDispose {
                    if (fullscreenWindowRef[0] === frameWindow) fullscreenWindowRef[0] = null
                    clearMarkdownFullscreenWindow(frameWindow)
                }
            }
            OpenNoteTheme {
                Surface(Modifier.fillMaxSize(), color = Color.White) {
                    MarkdownEditorContent(
                        state = state,
                        fullscreen = true,
                        editorFocus = editorFocus,
                        onRequestClose = { requestClose() },
                        onToggleFullscreen = exitFullscreen,
                        onReloadLatest = { reloadPrompt = true },
                        onKey = handleKey,
                    )
                    MarkdownEditorDialogs(
                        state = state,
                        closePrompt = closePrompt,
                        reloadPrompt = reloadPrompt,
                        onClosePromptChange = { closePrompt = it },
                        onReloadPromptChange = { reloadPrompt = it },
                        onSaveAndClose = {
                            state.scope.launch {
                                val ok = state.save()
                                closePrompt = false
                                if (ok) onDismiss()
                            }
                        },
                        onReloadLatest = {
                            reloadPrompt = false
                            state.requestReloadLatest()
                        },
                        onDismiss = onDismiss,
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownEditorDialogs(
    state: MarkdownEditorState,
    closePrompt: Boolean,
    reloadPrompt: Boolean,
    onClosePromptChange: (Boolean) -> Unit,
    onReloadPromptChange: (Boolean) -> Unit,
    onSaveAndClose: () -> Unit,
    onReloadLatest: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (closePrompt) {
        AlertDialog(
            onDismissRequest = { onClosePromptChange(false) },
            title = { Text("Unsaved changes", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Save changes to \"${state.file.name}\" before closing?\n\nIf you don't save, your edits will be lost.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkSlate,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !state.saving,
                    onClick = onSaveAndClose,
                ) { Text(if (state.saving) "Saving…" else "Save", color = InkBlue, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = {
                            onClosePromptChange(false)
                            onDismiss()
                        },
                    ) { Text("Don't Save", color = DangerRed) }
                    TextButton(onClick = { onClosePromptChange(false) }) { Text("Cancel") }
                }
            },
        )
    }

    if (reloadPrompt) {
        AlertDialog(
            onDismissRequest = { onReloadPromptChange(false) },
            title = { Text("Reload latest content", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Discard your local changes and load the latest version of \"${state.file.name}\" from the server? This cannot be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkSlate,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = onReloadLatest,
                ) { Text("Reload", color = DangerRed, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { onReloadPromptChange(false) }) { Text("Cancel") }
            },
        )
    }
}

private fun clearMarkdownFullscreenWindow(window: java.awt.Window?) {
    if (window == null) return
    runCatching {
        val device = window.graphicsConfiguration?.device
        if (device?.fullScreenWindow === window) device.fullScreenWindow = null
    }
}

@Composable
internal fun MarkdownEditorPreview(state: MarkdownEditorState, fullscreen: Boolean = false) {
    val editorFocus = remember { FocusRequester() }
    MarkdownEditorContent(
        state = state,
        fullscreen = fullscreen,
        editorFocus = editorFocus,
        onRequestClose = {},
        onToggleFullscreen = {},
        onReloadLatest = {},
        onKey = { false },
    )
}

@Composable
private fun MarkdownEditorContent(
    state: MarkdownEditorState,
    fullscreen: Boolean,
    editorFocus: FocusRequester,
    onRequestClose: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onReloadLatest: () -> Unit,
    onKey: (KeyEvent) -> Boolean,
) {
    val focusRoot = remember { FocusRequester() }
    LaunchedEffect(fullscreen) {
        runCatching { focusRoot.requestFocus() }
    }
    LaunchedEffect(state.editorFocusSerial) {
        if (state.editorFocusSerial > 0) runCatching { editorFocus.requestFocus() }
    }
    val outline = remember(state.text) { MarkdownOutline.parse(state.text) }
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    var editorViewport by remember { mutableStateOf(IntSize.Zero) }
    var previewJumpIndex by remember { mutableStateOf<Int?>(null) }
    var previewJumpSerial by remember { mutableStateOf(0) }

    fun jumpEditorTo(entry: MarkdownOutlineEntry) {
        state.moveCursorToOutline(entry)
        runCatching { editorFocus.requestFocus() }
        val text = state.text
        val widthPx = (editorViewport.width - with(density) { 36.dp.toPx() }.toInt()).coerceAtLeast(64)
        val layout = runCatching {
            textMeasurer.measure(
                text = AnnotatedString(text),
                style = MarkdownEditorTextStyle,
                softWrap = true,
                constraints = Constraints(maxWidth = widthPx),
            )
        }.getOrNull() ?: return
        val line = layout.getLineForOffset(entry.titleStartOffset.coerceIn(0, text.length))
        val contentTop = with(density) { 14.dp.toPx() } + layout.getLineTop(line)
        val viewportHeight = editorViewport.height.coerceAtLeast(1)
        val target = (contentTop - viewportHeight * 0.3f).toInt().coerceAtLeast(0)
        state.scope.launch { runCatching { state.editorScroll.animateScrollTo(target) } }
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focusRoot)
            .focusable()
            .onPreviewKeyEvent { onKey(it) },
        color = Color.White,
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                if (state.readOnlyPreview) {
                    MarkdownReadOnlyPreview(state, fullscreen, onRequestClose, onToggleFullscreen)
                } else {
                    MarkdownEditorHeader(
                        state = state,
                        fullscreen = fullscreen,
                        onRequestClose = onRequestClose,
                        onToggleFullscreen = onToggleFullscreen,
                    )
                    HorizontalDivider(color = PanelBorder)
                    when {
                        state.loading -> {
                            Column(
                                Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                CircularProgressIndicator()
                                Spacer(Modifier.height(12.dp))
                                Text("Loading Markdown…", color = MutedText, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        state.tooLarge -> MarkdownTooLargeBody(state, onRequestClose)
                        state.loadError != null -> {
                            Column(
                                Modifier.fillMaxSize().padding(24.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("Could not open Markdown file", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = DangerRed)
                                Spacer(Modifier.height(8.dp))
                                Text(state.loadError ?: "", color = MutedText, style = MaterialTheme.typography.bodyMedium)
                                Spacer(Modifier.height(16.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(onClick = { state.retryLoad() }) { Text("Retry") }
                                    OutlinedButton(onClick = onRequestClose) { Text("Close") }
                                }
                            }
                        }
                        else -> {
                            MarkdownEditorBanners(state, onReloadLatest = onReloadLatest)
                            if (state.mode != MarkdownEditorMode.PREVIEW) {
                                MarkdownFormatToolbar(state = state, onApplied = { runCatching { editorFocus.requestFocus() } })
                                HorizontalDivider(color = PanelBorder)
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                when (state.mode) {
                                    MarkdownEditorMode.EDIT -> MarkdownTextEditor(
                                        state = state,
                                        modifier = Modifier.fillMaxSize(),
                                        focusRequester = editorFocus,
                                        onViewportSize = { editorViewport = it },
                                    )
                                    MarkdownEditorMode.SPLIT -> {
                                        SplitScrollSyncEffect(state)
                                        Row(Modifier.fillMaxSize()) {
                                            MarkdownTextEditor(
                                                state = state,
                                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                                focusRequester = editorFocus,
                                                onViewportSize = { editorViewport = it },
                                            )
                                            Box(Modifier.width(1.dp).fillMaxHeight().background(PanelBorder))
                                            MarkdownPreviewPane(
                                                state = state,
                                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                                jumpIndex = previewJumpIndex,
                                                jumpSerial = previewJumpSerial,
                                            )
                                        }
                                    }
                                    MarkdownEditorMode.PREVIEW -> MarkdownPreviewPane(
                                        state = state,
                                        modifier = Modifier.fillMaxSize(),
                                        jumpIndex = previewJumpIndex,
                                        jumpSerial = previewJumpSerial,
                                    )
                                }
                            }
                            HorizontalDivider(color = PanelBorder)
                            MarkdownEditorStatusBar(state)
                        }
                    }
                }
            }
            if (state.outlineOpen && !state.readOnlyPreview) {
                DocumentOutlineDrawer(
                    entries = markdownOutlineDrawerEntries(outline),
                    emptyHint = "Headings (#, ##, …) from the current draft will appear here.",
                    onSelect = { index ->
                        state.outlineOpen = false
                        val entry = outline.getOrNull(index) ?: return@DocumentOutlineDrawer
                        if (state.mode == MarkdownEditorMode.PREVIEW) {
                            previewJumpIndex = index
                            previewJumpSerial += 1
                        } else {
                            jumpEditorTo(entry)
                        }
                    },
                    onDismiss = { state.outlineOpen = false },
                )
            }
        }
    }
}

@Composable
private fun MarkdownEditorHeader(
    state: MarkdownEditorState,
    fullscreen: Boolean,
    onRequestClose: () -> Unit,
    onToggleFullscreen: () -> Unit,
) {
    val file = state.file
    val showEditorControls = !state.loading && state.loadError == null && !state.tooLarge
    Row(
        modifier = Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!fullscreen) FileBadge(file, height = 34.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    file.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = InkSlate,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showEditorControls) {
                    when {
                        state.saving -> EditorChip(text = "Saving…", bg = SoftBlueBg, fg = InkBlue)
                        state.dirty -> EditorChip(text = "● Unsaved", bg = SoftAmberBg, fg = AmberText)
                        else -> EditorChip(text = "Saved", bg = SoftGreenBg, fg = GreenText)
                    }
                }
            }
            Text(
                "Markdown editor · ${formatCloudSize(file.size)} · version ${file.rev}",
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showEditorControls) {
            Row(
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(PanelBg).padding(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MarkdownEditorMode.values().forEach { m ->
                    ModeChip(label = m.label, selected = state.mode == m) { state.selectMode(m) }
                }
            }
            OutlinedButton(
                onClick = { state.outlineOpen = true },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                BiIcon(Bi.LIST, contentDescription = null, tint = InkBlue, size = 15.sp)
                Spacer(Modifier.width(5.dp))
                Text("Outline", maxLines = 1)
            }
            Spacer(Modifier.width(2.dp))
            Button(
                onClick = { state.requestSave() },
                enabled = !state.saving,
            ) { Text(if (state.saving) "Saving…" else "Save", maxLines = 1) }
        }
        OutlinedButton(onClick = onToggleFullscreen) {
            Text(if (fullscreen) "Exit fullscreen" else "Fullscreen", maxLines = 1)
        }
        Button(onClick = onRequestClose) { Text("Close", maxLines = 1) }
    }
}

@Composable
private fun MarkdownEditorBanners(state: MarkdownEditorState, onReloadLatest: () -> Unit) {
    state.conflict?.let { msg ->
        EditorBanner(
            text = msg,
            bg = SoftAmberBg,
            fg = AmberText,
            actionLabel = if (state.reloadingLatest) "Reloading…" else "Reload latest",
            onAction = if (state.reloadingLatest) null else onReloadLatest,
        )
    }
    state.error?.let { msg ->
        EditorBanner(
            text = msg,
            bg = SoftRedBg,
            fg = RedText,
            dismissLabel = "Dismiss",
            onDismiss = { state.dismissError() },
        )
    }
    state.message?.let { msg ->
        EditorBanner(
            text = msg,
            bg = SoftGreenBg,
            fg = GreenText,
            dismissLabel = "Dismiss",
            onDismiss = { state.dismissMessage() },
        )
    }
    state.downloadStatus?.let { msg ->
        EditorBanner(text = msg, bg = SoftBlueBg, fg = InkSlate)
    }
}

@Composable
private fun EditorBanner(
    text: String,
    bg: Color,
    fg: Color,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    dismissLabel: String? = null,
    onDismiss: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text, color = fg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        if (actionLabel != null && onAction != null) {
            EditorChip(text = actionLabel, bg = Color.White, fg = fg, onClick = onAction)
        }
        if (dismissLabel != null && onDismiss != null) {
            EditorChip(text = dismissLabel, bg = Color.White, fg = fg, onClick = onDismiss)
        }
    }
}

@Composable
private fun EditorChip(text: String, bg: Color, fg: Color, onClick: (() -> Unit)? = null) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) InkBlue else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Color.White else InkSlate,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun MarkdownFormatToolbar(state: MarkdownEditorState, onApplied: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelBg)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MdToolbarAction.entries.forEach { action ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White)
                    .border(1.dp, PanelBorder, RoundedCornerShape(6.dp))
                    .clickable {
                        state.applyToolbar(action)
                        onApplied()
                    }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(action.label, color = InkSlate, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
        Box(Modifier.width(1.dp).height(18.dp).background(PanelBorder))
        val uploading = state.uploadingImage
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(Color.White)
                .border(1.dp, PanelBorder, RoundedCornerShape(6.dp))
                .then(
                    if (uploading) {
                        Modifier
                    } else {
                        Modifier.clickable {
                            val picked = CloudFilePick.openSingle(
                                "Insert image",
                                listOf("png", "jpg", "jpeg", "gif", "webp"),
                            ) ?: return@clickable
                            state.scope.launch { state.uploadAndInsertImage(picked) }
                        }
                    },
                )
                .padding(horizontal = 9.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (uploading) "Uploading…" else "Image",
                color = if (uploading) MutedText else InkSlate,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MarkdownTextEditor(
    state: MarkdownEditorState,
    modifier: Modifier,
    focusRequester: FocusRequester,
    onViewportSize: ((IntSize) -> Unit)? = null,
) {
    BasicTextField(
        value = state.textFieldValue,
        onValueChange = { state.updateText(it) },
        modifier = modifier
            .then(if (onViewportSize != null) Modifier.onSizeChanged(onViewportSize) else Modifier)
            .background(Color.White)
            .focusRequester(focusRequester)
            .verticalScroll(state.editorScroll)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        textStyle = MarkdownEditorTextStyle,
        cursorBrush = SolidColor(InkBlue),
    )
}

private val MarkdownEditorTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 14.sp,
    lineHeight = 22.sp,
    color = InkSlate,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MarkdownPreviewPane(
    state: MarkdownEditorState,
    modifier: Modifier,
    jumpIndex: Int? = null,
    jumpSerial: Int = 0,
) {
    val content = state.text
    val imageResolver = remember(state) {
        val resolver: MarkdownImageResolver = { src -> state.resolveMarkdownImage(src) }
        resolver
    }
    val headingRequesters = remember(content) {
        List(MarkdownOutline.parse(content).size) { BringIntoViewRequester() }
    }
    LaunchedEffect(jumpSerial) {
        if (jumpSerial > 0) {
            val requester = headingRequesters.getOrNull(jumpIndex ?: -1)
            if (requester != null) runCatching { requester.bringIntoView() }
        }
    }
    SelectionContainer(modifier = modifier.background(Color.White)) {
        if (content.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("(Empty preview)", color = MutedText)
            }
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(state.previewScroll)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                MarkdownView(
                    markdown = content,
                    modifier = Modifier.fillMaxWidth(),
                    headingRequesters = headingRequesters,
                    imageResolver = imageResolver,
                )
            }
        }
    }
}

@Composable
private fun SplitScrollSyncEffect(state: MarkdownEditorState) {
    val sync = remember(state) { SplitScrollSync() }
    LaunchedEffect(state.mode) {
        if (state.mode != MarkdownEditorMode.SPLIT) return@LaunchedEffect
        snapshotFlow {
            SplitScrollSnapshot(
                editorValue = state.editorScroll.value,
                editorMax = state.editorScroll.maxValue,
                previewValue = state.previewScroll.value,
                previewMax = state.previewScroll.maxValue,
            )
        }.collect { snapshot ->
            val action = sync.onSnapshot(snapshot) ?: return@collect
            val scroll = if (action.side == SplitScrollSide.EDITOR) state.editorScroll else state.previewScroll
            runCatching { scroll.scrollTo(action.value) }
            sync.onApplied(action, scroll.value)
        }
    }
}

@Composable
private fun MarkdownEditorStatusBar(state: MarkdownEditorState) {
    val stats = remember(state.text) { markdownStats(state.text) }
    Row(
        modifier = Modifier.fillMaxWidth().background(PanelBg).padding(horizontal = 16.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "${stats.chars} chars · ${stats.words} words · ${stats.lines} lines",
            style = MaterialTheme.typography.bodySmall,
            color = MutedText,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        Text(
            when {
                state.uploadingImage -> state.imageUploadStatus ?: "Uploading image…"
                state.saving -> "Saving…"
                state.dirty -> "Unsaved changes"
                else -> "All changes saved"
            },
            style = MaterialTheme.typography.bodySmall,
            color = when {
                state.uploadingImage -> InkBlue
                state.dirty -> AmberText
                else -> MutedText
            },
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
        Text("UTF-8 · max 4 MB", style = MaterialTheme.typography.bodySmall, color = MutedText, maxLines = 1)
    }
}

private fun requestEditorDownload(state: MarkdownEditorState) {
    if (state.downloading) return
    val defaultFile = File(cloudDownloadDir(), state.file.name)
    val dest = CloudFilePick.saveAs("Save ${state.file.name}", defaultFile) ?: return
    state.startDownload(dest)
}

@Composable
private fun MarkdownTooLargeBody(state: MarkdownEditorState, onRequestClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            MD_EDIT_TOO_LARGE_MESSAGE,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = InkSlate,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "\"${state.file.name}\" · ${formatCloudSize(state.file.size)} · limit ${formatCloudSize(MAX_MD_EDIT_BYTES)}",
            style = MaterialTheme.typography.bodyMedium,
            color = MutedText,
        )
        state.error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = DangerRed)
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { requestEditorDownload(state) },
                enabled = !state.downloading,
            ) { Text(if (state.downloading) "Downloading…" else "Download") }
            OutlinedButton(
                onClick = { state.requestReadOnlyPreview() },
                enabled = !state.readOnlyLoading,
            ) { Text(if (state.readOnlyLoading) "Loading preview…" else "Read-only preview") }
            OutlinedButton(onClick = onRequestClose) { Text("Close") }
        }
        state.downloadStatus?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = InkSlate)
        }
    }
}

@Composable
private fun ColumnScope.MarkdownReadOnlyPreview(
    state: MarkdownEditorState,
    fullscreen: Boolean,
    onRequestClose: () -> Unit,
    onToggleFullscreen: () -> Unit,
) {
    val file = state.file
    Row(
        modifier = Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!fullscreen) FileBadge(file, height = 34.dp)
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
                "Read-only preview · ${formatCloudSize(file.size)} · version ${file.rev}",
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
            )
        }
        OutlinedButton(
            onClick = { requestEditorDownload(state) },
            enabled = !state.downloading,
        ) { Text(if (state.downloading) "Downloading…" else "Download", maxLines = 1) }
        OutlinedButton(onClick = onToggleFullscreen) {
            Text(if (fullscreen) "Exit fullscreen" else "Fullscreen", maxLines = 1)
        }
        Button(onClick = onRequestClose) { Text("Close", maxLines = 1) }
    }
    HorizontalDivider(color = PanelBorder)
    state.downloadStatus?.let { msg ->
        EditorBanner(text = msg, bg = SoftBlueBg, fg = InkSlate)
    }
    val content = state.readOnlyContent
    val imageResolver = remember(state) {
        val resolver: MarkdownImageResolver = { src -> state.resolveMarkdownImage(src) }
        resolver
    }
    SelectionContainer(modifier = Modifier.weight(1f).fillMaxWidth().background(Color.White)) {
        if (content.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("(Empty file)", color = MutedText)
            }
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(state.previewScroll)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                MarkdownView(content, Modifier.fillMaxWidth(), imageResolver = imageResolver)
            }
        }
    }
}

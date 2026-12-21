package com.opennote.canvas.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.LibraryFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Load lifecycle of the Markdown editor. */
enum class MarkdownEditorPhase { LOADING, READY, ERROR, TOO_LARGE }

/** Immutable UI state of one Markdown editing session. */
data class MarkdownEditorUiState(
    val file: LibraryFile,
    val phase: MarkdownEditorPhase = MarkdownEditorPhase.LOADING,
    val loadError: String? = null,
    val tooLarge: Boolean = false,
    val mode: MarkdownEditorMode = MarkdownEditorMode.EDIT,
    val baseline: String = "",
    val saving: Boolean = false,
    val reloading: Boolean = false,
    val error: String? = null,
    val conflict: Boolean = false,
    val message: String? = null,
    val fullscreen: Boolean = false,
) {
    val loading: Boolean get() = phase == MarkdownEditorPhase.LOADING
    val ready: Boolean get() = phase == MarkdownEditorPhase.READY
}

/**
 * Network boundary for [MarkdownEditorState], implemented by CloudLibraryState (core LibraryApi +
 * 401 -> unpair + list refresh + reading history) and by fakes in unit tests.
 */
internal interface MarkdownEditorBackend {
    val scope: CoroutineScope

    /** Content bytes (with token) capped at [maxBytes]; `truncated=true` means the file is larger. */
    suspend fun readBytes(fileId: String, maxBytes: Int): PreviewBytes

    /** Replace upload (init replace with rev -> chunk(s) -> complete); returns the server file. */
    suspend fun replaceFile(file: LibraryFile, bytes: ByteArray): LibraryFile

    /** Latest metadata for [fileId] from listing its folder; null when it no longer exists. */
    suspend fun latestFile(folderId: String?, fileId: String): LibraryFile?

    /** Called after a successful replace save (refresh list, reading history, preview snapshot). */
    fun onSaved(updated: LibraryFile) {}

    /** Called after reloading the latest server version (keeps preview snapshot in sync). */
    fun onReloaded(updated: LibraryFile) {}
}

/**
 * Compose state + coroutine controller for the Cloud Library Markdown editor (plain class, no
 * Hilt/ViewModel). Holds the draft [TextFieldValue] (text + selection), baseline/dirty tracking,
 * mode/fullscreen UI state and drives load / save / conflict reload through [MarkdownEditorBackend].
 */
internal class MarkdownEditorState(
    initialFile: LibraryFile,
    private val backend: MarkdownEditorBackend,
) {
    private val job = SupervisorJob(backend.scope.coroutineContext[Job])
    private val cs = CoroutineScope(backend.scope.coroutineContext + job)

    var ui by mutableStateOf(MarkdownEditorUiState(file = initialFile))
        private set

    /** Current draft + selection/cursor (retained across mode/fullscreen switches). */
    var value by mutableStateOf(TextFieldValue(""))
        private set

    private var loadJob: Job? = null
    private var saveJob: Job? = null
    private var reloadJob: Job? = null
    private var loadSeq = 0

    val file: LibraryFile get() = ui.file
    val text: String get() = value.text
    val baseline: String get() = ui.baseline
    val dirty: Boolean get() = MarkdownEdit.isDirty(value.text, ui.baseline)
    val loading: Boolean get() = ui.phase == MarkdownEditorPhase.LOADING
    val saving: Boolean get() = ui.saving
    val reloading: Boolean get() = ui.reloading
    val conflict: Boolean get() = ui.conflict
    val fullscreen: Boolean get() = ui.fullscreen
    val mode: MarkdownEditorMode get() = ui.mode
    val error: String? get() = ui.error

    /** Loads content with token, enforcing MAX_MD_EDIT_BYTES and decoding UTF-8/GB18030. */
    fun load() {
        loadJob?.cancel()
        val seq = ++loadSeq
        val current = ui.file
        if (MarkdownEdit.exceedsEditLimit(current.size)) {
            ui = ui.copy(
                phase = MarkdownEditorPhase.TOO_LARGE,
                tooLarge = true,
                loadError = null,
                error = null,
                conflict = false,
                saving = false,
                reloading = false,
            )
            return
        }
        ui = ui.copy(
            phase = MarkdownEditorPhase.LOADING,
            loadError = null,
            tooLarge = false,
            error = null,
            saving = false,
            reloading = false,
        )
        loadJob = cs.launch {
            try {
                val res = backend.readBytes(current.id, MAX_MD_EDIT_BYTES)
                if (seq != loadSeq) return@launch
                if (res.truncated || res.bytes.size > MAX_MD_EDIT_BYTES) {
                    ui = ui.copy(
                        phase = MarkdownEditorPhase.TOO_LARGE,
                        tooLarge = true,
                        loadError = null,
                        error = null,
                    )
                    return@launch
                }
                val decoded = MarkdownEdit.decodeBytes(res.bytes)
                value = TextFieldValue(decoded, TextRange(0))
                ui = ui.copy(
                    phase = MarkdownEditorPhase.READY,
                    baseline = decoded,
                    loadError = null,
                    tooLarge = false,
                    error = null,
                    conflict = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
                if (seq == loadSeq) {
                    ui = ui.copy(phase = MarkdownEditorPhase.ERROR, loadError = "Session expired")
                }
            } catch (e: Exception) {
                if (seq != loadSeq) return@launch
                ui = ui.copy(
                    phase = MarkdownEditorPhase.ERROR,
                    loadError = e.toLibraryMessage(),
                )
            }
        }
    }

    // ------------------------------------------------------------- UI intent

    fun setMode(mode: MarkdownEditorMode) {
        if (ui.mode == mode) return
        ui = ui.copy(mode = mode)
    }

    fun setFullscreen(fullscreen: Boolean) {
        if (ui.fullscreen == fullscreen) return
        ui = ui.copy(fullscreen = fullscreen)
    }

    fun onTextChange(newValue: TextFieldValue) {
        if (ui.phase != MarkdownEditorPhase.READY) return
        value = newValue
    }

    /** Applies a toolbar action to the current selection/cursor; counts toward dirty. */
    fun applyTool(tool: MarkdownTool) {
        if (ui.phase != MarkdownEditorPhase.READY) return
        val current = value
        val result = MarkdownEdit.apply(
            tool = tool,
            text = current.text,
            selectionStart = current.selection.min,
            selectionEnd = current.selection.max,
        )
        value = TextFieldValue(
            text = result.text,
            selection = TextRange(result.selectionStart, result.selectionEnd),
        )
    }

    // ------------------------------------------------------------------ save

    /**
     * Saves via replace upload (rev checked, single chunk <=4MB, no name). Empty content is
     * rejected locally; 409 keeps the draft and switches to conflict; other failures keep the
     * draft/dirty for retry; duplicate saves are ignored while one is in flight.
     */
    fun save(onSuccess: (() -> Unit)? = null) {
        if (ui.phase != MarkdownEditorPhase.READY || ui.saving) return
        val textAtSave = value.text
        if (textAtSave.isEmpty()) {
            ui = ui.copy(error = MarkdownEdit.EMPTY_CONTENT_MESSAGE, message = null)
            return
        }
        val bytes = MarkdownEdit.encodeUtf8(textAtSave)
        if (bytes.isEmpty()) {
            ui = ui.copy(error = MarkdownEdit.EMPTY_CONTENT_MESSAGE, message = null)
            return
        }
        if (!MarkdownEdit.isWithinEditLimit(bytes)) {
            ui = ui.copy(error = MarkdownEdit.TOO_LARGE_MESSAGE, message = null)
            return
        }
        val baseFile = ui.file
        ui = ui.copy(saving = true, conflict = false, error = null, message = null)
        saveJob?.cancel()
        saveJob = cs.launch {
            try {
                val raw = backend.replaceFile(baseFile, bytes)
                val updated = MarkdownEdit.mergeSavedFile(baseFile, raw, bytes.size)
                ui = ui.copy(
                    file = updated,
                    baseline = textAtSave,
                    saving = false,
                    conflict = false,
                    error = null,
                    message = "已保存",
                )
                backend.onSaved(updated)
                onSuccess?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
                ui = ui.copy(saving = false)
            } catch (e: Exception) {
                if (e is ApiException && MarkdownEdit.isConflictError(e)) {
                    ui = ui.copy(
                        saving = false,
                        conflict = true,
                        error = null,
                        message = MarkdownEdit.CONFLICT_MESSAGE,
                    )
                } else {
                    ui = ui.copy(
                        saving = false,
                        error = "保存失败：${e.toLibraryMessage()}",
                        message = null,
                    )
                }
            }
        }
    }

    /**
     * Conflict resolution: fetches the latest file metadata (list folder) + content and replaces
     * the editor draft/baseline/rev. Only called after explicit user confirmation.
     */
    fun reloadLatest() {
        if (ui.reloading || ui.saving) return
        val current = ui.file
        ui = ui.copy(reloading = true, error = null, message = null)
        reloadJob?.cancel()
        reloadJob = cs.launch {
            try {
                val latest = backend.latestFile(current.folderId, current.id)
                if (latest == null) {
                    ui = ui.copy(
                        reloading = false,
                        error = "文件不存在或已被删除，请关闭后重新打开",
                    )
                    return@launch
                }
                val merged = latest.copy(
                    folderId = latest.folderId ?: current.folderId,
                    folderPath = latest.folderPath ?: current.folderPath,
                    previewKind = latest.previewKind.ifBlank { current.previewKind },
                    ext = latest.ext.ifBlank { current.ext },
                    name = latest.name.ifBlank { current.name },
                )
                if (MarkdownEdit.exceedsEditLimit(merged.size)) {
                    value = TextFieldValue("", TextRange(0))
                    ui = ui.copy(
                        file = merged,
                        phase = MarkdownEditorPhase.TOO_LARGE,
                        tooLarge = true,
                        baseline = "",
                        conflict = false,
                        saving = false,
                        reloading = false,
                        error = null,
                        message = null,
                        loadError = null,
                    )
                    backend.onReloaded(merged)
                    return@launch
                }
                val res = backend.readBytes(merged.id, MAX_MD_EDIT_BYTES)
                if (res.truncated || res.bytes.size > MAX_MD_EDIT_BYTES) {
                    value = TextFieldValue("", TextRange(0))
                    ui = ui.copy(
                        file = merged,
                        phase = MarkdownEditorPhase.TOO_LARGE,
                        tooLarge = true,
                        baseline = "",
                        conflict = false,
                        saving = false,
                        reloading = false,
                        error = null,
                        message = null,
                        loadError = null,
                    )
                    backend.onReloaded(merged)
                    return@launch
                }
                val decoded = MarkdownEdit.decodeBytes(res.bytes)
                value = TextFieldValue(decoded, TextRange(0))
                ui = ui.copy(
                    file = merged,
                    phase = MarkdownEditorPhase.READY,
                    baseline = decoded,
                    loadError = null,
                    tooLarge = false,
                    conflict = false,
                    saving = false,
                    reloading = false,
                    error = null,
                    message = "已加载最新内容",
                )
                backend.onReloaded(merged)
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
                ui = ui.copy(reloading = false)
            } catch (e: Exception) {
                ui = ui.copy(
                    reloading = false,
                    error = "重新加载失败：${e.toLibraryMessage()}",
                )
            }
        }
    }

    /** Cancels in-flight editor jobs (called when the overlay leaves composition). */
    fun dispose() {
        loadSeq++
        loadJob?.cancel()
        saveJob?.cancel()
        reloadJob?.cancel()
        cs.cancel()
    }
}

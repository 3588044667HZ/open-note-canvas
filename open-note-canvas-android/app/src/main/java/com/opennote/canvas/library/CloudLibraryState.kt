package com.opennote.canvas.library

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.LibraryApi
import com.opennote.canvas.core.LibraryAnnotation
import com.opennote.canvas.core.LibraryAnnotationDeleteResult
import com.opennote.canvas.core.LibraryAnnotationsClearResult
import com.opennote.canvas.core.LibraryAnnotationsResult
import com.opennote.canvas.core.LibraryBreadcrumb
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryFolder
import com.opennote.canvas.core.LibraryLimits
import com.opennote.canvas.core.LibraryTrashItem
import com.opennote.canvas.core.canPreview
import com.opennote.canvas.core.effectivePreviewKind
import com.opennote.canvas.core.isFolder
import com.opennote.canvas.core.libraryExtOf
import com.opennote.canvas.data.SessionStore
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

enum class CloudLibraryView { ALL, FAVORITES, RECENT, TRASH }

enum class CloudUploadMode { CREATE, REPLACE }

enum class CloudUploadStatus { PENDING, UPLOADING, DONE, INSTANT, FAILED, CANCELLED }

enum class CloudDownloadStatus { RUNNING, SUCCESS, FAILED }

data class CloudUploadTask(
    val id: String,
    val uri: Uri,
    val name: String,
    val totalSize: Long,
    val mode: CloudUploadMode = CloudUploadMode.CREATE,
    val folderId: String? = null,
    val targetFileId: String? = null,
    val targetRev: Int? = null,
    val sentBytes: Long = 0L,
    val status: CloudUploadStatus = CloudUploadStatus.PENDING,
    val error: String? = null,
) {
    val progress: Float
        get() = if (totalSize > 0L) (sentBytes.toFloat() / totalSize).coerceIn(0f, 1f) else 0f
}

data class CloudDownloadState(
    val fileId: String,
    val name: String,
    val bytes: Long = 0L,
    val total: Long = -1L,
    val status: CloudDownloadStatus = CloudDownloadStatus.RUNNING,
    val error: String? = null,
) {
    val progress: Float?
        get() = if (total > 0L) (bytes.toFloat() / total).coerceIn(0f, 1f) else null
}

data class CloudPreviewRequest(
    val file: LibraryFile,
    val nonce: Long,
    val initialPage: Int = 0,
)

data class CloudTextPreview(
    val text: String,
    val truncated: Boolean,
)

data class PreviewBytes(
    val bytes: ByteArray,
    val truncated: Boolean,
)

private data class CloudUploadOutcome(
    val file: LibraryFile?,
    val instant: Boolean,
)

data class CloudLibraryUiState(
    val initialized: Boolean = false,
    val view: CloudLibraryView = CloudLibraryView.ALL,
    val loading: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val message: String? = null,
    // All files
    val currentFolderId: String? = null,
    val breadcrumb: List<LibraryBreadcrumb> = emptyList(),
    val folders: List<LibraryFolder> = emptyList(),
    val files: List<LibraryFile> = emptyList(),
    // Favorites / Recent / Trash
    val favorites: List<LibraryFile> = emptyList(),
    val recent: List<LibraryFile> = emptyList(),
    val trash: List<LibraryTrashItem> = emptyList(),
    val trashBusy: Boolean = false,
    // Search
    val searchQuery: String = "",
    val searchActive: Boolean = false,
    val searchLoading: Boolean = false,
    val searchError: String? = null,
    val searchFiles: List<LibraryFile> = emptyList(),
    val searchFolders: List<LibraryFolder> = emptyList(),
    // Move dialog targets
    val moveFolders: List<LibraryFolder> = emptyList(),
    val moveFoldersLoading: Boolean = false,
    // Transfers
    val uploads: List<CloudUploadTask> = emptyList(),
    val download: CloudDownloadState? = null,
    // Preview
    val preview: CloudPreviewRequest? = null,
)

internal class CloudUnauthorizedException : Exception("Session expired")

internal fun Throwable.toLibraryMessage(): String = when (this) {
    is ApiException -> message?.takeIf { it.isNotBlank() } ?: "Request failed (${code})"
    is UnknownHostException -> "Cannot reach server. Check URL and network."
    is ConnectException -> "Connection refused. Check server URL and port."
    is SocketTimeoutException -> "Request timed out. Try again."
    is IOException -> message?.takeIf { it.isNotBlank() } ?: "Network error"
    else -> message?.takeIf { it.isNotBlank() } ?: (this::class.simpleName ?: "Unknown error")
}

/**
 * Cloud Library state holder (plain class + Compose mutableStateOf + CoroutineScope, no Hilt/ViewModel).
 * Every network call goes directly through the shared core [LibraryApi] using the latest session
 * baseUrl/token. A 401 (ApiException code 10401) triggers [onUnauthorized] (AppState.unpair) and
 * clears library state without touching local Canvas data.
 */
class CloudLibraryState(
    private val context: Context,
    private val session: SessionStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val onUnauthorized: () -> Unit,
    private val recentStore: RecentStore? = null,
) {
    var ui by mutableStateOf(CloudLibraryUiState())
        private set

    private val loadSeq = AtomicInteger(0)
    private val searchSeq = AtomicInteger(0)
    private val previewNonce = AtomicLong(0)
    private var searchDebounce: Job? = null
    private var epoch = 0

    private val uploadQueue = ArrayDeque<String>()
    private val taskJobs = HashMap<String, Job>()
    private var uploadWorkerJob: Job? = null
    private var downloadJob: Job? = null

    private val previewCache: LibraryPreviewCache by lazy {
        LibraryPreviewCache(File(context.cacheDir, LibraryPreviewCache.CACHE_DIR_NAME))
    }

    private val attachmentCache: AttachmentCache by lazy {
        AttachmentCache(File(context.cacheDir, AttachmentCache.CACHE_DIR_NAME))
    }

    init {
        scope.launch(io) { runCatching { previewCache.cleanup() } }
    }

    private fun update(transform: (CloudLibraryUiState) -> CloudLibraryUiState) {
        ui = transform(ui)
    }

    /** Clears all library state and cancels in-flight library jobs (unpair / 401 / new pairing). */
    fun reset() {
        epoch++
        loadSeq.incrementAndGet()
        searchSeq.incrementAndGet()
        searchDebounce?.cancel()
        searchDebounce = null
        uploadQueue.clear()
        taskJobs.values.forEach { it.cancel() }
        taskJobs.clear()
        uploadWorkerJob?.cancel()
        uploadWorkerJob = null
        downloadJob?.cancel()
        downloadJob = null
        ui = CloudLibraryUiState()
    }

    fun clearMessage() {
        update { it.copy(message = null) }
    }

    /** Loads the root folder the first time Cloud Library is entered after pairing. */
    fun ensureLoaded() {
        if (ui.initialized || !session.paired) return
        update { it.copy(initialized = true) }
        loadFolder(null)
    }

    // ---------- core API helper / 401 ----------

    private suspend fun handleUnauthorized(): Nothing {
        withContext(Dispatchers.Main.immediate) {
            onUnauthorized()
        }
        throw CloudUnauthorizedException()
    }

    private suspend fun <T> api(block: suspend (baseUrl: String, token: String) -> T): T {
        val startEpoch = epoch
        val base = session.baseUrl
        val token = session.token
        if (!session.paired || token.isBlank()) throw CloudUnauthorizedException()
        val result = try {
            block(base, token)
        } catch (e: ApiException) {
            if (e.code == ApiCode.UNAUTHORIZED || e.httpStatus == 401) throw handleUnauthorized()
            throw e
        }
        if (startEpoch != epoch) throw CloudUnauthorizedException()
        return result
    }

    private suspend fun callOpenIgnoringErrors(fileId: String) {
        try {
            api { base, token -> LibraryApi.openFile(base, token, fileId) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudUnauthorizedException) {
            throw e
        } catch (_: Exception) {
            // Recording "recent" is best-effort; ignore failures.
        }
    }

    // ---------- browsing ----------

    fun selectView(view: CloudLibraryView) {
        resetSearch()
        update { it.copy(view = view) }
        loadCurrent()
    }

    fun refresh() {
        if (ui.searchActive && ui.searchQuery.isNotBlank()) {
            submitSearch()
            return
        }
        loadCurrent()
    }

    private fun loadCurrent() {
        val st = ui
        when (st.view) {
            CloudLibraryView.ALL -> loadFolder(st.currentFolderId)
            CloudLibraryView.FAVORITES -> loadFavorites()
            CloudLibraryView.RECENT -> loadRecent()
            CloudLibraryView.TRASH -> loadTrash()
        }
    }

    fun enterFolder(folderId: String?) {
        resetSearch()
        update {
            it.copy(
                view = CloudLibraryView.ALL,
                currentFolderId = folderId,
                folders = if (folderId == it.currentFolderId) it.folders else emptyList(),
                files = if (folderId == it.currentFolderId) it.files else emptyList(),
                breadcrumb = if (folderId == null) emptyList() else it.breadcrumb,
            )
        }
        loadFolder(folderId)
    }

    fun loadFolder(folderId: String?) {
        val seq = loadSeq.incrementAndGet()
        scope.launch {
            update { it.copy(loading = true, error = null, currentFolderId = folderId) }
            try {
                val res = api { base, token -> LibraryApi.list(base, token, folderId) }
                if (seq != loadSeq.get()) return@launch
                update {
                    it.copy(
                        loading = false,
                        error = null,
                        currentFolderId = folderId,
                        breadcrumb = res.breadcrumb,
                        folders = res.folders,
                        files = res.files,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                if (seq != loadSeq.get()) return@launch
                update { it.copy(loading = false, error = e.toLibraryMessage()) }
            }
        }
    }

    private fun loadFavorites() {
        val seq = loadSeq.incrementAndGet()
        scope.launch {
            update { it.copy(loading = true, error = null) }
            try {
                val files = api { base, token -> LibraryApi.favorites(base, token) }
                if (seq != loadSeq.get()) return@launch
                update { it.copy(loading = false, error = null, favorites = files) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                if (seq != loadSeq.get()) return@launch
                update { it.copy(loading = false, error = e.toLibraryMessage()) }
            }
        }
    }

    private fun loadRecent() {
        val seq = loadSeq.incrementAndGet()
        scope.launch {
            update { it.copy(loading = true, error = null) }
            try {
                val files = api { base, token -> LibraryApi.recent(base, token) }
                if (seq != loadSeq.get()) return@launch
                update { it.copy(loading = false, error = null, recent = files) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                if (seq != loadSeq.get()) return@launch
                update { it.copy(loading = false, error = e.toLibraryMessage()) }
            }
        }
    }

    fun loadTrash() {
        val seq = loadSeq.incrementAndGet()
        scope.launch {
            update { it.copy(loading = true, error = null) }
            try {
                val items = api { base, token -> LibraryApi.trash(base, token) }
                if (seq != loadSeq.get()) return@launch
                update { it.copy(loading = false, error = null, trash = items) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                if (seq != loadSeq.get()) return@launch
                update { it.copy(loading = false, error = e.toLibraryMessage()) }
            }
        }
    }

    private fun refreshAfterMutation() {
        val st = ui
        if (st.searchActive && st.searchQuery.isNotBlank()) {
            submitSearch()
        } else {
            loadCurrent()
        }
    }

    // ---------- search ----------

    fun onSearchQueryChange(q: String) {
        if (q.isBlank()) {
            clearSearch()
            return
        }
        update { it.copy(searchQuery = q, searchActive = true, searchLoading = true, searchError = null) }
        searchDebounce?.cancel()
        searchDebounce = scope.launch {
            delay(350)
            performSearch(q.trim())
        }
    }

    fun submitSearch() {
        searchDebounce?.cancel()
        searchDebounce = null
        val q = ui.searchQuery.trim()
        if (q.isBlank()) {
            clearSearch()
            return
        }
        update { it.copy(searchActive = true) }
        scope.launch { performSearch(q) }
    }

    /** Clears the search and returns to All Files (current folder). */
    fun clearSearch() {
        val wasSearch = ui.searchActive || ui.searchQuery.isNotEmpty()
        val wasAll = ui.view == CloudLibraryView.ALL
        resetSearch()
        update { it.copy(view = CloudLibraryView.ALL) }
        if (wasSearch || !wasAll) loadFolder(ui.currentFolderId)
    }

    private fun resetSearch() {
        searchDebounce?.cancel()
        searchDebounce = null
        searchSeq.incrementAndGet()
        update {
            it.copy(
                searchQuery = "",
                searchActive = false,
                searchLoading = false,
                searchError = null,
                searchFiles = emptyList(),
                searchFolders = emptyList(),
            )
        }
    }

    private suspend fun performSearch(q: String) {
        if (q.isBlank()) return
        val seq = searchSeq.incrementAndGet()
        update { it.copy(searchLoading = true, searchError = null) }
        try {
            val res = api { base, token -> LibraryApi.search(base, token, q, 50) }
            if (seq != searchSeq.get()) return
            update {
                it.copy(
                    searchLoading = false,
                    searchError = null,
                    searchFiles = res.files,
                    searchFolders = res.folders,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: CloudUnauthorizedException) {
        } catch (e: Exception) {
            if (seq != searchSeq.get()) return
            update { it.copy(searchLoading = false, searchError = e.toLibraryMessage()) }
        }
    }

    // ---------- folder operations ----------

    fun createFolder(name: String) {
        val clean = name.trim()
        if (clean.isBlank()) {
            update { it.copy(message = "Folder name cannot be empty") }
            return
        }
        val parentId = ui.currentFolderId
        scope.launch {
            update { it.copy(busy = true) }
            try {
                val folder = api { base, token -> LibraryApi.createFolder(base, token, clean, parentId) }
                update { it.copy(busy = false, message = "Folder created: ${folder.name.ifBlank { clean }}") }
                refreshAfterMutation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update { it.copy(busy = false, message = "Create folder failed: ${e.toLibraryMessage()}") }
            }
        }
    }

    fun renameFolder(folder: LibraryFolder, newName: String) {
        val clean = newName.trim()
        if (clean.isBlank()) {
            update { it.copy(message = "Folder name cannot be empty") }
            return
        }
        if (clean == folder.name) return
        scope.launch {
            update { it.copy(busy = true) }
            try {
                api { base, token -> LibraryApi.updateFolder(base, token, folder.id, name = clean) }
                update { it.copy(busy = false, message = "Folder renamed: $clean") }
                refreshAfterMutation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update { it.copy(busy = false, message = "Rename failed: ${e.toLibraryMessage()}") }
            }
        }
    }

    fun moveFolder(folder: LibraryFolder, targetFolderId: String?) {
        if (targetFolderId == folder.parentId) {
            update { it.copy(message = "Folder is already in that location") }
            return
        }
        scope.launch {
            update { it.copy(busy = true) }
            try {
                api { base, token ->
                    LibraryApi.updateFolder(
                        base, token, folder.id,
                        parentId = targetFolderId,
                        changeParent = true,
                    )
                }
                update { it.copy(busy = false, message = "Folder moved: ${folder.name}") }
                refreshAfterMutation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update { it.copy(busy = false, message = "Move failed: ${e.toLibraryMessage()}") }
            }
        }
    }

    fun deleteFolder(folder: LibraryFolder) {
        scope.launch {
            update { it.copy(busy = true) }
            try {
                api { base, token -> LibraryApi.deleteFolder(base, token, folder.id) }
                update { it.copy(busy = false, message = "Moved to trash: ${folder.name}") }
                refreshAfterMutation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update { it.copy(busy = false, message = "Delete failed: ${e.toLibraryMessage()}") }
            }
        }
    }

    fun loadMoveFolders() {
        update { it.copy(moveFoldersLoading = true) }
        scope.launch {
            try {
                val folders = api { base, token -> LibraryApi.folders(base, token) }
                update { it.copy(moveFolders = folders, moveFoldersLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update {
                    it.copy(
                        moveFoldersLoading = false,
                        message = "Failed to load folders: ${e.toLibraryMessage()}",
                    )
                }
            }
        }
    }

    // ---------- file operations ----------

    fun renameFile(file: LibraryFile, input: String) {
        var name = input.trim()
        if (name.isBlank()) {
            update { it.copy(message = "File name cannot be empty") }
            return
        }
        val ext = file.ext.trimStart('.').lowercase()
        if (ext.isNotEmpty()) {
            val typedExt = libraryExtOf(name)
            if (name.endsWith(".") || typedExt.isEmpty()) {
                name = name.trimEnd('.') + ".$ext"
            } else if (typedExt != ext) {
                if (typedExt in LibraryLimits.ALLOWED_EXTS) {
                    update { it.copy(message = "Rename must keep the original extension .$ext") }
                    return
                } else {
                    // Dot inside the stem (e.g. "report.v1") is not a new extension.
                    name = "$name.$ext"
                }
            }
        }
        if (name == file.name) return
        scope.launch {
            update { it.copy(busy = true) }
            try {
                api { base, token ->
                    LibraryApi.updateFile(base, token, file.id, name = name, rev = file.rev)
                }
                update { it.copy(busy = false, message = "Renamed: $name") }
                refreshAfterMutation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update { it.copy(busy = false, message = "Rename failed: ${e.toLibraryMessage()}") }
            }
        }
    }

    fun toggleFavorite(file: LibraryFile) {
        val target = !file.favorite
        scope.launch {
            try {
                api { base, token ->
                    LibraryApi.updateFile(base, token, file.id, favorite = target)
                }
                update {
                    it.copy(
                        message = if (target) "Added to favorites: ${file.name}"
                        else "Removed from favorites: ${file.name}",
                    )
                }
                refreshAfterMutation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update { it.copy(message = "Favorite failed: ${e.toLibraryMessage()}") }
            }
        }
    }

    fun moveFile(file: LibraryFile, targetFolderId: String?) {
        if (targetFolderId == file.folderId) {
            update { it.copy(message = "File is already in that location") }
            return
        }
        scope.launch {
            update { it.copy(busy = true) }
            try {
                api { base, token ->
                    LibraryApi.updateFile(
                        base, token, file.id,
                        folderId = targetFolderId,
                        changeFolder = true,
                        rev = file.rev,
                    )
                }
                update { it.copy(busy = false, message = "File moved: ${file.name}") }
                refreshAfterMutation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update { it.copy(busy = false, message = "Move failed: ${e.toLibraryMessage()}") }
            }
        }
    }

    fun deleteFile(file: LibraryFile) {
        scope.launch {
            update { it.copy(busy = true) }
            try {
                api { base, token -> LibraryApi.deleteFile(base, token, file.id) }
                update { it.copy(busy = false, message = "Moved to trash: ${file.name}") }
                refreshAfterMutation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update { it.copy(busy = false, message = "Delete failed: ${e.toLibraryMessage()}") }
            }
        }
    }

    // ---------- trash operations ----------

    fun restoreTrashItem(item: LibraryTrashItem) {
        if (ui.trashBusy) return
        scope.launch {
            update { it.copy(trashBusy = true) }
            try {
                val res = api { base, token -> LibraryApi.trashRestore(base, token, item.id) }
                update {
                    it.copy(
                        trashBusy = false,
                        message = "Restored: ${res.name.ifBlank { item.name }}",
                    )
                }
                loadTrash()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update { it.copy(trashBusy = false, message = "Restore failed: ${e.toLibraryMessage()}") }
            }
        }
    }

    fun purgeTrashItem(item: LibraryTrashItem) {
        if (ui.trashBusy) return
        scope.launch {
            update { it.copy(trashBusy = true) }
            try {
                val res = api { base, token -> LibraryApi.trashDelete(base, token, item.id) }
                val msg = when {
                    item.isFolder && res.releasedFiles > 0 ->
                        "Folder deleted permanently; ${res.releasedFiles} file(s) kept as unfiled in root"
                    item.isFolder -> "Folder deleted permanently"
                    else -> "File deleted permanently: ${item.name}"
                }
                update { it.copy(trashBusy = false, message = msg) }
                loadTrash()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update { it.copy(trashBusy = false, message = "Permanent delete failed: ${e.toLibraryMessage()}") }
            }
        }
    }

    fun emptyTrash() {
        if (ui.trashBusy) return
        scope.launch {
            update { it.copy(trashBusy = true) }
            try {
                val res = api { base, token -> LibraryApi.trashEmpty(base, token) }
                update {
                    it.copy(
                        trashBusy = false,
                        message = "Trash emptied; ${res.removed} item(s) permanently deleted",
                    )
                }
                loadTrash()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update { it.copy(trashBusy = false, message = "Empty trash failed: ${e.toLibraryMessage()}") }
            }
        }
    }

    // ---------- uploads / replace ----------

    fun enqueueUploads(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val folderId = ui.currentFolderId
        scope.launch {
            val tasks = withContext(io) { uris.map { buildCreateTask(it, folderId) } }
            update { st -> st.copy(uploads = st.uploads + tasks) }
            val pending = tasks.filter { it.status == CloudUploadStatus.PENDING }
            pending.forEach { uploadQueue.addLast(it.id) }
            pumpUploads()
            tasks.filter { it.status == CloudUploadStatus.FAILED }.forEach { t ->
                update { it.copy(message = "Upload skipped: ${t.name} — ${t.error}") }
            }
        }
    }

    /** Replace upload: validate extension matches original, then enqueue. */
    fun enqueueReplace(file: LibraryFile, uri: Uri) {
        scope.launch {
            val task = withContext(io) {
                val pickedName = queryDisplayName(uri) ?: "file_${System.currentTimeMillis()}"
                val size = resolveSize(uri) ?: 0L
                val pickedExt = libraryExtOf(pickedName)
                val base = CloudUploadTask(
                    id = UUID.randomUUID().toString(),
                    uri = uri,
                    name = file.name,
                    totalSize = size,
                    mode = CloudUploadMode.REPLACE,
                    targetFileId = file.id,
                    targetRev = file.rev,
                )
                val expectedExt = file.ext.trimStart('.').lowercase()
                when {
                    expectedExt.isNotEmpty() && !matchesExt(pickedName, expectedExt) ->
                        base.copy(
                            status = CloudUploadStatus.FAILED,
                            error = "Extension mismatch: only .$expectedExt is allowed",
                        )
                    pickedExt !in LibraryLimits.ALLOWED_EXTS ->
                        base.copy(
                            status = CloudUploadStatus.FAILED,
                            error = "Unsupported file type: .${pickedExt.ifEmpty { "?" }}",
                        )
                    size <= 0L -> base.copy(status = CloudUploadStatus.FAILED, error = "File is empty or unreadable")
                    size > LibraryLimits.MAX_FILE_BYTES ->
                        base.copy(status = CloudUploadStatus.FAILED, error = "File exceeds the 500MB limit")
                    else -> base
                }
            }
            if (task.status == CloudUploadStatus.FAILED) {
                update { it.copy(message = "Replace failed: ${task.error}") }
                return@launch
            }
            update { it.copy(uploads = it.uploads + task) }
            uploadQueue.addLast(task.id)
            pumpUploads()
        }
    }

    private fun matchesExt(name: String, cleanExt: String): Boolean =
        cleanExt.isNotEmpty() && name.lowercase().endsWith(".$cleanExt")

    private fun buildCreateTask(uri: Uri, folderId: String?): CloudUploadTask {
        val name = queryDisplayName(uri) ?: "file_${System.currentTimeMillis()}"
        val size = resolveSize(uri) ?: 0L
        val ext = libraryExtOf(name)
        val base = CloudUploadTask(
            id = UUID.randomUUID().toString(),
            uri = uri,
            name = name,
            totalSize = size,
            folderId = folderId,
        )
        return when {
            ext.isEmpty() -> base.copy(
                status = CloudUploadStatus.FAILED,
                error = "Unsupported file type (missing extension)",
            )
            ext !in LibraryLimits.ALLOWED_EXTS -> base.copy(
                status = CloudUploadStatus.FAILED,
                error = "Unsupported file type: .$ext",
            )
            size <= 0L -> base.copy(status = CloudUploadStatus.FAILED, error = "File is empty or unreadable")
            size > LibraryLimits.MAX_FILE_BYTES ->
                base.copy(status = CloudUploadStatus.FAILED, error = "File exceeds the 500MB limit")
            else -> base
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun resolveSize(uri: Uri): Long? {
        val queried: Long? = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
        }.getOrNull()
        if (queried != null && queried >= 0L) return queried
        return try {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { s ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > LibraryLimits.MAX_FILE_BYTES + 1L) break
                }
                total
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun pumpUploads() {
        if (uploadWorkerJob?.isActive == true) return
        uploadWorkerJob = scope.launch {
            while (isActive) {
                val id = uploadQueue.removeFirstOrNull() ?: break
                val task = ui.uploads.firstOrNull { it.id == id } ?: continue
                if (task.status != CloudUploadStatus.PENDING) continue
                val job = launch { runUploadTask(id) }
                taskJobs[id] = job
                job.join()
                taskJobs.remove(id)
            }
        }
    }

    private suspend fun runUploadTask(id: String) {
        val task = ui.uploads.firstOrNull { it.id == id } ?: return
        if (task.status != CloudUploadStatus.PENDING) return
        updateTask(id) { it.copy(status = CloudUploadStatus.UPLOADING, sentBytes = 0L, error = null) }
        val onProgress: (Long) -> Unit = { sent ->
            updateTask(id) { t ->
                if (t.status == CloudUploadStatus.CANCELLED) t else t.copy(sentBytes = sent.coerceAtMost(t.totalSize))
            }
        }
        val isCancelled: () -> Boolean = {
            ui.uploads.firstOrNull { it.id == id }?.status == CloudUploadStatus.CANCELLED
        }
        try {
            val outcome = runChunkedUpload(task, onProgress, isCancelled)
            val finalStatus = if (outcome.instant) CloudUploadStatus.INSTANT else CloudUploadStatus.DONE
            updateTask(id) { it.copy(status = finalStatus, sentBytes = it.totalSize, error = null) }
            val resultName = outcome.file?.name ?: task.name
            val msg = when {
                outcome.instant && task.mode == CloudUploadMode.REPLACE -> "Replace completed (instant): $resultName"
                outcome.instant -> "Instant upload completed: $resultName"
                task.mode == CloudUploadMode.REPLACE -> "Replace upload completed: $resultName"
                else -> "Upload completed: $resultName"
            }
            update { it.copy(message = msg) }
            refreshAfterMutation()
        } catch (e: CancellationException) {
            updateTask(id) {
                if (it.status == CloudUploadStatus.CANCELLED) it else it.copy(status = CloudUploadStatus.CANCELLED)
            }
            throw e
        } catch (_: CloudUnauthorizedException) {
            // Library state was already reset by 401 handling.
        } catch (e: Exception) {
            val cancelled = ui.uploads.firstOrNull { it.id == id }?.status == CloudUploadStatus.CANCELLED
            if (cancelled) {
                updateTask(id) { it.copy(status = CloudUploadStatus.CANCELLED) }
            } else {
                updateTask(id) { it.copy(status = CloudUploadStatus.FAILED, error = e.toLibraryMessage()) }
            }
        }
    }

    private suspend fun runChunkedUpload(
        task: CloudUploadTask,
        onProgress: (Long) -> Unit,
        isCancelled: () -> Boolean,
    ): CloudUploadOutcome {
        val init = api { base, token ->
            if (task.mode == CloudUploadMode.REPLACE) {
                LibraryApi.uploadInitReplace(
                    base, token,
                    fileId = task.targetFileId.orEmpty(),
                    totalSize = task.totalSize,
                    rev = task.targetRev,
                )
            } else {
                LibraryApi.uploadInitCreate(
                    base, token,
                    folderId = task.folderId,
                    name = task.name,
                    totalSize = task.totalSize,
                )
            }
        }
        if (init.exists && init.file != null) {
            onProgress(task.totalSize)
            return CloudUploadOutcome(init.file, instant = true)
        }
        val uploadId = init.uploadId?.takeIf { it.isNotBlank() }
            ?: throw ApiException(-1, "Upload init failed: missing uploadId")
        val chunkSize = init.chunkSize.takeIf { it > 0 } ?: LibraryLimits.CHUNK_SIZE
        val totalChunks = init.totalChunks.takeIf { it > 0 }
            ?: ((task.totalSize + chunkSize - 1) / chunkSize).toInt()
        val haveBlocks = init.haveBlocks.toSet()
        val resolver = context.contentResolver
        var sent = 0L
        for (seq in 0 until totalChunks) {
            if (isCancelled()) throw CancellationException("Upload cancelled")
            val offset = seq.toLong() * chunkSize
            val length = min(chunkSize.toLong(), (task.totalSize - offset).coerceAtLeast(0L))
            if (seq !in haveBlocks && length > 0) {
                if (length > Int.MAX_VALUE) throw IOException("Chunk too large")
                val bytes = withContext(io) { readChunk(resolver, task.uri, offset, length) }
                if (isCancelled()) throw CancellationException("Upload cancelled")
                api { base, token -> LibraryApi.uploadChunk(base, token, uploadId, seq, bytes) }
            }
            sent += length
            onProgress(sent.coerceAtMost(task.totalSize))
        }
        if (isCancelled()) throw CancellationException("Upload cancelled")
        val file = api { base, token -> LibraryApi.uploadComplete(base, token, uploadId) }
        onProgress(task.totalSize)
        return CloudUploadOutcome(file, instant = false)
    }

    fun cancelUpload(id: String) {
        val task = ui.uploads.firstOrNull { it.id == id } ?: return
        when (task.status) {
            CloudUploadStatus.PENDING -> {
                uploadQueue.remove(id)
                updateTask(id) { it.copy(status = CloudUploadStatus.CANCELLED) }
            }
            CloudUploadStatus.UPLOADING -> {
                updateTask(id) { it.copy(status = CloudUploadStatus.CANCELLED) }
                taskJobs[id]?.cancel()
            }
            else -> {}
        }
    }

    fun retryUpload(id: String) {
        val task = ui.uploads.firstOrNull { it.id == id } ?: return
        if (task.status != CloudUploadStatus.FAILED && task.status != CloudUploadStatus.CANCELLED) return
        updateTask(id) { it.copy(status = CloudUploadStatus.PENDING, sentBytes = 0L, error = null) }
        if (!uploadQueue.contains(id)) uploadQueue.addLast(id)
        pumpUploads()
    }

    fun removeUpload(id: String) {
        val task = ui.uploads.firstOrNull { it.id == id } ?: return
        if (task.status == CloudUploadStatus.PENDING || task.status == CloudUploadStatus.UPLOADING) return
        update { st -> st.copy(uploads = st.uploads.filterNot { it.id == id }) }
    }

    fun clearFinishedUploads() {
        update { st ->
            st.copy(
                uploads = st.uploads.filter {
                    it.status == CloudUploadStatus.PENDING || it.status == CloudUploadStatus.UPLOADING
                },
            )
        }
    }

    private fun updateTask(id: String, transform: (CloudUploadTask) -> CloudUploadTask) {
        update { st ->
            st.copy(uploads = st.uploads.map { t -> if (t.id == id) transform(t) else t })
        }
    }

    // ---------- downloads ----------

    fun download(file: LibraryFile) {
        if (ui.download?.status == CloudDownloadStatus.RUNNING) {
            update { it.copy(message = "A download is already in progress") }
            return
        }
        downloadJob?.cancel()
        downloadJob = scope.launch {
            try {
                callOpenIgnoringErrors(file.id)
                update {
                    it.copy(
                        download = CloudDownloadState(
                            fileId = file.id,
                            name = file.name,
                            bytes = 0L,
                            total = if (file.size > 0L) file.size else -1L,
                            status = CloudDownloadStatus.RUNNING,
                        ),
                    )
                }
                var lastEmit = 0L
                val savedTo = saveDownload(file) { written, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 120L || (total > 0L && written >= total)) {
                        lastEmit = now
                        scope.launch {
                            update { st ->
                                val d = st.download ?: return@update st
                                st.copy(download = d.copy(bytes = written, total = if (total > 0L) total else d.total))
                            }
                        }
                    }
                }
                update { it.copy(download = null, message = "Saved to $savedTo") }
                if (ui.view == CloudLibraryView.RECENT && !ui.searchActive) loadRecent()
            } catch (e: CancellationException) {
                update { it.copy(download = null) }
                throw e
            } catch (_: CloudUnauthorizedException) {
                // Library state was already reset by 401 handling.
            } catch (e: Exception) {
                update { it.copy(download = null, message = "Download failed: ${e.toLibraryMessage()}") }
            }
        }
    }

    private suspend fun saveDownload(
        file: LibraryFile,
        onProgress: (written: Long, total: Long) -> Unit,
    ): String = withContext(io) {
        val safeName = DownloadHelper.safeFileName(file.name)
        val mime = file.mime.takeIf { it.isNotBlank() } ?: DownloadHelper.guessMime(safeName)
        val canPublic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        if (canPublic) {
            var out: OutputStream? = null
            var uri: Uri? = null
            try {
                val pair = DownloadHelper.openDownloadStream(context, safeName, mime, DOWNLOAD_SUBDIR)
                out = pair.first
                uri = pair.second
                downloadToStream(file.id, out, onProgress = onProgress)
                out.close()
                out = null
                DownloadHelper.finishMediaStore(context, uri)
                return@withContext if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    "Downloads/$DOWNLOAD_SUBDIR/$safeName"
                } else {
                    @Suppress("DEPRECATION")
                    val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    File(base, "$DOWNLOAD_SUBDIR/$safeName").absolutePath
                }
            } catch (e: CancellationException) {
                runCatching { out?.close() }
                DownloadHelper.abortMediaStore(context, uri)
                throw e
            } catch (e: CloudUnauthorizedException) {
                runCatching { out?.close() }
                DownloadHelper.abortMediaStore(context, uri)
                throw e
            } catch (e: Exception) {
                runCatching { out?.close() }
                DownloadHelper.abortMediaStore(context, uri)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) throw e
                // API 26-28: public folder failed; fall back to app external downloads dir.
            }
        }
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "downloads")
        val dir = File(baseDir, DOWNLOAD_SUBDIR).apply { mkdirs() }
        val target = uniqueFile(dir, safeName)
        try {
            target.outputStream().use { out ->
                downloadToStream(file.id, out, onProgress = onProgress)
            }
        } catch (e: CancellationException) {
            runCatching { target.delete() }
            throw e
        } catch (e: CloudUnauthorizedException) {
            runCatching { target.delete() }
            throw e
        } catch (e: Exception) {
            runCatching { target.delete() }
            throw e
        }
        target.absolutePath
    }

    private fun uniqueFile(dir: File, name: String): File {
        val direct = File(dir, name)
        if (!direct.exists()) return direct
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = File(dir, "$stem ($i)$ext")
            if (!candidate.exists()) return candidate
            i++
        }
    }

    private suspend fun downloadToStream(
        fileId: String,
        out: OutputStream,
        maxBytes: Long? = null,
        tooLargeMessage: String = PREVIEW_LIMIT_DEFAULT_MESSAGE,
        onProgress: (Long, Long) -> Unit,
    ) = withContext(io) {
        api { base, token ->
            val response = LibraryApi.content(base, token, fileId, download = true)
            val total = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()?.takeIf { it > 0L } ?: -1L
            if (maxBytes != null && total > maxBytes) throw IOException(tooLargeMessage)
            response.bodyAsChannel().toInputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                var written = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    written += n
                    if (maxBytes != null && written > maxBytes) throw IOException(tooLargeMessage)
                    out.write(buf, 0, n)
                    onProgress(written, total)
                }
                out.flush()
            }
        }
    }

    private suspend fun fetchPreviewBytes(fileId: String, maxBytes: Int): PreviewBytes = withContext(io) {
        api { base, token ->
            val response = LibraryApi.content(base, token, fileId, download = false)
            response.bodyAsChannel().toInputStream().use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var total = 0
                var truncated = false
                while (total <= maxBytes) {
                    val n = input.read(buf)
                    if (n < 0) break
                    val room = maxBytes + 1 - total
                    if (room <= 0) {
                        truncated = true
                        break
                    }
                    val take = min(n, room)
                    out.write(buf, 0, take)
                    total += take
                    if (take < n) {
                        truncated = true
                        break
                    }
                }
                val all = out.toByteArray()
                if (all.size > maxBytes) {
                    PreviewBytes(all.copyOf(maxBytes), truncated = true)
                } else {
                    PreviewBytes(all, truncated)
                }
            }
        }
    }

    private suspend fun downloadToFile(
        fileId: String,
        dest: File,
        onProgress: ((Long, Long) -> Unit)? = null,
        maxBytes: Long? = null,
        tooLargeMessage: String = PREVIEW_LIMIT_DEFAULT_MESSAGE,
    ) {
        try {
            dest.parentFile?.mkdirs()
            dest.outputStream().use { out ->
                downloadToStream(fileId, out, maxBytes, tooLargeMessage) { written, total ->
                    onProgress?.invoke(written, total)
                }
            }
        } catch (e: CancellationException) {
            runCatching { dest.delete() }
            throw e
        } catch (e: Exception) {
            runCatching { dest.delete() }
            throw e
        }
    }

    // ---------- preview ----------

    /** Clicking the file name: preview PDF/TXT/MD/docx/pptx; download-only types download directly. */
    fun onFileClick(file: LibraryFile) {
        if (file.canPreview) openPreview(file) else download(file)
    }

    fun openPreview(file: LibraryFile) {
        if (!file.canPreview) {
            download(file)
            return
        }
        val isPdf = file.effectivePreviewKind.equals("pdf", ignoreCase = true)
        val existing = recentStore?.findReading(file.id)
        val initialPage = if (isPdf) {
            val page = RecentLogic.initialPdfPage(existing, file.sha256)
            val savedCount = if (existing != null && !RecentLogic.shaChanged(existing.sha256, file.sha256)) {
                existing.pageCount
            } else {
                0
            }
            recentStore?.recordReadingOpen(
                file,
                pageIndex = page,
                pageCount = savedCount,
            )
            page
        } else {
            recentStore?.recordReadingOpen(file, pageIndex = 0, pageCount = 0)
            0
        }
        scope.launch {
            try {
                callOpenIgnoringErrors(file.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            }
        }
        update {
            it.copy(preview = CloudPreviewRequest(file, previewNonce.incrementAndGet(), initialPage))
        }
    }

    /** Persists PDF reader progress after a successful load or page change (local only). */
    fun onReaderPageChanged(file: LibraryFile, pageIndex: Int, pageCount: Int) {
        recentStore?.updatePdfProgress(file.id, file.sha256, pageIndex, pageCount)
    }

    fun closePreview() {
        update { it.copy(preview = null) }
        if (ui.view == CloudLibraryView.RECENT && !ui.searchActive) loadRecent()
    }

    // ---------- markdown editor ----------

    /** Backend for the Markdown editor overlay (content fetch, replace upload, latest metadata). */
    internal fun markdownBackend(): MarkdownEditorBackend = object : MarkdownEditorBackend {
        override val scope: CoroutineScope get() = this@CloudLibraryState.scope

        override suspend fun readBytes(fileId: String, maxBytes: Int): PreviewBytes =
            fetchPreviewBytes(fileId, maxBytes)

        override suspend fun replaceFile(file: LibraryFile, bytes: ByteArray): LibraryFile =
            api { base, token ->
                // Replace upload: rev checked, no name sent, single chunk for <= 4MB.
                val init = LibraryApi.uploadInitReplace(
                    base,
                    token,
                    fileId = file.id,
                    totalSize = bytes.size.toLong(),
                    rev = file.rev,
                )
                val instantFile = init.file
                if (init.exists && instantFile != null) {
                    instantFile
                } else {
                    val uploadId = init.uploadId?.takeIf { it.isNotBlank() }
                        ?: throw ApiException(-1, "Upload init failed: missing uploadId")
                    val chunkSize = init.chunkSize.takeIf { it > 0 } ?: LibraryLimits.CHUNK_SIZE
                    val totalChunks = init.totalChunks.takeIf { it > 0 }
                        ?: ((bytes.size + chunkSize - 1) / chunkSize)
                    val have = init.haveBlocks.toSet()
                    for (seq in 0 until totalChunks) {
                        if (seq in have) continue
                        val offset = seq * chunkSize
                        val end = min(offset + chunkSize, bytes.size)
                        val chunk = if (offset == 0 && end == bytes.size) {
                            bytes
                        } else {
                            bytes.copyOfRange(offset, end)
                        }
                        LibraryApi.uploadChunk(base, token, uploadId, seq, chunk)
                    }
                    LibraryApi.uploadComplete(base, token, uploadId)
                }
            }

        override suspend fun latestFile(folderId: String?, fileId: String): LibraryFile? =
            api { base, token ->
                LibraryApi.list(base, token, folderId).files.firstOrNull { it.id == fileId }
            }

        override fun onSaved(updated: LibraryFile) = onMarkdownFileChanged(updated, refreshList = true)

        override fun onReloaded(updated: LibraryFile) = onMarkdownFileChanged(updated, refreshList = false)
    }

    /**
     * Creates a new Markdown file in the current folder (non-empty template, UTF-8) with the
     * create upload flow, refreshes the folder and opens the returned file (server may rename
     * duplicates). Invalid names / failures only post a message and do not open the editor.
     */
    fun createMarkdown(input: String) {
        val normalized = MarkdownEdit.normalizeFileName(input)
        if (normalized is MarkdownFileNameResult.Invalid) {
            update { it.copy(message = normalized.message) }
            return
        }
        val name = (normalized as MarkdownFileNameResult.Valid).name
        val folderId = ui.currentFolderId
        val bytes = MarkdownEdit.encodeUtf8(MarkdownEdit.markdownTemplate(name))
        scope.launch {
            update { it.copy(busy = true) }
            try {
                val created = api { base, token ->
                    val init = LibraryApi.uploadInitCreate(
                        base,
                        token,
                        folderId = folderId,
                        name = name,
                        totalSize = bytes.size.toLong(),
                    )
                    val instantFile = init.file
                    if (init.exists && instantFile != null) {
                        instantFile
                    } else {
                        val uploadId = init.uploadId?.takeIf { it.isNotBlank() }
                            ?: throw ApiException(-1, "Upload init failed: missing uploadId")
                        LibraryApi.uploadChunk(base, token, uploadId, 0, bytes)
                        LibraryApi.uploadComplete(base, token, uploadId)
                    }
                }
                if (created.id.isBlank()) throw ApiException(-1, "Create failed: empty response")
                val createdFile = if (created.previewKind.isBlank()) {
                    created.copy(previewKind = "markdown")
                } else {
                    created
                }
                update { it.copy(busy = false, message = "已新建 Markdown：${createdFile.name.ifBlank { name }}") }
                refreshAfterMutation()
                openPreview(createdFile)
            } catch (e: CancellationException) {
                throw e
            } catch (_: CloudUnauthorizedException) {
            } catch (e: Exception) {
                update { it.copy(busy = false, message = "新建 Markdown 失败：${e.toLibraryMessage()}") }
            }
        }
    }

    private fun onMarkdownFileChanged(updated: LibraryFile, refreshList: Boolean) {
        runCatching {
            if (recentStore?.findReading(updated.id) != null) {
                recentStore.recordReadingOpen(updated, pageIndex = 0, pageCount = 0)
            }
        }
        update { st ->
            st.copy(
                preview = st.preview?.let { p ->
                    if (p.file.id == updated.id) p.copy(file = updated) else p
                },
            )
        }
        if (refreshList) refreshAfterMutation()
    }

    /** TXT / Markdown preview: stream first 4MB and decode UTF-8 -> GB18030 -> fallback. */
    suspend fun loadTextPreview(file: LibraryFile): CloudTextPreview = withContext(io) {
        val res = fetchPreviewBytes(file.id, MAX_TEXT_PREVIEW_BYTES)
        CloudTextPreview(decodeLibraryText(res.bytes), res.truncated)
    }

    /**
     * Resolves a Markdown attachment image URL (same-origin absolute or root-relative
     * `/api/attachments/<id>/download(?size=thumb)`) to a local cached file, downloading through
     * the existing authenticated `api` wrapper on a cache miss (401 triggers the normal unpair
     * flow). Cache hits work offline without network access; [reset] keeps the local cache.
     * Returns null when unpaired / token empty, URL invalid, or fetch fails.
     */
    suspend fun resolveMarkdownAttachment(src: String): MarkdownAttachment? {
        if (!session.paired || session.token.isBlank()) return null
        return try {
            api { base, token ->
                withContext(io) {
                    attachmentCache.getOrFetch(src, base, token)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: CloudUnauthorizedException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    /** PDF preview/reader: persistent cache under cacheDir/library-cache/ keyed by updatedAt. */
    suspend fun preparePdfPreview(
        file: LibraryFile,
        onProgress: ((Long, Long) -> Unit)? = null,
    ): File = withContext(io) {
        cleanupOldPreviewFiles(File(context.cacheDir, PREVIEW_CACHE_DIR))
        previewCache.getOrProduce(
            file = file,
            kind = CACHE_KIND_PDF,
            pipeline = CACHE_PIPELINE_PDF,
            ext = "pdf",
            onHit = {
                val total = file.size.takeIf { it > 0L } ?: 1L
                onProgress?.invoke(total, total)
            },
        ) { work ->
            downloadToFile(file.id, work, onProgress)
            if (work.length() <= 0L) throw IOException("PDF file is empty")
        }
    }

    // ---------- reader (annotations) helpers ----------

    /** Reader PDF download: records /open (best effort) then streams the PDF into cache. */
    internal suspend fun readerDownloadPdf(
        file: LibraryFile,
        onProgress: (Long, Long) -> Unit,
    ): File {
        callOpenIgnoringErrors(file.id)
        return preparePdfPreview(file, onProgress)
    }

    internal suspend fun readerFetchAnnotations(file: LibraryFile): LibraryAnnotationsResult =
        api { base, token -> LibraryApi.annotations(base, token, file.id) }

    internal suspend fun readerSaveAnnotation(
        file: LibraryFile,
        id: String,
        kind: String,
        pageIndex: Int,
        anchor: JsonObject,
        quote: String,
        note: String,
        color: String,
        opacity: Double,
        width: Double,
        rev: Int? = null,
    ): LibraryAnnotation = api { base, token ->
        LibraryApi.saveAnnotation(
            baseUrl = base,
            token = token,
            id = id,
            fileId = file.id,
            sha256 = file.sha256,
            kind = kind,
            pageIndex = pageIndex,
            anchor = anchor,
            quote = quote,
            note = note,
            color = color,
            opacity = opacity,
            width = width,
            rev = rev,
        )
    }

    internal suspend fun readerDeleteAnnotation(id: String): LibraryAnnotationDeleteResult =
        api { base, token -> LibraryApi.deleteAnnotation(base, token, id) }

    internal suspend fun readerClearAnnotations(file: LibraryFile): LibraryAnnotationsClearResult =
        api { base, token -> LibraryApi.clearAnnotations(base, token, file.id) }

    /**
     * Saves an edited local PDF as a NEW Cloud Library PDF copy in the same folder as [file]
     * (`<stem> (edited).pdf`); [file] and its sha/annotations are never replaced or touched.
     * Streams [newPdf] in bounded chunks through the existing create-upload API (init -> chunk ->
     * complete, 401 handled by [api]) and caps size with [LibraryLimits]. On success the current
     * library list is refreshed and the created file is returned; failures are thrown to the UI.
     */
    suspend fun saveEditedPdfCopy(file: LibraryFile, newPdf: File): LibraryFile {
        val totalSize = withContext(io) {
            if (!newPdf.isFile) throw IOException("Edited PDF file is missing")
            val len = newPdf.length()
            if (len <= 0L) throw IOException("Edited PDF is empty")
            if (len > LibraryLimits.MAX_FILE_BYTES) throw IOException("File exceeds the 500MB limit")
            len
        }
        val name = editedPdfCopyName(file.name)
        val created = api { base, token ->
            val init = LibraryApi.uploadInitCreate(
                baseUrl = base,
                token = token,
                folderId = file.folderId,
                name = name,
                totalSize = totalSize,
            )
            val instant = init.file
            if (init.exists && instant != null) {
                instant
            } else {
                val uploadId = init.uploadId?.takeIf { it.isNotBlank() }
                    ?: throw ApiException(-1, "Upload init failed: missing uploadId")
                val chunkSize = init.chunkSize.takeIf { it > 0 } ?: LibraryLimits.CHUNK_SIZE
                val totalChunks = init.totalChunks.takeIf { it > 0 }
                    ?: ((totalSize + chunkSize - 1) / chunkSize).toInt()
                val have = init.haveBlocks.toSet()
                for (seq in 0 until totalChunks) {
                    if (seq in have) continue
                    val offset = seq.toLong() * chunkSize
                    val length = min(chunkSize.toLong(), totalSize - offset)
                    if (length <= 0L) continue
                    val bytes = withContext(io) { readLocalFileChunk(newPdf, offset, length) }
                    LibraryApi.uploadChunk(base, token, uploadId, seq, bytes)
                }
                LibraryApi.uploadComplete(base, token, uploadId)
            }
        }
        if (created.id.isBlank()) throw ApiException(-1, "Create failed: empty response")
        val result = if (created.previewKind.isBlank()) created.copy(previewKind = "pdf") else created
        withContext(Dispatchers.Main.immediate) {
            refreshAfterMutation()
            update { it.copy(message = "Saved copy: ${result.name.ifBlank { name }}") }
        }
        return result
    }

    internal fun postMessage(message: String) {
        update { it.copy(message = message) }
    }

    /**
     * Word (.docx) preview: reject >50MB, reuse cacheDir/library-cache/ when the server updatedAt
     * (plus sha256/size guards) still matches, otherwise download + linearize OMML with
     * [DocxMath.preprocessDocxOutcome] and commit the served .docx atomically. Conversion failures
     * abort the cache commit so a formula-less raw fallback is never permanently cached.
     */
    suspend fun prepareWordPreview(file: LibraryFile): File = withContext(io) {
        if (file.size > MAX_WORD_PREVIEW_BYTES) throw IOException(WORD_TOO_LARGE_MESSAGE)
        cleanupOldPreviewFiles(File(context.cacheDir, PREVIEW_CACHE_DIR))
        previewCache.getOrProduce(
            file = file,
            kind = CACHE_KIND_WORD,
            pipeline = CACHE_PIPELINE_WORD,
            ext = "docx",
        ) { work ->
            callOpenIgnoringErrors(file.id)
            val raw = File(work.parentFile, "${work.name}.raw.part")
            try {
                downloadToFile(file.id, raw)
                val len = raw.length()
                if (len > MAX_WORD_PREVIEW_BYTES) throw IOException(WORD_TOO_LARGE_MESSAGE)
                if (len <= 0L) throw IOException("Word document is empty")
                val outcome = try {
                    DocxMath.preprocessDocxOutcome(raw, work)
                } catch (e: CancellationException) {
                    runCatching { if (work.exists()) work.delete() }
                    throw e
                } catch (t: Throwable) {
                    DocxMathOutcome(
                        result = DocxMathResult.FAILED,
                        stage = "prepare",
                        error = "${t.javaClass.name}: ${t.message ?: ""}".take(600),
                        cause = t,
                    )
                }
                if (!isActive) throw CancellationException("Word preview cancelled")
                when (outcome.result) {
                    DocxMathResult.CONVERTED -> {
                        if (!work.isFile || work.length() <= 0L) {
                            runCatching { if (work.exists()) work.delete() }
                            val detail = "$WORD_MATH_FAILED_MESSAGE: output: converted file is missing or empty"
                            runCatching { Log.w(WORD_LOG_TAG, detail) }
                            throw IOException(detail)
                        }
                        if (outcome.fallbackFormulas > 0) {
                            val warning = "Word math renderer fallback used for ${outcome.fallbackFormulas} " +
                                "formula(s): ${outcome.fallbackError ?: "unknown error"}"
                            runCatching { Log.w(WORD_LOG_TAG, warning) }
                        }
                    }
                    DocxMathResult.NO_MATH -> {
                        runCatching { if (work.exists()) work.delete() }
                        if (!raw.renameTo(work)) {
                            raw.copyTo(work, overwrite = true)
                        }
                    }
                    DocxMathResult.FAILED -> {
                        runCatching { if (work.exists()) work.delete() }
                        runCatching { if (raw.exists()) raw.delete() }
                        val detail = "$WORD_MATH_FAILED_MESSAGE: ${outcome.stage}: " +
                            "${outcome.error ?: "unknown error"}"
                        runCatching { Log.w(WORD_LOG_TAG, detail) }
                        throw IOException(detail, outcome.cause)
                    }
                }
            } finally {
                runCatching { raw.delete() }
            }
        }
    }

    /**
     * PowerPoint (.pptx) preview: reject >50MB, reuse cacheDir/library-cache/ when fresh, otherwise
     * download with the session token and commit atomically. /open is recorded by openPreview().
     */
    suspend fun preparePptxPreview(file: LibraryFile): File = withContext(io) {
        if (file.size > MAX_PPTX_PREVIEW_BYTES) throw IOException(PPTX_TOO_LARGE_MESSAGE)
        cleanupOldPreviewFiles(File(context.cacheDir, PREVIEW_CACHE_DIR))
        previewCache.getOrProduce(
            file = file,
            kind = CACHE_KIND_PPTX,
            pipeline = CACHE_PIPELINE_PPTX,
            ext = "pptx",
        ) { work ->
            downloadToFile(
                file.id,
                work,
                maxBytes = MAX_PPTX_PREVIEW_BYTES,
                tooLargeMessage = PPTX_TOO_LARGE_MESSAGE,
            )
            val len = work.length()
            if (len > MAX_PPTX_PREVIEW_BYTES) throw IOException(PPTX_TOO_LARGE_MESSAGE)
            if (len <= 0L) throw IOException("Presentation is empty")
        }
    }

    private fun cleanupOldPreviewFiles(dir: File) {
        runCatching {
            val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
            dir.listFiles()?.forEach { f -> if (f.isFile && f.lastModified() < cutoff) f.delete() }
        }
    }

    companion object {
        const val DOWNLOAD_SUBDIR = "MyCloudLibrary"
        private const val PREVIEW_CACHE_DIR = "library-preview"
        private const val CACHE_KIND_PDF = "pdf"
        private const val CACHE_PIPELINE_PDF = "pdf-v1"
        internal const val CACHE_KIND_WORD = "word"
        internal const val CACHE_PIPELINE_WORD = "word-math-v3"
        private const val CACHE_KIND_PPTX = "pptx"
        private const val CACHE_PIPELINE_PPTX = "pptx-v1"
        private const val MAX_TEXT_PREVIEW_BYTES = 4 * 1024 * 1024
        private const val MAX_WORD_PREVIEW_BYTES = LibraryLimits.MAX_PREVIEW_BYTES
        private const val WORD_TOO_LARGE_MESSAGE = "Document is larger than 50MB; download it to view."
        private const val WORD_MATH_FAILED_MESSAGE = "Failed to convert Word formulas"
        private const val WORD_LOG_TAG = "OpenNoteWord"
        private const val MAX_PPTX_PREVIEW_BYTES = LibraryLimits.MAX_PREVIEW_BYTES
        private const val PPTX_TOO_LARGE_MESSAGE = "Presentation is larger than 50MB; download it to view."
        private const val PREVIEW_LIMIT_DEFAULT_MESSAGE = "File is larger than the 50MB preview limit; download it to view."
    }
}

/** Cache-file-safe id fragment for preview temp files. */
internal fun safePreviewFileId(id: String): String = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

/** Temp .pptx file under cacheDir/library-preview/: <safeId>_<timestamp>.pptx */
internal fun pptxPreviewTargetFile(dir: File, fileId: String, timestampMs: Long): File =
    File(dir, "${safePreviewFileId(fileId)}_$timestampMs.pptx")

/** Downloaded .docx file under cacheDir/library-preview/: <safeId>_<timestamp>.docx */
internal fun wordPreviewTargetFile(dir: File, fileId: String, timestampMs: Long): File =
    File(dir, "${safePreviewFileId(fileId)}_$timestampMs.docx")

/** OMML-preprocessed .docx under cacheDir/library-preview/: <safeId>_<timestamp>_math.docx */
internal fun wordMathPreviewTargetFile(dir: File, fileId: String, timestampMs: Long): File =
    File(dir, "${safePreviewFileId(fileId)}_${timestampMs}_math.docx")

/** Reads a single chunk (offset..offset+length) from the SAF Uri without loading the whole file. */
private fun readChunk(resolver: ContentResolver, uri: Uri, offset: Long, length: Long): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    val input = resolver.openInputStream(uri) ?: throw IOException("Cannot open selected file")
    input.use { stream ->
        var toSkip = offset
        while (toSkip > 0) {
            val skipped = stream.skip(toSkip)
            if (skipped > 0) {
                toSkip -= skipped
            } else {
                if (stream.read() < 0) throw IOException("File is shorter than expected")
                toSkip -= 1
            }
        }
        var readTotal = 0
        while (readTotal < size) {
            val n = stream.read(out, readTotal, size - readTotal)
            if (n < 0) throw IOException("File changed while uploading (missing ${size - readTotal} bytes)")
            readTotal += n
        }
    }
    return out
}

/** TXT/Markdown decoding: UTF-8 (with BOM) -> GB18030 -> lenient UTF-8 fallback. */
internal fun decodeLibraryText(bytes: ByteArray): String = MarkdownEdit.decodeBytes(bytes)

private const val EDITED_PDF_STEM_LIMIT = 120
private const val EDITED_PDF_DEFAULT_STEM = "document"
private val EDITED_PDF_CONTROL_CHARS = Regex("[\\u0000-\\u001F\\u007F]")
private val EDITED_PDF_UNSAFE_CHARS = Regex("[<>:\"/\\\\|?*]")
private val EDITED_PDF_WHITESPACE = Regex("\\s+")

/**
 * Safe Cloud Library name for a page-edited PDF copy: original stem (extension/path stripped,
 * control and path-unsafe characters replaced, whitespace collapsed, stem length capped) plus
 * " (edited).pdf". Server-side duplicate-name rules handle collisions in the same folder.
 */
internal fun editedPdfCopyName(originalName: String): String {
    val base = originalName.substringAfterLast('/').substringAfterLast('\\').trim()
    val dot = base.lastIndexOf('.')
    val rawStem = if (dot > 0) base.substring(0, dot) else base
    val cleaned = rawStem
        .replace(EDITED_PDF_CONTROL_CHARS, " ")
        .replace(EDITED_PDF_UNSAFE_CHARS, " ")
        .replace(EDITED_PDF_WHITESPACE, " ")
        .trim()
        .trimEnd('.')
        .ifBlank { EDITED_PDF_DEFAULT_STEM }
    val stem = if (cleaned.length > EDITED_PDF_STEM_LIMIT) {
        cleaned.take(EDITED_PDF_STEM_LIMIT).trimEnd().ifBlank { EDITED_PDF_DEFAULT_STEM }
    } else {
        cleaned
    }
    return "$stem (edited).pdf"
}

/** Reads [length] bytes from [file] starting at [offset] (one upload chunk, bounded by Int). */
private fun readLocalFileChunk(file: File, offset: Long, length: Long): ByteArray {
    if (length <= 0L) return ByteArray(0)
    if (length > Int.MAX_VALUE) throw IOException("Chunk too large")
    val out = ByteArray(length.toInt())
    RandomAccessFile(file, "r").use { raf ->
        raf.seek(offset)
        raf.readFully(out)
    }
    return out
}

package data

import AppController
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.LibraryApi
import com.opennote.canvas.core.LibraryBreadcrumb
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryFolder
import com.opennote.canvas.core.LibraryLimits
import com.opennote.canvas.core.LibrarySearchResult
import com.opennote.canvas.core.LibraryTrashItem
import com.opennote.canvas.core.crc32Hex
import com.opennote.canvas.core.sha256Hex
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

const val CLOUD_AUTH_EXPIRED_MESSAGE =
    "Cloud Library session expired or device was revoked (401). Please pair this device again. Your local Canvas notes are kept."

enum class CloudNavView(val label: String) {
    ALL("All Files"),
    FAVORITES("Favorites"),
    RECENT("Recent"),
    TRASH("Trash"),
}

data class CloudDownloadState(
    val name: String,
    val fraction: Float?,
    val done: Long,
    val total: Long,
)

class CloudLibraryController(val app: AppController) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Persistent preview cache under the app data directory (`<home>/library-cache`). */
    val previewCache: LibraryPreviewCache = LibraryPreviewCache(app.paths.libraryCacheDir)

    private val streamHttp: HttpClient = HttpClient(CIO) {
        install(HttpTimeout) {
            requestTimeoutMillis = 600_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 600_000
        }
    }

    var view by mutableStateOf(CloudNavView.ALL)
    var folderId by mutableStateOf<String?>(null)
    var breadcrumb by mutableStateOf<List<LibraryBreadcrumb>>(emptyList())
    var folders by mutableStateOf<List<LibraryFolder>>(emptyList())
    var files by mutableStateOf<List<LibraryFile>>(emptyList())
    var trashItems by mutableStateOf<List<LibraryTrashItem>>(emptyList())
    var searchInput by mutableStateOf("")
    var searchQuery by mutableStateOf("")
    var searchResult by mutableStateOf<LibrarySearchResult?>(null)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
    var reloadKey by mutableStateOf(0)
    var activeDownload by mutableStateOf<CloudDownloadState?>(null)
    var pendingOpenFile by mutableStateOf<LibraryFile?>(null)
    var pdfImport by mutableStateOf<PdfImportUiState?>(null)
    var lastPdfImport by mutableStateOf<PdfNotebookImportResult?>(null)

    val uploads: CloudUploadManager = CloudUploadManager(
        scope = scope,
        baseUrl = { base() },
        token = { token() },
        http = streamHttp,
        onFinished = {
            scope.launch {
                reloadKey += 1
            }
        },
        onUnauthorized = { triggerUnauthorized() },
    )

    private var sessionKey: String? = null
    private var unauthorizedHandling = false

    private fun base(): String = app.config.serverUrl.trim().trimEnd('/')
    private fun token(): String = app.config.token
    private fun currentSessionKey(): String = base() + "|" + token()

    private suspend fun <T> withApi(block: suspend (String, String) -> T): T {
        val b = base()
        val t = token()
        if (b.isBlank() || t.isBlank()) {
            throw ApiException(ApiCode.UNAUTHORIZED, "Not paired", 401)
        }
        return try {
            block(b, t)
        } catch (e: ApiException) {
            if (e.code == ApiCode.UNAUTHORIZED || e.httpStatus == 401) triggerUnauthorized()
            throw e
        }
    }

    /** Runs a Cloud Library API call on IO with the shared pairing/401 handling (used by the PDF reader). */
    internal suspend fun <T> readerApi(block: suspend (String, String) -> T): T =
        withContext(Dispatchers.IO) { withApi(block) }

    private fun triggerUnauthorized() {
        if (unauthorizedHandling) return
        unauthorizedHandling = true
        scope.launch {
            clearState()
            uploads.cancelAll()
            runCatching { app.unpair() }
            app.message = CLOUD_AUTH_EXPIRED_MESSAGE
            unauthorizedHandling = false
        }
    }

    private fun clearState() {
        view = CloudNavView.ALL
        folderId = null
        breadcrumb = emptyList()
        folders = emptyList()
        files = emptyList()
        trashItems = emptyList()
        searchInput = ""
        searchQuery = ""
        searchResult = null
        loading = false
        error = null
        notice = null
        activeDownload = null
        pendingOpenFile = null
        pdfImport = null
        lastPdfImport = null
        sessionKey = null
    }

    /** Converts any failure into a display message; 401 clears pairing and returns to the pair screen. */
    fun handleApiError(e: Throwable): String = when (e) {
        is ApiException -> {
            if (e.code == ApiCode.UNAUTHORIZED || e.httpStatus == 401) {
                triggerUnauthorized()
                "Session expired (401). Please pair this device again."
            } else {
                e.message?.takeIf { it.isNotBlank() } ?: "Request failed (${e.code})"
            }
        }
        is CloudPreviewTooLargeException -> e.message ?: "File is too large to preview"
        is DocxParseException -> e.message ?: "Could not parse Word document"
        is PptxParseException -> e.message ?: "Could not parse presentation"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Network error: ${e.javaClass.simpleName}"
    }

    // ------------------------------------------------------------ navigation

    fun exitSearch() {
        searchInput = ""
        if (searchQuery.isNotEmpty()) searchQuery = ""
    }

    fun selectView(v: CloudNavView) {
        exitSearch()
        if (v == CloudNavView.ALL) folderId = null
        view = v
    }

    fun openFolder(id: String?) {
        exitSearch()
        view = CloudNavView.ALL
        folderId = id
    }

    fun submitSearch() {
        val q = searchInput.trim()
        if (q.isEmpty()) exitSearch() else searchQuery = q
    }

    fun reload() {
        reloadKey += 1
    }

    fun dismissError() {
        error = null
    }

    fun dismissNotice() {
        notice = null
    }

    // ---------------------------------------------------------------- loading

    suspend fun loadCurrent() {
        val key = currentSessionKey()
        if (key != sessionKey) {
            sessionKey = key
            folderId = null
            breadcrumb = emptyList()
            folders = emptyList()
            files = emptyList()
            trashItems = emptyList()
            searchResult = null
            activeDownload = null
            uploads.clearAll()
        }
        loading = true
        error = null
        try {
            val q = searchQuery.trim()
            if (q.isNotEmpty()) {
                searchResult = withContext(Dispatchers.IO) {
                    withApi { b, t -> LibraryApi.search(b, t, q) }
                }
            } else {
                searchResult = null
                when (view) {
                    CloudNavView.ALL -> {
                        val r = withContext(Dispatchers.IO) {
                            withApi { b, t -> LibraryApi.list(b, t, folderId) }
                        }
                        breadcrumb = r.breadcrumb
                        folders = r.folders
                        files = r.files
                    }
                    CloudNavView.FAVORITES -> {
                        files = withContext(Dispatchers.IO) {
                            withApi { b, t -> LibraryApi.favorites(b, t) }
                        }
                        folders = emptyList()
                        breadcrumb = emptyList()
                    }
                    CloudNavView.RECENT -> {
                        files = withContext(Dispatchers.IO) {
                            withApi { b, t -> LibraryApi.recent(b, t) }
                        }
                        folders = emptyList()
                        breadcrumb = emptyList()
                    }
                    CloudNavView.TRASH -> {
                        trashItems = withContext(Dispatchers.IO) {
                            withApi { b, t -> LibraryApi.trash(b, t) }
                        }
                        folders = emptyList()
                        files = emptyList()
                        breadcrumb = emptyList()
                    }
                }
            }
            loading = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = handleApiError(e)
            loading = false
        }
    }

    private fun runAction(successNotice: String? = null, block: suspend (String, String) -> Unit) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { withApi(block) }
                error = null
                if (successNotice != null) notice = successNotice
                reloadKey += 1
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = handleApiError(e)
            }
        }
    }

    /** Loads the flat folder list (for move dialogs). */
    fun loadFolders(onResult: (Result<List<LibraryFolder>>) -> Unit) {
        scope.launch {
            try {
                val all = withContext(Dispatchers.IO) {
                    withApi { b, t -> LibraryApi.folders(b, t) }
                }
                onResult(Result.success(all))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val msg = handleApiError(e)
                error = msg
                onResult(Result.failure(IllegalStateException(msg)))
            }
        }
    }

    // ------------------------------------------------------------ folder ops

    fun createFolder(name: String) {
        val clean = name.trim()
        runAction("Created folder \"$clean\"") { b, t ->
            LibraryApi.createFolder(b, t, clean, folderId)
        }
    }

    fun renameFolder(folder: LibraryFolder, name: String) {
        val clean = name.trim()
        runAction("Renamed folder") { b, t ->
            LibraryApi.updateFolder(b, t, folder.id, name = clean)
        }
    }

    fun moveFolder(folder: LibraryFolder, parentId: String?) {
        runAction("Moved folder") { b, t ->
            LibraryApi.updateFolder(b, t, folder.id, parentId = parentId, changeParent = true)
        }
    }

    fun deleteFolder(folder: LibraryFolder) {
        runAction("Moved folder to trash") { b, t ->
            LibraryApi.deleteFolder(b, t, folder.id)
        }
    }

    // -------------------------------------------------------------- file ops

    fun renameFile(file: LibraryFile, name: String) {
        val clean = name.trim()
        runAction("Renamed file") { b, t ->
            LibraryApi.updateFile(b, t, file.id, name = clean)
        }
    }

    fun toggleFavorite(file: LibraryFile) {
        val target = !file.favorite
        runAction(if (target) "Added to favorites" else "Removed from favorites") { b, t ->
            LibraryApi.updateFile(b, t, file.id, favorite = target)
        }
    }

    fun moveFile(file: LibraryFile, folderId: String?) {
        runAction("Moved file") { b, t ->
            LibraryApi.updateFile(b, t, file.id, folderId = folderId, changeFolder = true)
        }
    }

    fun deleteFile(file: LibraryFile) {
        runAction("Moved file to trash") { b, t ->
            LibraryApi.deleteFile(b, t, file.id)
        }
    }

    // ------------------------------------------------------------- trash ops

    fun restoreTrash(item: LibraryTrashItem) {
        runAction("Restored \"${item.name}\"") { b, t ->
            LibraryApi.trashRestore(b, t, item.id)
        }
    }

    fun purgeTrash(item: LibraryTrashItem) {
        runAction("Permanently deleted") { b, t ->
            LibraryApi.trashDelete(b, t, item.id)
        }
    }

    fun emptyTrash() {
        runAction("Trash emptied") { b, t ->
            LibraryApi.trashEmpty(b, t)
        }
    }

    // --------------------------------------------------------------- uploads

    fun enqueueUploads(picked: List<File>) {
        if (picked.isEmpty()) return
        val errors = mutableListOf<String>()
        var queued = 0
        picked.forEach { f ->
            val err = uploads.enqueue(f, folderId)
            if (err != null) errors.add(err) else queued++
        }
        if (queued > 0) {
            notice = "Added $queued file(s) to the upload queue"
            error = null
        }
        if (errors.isNotEmpty()) error = errors.joinToString("\n")
    }

    fun enqueueReplace(file: LibraryFile, picked: File) {
        val err = uploads.enqueue(picked, folderId = null, replaceTarget = file)
        if (err != null) {
            error = err
        } else {
            notice = "Added replacement upload: ${picked.name}"
            error = null
        }
    }

    // --------------------------------------------------------------- content

    /** Records "opened" for preview/download; failures never block the operation. */
    suspend fun recordOpenQuietly(fileId: String) {
        val b = base()
        val t = token()
        if (b.isBlank() || t.isBlank()) return
        withContext(Dispatchers.IO) {
            runCatching { LibraryApi.openFile(b, t, fileId, streamHttp) }
        }
    }

    private suspend fun streamContentToFile(
        base: String,
        token: String,
        fileId: String,
        download: Boolean,
        dest: File,
        maxBytes: Long? = null,
        tooLargeMessage: String? = null,
        onProgress: (Long, Long) -> Unit,
    ) {
        dest.parentFile?.mkdirs()
        val response = LibraryApi.content(base, token, fileId, download = download, httpClient = streamHttp)
        val total = response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: -1L
        if (maxBytes != null && total > maxBytes) throw previewTooLarge(maxBytes, tooLargeMessage)
        val channel = response.bodyAsChannel()
        var written = 0L
        BufferedOutputStream(FileOutputStream(dest)).use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = channel.readAvailable(buf, 0, buf.size)
                if (n == -1) break
                if (n > 0) {
                    if (maxBytes != null && written + n > maxBytes) throw previewTooLarge(maxBytes, tooLargeMessage)
                    out.write(buf, 0, n)
                    written += n
                    onProgress(written, total)
                }
            }
        }
    }

    private fun previewTooLarge(maxBytes: Long, tooLargeMessage: String?): CloudPreviewTooLargeException =
        CloudPreviewTooLargeException(
            tooLargeMessage ?: "File is too large to preview online (over ${maxBytes / (1024 * 1024)} MB). Please download it instead.",
        )

    /** Streams file content to [dest] (never buffers the whole file in memory). */
    suspend fun downloadToFile(
        fileId: String,
        dest: File,
        download: Boolean = true,
        maxBytes: Long? = null,
        tooLargeMessage: String? = null,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ) {
        withContext(Dispatchers.IO) {
            try {
                withApi { b, t -> streamContentToFile(b, t, fileId, download, dest, maxBytes, tooLargeMessage, onProgress) }
            } catch (e: Throwable) {
                runCatching { if (dest.exists()) dest.delete() }
                throw e
            }
        }
    }

    fun startDownload(file: LibraryFile, dest: File) {
        notice = null
        error = null
        activeDownload = CloudDownloadState(file.name, if (file.size > 0) 0f else null, 0L, file.size)
        scope.launch {
            try {
                recordOpenQuietly(file.id)
                var lastTick = 0L
                downloadToFile(file.id, dest, download = true) { done, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastTick >= 80 || (total > 0 && done >= total)) {
                        lastTick = now
                        val fraction = if (total > 0) (done.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else null
                        scope.launch {
                            activeDownload = CloudDownloadState(file.name, fraction, done, total)
                        }
                    }
                }
                activeDownload = null
                notice = "Saved to ${dest.absolutePath}"
                reloadKey += 1
            } catch (e: CancellationException) {
                activeDownload = null
                throw e
            } catch (e: Throwable) {
                activeDownload = null
                error = handleApiError(e)
            }
        }
    }

    /** Fetches preview bytes into memory with a hard cap so huge files cannot exhaust the heap. */
    suspend fun fetchPreviewBytes(
        fileId: String,
        maxBytes: Long = com.opennote.canvas.core.LibraryLimits.MAX_PREVIEW_BYTES,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): ByteArray = fetchPreviewBytesBounded(fileId, maxBytes, truncate = false, onProgress = onProgress)

    /**
     * Streams preview bytes up to [maxBytes]. Strict mode throws [CloudPreviewTooLargeException]
     * when the file exceeds the cap; with [truncate] the first [maxBytes] bytes are returned.
     */
    private suspend fun fetchPreviewBytesBounded(
        fileId: String,
        maxBytes: Long,
        truncate: Boolean,
        onProgress: (Long, Long) -> Unit,
    ): ByteArray = withContext(Dispatchers.IO) {
        withApi { b, t ->
            val response = LibraryApi.content(b, t, fileId, download = false, httpClient = streamHttp)
            val total = response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: -1L
            if (!truncate && total > maxBytes) throw previewTooLarge(maxBytes, null)
            val channel = response.bodyAsChannel()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var written = 0L
            while (true) {
                val n = channel.readAvailable(buf, 0, buf.size)
                if (n == -1) break
                if (n > 0) {
                    val remaining = maxBytes - written
                    if (n > remaining) {
                        if (!truncate) throw previewTooLarge(maxBytes, null)
                        if (remaining > 0L) {
                            out.write(buf, 0, remaining.toInt())
                            written += remaining
                            onProgress(written, total)
                        }
                        break
                    }
                    out.write(buf, 0, n)
                    written += n
                    onProgress(written, total)
                }
            }
            out.toByteArray()
        }
    }

    /**
     * Returns a persistent cached copy of a Cloud Library preview file, downloading it on miss.
     * Cache freshness follows [com.opennote.canvas.core.LibraryCachePolicy.isFresh] using the
     * server's `LibraryFile.updatedAt` (plus sha256/size guards, kind and pipeline version).
     * A hit returns immediately without touching the network or deleting the cached file.
     */
    suspend fun cachedPreviewFile(
        file: LibraryFile,
        kind: String,
        pipeline: String,
        ext: String,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        maxBytes: Long? = null,
        tooLargeMessage: String? = null,
    ): File = withContext(Dispatchers.IO) {
        if (maxBytes != null && file.size > maxBytes) throw previewTooLarge(maxBytes, tooLargeMessage)
        previewCache.getOrPutFile(file, kind, pipeline, ext) { part ->
            recordOpenQuietly(file.id)
            downloadToFile(
                fileId = file.id,
                dest = part,
                download = false,
                maxBytes = maxBytes,
                tooLargeMessage = tooLargeMessage,
                onProgress = onProgress,
            )
        }
    }

    /**
     * Returns cached preview bytes (Word/PPTX/TXT/Markdown). Hits read the cached data file without
     * any network call; misses fetch via the streaming preview endpoint (recording `/open`) and
     * store the bytes atomically. [maxBytes] and truncation semantics match [fetchPreviewBytes].
     */
    suspend fun cachedPreviewBytes(
        file: LibraryFile,
        kind: String,
        maxBytes: Int,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): ByteArray = cachedPreviewBytesBounded(
        file = file,
        kind = kind,
        maxBytes = maxBytes,
        pipeline = previewPipelineFor(kind),
        ext = previewExtFor(kind),
        truncate = false,
        onProgress = onProgress,
    )

    /** Extended variant of [cachedPreviewBytes] with explicit pipeline/ext and optional truncation. */
    suspend fun cachedPreviewBytes(
        file: LibraryFile,
        kind: String,
        maxBytes: Int,
        pipeline: String,
        ext: String,
        truncate: Boolean = false,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): ByteArray = cachedPreviewBytesBounded(file, kind, maxBytes, pipeline, ext, truncate, onProgress)

    private suspend fun cachedPreviewBytesBounded(
        file: LibraryFile,
        kind: String,
        maxBytes: Int,
        pipeline: String,
        ext: String,
        truncate: Boolean,
        onProgress: (Long, Long) -> Unit,
    ): ByteArray = withContext(Dispatchers.IO) {
        val hit = previewCache.lookup(file, kind, pipeline, ext)
        if (hit != null) {
            val cached = runCatching { hit.readBytes() }.getOrNull()
            if (cached != null && cached.isNotEmpty()) return@withContext cached
            previewCache.invalidate(file.id)
        }
        recordOpenQuietly(file.id)
        val bytes = fetchPreviewBytesBounded(file.id, maxBytes.toLong(), truncate, onProgress)
        if (bytes.isNotEmpty()) {
            runCatching { previewCache.storeBytes(file, kind, pipeline, ext, bytes) }
        }
        bytes
    }

    /** Downloads preview content (e.g. PDF) to a temp file; returns when fully written. */
    suspend fun downloadPreviewTemp(
        fileId: String,
        dest: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ) {
        recordOpenQuietly(fileId)
        downloadToFile(fileId, dest, download = false, onProgress = onProgress)
    }

    /** Global search entry used by the unified search dialog; 401 handling is shared with [withApi]. */
    suspend fun searchLibrary(query: String, limit: Int = LIBRARY_SEARCH_LIMIT): LibrarySearchResult =
        readerApi { b, t -> LibraryApi.search(b, t, query.trim(), limit) }

    // ----------------------------------------------------------- markdown editor

    /** Adds the current folder path (from the breadcrumb) when the server omitted it. */
    fun withCurrentFolderPath(file: LibraryFile): LibraryFile {
        if (!file.folderPath.isNullOrBlank() || breadcrumb.isEmpty()) return file
        val path = breadcrumb.joinToString("/") { it.name }.trim('/')
        return if (path.isBlank()) file else file.copy(folderPath = "/$path")
    }

    /**
     * Replaces the content of an existing Markdown file using the replace upload API
     * (`uploadInitReplace` with the current rev -> single/multi chunk -> `uploadComplete`).
     * Never sends a name, so the file name/ext/folder are preserved. A stale rev surfaces as
     * an [ApiException] with 409 (callers keep the draft and offer reload).
     */
    suspend fun replaceMarkdownContent(file: LibraryFile, text: String): LibraryFile {
        val bytes = encodeMarkdownText(text)
        if (bytes.isEmpty()) throw IllegalArgumentException(MD_EDIT_EMPTY_MESSAGE)
        if (bytes.size.toLong() > MAX_MD_EDIT_BYTES) throw IllegalArgumentException(MD_EDIT_TOO_LARGE_MESSAGE)
        val sha = sha256Hex(bytes)
        return withContext(Dispatchers.IO) {
            withApi { b, t ->
                val init = LibraryApi.uploadInitReplace(
                    baseUrl = b,
                    token = t,
                    fileId = file.id,
                    totalSize = bytes.size.toLong(),
                    rev = file.rev,
                    sha256 = sha,
                    httpClient = streamHttp,
                )
                val existing = init.file
                if (init.exists && existing != null) {
                    existing
                } else {
                    val uploadId = init.uploadId ?: throw IllegalStateException("Server returned no uploadId")
                    val chunkSize = if (init.chunkSize > 0) init.chunkSize else LibraryLimits.CHUNK_SIZE
                    val totalChunks = if (init.totalChunks > 0) {
                        init.totalChunks
                    } else {
                        ((bytes.size + chunkSize - 1) / chunkSize).coerceAtLeast(1)
                    }
                    for (seq in 0 until totalChunks) {
                        val off = seq.toLong() * chunkSize
                        if (off >= bytes.size) break
                        val len = minOf(chunkSize.toLong(), bytes.size - off).toInt()
                        val part = if (seq == 0 && len == bytes.size) bytes else bytes.copyOfRange(off.toInt(), off.toInt() + len)
                        LibraryApi.uploadChunk(b, t, uploadId, seq, part, crc32Hex(part), httpClient = streamHttp)
                    }
                    LibraryApi.uploadComplete(b, t, uploadId, httpClient = streamHttp)
                }
            }
        }
    }

    /**
     * Creates a new Markdown file in the current folder from [rawName] with the default template.
     * Returns the file returned by the server (deduplicated name) and bumps [reloadKey].
     */
    suspend fun createMarkdownFile(rawName: String): LibraryFile {
        val parsed = normalizeMarkdownFileName(rawName)
        parsed.error?.let { throw IllegalArgumentException(it) }
        val name = parsed.normalizedName ?: throw IllegalArgumentException("Name cannot be empty")
        val bytes = encodeMarkdownText(markdownTemplate(name))
        val sha = sha256Hex(bytes)
        val folder = folderId
        val created = withContext(Dispatchers.IO) {
            withApi { b, t ->
                val init = LibraryApi.uploadInitCreate(
                    baseUrl = b,
                    token = t,
                    folderId = folder,
                    name = name,
                    totalSize = bytes.size.toLong(),
                    sha256 = sha,
                    httpClient = streamHttp,
                )
                val existing = init.file
                if (init.exists && existing != null) {
                    existing
                } else {
                    val uploadId = init.uploadId ?: throw IllegalStateException("Server returned no uploadId")
                    val chunkSize = if (init.chunkSize > 0) init.chunkSize else LibraryLimits.CHUNK_SIZE
                    val totalChunks = if (init.totalChunks > 0) {
                        init.totalChunks
                    } else {
                        ((bytes.size + chunkSize - 1) / chunkSize).coerceAtLeast(1)
                    }
                    for (seq in 0 until totalChunks) {
                        val off = seq.toLong() * chunkSize
                        if (off >= bytes.size) break
                        val len = minOf(chunkSize.toLong(), bytes.size - off).toInt()
                        val part = if (seq == 0 && len == bytes.size) bytes else bytes.copyOfRange(off.toInt(), off.toInt() + len)
                        LibraryApi.uploadChunk(b, t, uploadId, seq, part, crc32Hex(part), httpClient = streamHttp)
                    }
                    LibraryApi.uploadComplete(b, t, uploadId, httpClient = streamHttp)
                }
            }
        }
        val enriched = withCurrentFolderPath(created)
        notice = "Created \"${enriched.name}\""
        error = null
        reloadKey += 1
        return enriched
    }

    /** UI helper: validates/creates a Markdown file in the current folder and opens it on success. */
    fun createMarkdownAndOpen(rawName: String, onCreated: (LibraryFile) -> Unit) {
        scope.launch {
            try {
                val created = createMarkdownFile(rawName)
                onCreated(created)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                error = e.message ?: "Invalid file name"
            } catch (e: Throwable) {
                error = handleApiError(e)
            }
        }
    }

    private fun syncMarkdownFileCaches(file: LibraryFile): LibraryFile {
        val listEntry = files.firstOrNull { it.id == file.id }
            ?: searchResult?.files?.firstOrNull { it.id == file.id }
        val histEntry = app.activityStore.findReading(file.id)
        val folderPath = file.folderPath ?: listEntry?.folderPath ?: histEntry?.folderPath
        val effective = if (file.folderPath == null && folderPath != null) file.copy(folderPath = folderPath) else file
        files = files.map {
            if (it.id == effective.id) effective.copy(folderPath = it.folderPath ?: effective.folderPath) else it
        }
        searchResult = searchResult?.let { res ->
            res.copy(
                files = res.files.map {
                    if (it.id == effective.id) effective.copy(folderPath = it.folderPath ?: effective.folderPath) else it
                },
            )
        }
        app.activityStore.recordReadingOpen(effective, pageIndex = 0, pageCount = 0)
        return effective
    }

    /** Called after a successful editor save: refreshes list/search entry, reading history and notice. */
    fun onMarkdownSaved(file: LibraryFile) {
        val effective = syncMarkdownFileCaches(file)
        notice = "Saved \"${effective.name}\""
        error = null
        reloadKey += 1
    }

    /** Called after reloading the latest server version of a conflicted Markdown file. */
    fun onMarkdownReloaded(file: LibraryFile) {
        syncMarkdownFileCaches(file)
        reloadKey += 1
    }

    /** Requests that the Cloud Library view open [file] using its normal preview/download flow. */
    fun requestOpenFile(file: LibraryFile) {
        exitSearch()
        pendingOpenFile = file
    }

    fun consumePendingOpenFile(): LibraryFile? {
        val f = pendingOpenFile
        pendingOpenFile = null
        return f
    }

    /**
     * Downloads a Cloud Library PDF (read-only, token via [withApi]) and imports it as a new local
     * Canvas notebook with one background-image page per PDF page. Calls [onOpenPage] on success.
     */
    fun openPdfAsCanvasNote(file: LibraryFile, onOpenPage: (canvasId: String, pageId: String) -> Unit) {
        if (!isPdfLibraryFile(file)) return
        if (pdfImport != null) return
        pdfImport = PdfImportUiState(file.id, file.name, "Downloading PDF…")
        lastPdfImport = null
        notice = null
        error = null
        scope.launch {
            val dir = app.paths.tmpDir.apply { mkdirs() }
            val tmp = runCatching { File.createTempFile("onc-library-pdf-import-", ".pdf", dir) }.getOrNull()
            if (tmp == null) {
                pdfImport = null
                error = "Could not create temporary file for PDF import"
                return@launch
            }
            try {
                var lastTick = 0L
                downloadToFile(file.id, tmp, download = false) { done, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastTick >= 80 || (total > 0 && done >= total)) {
                        lastTick = now
                        val fraction = if (total > 0) (done.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else null
                        val label = if (total > 0) "Downloading PDF… ${done * 100 / total}%" else "Downloading PDF… ${formatCloudSize(done)}"
                        scope.launch {
                            pdfImport = pdfImport?.takeIf { it.fileId == file.id }?.copy(stage = label, fraction = fraction)
                        }
                    }
                }
                scope.launch {
                    pdfImport = pdfImport?.takeIf { it.fileId == file.id }?.copy(stage = "Reading PDF…")
                }
                val bytes = withContext(Dispatchers.IO) { tmp.readBytes() }
                val result = app.importPdfAsNotebook(bytes, file.name) { progress ->
                    val fraction = if (progress.total > 0) progress.done.toFloat() / progress.total.toFloat() else null
                    scope.launch {
                        val cur = pdfImport?.takeIf { it.fileId == file.id } ?: return@launch
                        pdfImport = cur.copy(
                            stage = "${progress.stage} ${progress.done}/${progress.total}",
                            fraction = fraction,
                            page = progress.done,
                            totalPages = progress.total,
                        )
                    }
                }
                pdfImport = null
                lastPdfImport = result
                if (result.ok) {
                    notice = result.message
                    val nbId = result.notebookId
                    val pageId = result.firstPageId
                    if (nbId != null && pageId != null) onOpenPage(nbId, pageId)
                } else {
                    error = result.error ?: "PDF import failed"
                }
            } catch (e: CancellationException) {
                pdfImport = null
                throw e
            } catch (e: Throwable) {
                pdfImport = null
                error = handleApiError(e)
            } finally {
                runCatching { if (tmp.exists()) tmp.delete() }
            }
        }
    }

    /** Download invoked from the preview reader; records /open first (best effort). */
    suspend fun downloadForPreview(
        file: LibraryFile,
        dest: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ) {
        recordOpenQuietly(file.id)
        downloadToFile(file.id, dest, download = true, onProgress = onProgress)
        scope.launch { reloadKey += 1 }
    }

    fun close() {
        uploads.cancelAll()
        scope.cancel()
        runCatching { streamHttp.close() }
    }
}

package data

import AppController
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.CanvasJson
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
import io.ktor.client.plugins.timeout
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import ui.isSafeImageTarget
import ui.resolveAllowedAttachmentUrl
import ui.validateImageUploadFile
import ui.validateImageUploadSpec

const val CLOUD_AUTH_EXPIRED_MESSAGE =
    "Cloud Library session expired or device was revoked (401). Please pair this device again. Your local Canvas notes are kept."

internal const val MARKDOWN_IMAGE_MAX_BYTES = 20L * 1024 * 1024

private val markdownImageMimeRe = Regex("""^image/[a-z0-9.+\-]+$""", RegexOption.IGNORE_CASE)

/**
 * Normalizes a Markdown image target against the Markdown file's folder path (Cloud Library namespace).
 * Relative targets resolve from `baseFolderPath`, absolute paths start at `/`; `.`/`..` segments are
 * collapsed and `..` never escapes the root. Returns null for empty/control-char paths or directory targets.
 */
internal fun normalizeLibraryImagePath(baseFolderPath: String?, src: String): String? {
    val raw = src.trim()
    if (raw.isEmpty() || raw.any { it.code < 32 || it.code == 127 }) return null
    val normalized = raw.replace('\\', '/')
    val segments = ArrayList<String>()
    if (!raw.startsWith("/")) {
        baseFolderPath?.replace('\\', '/')?.split('/')?.forEach { part ->
            when (part) {
                "", ".", ".." -> Unit
                else -> segments.add(part)
            }
        }
    }
    for (part in normalized.split('/')) {
        when (part) {
            "", "." -> Unit
            ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.size - 1)
            else -> segments.add(part)
        }
    }
    if (segments.isEmpty()) return null
    return "/" + segments.joinToString("/")
}

/**
 * Decodes a `data:image/<subtype>;base64,...` URI with a hard decoded-size cap. Returns null for non-image
 * MIME types, missing base64 marker, invalid base64 or payloads over [maxBytes].
 */
internal fun decodeDataImageBytes(uri: String, maxBytes: Long = MARKDOWN_IMAGE_MAX_BYTES): ByteArray? {
    if (maxBytes <= 0 || !uri.startsWith("data:", ignoreCase = true)) return null
    val comma = uri.indexOf(',')
    if (comma < 0) return null
    val parts = uri.substring(5, comma).split(';')
    val mime = parts.firstOrNull()?.trim().orEmpty()
    if (!markdownImageMimeRe.matches(mime)) return null
    val lowerMime = mime.lowercase()
    if (lowerMime.contains("svg") || lowerMime.contains("xml")) return null
    if (parts.drop(1).none { it.trim().equals("base64", ignoreCase = true) }) return null
    val payload = uri.substring(comma + 1).filterNot { it.isWhitespace() }
    if (payload.isEmpty()) return null
    if (payload.length.toLong() > maxBytes * 4L / 3L + 16L) return null
    val bytes = try {
        Base64.getDecoder().decode(payload)
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (bytes.isEmpty() || bytes.size.toLong() > maxBytes) return null
    return bytes
}

internal fun decodeMarkdownImageBytes(bytes: ByteArray): ImageBitmap? {
    if (bytes.isEmpty() || bytes.size.toLong() > MARKDOWN_IMAGE_MAX_BYTES) return null
    return try {
        org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
    } catch (_: Throwable) {
        null
    }
}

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

data class UploadedMarkdownImage(
    val attachId: String,
    val url: String,
    val width: Int,
    val height: Int,
    val md5: String,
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
        prepareUpload = { file, ctx -> prepareCloudUpload(file, ctx) },
        deleteAttachment = { attachId -> deleteAttachment(attachId) },
        onTaskNotice = { message -> scope.launch { notice = message } },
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

    /**
     * Pre-upload hook for CloudUploadManager: Markdown files have their local relative image
     * references uploaded as attachment images and rewritten to attachment URLs in a temp copy;
     * other file types pass through unchanged. Images are uploaded with noteId = the replaced
     * file's id (or "" for new files). On any attachment upload failure/cancel/skip reason the
     * helper rolls back attachments it created and throws a readable error.
     */
    private suspend fun prepareCloudUpload(file: File, ctx: CloudUploadPrepareContext): PreparedUpload {
        if (!isMarkdownUploadName(file.name)) return PreparedUpload(file = file)
        ctx.onProgress("Preparing images…")
        val noteId = ctx.task.replaceFileId ?: ""
        val prepared = prepareMarkdownUpload(
            sourceFile = file,
            upload = { imageFile -> uploadAttachmentImage(noteId, imageFile) },
            deleteUploaded = { attachId -> deleteAttachment(attachId).let {} },
            isCanceled = ctx.isCanceled,
            onProgress = { done, total ->
                ctx.onProgress(if (total > 0) "Preparing images… $done/$total" else "Preparing images…")
            },
        )
        val dir = File(app.paths.tmpDir, "md-upload-${UUID.randomUUID()}").apply { mkdirs() }
        val outFile = File(dir, file.name)
        try {
            if (ctx.isCanceled()) throw CloudUploadPreparationCanceled()
            outFile.writeBytes(prepared.bytes)
        } catch (e: Throwable) {
            runCatching { dir.deleteRecursively() }
            withContext(NonCancellable) {
                for (a in prepared.uploaded) {
                    runCatching { deleteAttachment(a.attachId) }
                }
            }
            throw e
        }
        return PreparedUpload(
            file = outFile,
            temporaryDir = dir,
            uploadedAttachmentIds = prepared.uploaded.map { it.attachId },
            attachedImages = prepared.uploaded.size,
            skippedImages = prepared.skipped.map { "${it.dest}: ${it.reason}" },
        )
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

    // -------------------------------------------------------- markdown images

    private fun libraryFolderPaths(folders: List<LibraryFolder>): Map<String, String> {
        val byId = folders.associateBy { it.id }
        val memo = HashMap<String, String>()
        fun pathOf(id: String, depth: Int): String? {
            memo[id]?.let { return it }
            if (depth > 128) return null
            val folder = byId[id] ?: return null
            val name = folder.name.ifBlank { folder.id }
            val parentId = folder.parentId
            val path = if (parentId.isNullOrBlank()) "/$name" else {
                val parent = pathOf(parentId, depth + 1) ?: return null
                "$parent/$name"
            }
            memo[id] = path
            return path
        }
        for (folder in folders) pathOf(folder.id, 0)
        return memo
    }

    /**
     * Resolves a Markdown image target for [file] using `data:image/<subtype>;base64`, a server
     * attachment download URL (same-origin absolute or root-relative
     * `/api/attachments/<id>/download`), or a Cloud Library path (relative to `file.folderPath` or
     * absolute). Other remote http(s)/file URLs are never fetched; failures return null.
     */
    suspend fun resolveMarkdownImage(file: LibraryFile, src: String): ImageBitmap? {
        val trimmed = src.trim()
        if (!isSafeImageTarget(trimmed)) return null
        if (trimmed.startsWith("data:", ignoreCase = true)) {
            val bytes = decodeDataImageBytes(trimmed) ?: return null
            return decodeMarkdownImageBytes(bytes)
        }
        val isHttp = trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)
        val looksLikeAttachmentPath = trimmed.startsWith("/api/attachments/", ignoreCase = false)
        if (isHttp || looksLikeAttachmentPath) {
            val attachmentUrl = resolveAllowedAttachmentUrl(base(), trimmed) ?: return null
            val bytes = fetchAttachmentImageBytes(attachmentUrl) ?: return null
            return decodeMarkdownImageBytes(bytes)
        }
        return try {
            val folders = readerApi { b, t -> LibraryApi.folders(b, t) }
            val folderPaths = libraryFolderPaths(folders)
            val basePath = file.folderPath?.takeIf { it.isNotBlank() }
                ?: file.folderId?.let { folderPaths[it] }
            val target = normalizeLibraryImagePath(basePath, trimmed) ?: return null
            val slash = target.lastIndexOf('/')
            val parentPath = target.substring(0, slash)
            val fileName = target.substring(slash + 1)
            if (fileName.isEmpty()) return null
            val targetFolderId = if (parentPath.isEmpty()) null else {
                folderPaths.entries.firstOrNull { it.value == parentPath }?.key ?: return null
            }
            val files = readerApi { b, t -> LibraryApi.list(b, t, targetFolderId) }.files
            val match = files.firstOrNull { it.name == fileName && it.deletedAt == null } ?: return null
            if (match.size > MARKDOWN_IMAGE_MAX_BYTES) return null
            val bytes = fetchPreviewBytes(fileId = match.id, maxBytes = MARKDOWN_IMAGE_MAX_BYTES)
            decodeMarkdownImageBytes(bytes)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Downloads an allowed attachment image URL with bearer auth. Enforces the 20 MB cap while
     * streaming, treats a non-`ready` `X-Attachment-State` (pending/missing placeholders) as not
     * found, and triggers the shared unauthorized flow on 401. Returns null on any failure.
     */
    private suspend fun fetchAttachmentImageBytes(url: String): ByteArray? {
        val t = token()
        val response = try {
            streamHttp.get(url) {
                if (t.isNotBlank()) header(HttpHeaders.Authorization, "Bearer $t")
                timeout {
                    connectTimeoutMillis = 10_000
                    socketTimeoutMillis = 10_000
                    requestTimeoutMillis = 20_000
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return null
        }
        val status = response.status.value
        if (status == 401) {
            triggerUnauthorized()
            return null
        }
        if (status !in 200..299) return null
        val attachState = response.headers["X-Attachment-State"]?.trim()
        if (!attachState.isNullOrEmpty() && !attachState.equals("ready", ignoreCase = true)) return null
        val declared = response.headers[HttpHeaders.ContentLength]?.trim()?.toLongOrNull()
        if (declared != null && declared > MARKDOWN_IMAGE_MAX_BYTES) return null
        return try {
            val channel = response.bodyAsChannel()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(32 * 1024)
            var written = 0L
            while (true) {
                val n = channel.readAvailable(buf, 0, buf.size)
                if (n == -1) break
                if (n > 0) {
                    written += n
                    if (written > MARKDOWN_IMAGE_MAX_BYTES) {
                        runCatching { channel.cancel(CancellationException("Attachment image exceeds size limit")) }
                        return null
                    }
                    out.write(buf, 0, n)
                }
            }
            if (out.size() == 0) null else out.toByteArray()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    // ------------------------------------------------------ attachment image upload

    private fun md5Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append((b.toInt() and 0xff).toString(16).padStart(2, '0'))
        return sb.toString()
    }

    private fun md5Base64(bytes: ByteArray): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("MD5").digest(bytes))

    /** Parses the `{code,msg,data}` attachment envelope; 401/10401 maps to [ApiCode.UNAUTHORIZED]. */
    private suspend fun readAttachmentEnvelope(response: HttpResponse): JsonObject {
        val status = response.status.value
        val text = response.bodyAsText()
        val root = runCatching { CanvasJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
        val code = (root?.get("code") as? JsonPrimitive)?.intOrNull
            ?: if (status in 200..299) 0 else status
        val msg = (root?.get("msg") as? JsonPrimitive)?.contentOrNull ?: ""
        if (status == 401 || code == ApiCode.UNAUTHORIZED) {
            throw ApiException(ApiCode.UNAUTHORIZED, msg.ifBlank { "Unauthorized" }, status)
        }
        if (status !in 200..299 || code != 0) {
            throw ApiException(
                code = if (code == 0) status else code,
                message = msg.ifBlank { "HTTP $status" },
                httpStatus = status,
            )
        }
        return (root?.get("data") as? JsonObject) ?: JsonObject(emptyMap())
    }

    private suspend fun deleteAttachmentRequest(base: String, token: String, attachId: String): Boolean =
        try {
            val response = streamHttp.delete("$base/api/attachments/$attachId") {
                header(HttpHeaders.Authorization, "Bearer $token")
                timeout {
                    connectTimeoutMillis = 5_000
                    socketTimeoutMillis = 10_000
                    requestTimeoutMillis = 10_000
                }
            }
            val status = response.status.value
            runCatching { response.bodyAsText() }
            status in 200..299
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }

    /** Best-effort `DELETE /api/attachments/<id>` for cleaning up a registered/uploaded attachment. */
    suspend fun deleteAttachment(attachId: String): Boolean = withContext(Dispatchers.IO) {
        val id = attachId.trim()
        if (id.isEmpty()) return@withContext false
        try {
            readerApi { b, t -> deleteAttachmentRequest(b, t, id) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Validates [file] locally (extension, size <= 10 MB, magic bytes matching the extension) and
     * uploads it via the two-phase attachments API: `POST /api/attachments` -> `PUT
     * /api/attachments/<server attachId>/file`. On any failure after registration the attachment
     * is deleted best-effort. The token is never logged. Throws [IllegalArgumentException] for
     * validation errors and [ApiException] for API/auth failures.
     */
    suspend fun uploadAttachmentImage(noteId: String, file: File): UploadedMarkdownImage =
        withContext(Dispatchers.IO) {
            val quick = validateImageUploadFile(file)
            if (quick.error != null) throw IllegalArgumentException(quick.error)
            val bytes = try {
                file.readBytes()
            } catch (_: Throwable) {
                throw IllegalArgumentException("Could not read image file: ${file.name}")
            }
            val check = validateImageUploadSpec(file.name, bytes.size.toLong(), bytes.copyOf(minOf(bytes.size, 12)))
            val mime = check.mime
            if (check.error != null || mime == null) throw IllegalArgumentException(check.error ?: "Unsupported image type")
            val fileName = file.name
            readerApi { b, t -> uploadAttachmentTwoPhase(b, t, noteId, fileName, bytes, mime) }
        }

    private suspend fun uploadAttachmentTwoPhase(
        base: String,
        token: String,
        noteId: String,
        fileName: String,
        bytes: ByteArray,
        mime: String,
    ): UploadedMarkdownImage {
        val registerBody = buildJsonObject {
            put("noteId", noteId)
            put("type", 0)
            put("fileName", fileName)
        }.toString()
        val registerResp = streamHttp.post("$base/api/attachments") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(registerBody)
            timeout {
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 15_000
                requestTimeoutMillis = 30_000
            }
        }
        val registerData = readAttachmentEnvelope(registerResp)
        val attachId = (registerData["attachId"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (attachId.isEmpty()) throw IllegalStateException("Server did not return an attachment id")
        try {
            val putResp = streamHttp.put("$base/api/attachments/$attachId/file") {
                header(HttpHeaders.Authorization, "Bearer $token")
                header("Content-MD5", md5Base64(bytes))
                contentType(ContentType.parse(mime))
                setBody(bytes)
                timeout {
                    connectTimeoutMillis = 10_000
                    socketTimeoutMillis = 30_000
                    requestTimeoutMillis = 60_000
                }
            }
            val putData = readAttachmentEnvelope(putResp)
            val state = (putData["state"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (!state.equals("ready", ignoreCase = true)) {
                throw IllegalStateException("Attachment upload did not complete (state=${state.ifBlank { "unknown" }})")
            }
            val returnedUrl = (putData["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val url = returnedUrl.ifEmpty { "$base/api/attachments/$attachId/download" }
            val md5 = (putData["md5"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty().ifEmpty { md5Hex(bytes) }
            val (width, height) = imageDimensions(bytes)
            return UploadedMarkdownImage(
                attachId = attachId,
                url = url,
                width = width,
                height = height,
                md5 = md5,
            )
        } catch (e: Throwable) {
            withContext(NonCancellable) {
                runCatching { deleteAttachmentRequest(base, token, attachId) }
            }
            throw e
        }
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

package data

import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.LibraryApi
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryLimits
import com.opennote.canvas.core.crc32Hex
import com.opennote.canvas.core.libraryExtOf
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class CloudPreviewTooLargeException(message: String) : Exception(message)

/** Thrown by a preparation hook when the user canceled the task before the file upload started. */
class CloudUploadPreparationCanceled : Exception("Upload canceled")

/** Result of optional pre-processing (e.g. Markdown image attachment upload) before the file upload. */
data class PreparedUpload(
    val file: File,
    /** Unique temp directory owned by this prepared upload; deleted on success/failure/cancel. */
    val temporaryDir: File? = null,
    /** Attachments created while preparing; deleted unless the library upload succeeds. */
    val uploadedAttachmentIds: List<String> = emptyList(),
    val attachedImages: Int = 0,
    val skippedImages: List<String> = emptyList(),
)

class CloudUploadPrepareContext(
    val task: CloudUploadTask,
    val isCanceled: () -> Boolean,
    val onProgress: (String) -> Unit,
)

val CLOUD_ALLOWED_EXTS: List<String> = LibraryLimits.ALLOWED_EXTS.map { ".$it" }

/** Lowercase extension including the leading dot, or "" when there is none. */
fun cloudFileExt(name: String): String {
    val idx = name.lastIndexOf('.')
    return if (idx <= 0 || idx == name.length - 1) "" else name.substring(idx).lowercase()
}

fun isAllowedCloudFileName(name: String): Boolean = libraryExtOf(name) in LibraryLimits.ALLOWED_EXTS

fun formatCloudSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

private fun toHex(bytes: ByteArray): String {
    val hex = "0123456789abcdef"
    val sb = StringBuilder(bytes.size * 2)
    for (b in bytes) {
        val v = b.toInt() and 0xff
        sb.append(hex[v ushr 4]).append(hex[v and 0x0f])
    }
    return sb.toString()
}

fun sha256HexFile(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buf = ByteArray(256 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n > 0) digest.update(buf, 0, n)
        }
    }
    return toHex(digest.digest())
}

/** Client-side pre-check before starting an upload; returns a user-facing error or null. */
fun validateCloudUploadFile(file: File): String? {
    if (!file.exists() || !file.isFile) return "File not found: ${file.name}"
    if (!isAllowedCloudFileName(file.name)) {
        return "Unsupported file type: ${file.name} (allowed: ${CLOUD_ALLOWED_EXTS.joinToString(" ")})"
    }
    if (file.length() <= 0L) return "Cannot upload an empty file: ${file.name}"
    if (file.length() > LibraryLimits.MAX_FILE_BYTES) return "File exceeds the 500 MB limit: ${file.name}"
    return null
}

enum class CloudUploadState { QUEUED, INITIALIZING, UPLOADING, COMPLETING, DONE, INSTANT, CANCELED, ERROR }

data class CloudUploadTask(
    val id: String = UUID.randomUUID().toString(),
    val fileName: String,
    val filePath: String,
    val totalSize: Long,
    val folderId: String? = null,
    val replaceFileId: String? = null,
    val replaceRev: Int? = null,
    val state: CloudUploadState = CloudUploadState.QUEUED,
    val uploadedBytes: Long = 0L,
    val totalChunks: Int = 0,
    val chunksDone: Int = 0,
    val error: String? = null,
    val resultFileId: String? = null,
    val resultName: String? = null,
    val uploadId: String? = null,
    val statusNote: String? = null,
    val attachedImages: Int = 0,
    val skippedImages: List<String> = emptyList(),
) {
    val isReplace: Boolean get() = replaceFileId != null
    val isTerminal: Boolean
        get() = state == CloudUploadState.DONE || state == CloudUploadState.INSTANT ||
            state == CloudUploadState.CANCELED || state == CloudUploadState.ERROR
    val progress: Float
        get() = when (state) {
            CloudUploadState.DONE, CloudUploadState.INSTANT -> 1f
            else -> if (totalSize > 0) (uploadedBytes.toDouble() / totalSize.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
        }

    val statusLabel: String
        get() = when (state) {
            CloudUploadState.QUEUED -> "Queued"
            CloudUploadState.INITIALIZING -> statusNote ?: "Preparing"
            CloudUploadState.UPLOADING -> if (totalChunks > 0) "Uploading $chunksDone/$totalChunks" else "Uploading"
            CloudUploadState.COMPLETING -> "Finalizing"
            CloudUploadState.DONE -> summaryText()?.let { "Completed · $it" } ?: "Completed"
            CloudUploadState.INSTANT -> summaryText()?.let { "Instant upload · $it" } ?: "Instant upload"
            CloudUploadState.CANCELED -> "Canceled"
            CloudUploadState.ERROR -> "Failed"
        }

    private fun summaryText(): String? {
        val parts = ArrayList<String>(2)
        if (attachedImages > 0) {
            parts.add("$attachedImages image${if (attachedImages == 1) "" else "s"} attached")
        }
        if (skippedImages.isNotEmpty()) {
            parts.add("${skippedImages.size} image${if (skippedImages.size == 1) "" else "s"} skipped")
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }
}

/**
 * Sequential multi-file chunked uploader backed by core [LibraryApi].
 * Each upload does: sha256 -> init (create/replace or resume by uploadId) -> PUT missing chunks -> complete.
 * Cancellation stops further chunks; retry resumes via haveBlocks.
 */
class CloudUploadManager(
    private val scope: CoroutineScope,
    private val baseUrl: () -> String,
    private val token: () -> String,
    private val http: HttpClient,
    private val onFinished: () -> Unit = {},
    private val onUnauthorized: () -> Unit = {},
    private val prepareUpload: (suspend (File, CloudUploadPrepareContext) -> PreparedUpload)? = null,
    private val deleteAttachment: suspend (String) -> Unit = {},
    private val onTaskNotice: (String) -> Unit = {},
) {
    private val _tasks = MutableStateFlow<List<CloudUploadTask>>(emptyList())
    val tasks: StateFlow<List<CloudUploadTask>> = _tasks.asStateFlow()

    private val canceled = ConcurrentHashMap<String, Boolean>()
    private val workerLock = Any()
    private var workerActive = false

    /** Enqueues a file; returns a validation error message or null when queued. */
    fun enqueue(file: File, folderId: String?, replaceTarget: LibraryFile? = null): String? {
        validateCloudUploadFile(file)?.let { return it }
        if (replaceTarget != null) {
            val targetExt = libraryExtOf(replaceTarget.name).ifBlank {
                replaceTarget.ext.trimStart('.').lowercase()
            }
            if (libraryExtOf(file.name) != targetExt) {
                return "Replacement upload must use the same extension (.$targetExt)"
            }
        }
        val task = CloudUploadTask(
            fileName = file.name,
            filePath = file.absolutePath,
            totalSize = file.length(),
            folderId = folderId,
            replaceFileId = replaceTarget?.id,
            replaceRev = replaceTarget?.rev,
        )
        _tasks.update { listOf(task) + it }
        startWorker()
        return null
    }

    private fun startWorker() {
        synchronized(workerLock) {
            if (workerActive) return
            workerActive = true
        }
        scope.launch(Dispatchers.IO) {
            try {
                while (true) {
                    val next = _tasks.value.lastOrNull { it.state == CloudUploadState.QUEUED }
                    if (next == null) {
                        var done = false
                        synchronized(workerLock) {
                            if (_tasks.value.none { it.state == CloudUploadState.QUEUED }) {
                                workerActive = false
                                done = true
                            }
                        }
                        if (done) return@launch
                        continue
                    }
                    runTask(next.id)
                }
            } catch (e: CancellationException) {
                synchronized(workerLock) { workerActive = false }
                throw e
            }
        }
    }

    fun cancel(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (task.isTerminal) return
        canceled[taskId] = true
        if (task.state == CloudUploadState.QUEUED) markCanceled(taskId)
    }

    fun cancelAll() {
        _tasks.value.forEach { task ->
            if (!task.isTerminal) {
                canceled[task.id] = true
                if (task.state == CloudUploadState.QUEUED) markCanceled(task.id)
            }
        }
    }

    fun retry(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (!task.isTerminal || task.state == CloudUploadState.DONE || task.state == CloudUploadState.INSTANT) return
        canceled.remove(taskId)
        val markdown = isMarkdownUploadName(task.fileName)
        update(taskId) {
            if (markdown) {
                // Retry re-prepares Markdown images from scratch: drop the previous upload session and
                // chunk progress because rewritten attachment URLs (and thus sha256) will change.
                val originalSize = runCatching { File(it.filePath).length() }.getOrDefault(it.totalSize)
                it.copy(
                    state = CloudUploadState.QUEUED,
                    error = null,
                    statusNote = if (prepareUpload != null) "Preparing images…" else null,
                    uploadId = null,
                    uploadedBytes = 0L,
                    totalChunks = 0,
                    chunksDone = 0,
                    totalSize = originalSize,
                    attachedImages = 0,
                    skippedImages = emptyList(),
                )
            } else {
                it.copy(state = CloudUploadState.QUEUED, error = null, statusNote = null)
            }
        }
        startWorker()
    }

    fun remove(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (!task.isTerminal) return
        canceled.remove(taskId)
        _tasks.update { list -> list.filterNot { it.id == taskId } }
    }

    fun clearFinished() {
        val finished = _tasks.value.filter { it.isTerminal }.map { it.id }.toSet()
        finished.forEach { canceled.remove(it) }
        _tasks.update { list -> list.filterNot { it.id in finished } }
    }

    fun clearAll() {
        canceled.clear()
        _tasks.value = emptyList()
    }

    private fun isCanceled(taskId: String): Boolean = canceled[taskId] == true

    private fun update(taskId: String, transform: (CloudUploadTask) -> CloudUploadTask) {
        _tasks.update { list -> list.map { if (it.id == taskId) transform(it) else it } }
    }

    private fun markCanceled(taskId: String) {
        update(taskId) { it.copy(state = CloudUploadState.CANCELED, error = null, statusNote = null) }
    }

    private suspend fun freshInit(task: CloudUploadTask, sha: String) =
        if (task.replaceFileId != null) {
            LibraryApi.uploadInitReplace(
                baseUrl = baseUrl(),
                token = token(),
                fileId = task.replaceFileId,
                totalSize = task.totalSize,
                rev = task.replaceRev ?: 0,
                sha256 = sha,
                httpClient = http,
            )
        } else {
            LibraryApi.uploadInitCreate(
                baseUrl = baseUrl(),
                token = token(),
                folderId = task.folderId,
                name = task.fileName,
                totalSize = task.totalSize,
                sha256 = sha,
                httpClient = http,
            )
        }

    private suspend fun cleanupPrepared(prepared: PreparedUpload?, deleteAttachments: Boolean) {
        if (prepared == null) return
        withContext(NonCancellable) {
            runCatching { prepared.temporaryDir?.deleteRecursively() }
            if (deleteAttachments) {
                for (id in prepared.uploadedAttachmentIds) {
                    runCatching { deleteAttachment(id) }
                }
            }
        }
    }

    private fun finishedNotice(fileName: String, prepared: PreparedUpload?): String? {
        val attached = prepared?.attachedImages ?: 0
        val skipped = prepared?.skippedImages.orEmpty()
        if (attached <= 0 && skipped.isEmpty()) return null
        val parts = ArrayList<String>(2)
        if (attached > 0) parts.add("$attached image${if (attached == 1) "" else "s"} attached")
        if (skipped.isNotEmpty()) {
            val shown = skipped.take(3).joinToString("; ")
            val more = if (skipped.size > 3) "; +${skipped.size - 3} more" else ""
            parts.add("${skipped.size} image${if (skipped.size == 1) "" else "s"} skipped ($shown$more)")
        }
        return "Uploaded \"$fileName\": ${parts.joinToString(", ")}"
    }

    private suspend fun runTask(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        val sourceFile = File(task.filePath)
        var prepared: PreparedUpload? = null
        var succeeded = false
        try {
            validateCloudUploadFile(sourceFile)?.let { throw IllegalStateException(it) }
            val markdown = isMarkdownUploadName(task.fileName)
            update(taskId) {
                it.copy(
                    state = CloudUploadState.INITIALIZING,
                    error = null,
                    statusNote = if (markdown && prepareUpload != null) "Preparing images…" else null,
                    uploadedBytes = 0L,
                    totalChunks = 0,
                    chunksDone = 0,
                    attachedImages = 0,
                    skippedImages = emptyList(),
                )
            }
            val hook = prepareUpload
            val p = if (hook != null) {
                val ctx = CloudUploadPrepareContext(
                    task = _tasks.value.firstOrNull { it.id == taskId } ?: task,
                    isCanceled = { isCanceled(taskId) },
                    onProgress = { note -> update(taskId) { it.copy(statusNote = note) } },
                )
                hook(sourceFile, ctx)
            } else {
                null
            }
            prepared = p
            if (isCanceled(taskId)) throw CloudUploadPreparationCanceled()
            val uploadFile = p?.file ?: sourceFile
            validateCloudUploadFile(uploadFile)?.let { throw IllegalStateException(it) }
            val uploadSize = uploadFile.length()
            update(taskId) { it.copy(totalSize = uploadSize, statusNote = null) }
            val sha = sha256HexFile(uploadFile)
            if (isCanceled(taskId)) throw CloudUploadPreparationCanceled()
            val current = _tasks.value.firstOrNull { it.id == taskId } ?: throw IllegalStateException("Upload task disappeared")
            val init = if (current.uploadId != null) {
                runCatching {
                    LibraryApi.uploadResume(baseUrl(), token(), current.uploadId, http)
                }.getOrElse { freshInit(current, sha) }
            } else {
                freshInit(current, sha)
            }
            val initFile = init.file
            if (init.exists && initFile != null) {
                val attached = p?.attachedImages ?: 0
                val skipped = p?.skippedImages.orEmpty()
                update(taskId) {
                    it.copy(
                        state = CloudUploadState.INSTANT,
                        uploadedBytes = uploadSize,
                        resultFileId = initFile.id,
                        resultName = initFile.name,
                        statusNote = null,
                        attachedImages = attached,
                        skippedImages = skipped,
                    )
                }
                succeeded = true
                onFinished()
                finishedNotice(task.fileName, p)?.let(onTaskNotice)
                return
            }
            val uploadId = init.uploadId ?: throw IllegalStateException("Server returned no uploadId")
            val chunkSize = if (init.chunkSize > 0) init.chunkSize else LibraryLimits.CHUNK_SIZE
            val totalChunks = if (init.totalChunks > 0) {
                init.totalChunks
            } else {
                ((uploadSize + chunkSize - 1) / chunkSize).toInt().coerceAtLeast(1)
            }
            val have = init.haveBlocks.toSet()
            val alreadyBytes = have.sumOf { seq ->
                val offset = seq.toLong() * chunkSize
                minOf(chunkSize.toLong(), (uploadSize - offset).coerceAtLeast(0L))
            }
            update(taskId) {
                it.copy(
                    state = CloudUploadState.UPLOADING,
                    uploadId = uploadId,
                    totalChunks = totalChunks,
                    chunksDone = have.size,
                    uploadedBytes = alreadyBytes,
                )
            }
            RandomAccessFile(uploadFile, "r").use { raf ->
                var done = have.size
                var uploaded = alreadyBytes
                for (seq in 0 until totalChunks) {
                    if (isCanceled(taskId)) throw CloudUploadPreparationCanceled()
                    if (seq in have) continue
                    val offset = seq.toLong() * chunkSize
                    val len = minOf(chunkSize.toLong(), uploadSize - offset).toInt()
                    if (len <= 0) continue
                    val buf = ByteArray(len)
                    raf.seek(offset)
                    raf.readFully(buf)
                    LibraryApi.uploadChunk(
                        baseUrl = baseUrl(),
                        token = token(),
                        uploadId = uploadId,
                        seq = seq,
                        bytes = buf,
                        crc32 = crc32Hex(buf),
                        httpClient = http,
                    )
                    done++
                    uploaded += len
                    val d = done
                    val u = uploaded
                    update(taskId) { it.copy(chunksDone = d, uploadedBytes = minOf(u, uploadSize)) }
                }
            }
            if (isCanceled(taskId)) throw CloudUploadPreparationCanceled()
            update(taskId) { it.copy(state = CloudUploadState.COMPLETING) }
            val done = LibraryApi.uploadComplete(baseUrl(), token(), uploadId, http)
            val attached = p?.attachedImages ?: 0
            val skipped = p?.skippedImages.orEmpty()
            update(taskId) {
                it.copy(
                    state = CloudUploadState.DONE,
                    uploadedBytes = uploadSize,
                    chunksDone = totalChunks,
                    resultFileId = done.id,
                    resultName = done.name,
                    statusNote = null,
                    attachedImages = attached,
                    skippedImages = skipped,
                )
            }
            succeeded = true
            onFinished()
            finishedNotice(task.fileName, p)?.let(onTaskNotice)
        } catch (e: CloudUploadPreparationCanceled) {
            markCanceled(taskId)
        } catch (e: CancellationException) {
            markCanceled(taskId)
            throw e
        } catch (e: ApiException) {
            if (e.code == ApiCode.UNAUTHORIZED || e.httpStatus == 401) {
                update(taskId) { it.copy(state = CloudUploadState.ERROR, error = "Session expired, please pair again", statusNote = null) }
                onUnauthorized()
            } else {
                update(taskId) { it.copy(state = CloudUploadState.ERROR, error = e.message ?: "Upload failed", statusNote = null) }
            }
        } catch (e: Throwable) {
            update(taskId) { it.copy(state = CloudUploadState.ERROR, error = e.message ?: "Upload failed", statusNote = null) }
        } finally {
            cleanupPrepared(prepared, deleteAttachments = !succeeded)
        }
    }
}

internal fun isMarkdownUploadName(name: String): Boolean {
    val ext = cloudFileExt(name)
    return ext == ".md" || ext == ".markdown"
}

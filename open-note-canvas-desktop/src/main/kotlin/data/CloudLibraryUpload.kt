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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class CloudPreviewTooLargeException(message: String) : Exception(message)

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
            CloudUploadState.INITIALIZING -> "Preparing"
            CloudUploadState.UPLOADING -> if (totalChunks > 0) "Uploading $chunksDone/$totalChunks" else "Uploading"
            CloudUploadState.COMPLETING -> "Finalizing"
            CloudUploadState.DONE -> "Completed"
            CloudUploadState.INSTANT -> "Instant upload"
            CloudUploadState.CANCELED -> "Canceled"
            CloudUploadState.ERROR -> "Failed"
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
        update(taskId) { it.copy(state = CloudUploadState.QUEUED, error = null) }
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
        update(taskId) { it.copy(state = CloudUploadState.CANCELED, error = null) }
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

    private suspend fun runTask(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        val file = File(task.filePath)
        try {
            validateCloudUploadFile(file)?.let { throw IllegalStateException(it) }
            update(taskId) { it.copy(state = CloudUploadState.INITIALIZING, error = null) }
            val sha = sha256HexFile(file)
            if (isCanceled(taskId)) {
                markCanceled(taskId)
                return
            }
            val init = if (task.uploadId != null) {
                runCatching {
                    LibraryApi.uploadResume(baseUrl(), token(), task.uploadId, http)
                }.getOrElse { freshInit(task, sha) }
            } else {
                freshInit(task, sha)
            }
            val initFile = init.file
            if (init.exists && initFile != null) {
                update(taskId) {
                    it.copy(
                        state = CloudUploadState.INSTANT,
                        uploadedBytes = it.totalSize,
                        resultFileId = initFile.id,
                        resultName = initFile.name,
                    )
                }
                onFinished()
                return
            }
            val uploadId = init.uploadId ?: throw IllegalStateException("Server returned no uploadId")
            val chunkSize = if (init.chunkSize > 0) init.chunkSize else LibraryLimits.CHUNK_SIZE
            val totalChunks = if (init.totalChunks > 0) {
                init.totalChunks
            } else {
                ((task.totalSize + chunkSize - 1) / chunkSize).toInt().coerceAtLeast(1)
            }
            val have = init.haveBlocks.toSet()
            val alreadyBytes = have.sumOf { seq ->
                val offset = seq.toLong() * chunkSize
                minOf(chunkSize.toLong(), (task.totalSize - offset).coerceAtLeast(0L))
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
            RandomAccessFile(file, "r").use { raf ->
                var done = have.size
                var uploaded = alreadyBytes
                for (seq in 0 until totalChunks) {
                    if (isCanceled(taskId)) {
                        markCanceled(taskId)
                        return
                    }
                    if (seq in have) continue
                    val offset = seq.toLong() * chunkSize
                    val len = minOf(chunkSize.toLong(), task.totalSize - offset).toInt()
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
                    update(taskId) { it.copy(chunksDone = d, uploadedBytes = minOf(u, it.totalSize)) }
                }
            }
            if (isCanceled(taskId)) {
                markCanceled(taskId)
                return
            }
            update(taskId) { it.copy(state = CloudUploadState.COMPLETING) }
            val done = LibraryApi.uploadComplete(baseUrl(), token(), uploadId, http)
            update(taskId) {
                it.copy(
                    state = CloudUploadState.DONE,
                    uploadedBytes = it.totalSize,
                    chunksDone = totalChunks,
                    resultFileId = done.id,
                    resultName = done.name,
                )
            }
            onFinished()
        } catch (e: CancellationException) {
            markCanceled(taskId)
            throw e
        } catch (e: ApiException) {
            if (e.code == ApiCode.UNAUTHORIZED || e.httpStatus == 401) {
                update(taskId) { it.copy(state = CloudUploadState.ERROR, error = "Session expired, please pair again") }
                onUnauthorized()
            } else {
                update(taskId) { it.copy(state = CloudUploadState.ERROR, error = e.message ?: "Upload failed") }
            }
        } catch (e: Throwable) {
            update(taskId) { it.copy(state = CloudUploadState.ERROR, error = e.message ?: "Upload failed") }
        }
    }
}

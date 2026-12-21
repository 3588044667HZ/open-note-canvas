package com.opennote.canvas.core

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// ------------------------------------------------------------------ models

@Serializable
data class LibraryFolder(
    val id: String = "",
    val parentId: String? = null,
    val name: String = "",
    val createdAt: String = "",
    val updatedAt: String = "",
    val deletedAt: String? = null,
    val fileCount: Int? = null,
    val folderCount: Int? = null,
    val path: String? = null,
)

@Serializable
data class LibraryFile(
    val id: String = "",
    val folderId: String? = null,
    val name: String = "",
    val ext: String = "",
    val mime: String = "",
    val size: Long = 0L,
    val sha256: String = "",
    val fileRef: String = "",
    val originalName: String = "",
    val pageCount: Int = 0,
    val textStatus: String = "",
    val favorite: Boolean = false,
    val openedAt: String? = null,
    val rev: Int = 1,
    val previewKind: String = "download",
    val createdAt: String = "",
    val updatedAt: String = "",
    val deletedAt: String? = null,
    val folderPath: String? = null,
    val excerpt: String? = null,
)

@Serializable
data class LibraryBreadcrumb(val id: String? = null, val name: String = "")

@Serializable
data class LibraryListResult(
    val folder: LibraryFolder? = null,
    val breadcrumb: List<LibraryBreadcrumb> = emptyList(),
    val folders: List<LibraryFolder> = emptyList(),
    val files: List<LibraryFile> = emptyList(),
)

@Serializable
data class LibraryFoldersResult(val folders: List<LibraryFolder> = emptyList())

@Serializable
data class LibraryFilesResult(val files: List<LibraryFile> = emptyList())

@Serializable
data class LibrarySearchResult(
    val query: String = "",
    val files: List<LibraryFile> = emptyList(),
    val folders: List<LibraryFolder> = emptyList(),
)

@Serializable
data class LibraryTrashItem(
    val id: String = "",
    val type: String = "file",
    val name: String = "",
    val deletedAt: String? = null,
    val remainDays: Int? = null,
    val size: Long = 0L,
    val itemCount: Int = 0,
    val fileCount: Int = 0,
    val folderCount: Int = 0,
)

@Serializable
data class LibraryTrashResult(val items: List<LibraryTrashItem> = emptyList())

@Serializable
data class LibraryUploadInit(
    val exists: Boolean = false,
    val instant: Boolean = false,
    val uploadId: String? = null,
    val chunkSize: Int = 4 * 1024 * 1024,
    val totalChunks: Int = 0,
    val haveBlocks: List<Int> = emptyList(),
    val file: LibraryFile? = null,
)

@Serializable
data class LibraryOpenResult(val id: String = "", val openedAt: String? = null)

@Serializable
data class LibraryDeleteResult(
    val id: String = "",
    val deletedAt: String? = null,
    val trashGroupId: String? = null,
)

@Serializable
data class LibraryRestoreResult(
    val id: String = "",
    val type: String = "file",
    val name: String = "",
    val parentId: String? = null,
)

@Serializable
data class LibraryPurgeResult(
    val id: String = "",
    val type: String = "file",
    val releasedFiles: Int = 0,
)

@Serializable
data class LibraryEmptyResult(val removed: Int = 0)

// ------------------------------------------------------------------- limits

object LibraryLimits {
    const val MAX_FILE_BYTES = 500L * 1024 * 1024
    const val CHUNK_SIZE = 4 * 1024 * 1024
    const val MAX_PREVIEW_BYTES = 50L * 1024 * 1024
    val ALLOWED_EXTS = setOf("doc", "docx", "ppt", "pptx", "pdf", "txt", "md", "markdown")
}

val LibraryFile.isWordDocx: Boolean
    get() = previewKind.equals("word", ignoreCase = true) ||
        ext.trimStart('.').equals("docx", ignoreCase = true) ||
        name.endsWith(".docx", ignoreCase = true)

val LibraryFile.isPptx: Boolean
    get() = previewKind.equals("pptx", ignoreCase = true) ||
        ext.trimStart('.').equals("pptx", ignoreCase = true) ||
        name.endsWith(".pptx", ignoreCase = true)

val LibraryFile.effectivePreviewKind: String
    get() = when {
        isWordDocx -> "word"
        isPptx -> "pptx"
        else -> previewKind
    }

val LibraryFile.canPreview: Boolean
    get() = effectivePreviewKind.lowercase() in setOf("pdf", "text", "markdown", "word", "pptx")

val LibraryTrashItem.isFolder: Boolean
    get() = type.equals("folder", ignoreCase = true)

fun libraryExtOf(name: String): String {
    val idx = name.lastIndexOf('.')
    if (idx <= 0 || idx == name.length - 1) return ""
    return name.substring(idx + 1).lowercase()
}

// ---------------------------------------------------------------------- api

object LibraryApi {
    private const val PREFIX = "/api/library"
    private const val CHUNK_CRC_HEADER = "X-Chunk-CRC32"

    private inline fun <reified T> decodeObjOr(
        data: JsonElement,
        serializer: KSerializer<T>,
        default: () -> T,
    ): T = when (data) {
        is JsonObject -> CanvasJson.decodeFromJsonElement(serializer, data)
        else -> default()
    }

    private fun decodeFolderList(data: JsonElement): List<LibraryFolder> = when (data) {
        is JsonArray -> CanvasJson.decodeFromJsonElement(ListSerializer(LibraryFolder.serializer()), data)
        is JsonObject -> CanvasJson.decodeFromJsonElement(LibraryFoldersResult.serializer(), data).folders
        else -> emptyList()
    }

    private fun decodeFileList(data: JsonElement): List<LibraryFile> = when (data) {
        is JsonArray -> CanvasJson.decodeFromJsonElement(ListSerializer(LibraryFile.serializer()), data)
        is JsonObject -> CanvasJson.decodeFromJsonElement(LibraryFilesResult.serializer(), data).files
        else -> emptyList()
    }

    private fun decodeTrashList(data: JsonElement): List<LibraryTrashItem> = when (data) {
        is JsonArray -> CanvasJson.decodeFromJsonElement(ListSerializer(LibraryTrashItem.serializer()), data)
        is JsonObject -> CanvasJson.decodeFromJsonElement(LibraryTrashResult.serializer(), data).items
        else -> emptyList()
    }

    private fun nullableString(value: String?): JsonElement =
        if (value == null) JsonNull else JsonPrimitive(value)

    private suspend fun HttpResponse.throwIfError() {
        val status = status.value
        if (status in 200..299) return
        val ex = try {
            readEnvelopeUnit()
            ApiException(status, "HTTP $status", status)
        } catch (e: ApiException) {
            e
        }
        if (status == 401 && ex.code != ApiCode.UNAUTHORIZED) {
            throw ApiException(ApiCode.UNAUTHORIZED, ex.message ?: "HTTP 401", status)
        }
        throw ex
    }

    suspend fun ping(
        baseUrl: String,
        token: String,
        httpClient: HttpClient? = null,
    ): JsonElement {
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, "$PREFIX/ping")) { applyBearer(token) }
        return response.readEnvelopeData()
    }

    suspend fun list(
        baseUrl: String,
        token: String,
        folderId: String? = null,
        httpClient: HttpClient? = null,
    ): LibraryListResult {
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, "$PREFIX/list")) {
            applyBearer(token)
            if (!folderId.isNullOrBlank()) parameter("folderId", folderId)
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryListResult.serializer()) { LibraryListResult() }
    }

    suspend fun folders(
        baseUrl: String,
        token: String,
        httpClient: HttpClient? = null,
    ): List<LibraryFolder> {
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, "$PREFIX/folders")) { applyBearer(token) }
        return decodeFolderList(response.readEnvelopeData())
    }

    suspend fun createFolder(
        baseUrl: String,
        token: String,
        name: String,
        parentId: String? = null,
        httpClient: HttpClient? = null,
    ): LibraryFolder {
        val client = httpClient ?: defaultHttpClient
        val payload = buildJsonObject {
            put("name", name)
            put("parentId", nullableString(parentId))
        }
        val response = client.post(apiUrl(baseUrl, "$PREFIX/folders")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryFolder.serializer()) { LibraryFolder(name = name, parentId = parentId) }
    }

    suspend fun updateFolder(
        baseUrl: String,
        token: String,
        id: String,
        name: String? = null,
        parentId: String? = null,
        changeParent: Boolean = false,
        httpClient: HttpClient? = null,
    ): LibraryFolder {
        val client = httpClient ?: defaultHttpClient
        val payload = buildJsonObject {
            if (name != null) put("name", name)
            if (changeParent) put("parentId", nullableString(parentId))
        }
        val response = client.put(apiUrl(baseUrl, "$PREFIX/folders/$id")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryFolder.serializer()) { LibraryFolder(id = id) }
    }

    suspend fun deleteFolder(
        baseUrl: String,
        token: String,
        id: String,
        httpClient: HttpClient? = null,
    ): LibraryDeleteResult {
        val client = httpClient ?: defaultHttpClient
        val response = client.delete(apiUrl(baseUrl, "$PREFIX/folders/$id")) { applyBearer(token) }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryDeleteResult.serializer()) { LibraryDeleteResult(id = id) }
    }

    suspend fun uploadInitCreate(
        baseUrl: String,
        token: String,
        folderId: String?,
        name: String,
        totalSize: Long,
        sha256: String? = null,
        httpClient: HttpClient? = null,
    ): LibraryUploadInit {
        val client = httpClient ?: defaultHttpClient
        val payload = buildJsonObject {
            put("mode", "create")
            put("folderId", nullableString(folderId))
            put("name", name)
            put("totalSize", totalSize)
            if (!sha256.isNullOrBlank()) put("sha256", sha256)
        }
        val response = client.post(apiUrl(baseUrl, "$PREFIX/upload/init")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryUploadInit.serializer()) { LibraryUploadInit() }
    }

    suspend fun uploadInitReplace(
        baseUrl: String,
        token: String,
        fileId: String,
        totalSize: Long,
        rev: Int? = null,
        sha256: String? = null,
        httpClient: HttpClient? = null,
    ): LibraryUploadInit {
        val client = httpClient ?: defaultHttpClient
        val payload = buildJsonObject {
            put("mode", "replace")
            put("fileId", fileId)
            put("totalSize", totalSize)
            if (rev != null) put("rev", rev)
            if (!sha256.isNullOrBlank()) put("sha256", sha256)
        }
        val response = client.post(apiUrl(baseUrl, "$PREFIX/upload/init")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryUploadInit.serializer()) { LibraryUploadInit() }
    }

    suspend fun uploadResume(
        baseUrl: String,
        token: String,
        uploadId: String,
        httpClient: HttpClient? = null,
    ): LibraryUploadInit {
        val client = httpClient ?: defaultHttpClient
        val payload = buildJsonObject { put("uploadId", uploadId) }
        val response = client.post(apiUrl(baseUrl, "$PREFIX/upload/init")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryUploadInit.serializer()) { LibraryUploadInit(uploadId = uploadId) }
    }

    suspend fun uploadChunk(
        baseUrl: String,
        token: String,
        uploadId: String,
        seq: Int,
        bytes: ByteArray,
        crc32: String? = null,
        httpClient: HttpClient? = null,
    ) {
        val client = httpClient ?: defaultHttpClient
        val response = client.put(apiUrl(baseUrl, "$PREFIX/upload/$uploadId/$seq")) {
            applyBearer(token)
            if (!crc32.isNullOrBlank()) header(CHUNK_CRC_HEADER, crc32)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }
        response.readEnvelopeUnit()
    }

    suspend fun uploadComplete(
        baseUrl: String,
        token: String,
        uploadId: String,
        httpClient: HttpClient? = null,
    ): LibraryFile {
        val client = httpClient ?: defaultHttpClient
        val payload = buildJsonObject { put("uploadId", uploadId) }
        val response = client.post(apiUrl(baseUrl, "$PREFIX/upload/complete")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryFile.serializer()) { LibraryFile() }
    }

    suspend fun updateFile(
        baseUrl: String,
        token: String,
        id: String,
        name: String? = null,
        favorite: Boolean? = null,
        folderId: String? = null,
        changeFolder: Boolean = false,
        rev: Int? = null,
        httpClient: HttpClient? = null,
    ): LibraryFile {
        val client = httpClient ?: defaultHttpClient
        val payload = buildJsonObject {
            if (name != null) put("name", name)
            if (favorite != null) put("favorite", favorite)
            if (changeFolder) put("folderId", nullableString(folderId))
            if (rev != null) put("rev", rev)
        }
        val response = client.put(apiUrl(baseUrl, "$PREFIX/files/$id")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryFile.serializer()) { LibraryFile(id = id) }
    }

    suspend fun openFile(
        baseUrl: String,
        token: String,
        id: String,
        httpClient: HttpClient? = null,
    ): LibraryOpenResult {
        val client = httpClient ?: defaultHttpClient
        val response = client.post(apiUrl(baseUrl, "$PREFIX/files/$id/open")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryOpenResult.serializer()) { LibraryOpenResult(id = id) }
    }

    suspend fun deleteFile(
        baseUrl: String,
        token: String,
        id: String,
        httpClient: HttpClient? = null,
    ): LibraryDeleteResult {
        val client = httpClient ?: defaultHttpClient
        val response = client.delete(apiUrl(baseUrl, "$PREFIX/files/$id")) { applyBearer(token) }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryDeleteResult.serializer()) { LibraryDeleteResult(id = id) }
    }

    suspend fun favorites(
        baseUrl: String,
        token: String,
        httpClient: HttpClient? = null,
    ): List<LibraryFile> {
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, "$PREFIX/favorites")) { applyBearer(token) }
        return decodeFileList(response.readEnvelopeData())
    }

    suspend fun recent(
        baseUrl: String,
        token: String,
        httpClient: HttpClient? = null,
    ): List<LibraryFile> {
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, "$PREFIX/recent")) { applyBearer(token) }
        return decodeFileList(response.readEnvelopeData())
    }

    suspend fun search(
        baseUrl: String,
        token: String,
        q: String,
        limit: Int = 50,
        httpClient: HttpClient? = null,
    ): LibrarySearchResult {
        if (q.isBlank()) return LibrarySearchResult(query = q)
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, "$PREFIX/search")) {
            applyBearer(token)
            parameter("q", q)
            parameter("limit", limit)
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibrarySearchResult.serializer()) { LibrarySearchResult(query = q) }
    }

    suspend fun trash(
        baseUrl: String,
        token: String,
        httpClient: HttpClient? = null,
    ): List<LibraryTrashItem> {
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, "$PREFIX/trash")) { applyBearer(token) }
        return decodeTrashList(response.readEnvelopeData())
    }

    suspend fun trashRestore(
        baseUrl: String,
        token: String,
        id: String,
        httpClient: HttpClient? = null,
    ): LibraryRestoreResult {
        val client = httpClient ?: defaultHttpClient
        val payload = buildJsonObject { put("id", id) }
        val response = client.post(apiUrl(baseUrl, "$PREFIX/trash/restore")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryRestoreResult.serializer()) { LibraryRestoreResult(id = id) }
    }

    suspend fun trashDelete(
        baseUrl: String,
        token: String,
        id: String,
        httpClient: HttpClient? = null,
    ): LibraryPurgeResult {
        val client = httpClient ?: defaultHttpClient
        val response = client.delete(apiUrl(baseUrl, "$PREFIX/trash/$id")) { applyBearer(token) }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryPurgeResult.serializer()) { LibraryPurgeResult(id = id) }
    }

    suspend fun trashEmpty(
        baseUrl: String,
        token: String,
        httpClient: HttpClient? = null,
    ): LibraryEmptyResult {
        val client = httpClient ?: defaultHttpClient
        val response = client.post(apiUrl(baseUrl, "$PREFIX/trash/empty")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryEmptyResult.serializer()) { LibraryEmptyResult() }
    }

    suspend fun content(
        baseUrl: String,
        token: String,
        fileId: String,
        download: Boolean = false,
        httpClient: HttpClient? = null,
    ): HttpResponse {
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, "$PREFIX/files/$fileId/content")) {
            applyBearer(token)
            if (download) parameter("download", "1")
        }
        response.throwIfError()
        return response
    }

    suspend fun contentBytes(
        baseUrl: String,
        token: String,
        fileId: String,
        download: Boolean = false,
        httpClient: HttpClient? = null,
    ): ByteArray = content(baseUrl, token, fileId, download, httpClient).body()

    suspend fun annotations(
        baseUrl: String,
        token: String,
        fileId: String,
        httpClient: HttpClient? = null,
    ): LibraryAnnotationsResult {
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, "$PREFIX/files/$fileId/annotations")) { applyBearer(token) }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryAnnotationsResult.serializer()) { LibraryAnnotationsResult() }
    }

    suspend fun saveAnnotation(
        baseUrl: String,
        token: String,
        id: String,
        fileId: String,
        sha256: String,
        kind: String,
        pageIndex: Int,
        anchor: JsonObject,
        quote: String = "",
        note: String = "",
        color: String = "#FFD85A",
        opacity: Double = 1.0,
        width: Double = 2.5,
        rev: Int? = null,
        httpClient: HttpClient? = null,
    ): LibraryAnnotation {
        val client = httpClient ?: defaultHttpClient
        val payload = buildJsonObject {
            put("fileId", fileId)
            put("sha256", sha256)
            put("kind", kind)
            put("pageIndex", pageIndex)
            put("anchor", anchor)
            put("quote", quote)
            put("note", note)
            put("color", color)
            put("opacity", opacity)
            put("width", width)
            if (rev != null) put("rev", rev)
        }
        val response = client.put(apiUrl(baseUrl, "$PREFIX/annotations/$id")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryAnnotation.serializer()) {
            LibraryAnnotation(
                id = id,
                fileId = fileId,
                sha256 = sha256,
                kind = kind,
                pageIndex = pageIndex,
                anchor = anchor,
                quote = quote,
                note = note,
                color = color,
                opacity = opacity,
                width = width,
                rev = rev ?: 1,
            )
        }
    }

    suspend fun deleteAnnotation(
        baseUrl: String,
        token: String,
        id: String,
        httpClient: HttpClient? = null,
    ): LibraryAnnotationDeleteResult {
        val client = httpClient ?: defaultHttpClient
        val response = client.delete(apiUrl(baseUrl, "$PREFIX/annotations/$id")) { applyBearer(token) }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryAnnotationDeleteResult.serializer()) { LibraryAnnotationDeleteResult(id = id) }
    }

    suspend fun clearAnnotations(
        baseUrl: String,
        token: String,
        fileId: String,
        httpClient: HttpClient? = null,
    ): LibraryAnnotationsClearResult {
        val client = httpClient ?: defaultHttpClient
        val response = client.delete(apiUrl(baseUrl, "$PREFIX/files/$fileId/annotations")) { applyBearer(token) }
        val data = response.readEnvelopeData()
        return decodeObjOr(data, LibraryAnnotationsClearResult.serializer()) { LibraryAnnotationsClearResult() }
    }
}

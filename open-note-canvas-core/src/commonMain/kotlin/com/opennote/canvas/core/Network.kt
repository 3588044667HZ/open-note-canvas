package com.opennote.canvas.core

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

internal val defaultHttpClient: HttpClient by lazy { createPlatformHttpClient() }

internal fun apiUrl(baseUrl: String, path: String): String {
    val base = baseUrl.trimEnd('/')
    return if (path.startsWith("/")) "$base$path" else "$base/$path"
}

internal fun HttpRequestBuilder.applyBearer(token: String) {
    if (token.isNotBlank()) header(HttpHeaders.Authorization, "Bearer $token")
}

/** Parses the `{code,msg,data}` envelope; throws [ApiException] on non-zero code / non-2xx. */
internal suspend fun HttpResponse.readEnvelopeData(): JsonElement {
    val status = status.value
    val text = bodyAsText()
    val root = runCatching { CanvasJson.parseToJsonElement(text) }.getOrNull() as? JsonObject
    val code = (root?.get("code") as? JsonPrimitive)?.intOrNull
        ?: if (status in 200..299) 0 else status
    val msg = (root?.get("msg") as? JsonPrimitive)?.content ?: ""
    if (status !in 200..299 || code != 0) {
        throw ApiException(
            code = if (code == 0) status else code,
            message = msg.ifBlank { "HTTP $status" },
            httpStatus = status,
        )
    }
    return root?.get("data") ?: JsonNull
}

internal suspend fun HttpResponse.readEnvelopeUnit() {
    readEnvelopeData()
}

/** Pure-Kotlin CRC32 as 8 lowercase hex chars (matches my-cloud-server `crc32_hex`). */
fun crc32Hex(bytes: ByteArray): String {
    var crc = 0xFFFFFFFFu
    for (b in bytes) {
        crc = crc xor (b.toInt() and 0xff).toUInt()
        repeat(8) {
            crc = if ((crc and 1u) != 0u) (crc shr 1) xor 0xEDB88320u else crc shr 1
        }
    }
    crc = crc.inv()
    return crc.toString(16).padStart(8, '0')
}

// ------------------------------------------------------------------ auth

@Serializable
data class PairResult(
    val token: String,
    val deviceId: String = "",
    val name: String = "",
    val pairedAt: String = "",
)

object AuthApi {
    suspend fun pair(
        baseUrl: String,
        code: String,
        deviceId: String,
        name: String = "",
        httpClient: HttpClient? = null,
    ): PairResult {
        val client = httpClient ?: defaultHttpClient
        val payload = buildJsonObject {
            put("code", code)
            if (deviceId.isNotBlank()) put("deviceId", deviceId)
            put("name", name)
        }
        val response = client.post(apiUrl(baseUrl, SyncProtocol.PAIR)) {
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val data = response.readEnvelopeData()
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        val target = (obj["device"] as? JsonObject) ?: obj
        return PairResult(
            token = target.str("token") ?: target.str("deviceToken") ?: "",
            deviceId = target.str("deviceId") ?: deviceId,
            name = target.str("name") ?: name,
            pairedAt = target.str("pairedAt") ?: target.str("createdAt") ?: "",
        )
    }
}

// ------------------------------------------------------------------ tree

@Serializable
data class TreeData(val canvases: List<CanvasNotebook> = emptyList())

@Serializable
data class CreateCanvasRequest(val id: String? = null, val title: String = "")

@Serializable
data class CreateSectionRequest(
    val id: String? = null,
    val canvasId: String,
    val title: String = "",
    val orderKey: String = "",
)

@Serializable
data class CreatePageRequest(
    val id: String? = null,
    val sectionId: String,
    val title: String = "",
    val orderKey: String = "",
    val width: Long = 0L,
    val height: Long = 0L,
)

@Serializable
data class UpdateSectionRequest(val title: String? = null, val orderKey: String? = null)

@Serializable
data class UpdatePageRequest(
    val title: String? = null,
    val orderKey: String? = null,
    val backgroundAssetId: String? = null,
)

object TreeApi {
    suspend fun tree(
        baseUrl: String,
        token: String,
        httpClient: HttpClient? = null,
    ): List<CanvasNotebook> {
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, SyncProtocol.TREE)) { applyBearer(token) }
        val data = response.readEnvelopeData()
        val obj = data as? JsonObject
        val canvasesEl = obj?.get("canvases") ?: data
        val canvases = when (canvasesEl) {
            is JsonArray -> runCatching {
                CanvasJson.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(CanvasNotebook.serializer()), canvasesEl)
            }.getOrElse { emptyList() }
            is JsonObject -> runCatching {
                CanvasJson.decodeFromJsonElement(CanvasNotebook.serializer(), canvasesEl)
            }.getOrNull()?.let { listOf(it) } ?: emptyList()
            else -> emptyList()
        }
        return canvases
    }

    suspend fun getTree(baseUrl: String, token: String, httpClient: HttpClient? = null): List<CanvasNotebook> =
        tree(baseUrl, token, httpClient)

    suspend fun createCanvas(
        baseUrl: String,
        token: String,
        title: String,
        id: String? = null,
        httpClient: HttpClient? = null,
    ): CanvasNotebook {
        val client = httpClient ?: defaultHttpClient
        val body = CanvasJson.encodeToString(CreateCanvasRequest.serializer(), CreateCanvasRequest(id = id, title = title))
        val response = client.post(apiUrl(baseUrl, "${SyncProtocol.API_PREFIX}/canvases")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        val data = response.readEnvelopeData()
        val obj = ((data as? JsonObject)?.get("canvas") as? JsonObject)
            ?: ((data as? JsonObject)?.get("notebook") as? JsonObject)
            ?: (data as? JsonObject)
        val decoded = obj?.let {
            runCatching { CanvasJson.decodeFromJsonElement(CanvasNotebook.serializer(), it) }.getOrNull()
        }
        return (decoded ?: CanvasNotebook(id = id ?: newId(), title = title)).let {
            if (it.id.isBlank()) it.copy(id = id ?: newId()) else it
        }
    }

    suspend fun createNotebook(
        baseUrl: String,
        token: String,
        title: String,
        id: String? = null,
        httpClient: HttpClient? = null,
    ): CanvasNotebook = createCanvas(baseUrl, token, title, id, httpClient)

    suspend fun createSection(
        baseUrl: String,
        token: String,
        canvasId: String,
        title: String,
        id: String? = null,
        orderKey: String = "",
        httpClient: HttpClient? = null,
    ): CanvasSection {
        val client = httpClient ?: defaultHttpClient
        val req = CreateSectionRequest(id = id, canvasId = canvasId, title = title, orderKey = orderKey)
        val body = CanvasJson.encodeToString(CreateSectionRequest.serializer(), req)
        val response = client.post(apiUrl(baseUrl, "${SyncProtocol.API_PREFIX}/sections")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        val data = response.readEnvelopeData()
        val obj = ((data as? JsonObject)?.get("section") as? JsonObject) ?: (data as? JsonObject)
        val decoded = obj?.let {
            runCatching { CanvasJson.decodeFromJsonElement(CanvasSection.serializer(), it) }.getOrNull()
        }
        val result = decoded ?: CanvasSection(id = id ?: newId(), canvasId = canvasId, title = title, orderKey = orderKey)
        return result.copy(
            id = result.id.ifBlank { id ?: newId() },
            canvasId = result.canvasId.ifBlank { canvasId },
            orderKey = result.orderKey.ifBlank { orderKey },
        )
    }

    suspend fun createPage(
        baseUrl: String,
        token: String,
        sectionId: String,
        title: String,
        id: String? = null,
        orderKey: String = "",
        canvasId: String? = null,
        httpClient: HttpClient? = null,
    ): CanvasPage {
        val client = httpClient ?: defaultHttpClient
        val req = CreatePageRequest(id = id, sectionId = sectionId, title = title, orderKey = orderKey)
        val body = CanvasJson.encodeToString(CreatePageRequest.serializer(), req)
        val response = client.post(apiUrl(baseUrl, "${SyncProtocol.API_PREFIX}/pages")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        val data = response.readEnvelopeData()
        val obj = ((data as? JsonObject)?.get("page") as? JsonObject) ?: (data as? JsonObject)
        val decoded = obj?.let {
            runCatching { CanvasJson.decodeFromJsonElement(CanvasPage.serializer(), it) }.getOrNull()
        }
        val result = decoded ?: CanvasPage(id = id ?: newId(), sectionId = sectionId, title = title, orderKey = orderKey)
        return result.copy(
            id = result.id.ifBlank { id ?: newId() },
            sectionId = result.sectionId.ifBlank { sectionId },
            orderKey = result.orderKey.ifBlank { orderKey },
        )
    }

    suspend fun updateSection(
        baseUrl: String,
        token: String,
        sectionId: String,
        title: String? = null,
        orderKey: String? = null,
        httpClient: HttpClient? = null,
    ) {
        val client = httpClient ?: defaultHttpClient
        val body = CanvasJson.encodeToString(UpdateSectionRequest.serializer(), UpdateSectionRequest(title, orderKey))
        val response = client.put(apiUrl(baseUrl, "${SyncProtocol.API_PREFIX}/sections/$sectionId")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        response.readEnvelopeUnit()
    }

    suspend fun renameSection(
        baseUrl: String,
        token: String,
        sectionId: String,
        title: String,
        httpClient: HttpClient? = null,
    ) = updateSection(baseUrl, token, sectionId, title = title, httpClient = httpClient)

    suspend fun deleteSection(
        baseUrl: String,
        token: String,
        sectionId: String,
        httpClient: HttpClient? = null,
    ) {
        val client = httpClient ?: defaultHttpClient
        val response = client.deleteRequest(apiUrl(baseUrl, "${SyncProtocol.API_PREFIX}/sections/$sectionId"), token)
        response.readEnvelopeUnit()
    }

    suspend fun updatePage(
        baseUrl: String,
        token: String,
        pageId: String,
        title: String? = null,
        orderKey: String? = null,
        backgroundAssetId: String? = null,
        httpClient: HttpClient? = null,
    ) {
        val client = httpClient ?: defaultHttpClient
        val body = CanvasJson.encodeToString(
            UpdatePageRequest.serializer(),
            UpdatePageRequest(title, orderKey, backgroundAssetId),
        )
        val response = client.put(apiUrl(baseUrl, "${SyncProtocol.API_PREFIX}/pages/$pageId")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        response.readEnvelopeUnit()
    }

    suspend fun renamePage(
        baseUrl: String,
        token: String,
        pageId: String,
        title: String,
        httpClient: HttpClient? = null,
    ) = updatePage(baseUrl, token, pageId, title = title, httpClient = httpClient)

    suspend fun deletePage(
        baseUrl: String,
        token: String,
        pageId: String,
        httpClient: HttpClient? = null,
    ) {
        val client = httpClient ?: defaultHttpClient
        val response = client.deleteRequest(apiUrl(baseUrl, "${SyncProtocol.API_PREFIX}/pages/$pageId"), token)
        response.readEnvelopeUnit()
    }

    private suspend fun HttpClient.deleteRequest(url: String, token: String): HttpResponse =
        delete(url) { applyBearer(token) }
}

// ------------------------------------------------------------------- ops

object OpsApi {
    suspend fun push(
        baseUrl: String,
        token: String,
        deviceId: String,
        ops: List<CanvasOp>,
        httpClient: HttpClient? = null,
    ): OpsPushResponse {
        val client = httpClient ?: defaultHttpClient
        val body = CanvasJson.encodeToString(OpsPushRequest.serializer(), OpsPushRequest(deviceId, ops))
        val response = client.post(apiUrl(baseUrl, SyncProtocol.OPS)) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        val data = response.readEnvelopeData()
        if (data is JsonObject) {
            return runCatching { CanvasJson.decodeFromJsonElement(OpsPushResponse.serializer(), data) }
                .getOrElse { OpsPushResponse() }
        }
        return OpsPushResponse()
    }

    suspend fun pull(
        baseUrl: String,
        token: String,
        canvasId: String,
        sinceSeq: Long = 0L,
        limit: Int = SyncProtocol.MAX_OPS_PER_PULL,
        httpClient: HttpClient? = null,
    ): OpsPullResponse {
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, SyncProtocol.OPS)) {
            applyBearer(token)
            parameter("canvasId", canvasId)
            parameter("sinceSeq", sinceSeq)
            parameter("limit", limit)
        }
        val data = response.readEnvelopeData()
        if (data is JsonObject) {
            return runCatching { CanvasJson.decodeFromJsonElement(OpsPullResponse.serializer(), data) }
                .getOrElse { OpsPullResponse() }
        }
        return OpsPullResponse()
    }
}

// ---------------------------------------------------------------- assets

@Serializable
data class AssetInitRequest(val sha256: String, val size: Long, val mime: String = "")

@Serializable
data class AssetInitResponse(
    val exists: Boolean = false,
    val chunkSize: Int = AssetsApi.DEFAULT_CHUNK_SIZE,
    val sha256: String = "",
    val uploadId: String? = null,
    val haveBlocks: List<Int> = emptyList(),
    val uploaded: List<Int> = emptyList(),
) {
    fun missingChunks(size: Long, chunkSize: Int = this.chunkSize.takeIf { it > 0 } ?: AssetsApi.DEFAULT_CHUNK_SIZE): List<Int> {
        if (size <= 0L) return emptyList()
        val count = ((size + chunkSize - 1) / chunkSize).toInt()
        val have = (haveBlocks + uploaded).toSet()
        return (0 until count).filter { it !in have }
    }
}

@Serializable
data class AssetCompleteRequest(val size: Long, val sha256: String)

@Serializable
data class AssetCompleteResponse(
    val sha256: String = "",
    val size: Long = 0L,
    val mime: String = "",
    val exists: Boolean = true,
)

object AssetsApi {
    const val DEFAULT_CHUNK_SIZE: Int = 1024 * 1024
    const val CHUNK_CRC_HEADER: String = "X-Chunk-CRC32"

    suspend fun init(
        baseUrl: String,
        token: String,
        sha256: String,
        size: Long,
        mime: String = "",
        httpClient: HttpClient? = null,
    ): AssetInitResponse {
        val client = httpClient ?: defaultHttpClient
        val body = CanvasJson.encodeToString(AssetInitRequest.serializer(), AssetInitRequest(sha256, size, mime))
        val response = client.post(apiUrl(baseUrl, "${SyncProtocol.ASSETS}/init")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        val data = response.readEnvelopeData()
        if (data is JsonObject) {
            val decoded = runCatching { CanvasJson.decodeFromJsonElement(AssetInitResponse.serializer(), data) }.getOrNull()
            if (decoded != null) {
                return decoded.copy(
                    sha256 = decoded.sha256.ifBlank { sha256 },
                    chunkSize = decoded.chunkSize.takeIf { it > 0 } ?: DEFAULT_CHUNK_SIZE,
                )
            }
        }
        return AssetInitResponse(sha256 = sha256)
    }

    suspend fun uploadChunk(
        baseUrl: String,
        token: String,
        sha256: String,
        chunkIndex: Int,
        bytes: ByteArray,
        crc32: String = crc32Hex(bytes),
        httpClient: HttpClient? = null,
    ) {
        val client = httpClient ?: defaultHttpClient
        val response = client.put(apiUrl(baseUrl, "${SyncProtocol.ASSETS}/$sha256/chunks/$chunkIndex")) {
            applyBearer(token)
            header(CHUNK_CRC_HEADER, crc32)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }
        response.readEnvelopeUnit()
    }

    suspend fun complete(
        baseUrl: String,
        token: String,
        sha256: String,
        size: Long,
        httpClient: HttpClient? = null,
    ): AssetCompleteResponse {
        val client = httpClient ?: defaultHttpClient
        val body = CanvasJson.encodeToString(AssetCompleteRequest.serializer(), AssetCompleteRequest(size, sha256))
        val response = client.post(apiUrl(baseUrl, "${SyncProtocol.ASSETS}/$sha256/complete")) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        val data = response.readEnvelopeData()
        if (data is JsonObject) {
            val decoded = runCatching { CanvasJson.decodeFromJsonElement(AssetCompleteResponse.serializer(), data) }.getOrNull()
            if (decoded != null) {
                return decoded.copy(sha256 = decoded.sha256.ifBlank { sha256 }, size = if (decoded.size == 0L) size else decoded.size)
            }
        }
        return AssetCompleteResponse(sha256 = sha256, size = size)
    }

    suspend fun download(
        baseUrl: String,
        token: String,
        sha256: String,
        range: String? = null,
        httpClient: HttpClient? = null,
    ): ByteArray {
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, "${SyncProtocol.ASSETS}/$sha256")) {
            applyBearer(token)
            if (!range.isNullOrBlank()) header(HttpHeaders.Range, range)
        }
        if (response.status.value !in 200..299) {
            response.readEnvelopeUnit()
        }
        return response.body()
    }

    suspend fun downloadRange(
        baseUrl: String,
        token: String,
        sha256: String,
        start: Long,
        endInclusive: Long,
        httpClient: HttpClient? = null,
    ): ByteArray = download(baseUrl, token, sha256, "bytes=$start-$endInclusive", httpClient)

    /** init -> upload missing chunks -> complete; returns the sha256. */
    suspend fun upload(
        baseUrl: String,
        token: String,
        bytes: ByteArray,
        mime: String = "application/octet-stream",
        httpClient: HttpClient? = null,
    ): String {
        val sha = sha256Hex(bytes)
        val init = init(baseUrl, token, sha, bytes.size.toLong(), mime, httpClient)
        if (init.exists) return sha
        val chunkSize = init.chunkSize.takeIf { it > 0 } ?: DEFAULT_CHUNK_SIZE
        val have = (init.haveBlocks + init.uploaded).toSet()
        if (bytes.isNotEmpty()) {
            var index = 0
            var offset = 0
            while (offset < bytes.size) {
                val end = minOf(offset + chunkSize, bytes.size)
                if (index !in have) {
                    uploadChunk(baseUrl, token, sha, index, bytes.copyOfRange(offset, end), httpClient = httpClient)
                }
                offset = end
                index++
            }
        }
        complete(baseUrl, token, sha, bytes.size.toLong(), httpClient)
        return sha
    }
}

// ------------------------------------------------------------- snapshots

@Serializable
data class SnapshotUploadRequest(
    val canvasId: String,
    val snapshotSeq: Long,
    val state: JsonObject? = null,
    val rendererVersion: String = "1",
)

class SnapshotDto(
    val id: String = "",
    val canvasId: String = "",
    val snapshotSeq: Long = 0L,
    val createdAt: String = "",
    val state: JsonObject? = null,
) {
    fun toState(): MaterializedState? =
        state?.let { runCatching { CanvasJson.decodeFromJsonElement(MaterializedState.serializer(), it) }.getOrNull() }
}

object SnapshotApi {
    suspend fun upload(
        baseUrl: String,
        token: String,
        canvasId: String,
        snapshotSeq: Long,
        state: MaterializedState,
        rendererVersion: String = "1",
        httpClient: HttpClient? = null,
    ): SnapshotDto {
        val client = httpClient ?: defaultHttpClient
        val docState = MaterializedState(
            notebooks = state.notebooks,
            appliedSeqs = emptySet(),
            appliedClientOpIds = emptySet(),
            lastSeq = state.lastSeq,
        )
        val stateJson = CanvasJson.encodeToJsonElement(MaterializedState.serializer(), docState) as? JsonObject
        val req = SnapshotUploadRequest(canvasId, snapshotSeq, stateJson, rendererVersion)
        val body = CanvasJson.encodeToString(SnapshotUploadRequest.serializer(), req)
        val response = client.post(apiUrl(baseUrl, SyncProtocol.SNAPSHOTS)) {
            applyBearer(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        val data = response.readEnvelopeData()
        return parseSnapshot(data) ?: SnapshotDto(canvasId = canvasId, snapshotSeq = snapshotSeq, state = stateJson)
    }

    suspend fun getLatest(
        baseUrl: String,
        token: String,
        canvasId: String,
        sinceSeq: Long = 0L,
        httpClient: HttpClient? = null,
    ): SnapshotDto? {
        val client = httpClient ?: defaultHttpClient
        val response = client.get(apiUrl(baseUrl, SyncProtocol.SNAPSHOTS)) {
            applyBearer(token)
            parameter("canvasId", canvasId)
            parameter("sinceSeq", sinceSeq)
        }
        val data = response.readEnvelopeData()
        return parseSnapshot(data)
    }

    suspend fun get(
        baseUrl: String,
        token: String,
        canvasId: String,
        sinceSeq: Long = 0L,
        httpClient: HttpClient? = null,
    ): SnapshotDto? = getLatest(baseUrl, token, canvasId, sinceSeq, httpClient)

    private fun parseSnapshot(data: JsonElement): SnapshotDto? {
        if (data !is JsonObject) return null
        (data["snapshot"] as? JsonObject)?.let { return decodeSnapshot(it) }
        val arr = data["snapshots"] as? JsonArray
        if (arr != null) {
            val objects = arr.filterIsInstance<JsonObject>()
            val chosen = objects.maxByOrNull { it.long("snapshotSeq") ?: it.long("seq") ?: 0L }
            return chosen?.let { decodeSnapshot(it) }
        }
        if (data.containsKey("state") || data.containsKey("snapshotSeq") || data.containsKey("seq")) {
            return decodeSnapshot(data)
        }
        return null
    }

    private fun decodeSnapshot(obj: JsonObject): SnapshotDto = SnapshotDto(
        id = obj.str("id") ?: "",
        canvasId = obj.str("canvasId") ?: "",
        snapshotSeq = obj.long("snapshotSeq") ?: obj.long("seq") ?: 0L,
        createdAt = obj.str("createdAt") ?: obj.str("created_at") ?: "",
        state = (obj["state"] as? JsonObject) ?: (obj["payload"] as? JsonObject) ?: (obj["data"] as? JsonObject),
    )
}

// ------------------------------------------------------------- facade

/** Convenience facade combining all API objects for a given baseUrl + token. */
class CanvasClient(
    val baseUrl: String = "",
    val token: String = "",
    httpClient: HttpClient? = null,
) {
    val httpClient: HttpClient = httpClient ?: defaultHttpClient

    fun withToken(newToken: String): CanvasClient = CanvasClient(baseUrl, newToken, httpClient)

    fun copy(baseUrl: String = this.baseUrl, token: String = this.token, httpClient: HttpClient = this.httpClient): CanvasClient =
        CanvasClient(baseUrl, token, httpClient)

    suspend fun pair(code: String, deviceId: String, name: String = ""): PairResult =
        AuthApi.pair(baseUrl, code, deviceId, name, httpClient)

    suspend fun tree(): List<CanvasNotebook> = TreeApi.tree(baseUrl, token, httpClient)
    suspend fun getTree(): List<CanvasNotebook> = tree()

    suspend fun createCanvas(title: String, id: String? = null): CanvasNotebook =
        TreeApi.createCanvas(baseUrl, token, title, id, httpClient)

    suspend fun createNotebook(title: String, id: String? = null): CanvasNotebook =
        TreeApi.createNotebook(baseUrl, token, title, id, httpClient)

    suspend fun createSection(
        canvasId: String,
        title: String,
        id: String? = null,
        orderKey: String = "",
    ): CanvasSection = TreeApi.createSection(baseUrl, token, canvasId, title, id, orderKey, httpClient)

    suspend fun createPage(
        sectionId: String,
        title: String,
        id: String? = null,
        orderKey: String = "",
    ): CanvasPage = TreeApi.createPage(baseUrl, token, sectionId, title, id, orderKey, null, httpClient)

    suspend fun updateSection(sectionId: String, title: String? = null, orderKey: String? = null) =
        TreeApi.updateSection(baseUrl, token, sectionId, title, orderKey, httpClient)

    suspend fun deleteSection(sectionId: String) = TreeApi.deleteSection(baseUrl, token, sectionId, httpClient)

    suspend fun updatePage(
        pageId: String,
        title: String? = null,
        orderKey: String? = null,
        backgroundAssetId: String? = null,
    ) = TreeApi.updatePage(baseUrl, token, pageId, title, orderKey, backgroundAssetId, httpClient)

    suspend fun deletePage(pageId: String) = TreeApi.deletePage(baseUrl, token, pageId, httpClient)

    suspend fun pushOps(deviceId: String, ops: List<CanvasOp>): OpsPushResponse =
        OpsApi.push(baseUrl, token, deviceId, ops, httpClient)

    suspend fun opsPush(deviceId: String, ops: List<CanvasOp>): OpsPushResponse = pushOps(deviceId, ops)

    suspend fun pullOps(
        canvasId: String,
        sinceSeq: Long = 0L,
        limit: Int = SyncProtocol.MAX_OPS_PER_PULL,
    ): OpsPullResponse = OpsApi.pull(baseUrl, token, canvasId, sinceSeq, limit, httpClient)

    suspend fun opsPull(
        canvasId: String,
        sinceSeq: Long = 0L,
        limit: Int = SyncProtocol.MAX_OPS_PER_PULL,
    ): OpsPullResponse = pullOps(canvasId, sinceSeq, limit)

    suspend fun assetInit(sha256: String, size: Long, mime: String = ""): AssetInitResponse =
        AssetsApi.init(baseUrl, token, sha256, size, mime, httpClient)

    suspend fun assetUploadChunk(sha256: String, chunkIndex: Int, bytes: ByteArray, crc32: String = crc32Hex(bytes)) =
        AssetsApi.uploadChunk(baseUrl, token, sha256, chunkIndex, bytes, crc32, httpClient)

    suspend fun assetComplete(sha256: String, size: Long): AssetCompleteResponse =
        AssetsApi.complete(baseUrl, token, sha256, size, httpClient)

    suspend fun assetDownload(sha256: String, range: String? = null): ByteArray =
        AssetsApi.download(baseUrl, token, sha256, range, httpClient)

    suspend fun uploadAsset(bytes: ByteArray, mime: String = "application/octet-stream"): String =
        AssetsApi.upload(baseUrl, token, bytes, mime, httpClient)

    suspend fun snapshotUpload(canvasId: String, snapshotSeq: Long, state: MaterializedState): SnapshotDto =
        SnapshotApi.upload(baseUrl, token, canvasId, snapshotSeq, state, httpClient = httpClient)

    suspend fun snapshotLatest(canvasId: String, sinceSeq: Long = 0L): SnapshotDto? =
        SnapshotApi.getLatest(baseUrl, token, canvasId, sinceSeq, httpClient)
}

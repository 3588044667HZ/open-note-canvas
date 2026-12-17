package com.opennote.canvas.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.opennote.canvas.core.db.CanvasDatabase
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.serialization.json.JsonArray

fun newTestStore(): LocalStore {
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    CanvasDatabase.Schema.create(driver)
    return LocalStore(driver)
}

val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

fun HttpRequestData.bodyText(): String {
    val body = this.body
    return if (body is OutgoingContent.ByteArrayContent) body.bytes().decodeToString() else ""
}

fun HttpRequestData.bodyBytes(): ByteArray {
    val body = this.body
    return if (body is OutgoingContent.ByteArrayContent) body.bytes() else ByteArray(0)
}

fun okDataJson(serializer: kotlinx.serialization.KSerializer<*>? = null, dataJson: String): String =
    """{"code":0,"msg":"ok","data":$dataJson}"""

fun objectWireJson(kind: ObjectKind, id: String, clock: Long, device: String, deleted: Boolean = false): String =
    CanvasJson.encodeToString(
        CanvasObject.serializer(),
        CanvasObject(
            id = id,
            kind = kind,
            z = "1",
            revision = Revision(clock, device),
            deleted = deleted,
        ),
    )

/** In-memory fake server for /api/canvas/ops push/pull. */
class FakeOpsServer {
    val ops = mutableListOf<ServerOp>()
    private val clientOpToSeq = mutableMapOf<String, Long>()
    private var nextSeq = 1L
    val pushBatches = mutableListOf<List<CanvasOp>>()
    val pushDeviceIds = mutableListOf<String>()
    val pullRequests = mutableListOf<Pair<String, Long>>()
    val authHeaders = mutableListOf<String?>()
    var failPushRemaining = 0
    var failPullRemaining = 0
    var failPushWithHttp500 = false
    var fixedNextSeq: Long? = null

    fun addRemoteOp(op: ServerOp) {
        ops.add(op)
        if (op.seq >= nextSeq) nextSeq = op.seq + 1
        op.clientOpId?.let { clientOpToSeq.putIfAbsent(it, op.seq) }
    }

    fun engine(): MockEngine = MockEngine { request ->
        authHeaders.add(request.headers[HttpHeaders.Authorization])
        val path = request.url.encodedPath
        when {
            path == "/api/canvas/ops" && request.method == HttpMethod.Post -> {
                if (failPushRemaining > 0) {
                    failPushRemaining--
                    respond(
                        """{"code":10507,"msg":"offline","data":null}""",
                        HttpStatusCode.InternalServerError,
                        jsonHeaders,
                    )
                } else {
                    val req = CanvasJson.decodeFromString(OpsPushRequest.serializer(), request.bodyText())
                    pushBatches.add(req.ops)
                    pushDeviceIds.add(req.deviceId)
                    val accepted = req.ops.map { op ->
                        val seq = clientOpToSeq.getOrPut(op.clientOpId) {
                            val s = nextSeq++
                            ops.add(
                                ServerOp(
                                    seq = s,
                                    deviceId = req.deviceId,
                                    type = op.type,
                                    payloadJson = op.payloadJson,
                                    canvasId = op.canvasId,
                                    pageId = op.pageId,
                                    clientOpId = op.clientOpId,
                                    clock = op.clock,
                                )
                            )
                            s
                        }
                        AcceptedOp(op.clientOpId, seq)
                    }
                    val resp = OpsPushResponse(accepted, fixedNextSeq ?: (nextSeq - 1))
                    respond(
                        okDataJson(dataJson = CanvasJson.encodeToString(OpsPushResponse.serializer(), resp)),
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                }
            }

            path == "/api/canvas/ops" && request.method == HttpMethod.Get -> {
                if (failPullRemaining > 0) {
                    failPullRemaining--
                    respond(
                        """{"code":10507,"msg":"pull failed","data":null}""",
                        HttpStatusCode.InternalServerError,
                        jsonHeaders,
                    )
                } else {
                    val canvasId = request.url.parameters["canvasId"] ?: ""
                    val sinceSeq = request.url.parameters["sinceSeq"]?.toLongOrNull() ?: 0L
                    val limit = request.url.parameters["limit"]?.toIntOrNull() ?: 1000
                    pullRequests.add(canvasId to sinceSeq)
                    val matching = ops.filter { it.canvasId == canvasId && it.seq > sinceSeq }.sortedBy { it.seq }
                    val page = matching.take(limit)
                    val resp = OpsPullResponse(
                        ops = page,
                        nextSeq = page.lastOrNull()?.seq ?: sinceSeq,
                        hasMore = matching.size > page.size,
                    )
                    respond(
                        okDataJson(dataJson = CanvasJson.encodeToString(OpsPullResponse.serializer(), resp)),
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                }
            }

            else -> respond("""{"code":10404,"msg":"not found","data":null}""", HttpStatusCode.NotFound, jsonHeaders)
        }
    }

    fun client(httpClient: io.ktor.client.HttpClient): CanvasClient =
        CanvasClient("http://test.local", "test-token", httpClient)
}

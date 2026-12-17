package com.opennote.canvas.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetworkApiTest {

    @Test
    fun crc32KnownVector() {
        assertEquals("cbf43926", crc32Hex("123456789".encodeToByteArray()))
        assertEquals("00000000", crc32Hex(ByteArray(0)))
    }

    @Test
    fun pairSendsCodeAndReturnsToken() = runTest {
        var capturedBody: JsonObject? = null
        val http = HttpClient(MockEngine { request ->
            assertEquals("/api/devices/pair", request.url.encodedPath)
            assertEquals(HttpMethod.Post, request.method)
            capturedBody = CanvasJson.parseToJsonElement(request.bodyText()).jsonObject
            respond(
                """{"code":0,"msg":"ok","data":{"token":"tok-1","deviceId":"dev-1","name":"Phone","pairedAt":"2026-01-01"}}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        })
        val result = AuthApi.pair("http://test.local/", "ABCD-EFGH", "dev-1", "Phone", http)
        assertEquals("tok-1", result.token)
        assertEquals("dev-1", result.deviceId)
        assertEquals("Phone", result.name)
        assertEquals("ABCD-EFGH", capturedBody!!["code"]!!.jsonPrimitive.content)
        assertEquals("dev-1", capturedBody!!["deviceId"]!!.jsonPrimitive.content)
        assertEquals("Phone", capturedBody!!["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun opsPushWireFormatAndAuthHeader() = runTest {
        var capturedBody: JsonObject? = null
        var capturedAuth: String? = null
        val http = HttpClient(MockEngine { request ->
            capturedAuth = request.headers[HttpHeaders.Authorization]
            assertEquals("/api/canvas/ops", request.url.encodedPath)
            assertEquals(HttpMethod.Post, request.method)
            capturedBody = CanvasJson.parseToJsonElement(request.bodyText()).jsonObject
            respond(
                """{"code":0,"msg":"ok","data":{"accepted":[{"clientOpId":"c-1","seq":101}],"serverSeq":101}}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        })
        val obj = CanvasObject("o1", ObjectKind.TEXT, payloadJson = """{"text":"hi"}""", revision = Revision(42, "android-1"))
        val op = CanvasOp("c-1", "nb-1", "page-1", OpType.PUT_BLOCK, 42, OpPayloads.putBlock(obj, "page-1"))
        val resp = OpsApi.push("http://test.local", "secret-token", "android-1", listOf(op), http)
        assertEquals("Bearer secret-token", capturedAuth)
        assertEquals(setOf("deviceId", "ops"), capturedBody!!.keys)
        assertEquals("android-1", capturedBody!!["deviceId"]!!.jsonPrimitive.content)
        val wireOp = (capturedBody!!["ops"] as JsonArray).single().jsonObject
        assertEquals(setOf("clientOpId", "canvasId", "pageId", "type", "clock", "payload"), wireOp.keys)
        assertEquals("c-1", wireOp["clientOpId"]!!.jsonPrimitive.content)
        assertEquals("nb-1", wireOp["canvasId"]!!.jsonPrimitive.content)
        assertEquals("page-1", wireOp["pageId"]!!.jsonPrimitive.content)
        assertEquals("put_block", wireOp["type"]!!.jsonPrimitive.content)
        assertEquals(42L, wireOp["clock"]!!.jsonPrimitive.long)
        assertTrue(wireOp["payload"] is JsonObject)
        assertEquals(101L, resp.serverSeq)
        assertEquals(listOf(AcceptedOp("c-1", 101)), resp.accepted)
    }

    @Test
    fun opsPullQueryParametersAndResponseParsing() = runTest {
        var query: Map<String, String> = emptyMap()
        var capturedAuth: String? = null
        val http = HttpClient(MockEngine { request ->
            capturedAuth = request.headers[HttpHeaders.Authorization]
            assertEquals("/api/canvas/ops", request.url.encodedPath)
            assertEquals(HttpMethod.Get, request.method)
            query = request.url.parameters.entries().associate { it.key to it.value.first() }
            respond(
                """{"code":0,"msg":"ok","data":{"ops":[
                    {"seq":101,"deviceId":"android-1","type":"put_block","payload":{"a":1},"canvasId":"nb-1","pageId":"p1","clientOpId":"c-1","clock":9}
                ],"nextSeq":101,"hasMore":false}}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        })
        val resp = OpsApi.pull("http://test.local", "tok", "nb-1", sinceSeq = 100, limit = 500, httpClient = http)
        assertEquals("Bearer tok", capturedAuth)
        assertEquals("nb-1", query["canvasId"])
        assertEquals("100", query["sinceSeq"])
        assertEquals("500", query["limit"])
        val op = resp.ops.single()
        assertEquals(101L, op.seq)
        assertEquals("android-1", op.deviceId)
        assertEquals("put_block", op.type)
        assertEquals("""{"a":1}""", op.payloadJson)
        assertEquals("nb-1", op.canvasId)
        assertEquals("p1", op.pageId)
        assertEquals("c-1", op.clientOpId)
        assertEquals(9L, op.clock)
        assertEquals(101L, resp.nextSeq)
        assertFalse(resp.hasMore)
    }

    @Test
    fun envelopeErrorsBecomeApiException() = runTest {
        val http = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/canvas/ops" -> respond(
                    """{"code":10401,"msg":"unauthorized","data":null}""",
                    HttpStatusCode.Unauthorized,
                    jsonHeaders,
                )
                else -> respond("""{"code":10404,"msg":"missing","data":null}""", HttpStatusCode.NotFound, jsonHeaders)
            }
        })
        val ex = assertFailsWith<ApiException> {
            OpsApi.pull("http://test.local", "bad", "nb-1", httpClient = http)
        }
        assertEquals(10401, ex.code)
        assertEquals(401, ex.httpStatus)
        assertEquals("unauthorized", ex.message)

        val ex2 = assertFailsWith<ApiException> {
            OpsApi.push("http://test.local", "bad", "android-1", emptyList(), http)
        }
        assertEquals(10401, ex2.code)
    }

    @Test
    fun assetsUploadChunkCrcCompleteDownloadRange() = runTest {
        val initBodies = mutableListOf<JsonObject>()
        val chunkRequests = mutableListOf<Triple<Int, String?, ByteArray>>()
        val completeBodies = mutableListOf<JsonObject>()
        val rangeHeaders = mutableListOf<String?>()
        val payload = "0123456789".encodeToByteArray() // 10 bytes
        val sha = sha256Hex(payload)
        val chunks = mutableListOf<ByteArray>()
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path == "/api/canvas/assets/init" && request.method == HttpMethod.Post -> {
                    initBodies.add(CanvasJson.parseToJsonElement(request.bodyText()).jsonObject)
                    respond(
                        """{"code":0,"msg":"ok","data":{"exists":false,"chunkSize":4,"sha256":"$sha","haveBlocks":[]}}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                }
                path == "/api/canvas/assets/$sha/chunks/0" && request.method == HttpMethod.Put -> {
                    val bytes = request.bodyBytes()
                    chunks.add(bytes)
                    chunkRequests.add(Triple(0, request.headers["X-Chunk-CRC32"], bytes))
                    respond("""{"code":0,"msg":"ok","data":{"seq":0}}""", HttpStatusCode.OK, jsonHeaders)
                }
                path.startsWith("/api/canvas/assets/$sha/chunks/") && request.method == HttpMethod.Put -> {
                    val idx = path.substringAfterLast('/').toInt()
                    val bytes = request.bodyBytes()
                    chunks.add(bytes)
                    chunkRequests.add(Triple(idx, request.headers["X-Chunk-CRC32"], bytes))
                    respond("""{"code":0,"msg":"ok","data":{"seq":$idx}}""", HttpStatusCode.OK, jsonHeaders)
                }
                path == "/api/canvas/assets/$sha/complete" && request.method == HttpMethod.Post -> {
                    completeBodies.add(CanvasJson.parseToJsonElement(request.bodyText()).jsonObject)
                    respond("""{"code":0,"msg":"ok","data":{"sha256":"$sha","size":10,"mime":"application/octet-stream"}}""", HttpStatusCode.OK, jsonHeaders)
                }
                path == "/api/canvas/assets/$sha" && request.method == HttpMethod.Get -> {
                    rangeHeaders.add(request.headers[HttpHeaders.Range])
                    respond(payload.copyOfRange(0, 4), HttpStatusCode.PartialContent)
                }
                else -> respond("""{"code":10404,"msg":"not found","data":null}""", HttpStatusCode.NotFound, jsonHeaders)
            }
        })
        val uploadedSha = AssetsApi.upload("http://test.local", "tok", payload, httpClient = http)
        assertEquals(sha, uploadedSha)
        assertEquals(sha, initBodies.single()["sha256"]!!.jsonPrimitive.content)
        assertEquals(10L, initBodies.single()["size"]!!.jsonPrimitive.long)
        assertEquals(listOf(0, 1, 2), chunkRequests.map { it.first })
        assertEquals(listOf("0123", "4567", "89"), chunks.map { it.decodeToString() })
        assertTrue(chunkRequests.all { it.second == crc32Hex(it.third) })
        assertEquals(10L, completeBodies.single()["size"]!!.jsonPrimitive.long)
        assertEquals(sha, completeBodies.single()["sha256"]!!.jsonPrimitive.content)

        val part = AssetsApi.download("http://test.local", "tok", sha, range = "bytes=0-3", httpClient = http)
        assertEquals("0123", part.decodeToString())
        assertEquals("bytes=0-3", rangeHeaders.single())
        assertContentEquals(payload.copyOfRange(0, 4), part)
    }

    @Test
    fun assetInitExistsSkipsUpload() = runTest {
        var chunkCalls = 0
        val bytes = "already-there".encodeToByteArray()
        val sha = sha256Hex(bytes)
        val http = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/canvas/assets/init" -> respond(
                    """{"code":0,"msg":"ok","data":{"exists":true,"chunkSize":1048576,"sha256":"$sha"}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                else -> {
                    chunkCalls++
                    respond("""{"code":0,"msg":"ok","data":{}}""", HttpStatusCode.OK, jsonHeaders)
                }
            }
        })
        val result = AssetsApi.upload("http://test.local", "tok", bytes, httpClient = http)
        assertEquals(sha, result)
        assertEquals(0, chunkCalls)
    }

    @Test
    fun treeApiCrudCalls() = runTest {
        val requests = mutableListOf<Triple<String, HttpMethod, String>>()
        val http = HttpClient(MockEngine { request ->
            val body = if (request.method == HttpMethod.Get) "" else request.bodyText()
            requests.add(Triple(request.url.encodedPath, request.method, body))
            val path = request.url.encodedPath
            when {
                path == "/api/canvas/tree" -> respond(
                    """{"code":0,"msg":"ok","data":{"canvases":[{"id":"nb-1","title":"NB","sections":[{"id":"s1","canvasId":"nb-1","title":"S","pages":[{"id":"p1","sectionId":"s1","title":"P"}]}]}]}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                path == "/api/canvas/canvases" -> respond(
                    """{"code":0,"msg":"ok","data":{"canvas":{"id":"nb-2","title":"Created"}}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                path == "/api/canvas/sections" -> respond(
                    """{"code":0,"msg":"ok","data":{"section":{"id":"s2","canvasId":"nb-2","title":"Sec","orderKey":"a0"}}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                path == "/api/canvas/pages" -> respond(
                    """{"code":0,"msg":"ok","data":{"page":{"id":"p2","sectionId":"s2","title":"Pg","orderKey":"a0"}}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                else -> respond("""{"code":0,"msg":"ok","data":{}}""", HttpStatusCode.OK, jsonHeaders)
            }
        })
        val tree = TreeApi.tree("http://test.local", "tok", http)
        assertEquals(1, tree.size)
        assertEquals("nb-1", tree.single().id)
        assertEquals("s1", tree.single().sections.single().id)
        assertEquals("p1", tree.single().sections.single().pages.single().id)

        val nb = TreeApi.createNotebook("http://test.local", "tok", "Created", "nb-2", http)
        assertEquals("nb-2", nb.id)
        assertEquals("Created", nb.title)
        val sec = TreeApi.createSection("http://test.local", "tok", "nb-2", "Sec", "s2", "a0", http)
        assertEquals("s2", sec.id)
        assertEquals("nb-2", sec.canvasId)
        val page = TreeApi.createPage("http://test.local", "tok", "s2", "Pg", "p2", "a0", null, http)
        assertEquals("p2", page.id)
        assertEquals("s2", page.sectionId)

        TreeApi.updatePage("http://test.local", "tok", "p2", title = "New", orderKey = "a2", httpClient = http)
        TreeApi.deletePage("http://test.local", "tok", "p2", http)
        TreeApi.updateSection("http://test.local", "tok", "s2", title = "NewSec", httpClient = http)
        TreeApi.deleteSection("http://test.local", "tok", "s2", http)

        assertEquals(
            listOf(
                "/api/canvas/tree" to HttpMethod.Get,
                "/api/canvas/canvases" to HttpMethod.Post,
                "/api/canvas/sections" to HttpMethod.Post,
                "/api/canvas/pages" to HttpMethod.Post,
                "/api/canvas/pages/p2" to HttpMethod.Put,
                "/api/canvas/pages/p2" to HttpMethod.Delete,
                "/api/canvas/sections/s2" to HttpMethod.Put,
                "/api/canvas/sections/s2" to HttpMethod.Delete,
            ),
            requests.map { it.first to it.second },
        )
        val pageUpdateBody = requests[4].third
        assertTrue(pageUpdateBody.contains("\"title\":\"New\""))
        assertTrue(pageUpdateBody.contains("\"orderKey\":\"a2\""))
    }
}

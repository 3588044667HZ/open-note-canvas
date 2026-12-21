package com.opennote.canvas.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryAnnotationApiTest {

    private val baseUrl = "http://test.local"

    @Test
    fun annotationsParsesListAnchorObjectAndUnknownFields() = runTest {
        var auth: String? = null
        var path = ""
        var method: HttpMethod? = null
        val http = HttpClient(MockEngine { request ->
            auth = request.headers[HttpHeaders.Authorization]
            path = request.url.encodedPath
            method = request.method
            respond(
                """{"code":0,"msg":"ok","data":{"sha256":"sha-1","extra":"ignored","annotations":[
                    {"id":"an1","fileId":"li1","sha256":"sha-1","kind":"highlight","pageIndex":0,
                     "anchor":{"rects":[[0.1,0.2,0.5,0.3]]},"quote":"hello","note":"n1",
                     "color":"#A8E6A3","opacity":0.4,"width":3.0,"rev":2,
                     "createdAt":"2026-12-20T00:00:00Z","updatedAt":"2026-12-20T01:00:00Z","serverOnly":true},
                    {"id":"an2","kind":"bookmark","anchor":{}}
                ]}}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        })
        val res = LibraryApi.annotations(baseUrl, "tok-a", "li1", http)
        assertEquals("Bearer tok-a", auth)
        assertEquals("/api/library/files/li1/annotations", path)
        assertEquals(HttpMethod.Get, method)
        assertEquals("sha-1", res.sha256)
        assertEquals(2, res.annotations.size)

        val a = res.annotations[0]
        assertEquals("an1", a.id)
        assertEquals("li1", a.fileId)
        assertEquals("sha-1", a.sha256)
        assertEquals("highlight", a.kind)
        assertEquals(0, a.pageIndex)
        assertEquals(JsonArray(listOf(JsonArray(listOf(JsonPrimitive(0.1), JsonPrimitive(0.2), JsonPrimitive(0.5), JsonPrimitive(0.3))))), a.anchor["rects"])
        assertEquals("hello", a.quote)
        assertEquals("n1", a.note)
        assertEquals("#A8E6A3", a.color)
        assertEquals(0.4, a.opacity)
        assertEquals(3.0, a.width)
        assertEquals(2, a.rev)
        assertEquals("2026-12-20T00:00:00Z", a.createdAt)
        assertEquals("2026-12-20T01:00:00Z", a.updatedAt)

        val b = res.annotations[1]
        assertEquals("an2", b.id)
        assertEquals("bookmark", b.kind)
        assertEquals(JsonObject(emptyMap()), b.anchor)
        assertEquals("", b.quote)
        assertEquals("", b.note)
        assertEquals("#FFD85A", b.color)
        assertEquals(1.0, b.opacity)
        assertEquals(2.5, b.width)
        assertEquals(1, b.rev)
        assertEquals(0, b.pageIndex)
        assertEquals("", b.fileId)
        assertEquals("", b.createdAt)
    }

    @Test
    fun annotationsEmptyDataDefaults() = runTest {
        val http = HttpClient(MockEngine { request ->
            respond("""{"code":0,"msg":"ok","data":{}}""", HttpStatusCode.OK, jsonHeaders)
        })
        val res = LibraryApi.annotations(baseUrl, "tok", "li1", http)
        assertEquals("", res.sha256)
        assertTrue(res.annotations.isEmpty())
    }

    @Test
    fun saveAnnotationSendsFullBodyWithAndWithoutRev() = runTest {
        val bodies = mutableListOf<JsonObject>()
        val paths = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Put, request.method)
            paths.add(request.url.encodedPath)
            bodies.add(CanvasJson.parseToJsonElement(request.bodyText()).jsonObject)
            val body = bodies.last()
            val rev = body["rev"]?.jsonPrimitive?.int ?: 1
            respond(
                """{"code":0,"msg":"ok","data":{"id":"an1","fileId":"li1","sha256":"sha-1","kind":"highlight","pageIndex":2,
                    "anchor":{"rects":[[0.1,0.2,0.5,0.3]]},"quote":"hi","note":"note","color":"#FFD85A","opacity":0.4,
                    "width":2.5,"rev":$rev,"createdAt":"t0","updatedAt":"t1"}}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        })

        val anchor = buildJsonObject { put("rects", JsonArray(listOf(JsonArray(listOf(JsonPrimitive(0.1), JsonPrimitive(0.2), JsonPrimitive(0.5), JsonPrimitive(0.3)))))) }
        val saved = LibraryApi.saveAnnotation(
            baseUrl,
            "tok",
            id = "an1",
            fileId = "li1",
            sha256 = "sha-1",
            kind = AnnotationKinds.HIGHLIGHT,
            pageIndex = 2,
            anchor = anchor,
            quote = "hi",
            note = "note",
            opacity = 0.4,
            httpClient = http,
        )
        assertEquals("/api/library/annotations/an1", paths[0])
        val body = bodies[0]
        assertEquals(
            setOf("fileId", "sha256", "kind", "pageIndex", "anchor", "quote", "note", "color", "opacity", "width"),
            body.keys,
        )
        assertEquals("li1", body["fileId"]!!.jsonPrimitive.content)
        assertEquals("sha-1", body["sha256"]!!.jsonPrimitive.content)
        assertEquals("highlight", body["kind"]!!.jsonPrimitive.content)
        assertEquals(2, body["pageIndex"]!!.jsonPrimitive.int)
        assertEquals(anchor, body["anchor"]!!.jsonObject)
        assertEquals("hi", body["quote"]!!.jsonPrimitive.content)
        assertEquals("note", body["note"]!!.jsonPrimitive.content)
        assertEquals("#FFD85A", body["color"]!!.jsonPrimitive.content)
        assertEquals(0.4, body["opacity"]!!.jsonPrimitive.double)
        assertEquals(2.5, body["width"]!!.jsonPrimitive.double)
        assertFalse(body.containsKey("rev"))
        assertEquals("an1", saved.id)
        assertEquals(1, saved.rev)
        assertEquals("note", saved.note)
        assertEquals(anchor, saved.anchor)

        val saved2 = LibraryApi.saveAnnotation(
            baseUrl,
            "tok",
            id = "an1",
            fileId = "li1",
            sha256 = "sha-1",
            kind = AnnotationKinds.INK,
            pageIndex = 0,
            anchor = JsonObject(emptyMap()),
            color = "#9CCBFF",
            width = 4.0,
            rev = 3,
            httpClient = http,
        )
        assertEquals("/api/library/annotations/an1", paths[1])
        val body2 = bodies[1]
        assertEquals(3, body2["rev"]!!.jsonPrimitive.int)
        assertEquals("{}", body2["anchor"].toString())
        assertEquals("#9CCBFF", body2["color"]!!.jsonPrimitive.content)
        assertEquals(4.0, body2["width"]!!.jsonPrimitive.double)
        assertEquals("ink", body2["kind"]!!.jsonPrimitive.content)
        assertEquals("", body2["quote"]!!.jsonPrimitive.content)
        assertEquals("", body2["note"]!!.jsonPrimitive.content)
        assertEquals(1.0, body2["opacity"]!!.jsonPrimitive.double)
        assertEquals(11, body2.size)
        assertEquals(3, saved2.rev)
    }

    @Test
    fun saveAnnotation409ConflictPreservesCodeAndMsg() = runTest {
        var mode = "rev"
        val http = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Put, request.method)
            when (mode) {
                "rev" -> respond(
                    """{"code":409,"msg":"Conflict: annotation rev mismatch","data":null}""",
                    HttpStatusCode.Conflict,
                    jsonHeaders,
                )
                else -> respond(
                    """{"code":10409,"msg":"File content changed; reload annotations","data":null}""",
                    HttpStatusCode.Conflict,
                    jsonHeaders,
                )
            }
        })
        val ex = assertFailsWith<ApiException> {
            LibraryApi.saveAnnotation(
                baseUrl, "tok", "an1", "li1", "sha-old", AnnotationKinds.NOTE, 0,
                buildJsonObject { put("x", 0.5); put("y", 0.2) }, note = "n", rev = 2, httpClient = http,
            )
        }
        assertEquals(409, ex.code)
        assertEquals(409, ex.httpStatus)
        assertEquals("Conflict: annotation rev mismatch", ex.message)

        mode = "sha"
        val ex2 = assertFailsWith<ApiException> {
            LibraryApi.saveAnnotation(
                baseUrl, "tok", "an1", "li1", "sha-old", AnnotationKinds.NOTE, 0,
                JsonObject(emptyMap()), httpClient = http,
            )
        }
        assertEquals(10409, ex2.code)
        assertEquals(409, ex2.httpStatus)
        assertEquals("File content changed; reload annotations", ex2.message)
    }

    @Test
    fun annotationRequests401ThrowsApiException10401() = runTest {
        var hit = 0
        val http = HttpClient(MockEngine { request ->
            hit++
            respond("""{"code":10401,"msg":"未配对","data":null}""", HttpStatusCode.Unauthorized, jsonHeaders)
        })
        val ex1 = assertFailsWith<ApiException> { LibraryApi.annotations(baseUrl, "bad", "li1", http) }
        assertEquals(10401, ex1.code)
        assertEquals(401, ex1.httpStatus)
        assertEquals("未配对", ex1.message)

        val ex2 = assertFailsWith<ApiException> {
            LibraryApi.saveAnnotation(baseUrl, "bad", "an1", "li1", "sha", AnnotationKinds.BOOKMARK, 0, JsonObject(emptyMap()), httpClient = http)
        }
        assertEquals(10401, ex2.code)
        assertEquals(401, ex2.httpStatus)

        val ex3 = assertFailsWith<ApiException> { LibraryApi.deleteAnnotation(baseUrl, "bad", "an1", http) }
        assertEquals(10401, ex3.code)
        assertEquals(401, ex3.httpStatus)

        val ex4 = assertFailsWith<ApiException> { LibraryApi.clearAnnotations(baseUrl, "bad", "li1", http) }
        assertEquals(10401, ex4.code)
        assertEquals(401, ex4.httpStatus)
        assertEquals(4, hit)
    }

    @Test
    fun deleteAnnotationParsesIdempotentResult() = runTest {
        val paths = mutableListOf<String>()
        val methods = mutableListOf<HttpMethod>()
        val http = HttpClient(MockEngine { request ->
            paths.add(request.url.encodedPath)
            methods.add(request.method)
            if (paths.size == 1) {
                respond(
                    """{"code":0,"msg":"ok","data":{"id":"an1","deletedAt":"2026-12-20T02:00:00Z","rev":5}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
            } else {
                respond(
                    """{"code":0,"msg":"ok","data":{"id":"an1","deletedAt":"2026-12-20T02:00:00Z","rev":5}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
            }
        })
        val first = LibraryApi.deleteAnnotation(baseUrl, "tok", "an1", http)
        assertEquals("/api/library/annotations/an1", paths[0])
        assertEquals(HttpMethod.Delete, methods[0])
        assertEquals("an1", first.id)
        assertEquals("2026-12-20T02:00:00Z", first.deletedAt)
        assertEquals(5, first.rev)

        val second = LibraryApi.deleteAnnotation(baseUrl, "tok", "an1", http)
        assertEquals("/api/library/annotations/an1", paths[1])
        assertEquals(HttpMethod.Delete, methods[1])
        assertEquals(first, second)

        val fallbackHttp = HttpClient(MockEngine { request ->
            respond("""{"code":0,"msg":"ok","data":null}""", HttpStatusCode.OK, jsonHeaders)
        })
        val fallback = LibraryApi.deleteAnnotation(baseUrl, "tok", "an9", fallbackHttp)
        assertEquals("an9", fallback.id)
        assertNull(fallback.deletedAt)
        assertEquals(1, fallback.rev)
    }

    @Test
    fun clearAnnotationsParsesRemoved() = runTest {
        var path = ""
        var method: HttpMethod? = null
        val http = HttpClient(MockEngine { request ->
            path = request.url.encodedPath
            method = request.method
            respond("""{"code":0,"msg":"ok","data":{"removed":4}}""", HttpStatusCode.OK, jsonHeaders)
        })
        val res = LibraryApi.clearAnnotations(baseUrl, "tok", "li1", http)
        assertEquals("/api/library/files/li1/annotations", path)
        assertEquals(HttpMethod.Delete, method)
        assertEquals(4, res.removed)

        val emptyHttp = HttpClient(MockEngine { request ->
            respond("""{"code":0,"msg":"ok","data":{}}""", HttpStatusCode.OK, jsonHeaders)
        })
        assertEquals(0, LibraryApi.clearAnnotations(baseUrl, "tok", "li1", emptyHttp).removed)
    }

    @Test
    fun annotationKindsConstantsAndDefaults() {
        assertEquals("highlight", AnnotationKinds.HIGHLIGHT)
        assertEquals("underline", AnnotationKinds.UNDERLINE)
        assertEquals("strikeout", AnnotationKinds.STRIKEOUT)
        assertEquals("ink", AnnotationKinds.INK)
        assertEquals("note", AnnotationKinds.NOTE)
        assertEquals("bookmark", AnnotationKinds.BOOKMARK)

        val d = LibraryAnnotation()
        assertEquals("", d.id)
        assertEquals("", d.fileId)
        assertEquals("", d.sha256)
        assertEquals("highlight", d.kind)
        assertEquals(0, d.pageIndex)
        assertEquals(JsonObject(emptyMap()), d.anchor)
        assertEquals("", d.quote)
        assertEquals("", d.note)
        assertEquals("#FFD85A", d.color)
        assertEquals(1.0, d.opacity)
        assertEquals(2.5, d.width)
        assertEquals(1, d.rev)
        assertEquals("", d.createdAt)
        assertEquals("", d.updatedAt)
        assertEquals("", LibraryAnnotationsResult().sha256)
        assertTrue(LibraryAnnotationsResult().annotations.isEmpty())
        assertEquals("", LibraryAnnotationDeleteResult().id)
        assertNull(LibraryAnnotationDeleteResult().deletedAt)
        assertEquals(1, LibraryAnnotationDeleteResult().rev)
        assertEquals(0, LibraryAnnotationsClearResult().removed)
    }

    @Test
    fun saveAnnotationDefaultsResponseWhenDataMissing() = runTest {
        val http = HttpClient(MockEngine { request ->
            respond("""{"code":0,"msg":"ok","data":null}""", HttpStatusCode.OK, jsonHeaders)
        })
        val anchor = buildJsonObject { put("x", 0.25); put("y", 0.75) }
        val saved = LibraryApi.saveAnnotation(
            baseUrl, "tok", "an7", "li2", "sha-2", AnnotationKinds.NOTE, 3, anchor,
            note = "memo", httpClient = http,
        )
        assertEquals("an7", saved.id)
        assertEquals("li2", saved.fileId)
        assertEquals("sha-2", saved.sha256)
        assertEquals("note", saved.kind)
        assertEquals(3, saved.pageIndex)
        assertEquals(anchor, saved.anchor)
        assertEquals("memo", saved.note)
        assertEquals(1, saved.rev)
    }
}

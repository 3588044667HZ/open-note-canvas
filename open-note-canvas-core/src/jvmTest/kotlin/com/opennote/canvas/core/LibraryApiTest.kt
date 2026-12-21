package com.opennote.canvas.core

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryApiTest {

    private val baseUrl = "http://test.local"

    @Test
    fun pingReturnsDataElement() = runTest {
        var auth: String? = null
        val http = HttpClient(MockEngine { request ->
            auth = request.headers[HttpHeaders.Authorization]
            assertEquals("/api/library/ping", request.url.encodedPath)
            assertEquals(HttpMethod.Get, request.method)
            respond("""{"code":0,"msg":"ok","data":{"plugin":"library","version":"0.1.0"}}""", HttpStatusCode.OK, jsonHeaders)
        })
        val data = LibraryApi.ping(baseUrl, "tok-1", http)
        assertEquals("Bearer tok-1", auth)
        assertEquals("library", data.jsonObject["plugin"]!!.jsonPrimitive.content)
        assertEquals("0.1.0", data.jsonObject["version"]!!.jsonPrimitive.content)
    }

    @Test
    fun listParsesDtosAndIgnoresUnknownFields() = runTest {
        var auth: String? = null
        var query: Map<String, String> = emptyMap()
        val http = HttpClient(MockEngine { request ->
            auth = request.headers[HttpHeaders.Authorization]
            assertEquals("/api/library/list", request.url.encodedPath)
            assertEquals(HttpMethod.Get, request.method)
            query = request.url.parameters.entries().associate { it.key to it.value.first() }
            respond(
                """{"code":0,"msg":"ok","data":{
                    "folder":{"id":"lf1","parentId":null,"name":"Docs","createdAt":"2026-01-01","updatedAt":"2026-01-02","deletedAt":null,"extraField":"ignored"},
                    "breadcrumb":[{"id":"lf0","name":"Root"},{"id":"lf1","name":"Docs"}],
                    "folders":[{"id":"lf2","parentId":"lf1","name":"Sub","fileCount":3,"folderCount":1,"path":"Docs / Sub","unknown":42}],
                    "files":[{"id":"li1","folderId":"lf1","name":"a.pdf","ext":"pdf","mime":"application/pdf","size":1234,
                        "sha256":"abc","fileRef":"ref1","originalName":"a.pdf","pageCount":2,"textStatus":"ready",
                        "favorite":true,"openedAt":"2026-01-03","rev":4,"previewKind":"pdf",
                        "createdAt":"2026-01-01","updatedAt":"2026-01-02","deletedAt":null,"serverOnly":"x"}],
                    "extraTopLevel":true
                }}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        })
        val res = LibraryApi.list(baseUrl + "/", "tok", folderId = "lf1", httpClient = http)
        assertEquals("Bearer tok", auth)
        assertEquals("lf1", query["folderId"])
        val folder = res.folder!!
        assertEquals("lf1", folder.id)
        assertNull(folder.parentId)
        assertEquals("Docs", folder.name)
        assertEquals(2, res.breadcrumb.size)
        assertEquals("lf0", res.breadcrumb[0].id)
        assertEquals("Root", res.breadcrumb[0].name)
        assertEquals("lf1", res.breadcrumb[1].id)
        val sub = res.folders.single()
        assertEquals("lf2", sub.id)
        assertEquals("lf1", sub.parentId)
        assertEquals(3, sub.fileCount)
        assertEquals(1, sub.folderCount)
        assertEquals("Docs / Sub", sub.path)
        val file = res.files.single()
        assertEquals("li1", file.id)
        assertEquals("lf1", file.folderId)
        assertEquals("a.pdf", file.name)
        assertEquals("pdf", file.ext)
        assertEquals("application/pdf", file.mime)
        assertEquals(1234L, file.size)
        assertEquals("ref1", file.fileRef)
        assertEquals(2, file.pageCount)
        assertEquals("ready", file.textStatus)
        assertTrue(file.favorite)
        assertEquals("2026-01-03", file.openedAt)
        assertEquals(4, file.rev)
        assertEquals("pdf", file.previewKind)
        assertNull(file.folderPath)
        assertNull(file.excerpt)
    }

    @Test
    fun listRootOmitsFolderIdAndDefaultsMissingData() = runTest {
        var query: Map<String, String> = emptyMap()
        val http = HttpClient(MockEngine { request ->
            query = request.url.parameters.entries().associate { it.key to it.value.first() }
            respond("""{"code":0,"msg":"ok","data":{"folder":null,"breadcrumb":[],"folders":[],"files":[]}}""", HttpStatusCode.OK, jsonHeaders)
        })
        val res = LibraryApi.list(baseUrl, "tok", folderId = "", httpClient = http)
        assertFalse(query.containsKey("folderId"))
        assertNull(res.folder)
        assertTrue(res.breadcrumb.isEmpty())
        assertTrue(res.folders.isEmpty())
        assertTrue(res.files.isEmpty())
    }

    @Test
    fun foldersFavoritesRecentTrashParsing() = runTest {
        val paths = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            paths.add(path)
            when (path) {
                "/api/library/folders" -> respond(
                    """{"code":0,"msg":"ok","data":{"folders":[{"id":"lf1","parentId":null,"name":"Root A"},{"id":"lf2","parentId":"lf1","name":"B"}]}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                "/api/library/favorites" -> respond(
                    """{"code":0,"msg":"ok","data":{"files":[{"id":"li1","name":"fav.txt","ext":"txt","favorite":true}]}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                "/api/library/recent" -> respond(
                    """{"code":0,"msg":"ok","data":{"files":[{"id":"li2","name":"recent.pdf","previewKind":"pdf","openedAt":"2026-02-01"}]}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                "/api/library/trash" -> respond(
                    """{"code":0,"msg":"ok","data":{"items":[
                        {"id":"tg1","type":"folder","name":"Old","deletedAt":"2026-02-01","remainDays":29,"size":2048,"itemCount":3,"fileCount":2,"folderCount":1,"extra":1},
                        {"id":"tg2","type":"file","name":"x.txt","deletedAt":"2026-02-02","remainDays":28,"size":10,"itemCount":1,"fileCount":1,"folderCount":0}
                    ]}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                else -> respond("""{"code":10404,"msg":"not found","data":null}""", HttpStatusCode.NotFound, jsonHeaders)
            }
        })
        val folders = LibraryApi.folders(baseUrl, "tok", http)
        assertEquals(listOf("lf1", "lf2"), folders.map { it.id })
        assertEquals("lf1", folders[1].parentId)

        val favs = LibraryApi.favorites(baseUrl, "tok", http)
        assertEquals("li1", favs.single().id)
        assertTrue(favs.single().favorite)

        val recent = LibraryApi.recent(baseUrl, "tok", http)
        assertEquals("li2", recent.single().id)
        assertEquals("2026-02-01", recent.single().openedAt)

        val trash = LibraryApi.trash(baseUrl, "tok", http)
        assertEquals(2, trash.size)
        val t0 = trash[0]
        assertEquals("tg1", t0.id)
        assertEquals("folder", t0.type)
        assertTrue(t0.isFolder)
        assertEquals(29, t0.remainDays)
        assertEquals(2048L, t0.size)
        assertEquals(3, t0.itemCount)
        assertEquals(2, t0.fileCount)
        assertEquals(1, t0.folderCount)
        assertFalse(trash[1].isFolder)
        assertEquals(
            listOf("/api/library/folders", "/api/library/favorites", "/api/library/recent", "/api/library/trash"),
            paths,
        )
    }

    @Test
    fun createFolderSendsParentIdNull() = runTest {
        val bodies = mutableListOf<JsonObject>()
        val http = HttpClient(MockEngine { request ->
            assertEquals("/api/library/folders", request.url.encodedPath)
            assertEquals(HttpMethod.Post, request.method)
            bodies.add(CanvasJson.parseToJsonElement(request.bodyText()).jsonObject)
            respond(
                """{"code":0,"msg":"ok","data":{"id":"lf9","parentId":null,"name":"New","createdAt":"t1","updatedAt":"t1"}}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        })
        val created = LibraryApi.createFolder(baseUrl, "tok", "New", null, http)
        val body = bodies.single()
        assertEquals("New", body["name"]!!.jsonPrimitive.content)
        assertTrue(body.containsKey("parentId"))
        assertEquals(JsonNull, body["parentId"])
        assertEquals("lf9", created.id)
        assertEquals("New", created.name)
    }

    @Test
    fun createFolderSendsParentIdValue() = runTest {
        var body: JsonObject? = null
        val http = HttpClient(MockEngine { request ->
            body = CanvasJson.parseToJsonElement(request.bodyText()).jsonObject
            respond("""{"code":0,"msg":"ok","data":{"id":"lf10","parentId":"lf1","name":"Sub"}}""", HttpStatusCode.OK, jsonHeaders)
        })
        val created = LibraryApi.createFolder(baseUrl, "tok", "Sub", parentId = "lf1", httpClient = http)
        assertEquals("lf1", body!!["parentId"]!!.jsonPrimitive.content)
        assertEquals("lf1", created.parentId)
    }

    @Test
    fun updateFolderNameAndChangeParentNull() = runTest {
        val bodies = mutableListOf<Pair<String, JsonObject>>()
        val http = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Put, request.method)
            bodies.add(request.url.encodedPath to CanvasJson.parseToJsonElement(request.bodyText()).jsonObject)
            respond(
                """{"code":0,"msg":"ok","data":{"id":"lf1","parentId":null,"name":"Renamed","updatedAt":"t2"}}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        })
        LibraryApi.updateFolder(baseUrl, "tok", "lf1", name = "Renamed", httpClient = http)
        LibraryApi.updateFolder(baseUrl, "tok", "lf1", parentId = null, changeParent = true, httpClient = http)
        LibraryApi.updateFolder(baseUrl, "tok", "lf1", name = "Moved", parentId = "lf2", changeParent = true, httpClient = http)
        assertEquals("/api/library/folders/lf1", bodies[0].first)
        assertEquals(setOf("name"), bodies[0].second.keys)
        assertEquals("Renamed", bodies[0].second["name"]!!.jsonPrimitive.content)
        assertEquals(setOf("parentId"), bodies[1].second.keys)
        assertTrue(bodies[1].second.containsKey("parentId"))
        assertEquals(JsonNull, bodies[1].second["parentId"])
        assertEquals("lf2", bodies[2].second["parentId"]!!.jsonPrimitive.content)
        assertEquals("Moved", bodies[2].second["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun updateFileSendsFolderIdNullAndOtherFields() = runTest {
        val bodies = mutableListOf<Pair<String, JsonObject>>()
        val http = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Put, request.method)
            bodies.add(request.url.encodedPath to CanvasJson.parseToJsonElement(request.bodyText()).jsonObject)
            respond(
                """{"code":0,"msg":"ok","data":{"id":"li1","folderId":null,"name":"b.pdf","favorite":false,"rev":5}}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        })
        val moved = LibraryApi.updateFile(baseUrl, "tok", "li1", folderId = null, changeFolder = true, httpClient = http)
        assertEquals("/api/library/files/li1", bodies[0].first)
        assertTrue(bodies[0].second.containsKey("folderId"))
        assertEquals(JsonNull, bodies[0].second["folderId"])
        assertEquals(setOf("folderId"), bodies[0].second.keys)
        assertNull(moved.folderId)
        assertEquals(5, moved.rev)

        LibraryApi.updateFile(
            baseUrl,
            "tok",
            "li1",
            name = "b.pdf",
            favorite = true,
            folderId = "lf2",
            changeFolder = true,
            rev = 5,
            httpClient = http,
        )
        val second = bodies[1].second
        assertEquals("b.pdf", second["name"]!!.jsonPrimitive.content)
        assertTrue(second["favorite"]!!.jsonPrimitive.boolean)
        assertEquals("lf2", second["folderId"]!!.jsonPrimitive.content)
        assertEquals(5, second["rev"]!!.jsonPrimitive.int)

        LibraryApi.updateFile(baseUrl, "tok", "li1", favorite = false, folderId = "ignored", changeFolder = false, httpClient = http)
        assertEquals(setOf("favorite"), bodies[2].second.keys)
    }

    @Test
    fun uploadInitCreateNormalAndInstant() = runTest {
        val bodies = mutableListOf<JsonObject>()
        val http = HttpClient(MockEngine { request ->
            assertEquals("/api/library/upload/init", request.url.encodedPath)
            assertEquals(HttpMethod.Post, request.method)
            val body = CanvasJson.parseToJsonElement(request.bodyText()).jsonObject
            bodies.add(body)
            if (body.containsKey("sha256")) {
                respond(
                    """{"code":0,"msg":"ok","data":{"exists":true,"instant":true,"file":{"id":"li99","folderId":null,"name":"dup.pdf","ext":"pdf","size":10,"rev":1,"previewKind":"pdf","sha256":"${body["sha256"]!!.jsonPrimitive.content}"}}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
            } else {
                respond(
                    """{"code":0,"msg":"ok","data":{"exists":false,"uploadId":"up1","chunkSize":4194304,"totalChunks":2,"haveBlocks":[]}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
            }
        })
        val normal = LibraryApi.uploadInitCreate(baseUrl, "tok", "lf1", "a.pdf", 5_000_000L, httpClient = http)
        assertFalse(normal.exists)
        assertFalse(normal.instant)
        assertEquals("up1", normal.uploadId)
        assertEquals(4194304, normal.chunkSize)
        assertEquals(2, normal.totalChunks)
        assertTrue(normal.haveBlocks.isEmpty())
        assertNull(normal.file)
        val req1 = bodies[0]
        assertEquals("create", req1["mode"]!!.jsonPrimitive.content)
        assertEquals("lf1", req1["folderId"]!!.jsonPrimitive.content)
        assertEquals("a.pdf", req1["name"]!!.jsonPrimitive.content)
        assertEquals(5_000_000L, req1["totalSize"]!!.jsonPrimitive.long)
        assertFalse(req1.containsKey("sha256"))

        val instant = LibraryApi.uploadInitCreate(
            baseUrl,
            "tok",
            null,
            "dup.pdf",
            10L,
            sha256 = "a".repeat(64),
            httpClient = http,
        )
        assertTrue(instant.exists)
        assertTrue(instant.instant)
        assertNull(instant.uploadId)
        assertEquals(4 * 1024 * 1024, instant.chunkSize)
        assertEquals("li99", instant.file!!.id)
        assertEquals("dup.pdf", instant.file!!.name)
        val req2 = bodies[1]
        assertTrue(req2.containsKey("folderId"))
        assertEquals(JsonNull, req2["folderId"])
        assertEquals("a".repeat(64), req2["sha256"]!!.jsonPrimitive.content)
    }

    @Test
    fun uploadInitReplaceAndResume() = runTest {
        val bodies = mutableListOf<JsonObject>()
        val http = HttpClient(MockEngine { request ->
            assertEquals("/api/library/upload/init", request.url.encodedPath)
            val body = CanvasJson.parseToJsonElement(request.bodyText()).jsonObject
            bodies.add(body)
            if (body.containsKey("uploadId")) {
                respond(
                    """{"code":0,"msg":"ok","data":{"exists":false,"uploadId":"up5","chunkSize":4194304,"totalChunks":3,"haveBlocks":[0,2]}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
            } else {
                respond(
                    """{"code":0,"msg":"ok","data":{"exists":false,"uploadId":"up6","chunkSize":4194304,"totalChunks":1,"haveBlocks":[]}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
            }
        })
        val replace = LibraryApi.uploadInitReplace(
            baseUrl,
            "tok",
            fileId = "li7",
            totalSize = 100L,
            rev = 3,
            sha256 = "b".repeat(64),
            httpClient = http,
        )
        assertEquals("replace", bodies[0]["mode"]!!.jsonPrimitive.content)
        assertEquals("li7", bodies[0]["fileId"]!!.jsonPrimitive.content)
        assertEquals(100L, bodies[0]["totalSize"]!!.jsonPrimitive.long)
        assertEquals(3, bodies[0]["rev"]!!.jsonPrimitive.int)
        assertEquals("b".repeat(64), bodies[0]["sha256"]!!.jsonPrimitive.content)
        assertFalse(replace.exists)
        assertEquals("up6", replace.uploadId)
        assertEquals(1, replace.totalChunks)

        LibraryApi.uploadInitReplace(baseUrl, "tok", fileId = "li7", totalSize = 100L, httpClient = http)
        assertFalse(bodies[1].containsKey("rev"))
        assertFalse(bodies[1].containsKey("sha256"))

        val resumed = LibraryApi.uploadResume(baseUrl, "tok", "up5", http)
        assertEquals(setOf("uploadId"), bodies[2].keys)
        assertEquals("up5", bodies[2]["uploadId"]!!.jsonPrimitive.content)
        assertEquals(listOf(0, 2), resumed.haveBlocks)
        assertEquals(3, resumed.totalChunks)
        assertEquals(4194304, resumed.chunkSize)
    }

    @Test
    fun uploadChunkPathContentTypeAndCrcHeader() = runTest {
        val requests = mutableListOf<Triple<String, String?, ByteArray>>()
        val http = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Put, request.method)
            requests.add(
                Triple(
                    request.url.encodedPath,
                    request.body.contentType?.toString(),
                    request.bodyBytes(),
                )
            )
            val crc = request.headers["X-Chunk-CRC32"]
            if (crc == "badcrc") {
                respond("""{"code":10418,"msg":"Chunk CRC32 mismatch","data":null}""", HttpStatusCode.BadRequest, jsonHeaders)
            } else {
                respond("""{"code":0,"msg":"ok","data":{"uploadId":"up1","seq":1,"received":2}}""", HttpStatusCode.OK, jsonHeaders)
            }
        })
        val bytes = "hello-chunk".encodeToByteArray()
        val crc = crc32Hex(bytes)
        LibraryApi.uploadChunk(baseUrl, "tok", "up1", 1, bytes, crc32 = crc, httpClient = http)
        assertEquals("/api/library/upload/up1/1", requests[0].first)
        assertEquals("application/octet-stream", requests[0].second)
        assertContentEquals(bytes, requests[0].third)

        var crcHeader: String? = "unset"
        var contentType: String? = null
        val http2 = HttpClient(MockEngine { request ->
            crcHeader = request.headers["X-Chunk-CRC32"]
            contentType = request.body.contentType?.toString()
            respond("""{"code":0,"msg":"ok","data":{"uploadId":"up1","seq":0,"received":1}}""", HttpStatusCode.OK, jsonHeaders)
        })
        LibraryApi.uploadChunk(baseUrl, "tok", "up1", 0, bytes, httpClient = http2)
        assertNull(crcHeader)
        assertEquals("application/octet-stream", contentType)

        val ex = assertFailsWith<ApiException> {
            LibraryApi.uploadChunk(baseUrl, "tok", "up1", 1, bytes, crc32 = "badcrc", httpClient = http)
        }
        assertEquals(10418, ex.code)
        assertEquals(400, ex.httpStatus)
        assertEquals("Chunk CRC32 mismatch", ex.message)
    }

    @Test
    fun uploadCompleteAndOpenFile() = runTest {
        val bodies = mutableMapOf<String, JsonObject>()
        val methods = mutableMapOf<String, HttpMethod>()
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            methods[path] = request.method
            bodies[path] = CanvasJson.parseToJsonElement(request.bodyText()).jsonObject
            when (path) {
                "/api/library/upload/complete" -> respond(
                    """{"code":0,"msg":"ok","data":{"id":"li1","folderId":"lf1","name":"a.pdf","ext":"pdf","size":10,"favorite":false,"rev":1,"previewKind":"pdf","textStatus":"pending"}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                "/api/library/files/li1/open" -> respond(
                    """{"code":0,"msg":"ok","data":{"id":"li1","openedAt":"2026-03-01T00:00:00Z"}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                else -> respond("""{"code":10404,"msg":"not found","data":null}""", HttpStatusCode.NotFound, jsonHeaders)
            }
        })
        val file = LibraryApi.uploadComplete(baseUrl, "tok", "up1", http)
        assertEquals("up1", bodies["/api/library/upload/complete"]!!["uploadId"]!!.jsonPrimitive.content)
        assertEquals(HttpMethod.Post, methods["/api/library/upload/complete"])
        assertEquals("li1", file.id)
        assertEquals("a.pdf", file.name)
        assertEquals("lf1", file.folderId)

        val opened = LibraryApi.openFile(baseUrl, "tok", "li1", http)
        assertEquals(HttpMethod.Post, methods["/api/library/files/li1/open"])
        assertEquals("li1", opened.id)
        assertEquals("2026-03-01T00:00:00Z", opened.openedAt)
    }

    @Test
    fun content401ThrowsApiException10401() = runTest {
        val http = HttpClient(MockEngine { request ->
            assertEquals("/api/library/files/li1/content", request.url.encodedPath)
            assertEquals(HttpMethod.Get, request.method)
            respond("""{"code":10401,"msg":"未配对","data":null}""", HttpStatusCode.Unauthorized, jsonHeaders)
        })
        val ex = assertFailsWith<ApiException> {
            LibraryApi.content(baseUrl, "bad-token", "li1", httpClient = http)
        }
        assertEquals(10401, ex.code)
        assertEquals(401, ex.httpStatus)
        assertEquals("未配对", ex.message)
    }

    @Test
    fun contentBare401StillMapsTo10401And404PropagatesMsg() = runTest {
        var mode = "bare401"
        val http = HttpClient(MockEngine { request ->
            when (mode) {
                "bare401" -> respond("Unauthorized", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.ContentType, "text/plain"))
                else -> respond("""{"code":10404,"msg":"File not found","data":null}""", HttpStatusCode.NotFound, jsonHeaders)
            }
        })
        val ex401 = assertFailsWith<ApiException> {
            LibraryApi.content(baseUrl, "tok", "missing", httpClient = http)
        }
        assertEquals(10401, ex401.code)
        assertEquals(401, ex401.httpStatus)

        mode = "404"
        val ex404 = assertFailsWith<ApiException> {
            LibraryApi.contentBytes(baseUrl, "tok", "missing", httpClient = http)
        }
        assertEquals(10404, ex404.code)
        assertEquals(404, ex404.httpStatus)
        assertEquals("File not found", ex404.message)
    }

    @Test
    fun contentBytesSuccessAndDownloadParam() = runTest {
        val payload = "%PDF-1.4 fake bytes".encodeToByteArray()
        val downloads = mutableListOf<String?>()
        val http = HttpClient(MockEngine { request ->
            assertEquals("/api/library/files/li1/content", request.url.encodedPath)
            downloads.add(request.url.parameters["download"])
            respond(
                payload,
                HttpStatusCode.OK,
                headersOf(
                    HttpHeaders.ContentType to listOf("application/pdf"),
                    HttpHeaders.ContentDisposition to listOf("inline; filename=\"a.pdf\""),
                ),
            )
        })
        val response = LibraryApi.content(baseUrl, "tok", "li1", httpClient = http)
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("application/pdf", response.headers[HttpHeaders.ContentType])
        val raw = response.body<ByteArray>()
        assertContentEquals(payload, raw)
        assertNull(downloads[0])

        val bytes = LibraryApi.contentBytes(baseUrl, "tok", "li1", download = true, httpClient = http)
        assertContentEquals(payload, bytes)
        assertEquals("1", downloads[1])
    }

    @Test
    fun errorMsgPropagatesOnCreateFolderConflict() = runTest {
        val http = HttpClient(MockEngine { request ->
            respond("""{"code":409,"msg":"Name already exists","data":null}""", HttpStatusCode.Conflict, jsonHeaders)
        })
        val ex = assertFailsWith<ApiException> {
            LibraryApi.createFolder(baseUrl, "tok", "Dup", null, http)
        }
        assertEquals(409, ex.code)
        assertEquals(409, ex.httpStatus)
        assertEquals("Name already exists", ex.message)
    }

    @Test
    fun deleteOpsSearchTrashOps() = runTest {
        val calls = mutableListOf<Triple<String, HttpMethod, JsonObject?>>()
        val searchQuery = mutableMapOf<String, String>()
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            val method = request.method
            val text = if (method == HttpMethod.Get) "" else request.bodyText()
            val body = if (text.isBlank()) null else CanvasJson.parseToJsonElement(text).jsonObject
            calls.add(Triple(path, method, body))
            when {
                path == "/api/library/folders/lf1" && method == HttpMethod.Delete -> respond(
                    """{"code":0,"msg":"ok","data":{"id":"lf1","deletedAt":"t1","trashGroupId":"tg1"}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                path == "/api/library/files/li1" && method == HttpMethod.Delete -> respond(
                    """{"code":0,"msg":"ok","data":{"id":"li1","deletedAt":"t2","trashGroupId":"tg2"}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                path == "/api/library/search" -> {
                    request.url.parameters.entries().forEach { searchQuery[it.key] = it.value.first() }
                    respond(
                        """{"code":0,"msg":"ok","data":{"query":"report","files":[{"id":"li3","name":"report.pdf","folderId":"lf2","folderPath":"Docs / Sub","excerpt":"...report..."}],"folders":[{"id":"lf2","name":"Report","path":"Docs / Report"}]}}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                }
                path == "/api/library/trash/restore" -> respond(
                    """{"code":0,"msg":"ok","data":{"id":"tg2","type":"file","name":"report.pdf","parentId":null}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                path == "/api/library/trash/tg2" && method == HttpMethod.Delete -> respond(
                    """{"code":0,"msg":"ok","data":{"id":"tg2","type":"file","releasedFiles":0}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                path == "/api/library/trash/empty" -> respond(
                    """{"code":0,"msg":"ok","data":{"removed":3}}""",
                    HttpStatusCode.OK,
                    jsonHeaders,
                )
                else -> respond("""{"code":10404,"msg":"not found","data":null}""", HttpStatusCode.NotFound, jsonHeaders)
            }
        })

        val delFolder = LibraryApi.deleteFolder(baseUrl, "tok", "lf1", http)
        assertEquals("lf1", delFolder.id)
        assertEquals("tg1", delFolder.trashGroupId)
        assertEquals("t1", delFolder.deletedAt)

        val delFile = LibraryApi.deleteFile(baseUrl, "tok", "li1", http)
        assertEquals("tg2", delFile.trashGroupId)

        val search = LibraryApi.search(baseUrl, "tok", "report", limit = 20, httpClient = http)
        assertEquals("report", searchQuery["q"])
        assertEquals("20", searchQuery["limit"])
        assertEquals("report", search.query)
        val hit = search.files.single()
        assertEquals("li3", hit.id)
        assertEquals("Docs / Sub", hit.folderPath)
        assertEquals("...report...", hit.excerpt)
        assertEquals("Docs / Report", search.folders.single().path)

        val callsBeforeEmptySearch = calls.size
        val emptySearch = LibraryApi.search(baseUrl, "tok", "   ", httpClient = http)
        assertEquals("   ", emptySearch.query)
        assertTrue(emptySearch.files.isEmpty())
        assertTrue(emptySearch.folders.isEmpty())
        assertEquals(callsBeforeEmptySearch, calls.size)

        val restored = LibraryApi.trashRestore(baseUrl, "tok", "tg2", http)
        val restoreCall = calls.first { it.first == "/api/library/trash/restore" }
        assertEquals(HttpMethod.Post, restoreCall.second)
        assertEquals("tg2", restoreCall.third!!["id"]!!.jsonPrimitive.content)
        assertEquals("file", restored.type)
        assertEquals("report.pdf", restored.name)
        assertNull(restored.parentId)

        val purged = LibraryApi.trashDelete(baseUrl, "tok", "tg2", http)
        assertEquals("tg2", purged.id)
        assertEquals("file", purged.type)
        assertEquals(0, purged.releasedFiles)

        val emptied = LibraryApi.trashEmpty(baseUrl, "tok", http)
        assertEquals(3, emptied.removed)
        val emptyCall = calls.first { it.first == "/api/library/trash/empty" }
        assertEquals(HttpMethod.Post, emptyCall.second)

        assertEquals(
            listOf(
                "/api/library/folders/lf1" to HttpMethod.Delete,
                "/api/library/files/li1" to HttpMethod.Delete,
                "/api/library/search" to HttpMethod.Get,
                "/api/library/trash/restore" to HttpMethod.Post,
                "/api/library/trash/tg2" to HttpMethod.Delete,
                "/api/library/trash/empty" to HttpMethod.Post,
            ),
            calls.map { it.first to it.second },
        )
    }

    @Test
    fun modelHelpersAndLimits() {
        assertEquals(500L * 1024 * 1024, LibraryLimits.MAX_FILE_BYTES)
        assertEquals(4 * 1024 * 1024, LibraryLimits.CHUNK_SIZE)
        assertEquals(50L * 1024 * 1024, LibraryLimits.MAX_PREVIEW_BYTES)
        assertEquals(setOf("doc", "docx", "ppt", "pptx", "pdf", "txt", "md", "markdown"), LibraryLimits.ALLOWED_EXTS)

        assertEquals("pdf", libraryExtOf("A.PDF"))
        assertEquals("markdown", libraryExtOf("a.b.Markdown"))
        assertEquals("", libraryExtOf("README"))
        assertEquals("", libraryExtOf(""))
        assertEquals("", libraryExtOf("trailing."))
        assertEquals("", libraryExtOf(".hidden"))

        val docxByExt = LibraryFile(name = "report", ext = ".DOCX", previewKind = "download")
        assertTrue(docxByExt.isWordDocx)
        assertEquals("word", docxByExt.effectivePreviewKind)
        assertTrue(docxByExt.canPreview)

        val docxByName = LibraryFile(name = "Thesis.DOCX", ext = "", previewKind = "download")
        assertTrue(docxByName.isWordDocx)
        assertTrue(docxByName.canPreview)

        val docxByPreviewKind = LibraryFile(name = "x", ext = "doc", previewKind = "word")
        assertTrue(docxByPreviewKind.isWordDocx)
        assertTrue(docxByPreviewKind.canPreview)

        val pdf = LibraryFile(name = "a.pdf", ext = "pdf", previewKind = "pdf")
        assertFalse(pdf.isWordDocx)
        assertEquals("pdf", pdf.effectivePreviewKind)
        assertTrue(pdf.canPreview)

        val txt = LibraryFile(name = "a.txt", ext = "txt", previewKind = "text")
        assertTrue(txt.canPreview)
        val md = LibraryFile(name = "a.md", ext = "md", previewKind = "markdown")
        assertTrue(md.canPreview)

        val doc = LibraryFile(name = "a.doc", ext = "doc", previewKind = "download")
        assertFalse(doc.isWordDocx)
        assertEquals("download", doc.effectivePreviewKind)
        assertFalse(doc.canPreview)

        val ppt = LibraryFile(name = "a.ppt", ext = "ppt", previewKind = "download")
        assertFalse(ppt.isPptx)
        assertFalse(ppt.canPreview)
        val pptx = LibraryFile(name = "a.pptx", ext = "pptx", previewKind = "download")
        assertTrue(pptx.isPptx)
        assertEquals("pptx", pptx.effectivePreviewKind)
        assertTrue(pptx.canPreview)
        val pptxByName = LibraryFile(name = "Slides.PPTX", ext = "", previewKind = "download")
        assertTrue(pptxByName.isPptx)
        assertTrue(pptxByName.canPreview)
        val pptxByPreviewKind = LibraryFile(name = "x", ext = "", previewKind = "pptx")
        assertTrue(pptxByPreviewKind.isPptx)
        assertTrue(pptxByPreviewKind.canPreview)

        assertTrue(LibraryTrashItem(type = "folder").isFolder)
        assertTrue(LibraryTrashItem(type = "FOLDER").isFolder)
        assertFalse(LibraryTrashItem(type = "file").isFolder)
        assertFalse(LibraryTrashItem().isFolder)

        val defaults = LibraryFile()
        assertEquals(1, defaults.rev)
        assertEquals("download", defaults.previewKind)
        assertEquals(0L, defaults.size)
        assertFalse(defaults.favorite)
        assertNull(defaults.deletedAt)
        assertEquals(4 * 1024 * 1024, LibraryUploadInit().chunkSize)
        assertNull(LibraryFolder().parentId)
    }
}

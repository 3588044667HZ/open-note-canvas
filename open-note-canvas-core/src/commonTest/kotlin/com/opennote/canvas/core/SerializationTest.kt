package com.opennote.canvas.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SerializationTest {

    private val sampleObject = CanvasObject(
        id = "obj-1",
        kind = ObjectKind.IMAGE,
        layerId = "ink",
        z = "12.5",
        rect = RectI(0, 0, 600000, 400000),
        rotationMilliDegree = 0,
        asset = AssetRef("abc123", "image/png", 1024, 2400, 1600, 300),
        payloadJson = """{"flipX":false}""",
        revision = Revision(42, "android-1"),
        deleted = false,
    )

    @Test
    fun modelRoundtrip() {
        val notebook = CanvasNotebook(
            id = "nb-1",
            title = "Notebook",
            sections = listOf(
                CanvasSection(
                    id = "sec-1",
                    canvasId = "nb-1",
                    title = "Section",
                    orderKey = "a0",
                    pages = listOf(
                        CanvasPage(
                            id = "page-1",
                            sectionId = "sec-1",
                            title = "Page 1",
                            orderKey = "a0",
                            width = 210000,
                            height = 297000,
                            objects = listOf(sampleObject),
                            revision = Revision(5, "android-1"),
                        )
                    ),
                    revision = Revision(2, "android-1"),
                )
            ),
            revision = Revision(1, "android-1"),
        )
        val json = notebook.toJson()
        val decoded = json.fromJson<CanvasNotebook>()
        assertEquals(notebook, decoded)
        assertEquals(notebook, notebook.toJsonString().fromJson<CanvasNotebook>())
    }

    @Test
    fun canvasObjectUsesSpecFieldNames() {
        val json = CanvasJson.parseToJsonElement(sampleObject.toJson()).jsonObject
        assertEquals("image", json["type"]!!.jsonPrimitive.content)
        assertEquals("42", json["rev"]!!.jsonObject["clock"]!!.jsonPrimitive.content)
        assertEquals("android-1", json["rev"]!!.jsonObject["deviceId"]!!.jsonPrimitive.content)
        assertEquals("12.5", json["z"]!!.jsonPrimitive.content)
        assertEquals("obj-1", json["id"]!!.jsonPrimitive.content)
        assertNotNull(json["rotation"])
        assertEquals(sampleObject, CanvasObject.fromJson(sampleObject.toJson()))
    }

    @Test
    fun objectKindWireNames() {
        assertEquals("pdf_annotation", ObjectKind.PDF_ANNOTATION.wireName())
        assertEquals(ObjectKind.PDF_ANNOTATION, ObjectKind.fromWire("pdf_annotation"))
        assertEquals(ObjectKind.STROKE, ObjectKind.fromWire("STROKE"))
        assertEquals(
            ObjectKind.STROKE,
            CanvasJson.decodeFromString(ObjectKind.serializer(), CanvasJson.encodeToString(ObjectKind.serializer(), ObjectKind.STROKE)),
        )
        assertEquals("\"image\"", CanvasJson.encodeToString(ObjectKind.serializer(), ObjectKind.IMAGE))
    }

    @Test
    fun canvasOpWireShapeMatchesSpec002() {
        val payload = OpPayloads.putBlock(sampleObject, "page-1")
        val op = CanvasOp(
            clientOpId = "client-1",
            canvasId = "nb-1",
            pageId = "page-1",
            type = OpType.PUT_BLOCK,
            clock = 42L,
            payloadJson = payload,
        )
        val json = CanvasJson.encodeToJsonElement(CanvasOp.serializer(), op).jsonObject
        assertEquals(setOf("clientOpId", "canvasId", "pageId", "type", "clock", "payload"), json.keys)
        assertEquals("client-1", json["clientOpId"]!!.jsonPrimitive.content)
        assertEquals("nb-1", json["canvasId"]!!.jsonPrimitive.content)
        assertEquals("page-1", json["pageId"]!!.jsonPrimitive.content)
        assertEquals("put_block", json["type"]!!.jsonPrimitive.content)
        assertEquals(42L, json["clock"]!!.jsonPrimitive.long)
        assertTrue(json["payload"] is JsonObject)
        assertFalse(json.containsKey("payloadJson"))

        val decoded = CanvasJson.decodeFromString(CanvasOp.serializer(), json.toString())
        assertEquals(op, decoded)
        assertEquals(sampleObject, OpPayloads.parseObject(decoded.payloadJson))

        val fromGenericApi = CanvasJson.decodeFromString<CanvasOp>(
            """{"clientOpId":"x","canvasId":"nb-1","pageId":null,"type":"put_block","clock":7,"payload":{"a":1}}"""
        )
        assertEquals("""{"a":1}""", fromGenericApi.payloadJson)
        assertEquals(null, fromGenericApi.pageId)

        // Page-level op without a pageId still serializes the pageId key as null.
        val noPage = CanvasOp("c2", "nb-1", null, OpType.RENAME_NOTEBOOK, 1, """{"title":"T"}""")
        val noPageJson = CanvasJson.encodeToJsonElement(CanvasOp.serializer(), noPage).jsonObject
        assertTrue(noPageJson.containsKey("pageId"))
    }

    @Test
    fun opsPushRequestUsesSpecWireNames() {
        val op = CanvasOp("client-1", "nb-1", "page-1", OpType.PUT_BLOCK, 42, OpPayloads.putBlock(sampleObject))
        val request = OpsPushRequest(deviceId = "android-1", ops = listOf(op))
        val json = CanvasJson.parseToJsonElement(CanvasJson.encodeToString(OpsPushRequest.serializer(), request)).jsonObject
        assertEquals(setOf("deviceId", "ops"), json.keys)
        assertEquals("android-1", json["deviceId"]!!.jsonPrimitive.content)
        assertEquals(1, (json["ops"] as kotlinx.serialization.json.JsonArray).size)
        assertTrue(json.toString().contains("\"payload\":{"))
    }

    @Test
    fun opsPushResponseRoundtrip() {
        val raw = """{"code":0,"msg":"ok","data":{"accepted":[{"clientOpId":"uuid","seq":101}],"serverSeq":101}}"""
        val envelope = CanvasJson.decodeFromString<ApiEnvelope<OpsPushResponse>>(raw)
        assertEquals(0, envelope.code)
        assertEquals(101L, envelope.data!!.serverSeq)
        assertEquals(listOf(AcceptedOp("uuid", 101)), envelope.data!!.accepted)

        val data = CanvasJson.parseToJsonElement(raw).jsonObject["data"]!!.jsonObject
        val decoded = CanvasJson.decodeFromJsonElement(OpsPushResponse.serializer(), data)
        assertEquals(101L, decoded.serverSeq)
        assertEquals("uuid", decoded.accepted.single().clientOpId)
    }

    @Test
    fun opsPullResponseAndServerOpWireShape() {
        val raw = """
            {"code":0,"data":{
              "ops":[{"seq":101,"deviceId":"android-1","type":"put_block","payload":{},
                      "canvasId":"nb-1","pageId":"page-1","clientOpId":"uuid","clock":42}],
              "nextSeq":101,"hasMore":false}}
        """.trimIndent()
        val envelope = CanvasJson.decodeFromString<ApiEnvelope<OpsPullResponse>>(raw)
        val data = envelope.data!!
        assertEquals(101L, data.nextSeq)
        assertFalse(data.hasMore)
        val op = data.ops.single()
        assertEquals(101L, op.seq)
        assertEquals("android-1", op.deviceId)
        assertEquals("put_block", op.type)
        assertEquals("{}", op.payloadJson)
        assertEquals("nb-1", op.canvasId)
        assertEquals("page-1", op.pageId)
        assertEquals("uuid", op.clientOpId)
        assertEquals(42L, op.clock)

        val reencoded = CanvasJson.encodeToJsonElement(ServerOp.serializer(), op).jsonObject
        assertEquals(101L, reencoded["seq"]!!.jsonPrimitive.long)
        assertEquals("android-1", reencoded["deviceId"]!!.jsonPrimitive.content)
        assertEquals("put_block", reencoded["type"]!!.jsonPrimitive.content)
        assertTrue(reencoded["payload"] is JsonObject)
        assertEquals("uuid", reencoded["clientOpId"]!!.jsonPrimitive.content)

        val minimal = ServerOp(seq = 7, deviceId = "desk", type = "rename_page", payloadJson = """{"title":"x"}""")
        val minimalJson = CanvasJson.encodeToJsonElement(ServerOp.serializer(), minimal).jsonObject
        assertEquals(setOf("seq", "deviceId", "type", "payload"), minimalJson.keys)
        assertEquals("rename_page", CanvasJson.decodeFromString(ServerOp.serializer(), minimalJson.toString()).type)
    }

    @Test
    fun syncProtocolConstants() {
        assertEquals("/api/canvas/ops", SyncProtocol.OPS)
        assertEquals(200, SyncProtocol.MAX_OPS_PER_PUSH)
        assertEquals(1000, SyncProtocol.MAX_OPS_PER_PULL)
        assertEquals("/api/devices/pair", SyncProtocol.PAIR)
    }
}

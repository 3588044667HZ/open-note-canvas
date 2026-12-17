package com.opennote.canvas.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Canonical op type names (SPEC-002 / SPEC-001). */
object OpType {
    const val PUT_BLOCK = "put_block"
    const val DELETE_BLOCK = "delete_block"
    const val UPSERT_BLOCK = "upsert_block"
    const val PUT_OBJECT = "put_object"
    const val SAVE_OBJECT = "save_object"
    const val DELETE_OBJECT = "delete_object"

    const val CREATE_PAGE = "create_page"
    const val PUT_PAGE = "put_page"
    const val RENAME_PAGE = "rename_page"
    const val ORDER_PAGE = "order_page"
    const val DELETE_PAGE = "delete_page"
    const val SET_BACKGROUND = "set_background"
    const val PAGE_BACKGROUND = "page_background"

    const val CREATE_SECTION = "create_section"
    const val PUT_SECTION = "put_section"
    const val RENAME_SECTION = "rename_section"
    const val ORDER_SECTION = "order_section"
    const val DELETE_SECTION = "delete_section"

    const val CREATE_CANVAS = "create_canvas"
    const val CREATE_NOTEBOOK = "create_notebook"
    const val PUT_CANVAS = "put_canvas"
    const val RENAME_CANVAS = "rename_canvas"
    const val RENAME_NOTEBOOK = "rename_notebook"
    const val ORDER_CANVAS = "order_canvas"
    const val ORDER_NOTEBOOK = "order_notebook"
    const val DELETE_CANVAS = "delete_canvas"
    const val DELETE_NOTEBOOK = "delete_notebook"
}

/**
 * A locally created operation. Serializes to the SPEC-002 wire shape:
 * `{clientOpId, canvasId, pageId, type, clock, payload}` where payload is a JSON object.
 * The Kotlin field [payloadJson] keeps backwards compatibility with the skeleton.
 */
@Serializable(with = CanvasOpSerializer::class)
data class CanvasOp(
    val clientOpId: String,
    val canvasId: String,
    val pageId: String? = null,
    val type: String,
    val clock: Long = 0L,
    val payloadJson: String = "{}",
) {
    fun toWire(): JsonObject = buildJsonObject {
        put("clientOpId", clientOpId)
        put("canvasId", canvasId)
        if (pageId == null) put("pageId", JsonNull) else put("pageId", pageId)
        put("type", type)
        put("clock", clock)
        put("payload", parsePayloadElement(payloadJson))
    }
}

object CanvasOpSerializer : KSerializer<CanvasOp> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("CanvasOp")

    override fun serialize(encoder: Encoder, value: CanvasOp) {
        if (encoder is JsonEncoder) {
            encoder.encodeJsonElement(value.toWire())
        } else {
            throw SerializationException("CanvasOp only supports JSON encoding")
        }
    }

    override fun deserialize(decoder: Decoder): CanvasOp {
        if (decoder !is JsonDecoder) {
            throw SerializationException("CanvasOp only supports JSON decoding")
        }
        val element = decoder.decodeJsonElement()
        val obj = element as? JsonObject ?: throw SerializationException("Expected JSON object for CanvasOp")
        val payload = obj["payload"] ?: obj["payloadJson"]
        return CanvasOp(
            clientOpId = obj.str("clientOpId") ?: "",
            canvasId = obj.str("canvasId") ?: "",
            pageId = obj.str("pageId"),
            type = obj.str("type") ?: "",
            clock = obj.long("clock") ?: 0L,
            payloadJson = payloadElementToJsonString(payload),
        )
    }
}

@Serializable
data class AcceptedOp(
    val clientOpId: String,
    val seq: Long,
)

@Serializable
data class OpsPushRequest(
    val deviceId: String,
    val ops: List<CanvasOp>,
)

@Serializable
data class OpsPushResponse(
    val accepted: List<AcceptedOp> = emptyList(),
    val serverSeq: Long = 0L,
)

/**
 * Server op as returned by pull. Serializes to SPEC-002:
 * `{seq, deviceId, type, payload, ...optional}`.
 */
@Serializable(with = ServerOpSerializer::class)
data class ServerOp(
    val seq: Long,
    val deviceId: String = "",
    val type: String = "",
    val payloadJson: String = "{}",
    val canvasId: String? = null,
    val pageId: String? = null,
    val clientOpId: String? = null,
    val clock: Long = 0L,
) {
    fun toCanvasOp(): CanvasOp = CanvasOp(
        clientOpId = clientOpId ?: "",
        canvasId = canvasId ?: "",
        pageId = pageId,
        type = type,
        clock = clock,
        payloadJson = payloadJson,
    )

    fun toWire(): JsonObject = buildJsonObject {
        put("seq", seq)
        put("deviceId", deviceId)
        put("type", type)
        put("payload", parsePayloadElement(payloadJson))
        canvasId?.let { put("canvasId", it) }
        pageId?.let { put("pageId", it) }
        clientOpId?.let { put("clientOpId", it) }
        if (clock != 0L) put("clock", clock)
    }
}

object ServerOpSerializer : KSerializer<ServerOp> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ServerOp")

    override fun serialize(encoder: Encoder, value: ServerOp) {
        if (encoder is JsonEncoder) {
            encoder.encodeJsonElement(value.toWire())
        } else {
            throw SerializationException("ServerOp only supports JSON encoding")
        }
    }

    override fun deserialize(decoder: Decoder): ServerOp {
        if (decoder !is JsonDecoder) {
            throw SerializationException("ServerOp only supports JSON decoding")
        }
        val element = decoder.decodeJsonElement()
        val obj = element as? JsonObject ?: throw SerializationException("Expected JSON object for ServerOp")
        val payload = obj["payload"] ?: obj["payloadJson"]
        return ServerOp(
            seq = obj.long("seq") ?: 0L,
            deviceId = obj.str("deviceId") ?: "",
            type = obj.str("type") ?: "",
            payloadJson = payloadElementToJsonString(payload),
            canvasId = obj.str("canvasId"),
            pageId = obj.str("pageId"),
            clientOpId = obj.str("clientOpId"),
            clock = obj.long("clock") ?: 0L,
        )
    }
}

@Serializable
data class OpsPullResponse(
    val ops: List<ServerOp> = emptyList(),
    val nextSeq: Long = 0L,
    val hasMore: Boolean = false,
)

@Serializable
data class WireOp(
    val clientOpId: String,
    val canvasId: String,
    val pageId: String? = null,
    val type: String,
    val clock: Long = 0L,
    val payload: JsonObject = JsonObject(emptyMap()),
) {
    fun toCanvasOp(): CanvasOp = CanvasOp(clientOpId, canvasId, pageId, type, clock, payload.toString())
}

fun CanvasOp.toWireOp(): WireOp = WireOp(
    clientOpId = clientOpId,
    canvasId = canvasId,
    pageId = pageId,
    type = type,
    clock = clock,
    payload = parsePayloadElement(payloadJson) as? JsonObject ?: JsonObject(emptyMap()),
)

object SyncProtocol {
    const val API_PREFIX = "/api/canvas"
    const val PING = "$API_PREFIX/ping"
    const val TREE = "$API_PREFIX/tree"
    const val OPS = "$API_PREFIX/ops"
    const val SNAPSHOTS = "$API_PREFIX/snapshots"
    const val ASSETS = "$API_PREFIX/assets"
    const val TRASH = "$API_PREFIX/trash"

    const val PAIR = "/api/devices/pair"

    const val MAX_OPS_PER_PUSH = 200
    const val MAX_OPS_PER_PULL = 1000
    const val DEFAULT_POLL_MS = 10_000L
}

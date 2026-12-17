package com.opennote.canvas.core

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Builders / parsers for op payloads (the `payload` JSON object of SPEC-002).
 * Server treats payload as opaque; core owns these shapes.
 */
object OpPayloads {

    fun parse(json: String?): JsonObject = parsePayloadElement(json ?: "{}") as? JsonObject ?: JsonObject(emptyMap())

    fun putBlock(obj: CanvasObject, pageId: String? = null): String = buildJsonObject {
        if (pageId != null) put("pageId", pageId)
        put("object", CanvasJson.encodeToJsonElement(CanvasObject.serializer(), obj))
    }.toString()

    fun deleteBlock(
        id: String,
        pageId: String? = null,
        clock: Long = 0L,
        deviceId: String = "",
        kind: ObjectKind? = null,
    ): String = buildJsonObject {
        put("id", id)
        if (pageId != null) put("pageId", pageId)
        if (kind != null) put("kind", kind.wireName())
        put("rev", revJson(clock, deviceId))
    }.toString()

    fun createPage(
        pageId: String,
        sectionId: String,
        title: String = "",
        orderKey: String = "",
        width: Long = 0L,
        height: Long = 0L,
        backgroundAssetId: String? = null,
        clock: Long = 0L,
        deviceId: String = "",
    ): String = buildJsonObject {
        put("pageId", pageId)
        put("sectionId", sectionId)
        put("title", title)
        put("orderKey", orderKey)
        put("width", width)
        put("height", height)
        if (backgroundAssetId != null) put("backgroundAssetId", backgroundAssetId)
        put("rev", revJson(clock, deviceId))
    }.toString()

    fun renamePage(pageId: String, title: String, clock: Long = 0L, deviceId: String = ""): String =
        buildJsonObject {
            put("pageId", pageId)
            put("title", title)
            put("rev", revJson(clock, deviceId))
        }.toString()

    fun orderPage(pageId: String, orderKey: String, clock: Long = 0L, deviceId: String = ""): String =
        buildJsonObject {
            put("pageId", pageId)
            put("orderKey", orderKey)
            put("rev", revJson(clock, deviceId))
        }.toString()

    fun setBackground(
        pageId: String,
        backgroundAssetId: String?,
        clock: Long = 0L,
        deviceId: String = "",
    ): String = buildJsonObject {
        put("pageId", pageId)
        if (backgroundAssetId == null) put("backgroundAssetId", JsonNull)
        else put("backgroundAssetId", backgroundAssetId)
        put("rev", revJson(clock, deviceId))
    }.toString()

    fun deletePage(pageId: String, clock: Long = 0L, deviceId: String = ""): String =
        buildJsonObject {
            put("pageId", pageId)
            put("rev", revJson(clock, deviceId))
        }.toString()

    fun createSection(
        sectionId: String,
        canvasId: String,
        title: String = "",
        orderKey: String = "",
        clock: Long = 0L,
        deviceId: String = "",
    ): String = buildJsonObject {
        put("sectionId", sectionId)
        put("canvasId", canvasId)
        put("title", title)
        put("orderKey", orderKey)
        put("rev", revJson(clock, deviceId))
    }.toString()

    fun renameSection(sectionId: String, title: String, clock: Long = 0L, deviceId: String = ""): String =
        buildJsonObject {
            put("sectionId", sectionId)
            put("title", title)
            put("rev", revJson(clock, deviceId))
        }.toString()

    fun orderSection(sectionId: String, orderKey: String, clock: Long = 0L, deviceId: String = ""): String =
        buildJsonObject {
            put("sectionId", sectionId)
            put("orderKey", orderKey)
            put("rev", revJson(clock, deviceId))
        }.toString()

    fun deleteSection(sectionId: String, clock: Long = 0L, deviceId: String = ""): String =
        buildJsonObject {
            put("sectionId", sectionId)
            put("rev", revJson(clock, deviceId))
        }.toString()

    fun createCanvas(
        canvasId: String,
        title: String = "",
        orderKey: String = "",
        clock: Long = 0L,
        deviceId: String = "",
    ): String = buildJsonObject {
        put("canvasId", canvasId)
        put("title", title)
        put("orderKey", orderKey)
        put("rev", revJson(clock, deviceId))
    }.toString()

    fun createNotebook(
        notebookId: String,
        title: String = "",
        orderKey: String = "",
        clock: Long = 0L,
        deviceId: String = "",
    ): String = createCanvas(notebookId, title, orderKey, clock, deviceId)

    fun renameCanvas(canvasId: String, title: String, clock: Long = 0L, deviceId: String = ""): String =
        buildJsonObject {
            put("canvasId", canvasId)
            put("title", title)
            put("rev", revJson(clock, deviceId))
        }.toString()

    fun renameNotebook(notebookId: String, title: String, clock: Long = 0L, deviceId: String = ""): String =
        renameCanvas(notebookId, title, clock, deviceId)

    fun orderCanvas(canvasId: String, orderKey: String, clock: Long = 0L, deviceId: String = ""): String =
        buildJsonObject {
            put("canvasId", canvasId)
            put("orderKey", orderKey)
            put("rev", revJson(clock, deviceId))
        }.toString()

    fun orderNotebook(notebookId: String, orderKey: String, clock: Long = 0L, deviceId: String = ""): String =
        orderCanvas(notebookId, orderKey, clock, deviceId)

    fun deleteCanvas(canvasId: String, clock: Long = 0L, deviceId: String = ""): String =
        buildJsonObject {
            put("canvasId", canvasId)
            put("rev", revJson(clock, deviceId))
        }.toString()

    fun deleteNotebook(notebookId: String, clock: Long = 0L, deviceId: String = ""): String =
        deleteCanvas(notebookId, clock, deviceId)

    fun revJson(clock: Long, deviceId: String): JsonObject = buildJsonObject {
        put("clock", clock)
        put("deviceId", deviceId)
    }

    fun parseObject(payloadJson: String?): CanvasObject? {
        val payload = parse(payloadJson)
        val element = payload["object"] as? JsonObject ?: payload
        return runCatching { CanvasJson.decodeFromJsonElement(CanvasObject.serializer(), element) }.getOrNull()
    }
}

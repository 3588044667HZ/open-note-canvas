package com.opennote.canvas.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 文档单位：1 unit = 1/1000 mm（微米）。
 * 所有几何量用 Long，避免跨端浮点漂移。
 */
object Units {
    const val PER_MILLIMETRE: Long = 1000L
    const val DEGREE: Int = 1000
}

@Serializable
data class Revision(
    val clock: Long = 0L,
    val deviceId: String = "",
)

@Serializable
data class AssetRef(
    val sha256: String = "",
    val mime: String = "",
    val size: Long = 0L,
    val pixelWidth: Int = 0,
    val pixelHeight: Int = 0,
    val dpi: Int = 0,
)

@Serializable
data class RectI(
    val x: Long = 0L,
    val y: Long = 0L,
    val w: Long = 0L,
    val h: Long = 0L,
)

@Serializable
enum class ObjectKind {
    @SerialName("stroke")
    STROKE,

    @SerialName("text")
    TEXT,

    @SerialName("image")
    IMAGE,

    @SerialName("shape")
    SHAPE,

    @SerialName("table")
    TABLE,

    @SerialName("sticky")
    STICKY,

    @SerialName("pdf_annotation")
    PDF_ANNOTATION,

    @SerialName("audio")
    AUDIO,

    @SerialName("link")
    LINK,

    @SerialName("group")
    GROUP;

    fun wireName(): String = name.lowercase()

    companion object {
        fun fromWire(value: String): ObjectKind? {
            val normalized = value.trim().lowercase()
            return entries.firstOrNull { it.wireName() == normalized || it.name.lowercase() == normalized }
        }
    }
}

@Serializable
data class CanvasObject(
    val id: String,
    @SerialName("type")
    val kind: ObjectKind,
    val layerId: String = "ink",
    val z: String = "0",
    val rect: RectI? = null,
    @SerialName("rotation")
    val rotationMilliDegree: Int = 0,
    val asset: AssetRef? = null,
    val payloadJson: String = "{}",
    @SerialName("rev")
    val revision: Revision = Revision(),
    val deleted: Boolean = false,
) {
    fun toJson(): String = CanvasJson.encodeToString(serializer(), this)

    companion object {
        fun fromJson(json: String): CanvasObject = CanvasJson.decodeFromString(serializer(), json)
    }
}

@Serializable
data class CanvasPage(
    val id: String,
    val sectionId: String = "",
    val title: String = "",
    val orderKey: String = "",
    val backgroundAssetId: String? = null,
    val width: Long = 0L,
    val height: Long = 0L,
    val objects: List<CanvasObject> = emptyList(),
    val revision: Revision = Revision(),
    val deleted: Boolean = false,
)

@Serializable
data class CanvasSection(
    val id: String,
    val canvasId: String = "",
    val title: String = "",
    val orderKey: String = "",
    val pages: List<CanvasPage> = emptyList(),
    val revision: Revision = Revision(),
    val deleted: Boolean = false,
)

@Serializable
data class CanvasNotebook(
    val id: String,
    val title: String = "",
    val sections: List<CanvasSection> = emptyList(),
    val revision: Revision = Revision(),
    val deleted: Boolean = false,
    val orderKey: String = "",
)

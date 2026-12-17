package com.opennote.canvas.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.random.Random

/** Shared JSON configuration used for persistence, wire payloads and snapshots. */
val CanvasJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    isLenient = true
    prettyPrint = false
}

inline fun <reified T> T.toJson(): String = CanvasJson.encodeToString(this)

/** Alias for [toJson] to avoid clashing with class members / imports. */
inline fun <reified T> T.toJsonString(): String = CanvasJson.encodeToString(this)

inline fun <reified T> String.fromJson(): T = CanvasJson.decodeFromString(this)

/** Envelope returned by the server: `{code, msg, data}`. */
@Serializable
data class ApiEnvelope<T>(
    val code: Int = 0,
    val msg: String = "",
    val data: T? = null,
)

/** Error raised when the envelope code is non-zero or the HTTP status is not 2xx. */
class ApiException(
    val code: Int,
    message: String,
    val httpStatus: Int = 0,
) : Exception(message)

object ApiCode {
    const val OK = 0
    const val CONFLICT = 409
    const val UNAUTHORIZED = 10401
    const val FORBIDDEN = 10403
    const val NOT_FOUND = 10404
    const val CONFLICT_OP = 10409
    const val DISK_FULL = 10507
}

/** Generates a random (v4-shaped) identifier without platform dependencies. */
fun newId(): String {
    val bytes = Random.nextBytes(16)
    bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x40).toByte()
    bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
    val hex = "0123456789abcdef"
    val sb = StringBuilder(36)
    for (i in bytes.indices) {
        if (i == 4 || i == 6 || i == 8 || i == 10) sb.append('-')
        val v = bytes[i].toInt() and 0xff
        sb.append(hex[v ushr 4]).append(hex[v and 0x0f])
    }
    return sb.toString()
}

internal fun parsePayloadElement(payloadJson: String): JsonElement {
    val trimmed = payloadJson.trim()
    if (trimmed.isEmpty()) return JsonObject(emptyMap())
    return runCatching { CanvasJson.parseToJsonElement(trimmed) }.getOrElse { JsonObject(emptyMap()) }
}

internal fun payloadElementToJsonString(element: JsonElement?): String = when (element) {
    null, JsonNull -> "{}"
    is JsonPrimitive -> if (element.isString) element.content else element.toString()
    else -> element.toString()
}

internal fun JsonObject.str(key: String): String? {
    val e = this[key] ?: return null
    if (e is JsonNull) return null
    return (e as? JsonPrimitive)?.contentOrNullSafe()
}

internal fun JsonElement?.asStringOrNull(): String? {
    if (this == null || this is JsonNull) return null
    return (this as? JsonPrimitive)?.contentOrNullSafe()
}

private fun JsonPrimitive.contentOrNullSafe(): String? = if (this is JsonNull) null else content

internal fun JsonObject.long(key: String): Long? {
    val p = this[key] as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.longOrNull ?: p.contentOrNullSafe()?.toLongOrNull()
}

internal fun JsonObject.int(key: String): Int? {
    val p = this[key] as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.intOrNull ?: p.contentOrNullSafe()?.toIntOrNull()
}

internal fun JsonObject.bool(key: String): Boolean? {
    val p = this[key] as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.booleanOrNull ?: p.contentOrNullSafe()?.toBooleanStrictOrNull()
}

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.hasNotNull(key: String): Boolean {
    val e = this[key] ?: return false
    return e !is JsonNull
}

internal fun JsonElement.asJsonObjectOrNull(): JsonObject? = this as? JsonObject

internal fun JsonObject?.strOrNull(key: String): String? = this?.str(key)

internal fun JsonElement?.primitiveInt(): Int? = (this as? JsonPrimitive)?.intOrNull

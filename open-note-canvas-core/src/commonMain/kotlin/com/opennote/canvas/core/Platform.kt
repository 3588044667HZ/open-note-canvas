package com.opennote.canvas.core

import io.ktor.client.HttpClient

/** Lowercase hex SHA-256 of [bytes]. */
expect fun sha256Hex(bytes: ByteArray): String

/** Minimal file-system abstraction so the export format lives in commonMain. */
expect object PlatformFs {
    fun exists(path: String): Boolean
    fun isDirectory(path: String): Boolean
    fun mkdirs(path: String): Boolean
    fun writeBytes(path: String, bytes: ByteArray)
    fun readBytes(path: String): ByteArray
    fun list(path: String): List<String>
    fun deleteRecursively(path: String): Boolean
}

expect fun joinPath(base: String, vararg parts: String): String

/** Creates a platform Ktor [HttpClient] (CIO on JVM, OkHttp on Android). */
expect fun createPlatformHttpClient(): HttpClient

package com.opennote.canvas.core

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.opennote.canvas.core.db.CanvasDatabase
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.security.MessageDigest

actual fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val hex = "0123456789abcdef"
    val sb = StringBuilder(digest.size * 2)
    for (b in digest) {
        val v = b.toInt() and 0xff
        sb.append(hex[v ushr 4]).append(hex[v and 0x0f])
    }
    return sb.toString()
}

actual object PlatformFs {
    actual fun exists(path: String): Boolean = File(path).exists()
    actual fun isDirectory(path: String): Boolean = File(path).isDirectory
    actual fun mkdirs(path: String): Boolean = File(path).mkdirs() || File(path).isDirectory
    actual fun writeBytes(path: String, bytes: ByteArray) {
        val file = File(path)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }
    actual fun readBytes(path: String): ByteArray = File(path).readBytes()
    actual fun list(path: String): List<String> = File(path).list()?.toList() ?: emptyList()
    actual fun deleteRecursively(path: String): Boolean = File(path).deleteRecursively()
}

actual fun joinPath(base: String, vararg parts: String): String {
    var result = base.trimEnd('/', '\\')
    for (part in parts) {
        val cleaned = part.trim('/', '\\')
        if (cleaned.isNotEmpty()) result = if (result.isEmpty()) cleaned else "$result/$cleaned"
    }
    return result
}

actual fun createPlatformHttpClient(): HttpClient = HttpClient(OkHttp) {
    install(HttpTimeout) {
        requestTimeoutMillis = 30_000
        connectTimeoutMillis = 10_000
        socketTimeoutMillis = 30_000
    }
}

/** Android SQLDelight driver factory. */
fun createAndroidDriver(context: Context, dbName: String = "canvas.db"): SqlDriver =
    AndroidSqliteDriver(CanvasDatabase.Schema, context, dbName)

/** Opens a SQLDelight-backed [LocalStore] on Android. */
fun openAndroidStore(context: Context, dbName: String = "canvas.db"): LocalStore =
    LocalStore(createAndroidDriver(context, dbName))

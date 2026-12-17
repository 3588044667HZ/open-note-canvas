package com.opennote.canvas.core

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.opennote.canvas.core.db.CanvasDatabase
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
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

actual fun createPlatformHttpClient(): HttpClient = HttpClient(CIO) {
    install(HttpTimeout) {
        requestTimeoutMillis = 30_000
        connectTimeoutMillis = 10_000
        socketTimeoutMillis = 30_000
    }
}

/** JVM driver factory (SQLite JDBC). Pass [JdbcSqliteDriver.IN_MEMORY] or ":memory:" for in-memory. */
fun createJvmDriver(dbPath: String = JdbcSqliteDriver.IN_MEMORY, createSchema: Boolean = true): SqlDriver {
    val inMemory = dbPath == JdbcSqliteDriver.IN_MEMORY || dbPath == ":memory:"
    val url = when {
        inMemory -> JdbcSqliteDriver.IN_MEMORY
        dbPath.startsWith("jdbc:") -> dbPath
        else -> "jdbc:sqlite:$dbPath"
    }
    val isNew = inMemory || !File(dbPath).exists()
    val driver = JdbcSqliteDriver(url)
    if (createSchema && isNew) CanvasDatabase.Schema.create(driver)
    return driver
}

/** Opens a SQLDelight-backed [LocalStore] on JVM/Desktop. */
fun openJvmStore(dbPath: String = JdbcSqliteDriver.IN_MEMORY): LocalStore =
    LocalStore(createJvmDriver(dbPath))

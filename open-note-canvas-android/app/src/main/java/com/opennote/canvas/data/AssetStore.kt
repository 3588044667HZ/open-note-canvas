package com.opennote.canvas.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Local asset blob store (filesDir/assets/<sha256>) plus a small bitmap LRU. */
class AssetStore(context: Context) {

    private val dir: File = File(context.filesDir, "assets").apply { mkdirs() }

    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** Bumped whenever a bitmap enters the cache so Canvas draw scopes are invalidated. */
    var version by mutableIntStateOf(0)
        private set

    fun file(sha: String): File = File(dir, sha)
    fun exists(sha: String): Boolean = file(sha).isFile
    fun peek(sha: String): Bitmap? = cache.get(sha)

    fun putBitmap(sha: String, bitmap: Bitmap) {
        cache.put(sha, bitmap)
        version++
    }

    fun saveBytes(sha: String, bytes: ByteArray): File {
        val f = file(sha)
        f.parentFile?.mkdirs()
        f.writeBytes(bytes)
        return f
    }

    /** Blocking decode, safe to call from IO threads (PDF export, insertion). */
    fun loadSync(sha: String, maxDim: Int = 2048): Bitmap? {
        cache.get(sha)?.let { return it }
        val f = file(sha)
        if (!f.isFile || f.length() == 0L) return null
        val bitmap = decodeSampled(f, maxDim) ?: return null
        cache.put(sha, bitmap)
        return bitmap
    }

    suspend fun ensureLoaded(sha: String, maxDim: Int = 2048): Bitmap? {
        cache.get(sha)?.let { return it }
        val loaded = withContext(Dispatchers.IO) { loadSync(sha, maxDim) }
        if (loaded != null) {
            version++
            return loaded
        }
        return null
    }

    private fun decodeSampled(f: File, maxDim: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(f.absolutePath, opts)
        } catch (_: Throwable) {
            null
        }
    }
}

fun guessMime(bytes: ByteArray, fallback: String = "application/octet-stream"): String {
    if (bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
    ) return "image/png"
    if (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
        return "image/jpeg"
    }
    if (bytes.size >= 4 &&
        bytes[0] == 'P'.code.toByte() && bytes[1] == 'D'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() && bytes[3] == '-'.code.toByte()
    ) return "application/pdf"
    if (bytes.size >= 4 &&
        bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()
    ) return "image/gif"
    if (bytes.size >= 2 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()) return "image/bmp"
    if (bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte()
    ) return "image/webp"
    return fallback
}

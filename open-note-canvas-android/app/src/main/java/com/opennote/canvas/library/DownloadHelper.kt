package com.opennote.canvas.library

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Saves downloaded library files into the public Downloads/MyCloudLibrary folder.
 * - API 29+: MediaStore.Downloads (no storage permission required).
 * - API 26-28: legacy public Downloads directory (needs WRITE_EXTERNAL_STORAGE).
 */
object DownloadHelper {

    fun openDownloadStream(
        context: Context,
        fileName: String,
        mime: String,
        subDir: String? = null,
    ): Pair<OutputStream, Uri?> {
        val rel = subDir?.trim('/') ?: ""
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            openMediaStore(context, rel, fileName, mime)
        } else {
            openLegacy(context, rel, fileName)
        }
    }

    private fun openMediaStore(
        context: Context,
        subDir: String,
        fileName: String,
        mime: String,
    ): Pair<OutputStream, Uri?> {
        val resolver = context.contentResolver
        val relativePath = if (subDir.isEmpty()) {
            Environment.DIRECTORY_DOWNLOADS
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/$subDir"
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Cannot create file in Downloads")
        val out = resolver.openOutputStream(uri)
            ?: throw IllegalStateException("Cannot open output stream")
        return out to uri
    }

    private fun openLegacy(context: Context, subDir: String, fileName: String): Pair<OutputStream, Uri?> {
        @Suppress("DEPRECATION")
        val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = if (subDir.isEmpty()) base else File(base, subDir)
        if (!dir.exists()) dir.mkdirs()
        return FileOutputStream(File(dir, fileName)) to null
    }

    fun finishMediaStore(context: Context, uri: Uri?) {
        if (uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            context.contentResolver.update(uri, values, null, null)
        }
    }

    fun abortMediaStore(context: Context, uri: Uri?) {
        if (uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
    }

    fun guessMime(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "pdf" -> "application/pdf"
            "txt", "md", "markdown", "log" -> "text/plain"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
    }

    fun safeFileName(name: String): String =
        name.replace('/', '_').replace('\\', '_').trim().ifBlank { "download" }

    /** Legacy (API 26-28) target file in public Downloads/<subDir> (matches openLegacy). */
    @Suppress("DEPRECATION")
    fun legacyDownloadFile(fileName: String, subDir: String? = null): File {
        val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val rel = subDir?.trim('/') ?: ""
        val dir = if (rel.isEmpty()) base else File(base, rel)
        return File(dir, fileName)
    }

    /**
     * On API 26-28 returns a non-colliding file name ("name (1).ext", "name (2).ext", ...) so an
     * existing download is never overwritten. On API 29+ MediaStore handles duplicates itself.
     */
    fun uniqueLegacyName(fileName: String, subDir: String? = null): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return fileName
        val dir = legacyDownloadFile(fileName, subDir).parentFile
        if (dir == null || !File(dir, fileName).exists()) return fileName
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = "$stem ($i)$ext"
            if (!File(dir, candidate).exists()) return candidate
            i++
        }
    }
}

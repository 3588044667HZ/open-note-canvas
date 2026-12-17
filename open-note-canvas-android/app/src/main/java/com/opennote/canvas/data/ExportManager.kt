package com.opennote.canvas.data

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Environment
import com.opennote.canvas.core.AssetRef
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.ExportFormat
import com.opennote.canvas.core.LocalStore
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.RectI
import com.opennote.canvas.core.sortObjectsByZ
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.time.OffsetDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ExportOutcome(
    val primaryPath: String,
    val downloadPath: String?,
    val detail: String,
)

class ExportManager(
    private val context: Context,
    private val store: LocalStore,
    private val assets: AssetStore,
) {

    /** Exports the local library as a SPEC-001 directory and zips it to filesDir/exports/canvas-export.zip. */
    suspend fun exportZip(): ExportOutcome = withContext(Dispatchers.IO) {
        val exportsDir = File(context.filesDir, "exports").apply { mkdirs() }
        val workRoot = File(context.filesDir, "export_work")
        workRoot.deleteRecursively()
        val libDir = File(workRoot, "library").apply { mkdirs() }

        val notebooks = store.listTree()
        val assetMap = linkedMapOf<String, ByteArray>()
        fun collect(sha: String?) {
            if (sha.isNullOrBlank() || sha in assetMap) return
            val path = store.getAssetLocalPath(sha)
            val f = if (!path.isNullOrBlank()) File(path) else assets.file(sha)
            val source = if (f.isFile) f else assets.file(sha)
            if (source.isFile) assetMap[sha] = source.readBytes()
        }
        for (ref in store.listAssets()) collect(ref.sha256)
        for (nb in notebooks) for (sec in nb.sections) for (page in sec.pages) {
            collect(page.backgroundAssetId)
            for (obj in page.objects) collect(obj.asset?.sha256)
        }

        ExportFormat.export(
            notebooks = notebooks,
            targetDir = libDir.absolutePath,
            assets = assetMap,
            createdAt = OffsetDateTime.now().toString(),
        )

        val zip = File(exportsDir, "canvas-export.zip")
        zipDir(libDir, zip)
        val downloadPath = copyToDownloads(zip, "canvas-export.zip")

        val pageCount = notebooks.sumOf { nb -> nb.sections.sumOf { it.pages.size } }
        val detail = buildString {
            appendLine("Notebooks: ${notebooks.size}, pages: $pageCount, assets: ${assetMap.size}")
            appendLine("Contains manifest.json, notebook.json, page.json and assets/.")
        }.trim()
        ExportOutcome(zip.absolutePath, downloadPath, detail)
    }

    /** Exports all pages as an A4 PDF drawn with android.graphics.pdf.PdfDocument. */
    suspend fun exportPdf(): ExportOutcome = withContext(Dispatchers.IO) {
        val exportsDir = File(context.filesDir, "exports").apply { mkdirs() }
        val outFile = File(exportsDir, "canvas-export.pdf")

        val pageWidth = 595
        val pageHeight = 842
        val worldWidth = 1190f
        val worldHeight = 1684f
        val scale = minOf(pageWidth / worldWidth, pageHeight / worldHeight)
        val dx = (pageWidth - worldWidth * scale) / 2f
        val dy = (pageHeight - worldHeight * scale) / 2f

        val document = PdfDocument()
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.GRAY
            textSize = 9f
        }
        val notebooks = store.listTree()
        var pageNumber = 1
        for (nb in notebooks) for (sec in nb.sections) for (page in sec.pages) {
            val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
            val pdfPage = document.startPage(pageInfo)
            val canvas = pdfPage.canvas
            canvas.drawColor(Color.WHITE)
            canvas.save()
            canvas.translate(dx, dy)
            canvas.scale(scale, scale)

            page.backgroundAssetId?.let { sha ->
                val bmp = assets.loadSync(sha)
                if (bmp != null) {
                    val bgHeight = if (bmp.width > 0) worldWidth * bmp.height / bmp.width else worldHeight
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
                    canvas.drawBitmap(bmp, null, RectF(0f, 0f, worldWidth, bgHeight), paint)
                }
            }
            for (obj in sortObjectsByZ(page.objects.filter { !it.deleted })) {
                drawObjectOnPdfCanvas(canvas, obj)
            }
            canvas.restore()
            canvas.drawText("${nb.title} / ${sec.title} / ${page.title}", 16f, pageHeight - 14f, footerPaint)
            document.finishPage(pdfPage)
            pageNumber++
        }
        if (pageNumber == 1) {
            val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create()
            val pdfPage = document.startPage(pageInfo)
            pdfPage.canvas.drawColor(Color.WHITE)
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.DKGRAY
                textSize = 22f
                textAlign = Paint.Align.CENTER
            }
            pdfPage.canvas.drawText("Open Note Canvas", pageWidth / 2f, pageHeight / 2f, titlePaint)
            document.finishPage(pdfPage)
        }
        FileOutputStream(outFile).use { document.writeTo(it) }
        document.close()

        val downloadPath = copyToDownloads(outFile, "canvas-export.pdf")
        val exportedPages = pageNumber - 1
        ExportOutcome(
            primaryPath = outFile.absolutePath,
            downloadPath = downloadPath,
            detail = "Rendered $exportedPages page(s) at ${pageWidth}x$pageHeight pt.",
        )
    }

    /** Restores a library zip (exported above or by desktop) into the local store. */
    suspend fun importZip(uri: Uri): String = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, "import_work")
        root.deleteRecursively()
        val libDir = File(root, "library").apply { mkdirs() }

        context.contentResolver.openInputStream(uri)?.use { rawInput ->
            ZipInputStream(BufferedInputStream(rawInput)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    if (name.isBlank() || name.contains("..")) continue
                    val rel = when {
                        name.startsWith("library/") -> name.removePrefix("library/")
                        else -> name
                    }
                    val target = File(libDir, rel)
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zis.copyTo(it) }
                }
            }
        } ?: error("Cannot open zip input")

        val imported = ExportFormat.import(libDir.absolutePath)

        val assetRefs = mutableMapOf<String, AssetRef>()
        var pageCount = 0
        var objectCount = 0
        for (nb in imported.notebooks) for (sec in nb.sections) for (page in sec.pages) {
            pageCount++
            for (obj in page.objects) {
                objectCount++
                obj.asset?.let { if (it.sha256.isNotBlank()) assetRefs[it.sha256] = it }
            }
        }
        for ((sha, bytes) in imported.assets) {
            if (sha.isBlank() || sha.contains('/') || sha.contains('\\')) continue
            val file = assets.saveBytes(sha, bytes)
            val existing = assetRefs[sha]
            val ref = (existing ?: AssetRef(sha256 = sha, mime = guessMime(bytes), size = bytes.size.toLong()))
                .copy(sha256 = sha, size = bytes.size.toLong(), mime = existing?.mime?.takeIf { it.isNotBlank() } ?: guessMime(bytes))
            store.upsertAsset(ref, file.absolutePath)
        }
        for (nb in imported.notebooks) {
            store.upsertTree(nb)
        }

        buildString {
            appendLine("Notebooks: ${imported.notebooks.size}, pages: $pageCount, objects: $objectCount")
            appendLine("Assets restored: ${imported.assets.size}")
            imported.notebooks.joinTo(this, separator = "\n", postfix = "\n") { "  - ${it.title.ifBlank { it.id }} (${it.sections.size} sections)" }
            append("Source directory: ${libDir.absolutePath}")
        }.trim()
    }

    /** Copies [src] to the public Downloads folder; returns the path or null when not permitted. */
    fun copyToDownloads(src: File, name: String): String? {
        return try {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            val dst = File(dir, name)
            src.copyTo(dst, overwrite = true)
            dst.absolutePath
        } catch (t: Throwable) {
            android.util.Log.w("CanvasExport", "copyToDownloads($name) failed", t)
            null
        }
    }

    private fun drawObjectOnPdfCanvas(canvas: Canvas, obj: CanvasObject) {
        val r = obj.rect ?: RectI()
        val rect = RectF(r.x.toFloat(), r.y.toFloat(), (r.x + r.w).toFloat(), (r.y + r.h).toFloat())
        when (obj.kind) {
            ObjectKind.STROKE -> {
                val sp = InkCodec.strokeOf(obj.payloadJson) ?: return
                if (sp.points.isEmpty()) return
                if (sp.points.size == 1) {
                    val p = sp.points[0]
                    val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = sp.color.toInt() }
                    canvas.drawCircle(p.x, p.y, (sp.width / 2f).coerceAtLeast(1f), dot)
                    return
                }
                val path = Path()
                val first = sp.points[0]
                path.moveTo(first.x, first.y)
                for (i in 1 until sp.points.size) {
                    val pt = sp.points[i]
                    path.lineTo(pt.x, pt.y)
                }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = sp.color.toInt()
                    strokeWidth = sp.width.coerceAtLeast(1f)
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                canvas.drawPath(path, paint)
            }
            ObjectKind.SHAPE -> {
                val sp = InkCodec.shapeOf(obj.payloadJson) ?: ShapePayload()
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = sp.color.toInt()
                    strokeWidth = sp.width.coerceAtLeast(1f)
                }
                if (sp.shape == "ellipse") canvas.drawOval(rect, paint) else canvas.drawRect(rect, paint)
            }
            ObjectKind.STICKY -> {
                val sp = InkCodec.stickyOf(obj.payloadJson) ?: StickyPayload()
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = sp.color.toInt()
                }
                canvas.drawRoundRect(rect, 10f, 10f, fill)
                val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = Color.argb(60, 0, 0, 0)
                    strokeWidth = 1.5f
                }
                canvas.drawRoundRect(rect, 10f, 10f, border)
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = sp.textColor.toInt()
                    textSize = 24f
                }
                drawWrappedText(canvas, sp.text, rect.left + 16f, rect.top + 16f + 24f, tp, rect.width() - 32f, 30f)
            }
            ObjectKind.TEXT -> {
                val lp = InkCodec.listOf(obj.payloadJson)
                if (lp != null) {
                    drawList(canvas, lp, rect.left, rect.top, rect.width(), 1f)
                    return
                }
                val sp = InkCodec.textOf(obj.payloadJson) ?: TextPayload()
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = sp.color.toInt()
                    textSize = sp.fontSize
                }
                drawWrappedText(
                    canvas,
                    sp.text,
                    rect.left + 4f,
                    rect.top + sp.fontSize,
                    tp,
                    maxOf(rect.width(), 400f),
                    sp.fontSize * 1.35f,
                )
            }
            ObjectKind.TABLE -> {
                val table = InkCodec.tableOf(obj.payloadJson) ?: return
                drawTable(canvas, table, rect.left, rect.top, 1f)
            }
            ObjectKind.IMAGE -> {
                val sha = obj.asset?.sha256 ?: return
                val bmp = assets.loadSync(sha) ?: return
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
                canvas.drawBitmap(bmp, null, rect, paint)
            }
            else -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = Color.GRAY
                    strokeWidth = 2f
                }
                canvas.drawRect(rect, paint)
            }
        }
    }

    private fun zipDir(srcDir: File, zipFile: File) {
        zipFile.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
            val base = srcDir.toPath()
            srcDir.walkTopDown().filter { it.isFile }.sortedBy { it.absolutePath }.forEach { f ->
                val rel = base.relativize(f.toPath()).toString().replace('\\', '/')
                zos.putNextEntry(ZipEntry(rel))
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }
}

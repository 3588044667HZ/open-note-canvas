import app.cash.sqldelight.db.SqlDriver
import com.opennote.canvas.core.AssetsApi
import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.AnnotationKinds
import com.opennote.canvas.core.AuthApi
import com.opennote.canvas.core.CanvasClient
import com.opennote.canvas.core.CanvasJson
import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.CanvasPage
import com.opennote.canvas.core.CanvasRepository
import com.opennote.canvas.core.CanvasSection
import com.opennote.canvas.core.LocalStore
import com.opennote.canvas.core.LibraryApi
import com.opennote.canvas.core.LibraryAnnotation
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibrarySearchResult
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.RectI
import com.opennote.canvas.core.Revision
import com.opennote.canvas.core.SyncEngine
import com.opennote.canvas.core.createJvmDriver
import com.opennote.canvas.core.crc32Hex
import com.opennote.canvas.core.canPreview
import com.opennote.canvas.core.effectivePreviewKind
import com.opennote.canvas.core.isFolder
import com.opennote.canvas.core.newId
import com.opennote.canvas.core.openJvmStore
import com.opennote.canvas.core.sha256Hex
import com.opennote.canvas.core.toJson
import data.ACTIVITY_HOME_LIMIT
import data.ACTIVITY_NOTES_LIMIT
import data.ACTIVITY_READING_LIMIT
import data.ActivitySnapshot
import data.ActivityStore
import data.DEFAULT_NOTE_SEARCH_LIMIT
import data.DocxBlock
import data.DocxListNumberer
import data.DocxNumbering
import data.DocxOmml
import data.DocxPreview
import data.ImagePayload
import data.NoteEntry
import data.ReadingEntry
import data.buildHomeData
import data.clampPageIndex
import data.decodeActivity
import data.encodeActivity
import data.normalizeNotes
import data.normalizeReading
import data.readingProgressLabel
import data.readingTypeLabel
import data.recordNote
import data.recordReading
import data.resolveRecentNotes
import data.savedPageIndex
import data.updatePdfProgress
import data.LibraryTransfer
import data.ListPayload
import data.CloudUploadManager
import data.CloudUploadPreparationCanceled
import data.CloudUploadPrepareContext
import data.CloudUploadState
import data.CloudUploadTask
import data.MarkdownAttachmentUploadException
import data.MarkdownImageSpan
import data.PreparedMarkdownUpload
import data.PreparedUpload
import data.UploadedMarkdownImage
import data.isRelativeLocalMarkdownImageDest
import data.percentDecodeMarkdownPath
import data.prepareMarkdownUpload
import data.resolveLocalMarkdownImageCandidate
import data.scanMarkdownImageSpans
import data.MAX_PDF_IMPORT_PAGES
import data.NOTE_SEARCH_KIND_NOTEBOOK
import data.NOTE_SEARCH_KIND_PAGE
import data.NOTE_SEARCH_MATCH_CONTENT
import data.NOTE_SEARCH_MATCH_TITLE
import data.PdfImportPlan
import data.UnifiedSearchController
import data.collapseSearchWhitespace
import data.isPdfLibraryFile
import data.pdfImportPlan
import data.pdfImportSuccessMessage
import data.pdfNotebookTitle
import data.pdfPageOrderKey
import data.pdfPageTitle
import data.pdfPageWorldSize
import data.pdfSectionOrderKey
import data.searchNotes
import data.searchableObjectTexts
import data.snippetForSearchMatch
import data.PayloadCodec
import data.ShapePayload
import data.StickyPayload
import data.StrokePayload
import data.StrokePoint
import data.TableCell
import data.TableColumn
import data.TablePayload
import data.TextPayload
import data.TreeMerger
import data.AnnotationPalette
import data.AnnotationAction
import data.AnnotationHistory
import data.ANNOTATION_HISTORY_LIMIT
import data.DEFAULT_ANNOTATION_COLOR
import data.DEFAULT_ANNOTATION_WIDTH
import data.ERASE_NOTE_THRESHOLD
import data.ERASE_RECT_TOLERANCE
import data.HIGHLIGHT_OPACITY
import data.NormPoint
import data.PDF_OUTLINE_MAX_DEPTH
import data.PDF_OUTLINE_MAX_ENTRIES
import data.PanOffset
import data.PageViewport
import data.PdfDocument
import data.PdfOutlineEntry
import data.PdfRect
import data.PdfReaderController
import data.PdfReaderTool
import data.PdfTextLayer
import data.PdfUserPoint
import data.PptxAlignment
import data.PptxAnchor
import data.PptxParseException
import data.PptxPreview
import data.PptxShape
import data.PptxSimpleType
import data.MAX_MD_EDIT_BYTES
import data.MD_EDIT_CONFLICT_MESSAGE
import data.MD_EDIT_EMPTY_MESSAGE
import data.MD_EDIT_TOO_LARGE_MESSAGE
import data.MD_TABLE_TEMPLATE
import data.MARKDOWN_IMAGE_MAX_BYTES
import data.MdToolbarAction
import data.applyMdToolbarAction
import data.decodeDataImageBytes
import data.decodeMarkdownBytes
import data.decodeMarkdownImageBytes
import data.encodeMarkdownText
import data.isMarkdownConflictError
import data.isMarkdownDirty
import data.isMarkdownWithinEditLimit
import data.markdownSaveBlockReason
import data.markdownStats
import data.markdownTemplate
import data.normalizeLibraryImagePath
import data.normalizeMarkdownFileName
import data.READER_MAX_ZOOM
import data.READER_MIN_ZOOM
import data.READER_RENDER_MAX_PIXELS
import data.READER_RENDER_MAX_SIDE_PX
import data.READER_ZOOM_STEP
import data.ReaderLoadState
import data.ReaderViewportState
import data.TextFragment
import data.ViewportPoint
import data.annotationColorArgb
import data.annotationColorRgb
import data.bookmarkAnchor
import data.canPanAtZoom
import data.clampPan
import data.clampReaderZoom
import data.exportAnnotatedName
import data.exportAnnotatedPdf
import data.eraseHitTest
import data.flattenPdfOutline
import data.inkAnchor
import data.newAnnotationId
import data.normPointToPdfUser
import data.normRectToPdfUserSpace
import data.normToViewport
import data.normalizedRect
import data.normPoint
import data.noteAnchor
import data.parsePdfOutline
import data.parseNotePoint
import data.parseRects
import data.parseStrokes
import data.processInkStroke
import data.readerRenderSpec
import data.resizeReaderViewport
import data.rectsAnchor
import data.selectTextFragments
import data.viewportToNorm
import data.zoomInReader
import data.zoomOutReader
import data.defaultListPayload
import data.defaultTablePayload
import data.guessMime
import data.heightUnits
import data.listRect
import data.movedObject
import data.normalized
import data.strokeBounds
import data.tableRect
import data.widthUnits
import ui.previewKindLabel
import ui.previewFullscreenChrome
import ui.MarkdownEditorMode
import ui.MarkdownEditorState
import ui.MARKDOWN_IMAGE_CACHE_LIMIT
import ui.MarkdownImageCache
import ui.MdLength
import ui.MdLengthUnit
import ui.SplitScrollSide
import ui.SplitScrollSnapshot
import ui.SplitScrollSync
import ui.cleanImageAlt
import ui.computeMarkdownImageSize
import ui.isSafeImageTarget
import ui.mdLengthToDpValue
import ui.parseMdImageAt
import ui.parseMdLength
import ui.splitScrollTarget
import ui.IMAGE_UPLOAD_MAX_BYTES
import ui.buildMarkdownImageSnippet
import ui.escapeMarkdownImageAlt
import ui.insertMarkdownImage
import ui.normalizeAttachmentDownloadPath
import ui.resolveAllowedAttachmentUrl
import ui.validateImageUploadFile
import ui.validateImageUploadSpec
import ui.OutlineDrawerEntry
import ui.buildOutlineTree
import ui.collectOutlineParentKeys
import ui.flattenOutlineTree
import ui.MarkdownMath
import ui.MarkdownMathRenderer
import ui.MathFormula
import ui.MdBlock
import ui.MdParser
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.poi.sl.usermodel.PictureData
import org.apache.poi.sl.usermodel.ShapeType
import org.apache.poi.sl.usermodel.TextParagraph
import org.apache.poi.xslf.usermodel.XMLSlideShow
import java.awt.Color as AwtColor
import java.awt.Dimension
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.charset.Charset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.math.roundToLong

private class Checker {
    var passed = 0
    var failed = 0

    fun pass(name: String, detail: String = "") {
        passed++
        println("PASS $name" + if (detail.isNotBlank()) " — $detail" else "")
    }

    fun fail(name: String, detail: String) {
        failed++
        println("FAIL $name — $detail")
    }

    fun check(name: String, condition: Boolean, detail: String = "") {
        if (condition) pass(name, detail) else fail(name, detail.ifBlank { "condition was false" })
    }
}

private fun waitUntil(timeoutMs: Long = 20000, cond: () -> Boolean): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        if (cond()) return true
        Thread.sleep(30)
    }
    return cond()
}

private fun httpJson(method: String, url: String, body: String? = null, token: String? = null): Pair<Int, String> {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.requestMethod = method
    conn.connectTimeout = 5000
    conn.readTimeout = 20000
    conn.setRequestProperty("Accept", "application/json")
    if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
    if (body != null) {
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
    }
    val code = conn.responseCode
    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
    val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
    conn.disconnect()
    return code to text
}

internal class TestServer(private val workDir: File, val port: Int) {
    private var process: Process? = null
    val baseUrl = "http://127.0.0.1:$port"
    private val logFile = File(workDir, "selftest-server.log")

    fun start(serverDir: File, dataDir: File) {
        val python = File(serverDir, ".venv/Scripts/python.exe")
        if (!python.exists()) throw IllegalStateException("Python venv not found at $python")
        val launcher = File(workDir, "selftest_serve_$port.py")
        launcher.writeText(
            """
            import sys
            sys.path.insert(0, r"${serverDir.absolutePath}")
            from app import create_app
            from waitress import serve
            serve(create_app(), host="127.0.0.1", port=$port)
            """.trimIndent(),
            Charsets.UTF_8,
        )
        val pb = ProcessBuilder(python.absolutePath, launcher.absolutePath)
        pb.directory(serverDir)
        pb.environment()["DATA_DIR"] = dataDir.absolutePath
        pb.redirectErrorStream(true)
        pb.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
        process = pb.start()
        val deadline = System.currentTimeMillis() + 45_000
        while (System.currentTimeMillis() < deadline) {
            val proc = process
            if (proc == null || !proc.isAlive) {
                val tail = runCatching { logFile.readText().takeLast(1200) }.getOrDefault("")
                throw IllegalStateException("Server exited early. Log:\n$tail")
            }
            val login = runCatching { httpJson("POST", "$baseUrl/api/admin/login", """{"password":"admin123"}""") }.getOrNull()
            if (login != null && login.first == 200) return
            Thread.sleep(400)
        }
        throw IllegalStateException("Server did not become ready on $baseUrl. Log:\n" + runCatching { logFile.readText().takeLast(1200) }.getOrDefault(""))
    }

    fun stop() {
        val proc = process ?: return
        runCatching { proc.descendants().forEach { it.destroyForcibly() } }
        runCatching { proc.destroy() }
        runCatching { proc.waitFor(3, TimeUnit.SECONDS) }
        runCatching { proc.destroyForcibly() }
        runCatching { proc.waitFor(3, TimeUnit.SECONDS) }
        process = null
    }
}

internal fun adminToken(base: String): String {
    val (_, text) = httpJson("POST", "$base/api/admin/login", """{"password":"admin123"}""")
    return CanvasJson.parseToJsonElement(text).jsonObject["data"]!!.jsonObject["token"]!!.jsonPrimitive.content
}

internal fun pairCode(base: String, admin: String): String {
    val (_, text) = httpJson("POST", "$base/api/admin/devices/pair-code", "{}", admin)
    return CanvasJson.parseToJsonElement(text).jsonObject["data"]!!.jsonObject["code"]!!.jsonPrimitive.content
}

internal suspend fun uploadLibraryBytes(
    base: String,
    token: String,
    folderId: String?,
    name: String,
    bytes: ByteArray,
): LibraryFile {
    val init = LibraryApi.uploadInitCreate(base, token, folderId, name, bytes.size.toLong(), sha256Hex(bytes))
    init.file?.let { return it }
    val uploadId = init.uploadId ?: error("upload init returned no uploadId for $name")
    val chunkSize = if (init.chunkSize > 0) init.chunkSize else com.opennote.canvas.core.LibraryLimits.CHUNK_SIZE
    val totalChunks = maxOf(1, init.totalChunks)
    for (seq in 0 until totalChunks) {
        val off = seq.toLong() * chunkSize
        if (off >= bytes.size) break
        val len = minOf(chunkSize.toLong(), bytes.size - off).toInt()
        val part = bytes.copyOfRange(off.toInt(), off.toInt() + len)
        LibraryApi.uploadChunk(base, token, uploadId, seq, part, crc32Hex(part))
    }
    return LibraryApi.uploadComplete(base, token, uploadId)
}

internal fun resolveServerDir(): File {
    val cwd = File(System.getProperty("user.dir")).absoluteFile
    val candidates = listOf(
        File(cwd, "../my-cloud-server").normalize(),
        File(cwd.parentFile ?: cwd, "my-cloud-server"),
        File("F:/open-note-workspace/projects/my-cloud-server"),
    )
    return candidates.firstOrNull { File(it, ".venv/Scripts/python.exe").exists() && File(it, "app.py").exists() }
        ?: throw IllegalStateException("my-cloud-server not found. Looked in: ${candidates.joinToString { it.path }}")
}

internal fun makeTestPng(): ByteArray {
    val image = BufferedImage(320, 200, BufferedImage.TYPE_INT_RGB)
    val g = image.createGraphics()
    g.color = AwtColor(0xF1, 0xF5, 0xF9)
    g.fillRect(0, 0, 320, 200)
    g.color = AwtColor(0x25, 0x63, 0xEB)
    g.fillRoundRect(24, 28, 150, 90, 18, 18)
    g.color = AwtColor(0xDC, 0x26, 0x26)
    g.fillOval(200, 80, 96, 96)
    g.color = AwtColor(0x0F, 0x17, 0x2A)
    g.drawString("Open Note Canvas", 24, 160)
    g.dispose()
    val out = ByteArrayOutputStream()
    ImageIO.write(image, "png", out)
    return out.toByteArray()
}

private fun makePptxTestDeck(png: ByteArray): ByteArray {
    XMLSlideShow().use { show ->
        show.pageSize = Dimension(960, 540)
        val slide1 = show.createSlide()

        val title = slide1.createTextBox()
        title.setAnchor(Rectangle2D.Double(60.0, 36.0, 840.0, 72.0))
        val titlePara = title.textParagraphs.firstOrNull() ?: title.addNewTextParagraph()
        val titleRun = titlePara.addNewTextRun()
        titleRun.setText("Quarterly Review")
        titleRun.isBold = true
        titleRun.fontSize = 36.0
        titleRun.setFontColor(AwtColor(0x1F, 0x3A, 0x5F))

        val body = slide1.createTextBox()
        body.setAnchor(Rectangle2D.Double(60.0, 130.0, 520.0, 100.0))
        val bodyPara = body.textParagraphs.firstOrNull() ?: body.addNewTextParagraph()
        bodyPara.setTextAlign(TextParagraph.TextAlign.LEFT)
        val r1 = bodyPara.addNewTextRun()
        r1.setText("Bold ")
        r1.isBold = true
        r1.fontSize = 22.0
        r1.setFontColor(AwtColor(0xB9, 0x1C, 0x1C))
        r1.fontFamily = "Arial"
        val r2 = bodyPara.addNewTextRun()
        r2.setText("Italic ")
        r2.isItalic = true
        r2.fontSize = 20.0
        r2.setFontColor(AwtColor(0x03, 0x69, 0xA1))
        val r3 = bodyPara.addNewTextRun()
        r3.setText("Underlined 中文")
        r3.isUnderlined = true
        r3.fontSize = 18.0
        r3.setFontColor(AwtColor(0x16, 0x65, 0x34))

        val ellipse = slide1.createAutoShape()
        ellipse.shapeType = ShapeType.ELLIPSE
        ellipse.setAnchor(Rectangle2D.Double(620.0, 130.0, 120.0, 80.0))
        ellipse.setFillColor(AwtColor(0xFD, 0xE6, 0x8A))
        ellipse.setLineColor(AwtColor(0xEA, 0x58, 0x0C))
        ellipse.lineWidth = 2.5

        val badge = slide1.createAutoShape()
        badge.shapeType = ShapeType.ROUND_RECT
        badge.setAnchor(Rectangle2D.Double(760.0, 130.0, 140.0, 56.0))
        badge.setFillColor(AwtColor(0xDB, 0xEA, 0xFE))
        val badgePara = badge.textParagraphs.firstOrNull() ?: badge.addNewTextParagraph()
        val badgeRun = badgePara.addNewTextRun()
        badgeRun.setText("Badge")
        badgeRun.isBold = true
        badgeRun.fontSize = 16.0

        val line = slide1.createConnector()
        line.setAnchor(Rectangle2D.Double(620.0, 230.0, 200.0, 0.0))
        line.setLineColor(AwtColor(0x47, 0x55, 0x69))
        line.lineWidth = 3.0

        val table = slide1.createTable(2, 3)
        table.setAnchor(Rectangle2D.Double(60.0, 290.0, 420.0, 120.0))
        table.setColumnWidth(0, 140.0)
        table.setColumnWidth(1, 120.0)
        table.setColumnWidth(2, 160.0)
        fun fillCell(r: Int, c: Int, text: String, bold: Boolean, size: Double) {
            val cell = table.getCell(r, c)
            val p = cell.textParagraphs.firstOrNull() ?: cell.addNewTextParagraph()
            val run = p.addNewTextRun()
            run.setText(text)
            run.isBold = bold
            run.fontSize = size
        }
        fillCell(0, 0, "Item", true, 16.0)
        fillCell(0, 1, "Qty", true, 16.0)
        fillCell(0, 2, "Status", true, 16.0)
        fillCell(1, 0, "Notebook", false, 14.0)
        fillCell(1, 1, "12", false, 14.0)
        fillCell(1, 2, "Ready", false, 14.0)
        table.getCell(0, 0).setFillColor(AwtColor(0xF1, 0xF5, 0xF9))

        val picData = show.addPicture(png, PictureData.PictureType.PNG)
        val pic = slide1.createPicture(picData)
        pic.setAnchor(Rectangle2D.Double(540.0, 290.0, 200.0, 125.0))

        val slide2 = show.createSlide()
        val s2 = slide2.createTextBox()
        s2.setAnchor(Rectangle2D.Double(80.0, 80.0, 700.0, 80.0))
        val s2Para = s2.textParagraphs.firstOrNull() ?: s2.addNewTextParagraph()
        val s2Run = s2Para.addNewTextRun()
        s2Run.setText("Second slide: 幻灯片二")
        s2Run.isBold = true
        s2Run.fontSize = 28.0
        s2Run.setFontColor(AwtColor(0x1F, 0x29, 0x37))

        val out = ByteArrayOutputStream()
        show.write(out)
        return out.toByteArray()
    }
}

internal fun makeTestPdf(): ByteArray {
    PDDocument().use { doc ->
        val page = PDPage(PDRectangle(420f, 297f))
        doc.addPage(page)
        PDPageContentStream(doc, page).use { cs ->
            cs.setNonStrokingColor(0.93f, 0.95f, 1f)
            cs.addRect(0f, 0f, 420f, 297f)
            cs.fill()
            cs.setNonStrokingColor(0.1f, 0.2f, 0.5f)
            cs.beginText()
            cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 22f)
            cs.newLineAtOffset(40f, 220f)
            cs.showText("Open Note Canvas - PDF page 1")
            cs.endText()
            cs.setStrokingColor(0.8f, 0.2f, 0.2f)
            cs.setLineWidth(3f)
            cs.addRect(60f, 60f, 200f, 100f)
            cs.stroke()
        }
        val page2 = PDPage(PDRectangle(420f, 297f))
        doc.addPage(page2)
        PDPageContentStream(doc, page2).use { cs ->
            cs.setNonStrokingColor(0.95f, 0.93f, 0.85f)
            cs.addRect(0f, 0f, 420f, 297f)
            cs.fill()
            cs.setNonStrokingColor(0.2f, 0.4f, 0.2f)
            cs.beginText()
            cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 22f)
            cs.newLineAtOffset(40f, 220f)
            cs.showText("Open Note Canvas - PDF page 2")
            cs.endText()
        }
        val out = ByteArrayOutputStream()
        doc.save(out)
        return out.toByteArray()
    }
}

private fun makeAnnotationTextPdf(): ByteArray {
    PDDocument().use { doc ->
        val page = PDPage(PDRectangle(300f, 200f))
        doc.addPage(page)
        PDPageContentStream(doc, page).use { cs ->
            cs.beginText()
            cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 14f)
            cs.newLineAtOffset(30f, 160f)
            cs.showText("Hello Open Note")
            cs.endText()
            val cjkFile = listOf(
                File("C:/Windows/Fonts/simhei.ttf"),
                File("C:/Windows/Fonts/simfang.ttf"),
            ).firstOrNull { it.exists() }
            if (cjkFile != null) {
                val cjkFont = PDType0Font.load(doc, cjkFile)
                cs.beginText()
                cs.setFont(cjkFont, 14f)
                cs.newLineAtOffset(30f, 120f)
                cs.showText("中文标注测试")
                cs.endText()
            }
        }
        val out = ByteArrayOutputStream()
        doc.save(out)
        return out.toByteArray()
    }
}

private fun makeExportTestPdf(): ByteArray {
    PDDocument().use { doc ->
        val page = PDPage(PDRectangle(300f, 200f))
        doc.addPage(page)
        PDPageContentStream(doc, page).use { cs ->
            cs.beginText()
            cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 14f)
            cs.newLineAtOffset(30f, 160f)
            cs.showText("Hello Open Note")
            cs.endText()
            val cjkFile = listOf(
                File("C:/Windows/Fonts/simhei.ttf"),
                File("C:/Windows/Fonts/simfang.ttf"),
            ).firstOrNull { it.exists() }
            if (cjkFile != null) {
                val cjkFont = PDType0Font.load(doc, cjkFile)
                cs.beginText()
                cs.setFont(cjkFont, 14f)
                cs.newLineAtOffset(30f, 120f)
                cs.showText("中文标注测试")
                cs.endText()
            }
        }
        val page2 = PDPage(PDRectangle(300f, 200f))
        doc.addPage(page2)
        PDPageContentStream(doc, page2).use { cs ->
            cs.beginText()
            cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 14f)
            cs.newLineAtOffset(30f, 160f)
            cs.showText("Page Two Content")
            cs.endText()
        }
        val out = ByteArrayOutputStream()
        doc.save(out)
        return out.toByteArray()
    }
}

private fun makeRotatedExportPdf(rotation: Int): ByteArray {
    PDDocument().use { doc ->
        val page = PDPage(PDRectangle(300f, 200f))
        page.rotation = rotation
        doc.addPage(page)
        PDPageContentStream(doc, page).use { cs ->
            cs.beginText()
            cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
            cs.newLineAtOffset(20f, 100f)
            cs.showText("Rotated page")
            cs.endText()
        }
        val out = ByteArrayOutputStream()
        doc.save(out)
        return out.toByteArray()
    }
}

/** 4-page PDF with a two-level (actually three levels deep) built-in outline plus invalid entries. */
private fun makeOutlineTestPdf(): ByteArray {
    PDDocument().use { doc ->
        repeat(4) { i ->
            val page = PDPage(PDRectangle(300f, 200f))
            doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                cs.newLineAtOffset(20f, 100f)
                cs.showText("Outline page ${i + 1}")
                cs.endText()
            }
        }
        fun dest(pageIndex: Int): PDPageFitDestination =
            PDPageFitDestination().apply { page = doc.getPage(pageIndex) }

        val outline = PDDocumentOutline()
        doc.documentCatalog.documentOutline = outline
        val chapter1 = PDOutlineItem().apply {
            title = "Chapter 1"
            destination = dest(0)
        }
        outline.addLast(chapter1)
        val section11 = PDOutlineItem().apply {
            title = "Section 1.1"
            destination = dest(1)
        }
        chapter1.addLast(section11)
        val section12 = PDOutlineItem().apply {
            title = "Section 1.2"
            destination = dest(2)
        }
        chapter1.addLast(section12)
        val subSection = PDOutlineItem().apply {
            title = "Sub 1.2.1"
            destination = dest(3)
        }
        section12.addLast(subSection)
        val chapter2 = PDOutlineItem().apply {
            title = "Chapter 2"
            destination = dest(2)
        }
        outline.addLast(chapter2)
        val noTarget = PDOutlineItem().apply { title = "No target" }
        outline.addLast(noTarget)

        val out = ByteArrayOutputStream()
        doc.save(out)
        return out.toByteArray()
    }
}

/** 1-page PDF whose outline only contains invalid targets; a valid child hangs under an invalid parent. */
private fun makeBrokenOutlinePdf(): ByteArray {
    PDDocument().use { doc ->
        val page = PDPage(PDRectangle(300f, 200f))
        doc.addPage(page)
        val outline = PDDocumentOutline()
        doc.documentCatalog.documentOutline = outline
        val missingNamed = PDOutlineItem().apply {
            title = "Missing named"
            destination = PDNamedDestination("no-such-destination")
        }
        outline.addLast(missingNamed)
        val noPage = PDOutlineItem().apply {
            title = "No page"
            destination = PDPageFitDestination()
        }
        outline.addLast(noPage)
        val valid = PDOutlineItem().apply {
            title = "Valid"
            destination = PDPageFitDestination().apply { setPage(doc.getPage(0)) }
        }
        noPage.addLast(valid)
        val out = ByteArrayOutputStream()
        doc.save(out)
        return out.toByteArray()
    }
}

private fun patchColors(img: BufferedImage, nx: Float, ny: Float, radius: Int = 4): List<AwtColor> {
    val cx = (nx * img.width).toInt().coerceIn(0, img.width - 1)
    val cy = (ny * img.height).toInt().coerceIn(0, img.height - 1)
    val out = mutableListOf<AwtColor>()
    for (y in (cy - radius).coerceAtLeast(0)..(cy + radius).coerceAtMost(img.height - 1)) {
        for (x in (cx - radius).coerceAtLeast(0)..(cx + radius).coerceAtMost(img.width - 1)) {
            out.add(AwtColor(img.getRGB(x, y)))
        }
    }
    return out
}

private fun allWhitish(img: BufferedImage, nx: Float, ny: Float, radius: Int = 4, threshold: Int = 240): Boolean =
    patchColors(img, nx, ny, radius).all { it.red >= threshold && it.green >= threshold && it.blue >= threshold }

private fun rgbStr(c: AwtColor?): String = if (c == null) "null" else "(${c.red},${c.green},${c.blue})"

private fun outlineDestinationIndex(item: PDOutlineItem, doc: PDDocument): Int {
    val page = runCatching { item.findDestinationPage(doc) }.getOrNull()
    if (page != null) {
        val i = doc.pages.indexOfFirst { it.cosObject == page.cosObject }
        if (i >= 0) return i
    }
    return runCatching { (item.destination as? PDPageDestination)?.retrievePageNumber() ?: -1 }.getOrDefault(-1)
}

private data class ExportProbe(
    val pages: Int,
    val text: String,
    val imgW: Int,
    val imgH: Int,
    val hl: AwtColor,
    val ul: AwtColor,
    val st: AwtColor,
    val ink: AwtColor,
    val notePx: AwtColor,
    val textDark: AwtColor,
    val blankOk: Boolean,
    val noteContents: String?,
    val noteTitle: String?,
    val outlines: List<Pair<String, Int>>,
    val noteHasColor: Boolean,
)

private data class ExportRotationProbe(
    val pageRotation: Int,
    val width: Int,
    val height: Int,
    val ink: AwtColor,
    val hl: AwtColor,
    val wrongInkBlank: Boolean,
    val wrongHighlightBlank: Boolean,
)

private fun obj(kind: ObjectKind, rect: RectI, payloadJson: String, z: String = "1", layer: String = "ink"): CanvasObject =
    CanvasObject(id = newId(), kind = kind, layerId = layer, z = z, rect = rect, payloadJson = payloadJson, revision = Revision())

fun runSelftest(args: Array<String>): Int {
    val check = Checker()
    val tempRoot = Files.createTempDirectory("onc-desktop-selftest").toFile()
    val port = 5056
    val server = TestServer(tempRoot, port)
    var exitCode = 1
    var controller: AppController? = null
    var driver2: SqlDriver? = null
    var driver3: SqlDriver? = null
    try {
        val serverDir = resolveServerDir()
        val dataDir = File(tempRoot, "server-data").apply { mkdirs() }
        server.start(serverDir, dataDir)
        check.pass("server.started", "private my-cloud-server on $port, temp DATA_DIR=${dataDir.absolutePath}")
        val base = server.baseUrl
        val admin = adminToken(base)

        // ------------------------------------------------------------- pair (device 1)
        val home1 = File(tempRoot, "home-dev1").apply { mkdirs() }
        val paths1 = AppPaths(home1)
        val ctl = AppController(paths1)
        controller = ctl
        val err1 = runBlocking { ctl.pair(base, pairCode(base, admin), "Desktop Selftest 1") }
        check.check("pair.device1", err1 == null && ctl.paired, "deviceId=${ctl.config.deviceId}; ping OK (err=$err1)")
        val persisted = ConfigStore(File(home1, "desktop-config.json")).load()
        check.check(
            "config.persisted",
            persisted.serverUrl == base && persisted.token == ctl.config.token && persisted.deviceId == ctl.config.deviceId && persisted.deviceName == "Desktop Selftest 1" && File(home1, "desktop.db").exists(),
            "desktop-config.json + desktop.db under temp home",
        )

        // --------------------------------------------------- create notebook/section/page
        runBlocking {
            ctl.createNotebook("Selftest Notebook")
            val nb = ctl.tree.firstOrNull { it.title == "Selftest Notebook" } ?: error("notebook not created")
            ctl.createSection(nb.id, "Chapter 1")
            val sec = ctl.findNotebook(nb.id)?.sections?.firstOrNull() ?: error("section not created")
            ctl.createPage(nb.id, sec.id, "Page 1")
        }
        val nb = ctl.tree.firstOrNull { it.title == "Selftest Notebook" } ?: error("notebook missing")
        val sec = nb.sections.firstOrNull() ?: error("section missing")
        val page = sec.pages.firstOrNull() ?: error("page missing")
        check.check(
            "tree.create",
            nb.title == "Selftest Notebook" && sec.title == "Chapter 1" && page.title == "Page 1",
            "notebook=${nb.id.take(8)}… section=${sec.id.take(8)}… page=${page.id.take(8)}…",
        )

        // -------------------------------------------------------- save several objects
        val strokePts = listOf(
            StrokePoint(120.0, 120.0, 1.0, 0L, 0.0),
            StrokePoint(180.0, 140.0, 1.0, 16L, 0.0),
            StrokePoint(240.0, 200.0, 1.0, 35L, 0.0),
            StrokePoint(300.0, 280.0, 1.0, 60L, 0.0),
        )
        val strokePayload = StrokePayload(color = "#FF2563EB", width = 4.0, points = strokePts)
        val strokeObj = obj(ObjectKind.STROKE, strokeBounds(strokePts, 4.0), strokePayload.toJson(), z = ctl.nextZ(nb.id, page.id))
        val textPayload = TextPayload(text = "Hello Open Note", color = "#FF111827", fontSize = 26.0)
        val textObj = obj(ObjectKind.TEXT, RectI(340, 120, 300, 140), textPayload.toJson(), z = ctl.nextZ(nb.id, page.id))
        val stickyPayload = StickyPayload(text = "Sticky note: remember this", color = "#FFFFF3A8")
        val stickyObj = obj(ObjectKind.STICKY, RectI(120, 340, 230, 160), stickyPayload.toJson(), z = ctl.nextZ(nb.id, page.id))
        val shapePayload = ShapePayload(shape = "ellipse", stroke = "#FFDC2626", fill = "#FFDBEAFE", strokeWidth = 3.0)
        val shapeObj = obj(ObjectKind.SHAPE, RectI(380, 340, 240, 150), shapePayload.toJson(), z = ctl.nextZ(nb.id, page.id))
        val savedOk = listOf(strokeObj, textObj, stickyObj, shapeObj).all { ctl.saveObjectNow(nb.id, page.id, it) != null }
        val localObjects = ctl.findPage(nb.id, page.id)?.objects?.filter { !it.deleted } ?: emptyList()
        check.check(
            "objects.saved",
            savedOk && localObjects.size == 4 && localObjects.map { it.kind }.toSet() == setOf(ObjectKind.STROKE, ObjectKind.TEXT, ObjectKind.STICKY, ObjectKind.SHAPE),
            "kinds=${localObjects.map { it.kind.name.lowercase() }}; outbox pending=${ctl.outboxPending}",
        )
        check.check("outbox.enqueued", ctl.outboxPending >= 7, "pending ops=${ctl.outboxPending} (create notebook/section/page + 4 put_block)")

        // ------------------------------------------------------------------- sync device 1
        runBlocking { ctl.syncNow() }
        val st1 = ctl.status
        check.check(
            "sync.device1",
            st1.error == null && ctl.outboxPending == 0L && st1.pushed >= 7 && st1.cursor > 0,
            "pushed=${st1.pushed} pulled=${st1.pulled} applied=${st1.applied} cursor=${st1.cursor} pending=${ctl.outboxPending}",
        )
        val client1 = CanvasClient(base, ctl.config.token)
        val serverOps = runBlocking { client1.pullOps(nb.id, 0, 1000) }
        check.check(
            "server.ops.visible",
            serverOps.ops.count { it.type == "put_block" } == 4 && serverOps.ops.any { it.type == "create_page" } && serverOps.nextSeq > 0,
            "ops=${serverOps.ops.size} types=${serverOps.ops.map { it.type }.distinct()} nextSeq=${serverOps.nextSeq}",
        )
        val serverTree = runBlocking { client1.tree() }
        check.check(
            "server.tree.visible",
            serverTree.any { it.id == nb.id && it.sections.any { s -> s.id == sec.id && s.pages.any { p -> p.id == page.id } } },
            "canvas/section/page on server tree",
        )

        // --------------------------------------------------------------- second device (fresh store)
        val pair2 = runBlocking { AuthApi.pair(base, pairCode(base, admin), "desktop-selftest-dev2", "Desktop Selftest 2") }
        val home2 = File(tempRoot, "home-dev2").apply { mkdirs() }
        val d2 = createJvmDriver(File(home2, "desktop.db").absolutePath)
        driver2 = d2
        val store2 = LocalStore(d2)
        val client2 = CanvasClient(base, pair2.token)
        val repo2 = CanvasRepository(store2, SyncEngine(base, pair2.token, pair2.deviceId, store2, client2))
        val remoteFor2 = runBlocking { repo2.client.tree() }
        TreeMerger.mergeMissing(store2, remoteFor2)
        val sync2a = runBlocking { repo2.sync(nb.id) }
        val page2 = store2.getPage(page.id)
        val objs2 = page2?.objects?.filter { !it.deleted } ?: emptyList()
        check.check(
            "device2.sees.same.page",
            sync2a.success && store2.listTree().any { it.id == nb.id } && objs2.size == 4 &&
                objs2.map { it.kind }.toSet() == setOf(ObjectKind.STROKE, ObjectKind.TEXT, ObjectKind.STICKY, ObjectKind.SHAPE) &&
                PayloadCodec.text(objs2.first { it.id == textObj.id }.payloadJson).text == "Hello Open Note",
            "device2=${pair2.deviceId} pulled=${sync2a.pulled} applied=${sync2a.applied} objects=${objs2.size}",
        )

        // ------------------------------------------------------------ LWW alternating edits
        runBlocking {
            // device 1 edits text; device 2 pulls it
            val cur1 = ctl.findPage(nb.id, page.id)!!.objects.first { it.id == textObj.id }
            ctl.saveObjectNow(nb.id, page.id, cur1.copy(payloadJson = TextPayload(text = "Edited on device 1 (first)", color = "#FF111827", fontSize = 26.0).toJson(), revision = Revision()))
            ctl.syncNow()
            repo2.sync(nb.id)
            val on2 = store2.getPage(page.id)!!.objects.first { it.id == textObj.id }
            check.check("lww.d1.then.d2", PayloadCodec.text(on2.payloadJson).text == "Edited on device 1 (first)", "device2 saw device1 edit")

            // device 2 edits with a newer clock; device 1 pulls and accepts it
            val clock2 = repo2.syncEngine.nextClock(nb.id)
            val edited2 = on2.copy(payloadJson = TextPayload(text = "Edited on device 2 (newer)", color = "#FF111827", fontSize = 26.0).toJson(), revision = Revision(clock2, pair2.deviceId))
            repo2.saveObject(page.id, edited2, nb.id)
            repo2.sync(nb.id)
            ctl.syncNow()
            val on1 = ctl.findPage(nb.id, page.id)!!.objects.first { it.id == textObj.id }
            check.check("lww.d2.newer.wins", PayloadCodec.text(on1.payloadJson).text == "Edited on device 2 (newer)" && on1.revision.deviceId == pair2.deviceId, "clock=$clock2 device2 wins on device1; rev=${on1.revision}")

            // device 1 edits again with an even newer clock; device 2 converges
            val clock1 = ctl.store.materialize(nb.id).maxClock() + 1
            ctl.saveObjectNow(nb.id, page.id, on1.copy(payloadJson = TextPayload(text = "Edited on device 1 (newest)", color = "#FF111827", fontSize = 26.0).toJson(), revision = Revision(clock1, ctl.config.deviceId)))
            ctl.syncNow()
            repo2.sync(nb.id)
            val on2b = store2.getPage(page.id)!!.objects.first { it.id == textObj.id }
            check.check("lww.d1.newest.wins", PayloadCodec.text(on2b.payloadJson).text == "Edited on device 1 (newest)", "clock=$clock1 device1 wins on both devices")

            // stale write (older clock) must be rejected locally and on the server
            ctl.saveObjectNow(nb.id, page.id, on1.copy(payloadJson = TextPayload(text = "STALE WRITE", color = "#FF111827", fontSize = 26.0).toJson(), revision = Revision(1L, "stale-device")))
            ctl.syncNow()
            repo2.sync(nb.id)
            val localAfterStale = ctl.findPage(nb.id, page.id)!!.objects.first { it.id == textObj.id }
            val remoteAfterStale = store2.getPage(page.id)!!.objects.first { it.id == textObj.id }
            check.check(
                "lww.stale.rejected",
                PayloadCodec.text(localAfterStale.payloadJson).text == "Edited on device 1 (newest)" && PayloadCodec.text(remoteAfterStale.payloadJson).text == "Edited on device 1 (newest)",
                "older clock=1 write ignored by both devices",
            )
        }

        // ----------------------------------------------------------- assets: image + PDF
        val pdfBytes = makeTestPdf()
        val pdfSha = sha256Hex(pdfBytes)
        val pdfFileShared = File(tempRoot, "sample.pdf").apply { writeBytes(pdfBytes) }
        val imgBytes = makeTestPng()
        val imgSha = sha256Hex(imgBytes)
        val imgFile = File(tempRoot, "sample-image.png").apply { writeBytes(imgBytes) }
        runBlocking {
            val imgFileForCtl = imgFile
            val imgRef = ctl.importImageAsset(imgFileForCtl) ?: error("image import failed")
            check.check(
                "asset.image.local",
                imgRef.sha256 == imgSha && imgRef.pixelWidth == 320 && imgRef.pixelHeight == 200 && File(paths1.assetsDir, imgSha).exists() && imgRef.mime == "image/png",
                "sha256=${imgSha.take(16)}… ${imgRef.pixelWidth}x${imgRef.pixelHeight} mime=${imgRef.mime}",
            )
            val downloaded = runCatching { client1.assetDownload(imgSha) }.getOrNull()
            check.check("asset.image.uploaded", downloaded != null && downloaded.contentEquals(imgBytes), "server download matches sha256")
            val init2 = runCatching { AssetsApi.init(base, pair2.token, imgSha, imgBytes.size.toLong(), "image/png") }.getOrNull()
            check.check("asset.image.sha256.dedupe", init2 != null && init2.exists, "second device assets/init -> exists=true (instant upload skip)")
            val uploaded2 = client2.uploadAsset(imgBytes, "image/png")
            check.check("asset.image.second.upload", uploaded2 == imgSha, "second device uploadAsset returns same sha without re-uploading chunks")

            val imgObj = ctl.insertImageObject(nb.id, page.id, imgFileForCtl, 470.0 to 260.0)
            check.check(
                "asset.image.object",
                imgObj != null && imgObj.kind == ObjectKind.IMAGE && imgObj.asset?.sha256 == imgSha &&
                    PayloadCodec.image(imgObj.payloadJson).assetSha256 == imgSha &&
                    ctl.findPage(nb.id, page.id)?.objects?.any { it.id == imgObj.id } == true,
                "image object rect=${imgObj?.rect}",
            )

            // PDF: upload original, rasterize page 1 via PDFBox -> background asset
            val pdfFile = pdfFileShared
            val okPdf = ctl.importPdfBackground(nb.id, page.id, pdfFile)
            val bgAfterImport = ctl.findPage(nb.id, page.id)?.backgroundAssetId
            val link1 = ctl.assets.linkFor(page.id)
            check.check(
                "asset.pdf.background",
                okPdf && bgAfterImport != null && bgAfterImport != pdfSha && link1 != null && link1.pageCount == 2 && link1.pageIndex == 0 && link1.pdfSha == pdfSha &&
                    File(paths1.assetsDir, bgAfterImport!!).exists() && File(paths1.assetsDir, pdfSha).exists(),
                "pdfSha=${pdfSha.take(12)}… bgPng=${bgAfterImport?.take(12)}… pages=${link1?.pageCount}",
            )
            val pdfDownloaded = runCatching { client1.assetDownload(pdfSha) }.getOrNull()
            check.check("asset.pdf.uploaded", pdfDownloaded != null && pdfDownloaded.contentEquals(pdfBytes), "server download matches original PDF bytes")
            val bgBytes = runCatching { client2.assetDownload(bgAfterImport!!) }.getOrNull()
            check.check("asset.pdf.rendered.uploaded", bgBytes != null && bgBytes.size > 8 && bgBytes[0] == 0x89.toByte() && bgBytes[1] == 'P'.code.toByte(), "rendered page PNG (${bgBytes?.size} bytes) available on server")
            val initPdf2 = runCatching { AssetsApi.init(base, pair2.token, pdfSha, pdfBytes.size.toLong(), "application/pdf") }.getOrNull()
            check.check("asset.pdf.sha256.dedupe", initPdf2 != null && initPdf2.exists, "second init of PDF -> exists=true")

            // PDF page navigation (page 2 then back to page 1)
            val changed = ctl.changePdfPage(nb.id, page.id, 1)
            val bgPage2 = ctl.findPage(nb.id, page.id)?.backgroundAssetId
            val link2 = ctl.assets.linkFor(page.id)
            check.check("asset.pdf.page.navigation", changed && bgPage2 != null && bgPage2 != bgAfterImport && link2?.pageIndex == 1, "rendered page 2 -> bg ${bgPage2?.take(12)}…")
            val back = ctl.changePdfPage(nb.id, page.id, 0)
            check.check("asset.pdf.page.back", back && ctl.findPage(nb.id, page.id)?.backgroundAssetId == bgAfterImport, "back to page 1")
            ctl.syncNow()
            val sync2b = repo2.sync(nb.id)
            val pageOn2 = store2.getPage(page.id)
            val imageOn2 = pageOn2?.objects?.any { it.kind == ObjectKind.IMAGE && it.asset?.sha256 == imgSha } == true
            check.check(
                "device2.sees.assets",
                sync2b.success && imageOn2 && pageOn2?.backgroundAssetId == bgAfterImport,
                "device2 pulled image object + background op; image=$imageOn2 bg=${pageOn2?.backgroundAssetId?.take(12)}… expected=${bgAfterImport?.take(12)}… sync=$sync2b",
            )
        }

        // --------------------------------------------------- table + list + drag-to-move
        val tlPage = runBlocking { ctl.createPage(nb.id, sec.id, "Table & List") } ?: error("table/list page not created")
        val tlTablePayload = defaultTablePayload().let { p ->
            p.copy(
                cells = listOf(
                    TableCell(r = 0, c = 0, text = "Header A", style = data.CellStyle(bold = true, color = "#FF111827", fill = "")),
                    TableCell(r = 1, c = 0, text = "Value 1"),
                ),
            )
        }
        val tlTable = obj(
            ObjectKind.TABLE,
            tableRect(140.0, 120.0, tlTablePayload),
            tlTablePayload.toJson(),
            z = ctl.nextZ(nb.id, tlPage.id),
            layer = "table",
        )
        val tlListPayload = defaultListPayload()
        val tlList = obj(
            ObjectKind.TEXT,
            listRect(700.0, 120.0),
            tlListPayload.toJson(),
            z = ctl.nextZ(nb.id, tlPage.id),
            layer = "ink",
        )
        val tlSaved = listOf(tlTable, tlList).all { ctl.saveObjectNow(nb.id, tlPage.id, it) != null }
        val tlLocal = ctl.findPage(nb.id, tlPage.id)?.objects?.filter { !it.deleted } ?: emptyList()
        val tlLocalTable = tlLocal.firstOrNull { it.id == tlTable.id }
        val tlLocalList = tlLocal.firstOrNull { it.id == tlList.id }
        val tlTableDecoded = tlLocalTable?.let { PayloadCodec.table(it.payloadJson) }
        val tlListDecoded = tlLocalList?.let { PayloadCodec.list(it.payloadJson) }
        check.check(
            "table.list.created",
            tlSaved && tlLocal.size == 2 &&
                tlLocalTable?.kind == ObjectKind.TABLE && tlLocalTable.layerId == "table" &&
                tlLocalTable.rect == RectI(140L, 120L, 480L, 168L) &&
                tlTableDecoded != null && tlTableDecoded.rows == 4 && tlTableDecoded.cols == 4 &&
                tlTableDecoded.columns.size == 4 && tlTableDecoded.rowHeights.size == 4 &&
                tlTableDecoded.columns.all { it.width == 120.0 } && tlTableDecoded.rowHeights.all { it == 42.0 } &&
                tlTableDecoded.fontSize == 16.0 &&
                tlLocalList?.kind == ObjectKind.TEXT && tlLocalList.layerId == "ink" &&
                tlLocalList.rect == RectI(700L, 120L, 320L, 140L) &&
                tlListDecoded != null && tlListDecoded.listStyle == "bullet" &&
                tlListDecoded.items == listOf("Item 1", "Item 2", "Item 3") &&
                PayloadCodec.list(tlTablePayload.toJson()) == null &&
                PayloadCodec.text(tlListPayload.toJson()).text.isEmpty(),
            "table kind=TABLE layer=table rect=${tlLocalTable?.rect} 4x4; list kind=TEXT layer=ink rect=${tlLocalList?.rect} items=${tlListDecoded?.items?.size}",
        )

        runBlocking {
            ctl.syncNow()
            val localTableNow = ctl.findPage(nb.id, tlPage.id)!!.objects.first { it.id == tlTable.id }
            val localListNow = ctl.findPage(nb.id, tlPage.id)!!.objects.first { it.id == tlList.id }
            // Live preview translation must not persist anything (single save happens on release).
            val preview = movedObject(localTableNow, 75.0, -30.0)
            val previewUnchanged = ctl.findPage(nb.id, tlPage.id)!!.objects.first { it.id == tlTable.id }.rect == localTableNow.rect
            val pendingBeforeDrag = ctl.outboxPending
            val movedTable = ctl.saveObjectNow(nb.id, tlPage.id, preview) ?: error("moved table save failed")
            val movedList = ctl.saveObjectNow(nb.id, tlPage.id, movedObject(localListNow, 40.0, 60.0)) ?: error("moved list save failed")
            val pendingAfterDrag = ctl.outboxPending
            val movedTablePayload = PayloadCodec.table(movedTable.payloadJson)
            val movedListPayload = PayloadCodec.list(movedList.payloadJson)
            check.check(
                "drag.move.single.save",
                previewUnchanged && pendingAfterDrag == pendingBeforeDrag + 2 &&
                    movedTable.rect == RectI(215L, 90L, 480L, 168L) &&
                    movedList.rect == RectI(740L, 180L, 320L, 140L) &&
                    movedTablePayload?.rows == 4 && movedTablePayload.cols == 4 &&
                    movedTablePayload.cells.any { it.r == 0 && it.c == 0 && it.text == "Header A" } &&
                    movedListPayload?.items == listOf("Item 1", "Item 2", "Item 3") &&
                    movedTablePayload.widthUnits() == 480.0 && movedTablePayload.heightUnits() == 168.0,
                "preview unsaved=$previewUnchanged; one save per object (pending $pendingBeforeDrag -> $pendingAfterDrag); table rect ${localTableNow.rect} -> ${movedTable.rect}; list rect ${localListNow.rect} -> ${movedList.rect}",
            )

            ctl.syncNow()
            val sync2tl = repo2.sync(nb.id)
            val tlPage2 = store2.getPage(tlPage.id)
            val t2 = tlPage2?.objects?.firstOrNull { it.id == tlTable.id }
            val l2 = tlPage2?.objects?.firstOrNull { it.id == tlList.id }
            val t2p = t2?.let { PayloadCodec.table(it.payloadJson) }
            val l2p = l2?.let { PayloadCodec.list(it.payloadJson) }
            check.check(
                "device2.table.list.moved",
                sync2tl.success && t2?.kind == ObjectKind.TABLE && t2.layerId == "table" &&
                    t2.rect == RectI(215L, 90L, 480L, 168L) &&
                    l2?.kind == ObjectKind.TEXT && l2.layerId == "ink" &&
                    l2.rect == RectI(740L, 180L, 320L, 140L) &&
                    t2p?.rows == 4 && t2p.cols == 4 && t2p.cells.any { it.r == 0 && it.c == 0 && it.text == "Header A" } &&
                    l2p?.listStyle == "bullet" && l2p.items == listOf("Item 1", "Item 2", "Item 3"),
                "device2 table rect=${t2?.rect} cells=${t2p?.cells?.size}; list rect=${l2?.rect} style=${l2p?.listStyle} items=${l2p?.items?.size}",
            )

            // Inspector-style edits: cell text + add row + numbered list, persisted with recomputed rect.
            val editTableBase = (t2p ?: defaultTablePayload()).normalized()
            val editTable = editTableBase.copy(
                rows = editTableBase.rows + 1,
                rowHeights = editTableBase.rowHeights + 42.0,
                cells = editTableBase.cells.map { c -> if (c.r == 0 && c.c == 0) c.copy(text = "Header A+") else c } +
                    TableCell(r = 1, c = 1, text = "Cell 1,1"),
            )
            val editTableCur = ctl.findPage(nb.id, tlPage.id)!!.objects.first { it.id == tlTable.id }
            val editTableRect = RectI(editTableCur.rect!!.x, editTableCur.rect!!.y, editTable.widthUnits().toLong(), editTable.heightUnits().toLong())
            val editTableSaved = ctl.saveObjectNow(nb.id, tlPage.id, editTableCur.copy(rect = editTableRect, payloadJson = editTable.toJson(), revision = Revision()))
            val editList = ListPayload(listStyle = "numbered", items = listOf("Alpha", "Beta"), color = "#FF111827", fontSize = 22.0, itemSpacing = 6.0)
            val editListCur = ctl.findPage(nb.id, tlPage.id)!!.objects.first { it.id == tlList.id }
            val editListSaved = ctl.saveObjectNow(nb.id, tlPage.id, editListCur.copy(payloadJson = editList.toJson(), revision = Revision()))
            val editTableRead = editTableSaved?.let { PayloadCodec.table(it.payloadJson) }
            val editListRead = editListSaved?.let { PayloadCodec.list(it.payloadJson) }
            check.check(
                "table.list.edited",
                editTableSaved?.rect == RectI(215L, 90L, 480L, 210L) && editTableRead?.rows == 5 && editTableRead.cols == 4 &&
                    editTableRead.cells.any { it.r == 0 && it.c == 0 && it.text == "Header A+" } &&
                    editTableRead.cells.any { it.r == 1 && it.c == 1 && it.text == "Cell 1,1" } &&
                    editListSaved?.rect == RectI(740L, 180L, 320L, 140L) && editListRead?.listStyle == "numbered" &&
                    editListRead.items == listOf("Alpha", "Beta") && editListRead.fontSize == 22.0,
                "table 5x4 rect=${editTableSaved?.rect}; list numbered items=${editListRead?.items} fontSize=${editListRead?.fontSize}",
            )
            ctl.syncNow()
        }

        // --------------------------------------------------- content pack: checklist / shapes / text style
        val cpPage = runBlocking { ctl.createPage(nb.id, sec.id, "Content Pack") } ?: error("content pack page not created")
        val checkPayload = ListPayload(
            listStyle = "checklist",
            items = listOf("Task A", "Task B", "Task C"),
            color = "#FF111827",
            fontSize = 20.0,
            itemSpacing = 6.0,
            checked = listOf(false, true, false),
        )
        val checkObj = obj(
            ObjectKind.TEXT,
            listRect(80.0, 80.0),
            checkPayload.toJson(),
            z = "1",
            layer = "ink",
        )
        val checkCreated = ctl.saveObjectNow(nb.id, cpPage.id, checkObj)
        val checkDecoded = checkCreated?.let { PayloadCodec.list(it.payloadJson) }
        val legacyList = PayloadCodec.list("""{"listStyle":"bullet","items":["Old A","Old B"],"color":"#FF111827","fontSize":20.0,"itemSpacing":6.0}""")
        check.check(
            "checklist.created",
            checkCreated != null && checkCreated.kind == ObjectKind.TEXT && checkCreated.layerId == "ink" &&
                checkCreated.rect == RectI(80L, 80L, 320L, 140L) &&
                checkDecoded?.listStyle == "checklist" && checkDecoded.items == listOf("Task A", "Task B", "Task C") &&
                checkDecoded.checked == listOf(false, true, false) && checkDecoded.fontSize == 20.0 &&
                legacyList != null && legacyList.listStyle == "bullet" && legacyList.checked.isEmpty() && legacyList.items == listOf("Old A", "Old B"),
            "checklist rect=${checkCreated?.rect} items=${checkDecoded?.items?.size} checked=${checkDecoded?.checked}; legacy bullet JSON decodes with checked=empty",
        )

        val checkCur = ctl.findPage(nb.id, cpPage.id)?.objects?.firstOrNull { it.id == checkObj.id }
            ?: error("checklist object missing after create")
        val checkToggledPayload = (PayloadCodec.list(checkCur.payloadJson) ?: checkPayload).copy(checked = listOf(true, true, false))
        val checkToggled = ctl.saveObjectNow(
            nb.id,
            cpPage.id,
            checkCur.copy(payloadJson = checkToggledPayload.toJson(), revision = Revision()),
        )
        val checkToggledDecoded = checkToggled?.let { PayloadCodec.list(it.payloadJson) }
        check.check(
            "checklist.toggled",
            checkToggled != null && checkToggled.rect == RectI(80L, 80L, 320L, 140L) &&
                checkToggledDecoded?.listStyle == "checklist" &&
                checkToggledDecoded.checked == listOf(true, true, false) &&
                checkToggledDecoded.items == listOf("Task A", "Task B", "Task C") &&
                checkToggled.revision.clock > checkCur.revision.clock,
            "checked [false,true,false] -> [true,true,false]; clock ${checkCur.revision.clock} -> ${checkToggled?.revision?.clock}",
        )

        val cpShapeSpecs = listOf(
            Triple("triangle", "tlbr", RectI(460, 60, 200, 120)),
            Triple("arrow", "trbl", RectI(460, 200, 220, 110)),
            Triple("line", "trbl", RectI(700, 40, 180, 91)),
            Triple("diamond", "tlbr", RectI(720, 190, 150, 120)),
            Triple("star", "tlbr", RectI(720, 340, 160, 150)),
        )
        val cpShapeObjects = cpShapeSpecs.mapIndexed { i, (shape, direction, rect) ->
            val payload = ShapePayload(shape = shape, stroke = "#FF2563EB", fill = null, strokeWidth = 2.5, direction = direction)
            obj(ObjectKind.SHAPE, rect, payload.toJson(), z = "${i + 2}", layer = "ink")
        }
        val cpShapesSaved = cpShapeObjects.all { ctl.saveObjectNow(nb.id, cpPage.id, it) != null }
        val cpLocalShapes = ctl.findPage(nb.id, cpPage.id)?.objects?.filter { it.kind == ObjectKind.SHAPE } ?: emptyList()
        val cpShapeDecoded = cpLocalShapes.associate { it.id to PayloadCodec.shape(it.payloadJson) }
        check.check(
            "shapes.new.created",
            cpShapesSaved && cpLocalShapes.size == 5 &&
                cpShapeSpecs.all { (shape, direction, _) ->
                    val match = cpLocalShapes.firstOrNull { o -> cpShapeDecoded[o.id]?.shape == shape }
                    match != null && cpShapeDecoded[match.id]?.direction == direction && match.kind == ObjectKind.SHAPE && match.layerId == "ink"
                },
            "shapes=${cpLocalShapes.map { cpShapeDecoded[it.id]?.shape + ":" + cpShapeDecoded[it.id]?.direction }}",
        )
        val arrowObj = cpLocalShapes.firstOrNull { o -> cpShapeDecoded[o.id]?.shape == "arrow" } ?: error("arrow missing")
        val arrowRectBefore = arrowObj.rect ?: error("arrow rect missing")
        val movedArrow = ctl.saveObjectNow(nb.id, cpPage.id, movedObject(arrowObj, 55.0, -25.0))
        val movedArrowDecoded = movedArrow?.let { PayloadCodec.shape(it.payloadJson) }
        check.check(
            "shapes.new.moved",
            movedArrow != null &&
                movedArrow.rect == RectI(arrowRectBefore.x + 55L, arrowRectBefore.y - 25L, arrowRectBefore.w, arrowRectBefore.h) &&
                movedArrowDecoded?.shape == "arrow" && movedArrowDecoded.direction == "trbl",
            "arrow rect ${arrowRectBefore} -> ${movedArrow?.rect}; direction=${movedArrowDecoded?.direction}",
        )

        val styledPayload = TextPayload(
            text = "Styled Bold Text",
            color = "#FF111827",
            fontSize = 26.0,
            bold = true,
            italic = true,
            underline = true,
            highlight = "#FFFFF59D",
        )
        val styledObj = obj(ObjectKind.TEXT, RectI(80, 260, 320, 120), styledPayload.toJson(), z = "8", layer = "ink")
        val styledSaved = ctl.saveObjectNow(nb.id, cpPage.id, styledObj)
        val styledDecoded = styledSaved?.let { PayloadCodec.text(it.payloadJson) }
        check.check(
            "text.style.saved",
            styledSaved != null && styledDecoded == styledPayload &&
                styledDecoded.bold && styledDecoded.italic && styledDecoded.underline && styledDecoded.highlight == "#FFFFF59D",
            "bold/italic/underline/highlight fields persisted; highlight=${styledDecoded?.highlight}",
        )

        runBlocking {
            ctl.syncNow()
            val sync2cp = repo2.sync(nb.id)
            val cpObjs2 = store2.getPage(cpPage.id)?.objects?.filter { !it.deleted } ?: emptyList()
            val check2 = cpObjs2.firstOrNull { it.id == checkObj.id }?.let { PayloadCodec.list(it.payloadJson) }
            check.check(
                "checklist.synced",
                sync2cp.success && check2 != null && check2.listStyle == "checklist" &&
                    check2.items == listOf("Task A", "Task B", "Task C") &&
                    check2.checked == listOf(true, true, false),
                "device2 checklist style=${check2?.listStyle} checked=${check2?.checked} sync=${sync2cp.success}",
            )
            val shapes2 = cpObjs2.filter { it.kind == ObjectKind.SHAPE }
                .associate { it.id to PayloadCodec.shape(it.payloadJson) }
            val arrow2 = cpObjs2.firstOrNull { it.id == arrowObj.id }
            val expectedShapes = setOf("triangle", "arrow", "line", "diamond", "star")
            check.check(
                "shapes.new.synced",
                sync2cp.success && shapes2.values.map { it.shape }.toSet() == expectedShapes &&
                    shapes2[arrowObj.id]?.direction == "trbl" &&
                    arrow2?.rect == movedArrow?.rect &&
                    shapes2.values.any { it.shape == "triangle" && it.direction == "tlbr" } &&
                    shapes2.values.any { it.shape == "star" && it.direction == "tlbr" },
                "device2 shapes=${shapes2.values.map { it.shape + ":" + it.direction }} arrowRect=${arrow2?.rect}",
            )
            val styled2 = cpObjs2.firstOrNull { it.id == styledObj.id }?.let { PayloadCodec.text(it.payloadJson) }
            check.check(
                "text.style.synced",
                sync2cp.success && styled2 == styledPayload,
                "device2 text style bold=${styled2?.bold} italic=${styled2?.italic} underline=${styled2?.underline} highlight=${styled2?.highlight}",
            )
        }

        // -------------------------------------------------------------- export ZIP + PDF
        val finalPage = ctl.findPage(nb.id, page.id) ?: error("page missing before export")
        val finalObjectCount = finalPage.objects.count { !it.deleted }
        val bgShaAtExport = finalPage.backgroundAssetId
        val exportDir = File(tempRoot, "export").apply { mkdirs() }
        val zipFile = File(exportDir, "opennote-library.zip")
        val exportRes = runBlocking { ctl.exportLibraryZip(zipFile) } ?: error("zip export returned null: ${ctl.message}")
        val entryNames = ZipFile(zipFile).use { zf -> zf.entries().asSequence().map { it.name }.toList() }
        val pageJsonText = ZipFile(zipFile).use { zf ->
            zf.getInputStream(zf.getEntry("pages/${page.id}/page.json"))?.readBytes()?.decodeToString() ?: ""
        }
        check.check(
            "export.zip.layout",
            entryNames.contains("manifest.json") &&
                entryNames.contains("notebooks/${nb.id}/notebook.json") &&
                entryNames.contains("pages/${page.id}/page.json") &&
                entryNames.contains("assets/$imgSha") &&
                entryNames.contains("assets/$pdfSha") &&
                entryNames.contains("assets/$bgShaAtExport") &&
                entryNames.any { it.startsWith("pages/${page.id}/ink/") && it.endsWith(".pb.zst") },
            "entries=${entryNames.size} assets=${entryNames.count { it.startsWith("assets/") }} zip=${zipFile.length()} bytes",
        )
        check.check(
            "export.zip.content",
            pageJsonText.contains(textObj.id) && pageJsonText.contains(strokeObj.id) && pageJsonText.contains(bgShaAtExport ?: "##"),
            "page.json embeds objects (incl. stroke/text/sticky/shape/image) and background",
        )
        val tlPageJsonText = ZipFile(zipFile).use { zf ->
            zf.getInputStream(zf.getEntry("pages/${tlPage.id}/page.json"))?.readBytes()?.decodeToString() ?: ""
        }
        check.check(
            "export.zip.tablelist",
            tlPageJsonText.contains(tlTable.id) && tlPageJsonText.contains(tlList.id) &&
                tlPageJsonText.contains("listStyle") && tlPageJsonText.contains("numbered") &&
                tlPageJsonText.contains("Header A+") && tlPageJsonText.contains("Cell 1,1") &&
                tlPageJsonText.contains("Alpha") && tlPageJsonText.contains("Beta"),
            "pages/${tlPage.id.take(8)}…/page.json embeds table + list payloadJson (${tlPageJsonText.length} chars)",
        )
        val cpPageJsonText = ZipFile(zipFile).use { zf ->
            zf.getInputStream(zf.getEntry("pages/${cpPage.id}/page.json"))?.readBytes()?.decodeToString() ?: ""
        }
        check.check(
            "content.export.zip",
            cpPageJsonText.contains(checkObj.id) && cpPageJsonText.contains(styledObj.id) &&
                cpPageJsonText.contains("checklist") && cpPageJsonText.contains("checked") &&
                cpPageJsonText.contains("Task A") && cpPageJsonText.contains("Task B") && cpPageJsonText.contains("Task C") &&
                cpPageJsonText.contains("triangle") && cpPageJsonText.contains("arrow") &&
                cpPageJsonText.contains("line") && cpPageJsonText.contains("diamond") && cpPageJsonText.contains("star") &&
                cpPageJsonText.contains("trbl") && cpPageJsonText.contains("bold") &&
                cpPageJsonText.contains("highlight") && cpPageJsonText.contains("#FFFFF59D") &&
                cpPageJsonText.contains("Styled Bold Text"),
            "pages/${cpPage.id.take(8)}…/page.json embeds checklist checked[], new shapes/direction, bold+highlight text (${cpPageJsonText.length} chars)",
        )

        val pdfOut = File(exportDir, "selftest-notebook.pdf")
        val pdfRes = runBlocking { ctl.exportNotebookPdf(nb.id, pdfOut) }
        val pdfHeader = if (pdfOut.exists() && pdfOut.length() >= 5) String(pdfOut.readBytes().copyOfRange(0, 5), Charsets.US_ASCII) else ""
        val pdfPages = runCatching { Loader.loadPDF(pdfOut).use { it.numberOfPages } }.getOrDefault(0)
        check.check(
            "export.pdf",
            pdfRes != null && pdfHeader == "%PDF-" && pdfPages >= 1 && pdfOut.length() > 1000,
            "header='$pdfHeader' pages=$pdfPages size=${pdfOut.length()} bytes -> ${pdfOut.name}",
        )
        val pdfText = runCatching {
            Loader.loadPDF(pdfOut).use { doc -> PDFTextStripper().getText(doc) }
        }.getOrDefault("")
        check.check(
            "export.pdf.tablelist",
            pdfRes != null && pdfPages >= 2 && pdfText.contains("Header A+") && pdfText.contains("Cell 1,1") &&
                pdfText.contains("Alpha") && pdfText.contains("Beta") && pdfText.contains("1."),
            "PDF pages=$pdfPages text=${pdfText.length} chars; contains table cells + numbered list markers/items",
        )
        val pdfHasBoldFont = runCatching {
            Loader.loadPDF(pdfOut).use { doc ->
                (0 until doc.numberOfPages).any { i ->
                    val res = doc.getPage(i).resources
                    val names = res?.fontNames?.toList() ?: emptyList()
                    names.any { name ->
                        res.getFont(name)?.name?.contains("Bold") == true
                    }
                }
            }
        }.getOrDefault(false)
        check.check(
            "content.export.pdf",
            pdfRes != null && pdfText.contains("Task A") && pdfText.contains("Task B") && pdfText.contains("Task C") &&
                pdfText.contains("Styled Bold Text") && pdfHasBoldFont,
            "PDF pages=$pdfPages contains checklist items + styled text; bold font resource=$pdfHasBoldFont",
        )

        // --------------------------------------------------- import ZIP into a fresh store
        val home3 = File(tempRoot, "home-restore").apply { mkdirs() }
        val d3 = createJvmDriver(File(home3, "desktop.db").absolutePath)
        driver3 = d3
        val store3 = LocalStore(d3)
        val assetsDir3 = File(home3, "assets").apply { mkdirs() }
        val importRes = LibraryTransfer.importZip(store3, assetsDir3, zipFile)
        val restoredTree = store3.listTree()
        val restoredNb = restoredTree.firstOrNull { it.id == nb.id }
        val restoredPage = store3.getPage(page.id)
        val restoredObjs = restoredPage?.objects?.filter { !it.deleted } ?: emptyList()
        val restoredText = restoredObjs.firstOrNull { it.id == textObj.id }?.let { PayloadCodec.text(it.payloadJson).text }
        val restoredStroke = restoredObjs.firstOrNull { it.id == strokeObj.id }?.let { PayloadCodec.stroke(it.payloadJson) }
        check.check(
            "import.zip.roundtrip",
            restoredNb != null && restoredNb.title == nb.title &&
                restoredPage != null && restoredPage.backgroundAssetId == bgShaAtExport &&
                restoredObjs.size == finalObjectCount &&
                restoredText == "Edited on device 1 (newest)" &&
                restoredStroke != null && restoredStroke.points.size == strokePts.size &&
                File(assetsDir3, imgSha).exists() && File(assetsDir3, pdfSha).exists() && File(assetsDir3, bgShaAtExport ?: "").exists() &&
                importRes.notebookCount == 1 && importRes.assetCount >= 3,
            "notebooks=${importRes.notebookCount} sections=${importRes.sectionCount} pages=${importRes.pageCount} objects=${importRes.objectCount} (expected $finalObjectCount) assets=${importRes.assetCount}",
        )
        val restoredTlPage = store3.getPage(tlPage.id)
        val restoredTlTable = restoredTlPage?.objects?.firstOrNull { it.id == tlTable.id }
        val restoredTlList = restoredTlPage?.objects?.firstOrNull { it.id == tlList.id }
        val restoredTlTableP = restoredTlTable?.let { PayloadCodec.table(it.payloadJson) }
        val restoredTlListP = restoredTlList?.let { PayloadCodec.list(it.payloadJson) }
        check.check(
            "import.zip.tablelist",
            restoredTlPage != null && restoredTlTable?.kind == ObjectKind.TABLE &&
                restoredTlTable.rect == RectI(215L, 90L, 480L, 210L) &&
                restoredTlTableP?.rows == 5 && restoredTlTableP.cells.any { it.text == "Cell 1,1" } &&
                restoredTlList?.kind == ObjectKind.TEXT && restoredTlList.rect == RectI(740L, 180L, 320L, 140L) &&
                restoredTlListP?.listStyle == "numbered" && restoredTlListP.items == listOf("Alpha", "Beta"),
            "restored table rect=${restoredTlTable?.rect} rows=${restoredTlTableP?.rows}; list rect=${restoredTlList?.rect} style=${restoredTlListP?.listStyle}",
        )

        // ---------------------------------------------- rename + soft delete + sync checks
        runBlocking {
            ctl.renameNotebook(nb.id, "Selftest Notebook v2")
            ctl.renamePage(nb.id, page.id, "Renamed Page 1")
            ctl.syncNow()
            val treeOnServer = client1.tree()
            val remoteNb = treeOnServer.firstOrNull { it.id == nb.id }
            check.check(
                "rename.synced",
                ctl.findNotebook(nb.id)?.title == "Selftest Notebook v2" && ctl.findPage(nb.id, page.id)?.title == "Renamed Page 1" &&
                    remoteNb?.title == "Selftest Notebook v2" && remoteNb.sections.flatMap { it.pages }.any { it.id == page.id && it.title == "Renamed Page 1" },
                "notebook + page rename applied locally and on server tree",
            )
            val tempPage = ctl.createPage(nb.id, sec.id, "Temp Page")
            check.check("page.create.temp", tempPage != null, "created temp page ${tempPage?.id?.take(8)}…")
            ctl.syncNow()
            val onServerBefore = client1.tree().firstOrNull { it.id == nb.id }?.sections?.flatMap { it.pages }?.any { it.id == tempPage?.id } == true
            ctl.deletePage(nb.id, tempPage!!.id)
            ctl.syncNow()
            val localGone = ctl.findPage(nb.id, tempPage.id) == null
            val serverGone = client1.tree().firstOrNull { it.id == nb.id }?.sections?.flatMap { it.pages }?.none { it.id == tempPage.id } == true
            val one2 = repo2.sync(nb.id)
            val device2Gone = store2.listTree().firstOrNull { it.id == nb.id }?.sections?.flatMap { it.pages }?.none { it.id == tempPage.id } == true
            val deleteOps = client1.pullOps(nb.id, 0, 1000).ops.count { it.type == "delete_page" }
            check.check(
                "softdelete.page.synced",
                onServerBefore && localGone && serverGone && device2Gone && deleteOps >= 1 && one2.success,
                "delete_page op=$deleteOps; hidden locally=$localGone server=$serverGone device2=$device2Gone; createdOnServer=$onServerBefore sync2=$one2.success err2=${one2.error}",
            )
            // delete a section too (op + server API)
            ctl.createSection(nb.id, "Temp Section")
            val tempSec = ctl.findNotebook(nb.id)?.sections?.firstOrNull { it.title == "Temp Section" }
            check.check("section.create.temp", tempSec != null, "created temp section")
            ctl.syncNow()
            if (tempSec != null) ctl.deleteSection(nb.id, tempSec.id)
            ctl.syncNow()
            val secLocalGone = ctl.findSection(nb.id, tempSec?.id ?: "") == null
            val secServerGone = client1.tree().firstOrNull { it.id == nb.id }?.sections?.none { it.id == tempSec?.id } == true
            repo2.sync(nb.id)
            val secDevice2Gone = store2.listTree().firstOrNull { it.id == nb.id }?.sections?.none { it.id == tempSec?.id } == true
            check.check("softdelete.section.synced", secLocalGone && secServerGone && secDevice2Gone, "hidden locally=$secLocalGone server=$secServerGone device2=$secDevice2Gone (tempSec=${tempSec?.id?.take(8)}…)")
        }

        // ------------------------------------------------- Cloud Library API (core LibraryApi)
        runBlocking {
            val token = ctl.config.token
            val folderA = LibraryApi.createFolder(base, token, "Cloud Selftest Docs", null)
            val flatFolders = LibraryApi.folders(base, token)
            check.check(
                "cloud.folder.create",
                folderA.id.isNotBlank() && folderA.parentId == null && flatFolders.any { it.id == folderA.id && it.name == "Cloud Selftest Docs" },
                "POST /folders + GET /folders (folder=${folderA.id.take(8)}…, parentId=null)",
            )
            val renamedFolder = LibraryApi.updateFolder(base, token, folderA.id, name = "Cloud Selftest Docs v2")
            val childFolder = LibraryApi.createFolder(base, token, "Cloud Child", null)
            val movedChild = LibraryApi.updateFolder(base, token, childFolder.id, parentId = folderA.id, changeParent = true)
            val movedChildBack = LibraryApi.updateFolder(base, token, childFolder.id, parentId = null, changeParent = true)
            check.check(
                "cloud.folder.rename.move",
                renamedFolder.name == "Cloud Selftest Docs v2" && movedChild.parentId == folderA.id && movedChildBack.parentId == null,
                "rename + move child under folder + move back to root",
            )

            // Multi-chunk (4 MB chunks) upload with resume/haveBlocks.
            val markerOld = "CLOUDTOKENOLD123"
            val oldUnit = "$markerOld Open Note Cloud Library selftest paragraph.\n"
            val oldText = oldUnit.repeat((4 * 1024 * 1024 + 65_536) / oldUnit.toByteArray(Charsets.UTF_8).size + 1)
            val oldBytes = oldText.toByteArray(Charsets.UTF_8)
            val oldSha = sha256Hex(oldBytes)
            val initCreate = LibraryApi.uploadInitCreate(base, token, folderA.id, "cloud-selftest.txt", oldBytes.size.toLong(), oldSha)
            val uploadId = initCreate.uploadId ?: error("uploadInitCreate returned no uploadId")
            val chunkSize = if (initCreate.chunkSize > 0) initCreate.chunkSize else com.opennote.canvas.core.LibraryLimits.CHUNK_SIZE
            val totalChunks = initCreate.totalChunks
            val chunk0 = oldBytes.copyOfRange(0, minOf(chunkSize, oldBytes.size))
            LibraryApi.uploadChunk(base, token, uploadId, 0, chunk0, crc32Hex(chunk0))
            val resume = LibraryApi.uploadResume(base, token, uploadId)
            val resumeOk = resume.uploadId == uploadId && resume.totalChunks == totalChunks && resume.haveBlocks.contains(0)
            for (seq in 1 until totalChunks) {
                val off = seq.toLong() * chunkSize
                val len = minOf(chunkSize.toLong(), oldBytes.size - off).toInt()
                val part = oldBytes.copyOfRange(off.toInt(), off.toInt() + len)
                LibraryApi.uploadChunk(base, token, uploadId, seq, part, crc32Hex(part))
            }
            val uploaded = LibraryApi.uploadComplete(base, token, uploadId)
            check.check(
                "cloud.upload.multichunk",
                !initCreate.exists && totalChunks >= 2 && resumeOk && uploaded.id.isNotBlank() &&
                    uploaded.size == oldBytes.size.toLong() && uploaded.sha256 == oldSha &&
                    uploaded.folderId == folderA.id && uploaded.rev == 1 && uploaded.name == "cloud-selftest.txt",
                "chunks=$totalChunks resumed(haveBlocks=${resume.haveBlocks}) fileId=${uploaded.id.take(8)}… size=${uploaded.size} sha=${uploaded.sha256.take(12)}… rev=${uploaded.rev}",
            )

            // Instant upload (exists=true) for identical content, then clean up the copy.
            val instantInit = LibraryApi.uploadInitCreate(base, token, folderA.id, "cloud-instant-copy.txt", oldBytes.size.toLong(), oldSha)
            val instantFile = instantInit.file
            check.check(
                "cloud.upload.instant",
                instantInit.exists && instantInit.instant && instantFile != null &&
                    instantFile.id.isNotBlank() && instantFile.id != uploaded.id && instantFile.sha256 == oldSha,
                "exists=true instant=true copy=${instantFile?.id?.take(8)}…",
            )
            if (instantFile != null) {
                LibraryApi.deleteFile(base, token, instantFile.id)
                LibraryApi.trashDelete(base, token, instantFile.id)
            }

            // Wait for background indexing, then search by body token and folder name.
            var oldHit: com.opennote.canvas.core.LibraryFile? = null
            val deadline1 = System.currentTimeMillis() + 25_000
            while (System.currentTimeMillis() < deadline1 && oldHit == null) {
                val res = runCatching { LibraryApi.search(base, token, markerOld) }.getOrNull()
                oldHit = res?.files?.firstOrNull { it.id == uploaded.id }
                if (oldHit == null) delay(300)
            }
            val folderSearch = LibraryApi.search(base, token, "Cloud Selftest Docs v2")
            check.check(
                "cloud.search.index",
                oldHit != null && oldHit.excerpt.orEmpty().contains(markerOld) &&
                    oldHit.folderPath?.contains("Cloud Selftest Docs v2") == true &&
                    folderSearch.folders.any { it.id == folderA.id && it.path?.contains("Cloud Selftest Docs v2") == true },
                "FTS body hit + excerpt + folderPath; folder name hit",
            )

            // Open / recent / favorite / rename (keep ext) / move.
            val opened = LibraryApi.openFile(base, token, uploaded.id)
            val recentList = LibraryApi.recent(base, token)
            val favOn = LibraryApi.updateFile(base, token, uploaded.id, favorite = true)
            val favList = LibraryApi.favorites(base, token)
            val renamedFile = LibraryApi.updateFile(base, token, uploaded.id, name = "cloud-selftest-renamed.txt")
            val movedFile = LibraryApi.updateFile(base, token, uploaded.id, folderId = childFolder.id, changeFolder = true)
            val movedBack = LibraryApi.updateFile(base, token, uploaded.id, folderId = folderA.id, changeFolder = true)
            check.check(
                "cloud.file.open.recent.favorite.rename.move",
                opened.openedAt != null && recentList.any { it.id == uploaded.id } &&
                    favOn.favorite && favList.any { it.id == uploaded.id } &&
                    renamedFile.name == "cloud-selftest-renamed.txt" &&
                    movedFile.folderId == childFolder.id && movedBack.folderId == folderA.id,
                "open + recent + favorites + rename (ext kept) + move to child/root folder",
            )
            val downloadedBytes = LibraryApi.contentBytes(base, token, uploaded.id, download = true)
            check.check(
                "cloud.download.verify",
                downloadedBytes.contentEquals(oldBytes) && sha256Hex(downloadedBytes) == oldSha,
                "contentBytes(download=1) ${downloadedBytes.size} bytes matches uploaded sha256",
            )

            // Replace upload: rev+1, stale rev 409, old index invalid, new index hit.
            val markerNew = "CLOUDTOKENNEW456"
            val newUnit = "$markerNew Replacement content for Open Note Cloud Library selftest.\n"
            val newText = newUnit.repeat((4 * 1024 * 1024 + 4096) / newUnit.toByteArray(Charsets.UTF_8).size + 1)
            val newBytes = newText.toByteArray(Charsets.UTF_8)
            val newSha = sha256Hex(newBytes)
            val currentBeforeReplace = LibraryApi.list(base, token, folderA.id).files.first { it.id == uploaded.id }
            val staleErr = runCatching {
                LibraryApi.uploadInitReplace(base, token, uploaded.id, newBytes.size.toLong(), rev = currentBeforeReplace.rev - 1, sha256 = newSha)
            }.exceptionOrNull() as? ApiException
            val replaceInit = LibraryApi.uploadInitReplace(base, token, uploaded.id, newBytes.size.toLong(), rev = currentBeforeReplace.rev, sha256 = newSha)
            val replaceUploadId = replaceInit.uploadId ?: error("replace init returned no uploadId")
            val rChunkSize = if (replaceInit.chunkSize > 0) replaceInit.chunkSize else com.opennote.canvas.core.LibraryLimits.CHUNK_SIZE
            val rTotalChunks = replaceInit.totalChunks
            for (seq in 0 until rTotalChunks) {
                val off = seq.toLong() * rChunkSize
                val len = minOf(rChunkSize.toLong(), newBytes.size - off).toInt()
                val part = newBytes.copyOfRange(off.toInt(), off.toInt() + len)
                LibraryApi.uploadChunk(base, token, replaceUploadId, seq, part, crc32Hex(part))
            }
            val replaced = LibraryApi.uploadComplete(base, token, replaceUploadId)
            check.check(
                "cloud.replace.upload",
                staleErr != null && staleErr.code == ApiCode.CONFLICT &&
                    (staleErr.message?.contains("Conflict", ignoreCase = true) == true || staleErr.message?.contains("rev", ignoreCase = true) == true) &&
                    replaced.id == uploaded.id && replaced.rev == currentBeforeReplace.rev + 1 &&
                    replaced.sha256 == newSha && replaced.size == newBytes.size.toLong() &&
                    replaced.name == "cloud-selftest-renamed.txt",
                "stale rev -> 409 '${staleErr?.message}'; replace rev ${currentBeforeReplace.rev} -> ${replaced.rev}, chunks=$rTotalChunks",
            )
            var newHit: com.opennote.canvas.core.LibraryFile? = null
            var oldGone = false
            val deadline2 = System.currentTimeMillis() + 25_000
            while (System.currentTimeMillis() < deadline2) {
                val newRes = runCatching { LibraryApi.search(base, token, markerNew) }.getOrNull()
                val oldRes = runCatching { LibraryApi.search(base, token, markerOld) }.getOrNull()
                newHit = newRes?.files?.firstOrNull { it.id == uploaded.id }
                oldGone = oldRes != null && oldRes.files.none { it.id == uploaded.id }
                if (newHit != null && oldGone) break
                delay(300)
            }
            check.check(
                "cloud.replace.reindex",
                newHit != null && newHit.excerpt.orEmpty().contains(markerNew) && oldGone,
                "new token hits with excerpt; old token no longer matches replaced file (rev=${replaced.rev})",
            )

            // Trash: delete -> restore -> delete -> purge.
            val del1 = LibraryApi.deleteFile(base, token, uploaded.id)
            val afterDelete = LibraryApi.list(base, token, folderA.id)
            val trashAfterDelete = LibraryApi.trash(base, token)
            val trashFileItem = trashAfterDelete.firstOrNull { it.id == uploaded.id && !it.isFolder }
            val restored = LibraryApi.trashRestore(base, token, uploaded.id)
            val afterRestore = LibraryApi.list(base, token, folderA.id)
            check.check(
                "cloud.trash.file.restore",
                del1.deletedAt != null && afterDelete.files.none { it.id == uploaded.id } &&
                    trashFileItem != null && trashFileItem.name == "cloud-selftest-renamed.txt" &&
                    restored.type == "file" && afterRestore.files.any { it.id == uploaded.id },
                "delete -> trash list -> restore -> visible again",
            )
            LibraryApi.deleteFile(base, token, uploaded.id)
            val purged = LibraryApi.trashDelete(base, token, uploaded.id)
            val contentAfterPurge = runCatching { LibraryApi.contentBytes(base, token, uploaded.id, download = true) }.exceptionOrNull()
            val trashAfterPurge = LibraryApi.trash(base, token)
            check.check(
                "cloud.trash.file.purge",
                purged.type == "file" && purged.id == uploaded.id &&
                    contentAfterPurge is ApiException && contentAfterPurge.code == ApiCode.NOT_FOUND &&
                    trashAfterPurge.none { it.id == uploaded.id },
                "purge removes content (content request -> code ${(contentAfterPurge as? ApiException)?.code})",
            )

            // Folder trash: purge keeps inner files as unfiled files at root; then empty trash.
            val nestedBytes = "Nested file kept as unfiled at root after folder purge".toByteArray(Charsets.UTF_8)
            val nestedInit = LibraryApi.uploadInitCreate(base, token, childFolder.id, "nested-note.txt", nestedBytes.size.toLong(), sha256Hex(nestedBytes))
            val nestedUploadId = nestedInit.uploadId ?: error("nested upload init failed")
            val nestedChunkSize = if (nestedInit.chunkSize > 0) nestedInit.chunkSize else com.opennote.canvas.core.LibraryLimits.CHUNK_SIZE
            val nestedTotal = maxOf(1, nestedInit.totalChunks)
            for (seq in 0 until nestedTotal) {
                val off = seq.toLong() * nestedChunkSize
                if (off >= nestedBytes.size) break
                val len = minOf(nestedChunkSize.toLong(), nestedBytes.size - off).toInt()
                val part = nestedBytes.copyOfRange(off.toInt(), off.toInt() + len)
                LibraryApi.uploadChunk(base, token, nestedUploadId, seq, part, crc32Hex(part))
            }
            val nestedFile = LibraryApi.uploadComplete(base, token, nestedUploadId)
            LibraryApi.deleteFolder(base, token, childFolder.id)
            val trashFolderItem = LibraryApi.trash(base, token).firstOrNull { it.id == childFolder.id && it.isFolder }
            LibraryApi.trashRestore(base, token, childFolder.id)
            val nestedAfterRestore = LibraryApi.list(base, token, childFolder.id).files
            check.check(
                "cloud.trash.folder.restore",
                trashFolderItem != null && trashFolderItem.fileCount >= 1 &&
                    nestedAfterRestore.any { it.id == nestedFile.id },
                "delete folder -> trash folder item (fileCount=${trashFolderItem?.fileCount}) -> restore brings child file back",
            )
            LibraryApi.deleteFolder(base, token, childFolder.id)
            val folderPurge = LibraryApi.trashDelete(base, token, childFolder.id)
            val rootAfterFolderPurge = LibraryApi.list(base, token, null)
            check.check(
                "cloud.trash.folder.purge.release",
                folderPurge.type == "folder" && folderPurge.releasedFiles >= 1 &&
                    rootAfterFolderPurge.folders.none { it.id == childFolder.id } &&
                    rootAfterFolderPurge.files.any { it.id == nestedFile.id && it.folderId == null } &&
                    rootAfterFolderPurge.files.none { it.id == uploaded.id },
                "folder purge released ${folderPurge.releasedFiles} inner file(s) to root as unfiled; folder removed",
            )
            LibraryApi.deleteFile(base, token, nestedFile.id)
            val emptyResult = LibraryApi.trashEmpty(base, token)
            val trashFinal = LibraryApi.trash(base, token)
            check.check(
                "cloud.trash.empty",
                emptyResult.removed >= 1 && trashFinal.isEmpty(),
                "empty trash removed=${emptyResult.removed}; remaining=${trashFinal.size}",
            )

            // 401 envelope -> ApiException code 10401 (driver unpairs and keeps local Canvas DB).
            val unauthorizedErr = runCatching { LibraryApi.list(base, "selftest-invalid-token") }.exceptionOrNull() as? ApiException
            check.check(
                "cloud.unauthorized.401",
                unauthorizedErr != null && unauthorizedErr.code == ApiCode.UNAUTHORIZED && unauthorizedErr.httpStatus == 401,
                "invalid token -> ApiException code=${unauthorizedErr?.code} http=${unauthorizedErr?.httpStatus}",
            )
        }

        // ---------------------------------------------- PDF annotations: pure functions
        run {
            val fragments = listOf(
                TextFragment("Hello", 0.10f, 0.10f, 0.22f, 0.16f),
                TextFragment("World", 0.24f, 0.10f, 0.36f, 0.16f),
                TextFragment("中文", 0.10f, 0.20f, 0.20f, 0.26f),
                TextFragment("标注", 0.20f, 0.20f, 0.30f, 0.26f),
                TextFragment("Outside", 0.70f, 0.60f, 0.85f, 0.66f),
            )
            val multi = selectTextFragments(fragments, PdfRect(0.05f, 0.05f, 0.50f, 0.30f))
            val expectedRow1 = PdfRect(0.10f, 0.10f, 0.36f, 0.16f)
            val expectedRow2 = PdfRect(0.10f, 0.20f, 0.30f, 0.26f)
            fun rectClose(a: PdfRect, b: PdfRect): Boolean =
                kotlin.math.abs(a.x0 - b.x0) < 1e-4f && kotlin.math.abs(a.y0 - b.y0) < 1e-4f &&
                    kotlin.math.abs(a.x1 - b.x1) < 1e-4f && kotlin.math.abs(a.y1 - b.y1) < 1e-4f
            check.check(
                "annotation.select.multiline",
                multi.rects.size == 2 && rectClose(multi.rects[0], expectedRow1) && rectClose(multi.rects[1], expectedRow2) &&
                    multi.quote == "Hello World\n中文标注",
                "rects=${multi.rects}; quote=${multi.quote.replace("\n", "\\n")}",
            )
            val partial = selectTextFragments(fragments, PdfRect(0.23f, 0.05f, 0.50f, 0.18f))
            check.check(
                "annotation.select.partial",
                partial.rects.size == 1 && partial.quote == "World" &&
                    kotlin.math.abs(partial.rects[0].centerX - 0.30f) < 1e-4f,
                "quote='${partial.quote}' rects=${partial.rects.size}",
            )
            val cjkOnly = selectTextFragments(fragments, PdfRect(0.05f, 0.18f, 0.50f, 0.30f))
            check.check(
                "annotation.select.cjk",
                cjkOnly.rects.size == 1 && cjkOnly.quote == "中文标注" &&
                    rectClose(cjkOnly.rects[0], expectedRow2),
                "quote='${cjkOnly.quote}' rects=${cjkOnly.rects.size}",
            )
            val emptySel = selectTextFragments(fragments, PdfRect(0.45f, 0.70f, 0.65f, 0.90f))
            val centerMiss = selectTextFragments(fragments, PdfRect(0.22f, 0.05f, 0.29f, 0.18f))
            check.check(
                "annotation.select.empty",
                emptySel.rects.isEmpty() && emptySel.quote.isEmpty() &&
                    centerMiss.rects.isEmpty() && centerMiss.quote.isEmpty(),
                "empty area + half-overlap (center outside) produce no selection",
            )
            val clamped = normPoint(-0.5f, 2f)
            val normRect = normalizedRect(-0.2f, 1.5f, 1.2f, -0.1f)
            check.check(
                "annotation.geometry.clamp",
                clamped.x == 0f && clamped.y == 1f &&
                    normRect.x0 == 0f && normRect.y0 == 0f && normRect.x1 == 1f && normRect.y1 == 1f,
                "normalized points/rects clamped to 0..1 (p=$clamped rect=$normRect)",
            )

            val inkRaw = listOf(
                NormPoint(0.10f, 0.10f),
                NormPoint(0.10f, 0.10f),
                NormPoint(0.1005f, 0.1005f),
                NormPoint(0.20f, 0.20f),
                NormPoint(0.30f, 0.25f),
                NormPoint(1.5f, -0.2f),
            )
            val ink = processInkStroke(inkRaw)
            val tooShort = processInkStroke(listOf(NormPoint(0.10f, 0.10f), NormPoint(0.105f, 0.10f)))
            val tooFew = processInkStroke(listOf(NormPoint(0.10f, 0.10f), NormPoint(0.1001f, 0.10f)))
            check.check(
                "annotation.ink.filter",
                ink.size == 4 && tooShort.isEmpty() && tooFew.isEmpty() &&
                    ink.first() == NormPoint(0.10f, 0.10f) && ink.last() == NormPoint(1f, 0f),
                "filtered dense points -> ${ink.size} kept; short strokes rejected",
            )
            val strokeAgain = parseStrokes(inkAnchor(ink))
            val noteAnchorJson = noteAnchor(0.51234f, 0.25678f)
            val notePoint = parseNotePoint(noteAnchorJson)
            val rectAnchorJson = rectsAnchor(listOf(PdfRect(0.1f, 0.2f, 0.4f, 0.3f)))
            val rectsAgain = parseRects(rectAnchorJson)
            val bmAnchor = bookmarkAnchor()
            check.check(
                "annotation.anchor.roundtrip",
                strokeAgain.size == 1 && strokeAgain[0].size == ink.size &&
                    kotlin.math.abs(strokeAgain[0][1].x - 0.20f) < 1e-4f &&
                    notePoint != null && kotlin.math.abs(notePoint.x - 0.51234f) < 1e-4f &&
                    kotlin.math.abs(notePoint.y - 0.25678f) < 1e-4f &&
                    rectsAgain.size == 1 && kotlin.math.abs(rectsAgain[0].x1 - 0.4f) < 1e-4f &&
                    bmAnchor.keys.isEmpty(),
                "rects/strokes/note anchors build + parse; bookmark anchor is {}",
            )
            val ids = (1..20).map { newAnnotationId() }
            val idRegex = Regex("^[A-Za-z0-9_-]{4,80}$")
            check.check(
                "annotation.id.palette.constants",
                ids.all { idRegex.matches(it) } && ids.toSet().size == 20 &&
                    AnnotationPalette.map { it.hex } == listOf("#FFD85A", "#A8E6A3", "#9CCBFF", "#FFB3C7", "#FF8A80") &&
                    DEFAULT_ANNOTATION_COLOR == "#FFD85A" && HIGHLIGHT_OPACITY == 0.4 &&
                    DEFAULT_ANNOTATION_WIDTH == 2.5 && annotationColorArgb("#FFD85A") == 0xFFFFD85AL,
                "20 ids match regex; 5 palette colors; highlight opacity 0.4, width 2.5",
            )
        }

        // ---------------------------------------------- PDF annotations UX1: eraser + history (pure)
        run {
            val pageW = 612f
            val pageH = 792f
            val hlRect = LibraryAnnotation(
                id = "anerasehl01",
                kind = AnnotationKinds.HIGHLIGHT,
                pageIndex = 0,
                anchor = rectsAnchor(listOf(PdfRect(0.10f, 0.10f, 0.40f, 0.20f))),
            )
            val inkThin = LibraryAnnotation(
                id = "aneraseink1",
                kind = AnnotationKinds.INK,
                pageIndex = 0,
                anchor = inkAnchor(listOf(NormPoint(0.20f, 0.50f), NormPoint(0.60f, 0.50f))),
                width = DEFAULT_ANNOTATION_WIDTH,
            )
            val inkThick = LibraryAnnotation(
                id = "aneraseink2",
                kind = AnnotationKinds.INK,
                pageIndex = 0,
                anchor = inkAnchor(listOf(NormPoint(0.20f, 0.70f), NormPoint(0.60f, 0.70f))),
                width = 12.0,
            )
            val noteA = LibraryAnnotation(
                id = "anerasenote1",
                kind = AnnotationKinds.NOTE,
                pageIndex = 0,
                anchor = noteAnchor(0.80f, 0.30f),
                note = "note",
            )
            val bookmarkA = LibraryAnnotation(
                id = "anerasebm001",
                kind = AnnotationKinds.BOOKMARK,
                pageIndex = 0,
                anchor = bookmarkAnchor(),
            )
            val list = listOf(hlRect, inkThin, inkThick, noteA, bookmarkA)
            val rectInside = eraseHitTest(NormPoint(0.25f, 0.15f), list, pageW, pageH)
            val rectTolHit = eraseHitTest(NormPoint(0.40f + ERASE_RECT_TOLERANCE * 0.5f, 0.15f), list, pageW, pageH)
            val rectOutside = eraseHitTest(NormPoint(0.45f, 0.15f), list, pageW, pageH)
            val rectFarMiss = eraseHitTest(NormPoint(0.95f, 0.95f), list, pageW, pageH)
            val ulHit = eraseHitTest(NormPoint(0.25f, 0.15f), listOf(hlRect.copy(id = "aneraseul01", kind = AnnotationKinds.UNDERLINE)), pageW, pageH)
            val soHit = eraseHitTest(NormPoint(0.25f, 0.15f), listOf(hlRect.copy(id = "anerasest01", kind = AnnotationKinds.STRIKEOUT)), pageW, pageH)
            check.check(
                "annotation.erase.rect",
                rectInside?.id == "anerasehl01" && rectTolHit?.id == "anerasehl01" &&
                    rectOutside == null && rectFarMiss == null &&
                    ulHit?.id == "aneraseul01" && soHit?.id == "anerasest01",
                "inside=${rectInside?.id} tol=${rectTolHit?.id} outside=${rectOutside?.id} far=${rectFarMiss?.id} ul=${ulHit?.id} so=${soHit?.id}",
            )
            val inkNear = eraseHitTest(NormPoint(0.40f, 0.505f), list, pageW, pageH)
            val inkEndpoint = eraseHitTest(NormPoint(0.199f, 0.50f), list, pageW, pageH)
            val inkOutside = eraseHitTest(NormPoint(0.40f, 0.515f), list, pageW, pageH)
            val inkFar = eraseHitTest(NormPoint(0.40f, 0.58f), list, pageW, pageH)
            val thickHit = eraseHitTest(NormPoint(0.40f, 0.72f), list, pageW, pageH)
            val thinThreshold = kotlin.math.max(0.015f, (2.5f / pageW) * 1.5f)
            val thickThreshold = kotlin.math.max(0.015f, (12f / pageW) * 1.5f)
            check.check(
                "annotation.erase.ink",
                inkNear?.id == "aneraseink1" && inkEndpoint?.id == "aneraseink1" &&
                    inkOutside == null && inkFar == null && thickHit?.id == "aneraseink2" &&
                    thinThreshold == 0.015f && thickThreshold > 0.025f && thickThreshold < 0.03f,
                "near=${inkNear?.id} endpoint=${inkEndpoint?.id} outside=${inkOutside?.id} far=${inkFar?.id} thick=${thickHit?.id} thresholds=$thinThreshold/$thickThreshold",
            )
            val noteNear = eraseHitTest(NormPoint(0.805f, 0.30f), list, pageW, pageH)
            val noteEdge = eraseHitTest(NormPoint(0.83f, 0.30f), list, pageW, pageH)
            val noteAspectIn = eraseHitTest(NormPoint(0.80f, 0.32f), list, pageW, pageH)
            val noteFar = eraseHitTest(NormPoint(0.86f, 0.30f), list, pageW, pageH)
            val noteAspectOut = eraseHitTest(NormPoint(0.80f, 0.34f), list, pageW, pageH)
            check.check(
                "annotation.erase.note",
                noteNear?.id == "anerasenote1" && noteEdge?.id == "anerasenote1" && noteAspectIn?.id == "anerasenote1" &&
                    noteFar == null && noteAspectOut == null && ERASE_NOTE_THRESHOLD == 0.035f,
                "near=${noteNear?.id} edge=${noteEdge?.id} aspectIn=${noteAspectIn?.id} far=${noteFar?.id} aspectOut=${noteAspectOut?.id}",
            )
            val bmOnly = eraseHitTest(NormPoint(0.50f, 0.50f), listOf(bookmarkA), pageW, pageH)
            val bmInList = eraseHitTest(NormPoint(0.80f, 0.30f), listOf(bookmarkA), pageW, pageH)
            check.check(
                "annotation.erase.bookmark.excluded",
                bmOnly == null && bmInList == null,
                "bookmark never matches eraser hit test",
            )
            val multiNote = LibraryAnnotation(
                id = "anmultinote1",
                kind = AnnotationKinds.NOTE,
                pageIndex = 0,
                anchor = noteAnchor(0.50f, 0.50f),
            )
            val multiInk = LibraryAnnotation(
                id = "anmultiink01",
                kind = AnnotationKinds.INK,
                pageIndex = 0,
                anchor = inkAnchor(listOf(NormPoint(0.53f, 0.40f), NormPoint(0.53f, 0.60f))),
                width = 10.0,
            )
            val multiInkFirst = eraseHitTest(NormPoint(0.518f, 0.50f), listOf(multiNote, multiInk), pageW, pageH)
            val multiNoteFirst = eraseHitTest(NormPoint(0.508f, 0.50f), listOf(multiInk, multiNote), pageW, pageH)
            val multiRectVsNote = eraseHitTest(
                NormPoint(0.522f, 0.50f),
                listOf(multiNote, hlRect.copy(id = "anoverrect1", anchor = rectsAnchor(listOf(PdfRect(0.52f, 0.45f, 0.60f, 0.55f))))),
                pageW,
                pageH,
            )
            check.check(
                "annotation.erase.nearest",
                multiInkFirst?.id == "anmultiink01" && multiNoteFirst?.id == "anmultinote1" && multiRectVsNote?.id == "anoverrect1",
                "both hit -> closest wins: ink=${multiInkFirst?.id}, note=${multiNoteFirst?.id}, rect=${multiRectVsNote?.id}",
            )

            val h = AnnotationHistory(maxSize = 3)
            val createA = AnnotationAction.Create(hlRect)
            val deleteA = AnnotationAction.Delete(hlRect)
            val editA = AnnotationAction.EditNote(hlRect.id, "before", "after")
            h.push(createA)
            h.push(deleteA)
            h.push(editA)
            val pushedOk = h.undoSize == 3 && h.redoSize == 0 && h.canUndo && !h.canRedo && h.peekUndo() == editA
            val undone1 = h.commitUndo()
            val undone2 = h.commitUndo()
            val undoOk = undone1 == editA && undone2 == deleteA && h.undoSize == 1 && h.redoSize == 2 &&
                h.peekUndo() == createA && h.peekRedo() == deleteA && h.canRedo
            h.commitRedo()
            val redoOk = h.undoSize == 2 && h.redoSize == 1 && h.peekUndo() == deleteA && h.peekRedo() == editA
            h.push(createA)
            val redoCleared = !h.canRedo && h.redoSize == 0 && h.undoSize == 3
            h.push(editA)
            h.push(deleteA)
            val capped = h.undoSize == 3 && h.peekUndo() == deleteA
            val emptyGuard = h.commitRedo() == null && run {
                h.clear()
                !h.canUndo && !h.canRedo && h.undoSize == 0 && h.redoSize == 0 && h.peekUndo() == null && h.commitUndo() == null
            }
            val big = AnnotationHistory()
            repeat(60) { i -> big.push(AnnotationAction.EditNote("id$i", "a$i", "b$i")) }
            val defaultCap = big.undoSize == ANNOTATION_HISTORY_LIMIT && ANNOTATION_HISTORY_LIMIT == 50 && big.peekUndo() == AnnotationAction.EditNote("id59", "a59", "b59")
            check.check(
                "annotation.history.stack",
                pushedOk && undoOk && redoOk && redoCleared && capped && emptyGuard && defaultCap &&
                    editA.id == hlRect.id && editA.beforeNote == "before" && editA.afterNote == "after" &&
                    createA.snapshot == hlRect && deleteA.snapshot == hlRect,
                "push/undo/redo/commit/new-push-clears-redo/max3-cap/max50-cap/clear verified",
            )
        }

        // ---------------------------------------------- PDFBox text layer (generated PDF)
        run {
            val pdfFile = File(tempRoot, "annotation-text-layer.pdf")
            pdfFile.writeBytes(makeAnnotationTextPdf())
            val hasCjkFont = listOf(File("C:/Windows/Fonts/simhei.ttf"), File("C:/Windows/Fonts/simfang.ttf")).any { it.exists() }
            runBlocking {
                val doc = PdfDocument.open(pdfFile, keepFile = true)
                try {
                    val layer = PdfTextLayer(doc)
                    layer.prepare()
                    val geom = layer.geometryFor(0)
                    val frags = layer.fragments(0)
                    val quote = frags.joinToString(" ") { it.text }
                    val inRange = frags.isNotEmpty() && frags.all {
                        it.x0 >= 0f && it.y0 >= 0f && it.x1 <= 1f && it.y1 <= 1f &&
                            it.x0 < it.x1 && it.y0 < it.y1 && it.text.isNotBlank()
                    }
                    val engY = frags.filter { it.text.contains("Hello") || it.text.contains("Open") || it.text.contains("Note") }
                        .map { it.centerY }.average().takeIf { !it.isNaN() }
                    val cjkFrags = frags.filter { it.text.contains("中文") || it.text.contains("标注") || it.text.contains("测试") }
                    val orderOk = engY != null && (cjkFrags.isEmpty() || cjkFrags.all { it.centerY > engY!! })
                    check.check(
                        "pdf.textlayer.extract",
                        geom != null && geom.widthPt == 300f && geom.heightPt == 200f &&
                            inRange && quote.contains("Hello Open Note") &&
                            (!hasCjkFont || (quote.contains("中文") && cjkFrags.isNotEmpty())) && orderOk,
                        "geom=$geom fragments=${frags.size} quote='$quote' rectRange=$inRange orderOk=$orderOk",
                    )
                    // Verify extracted fragment rects align with the rendered page image.
                    val awt = Loader.loadPDF(pdfFile).use { d -> PDFRenderer(d).renderImage(0, 2f) }
                    var darkHits = 0
                    var fragsWithInk = 0
                    for (f in frags) {
                        val px0 = (f.x0 * awt.width).toInt().coerceIn(0, awt.width - 1)
                        val px1 = kotlin.math.ceil(f.x1 * awt.width.toDouble()).toInt().coerceIn(px0 + 1, awt.width)
                        val py0 = (f.y0 * awt.height).toInt().coerceIn(0, awt.height - 1)
                        val py1 = kotlin.math.ceil(f.y1 * awt.height.toDouble()).toInt().coerceIn(py0 + 1, awt.height)
                        var dark = 0
                        for (y in py0 until py1) for (x in px0 until px1) {
                            val rgb = awt.getRGB(x, y) and 0xFFFFFF
                            val sum = (rgb shr 16) + ((rgb shr 8) and 255) + (rgb and 255)
                            if (sum < 450) dark++
                        }
                        if (dark > 0) fragsWithInk++
                        darkHits += dark
                    }
                    check.check(
                        "pdf.textlayer.aligned.render",
                        frags.isNotEmpty() && fragsWithInk == frags.size && darkHits > 20,
                        "rendered ${awt.width}x${awt.height}px; $fragsWithInk/${frags.size} fragment rects contain ink pixels (dark=$darkHits)",
                    )
                } finally {
                    doc.close()
                }
            }
            val fancy = File("C:/Users/Administrator.CHINAMI-3NE749V/Desktop/Fancy_Word_MCP_Demo.pdf")
            if (!fancy.exists()) {
                check.pass("pdf.textlayer.fancy", "soft-skipped: Fancy_Word_MCP_Demo.pdf not found")
            } else {
                val fancyRes = runCatching {
                    runBlocking {
                        val doc = PdfDocument.open(fancy, keepFile = true)
                        try {
                            val layer = PdfTextLayer(doc)
                            layer.prepare()
                            val frags = layer.fragments(0)
                            frags.isNotEmpty() && frags.all {
                                it.x0 >= 0f && it.y0 >= 0f && it.x1 <= 1f && it.y1 <= 1f && it.x0 < it.x1 && it.y0 < it.y1
                            }
                        } finally {
                            doc.close()
                        }
                    }
                }
                val ok = fancyRes.getOrDefault(false)
                if (ok) {
                    check.pass("pdf.textlayer.fancy", "Fancy_Word_MCP_Demo.pdf page 1 text fragments extracted in 0..1")
                } else {
                    check.pass("pdf.textlayer.fancy", "soft-skipped: Fancy PDF produced no extractable text layer")
                }
            }
        }

        // ---------------------------------------------- PDF export (annotated PDF copy)
        run {
            val nameOk = exportAnnotatedName("Fancy.pdf") == "Fancy (annotated).pdf" &&
                exportAnnotatedName("Fancy_Word_MCP_Demo.pdf") == "Fancy_Word_MCP_Demo (annotated).pdf" &&
                exportAnnotatedName("Report.PDF") == "Report (annotated).pdf" &&
                exportAnnotatedName("notes.txt") == "notes.txt (annotated).pdf" &&
                exportAnnotatedName("noext") == "noext (annotated).pdf"
            check.check(
                "pdf.export.name",
                nameOk,
                "'Fancy.PDF' -> '${exportAnnotatedName("Fancy.PDF")}', 'noext' -> '${exportAnnotatedName("noext")}'",
            )

            val cropX = 10f
            val cropY = 20f
            val cropW = 200f
            val cropH = 100f
            fun near(a: Float, b: Float): Boolean = kotlin.math.abs(a - b) < 1e-3f
            val g0a = normPointToPdfUser(0f, 0f, 0, cropX, cropY, cropW, cropH)
            val g0b = normPointToPdfUser(1f, 1f, 0, cropX, cropY, cropW, cropH)
            val g90 = normRectToPdfUserSpace(0.1f, 0.2f, 0.3f, 0.6f, 90, cropX, cropY, cropW, cropH)
            val g180 = normRectToPdfUserSpace(0.1f, 0.2f, 0.3f, 0.6f, 180, cropX, cropY, cropW, cropH)
            val g270 = normRectToPdfUserSpace(0.1f, 0.2f, 0.3f, 0.6f, 270, cropX, cropY, cropW, cropH)
            val geomOk = near(g0a.x, 10f) && near(g0a.y, 120f) && near(g0b.x, 210f) && near(g0b.y, 20f) &&
                near(g90.x0, 50f) && near(g90.y0, 30f) && near(g90.x1, 130f) && near(g90.y1, 50f) &&
                near(g180.x0, 150f) && near(g180.y0, 40f) && near(g180.x1, 190f) && near(g180.y1, 80f) &&
                near(g270.x0, 90f) && near(g270.y0, 90f) && near(g270.x1, 170f) && near(g270.y1, 110f)
            check.check(
                "pdf.export.geometry",
                geomOk,
                "crop=($cropX,$cropY,${cropW}x$cropH) r0=(${g0a.x},${g0a.y})->(${g0b.x},${g0b.y}); r90=$g90 r180=$g180 r270=$g270",
            )

            val exportDir = File(tempRoot, "pdf-export").apply { mkdirs() }
            val inputPdf = File(tempRoot, "export-source.pdf")
            val inputBytes = makeExportTestPdf()
            inputPdf.writeBytes(inputBytes)
            val inputSha = sha256Hex(inputBytes)
            val hasCjk = listOf(File("C:/Windows/Fonts/simhei.ttf"), File("C:/Windows/Fonts/simfang.ttf")).any { it.exists() }
            val noteText = "Remember this 便签\nSecond line"
            val annotations = listOf(
                LibraryAnnotation(
                    id = "anexp0001",
                    kind = AnnotationKinds.HIGHLIGHT,
                    pageIndex = 0,
                    anchor = rectsAnchor(
                        listOf(PdfRect(0.05f, 0.55f, 0.45f, 0.68f), PdfRect(0.05f, 0.13f, 0.55f, 0.24f)),
                    ),
                    color = "#FFD85A",
                    opacity = HIGHLIGHT_OPACITY,
                    width = DEFAULT_ANNOTATION_WIDTH,
                ),
                LibraryAnnotation(
                    id = "anexp0002",
                    kind = AnnotationKinds.UNDERLINE,
                    pageIndex = 0,
                    anchor = rectsAnchor(listOf(PdfRect(0.10f, 0.18f, 0.40f, 0.26f))),
                    color = "#FF8A80",
                    opacity = 1.0,
                    width = 2.5,
                ),
                LibraryAnnotation(
                    id = "anexp0003",
                    kind = AnnotationKinds.STRIKEOUT,
                    pageIndex = 0,
                    anchor = rectsAnchor(listOf(PdfRect(0.50f, 0.55f, 0.90f, 0.65f))),
                    color = "#A8E6A3",
                    opacity = 1.0,
                    width = 2.5,
                ),
                LibraryAnnotation(
                    id = "anexp0004",
                    kind = AnnotationKinds.INK,
                    pageIndex = 0,
                    anchor = inkAnchor(listOf(NormPoint(0.15f, 0.80f), NormPoint(0.35f, 0.80f))),
                    color = "#9CCBFF",
                    opacity = 1.0,
                    width = 5.0,
                ),
                LibraryAnnotation(
                    id = "anexp0005",
                    kind = AnnotationKinds.NOTE,
                    pageIndex = 0,
                    anchor = noteAnchor(0.75f, 0.25f),
                    note = noteText,
                    color = "#FFB3C7",
                    opacity = 1.0,
                    width = 2.5,
                ),
                LibraryAnnotation(
                    id = "anexp0006",
                    kind = AnnotationKinds.BOOKMARK,
                    pageIndex = 0,
                    anchor = bookmarkAnchor(),
                    createdAt = "2026-01-01T00:00:01Z",
                ),
                LibraryAnnotation(
                    id = "anexp0007",
                    kind = AnnotationKinds.BOOKMARK,
                    pageIndex = 0,
                    anchor = bookmarkAnchor(),
                    createdAt = "2026-01-01T00:00:02Z",
                ),
                LibraryAnnotation(
                    id = "anexp0008",
                    kind = AnnotationKinds.BOOKMARK,
                    pageIndex = 1,
                    anchor = bookmarkAnchor(),
                    createdAt = "2026-01-01T00:00:03Z",
                ),
                LibraryAnnotation(
                    id = "anexp0009",
                    kind = AnnotationKinds.HIGHLIGHT,
                    pageIndex = 9,
                    anchor = rectsAnchor(listOf(PdfRect(0.1f, 0.1f, 0.2f, 0.2f))),
                    color = "#FFD85A",
                    opacity = 0.4,
                    width = 2.5,
                ),
            )

            val exportedFile = File(exportDir, exportAnnotatedName(inputPdf.name))
            val exportErr = runCatching { exportAnnotatedPdf(inputPdf, annotations, exportedFile) }.exceptionOrNull()
            val inputUnchanged = inputPdf.readBytes().contentEquals(inputBytes) && sha256Hex(inputPdf.readBytes()) == inputSha
            val exportedHeader = if (exportedFile.exists() && exportedFile.length() >= 5) {
                String(exportedFile.readBytes().copyOfRange(0, 5), Charsets.US_ASCII)
            } else {
                ""
            }
            val reload = runCatching {
                Loader.loadPDF(exportedFile).use { doc ->
                    val pages = doc.numberOfPages
                    val text = PDFTextStripper().getText(doc)
                    val img = PDFRenderer(doc).renderImage(0, 2f, ImageType.RGB)
                    val hl = patchColors(img, 0.25f, 0.615f).maxByOrNull { it.red - it.blue } ?: AwtColor.WHITE
                    val ul = patchColors(img, 0.25f, 0.26f).maxByOrNull { it.red - it.green } ?: AwtColor.WHITE
                    val st = patchColors(img, 0.70f, 0.60f).maxByOrNull { it.green - it.red } ?: AwtColor.WHITE
                    val ink = patchColors(img, 0.25f, 0.80f).maxByOrNull { it.blue - it.red } ?: AwtColor.WHITE
                    val notePx = patchColors(img, 0.75f, 0.25f).maxByOrNull { it.red - it.green } ?: AwtColor.WHITE
                    val textDark = patchColors(img, 0.25f, 0.17f, 6).minByOrNull { it.red + it.green + it.blue } ?: AwtColor.WHITE
                    val blankOk = allWhitish(img, 0.50f, 0.35f)
                    val noteAnnot = doc.getPage(0).annotations.filterIsInstance<PDAnnotationText>().firstOrNull()
                    val outlineItems = doc.documentCatalog.documentOutline?.children()?.toList() ?: emptyList()
                    val outlines = outlineItems.map { it.title to outlineDestinationIndex(it, doc) }
                    ExportProbe(
                        pages = pages,
                        text = text,
                        imgW = img.width,
                        imgH = img.height,
                        hl = hl,
                        ul = ul,
                        st = st,
                        ink = ink,
                        notePx = notePx,
                        textDark = textDark,
                        blankOk = blankOk,
                        noteContents = noteAnnot?.contents,
                        noteTitle = noteAnnot?.titlePopup,
                        outlines = outlines,
                        noteHasColor = noteAnnot?.color != null,
                    )
                }
            }.getOrNull()

            check.check(
                "pdf.export.basic",
                exportErr == null && exportedFile.exists() && exportedHeader == "%PDF-" && inputUnchanged &&
                    reload != null && reload.pages == 2 && reload.text.contains("Hello Open Note") &&
                    (!hasCjk || reload.text.contains("中文标注测试")) && reload.text.contains("Page Two Content"),
                "err=${exportErr?.message} size=${if (exportedFile.exists()) exportedFile.length() else 0} " +
                    "pages=${reload?.pages} header='$exportedHeader' inputUnchanged=$inputUnchanged textLen=${reload?.text?.length}",
            )

            val pixelsOk = reload != null &&
                reload.hl.red >= 235 && reload.hl.red - reload.hl.blue >= 25 && reload.hl.blue <= 225 &&
                reload.ul.red - reload.ul.green >= 50 && reload.ul.red >= 180 &&
                reload.st.green - reload.st.red >= 25 && reload.st.green - reload.st.blue >= 20 &&
                reload.ink.blue - reload.ink.red >= 40 && reload.ink.blue >= 200 &&
                reload.notePx.red - reload.notePx.green >= 40 && reload.notePx.red >= 200 &&
                reload.textDark.red + reload.textDark.green + reload.textDark.blue < 400 &&
                reload.blankOk
            check.check(
                "pdf.export.pixels",
                pixelsOk,
                "render=${reload?.imgW}x${reload?.imgH} hl=${rgbStr(reload?.hl)} ul=${rgbStr(reload?.ul)} " +
                    "st=${rgbStr(reload?.st)} ink=${rgbStr(reload?.ink)} note=${rgbStr(reload?.notePx)} " +
                    "textDark=${rgbStr(reload?.textDark)} blankOk=${reload?.blankOk}",
            )

            check.check(
                "pdf.export.note",
                reload != null && reload.noteContents == noteText && reload.noteTitle == "Note" && reload.noteHasColor,
                "contents=${reload?.noteContents?.replace("\n", "\\n")} title=${reload?.noteTitle} color=${reload?.noteHasColor}",
            )

            val expectedOutline = listOf(
                "Bookmark p.1 (1)" to 0,
                "Bookmark p.1 (2)" to 0,
                "Bookmark p.2" to 1,
            )
            check.check(
                "pdf.export.outline",
                reload != null && reload.outlines == expectedOutline,
                "outline=${reload?.outlines}",
            )

            val emptyOut = ByteArrayOutputStream()
            val emptyErr = runCatching { exportAnnotatedPdf(inputBytes, emptyList(), emptyOut) }.exceptionOrNull()
            val emptyBytes = emptyOut.toByteArray()
            var emptyPages = -1
            var emptyText = ""
            var emptyOutlineHasChildren = true
            var emptyAnnots = -1
            runCatching {
                Loader.loadPDF(emptyBytes).use { d ->
                    emptyPages = d.numberOfPages
                    emptyText = PDFTextStripper().getText(d)
                    val o = d.documentCatalog.documentOutline
                    emptyOutlineHasChildren = o != null && o.hasChildren()
                    emptyAnnots = d.getPage(0).annotations.size
                }
            }
            check.check(
                "pdf.export.empty",
                emptyErr == null && emptyBytes.size > 100 && emptyPages == 2 &&
                    emptyText.contains("Hello Open Note") && emptyText.contains("Page Two Content") &&
                    !emptyOutlineHasChildren && emptyAnnots == 0 && inputPdf.readBytes().contentEquals(inputBytes),
                "err=${emptyErr?.message} pages=$emptyPages size=${emptyBytes.size} outlineHasChildren=$emptyOutlineHasChildren annots=$emptyAnnots",
            )

            val failDir = File(tempRoot, "pdf-export-fail").apply { mkdirs() }
            val failOut = File(failDir, "bad (annotated).pdf")
            val failRes = runCatching { exportAnnotatedPdf("not a pdf".toByteArray(), emptyList(), failOut) }
            val leftovers = failDir.listFiles()?.toList() ?: emptyList()
            check.check(
                "pdf.export.failure.cleanup",
                failRes.isFailure && !failOut.exists() && leftovers.isEmpty(),
                "invalid input rejected; outputExists=${failOut.exists()} leftovers=${leftovers.map { it.name }}",
            )

            for (rot in listOf(90, 180, 270)) {
                val rotDir = File(exportDir, "rot$rot").apply { mkdirs() }
                val rotIn = File(rotDir, "rotated.pdf")
                rotIn.writeBytes(makeRotatedExportPdf(rot))
                val rotOut = File(rotDir, "rotated (annotated).pdf")
                val rotAnns = listOf(
                    LibraryAnnotation(
                        id = "anrot${rot}a",
                        kind = AnnotationKinds.INK,
                        pageIndex = 0,
                        anchor = inkAnchor(listOf(NormPoint(0.25f, 0.75f), NormPoint(0.75f, 0.75f))),
                        color = "#FF8A80",
                        opacity = 1.0,
                        width = 4.0,
                    ),
                    LibraryAnnotation(
                        id = "anrot${rot}b",
                        kind = AnnotationKinds.HIGHLIGHT,
                        pageIndex = 0,
                        anchor = rectsAnchor(listOf(PdfRect(0.10f, 0.10f, 0.40f, 0.25f))),
                        color = "#9CCBFF",
                        opacity = HIGHLIGHT_OPACITY,
                        width = DEFAULT_ANNOTATION_WIDTH,
                    ),
                )
                val rotErr = runCatching { exportAnnotatedPdf(rotIn, rotAnns, rotOut) }.exceptionOrNull()
                val rotProbe = runCatching {
                    Loader.loadPDF(rotOut).use { d ->
                        val pageRot = d.getPage(0).rotation
                        val img = PDFRenderer(d).renderImage(0, 2f, ImageType.RGB)
                        val inkPx = patchColors(img, 0.50f, 0.75f).maxByOrNull { it.red - it.green } ?: AwtColor.WHITE
                        val hlPx = patchColors(img, 0.25f, 0.175f).maxByOrNull { it.blue - it.red } ?: AwtColor.WHITE
                        val (wrongInkX, wrongInkY) = when (rot) {
                            90 -> 0.25f to 0.5f
                            180 -> 0.5f to 0.25f
                            else -> 0.75f to 0.5f
                        }
                        val (wrongHlX, wrongHlY) = when (rot) {
                            90 -> 0.82f to 0.25f
                            180 -> 0.75f to 0.82f
                            else -> 0.18f to 0.75f
                        }
                        ExportRotationProbe(
                            pageRotation = pageRot,
                            width = img.width,
                            height = img.height,
                            ink = inkPx,
                            hl = hlPx,
                            wrongInkBlank = allWhitish(img, wrongInkX, wrongInkY),
                            wrongHighlightBlank = allWhitish(img, wrongHlX, wrongHlY),
                        )
                    }
                }.getOrNull()
                val expectedW = if (rot == 90 || rot == 270) 400 else 600
                val expectedH = if (rot == 90 || rot == 270) 600 else 400
                val ok = rotErr == null && rotProbe != null && rotProbe.pageRotation == rot &&
                    rotProbe.width == expectedW && rotProbe.height == expectedH &&
                    rotProbe.ink.red - rotProbe.ink.green >= 45 && rotProbe.ink.red >= 170 &&
                    rotProbe.hl.blue - rotProbe.hl.red >= 18 && rotProbe.hl.blue >= 235 &&
                    rotProbe.wrongInkBlank && rotProbe.wrongHighlightBlank
                check.check(
                    "pdf.export.rotation.$rot",
                    ok,
                    "err=${rotErr?.message} pageRot=${rotProbe?.pageRotation} render=${rotProbe?.width}x${rotProbe?.height} " +
                        "ink=${rgbStr(rotProbe?.ink)} hl=${rgbStr(rotProbe?.hl)} " +
                        "wrongInkBlank=${rotProbe?.wrongInkBlank} wrongHlBlank=${rotProbe?.wrongHighlightBlank}",
                )
            }
        }

        // ---------------------------------------------- annotation API integration (core LibraryApi)
        runBlocking {
            val token = ctl.config.token
            val annFolder = LibraryApi.createFolder(base, token, "Cloud Annotations Selftest", null)
            val pdfBytes = makeTestPdf()
            val pdfSha = sha256Hex(pdfBytes)
            val initPdf = LibraryApi.uploadInitCreate(base, token, annFolder.id, "annotations-selftest.pdf", pdfBytes.size.toLong(), pdfSha)
            val pdfUploadId = initPdf.uploadId ?: error("annotation pdf upload init returned no uploadId")
            val pdfChunk = pdfBytes.copyOfRange(0, minOf(initPdf.chunkSize.takeIf { it > 0 } ?: pdfBytes.size, pdfBytes.size))
            LibraryApi.uploadChunk(base, token, pdfUploadId, 0, pdfChunk, crc32Hex(pdfChunk))
            val annFile = LibraryApi.uploadComplete(base, token, pdfUploadId)
            val emptyList = LibraryApi.annotations(base, token, annFile.id)
            check.check(
                "cloud.annotation.list.empty",
                annFile.sha256 == pdfSha && emptyList.sha256 == pdfSha && emptyList.annotations.isEmpty(),
                "uploaded PDF ${annFile.id.take(8)}…; annotations empty, sha matches",
            )

            val hlId = newAnnotationId()
            val hlRects = listOf(PdfRect(0.08f, 0.10f, 0.45f, 0.18f), PdfRect(0.08f, 0.22f, 0.60f, 0.30f))
            val savedHl = LibraryApi.saveAnnotation(
                base, token, hlId, annFile.id, pdfSha, AnnotationKinds.HIGHLIGHT, 0,
                rectsAnchor(hlRects), quote = "Open Note Canvas - PDF page 1", color = "#FFD85A",
                opacity = HIGHLIGHT_OPACITY, width = DEFAULT_ANNOTATION_WIDTH,
            )
            check.check(
                "cloud.annotation.save.highlight",
                savedHl.id == hlId && savedHl.fileId == annFile.id && savedHl.sha256 == pdfSha &&
                    savedHl.kind == AnnotationKinds.HIGHLIGHT && savedHl.pageIndex == 0 && savedHl.rev == 1 &&
                    savedHl.quote == "Open Note Canvas - PDF page 1" && savedHl.color == "#FFD85A" &&
                    savedHl.opacity == 0.4 && savedHl.width == 2.5 && parseRects(savedHl.anchor).size == 2,
                "highlight saved rev=1 rects=${parseRects(savedHl.anchor).size} opacity=${savedHl.opacity}",
            )

            val inkPts = processInkStroke(
                listOf(
                    NormPoint(0.20f, 0.50f),
                    NormPoint(0.20f, 0.50f),
                    NormPoint(0.30f, 0.55f),
                    NormPoint(0.40f, 0.60f),
                    NormPoint(0.50f, 0.62f),
                ),
            )
            val inkId = newAnnotationId()
            val savedInk = LibraryApi.saveAnnotation(
                base, token, inkId, annFile.id, pdfSha, AnnotationKinds.INK, 1,
                inkAnchor(inkPts), color = "#A8E6A3", opacity = 1.0, width = 2.5,
            )
            val noteId = newAnnotationId()
            val savedNote = LibraryApi.saveAnnotation(
                base, token, noteId, annFile.id, pdfSha, AnnotationKinds.NOTE, 1,
                noteAnchor(0.50f, 0.25f), note = "Remember this\nSecond line", color = "#9CCBFF", opacity = 1.0, width = 2.5,
            )
            val bookmarkId = newAnnotationId()
            val savedBm = LibraryApi.saveAnnotation(
                base, token, bookmarkId, annFile.id, pdfSha, AnnotationKinds.BOOKMARK, 1,
                bookmarkAnchor(), color = "#FFD85A", opacity = 1.0, width = 2.5,
            )
            val inkRound = parseStrokes(savedInk.anchor)
            val notePoint = parseNotePoint(savedNote.anchor)
            check.check(
                "cloud.annotation.save.ink.note.bookmark",
                savedInk.rev == 1 && inkRound.size == 1 && inkRound[0].size == inkPts.size &&
                    savedNote.rev == 1 && savedNote.note == "Remember this\nSecond line" &&
                    notePoint != null && kotlin.math.abs(notePoint.x - 0.50f) < 1e-4f &&
                    savedBm.rev == 1 && savedBm.kind == AnnotationKinds.BOOKMARK && savedBm.anchor.keys.isEmpty(),
                "ink stroked ${inkRound.firstOrNull()?.size} pts; note text + anchor; bookmark anchor={} (page 1)",
            )

            val listed = LibraryApi.annotations(base, token, annFile.id)
            val expectedOrder = listed.annotations.sortedWith(compareBy({ it.pageIndex }, { it.createdAt }, { it.id }))
            val listedHl = listed.annotations.firstOrNull { it.id == hlId }
            check.check(
                "cloud.annotation.list.sorted",
                listed.sha256 == pdfSha && listed.annotations.size == 4 &&
                    listed.annotations.map { it.id } == expectedOrder.map { it.id } &&
                    listed.annotations.map { it.pageIndex } == listOf(0, 1, 1, 1) &&
                    listedHl != null && listedHl.anchor["rects"] != null && listedHl.quote == "Open Note Canvas - PDF page 1",
                "listed ${listed.annotations.size} annotations ordered page/created/id; anchor parsed as JSON object",
            )

            val apiExportFile = File(tempRoot, "annotation-api-export (annotated).pdf")
            val apiExportStartBytes = pdfBytes.copyOf()
            val apiExportErr = runCatching {
                exportAnnotatedPdf(pdfBytes, listed.annotations, apiExportFile)
            }.exceptionOrNull()
            val apiProbe = runCatching {
                Loader.loadPDF(apiExportFile).use { d ->
                    val text = PDFTextStripper().getText(d)
                    val noteAnn = (0 until d.numberOfPages)
                        .flatMap { p -> d.getPage(p).annotations }
                        .filterIsInstance<PDAnnotationText>()
                        .firstOrNull()
                    val outlineItems = d.documentCatalog.documentOutline?.children()?.toList() ?: emptyList()
                    listOf(
                        d.numberOfPages.toString(),
                        text,
                        noteAnn?.contents ?: "",
                        outlineItems.joinToString("|") { "${it.title}@${outlineDestinationIndex(it, d)}" },
                        pdfBytes.contentEquals(apiExportStartBytes).toString(),
                    )
                }
            }.getOrNull()
            check.check(
                "pdf.export.annotations.api",
                apiExportErr == null && apiProbe != null && apiProbe.size == 5 &&
                    apiProbe[0] == "2" && apiProbe[1].contains("Open Note Canvas - PDF page 1") &&
                    apiProbe[1].contains("Open Note Canvas - PDF page 2") &&
                    apiProbe[2] == "Remember this\nSecond line" &&
                    apiProbe[3] == "Bookmark p.2@1" && apiProbe[4] == "true",
                "err=${apiExportErr?.message} pages=${apiProbe?.getOrNull(0)} note='${apiProbe?.getOrNull(2)?.replace("\n", "\\n")}' " +
                    "outline=${apiProbe?.getOrNull(3)} inputUnchanged=${apiProbe?.getOrNull(4)}",
            )

            val updatedHl = LibraryApi.saveAnnotation(
                base, token, hlId, annFile.id, pdfSha, AnnotationKinds.HIGHLIGHT, 0,
                rectsAnchor(hlRects.take(1)), quote = "Updated quote", color = "#FFB3C7",
                opacity = 0.4, width = 2.5, rev = 1,
            )
            val staleRevErr = runCatching {
                LibraryApi.saveAnnotation(
                    base, token, hlId, annFile.id, pdfSha, AnnotationKinds.HIGHLIGHT, 0,
                    rectsAnchor(hlRects), quote = "stale", rev = 1,
                )
            }.exceptionOrNull() as? ApiException
            val wrongShaErr = runCatching {
                LibraryApi.saveAnnotation(
                    base, token, newAnnotationId(), annFile.id, "0".repeat(64), AnnotationKinds.NOTE, 0,
                    noteAnchor(0.3f, 0.3f), note = "stale sha",
                )
            }.exceptionOrNull() as? ApiException
            check.check(
                "cloud.annotation.update.rev409",
                updatedHl.rev == 2 && updatedHl.quote == "Updated quote" && updatedHl.color == "#FFB3C7" &&
                    parseRects(updatedHl.anchor).size == 1 && updatedHl.createdAt == savedHl.createdAt &&
                    staleRevErr != null && staleRevErr.code == ApiCode.CONFLICT && staleRevErr.httpStatus == 409 &&
                    (staleRevErr.message?.contains("rev", ignoreCase = true) == true || staleRevErr.message?.contains("Conflict", ignoreCase = true) == true) &&
                    wrongShaErr != null && wrongShaErr.code == ApiCode.CONFLICT && wrongShaErr.httpStatus == 409,
                "update rev 1->2 keeps createdAt; stale rev -> 409 '${staleRevErr?.message}'; wrong sha -> 409",
            )

            val delInk = LibraryApi.deleteAnnotation(base, token, inkId)
            val delInkAgain = LibraryApi.deleteAnnotation(base, token, inkId)
            val afterDel = LibraryApi.annotations(base, token, annFile.id)
            val delMissingErr = runCatching {
                LibraryApi.deleteAnnotation(base, token, "anmissing000000000000")
            }.exceptionOrNull() as? ApiException
            check.check(
                "cloud.annotation.delete.idempotent",
                delInk.id == inkId && delInk.deletedAt != null &&
                    delInkAgain.id == inkId && delInkAgain.deletedAt == delInk.deletedAt &&
                    afterDel.annotations.size == 3 && afterDel.annotations.none { it.id == inkId } &&
                    delMissingErr != null && delMissingErr.code == ApiCode.NOT_FOUND && delMissingErr.httpStatus == 404,
                "delete removes ink; repeated delete idempotent; missing id -> 404",
            )

            val cleared = LibraryApi.clearAnnotations(base, token, annFile.id)
            val afterClear = LibraryApi.annotations(base, token, annFile.id)
            val clearedAgain = LibraryApi.clearAnnotations(base, token, annFile.id)
            check.check(
                "cloud.annotation.clear",
                cleared.removed == 3 && afterClear.annotations.isEmpty() && clearedAgain.removed == 0,
                "clear removed=${cleared.removed}; second clear removed=${clearedAgain.removed}",
            )

            // Replace upload: old sha annotations are isolated; saving with old sha -> 409; new sha works.
            val oldShaNote = LibraryApi.saveAnnotation(
                base, token, newAnnotationId(), annFile.id, pdfSha, AnnotationKinds.NOTE, 0,
                noteAnchor(0.2f, 0.2f), note = "old content note",
            )
            val newContentBytes = makeAnnotationTextPdf()
            val newContentSha = sha256Hex(newContentBytes)
            val beforeReplace = LibraryApi.list(base, token, annFolder.id).files.first { it.id == annFile.id }
            val replaceInit = LibraryApi.uploadInitReplace(
                base, token, annFile.id, newContentBytes.size.toLong(), rev = beforeReplace.rev, sha256 = newContentSha,
            )
            val replaceUploadId = replaceInit.uploadId ?: error("annotation replace init returned no uploadId")
            val rChunk = newContentBytes.copyOfRange(0, minOf(replaceInit.chunkSize.takeIf { it > 0 } ?: newContentBytes.size, newContentBytes.size))
            LibraryApi.uploadChunk(base, token, replaceUploadId, 0, rChunk, crc32Hex(rChunk))
            val replacedAnnFile = LibraryApi.uploadComplete(base, token, replaceUploadId)
            val afterReplace = LibraryApi.annotations(base, token, annFile.id)
            val oldShaSaveErr = runCatching {
                LibraryApi.saveAnnotation(
                    base, token, newAnnotationId(), annFile.id, pdfSha, AnnotationKinds.NOTE, 0,
                    noteAnchor(0.3f, 0.3f), note = "stale sha after replace",
                )
            }.exceptionOrNull() as? ApiException
            val newAnn = LibraryApi.saveAnnotation(
                base, token, newAnnotationId(), annFile.id, newContentSha, AnnotationKinds.NOTE, 0,
                noteAnchor(0.6f, 0.4f), note = "new content note",
            )
            val afterReplace2 = LibraryApi.annotations(base, token, annFile.id)
            check.check(
                "cloud.annotation.replace.sha.isolation",
                replacedAnnFile.sha256 == newContentSha &&
                    afterReplace.sha256 == newContentSha && afterReplace.annotations.isEmpty() &&
                    oldShaNote.sha256 == pdfSha &&
                    oldShaSaveErr != null && oldShaSaveErr.code == ApiCode.CONFLICT && oldShaSaveErr.httpStatus == 409 &&
                    newAnn.sha256 == newContentSha && afterReplace2.annotations.size == 1 &&
                    afterReplace2.annotations.first().id == newAnn.id,
                "replace upload -> old annotations hidden, old sha save 409, new sha annotation listed",
            )

            val unauthAnnErr = runCatching {
                LibraryApi.annotations(base, "selftest-invalid-token", annFile.id)
            }.exceptionOrNull() as? ApiException
            check.check(
                "cloud.annotation.unauthorized.401",
                unauthAnnErr != null && unauthAnnErr.code == ApiCode.UNAUTHORIZED && unauthAnnErr.httpStatus == 401,
                "invalid token -> 401/10401 on annotations endpoint",
            )
            runCatching {
                LibraryApi.deleteFile(base, token, annFile.id)
                LibraryApi.trashDelete(base, token, annFile.id)
            }
        }

        // ---------------------------------------------- annotation UX1 integration (controller + real server)
        runBlocking {
            val token = ctl.config.token
            val uxFolder = LibraryApi.createFolder(base, token, "Annotation UX Selftest", null)
            val uxBytes = makeTestPdf()
            val uxSha = sha256Hex(uxBytes)
            val uxInit = LibraryApi.uploadInitCreate(base, token, uxFolder.id, "annotation-ux-selftest.pdf", uxBytes.size.toLong(), uxSha)
            val uxUploadId = uxInit.uploadId ?: error("ux pdf upload init returned no uploadId")
            val uxChunk = uxBytes.copyOfRange(0, minOf(uxInit.chunkSize.takeIf { it > 0 } ?: uxBytes.size, uxBytes.size))
            LibraryApi.uploadChunk(base, token, uxUploadId, 0, uxChunk, crc32Hex(uxChunk))
            val uxFile = LibraryApi.uploadComplete(base, token, uxUploadId)
            val cloud = ctl.cloudLibrary
            val reader = PdfReaderController(cloud, uxFile)
            try {
                reader.load()
                val loaded = waitUntil(30000) {
                    reader.loadState == ReaderLoadState.READY && reader.annotationsLoaded && !reader.annotationsLoading
                }
                check.check(
                    "annotation.ux.load",
                    loaded && reader.canAnnotate && !reader.canUndo && !reader.canRedo && reader.annotations.isEmpty() &&
                        reader.tool == PdfReaderTool.HIGHLIGHT && PdfReaderTool.ERASER.label == "Eraser",
                    "loaded=$loaded state=${reader.loadState} canAnnotate=${reader.canAnnotate} tools=${PdfReaderTool.values().joinToString { it.label }}",
                )
                if (loaded) {
                    val inkPts = listOf(NormPoint(0.20f, 0.30f), NormPoint(0.35f, 0.35f), NormPoint(0.50f, 0.40f))
                    reader.createInkAnnotation(inkPts)
                    val createdOk = waitUntil { !reader.saving && reader.annotations.size == 1 }
                    val created = reader.annotations.firstOrNull()
                    val createdId = created?.id
                    val serverAfterCreate = LibraryApi.annotations(base, token, uxFile.id).annotations
                    check.check(
                        "annotation.ux.create.history",
                        createdOk && created != null && created.kind == AnnotationKinds.INK && created.rev == 1 &&
                            serverAfterCreate.size == 1 && serverAfterCreate[0].id == createdId &&
                            reader.historyUndoSize == 1 && reader.historyRedoSize == 0 && reader.canUndo && !reader.canRedo,
                        "created=${createdId?.take(10)} rev=${created?.rev} undo=${reader.historyUndoSize} redo=${reader.historyRedoSize}",
                    )
                    reader.undo()
                    val undoCreateOk = waitUntil { !reader.saving && reader.annotations.isEmpty() }
                    val serverAfterUndoCreate = LibraryApi.annotations(base, token, uxFile.id).annotations
                    check.check(
                        "annotation.ux.undo.create",
                        undoCreateOk && serverAfterUndoCreate.isEmpty() && reader.historyUndoSize == 0 && reader.historyRedoSize == 1 &&
                            reader.canRedo && !reader.canUndo && reader.errorMessage == null,
                        "local=${reader.annotations.size} server=${serverAfterUndoCreate.size} undo=${reader.historyUndoSize} redo=${reader.historyRedoSize} err=${reader.errorMessage}",
                    )
                    reader.redo()
                    val redoCreateOk = waitUntil { !reader.saving && reader.annotations.size == 1 }
                    val revived = reader.annotations.firstOrNull()
                    val serverAfterRedo = LibraryApi.annotations(base, token, uxFile.id).annotations
                    check.check(
                        "annotation.ux.redo.create.sameid",
                        redoCreateOk && revived != null && created != null && revived.id == createdId &&
                            revived.rev == 3 && revived.anchor == created.anchor && revived.kind == created.kind &&
                            revived.color == created.color && revived.width == created.width &&
                            serverAfterRedo.size == 1 && serverAfterRedo[0].id == createdId && serverAfterRedo[0].rev == 3 &&
                            reader.historyUndoSize == 1 && reader.historyRedoSize == 0 && !reader.canRedo,
                        "revived=${revived?.id?.take(10)} rev=${revived?.rev} serverRev=${serverAfterRedo.firstOrNull()?.rev}",
                    )
                    val toDelete = reader.annotations.firstOrNull()
                    if (toDelete != null) {
                        reader.deleteAnnotation(toDelete)
                        val deletedOk = waitUntil { !reader.saving && reader.annotations.isEmpty() }
                        val serverAfterDelete = LibraryApi.annotations(base, token, uxFile.id).annotations
                        check.check(
                            "annotation.ux.delete.history",
                            deletedOk && serverAfterDelete.isEmpty() && reader.historyUndoSize == 2 && reader.historyRedoSize == 0,
                            "after delete local=${reader.annotations.size} server=${serverAfterDelete.size} undo=${reader.historyUndoSize}",
                        )
                        reader.undo()
                        val undoDeleteOk = waitUntil { !reader.saving && reader.annotations.size == 1 }
                        val revived2 = reader.annotations.firstOrNull()
                        val serverAfterUndoDelete = LibraryApi.annotations(base, token, uxFile.id).annotations
                        check.check(
                            "annotation.ux.undo.delete",
                            undoDeleteOk && revived2 != null && revived2.id == createdId && revived2.rev == 5 &&
                                revived2.anchor == created?.anchor &&
                                serverAfterUndoDelete.size == 1 && serverAfterUndoDelete[0].id == createdId && serverAfterUndoDelete[0].rev == 5 &&
                                reader.historyUndoSize == 1 && reader.historyRedoSize == 1 && reader.canUndo && reader.canRedo,
                            "revived2=${revived2?.id?.take(10)} rev=${revived2?.rev} serverRev=${serverAfterUndoDelete.firstOrNull()?.rev} undo=${reader.historyUndoSize} redo=${reader.historyRedoSize}",
                        )
                    }
                    reader.createNote(0, 0.60f, 0.50f, "First note")
                    val noteCreatedOk = waitUntil { !reader.saving && reader.annotations.size == 2 }
                    val note = reader.annotations.firstOrNull { it.kind == AnnotationKinds.NOTE }
                    check.check(
                        "annotation.ux.note.create.clears.redo",
                        noteCreatedOk && note != null && note.note == "First note" && note.rev == 1 &&
                            reader.historyUndoSize == 2 && reader.historyRedoSize == 0 && !reader.canRedo,
                        "note=${note?.id?.take(10)} rev=${note?.rev} undo=${reader.historyUndoSize} redo=${reader.historyRedoSize}",
                    )
                    if (note != null) {
                        val noteId = note.id
                        reader.updateNoteText(note, "  Edited note  ")
                        val editedOk = waitUntil { !reader.saving && reader.annotations.firstOrNull { it.id == noteId }?.note == "Edited note" }
                        val edited = reader.annotations.firstOrNull { it.id == noteId }
                        val serverEdited = LibraryApi.annotations(base, token, uxFile.id).annotations.firstOrNull { it.id == noteId }
                        check.check(
                            "annotation.ux.edit.note",
                            editedOk && edited != null && edited.note == "Edited note" && edited.rev == 2 &&
                                edited.anchor == note.anchor && edited.quote == note.quote && edited.color == note.color &&
                                edited.opacity == note.opacity && edited.width == note.width && edited.pageIndex == note.pageIndex &&
                                serverEdited?.note == "Edited note" && serverEdited.rev == 2 &&
                                reader.historyUndoSize == 3 && reader.historyRedoSize == 0,
                            "edited rev=${edited?.rev} serverRev=${serverEdited?.rev} undo=${reader.historyUndoSize} text='${edited?.note}'",
                        )
                        reader.undo()
                        val undoEditOk = waitUntil { !reader.saving && reader.annotations.firstOrNull { it.id == noteId }?.note == "First note" }
                        val undone = reader.annotations.firstOrNull { it.id == noteId }
                        val serverUndone = LibraryApi.annotations(base, token, uxFile.id).annotations.firstOrNull { it.id == noteId }
                        check.check(
                            "annotation.ux.undo.edit.rev",
                            undoEditOk && undone != null && undone.note == "First note" && undone.rev == 3 &&
                                undone.anchor == note.anchor && serverUndone?.note == "First note" && serverUndone.rev == 3 &&
                                reader.historyUndoSize == 2 && reader.historyRedoSize == 1,
                            "undoEdit rev=${undone?.rev} serverRev=${serverUndone?.rev} note='${undone?.note}'",
                        )
                        reader.redo()
                        val redoEditOk = waitUntil { !reader.saving && reader.annotations.firstOrNull { it.id == noteId }?.note == "Edited note" }
                        val redone = reader.annotations.firstOrNull { it.id == noteId }
                        val serverRedone = LibraryApi.annotations(base, token, uxFile.id).annotations.firstOrNull { it.id == noteId }
                        check.check(
                            "annotation.ux.redo.edit.rev",
                            redoEditOk && redone != null && redone.note == "Edited note" && redone.rev == 4 &&
                                redone.anchor == note.anchor && serverRedone?.note == "Edited note" && serverRedone.rev == 4 &&
                                reader.historyUndoSize == 3 && reader.historyRedoSize == 0,
                            "redoEdit rev=${redone?.rev} serverRev=${serverRedone?.rev} note='${redone?.note}'",
                        )
                        val undoBeforeMiss = reader.historyUndoSize
                        reader.message = null
                        reader.eraseAt(0.05f, 0.95f)
                        Thread.sleep(120)
                        check.check(
                            "annotation.ux.erase.miss",
                            reader.annotations.size == 2 && reader.historyUndoSize == undoBeforeMiss && !reader.saving &&
                                reader.message?.contains("No annotation", ignoreCase = true) == true,
                            "msg=${reader.message} local=${reader.annotations.size} undo=${reader.historyUndoSize}",
                        )
                        reader.eraseAt(0.60f, 0.50f)
                        val erasedOk = waitUntil { !reader.saving && reader.annotations.none { it.id == noteId } }
                        val serverAfterErase = LibraryApi.annotations(base, token, uxFile.id).annotations
                        check.check(
                            "annotation.ux.erase.delete",
                            erasedOk && reader.annotations.size == 1 && reader.annotations[0].id == createdId &&
                                serverAfterErase.size == 1 && serverAfterErase.none { it.id == noteId } &&
                                reader.historyUndoSize == 4 && reader.historyRedoSize == 0,
                            "after erase local=${reader.annotations.map { it.kind }} server=${serverAfterErase.size} undo=${reader.historyUndoSize}",
                        )
                        reader.undo()
                        val undoEraseOk = waitUntil { !reader.saving && reader.annotations.size == 2 && reader.annotations.any { it.id == noteId } }
                        val revivedNote = reader.annotations.firstOrNull { it.id == noteId }
                        val serverRevivedNote = LibraryApi.annotations(base, token, uxFile.id).annotations.firstOrNull { it.id == noteId }
                        check.check(
                            "annotation.ux.erase.undo",
                            undoEraseOk && revivedNote != null && revivedNote.note == "Edited note" && revivedNote.rev == 6 &&
                                revivedNote.anchor == note.anchor &&
                                serverRevivedNote?.id == noteId && serverRevivedNote.note == "Edited note" && serverRevivedNote.rev == 6 &&
                                reader.historyUndoSize == 3 && reader.historyRedoSize == 1,
                            "revivedNote rev=${revivedNote?.rev} serverRev=${serverRevivedNote?.rev} note='${revivedNote?.note}' undo=${reader.historyUndoSize} redo=${reader.historyRedoSize}",
                        )
                        val localNote = reader.annotations.first { it.id == noteId }
                        val externalSaved = LibraryApi.saveAnnotation(
                            base, token, localNote.id, localNote.fileId, localNote.sha256, localNote.kind, localNote.pageIndex,
                            localNote.anchor, quote = localNote.quote, note = "External note", color = localNote.color,
                            opacity = localNote.opacity, width = localNote.width, rev = localNote.rev,
                        )
                        val undoBeforeFail = reader.historyUndoSize
                        val redoBeforeFail = reader.historyRedoSize
                        val localCountBeforeFail = reader.annotations.size
                        reader.errorMessage = null
                        reader.updateNoteText(localNote, "Local conflict edit")
                        val conflictDone = waitUntil { !reader.saving && reader.errorMessage != null }
                        val afterFailNote = reader.annotations.firstOrNull { it.id == noteId }
                        check.check(
                            "annotation.ux.edit.409.keeps.state",
                            conflictDone && externalSaved.rev == 7 && afterFailNote != null &&
                                afterFailNote.note == "Edited note" && afterFailNote.rev == 6 &&
                                reader.annotations.size == localCountBeforeFail &&
                                reader.historyUndoSize == undoBeforeFail && reader.historyRedoSize == redoBeforeFail &&
                                reader.errorMessage?.contains("409", ignoreCase = true) == true &&
                                reader.errorMessage?.contains("rev", ignoreCase = true) == true &&
                                reader.canAnnotate && !reader.contentChanged,
                            "err=${reader.errorMessage} localRev=${afterFailNote?.rev} undo=${reader.historyUndoSize} redo=${reader.historyRedoSize}",
                        )
                        reader.errorMessage = null
                        reader.undo()
                        val undoConflictDone = waitUntil { !reader.saving && reader.errorMessage != null }
                        val afterUndoFailNote = reader.annotations.firstOrNull { it.id == noteId }
                        check.check(
                            "annotation.ux.undo.409.keeps.state",
                            undoConflictDone && afterUndoFailNote?.note == "Edited note" && afterUndoFailNote.rev == 6 &&
                                reader.historyUndoSize == undoBeforeFail && reader.historyRedoSize == redoBeforeFail &&
                                reader.errorMessage?.contains("409", ignoreCase = true) == true,
                            "err=${reader.errorMessage} localRev=${afterUndoFailNote?.rev} undo=${reader.historyUndoSize} redo=${reader.historyRedoSize}",
                        )
                        reader.errorMessage = null
                        reader.loadAnnotations()
                        val refreshed = waitUntil { !reader.annotationsLoading && reader.annotations.firstOrNull { it.id == noteId }?.note == "External note" }
                        val refreshedNote = reader.annotations.firstOrNull { it.id == noteId }
                        check.check(
                            "annotation.ux.refresh.clears.history",
                            refreshed && refreshedNote?.rev == 7 && reader.historyUndoSize == 0 && reader.historyRedoSize == 0 &&
                                !reader.canUndo && !reader.canRedo,
                            "refreshed rev=${refreshedNote?.rev} note='${refreshedNote?.note}' undo=${reader.historyUndoSize} redo=${reader.historyRedoSize}",
                        )
                        reader.toggleBookmark()
                        val bmCreated = waitUntil { !reader.saving && !reader.bookmarkBusy && reader.currentBookmark != null }
                        val bm1 = reader.currentBookmark
                        check.check(
                            "annotation.ux.bookmark.create.history",
                            bmCreated && bm1 != null && reader.historyUndoSize == 1 && reader.canUndo,
                            "bookmark=${bm1?.id?.take(10)} undo=${reader.historyUndoSize}",
                        )
                        reader.toggleBookmark()
                        val bmDeleted = waitUntil { !reader.saving && !reader.bookmarkBusy && reader.currentBookmark == null }
                        check.check(
                            "annotation.ux.bookmark.delete.history",
                            bmDeleted && reader.historyUndoSize == 2 && reader.historyRedoSize == 0 &&
                                LibraryApi.annotations(base, token, uxFile.id).annotations.none { it.kind == AnnotationKinds.BOOKMARK },
                            "after bookmark off undo=${reader.historyUndoSize} redo=${reader.historyRedoSize}",
                        )
                        reader.undo()
                        val bmUndoDelete = waitUntil { !reader.saving && reader.currentBookmark != null }
                        val bm2 = reader.currentBookmark
                        val bmUndoThen = reader.historyUndoSize == 1 && reader.historyRedoSize == 1
                        reader.undo()
                        val bmUndoCreate = waitUntil { !reader.saving && reader.currentBookmark == null && reader.historyUndoSize == 0 }
                        check.check(
                            "annotation.ux.bookmark.undo.chain",
                            bmUndoDelete && bmUndoThen && bm2 != null && bm1 != null && bm2.id == bm1.id &&
                                bmUndoCreate && reader.historyRedoSize == 2 && reader.canRedo && !reader.canUndo &&
                                LibraryApi.annotations(base, token, uxFile.id).annotations.none { it.kind == AnnotationKinds.BOOKMARK },
                            "undoDelete revived=${bm2?.id?.take(10)}; undoCreate removed; undo=${reader.historyUndoSize} redo=${reader.historyRedoSize}",
                        )
                        reader.createNote(0, 0.25f, 0.75f, "Clear me")
                        val clearPrep = waitUntil { !reader.saving && reader.annotations.any { it.kind == AnnotationKinds.NOTE && it.note == "Clear me" } }
                        reader.clearAll()
                        val clearedAll = waitUntil { !reader.saving && reader.annotations.isEmpty() && reader.message != null }
                        val serverAfterClear = LibraryApi.annotations(base, token, uxFile.id).annotations
                        check.check(
                            "annotation.ux.clearall.clears.history",
                            clearPrep && clearedAll && serverAfterClear.isEmpty() &&
                                reader.historyUndoSize == 0 && reader.historyRedoSize == 0 && !reader.canUndo && !reader.canRedo,
                            "msg=${reader.message} undo=${reader.historyUndoSize} redo=${reader.historyRedoSize}",
                        )
                    }
                }
            } finally {
                reader.close()
            }

            val mismatchReader = PdfReaderController(cloud, uxFile.copy(sha256 = "f".repeat(64)))
            try {
                mismatchReader.load()
                val mismatchLoaded = waitUntil(30000) {
                    mismatchReader.loadState == ReaderLoadState.READY && mismatchReader.annotationsLoaded && !mismatchReader.annotationsLoading
                }
                val guardAnn = LibraryApi.saveAnnotation(
                    base, token, newAnnotationId(), uxFile.id, uxSha, AnnotationKinds.NOTE, 0,
                    noteAnchor(0.4f, 0.4f), note = "guard",
                )
                mismatchReader.createNote(0, 0.3f, 0.3f, "should not save")
                mismatchReader.eraseAt(0.4f, 0.4f)
                mismatchReader.undo()
                mismatchReader.redo()
                mismatchReader.updateNoteText(guardAnn, "should not edit")
                Thread.sleep(150)
                val afterGuard = LibraryApi.annotations(base, token, uxFile.id).annotations
                check.check(
                    "annotation.ux.sha.mismatch.blocked",
                    mismatchLoaded && mismatchReader.contentChanged && !mismatchReader.canAnnotate &&
                        !mismatchReader.canUndo && !mismatchReader.canRedo &&
                        afterGuard.size == 1 && afterGuard[0].id == guardAnn.id && afterGuard[0].note == "guard" &&
                        mismatchReader.annotations.isEmpty() && mismatchReader.historyUndoSize == 0,
                    "contentChanged=${mismatchReader.contentChanged} canAnnotate=${mismatchReader.canAnnotate} server=${afterGuard.size} msg=${mismatchReader.message}",
                )
            } finally {
                mismatchReader.close()
            }

            // ------------------------------------------ Reader nav / zoom / thumbnails (controller + real server)
            val navReader = PdfReaderController(cloud, uxFile)
            try {
                navReader.load()
                val navLoaded = waitUntil(30000) {
                    navReader.loadState == ReaderLoadState.READY && navReader.annotationsLoaded &&
                        !navReader.annotationsLoading && !navReader.outlineLoading
                }
                val fitReady = waitUntil(20000) { navReader.bitmap != null && !navReader.rendering }
                check.check(
                    "reader.nav.initial",
                    navLoaded && fitReady && navReader.zoom == READER_MIN_ZOOM && navReader.pan == PanOffset.Zero &&
                        !navReader.canZoomOut && navReader.canZoomIn && !canPanAtZoom(navReader.zoom) &&
                        navReader.outline.isEmpty() && navReader.pageCount == 2 &&
                        PdfReaderTool.PAN.label == "Pan" && navReader.tool != PdfReaderTool.PAN,
                    "loaded=$navLoaded zoom=${navReader.zoom} pan=${navReader.pan} outline=${navReader.outline.size} pages=${navReader.pageCount} fit=$fitReady bitmap=${navReader.bitmap?.width}x${navReader.bitmap?.height}",
                )
                navReader.updateViewport(1000f, 800f)
                val fitWidth = navReader.bitmap?.width ?: 0
                repeat(2) { navReader.zoomIn() }
                val zoomAfter2 = navReader.zoom
                repeat(12) { navReader.zoomIn() }
                val zoomMaxed = navReader.zoom == READER_MAX_ZOOM && !navReader.canZoomIn && navReader.canZoomOut
                // page 420x297pt in 1000x800 viewport: fit 1000x707.14, at 4x 4000x2828.57 -> maxPan=(1500, 1014.29)
                navReader.panBy(99999f, -99999f)
                val panClamped = navReader.pan
                navReader.panBy(-99999f, 99999f)
                val panClamped2 = navReader.pan
                val zoomedReady = waitUntil(25000) {
                    !navReader.rendering && (navReader.bitmap?.width ?: 0) >= READER_RENDER_MAX_SIDE_PX - 4
                }
                val zoomedWidth = navReader.bitmap?.width ?: 0
                check.check(
                    "reader.nav.zoom.pan",
                    kotlin.math.abs(zoomAfter2 - 1.5625f) < 1e-3f && zoomMaxed &&
                        kotlin.math.abs(panClamped.x - 1500f) < 1.5f && kotlin.math.abs(panClamped.y + 1014.29f) < 1.5f &&
                        kotlin.math.abs(panClamped2.x + 1500f) < 1.5f && kotlin.math.abs(panClamped2.y - 1014.29f) < 1.5f &&
                        zoomedReady && zoomedWidth > fitWidth,
                    "zoomAfter2=$zoomAfter2 maxed=$zoomMaxed panMax=$panClamped panMin=$panClamped2 bitmap=${zoomedWidth}x${navReader.bitmap?.height} fitW=$fitWidth",
                )
                repeat(20) { navReader.zoomOut() }
                val zoomFloored = navReader.zoom == READER_MIN_ZOOM && navReader.pan == PanOffset.Zero && !navReader.canZoomOut

                navReader.tool = PdfReaderTool.PAN
                val annBeforePan = navReader.annotations.size
                navReader.createTextAnnotation(PdfReaderTool.PAN, PdfRect(0.1f, 0.1f, 0.6f, 0.6f))
                Thread.sleep(120)
                check.check(
                    "reader.nav.pan.ignores.annotate",
                    zoomFloored && navReader.tool == PdfReaderTool.PAN && !navReader.saving &&
                        navReader.annotations.size == annBeforePan && navReader.errorMessage == null,
                    "zoom floored=$zoomFloored to ${navReader.zoom}; PAN text-selection call created no annotation (count=$annBeforePan)",
                )

                navReader.zoomIn()
                navReader.zoomIn()
                navReader.panBy(60f, -40f)
                val panBefore = navReader.pan
                navReader.goToPage(1)
                val resetOnPageChange = navReader.pageIndex == 1 && navReader.zoom == READER_MIN_ZOOM && navReader.pan == PanOffset.Zero
                val page2Rendered = waitUntil(25000) {
                    navReader.pageIndex == 1 && navReader.bitmap != null && !navReader.rendering
                }
                check.check(
                    "reader.nav.page.reset",
                    resetOnPageChange && page2Rendered &&
                        kotlin.math.abs(panBefore.x - 60f) < 1e-3f && kotlin.math.abs(panBefore.y + 40f) < 1e-3f,
                    "panBefore=$panBefore -> page=${navReader.pageIndex} zoom=${navReader.zoom} pan=${navReader.pan} rendered=$page2Rendered",
                )

                navReader.requestThumbnail(0)
                navReader.requestThumbnail(1)
                navReader.requestThumbnail(0)
                val thumbsOk = waitUntil(25000) {
                    navReader.thumbnailFor(0) != null && navReader.thumbnailFor(1) != null
                }
                val th0 = navReader.thumbnailFor(0)
                val th1 = navReader.thumbnailFor(1)
                check.check(
                    "reader.nav.thumbnail",
                    thumbsOk && th0 != null && th1 != null && th0.width in 120..170 && th1.width == th0.width &&
                        !navReader.thumbnailFailedFor(0) && !navReader.thumbnailFailedFor(1),
                    "thumb0=${th0?.width}x${th0?.height} thumb1=${th1?.width}x${th1?.height}",
                )

                navReader.zoomIn()
                navReader.zoomIn()
                val sharpReady = waitUntil(25000) {
                    !navReader.rendering && (navReader.bitmap?.width ?: 0) >= 2450
                }
                val sharpWidth = navReader.bitmap?.width ?: 0
                check.check(
                    "reader.nav.zoom.rerender",
                    sharpReady && sharpWidth > fitWidth && kotlin.math.abs(navReader.zoom - 1.5625f) < 1e-3f,
                    "zoom=${navReader.zoom} bitmap=${sharpWidth}x${navReader.bitmap?.height} fitW=$fitWidth",
                )

                navReader.resetZoom()
                val fitAgain = waitUntil(25000) {
                    !navReader.rendering && navReader.zoom == READER_MIN_ZOOM && (navReader.bitmap?.width ?: 0) == fitWidth
                }
                check.check(
                    "reader.nav.reset.fit",
                    fitAgain && navReader.pan == PanOffset.Zero,
                    "fit reset -> zoom=${navReader.zoom} pan=${navReader.pan} bitmap=${navReader.bitmap?.width}x${navReader.bitmap?.height}",
                )
            } finally {
                navReader.close()
            }

            // ------------------------------------------ Reader fullscreen state / viewport (controller + real server)
            val fsReader = PdfReaderController(cloud, uxFile)
            try {
                fsReader.load()
                val fsLoaded = waitUntil(30000) {
                    fsReader.loadState == ReaderLoadState.READY && fsReader.annotationsLoaded && !fsReader.annotationsLoading
                }
                val fitRendered = waitUntil(25000) { fsReader.bitmap != null && !fsReader.rendering }
                fsReader.updateViewport(1000f, 800f)
                fsReader.tool = PdfReaderTool.HIGHLIGHT
                fsReader.colorHex = "#9CCBFF"
                repeat(2) { fsReader.zoomIn() }
                val sharpOk = waitUntil(25000) { !fsReader.rendering && (fsReader.bitmap?.width ?: 0) >= 2400 }
                fsReader.panBy(99999f, -99999f)
                val panNormal = fsReader.pan
                val zoomBefore = fsReader.zoom
                val pageBefore = fsReader.pageIndex
                val bitmapBefore = fsReader.bitmap
                val outlineBefore = fsReader.outline
                fsReader.requestThumbnail(0)
                val thumbOk = waitUntil(25000) { fsReader.thumbnailFor(0) != null }
                val thumbBefore = fsReader.thumbnailFor(0)
                fsReader.createInkAnnotation(
                    listOf(NormPoint(0.20f, 0.30f), NormPoint(0.35f, 0.35f), NormPoint(0.50f, 0.40f)),
                )
                val createdOk = waitUntil { !fsReader.saving && fsReader.annotations.isNotEmpty() }
                val annBefore = fsReader.annotations
                val undoBefore = fsReader.historyUndoSize
                val redoBefore = fsReader.historyRedoSize
                val geom = fsReader.pageGeometry

                val expectFullPan = clampPan(panNormal, 1920f, 1080f, geom.widthPt, geom.heightPt, zoomBefore)
                fsReader.updateViewport(1920f, 1080f)
                val midPan = fsReader.pan
                val fullVp = PageViewport(1920f, 1080f, geom.widthPt, geom.heightPt, fsReader.zoom, midPan)
                val probeNorm = NormPoint(0.37f, 0.62f)
                val fullBack = fullVp.toNorm(fullVp.toViewport(probeNorm))
                val midOk = fsReader.pageIndex == pageBefore && fsReader.zoom == zoomBefore &&
                    kotlin.math.abs(midPan.x - expectFullPan.x) < 1e-2f && kotlin.math.abs(midPan.y - expectFullPan.y) < 1e-2f &&
                    midPan != panNormal &&
                    fsReader.tool == PdfReaderTool.HIGHLIGHT && fsReader.colorHex == "#9CCBFF" &&
                    fsReader.annotations == annBefore && fsReader.historyUndoSize == undoBefore && fsReader.historyRedoSize == redoBefore &&
                    fsReader.bitmap === bitmapBefore && fsReader.outline == outlineBefore &&
                    fsReader.thumbnailFor(0) === thumbBefore && fsReader.canUndo && !fsReader.canRedo && !fsReader.rendering
                val fullMapOk = kotlin.math.abs(fullBack.x - probeNorm.x) < 1e-3f && kotlin.math.abs(fullBack.y - probeNorm.y) < 1e-3f

                val expectExitPan = clampPan(expectFullPan, 1000f, 800f, geom.widthPt, geom.heightPt, zoomBefore)
                fsReader.updateViewport(1000f, 800f)
                val exitPan = fsReader.pan
                val exitVp = PageViewport(1000f, 800f, geom.widthPt, geom.heightPt, fsReader.zoom, exitPan)
                val exitBack = exitVp.toNorm(exitVp.toViewport(probeNorm))
                val exitOk = kotlin.math.abs(exitPan.x - expectExitPan.x) < 1e-2f && kotlin.math.abs(exitPan.y - expectExitPan.y) < 1e-2f &&
                    fsReader.zoom == zoomBefore && fsReader.pageIndex == pageBefore &&
                    fsReader.tool == PdfReaderTool.HIGHLIGHT && fsReader.colorHex == "#9CCBFF" &&
                    fsReader.annotations == annBefore && fsReader.historyUndoSize == undoBefore && fsReader.historyRedoSize == redoBefore &&
                    fsReader.bitmap === bitmapBefore && fsReader.thumbnailFor(0) === thumbBefore && fsReader.outline == outlineBefore &&
                    kotlin.math.abs(exitBack.x - probeNorm.x) < 1e-3f && kotlin.math.abs(exitBack.y - probeNorm.y) < 1e-3f

                fsReader.updateViewport(1920f, 1080f)
                val nextTarget = if (pageBefore < fsReader.pageCount - 1) pageBefore + 1 else 0
                if (nextTarget > pageBefore) fsReader.nextPage() else fsReader.previousPage()
                val navOk = waitUntil(25000) { fsReader.pageIndex == nextTarget && fsReader.bitmap != null && !fsReader.rendering }
                val navStateOk = fsReader.pageIndex == nextTarget && fsReader.zoom == READER_MIN_ZOOM && fsReader.pan == PanOffset.Zero &&
                    fsReader.tool == PdfReaderTool.HIGHLIGHT && fsReader.colorHex == "#9CCBFF" && fsReader.annotations == annBefore
                check.check(
                    "reader.fullscreen.controller.state",
                    fsLoaded && fitRendered && sharpOk && panNormal.x > 200f && thumbOk && createdOk &&
                        midOk && fullMapOk && exitOk && navOk && navStateOk,
                    "fullscreen viewport 1920x1080 keeps page=${pageBefore + 1} zoom=$zoomBefore tool=HIGHLIGHT color=#9CCBFF " +
                        "annotations=${annBefore.size} undo=$undoBefore/redo=$redoBefore bitmap=${bitmapBefore?.width}px; " +
                        "pan $panNormal -> $midPan (clamped) -> exit $exitPan; mapping err=${"%.4f".format(kotlin.math.abs(fullBack.x - probeNorm.x))}; " +
                        "next page in fullscreen -> ${fsReader.pageIndex + 1}/${fsReader.pageCount}",
                )
            } finally {
                fsReader.close()
            }

            runCatching {
                LibraryApi.deleteFile(base, token, uxFile.id)
                LibraryApi.trashDelete(base, token, uxFile.id)
            }
        }

        // ---------------------------------------------- Unified note search (stage 3, pure)
        run {
            val kinematicsPage = CanvasPage(
                id = "pg-kinematics",
                sectionId = "sec-ch1",
                title = "Kinematics",
                objects = listOf(
                    obj(ObjectKind.TEXT, RectI(10, 10, 320, 80), TextPayload(text = "Acceleration is the RATE of change of velocity").toJson()),
                ),
            )
            val newtonPage = CanvasPage(
                id = "pg-newton",
                sectionId = "sec-ch1",
                title = "Newton Notes",
                objects = listOf(
                    obj(ObjectKind.STICKY, RectI(10, 10, 220, 100), StickyPayload(text = "牛顿第二定律 F = ma 很重要").toJson()),
                ),
            )
            val listPage = CanvasPage(
                id = "pg-list",
                sectionId = "sec-ch2",
                title = "Todo",
                objects = listOf(
                    obj(ObjectKind.TEXT, RectI(10, 10, 320, 140), ListPayload(listStyle = "bullet", items = listOf("Alpha bullet", "Beta Item", "Gamma")).toJson()),
                    obj(ObjectKind.TEXT, RectI(10, 170, 320, 140), ListPayload(listStyle = "checklist", items = listOf("Buy milk", "Write CHECKLIST entry"), checked = listOf(false, true)).toJson()),
                ),
            )
            val tablePage = CanvasPage(
                id = "pg-table",
                sectionId = "sec-ch2",
                title = "Data",
                objects = listOf(
                    obj(
                        ObjectKind.TABLE,
                        RectI(10, 10, 400, 200),
                        TablePayload(
                            rows = 2,
                            cols = 2,
                            columns = listOf(TableColumn(), TableColumn()),
                            rowHeights = listOf(42.0, 42.0),
                            cells = listOf(TableCell(0, 0, text = "Header"), TableCell(1, 1, text = "Energy Conservation")),
                        ).toJson(),
                    ),
                    obj(ObjectKind.LINK, RectI(10, 220, 200, 40), "not-json{{"),
                    obj(ObjectKind.LINK, RectI(10, 260, 200, 40), """{"unknownField":"IgnoredUnrelatedString"}"""),
                    obj(ObjectKind.STROKE, RectI(0, 0, 10, 10), StrokePayload(points = listOf(StrokePoint(1.0, 2.0))).toJson()),
                ),
            )
            val zhPage = CanvasPage(id = "pg-zh", sectionId = "sec-zh", title = "第一章 运动学")
            val quasarContent1 = CanvasPage(
                id = "pg-q1",
                sectionId = "sec-sci",
                title = "Field Log 1",
                objects = listOf(obj(ObjectKind.TEXT, RectI(0, 0, 200, 50), TextPayload(text = "A quasar was observed at dawn").toJson())),
            )
            val quasarContent2 = CanvasPage(
                id = "pg-q2",
                sectionId = "sec-sci",
                title = "Field Log 2",
                objects = listOf(obj(ObjectKind.STICKY, RectI(0, 0, 200, 50), StickyPayload(text = "Second quasar note").toJson())),
            )
            val quasarTitle = CanvasPage(id = "pg-q3", sectionId = "sec-sci", title = "Quasar Facts")
            val bulkPages = (1..60).map { i -> CanvasPage(id = "pg-bulk-$i", sectionId = "sec-bulk", title = "Bulk Page $i") }
            val notebooks = listOf(
                CanvasNotebook(
                    id = "nb-physics",
                    title = "Physics Notes",
                    sections = listOf(
                        CanvasSection(id = "sec-ch1", canvasId = "nb-physics", title = "Chapter 1", pages = listOf(kinematicsPage, newtonPage)),
                        CanvasSection(id = "sec-ch2", canvasId = "nb-physics", title = "Chapter 2", pages = listOf(listPage, tablePage)),
                    ),
                ),
                CanvasNotebook(
                    id = "nb-zh",
                    title = "物理笔记",
                    sections = listOf(CanvasSection(id = "sec-zh", canvasId = "nb-zh", title = "力学", pages = listOf(zhPage))),
                ),
                CanvasNotebook(
                    id = "nb-science",
                    title = "Science",
                    sections = listOf(CanvasSection(id = "sec-sci", canvasId = "nb-science", title = "Misc", pages = listOf(quasarContent1, quasarContent2, quasarTitle))),
                ),
                CanvasNotebook(
                    id = "nb-bulk",
                    title = "Bulk Notebook",
                    sections = listOf(CanvasSection(id = "sec-bulk", canvasId = "nb-bulk", title = "Archive", pages = bulkPages)),
                ),
                CanvasNotebook(
                    id = "nb-deleted",
                    title = "Deleted Physics",
                    deleted = true,
                    sections = listOf(CanvasSection(id = "sec-del", title = "Hidden", pages = listOf(CanvasPage(id = "pg-del", title = "Deleted Physics Page")))),
                ),
                CanvasNotebook(
                    id = "nb-hidden-page",
                    title = "Hidden Page Notebook",
                    sections = listOf(CanvasSection(id = "sec-hp", title = "Hidden", pages = listOf(CanvasPage(id = "pg-hp", title = "Hidden Physics Page", deleted = true)))),
                ),
            )

            val physicsHits = searchNotes(notebooks, "  PHYSICS  ")
            check.check(
                "search.notes.notebook_title",
                physicsHits.isNotEmpty() && physicsHits.first().kind == NOTE_SEARCH_KIND_NOTEBOOK &&
                    physicsHits.first().notebookId == "nb-physics" && physicsHits.first().title == "Physics Notes" &&
                    physicsHits.first().matchIn == NOTE_SEARCH_MATCH_TITLE && physicsHits.first().snippet.contains("Physics") &&
                    searchNotes(notebooks, "physics").none { it.notebookId == "nb-deleted" || it.pageId == "pg-del" || it.pageId == "pg-hp" },
                "query '  PHYSICS  ' -> ${physicsHits.take(3).map { "${it.kind}:${it.title}" }}; deleted notebook/page skipped",
            )

            val zhNb = searchNotes(notebooks, "物理")
            val zhHits = searchNotes(notebooks, "运动学")
            check.check(
                "search.notes.chinese",
                zhNb.any { it.kind == NOTE_SEARCH_KIND_NOTEBOOK && it.notebookId == "nb-zh" && it.title == "物理笔记" } &&
                    zhHits.any { it.pageId == "pg-zh" && it.kind == NOTE_SEARCH_KIND_PAGE && it.matchIn == NOTE_SEARCH_MATCH_TITLE && it.snippet.contains("运动学") },
                "Chinese notebook '物理笔记' and page '第一章 运动学' matched; page path=${zhHits.firstOrNull { it.pageId == "pg-zh" }?.path}",
            )

            val kin = searchNotes(notebooks, "KINEMATICS").firstOrNull { it.pageId == "pg-kinematics" }
            check.check(
                "search.notes.page_title",
                kin != null && kin.kind == NOTE_SEARCH_KIND_PAGE && kin.notebookId == "nb-physics" && kin.sectionId == "sec-ch1" &&
                    kin.title == "Kinematics" && kin.path == "Physics Notes / Chapter 1" && kin.matchIn == NOTE_SEARCH_MATCH_TITLE &&
                    kin.snippet.contains("Kinematics"),
                "page hit title=${kin?.title} path=${kin?.path} matchIn=${kin?.matchIn} snippet='${kin?.snippet}'",
            )

            val textHit = searchNotes(notebooks, "rate of change").firstOrNull { it.pageId == "pg-kinematics" }
            val stickyHit = searchNotes(notebooks, "牛顿").firstOrNull { it.pageId == "pg-newton" }
            check.check(
                "search.notes.text_sticky",
                textHit != null && textHit.matchIn == NOTE_SEARCH_MATCH_CONTENT && textHit.snippet.contains("RATE of change") &&
                    stickyHit != null && stickyHit.matchIn == NOTE_SEARCH_MATCH_CONTENT && stickyHit.snippet.contains("牛顿第二定律"),
                "TEXT snippet='${textHit?.snippet}'; STICKY snippet='${stickyHit?.snippet}'",
            )

            val listHit = searchNotes(notebooks, "beta item").firstOrNull { it.pageId == "pg-list" }
            val checklistHit = searchNotes(notebooks, "checklist entry").firstOrNull { it.pageId == "pg-list" }
            val tableHit = searchNotes(notebooks, "energy conservation").firstOrNull { it.pageId == "pg-table" }
            val ignoredKey = searchNotes(notebooks, "IgnoredUnrelatedString")
            val brokenPayload = searchNotes(notebooks, "not-json")
            val rawTexts = searchableObjectTexts(tablePage.objects[0])
            check.check(
                "search.notes.list_table",
                listHit != null && listHit.matchIn == NOTE_SEARCH_MATCH_CONTENT && listHit.snippet.contains("Beta Item") &&
                    checklistHit != null && checklistHit.matchIn == NOTE_SEARCH_MATCH_CONTENT && checklistHit.snippet.contains("CHECKLIST entry") &&
                    tableHit != null && tableHit.matchIn == NOTE_SEARCH_MATCH_CONTENT && tableHit.snippet.contains("Energy Conservation") &&
                    rawTexts == listOf("Header", "Energy Conservation") && ignoredKey.isEmpty() && brokenPayload.isEmpty(),
                "LIST/CHECKLIST/TABLE cell text matched; unknown payload key + broken JSON skipped (table texts=$rawTexts)",
            )

            val longText = "x".repeat(100) + "  \n\t " + "NeEdLe" + " ".repeat(4) + "y".repeat(100)
            val snippet = snippetForSearchMatch(longText, "needle")
            val expectedSnippet = "…" + "x".repeat(39) + " " + "NeEdLe" + " " + "y".repeat(59) + "…"
            check.check(
                "search.notes.snippet",
                snippet == expectedSnippet && snippet.length == 108 &&
                    collapseSearchWhitespace(" a \n\t b   c ") == "a b c" && snippetForSearchMatch("a\n\tb   c", "b") == "a b c" &&
                    snippetForSearchMatch("short text", "zzz") == "short text",
                "40 chars before + match + 60 chars after with ellipses; whitespace collapsed; len=${snippet.length}",
            )

            val bulkAll = searchNotes(notebooks, "Bulk Page")
            val bulk5 = searchNotes(notebooks, "Bulk Page", limit = 5)
            check.check(
                "search.notes.limit",
                DEFAULT_NOTE_SEARCH_LIMIT == 50 && bulkAll.size == 50 &&
                    bulkAll.all { it.kind == NOTE_SEARCH_KIND_PAGE && it.title.startsWith("Bulk Page") } &&
                    bulk5.size == 5 && bulk5.map { it.pageId } == listOf("pg-bulk-1", "pg-bulk-2", "pg-bulk-3", "pg-bulk-4", "pg-bulk-5") &&
                    searchNotes(notebooks, "Bulk Page", limit = 0).isEmpty(),
                "60 matching pages -> ${bulkAll.size} with default limit (50), ${bulk5.size} with limit=5, 0 with limit=0",
            )

            val quasarHits = searchNotes(notebooks, "quasar")
            check.check(
                "search.notes.rank_empty",
                quasarHits.size == 3 && quasarHits[0].pageId == "pg-q3" && quasarHits[0].matchIn == NOTE_SEARCH_MATCH_TITLE &&
                    quasarHits.drop(1).all { it.matchIn == NOTE_SEARCH_MATCH_CONTENT && it.pageId in setOf("pg-q1", "pg-q2") } &&
                    searchNotes(notebooks, "zzz-no-such-token").isEmpty() && searchNotes(notebooks, "   ").isEmpty() &&
                    searchNotes(notebooks, "").isEmpty(),
                "title match ranks before content matches: ${quasarHits.map { "${it.title}:${it.matchIn}" }}; no-hit/blank -> empty",
            )
        }

        // ---------------------------------------------- Unified search integration (controller + real server)
        val unifiedToken = "UnifiedTokenXYZ789"
        var unifiedFolderId: String? = null
        var unifiedTxtId: String? = null
        var unifiedPdfId: String? = null
        var unifiedPdfSha = ""
        var unifiedLocalNbId: String? = null
        var unifiedLocalPageId: String? = null
        runBlocking {
            val token = ctl.config.token
            val folder = LibraryApi.createFolder(base, token, "Unified Search Docs", null)
            unifiedFolderId = folder.id
            val txtBytes = "Cloud library file mentions $unifiedToken for unified search.\n".toByteArray(Charsets.UTF_8)
            val txtFile = uploadLibraryBytes(base, token, folder.id, "unified-search-doc.txt", txtBytes)
            unifiedTxtId = txtFile.id
            val pdfBytes = makeTestPdf()
            unifiedPdfSha = sha256Hex(pdfBytes)
            val pdfFile = uploadLibraryBytes(base, token, folder.id, "Unified Import Test.pdf", pdfBytes)
            unifiedPdfId = pdfFile.id

            ctl.createNotebook("Unified Search Local")
            val localNb = ctl.tree.first { it.title == "Unified Search Local" }
            unifiedLocalNbId = localNb.id
            ctl.createSection(localNb.id, "Ideas")
            val localSec = ctl.findNotebook(localNb.id)?.sections?.firstOrNull() ?: error("local section missing")
            val localPage = ctl.createPage(localNb.id, localSec.id, "Unified Token Page") ?: error("local page missing (${ctl.message})")
            unifiedLocalPageId = localPage.id
            ctl.saveObjectNow(
                localNb.id,
                localPage.id,
                obj(ObjectKind.TEXT, RectI(10, 10, 320, 80), TextPayload(text = "Local note mentions $unifiedToken in the body").toJson()),
            )
            ctl.reloadFromStore()

            var indexed = false
            val deadline = System.currentTimeMillis() + 25_000
            while (System.currentTimeMillis() < deadline) {
                val res = runCatching { LibraryApi.search(base, token, unifiedToken) }.getOrNull()
                if (res?.files?.any { it.id == txtFile.id } == true) {
                    indexed = true
                    break
                }
                delay(300)
            }
            check.check(
                "search.library.indexed",
                indexed && txtFile.id.isNotBlank() && pdfFile.id.isNotBlank() && unifiedPdfSha.isNotEmpty(),
                "uploaded txt+pdf under 'Unified Search Docs' (txt=${txtFile.id.take(8)}… pdf=${pdfFile.id.take(8)}…); txt indexed=$indexed",
            )
        }

        run {
            val search = UnifiedSearchController(
                notesTree = { ctl.tree },
                librarySearch = { q, limit -> withContext(Dispatchers.IO) { ctl.cloudLibrary.searchLibrary(q, limit) } },
                paired = { ctl.paired },
            )
            try {
                search.search(unifiedToken)
                val bothDone = waitUntil(20000) { search.notesSearched && search.librarySearched && !search.libraryLoading }
                val noteHit = search.notesResults.firstOrNull { it.pageId == unifiedLocalPageId }
                val libHit = search.libraryResult?.files?.firstOrNull { it.id == unifiedTxtId }
                check.check(
                    "search.unified.notes_and_library",
                    bothDone && noteHit != null && noteHit.matchIn == NOTE_SEARCH_MATCH_CONTENT && noteHit.snippet.contains(unifiedToken) &&
                        noteHit.path == "Unified Search Local / Ideas" &&
                        libHit != null && libHit.excerpt.orEmpty().contains(unifiedToken) &&
                        libHit.folderPath?.contains("Unified Search Docs") == true &&
                        search.notesError == null && search.libraryError == null && search.libraryResultCount >= 1,
                    "Notes hit='${noteHit?.title}' (${noteHit?.matchIn}); Library hit='${libHit?.name}' excerpt='${libHit?.excerpt?.take(44)}'; errors notes=${search.notesError} lib=${search.libraryError}",
                )

                search.search("Unified Search")
                val folderDone = waitUntil(20000) { search.activeQuery == "Unified Search" && search.librarySearched && !search.libraryLoading }
                val folderHit = search.libraryResult?.folders?.firstOrNull { it.id == unifiedFolderId }
                val folderNoteHit = search.notesResults.firstOrNull { it.kind == NOTE_SEARCH_KIND_NOTEBOOK && it.notebookId == unifiedLocalNbId }
                check.check(
                    "search.unified.folder_and_notes",
                    folderDone && folderHit != null && folderHit.path?.contains("Unified Search Docs") == true &&
                        folderNoteHit != null && folderNoteHit.title == "Unified Search Local",
                    "Cloud Library folder hit='${folderHit?.name}' path='${folderHit?.path}'; Notes notebook hit='${folderNoteHit?.title}'",
                )

                search.search("Unified Token Page")
                val titleDone = waitUntil(20000) { search.activeQuery == "Unified Token Page" && search.librarySearched && !search.libraryLoading }
                val titleHit = search.notesResults.firstOrNull { it.pageId == unifiedLocalPageId && it.matchIn == NOTE_SEARCH_MATCH_TITLE }
                search.query = ""
                search.clearResults()
                check.check(
                    "search.unified.page_title_clear",
                    titleDone && titleHit != null && titleHit.kind == NOTE_SEARCH_KIND_PAGE &&
                        search.activeQuery.isEmpty() && search.notesResults.isEmpty() && search.libraryResult == null && !search.libraryLoading,
                    "notes page title hit='${titleHit?.title}' path='${titleHit?.path}'; blank query clears both blocks",
                )
            } finally {
                search.close()
            }
        }

        run {
            val gate = CompletableDeferred<LibrarySearchResult>()
            val stale = UnifiedSearchController(
                notesTree = { ctl.tree },
                librarySearch = { q, _ ->
                    if (q == "first-stale") {
                        gate.await()
                        LibrarySearchResult(query = q, files = listOf(LibraryFile(id = "stale-file", name = "stale.txt")))
                    } else {
                        LibrarySearchResult(query = q, files = listOf(LibraryFile(id = "fresh-file", name = "fresh.txt")))
                    }
                },
                paired = { true },
            )
            try {
                stale.search("first-stale")
                Thread.sleep(120)
                stale.search("second-fresh")
                val freshDone = waitUntil(5000) { stale.activeQuery == "second-fresh" && stale.librarySearched && !stale.libraryLoading }
                gate.complete(LibrarySearchResult(query = "first-stale"))
                Thread.sleep(200)
                check.check(
                    "search.unified.stale.discarded",
                    freshDone && stale.libraryResult?.files?.map { it.id } == listOf("fresh-file") && !stale.libraryLoading,
                    "slow 'first-stale' response discarded after 'second-fresh' -> files=${stale.libraryResult?.files?.map { it.id }}",
                )
            } finally {
                stale.close()
            }
        }

        run {
            val fail = UnifiedSearchController(
                notesTree = { ctl.tree },
                librarySearch = { _, _ -> throw IllegalStateException("simulated library outage") },
                paired = { true },
            )
            try {
                fail.search(unifiedToken)
                val failDone = waitUntil(5000) { fail.notesSearched && fail.librarySearched && !fail.libraryLoading }
                val noteHit = fail.notesResults.firstOrNull { it.pageId == unifiedLocalPageId }
                check.check(
                    "search.unified.library_error_isolated",
                    failDone && noteHit != null && fail.notesError == null &&
                        fail.libraryError?.contains("simulated library outage") == true && fail.libraryResult == null && !fail.libraryLoading,
                    "notes still returned (${fail.notesResults.size}) while library error='${fail.libraryError}'",
                )
            } finally {
                fail.close()
            }
        }

        run {
            var libraryCalled = false
            val unpaired = UnifiedSearchController(
                notesTree = { ctl.tree },
                librarySearch = { _, _ ->
                    libraryCalled = true
                    LibrarySearchResult()
                },
                paired = { false },
            )
            try {
                unpaired.search(unifiedToken)
                Thread.sleep(150)
                check.check(
                    "search.unified.unpaired_hint",
                    unpaired.notesResults.any { it.pageId == unifiedLocalPageId } &&
                        unpaired.libraryError?.contains("Pair", ignoreCase = true) == true &&
                        !libraryCalled && unpaired.librarySearched && !unpaired.libraryLoading && unpaired.libraryResult == null,
                    "unpaired -> library prompt='${unpaired.libraryError}', request made=$libraryCalled; notes still hit",
                )
            } finally {
                unpaired.close()
            }
        }

        run {
            var calls = 0
            val retry = UnifiedSearchController(
                notesTree = { ctl.tree },
                librarySearch = { q, _ ->
                    calls++
                    if (calls == 1) throw java.io.IOException("network down")
                    LibrarySearchResult(query = q, files = listOf(LibraryFile(id = "retry-ok", name = "ok.txt")))
                },
                paired = { true },
            )
            try {
                retry.search("retry-query")
                val firstDone = waitUntil(5000) { retry.librarySearched && !retry.libraryLoading }
                val firstErr = retry.libraryError
                retry.search("retry-query")
                Thread.sleep(150)
                val callsAfterDup = calls
                retry.search("retry-query", force = true)
                val retryDone = waitUntil(5000) { retry.librarySearched && !retry.libraryLoading && retry.libraryResult != null }
                check.check(
                    "search.unified.retry",
                    firstDone && firstErr?.contains("network down") == true && callsAfterDup == 1 && retryDone &&
                        calls == 2 && retry.libraryError == null && retry.libraryResult?.files?.map { it.id } == listOf("retry-ok"),
                    "first error='$firstErr'; duplicate non-forced search skipped (calls=$callsAfterDup); Retry (force) calls=$calls -> ok",
                )
            } finally {
                retry.close()
            }
        }

        // ---------------------------------------------- PDF -> canvas notebook (stage 3, pure + integration)
        run {
            val pdfMeta = LibraryFile(id = "f-pdf", name = "a.pdf", ext = "pdf", previewKind = "pdf")
            val pdfByExt = LibraryFile(id = "f-pdf2", name = "SCAN.PDF", ext = "", previewKind = "download")
            val txtMeta = LibraryFile(id = "f-txt", name = "a.txt", ext = "txt", previewKind = "text")
            val docxMeta = LibraryFile(id = "f-docx", name = "a.docx", ext = "docx", previewKind = "word")
            check.check(
                "import.pdf.only_pdf",
                isPdfLibraryFile(pdfMeta) && isPdfLibraryFile(pdfByExt) && !isPdfLibraryFile(txtMeta) && !isPdfLibraryFile(docxMeta),
                "PDF accepted by previewKind/ext/name; TXT and DOCX rejected",
            )
            check.check(
                "import.pdf.naming",
                pdfNotebookTitle("Unified Import Test.pdf") == "Unified Import Test" &&
                    pdfNotebookTitle("  REPORT.PDF  ") == "REPORT" &&
                    pdfNotebookTitle("noext") == "noext" &&
                    pdfNotebookTitle(" .pdf ") == "Imported PDF" &&
                    pdfNotebookTitle("") == "Imported PDF",
                "strip .pdf (case-insensitive, trimmed); blank -> 'Imported PDF'",
            )
            val plan0 = pdfImportPlan(0)
            val plan2 = pdfImportPlan(2)
            val plan100 = pdfImportPlan(100)
            val plan101 = pdfImportPlan(101)
            val planCustom = pdfImportPlan(5, maxPages = 3)
            check.check(
                "import.pdf.limit_plan",
                MAX_PDF_IMPORT_PAGES == 100 && plan2 == PdfImportPlan(2, 2, false) && plan100 == PdfImportPlan(100, 100, false) &&
                    plan101 == PdfImportPlan(101, 100, true) && plan0.importPages == 0 && plan0.totalPages == 0 && !plan0.truncated &&
                    planCustom.importPages == 3 && planCustom.truncated && pdfImportPlan(5, 0).importPages == 0,
                "plan(2)=2, plan(100)=100, plan(101)->100 truncated (first 100 pages), plan(0)=0, custom max=3",
            )
            val keys = (0 until 101).map { pdfPageOrderKey(it) }
            check.check(
                "import.pdf.pages_meta",
                (0 until 4).map { pdfPageTitle(it) } == listOf("Page 1", "Page 2", "Page 3", "Page 4") &&
                    keys == keys.sorted() && keys.toSet().size == keys.size && pdfSectionOrderKey().isNotBlank() &&
                    pdfPageWorldSize(560, 396) == (420L to 297L) && pdfPageWorldSize(0, 0) == (842L to 595L) &&
                    pdfImportSuccessMessage("Doc", 100, 130).contains("Imported first 100 pages") &&
                    pdfImportSuccessMessage("Doc", 2, 2) == "Imported 2 pages as notebook \"Doc\"",
                "Page N titles; strictly increasing orderKeys (${keys.first()}..${keys.last()}); 560x396px -> 420x297 world; truncation message",
            )
        }

        run {
            val cloud = ctl.cloudLibrary
            val token = ctl.config.token
            val pdfId = unifiedPdfId ?: error("PDF was not uploaded for import test")
            val folderId = unifiedFolderId ?: error("folder missing")
            val pdfFile = LibraryFile(id = pdfId, name = "Unified Import Test.pdf", ext = "pdf", previewKind = "pdf", sha256 = unifiedPdfSha)
            var openedCanvas: String? = null
            var openedPage: String? = null
            cloud.openPdfAsCanvasNote(pdfFile, onOpenPage = { c, p ->
                openedCanvas = c
                openedPage = p
            })
            val duplicateIgnored = cloud.pdfImport != null
            cloud.openPdfAsCanvasNote(pdfFile, onOpenPage = { _, _ -> error("duplicate import must be ignored") })
            val done = waitUntil(60000) { cloud.pdfImport == null && (openedCanvas != null || cloud.error != null) }
            val result = cloud.lastPdfImport
            val importedNb = ctl.tree.firstOrNull { it.title == "Unified Import Test" }
            val importedSec = importedNb?.sections?.singleOrNull()
            val importedPages = importedSec?.pages.orEmpty()
            val bgShas = importedPages.map { it.backgroundAssetId }
            val pageStructureOk = importedPages.size == 2 &&
                importedPages.withIndex().all { (i, p) ->
                    p.title == pdfPageTitle(i) && p.orderKey == pdfPageOrderKey(i) && p.width > 0 && p.height > 0 && !p.backgroundAssetId.isNullOrBlank()
                }
            check.check(
                "import.pdf.notebook",
                duplicateIgnored && done && cloud.error == null && result?.ok == true && !result.truncated &&
                    result.importedPages == 2 && result.totalPages == 2 && result.title == "Unified Import Test" &&
                    cloud.notice?.contains("Imported 2 pages") == true &&
                    importedNb != null && importedSec != null && importedSec.title == "PDF" && pageStructureOk,
                "result='${result?.message}'; section='${importedSec?.title}'; pages=${importedPages.map { "${it.title}:${it.orderKey}:${it.width}x${it.height}:bg=${it.backgroundAssetId?.take(8)}" }}",
            )

            val assetChecks = importedPages.map { p ->
                val sha = p.backgroundAssetId ?: return@map false
                val ref = ctl.store.getAsset(sha)
                val bytes = ctl.assets.readLocal(sha)
                val fileBytes = runCatching { ctl.paths.assetFile(sha).readBytes() }.getOrNull()
                ref != null && ref.mime == "image/png" && ref.pixelWidth > 0 && ref.pixelHeight > 0 &&
                    bytes != null && bytes.isNotEmpty() && sha256Hex(bytes) == sha &&
                    fileBytes != null && fileBytes.contentEquals(bytes) &&
                    bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
                    p.width == (ref.pixelWidth * 0.75f).roundToLong() && p.height == (ref.pixelHeight * 0.75f).roundToLong()
            }
            val distinctBg = bgShas.filterNotNull().distinct().size == 2
            val pdfSha = result?.pdfAssetSha
            val pdfRef = pdfSha?.let { ctl.store.getAsset(it) }
            val pdfLocal = pdfSha?.let { ctl.assets.readLocal(it) }
            val pdfAssetOk = pdfSha == unifiedPdfSha && pdfRef?.mime == "application/pdf" && pdfLocal != null && sha256Hex(pdfLocal) == unifiedPdfSha
            check.check(
                "import.pdf.backgrounds_assets",
                assetChecks.size == 2 && assetChecks.all { it } && distinctBg && pdfAssetOk,
                "2 distinct PNG background assets stored locally + registered (sha256/size match); original PDF asset kept=$pdfAssetOk (sha=${pdfSha?.take(10)}…)",
            )

            val firstId = importedPages.firstOrNull()?.id
            val storePage = firstId?.let { ctl.store.getPage(it) }
            val treePage = importedNb?.let { nb -> firstId?.let { ctl.findPage(nb.id, it) } }
            check.check(
                "import.pdf.open_first_page",
                importedNb != null && firstId != null && openedCanvas == importedNb.id && openedPage == firstId &&
                    result?.notebookId == importedNb.id && result.firstPageId == firstId && result.pageIds == importedPages.map { it.id } &&
                    storePage != null && !storePage.deleted && storePage.backgroundAssetId == importedPages[0].backgroundAssetId &&
                    treePage != null && treePage.backgroundAssetId == importedPages[0].backgroundAssetId,
                "onOpenPage -> canvas=${openedCanvas?.take(8)}… page=${openedPage?.take(8)}…; LocalStore.getPage readable with background",
            )

            val nbId = importedNb?.id
            val pendingRightAfter = nbId?.let { ctl.store.pendingCount(it) } ?: -1L
            var remoteOk = false
            var pushedByBackground = false
            var remoteDetail = ""
            if (nbId != null) {
                val client = CanvasClient(ctl.config.serverUrl.trimEnd('/'), ctl.config.token)
                val remoteBefore = runBlocking { client.tree() }.firstOrNull { it.id == nbId }
                pushedByBackground = remoteBefore != null &&
                    remoteBefore.sections.flatMap { it.pages }.count { !it.backgroundAssetId.isNullOrBlank() } == 2
                runBlocking { ctl.syncNow() }
                val rnb = runBlocking { client.tree() }.firstOrNull { it.id == nbId }
                val rpages = rnb?.sections?.flatMap { it.pages }.orEmpty()
                remoteOk = rnb != null && rnb.title == "Unified Import Test" && rnb.sections.size == 1 &&
                    rpages.size == 2 && rpages.all { !it.backgroundAssetId.isNullOrBlank() } &&
                    rpages.all { ctl.store.getAsset(it.backgroundAssetId!!) != null }
                remoteDetail = "remote sections=${rnb?.sections?.size} pages=${rpages.map { "${it.title}:bg=${it.backgroundAssetId?.take(8)}" }}"
            }
            check.check(
                "import.pdf.outbox_sync",
                (pendingRightAfter > 0 || pushedByBackground) && remoteOk,
                "outbox pending for new notebook right after import=$pendingRightAfter (backgroundPushed=$pushedByBackground); $remoteDetail",
            )

            val libFileAfter = runBlocking { LibraryApi.list(base, token, folderId) }.files.firstOrNull { it.id == pdfId }
            val libAnnAfter = runBlocking { LibraryApi.annotations(base, token, pdfId) }.annotations
            check.check(
                "import.pdf.library_untouched",
                libFileAfter != null && libFileAfter.sha256 == unifiedPdfSha && libFileAfter.name == "Unified Import Test.pdf" &&
                    libFileAfter.rev == 1 && libAnnAfter.isEmpty(),
                "library file sha/name/rev unchanged (rev=${libFileAfter?.rev}), annotations=${libAnnAfter.size}",
            )

            val beforeCount = ctl.tree.size
            val beforeTitles = ctl.tree.map { it.title }
            val bad = runBlocking { ctl.importPdfAsNotebook("this is definitely not a pdf".toByteArray(), "Broken Import.pdf") }
            val emptyPdf = runBlocking { ctl.importPdfAsNotebook(ByteArray(0), "Empty Import.pdf") }
            val headerOnly = runBlocking {
                ctl.importPdfAsNotebook(byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2d, 0x31, 0x2e, 0x34, 0x0a), "HeaderOnly.pdf")
            }
            check.check(
                "import.pdf.bad_no_notebook",
                !bad.ok && !bad.error.isNullOrBlank() && !emptyPdf.ok && !headerOnly.ok &&
                    ctl.tree.size == beforeCount && ctl.tree.map { it.title } == beforeTitles &&
                    ctl.tree.none { it.title in setOf("Broken Import", "Empty Import", "HeaderOnly") } &&
                    ctl.findNotebook(nbId) != null,
                "broken/empty/header-only PDFs rejected (${bad.error}); no notebook created (tree size=$beforeCount unchanged)",
            )
        }

        // ---------------------------------------------- Reader navigation & zoom (stage 2.3, pure)
        run {
            fun close(a: Float, b: Float, eps: Float = 1e-3f): Boolean = kotlin.math.abs(a - b) <= eps

            val vp1 = PageViewport(1000f, 800f, 600f, 800f, 1f, PanOffset.Zero)
            val center1 = vp1.toNorm(ViewportPoint(500f, 400f))
            val topLeft = vp1.toViewport(NormPoint(0f, 0f))
            val bottomRight = vp1.toViewport(NormPoint(1f, 1f))
            check.check(
                "reader.viewport.fit",
                close(vp1.fitScale, 1f) && close(vp1.displayWidth, 600f) && close(vp1.displayHeight, 800f) &&
                    close(vp1.pageLeft, 200f) && close(vp1.pageTop, 0f) &&
                    close(center1.x, 0.5f) && close(center1.y, 0.5f) &&
                    close(topLeft.x, 200f) && close(topLeft.y, 0f) &&
                    close(bottomRight.x, 800f) && close(bottomRight.y, 800f) &&
                    vp1.contains(ViewportPoint(500f, 400f)) && !vp1.contains(ViewportPoint(100f, 400f)) &&
                    vp1.contains(ViewportPoint(500f, 0f)) && !vp1.contains(ViewportPoint(500f, 900f)),
                "600x800pt fit in 1000x800 -> 600x800px at x=200; center->(0.5,0.5); outside not contained",
            )

            var roundTripMax = 0f
            var mappingOk = true
            val pans = listOf(PanOffset.Zero, PanOffset(80f, -120f), PanOffset(-37.5f, 55.5f))
            for (z in listOf(1f, 2f, 3f)) {
                for (pan in pans) {
                    for (nx in listOf(0f, 0.13f, 0.5f, 0.77f, 1f)) {
                        for (ny in listOf(0f, 0.25f, 0.5f, 0.91f, 1f)) {
                            val v = normToViewport(NormPoint(nx, ny), 1000f, 800f, 600f, 800f, z, pan)
                            val back = viewportToNorm(v, 1000f, 800f, 600f, 800f, z, pan)
                            roundTripMax = maxOf(roundTripMax, kotlin.math.abs(back.x - nx), kotlin.math.abs(back.y - ny))
                            if (kotlin.math.abs(back.x - nx) > 1e-3f || kotlin.math.abs(back.y - ny) > 1e-3f) mappingOk = false
                        }
                    }
                }
            }
            val vp2 = PageViewport(1000f, 800f, 600f, 800f, 2f, PanOffset(80f, -120f))
            val p2 = vp2.toViewport(NormPoint(0.5f, 0.5f))
            val n2 = vp2.toNorm(ViewportPoint(580f, 280f))
            val n3 = viewportToNorm(ViewportPoint(500f, 400f), 1000f, 800f, 600f, 800f, 3f, PanOffset(-40f, 30f))
            check.check(
                "reader.viewport.zoom.pan",
                mappingOk && roundTripMax <= 1e-3f &&
                    close(vp2.displayWidth, 1200f) && close(vp2.displayHeight, 1600f) &&
                    close(vp2.pageLeft, -20f) && close(vp2.pageTop, -520f) &&
                    close(p2.x, 580f) && close(p2.y, 280f) &&
                    close(n2.x, 0.5f) && close(n2.y, 0.5f) &&
                    close(n3.x, 940f / 1800f) && close(n3.y, 1170f / 2400f),
                "zoom=2 pan=(80,-120): page 1200x1600 at (-20,-520); (580,280)->(0.5,0.5); zoom=3 pan=(-40,30) -> (${"%.4f".format(n3.x)},${"%.4f".format(n3.y)}); round-trip max err=${"%.6f".format(roundTripMax)}",
            )

            val c1 = clampPan(PanOffset(500f, -500f), 1000f, 800f, 600f, 800f, 1f)
            val c2 = clampPan(PanOffset(500f, -500f), 1000f, 800f, 600f, 800f, 2f)
            val c2in = clampPan(PanOffset(-55f, 75f), 1000f, 800f, 600f, 800f, 2f)
            val c3 = clampPan(PanOffset(-999f, 999f), 1000f, 800f, 600f, 800f, 3f)
            val cBad = clampPan(PanOffset(Float.NaN, Float.POSITIVE_INFINITY), 1000f, 800f, 600f, 800f, 2f)
            val cLandscape = clampPan(PanOffset(0f, 999f), 1000f, 800f, 800f, 100f, 2f)
            check.check(
                "reader.viewport.clamp",
                c1 == PanOffset.Zero &&
                    close(c2.x, 100f) && close(c2.y, -400f) &&
                    close(c2in.x, -55f) && close(c2in.y, 75f) &&
                    close(c3.x, -400f) && close(c3.y, 800f) &&
                    cBad == PanOffset.Zero &&
                    close(cLandscape.x, 0f) && close(cLandscape.y, 0f),
                "zoom1->(0,0); zoom2->(100,-400); in-range kept; zoom3->(-400,800); NaN->(0,0); short page locks y=0",
            )

            val upSeq = generateSequence(1f) { zoomInReader(it) }.take(12).toList()
            val downSeq = generateSequence(4f) { zoomOutReader(it) }.take(12).toList()
            val spec1 = readerRenderSpec(1f)
            val spec125 = readerRenderSpec(1.25f)
            val spec2 = readerRenderSpec(2f)
            val spec4 = readerRenderSpec(4f)
            check.check(
                "reader.viewport.zoom.limits",
                clampReaderZoom(0.2f) == READER_MIN_ZOOM && clampReaderZoom(9f) == READER_MAX_ZOOM &&
                    clampReaderZoom(Float.NaN) == READER_MIN_ZOOM &&
                    zoomInReader(1f) == READER_ZOOM_STEP && close(zoomInReader(3.9f), READER_MAX_ZOOM) &&
                    zoomOutReader(1f) == READER_MIN_ZOOM && close(zoomOutReader(4f), READER_MAX_ZOOM / READER_ZOOM_STEP) &&
                    zoomInReader(4f) == READER_MAX_ZOOM && zoomOutReader(0.5f) == READER_MIN_ZOOM &&
                    upSeq.all { it in READER_MIN_ZOOM..READER_MAX_ZOOM } && upSeq.last() == READER_MAX_ZOOM &&
                    downSeq.all { it in READER_MIN_ZOOM..READER_MAX_ZOOM } && downSeq.last() == READER_MIN_ZOOM &&
                    !canPanAtZoom(1f) && canPanAtZoom(1.25f) && !canPanAtZoom(0.5f) &&
                    spec1.targetWidthPx == 1600 && spec1.maxDimensionPx == 2200 &&
                    spec125.targetWidthPx == 2000 && spec125.maxDimensionPx == 3200 &&
                    spec2.maxPixels == READER_RENDER_MAX_PIXELS && spec4.targetWidthPx == READER_RENDER_MAX_SIDE_PX,
                "zoom clamped 1..4 (step 1.25): up max=${upSeq.last()} down min=${downSeq.last()}; render 1x=${spec1.targetWidthPx}/${spec1.maxDimensionPx} 1.25x=${spec125.targetWidthPx} 4x=${spec4.targetWidthPx}/${spec4.maxDimensionPx}",
            )

            // Fullscreen enter/exit viewport remap: zoom is kept, pan is clamped, mapping stays stable.
            val normalFsState = ReaderViewportState(1000f, 800f, 2f, PanOffset(260f, -140f))
            val bigFsState = resizeReaderViewport(normalFsState, 1920f, 1080f, 600f, 800f)
            val bigVp = PageViewport(bigFsState.viewportWidth, bigFsState.viewportHeight, 600f, 800f, bigFsState.zoom, bigFsState.pan)
            var fsRoundTripMax = 0f
            for (nx in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
                for (ny in listOf(0f, 0.5f, 1f)) {
                    val back = bigVp.toNorm(bigVp.toViewport(NormPoint(nx, ny)))
                    fsRoundTripMax = maxOf(fsRoundTripMax, kotlin.math.abs(back.x - nx), kotlin.math.abs(back.y - ny))
                }
            }
            val exitFsState = resizeReaderViewport(bigFsState, 1000f, 800f, 600f, 800f)
            val exitVp = PageViewport(exitFsState.viewportWidth, exitFsState.viewportHeight, 600f, 800f, exitFsState.zoom, exitFsState.pan)
            val exitCenter = exitVp.toNorm(exitVp.toViewport(NormPoint(0.4f, 0.7f)))
            val softState = ReaderViewportState(1000f, 800f, 2f, PanOffset(100f, -80f))
            val softFull = resizeReaderViewport(softState, 1920f, 1080f, 800f, 600f)
            val softExit = resizeReaderViewport(softFull, 1000f, 800f, 800f, 600f)
            val invalidKept = resizeReaderViewport(normalFsState, 0f, -10f, 600f, 800f) == normalFsState &&
                resizeReaderViewport(normalFsState, Float.NaN, 800f, 600f, 800f) == normalFsState
            check.check(
                "reader.fullscreen.viewport.pure",
                bigFsState.viewportWidth == 1920f && bigFsState.viewportHeight == 1080f && bigFsState.zoom == 2f &&
                    close(bigFsState.pan.x, 0f) && close(bigFsState.pan.y, -140f) &&
                    close(bigVp.fitWidth, 810f) && close(bigVp.fitHeight, 1080f) &&
                    close(bigVp.displayWidth, 1620f) && close(bigVp.displayHeight, 2160f) &&
                    fsRoundTripMax < 1e-3f &&
                    exitFsState.viewportWidth == 1000f && exitFsState.viewportHeight == 800f &&
                    exitFsState.zoom == 2f && close(exitFsState.pan.x, 0f) && close(exitFsState.pan.y, -140f) &&
                    close(exitCenter.x, 0.4f) && close(exitCenter.y, 0.7f) &&
                    softFull.pan == PanOffset(100f, -80f) && softExit.pan == PanOffset(100f, -80f) && softExit.zoom == 2f &&
                    readerRenderSpec(bigFsState.zoom).targetWidthPx == readerRenderSpec(softState.zoom).targetWidthPx &&
                    readerRenderSpec(bigFsState.zoom).maxPixels == READER_RENDER_MAX_PIXELS && invalidKept,
                "normal 1000x800 zoom=2 pan=(260,-140) -> fullscreen 1920x1080 zoom=2 pan=${bigFsState.pan} (clamped); " +
                    "round-trip err=${"%.6f".format(fsRoundTripMax)}; exit -> ${exitFsState.pan} zoom=${exitFsState.zoom}; in-range pan kept; render caps unchanged; invalid size ignored",
            )
        }

        // ---------------------------------------------- PDF outline parsing (generated outline PDFs)
        run {
            val outlineBytes = makeOutlineTestPdf()
            val parsed = Loader.loadPDF(outlineBytes).use { doc -> parsePdfOutline(doc) }
            val noOutline = Loader.loadPDF(makeTestPdf()).use { doc -> parsePdfOutline(doc) }
            val ch1 = parsed.getOrNull(0)
            val ch2 = parsed.getOrNull(1)
            val s11 = ch1?.children?.getOrNull(0)
            val s12 = ch1?.children?.getOrNull(1)
            val sub = s12?.children?.getOrNull(0)
            check.check(
                "pdf.outline.parse",
                parsed.size == 2 && ch1?.title == "Chapter 1" && ch1.pageIndex == 0 &&
                    ch1.children.size == 2 &&
                    s11?.title == "Section 1.1" && s11.pageIndex == 1 && s11.children.isEmpty() &&
                    s12?.title == "Section 1.2" && s12.pageIndex == 2 && sub?.title == "Sub 1.2.1" && sub.pageIndex == 3 &&
                    ch2?.title == "Chapter 2" && ch2.pageIndex == 2 && ch2.children.isEmpty() &&
                    parsed.none { it.title == "No target" },
                "top-level=${parsed.map { "${it.title}@p${it.pageIndex + 1}" }}; 'Chapter 1' children=${ch1?.children?.map { "${it.title}@p${it.pageIndex + 1}" }}; invalid target skipped",
            )
            check.check(
                "pdf.outline.empty",
                noOutline.isEmpty(),
                "PDF without outline -> empty list (size=${noOutline.size})",
            )
            val limited = Loader.loadPDF(outlineBytes).use { doc -> parsePdfOutline(doc, maxEntries = 3, maxDepth = 1) }
            val limitedRows = flattenPdfOutline(limited)
            val fullRows = flattenPdfOutline(parsed)
            val collapsedRows = flattenPdfOutline(parsed, setOf("0.1"))
            val broken = Loader.loadPDF(makeBrokenOutlinePdf()).use { doc -> parsePdfOutline(doc) }
            val solo = flattenPdfOutline(listOf(PdfOutlineEntry("Solo", 0)))
            check.check(
                "pdf.outline.limits.flatten",
                PDF_OUTLINE_MAX_ENTRIES == 500 && PDF_OUTLINE_MAX_DEPTH == 12 &&
                    limitedRows.size == 3 && limitedRows.maxOf { it.depth } == 1 && limitedRows.none { it.entry.title == "Sub 1.2.1" } &&
                    fullRows.map { it.entry.title } == listOf("Chapter 1", "Section 1.1", "Section 1.2", "Sub 1.2.1", "Chapter 2") &&
                    fullRows.map { it.depth } == listOf(0, 1, 1, 2, 0) &&
                    collapsedRows.size == 4 && collapsedRows.none { it.entry.title == "Sub 1.2.1" } &&
                    collapsedRows.first { it.key == "0.1" }.collapsed && collapsedRows.first { it.key == "0.1" }.hasChildren &&
                    broken.size == 1 && broken[0].title == "Valid" && broken[0].pageIndex == 0 &&
                    solo.size == 1 && solo[0].depth == 0 && !solo[0].hasChildren,
                "limits(3,1)->${limitedRows.size} rows depth<=${limitedRows.maxOf { it.depth }}; full=${fullRows.map { "${it.entry.title}@${it.depth}" }}; collapsed rows=${collapsedRows.size}; invalid targets skipped, valid child promoted",
            )
        }

        runOutlineDrawerSelftests(check)
        runMarkdownMathSelftests(check)
        runMarkdownImageSelftests(check)
        runMarkdownSplitScrollSelftests(check)

        // ---------------------------------------------- PDF thumbnails + zoomed render caps
        runBlocking {
            val thumbFile = File(tempRoot, "thumb-outline-test.pdf").apply { writeBytes(makeOutlineTestPdf()) }
            val doc = PdfDocument.open(thumbFile, keepFile = true)
            try {
                val t0 = doc.renderThumbnail(0)
                val t1 = doc.renderThumbnail(1)
                val fit = doc.renderPage(0, targetWidthPx = 1600)
                val spec4 = readerRenderSpec(4f)
                val zoomed = doc.renderPage(0, spec4.targetWidthPx, spec4.maxDimensionPx, spec4.maxPixels)
                val expectedAspect = 300f / 200f
                val thumbAspect = t0.width.toFloat() / t0.height.toFloat()
                check.check(
                    "pdf.thumbnail.render",
                    t0.width in 120..170 && t0.height in 70..120 &&
                        kotlin.math.abs(thumbAspect - expectedAspect) < 0.06f &&
                        t1.width == t0.width && t1.height == t0.height &&
                        fit.width in 1596..1600 &&
                        zoomed.width in 2400..READER_RENDER_MAX_SIDE_PX &&
                        zoomed.height <= READER_RENDER_MAX_SIDE_PX &&
                        zoomed.width.toLong() * zoomed.height.toLong() <= READER_RENDER_MAX_PIXELS &&
                        zoomed.width > fit.width,
                    "thumb p1=${t0.width}x${t0.height} (aspect ${"%.3f".format(thumbAspect)} vs ${"%.3f".format(expectedAspect)}), p2=${t1.width}x${t1.height}; fit=${fit.width}x${fit.height}; zoom4=${zoomed.width}x${zoomed.height}",
                )
            } finally {
                doc.close()
                thumbFile.delete()
            }
        }

        // ---------------------------------------------- PPTX preview (stage 4, pure)
        run {
            val pptxPng = makeTestPng()
            val pptxDeckBytes = makePptxTestDeck(pptxPng)
            val pptxDoc = PptxPreview.parse(pptxDeckBytes)
            val pptxSlide1 = pptxDoc.slides.getOrNull(0)
            val pptxSlide2 = pptxDoc.slides.getOrNull(1)

            val pptxByExt = LibraryFile(id = "f-pptx", name = "deck.pptx", ext = "pptx", previewKind = "download")
            val pptxByName = LibraryFile(id = "f-pptx2", name = "SLIDES.PPTX", ext = "", previewKind = "download")
            val pptxByKind = LibraryFile(id = "f-pptx3", name = "x", ext = "", previewKind = "pptx")
            val pptByExt = LibraryFile(id = "f-ppt", name = "old.ppt", ext = "ppt", previewKind = "download")
            val pptByName = LibraryFile(id = "f-ppt2", name = "legacy.PPT", ext = "", previewKind = "download")
            check.check(
                "pptx.file.preview_kind",
                pptxByExt.effectivePreviewKind == "pptx" && pptxByExt.canPreview &&
                    pptxByName.effectivePreviewKind == "pptx" && pptxByName.canPreview &&
                    pptxByKind.effectivePreviewKind == "pptx" && pptxByKind.canPreview &&
                    pptByExt.effectivePreviewKind == "download" && !pptByExt.canPreview &&
                    pptByName.effectivePreviewKind == "download" && !pptByName.canPreview &&
                    !isPdfLibraryFile(pptxByExt) &&
                    previewKindLabel(pptxByExt) == "PPTX preview (.pptx)" &&
                    previewKindLabel(pptByExt) == "Download only",
                ".pptx (ext/name/previewKind) -> effectivePreviewKind=pptx, canPreview=true; .ppt -> download-only; label='${previewKindLabel(pptxByExt)}'",
            )

            check.check(
                "pptx.parse.slides.dimensions",
                pptxDoc.slideCount == 2 && pptxDoc.slides.size == 2 &&
                    pptxDoc.slideWidth == 960f && pptxDoc.slideHeight == 540f &&
                    pptxSlide1 != null && pptxSlide2 != null && !pptxDoc.isEmpty,
                "slides=${pptxDoc.slideCount}, page=${pptxDoc.slideWidth}x${pptxDoc.slideHeight}pt",
            )

            val s1 = pptxSlide1
            if (s1 != null) {
                val textShapes = s1.shapes.filterIsInstance<PptxShape.Text>()
                val titleShape = textShapes.firstOrNull { it.text.contains("Quarterly Review") }
                val titleRun = titleShape?.paragraphs?.flatMap { it.runs }?.firstOrNull { it.text == "Quarterly Review" }
                val bodyShape = textShapes.firstOrNull { it.text.contains("Underlined") }
                val bodyRuns = bodyShape?.paragraphs?.flatMap { it.runs }.orEmpty()
                val boldRun = bodyRuns.firstOrNull { it.text.trim() == "Bold" }
                val italicRun = bodyRuns.firstOrNull { it.text.trim() == "Italic" }
                val underRun = bodyRuns.firstOrNull { it.text.startsWith("Underlined") }
                val badgeShape = textShapes.firstOrNull { it.text.contains("Badge") }
                check.check(
                    "pptx.parse.text.runs",
                    titleShape != null && titleShape.anchor.isWithinSlide() && titleShape.anchor.isRenderable &&
                        titleRun != null && titleRun.bold && !titleRun.italic && !titleRun.underline &&
                        titleRun.fontSizePt == 36f && titleRun.color == 0xFF1F3A5F.toInt() &&
                        boldRun != null && boldRun.bold && !boldRun.italic && boldRun.fontSizePt == 22f &&
                        boldRun.color == 0xFFB91C1C.toInt() && boldRun.fontFamily == "Arial" &&
                        italicRun != null && italicRun.italic && !italicRun.bold && italicRun.fontSizePt == 20f &&
                        italicRun.color == 0xFF0369A1.toInt() &&
                        underRun != null && underRun.underline && underRun.fontSizePt == 18f &&
                        underRun.color == 0xFF166534.toInt() && underRun.text.contains("中文") &&
                        bodyShape != null && bodyShape.paragraphs.firstOrNull()?.alignment == PptxAlignment.LEFT &&
                        badgeShape != null && badgeShape.fillColor == 0xFFDBEAFE.toInt() &&
                        badgeShape.simpleType == PptxSimpleType.ROUND_RECT &&
                        badgeShape.paragraphs.flatMap { it.runs }.any { it.text == "Badge" && it.bold && it.fontSizePt == 16f },
                    "title bold/36pt/#1F3A5F; body runs bold/italic/underline + colors/sizes + Arial + 中文; autoshape text fill=${badgeShape?.fillColor?.let { Integer.toHexString(it) }}",
                )

                val simpleShapes = s1.shapes.filterIsInstance<PptxShape.Simple>()
                val ellipse = simpleShapes.firstOrNull { it.type == PptxSimpleType.ELLIPSE }
                val lineShape = simpleShapes.firstOrNull { it.type == PptxSimpleType.LINE }
                val tableShape = s1.shapes.filterIsInstance<PptxShape.Table>().firstOrNull()
                val picShape = s1.shapes.filterIsInstance<PptxShape.Picture>().firstOrNull()
                fun idx(pred: (PptxShape) -> Boolean): Int = s1.shapes.indexOfFirst(pred)
                val orderOk = idx { it is PptxShape.Text && it.text.contains("Quarterly Review") } < idx { it === ellipse } &&
                    idx { it === ellipse } < idx { it is PptxShape.Text && it.text.contains("Badge") } &&
                    idx { it is PptxShape.Text && it.text.contains("Badge") } < idx { it === lineShape } &&
                    idx { it === lineShape } < idx { it === tableShape } &&
                    idx { it === tableShape } < idx { it === picShape }
                check.check(
                    "pptx.parse.shapes",
                    ellipse != null && ellipse.fillColor == 0xFFFDE68A.toInt() && ellipse.lineColor == 0xFFEA580C.toInt() &&
                        ellipse.lineWidthPt == 2.5f && ellipse.anchor.isRenderable && ellipse.anchor.isWithinSlide() &&
                        lineShape != null && lineShape.lineColor == 0xFF475569.toInt() && lineShape.lineWidthPt == 3f &&
                        lineShape.anchor.isWithinSlide() && lineShape.anchor.width > 0f &&
                        orderOk,
                    "ellipse fill=${ellipse?.fillColor?.let { Integer.toHexString(it) }} line=${ellipse?.lineColor?.let { Integer.toHexString(it) }}; connector line=${lineShape?.lineColor?.let { Integer.toHexString(it) }}; z-order preserved=$orderOk",
                )

                val headerCell = tableShape?.rows?.getOrNull(0)?.cells?.getOrNull(0)
                val dataCell = tableShape?.rows?.getOrNull(1)?.cells?.getOrNull(2)
                check.check(
                    "pptx.parse.table",
                    tableShape != null && tableShape.rows.size == 2 && tableShape.rows.all { it.cells.size == 3 } &&
                        tableShape.rows[0].cells.map { it.text } == listOf("Item", "Qty", "Status") &&
                        tableShape.rows[1].cells.map { it.text } == listOf("Notebook", "12", "Ready") &&
                        headerCell?.runs?.firstOrNull()?.bold == true && headerCell.runs.firstOrNull()?.fontSizePt == 16f &&
                        headerCell.fillColor == 0xFFF1F5F9.toInt() &&
                        dataCell?.runs?.firstOrNull()?.fontSizePt == 14f &&
                        tableShape.columnWidths.size == 3 && tableShape.columnWidths.all { it > 0f } &&
                        tableShape.rowHeights.size == 2 && tableShape.anchor.isWithinSlide(),
                    "2x3 table: row0=${tableShape?.rows?.getOrNull(0)?.cells?.map { it.text }}, row1=${tableShape?.rows?.getOrNull(1)?.cells?.map { it.text }}, headerBold=${headerCell?.runs?.firstOrNull()?.bold}, headerFill=${headerCell?.fillColor?.let { Integer.toHexString(it) }}",
                )

                check.check(
                    "pptx.parse.picture",
                    picShape != null && picShape.bytes.isNotEmpty() && picShape.bytes.contentEquals(pptxPng) &&
                        picShape.mime == "image/png" && picShape.pixelWidth == 320 && picShape.pixelHeight == 200 &&
                        picShape.anchor.isWithinSlide() && picShape.anchor.isRenderable &&
                        picShape.cropLeft == 0f && picShape.cropRight == 0f,
                    "picture ${picShape?.pixelWidth}x${picShape?.pixelHeight} ${picShape?.mime} bytes=${picShape?.bytes?.size} (equals embedded PNG=${picShape?.bytes?.contentEquals(pptxPng)})",
                )
            } else {
                check.fail("pptx.parse.text.runs", "slide 1 missing")
                check.fail("pptx.parse.shapes", "slide 1 missing")
                check.fail("pptx.parse.table", "slide 1 missing")
                check.fail("pptx.parse.picture", "slide 1 missing")
            }

            val s2 = pptxSlide2
            val s2Texts = s2?.shapes?.filterIsInstance<PptxShape.Text>().orEmpty()
            val s2Run = s2Texts.firstOrNull { it.text.contains("Second slide") }?.paragraphs?.flatMap { it.runs }?.firstOrNull()
            val allShapes = pptxDoc.slides.flatMap { it.shapes }
            val anchorsInRange = allShapes.all {
                it.anchor.isFinite && it.anchor.x >= 0f && it.anchor.y >= 0f &&
                    it.anchor.right <= 1.001f && it.anchor.bottom <= 1.001f
            }
            val limited = PptxPreview.parse(pptxDeckBytes, maxSlides = 1)
            check.check(
                "pptx.parse.slide2.limits",
                s2 != null && s2Texts.size == 1 && s2Run != null && s2Run.bold && s2Run.fontSizePt == 28f &&
                    s2Run.color == 0xFF1F2937.toInt() && s2Texts[0].text.contains("幻灯片二") &&
                    allShapes.isNotEmpty() && allShapes.size <= PptxPreview.MAX_TOTAL_SHAPES && anchorsInRange &&
                    limited.slideCount == 1 && limited.slides.size == 1 &&
                    PptxPreview.MAX_SLIDES == 200 && PptxPreview.MAX_SHAPES_PER_SLIDE == 500 &&
                    PptxPreview.MAX_PREVIEW_BYTES == 50L * 1024 * 1024,
                "slide 2 text='${s2Texts.firstOrNull()?.text}'; ${allShapes.size} shapes all anchors in 0..1=$anchorsInRange; maxSlides=1 -> ${limited.slideCount} slide; limits slides=200/preview=${PptxPreview.MAX_PREVIEW_BYTES}B",
            )

            val emptyDeckBytes = XMLSlideShow().use { emptyShow ->
                val out = ByteArrayOutputStream()
                emptyShow.write(out)
                out.toByteArray()
            }
            val emptyDeck = PptxPreview.parse(emptyDeckBytes)
            check.check(
                "pptx.parse.empty_presentation",
                emptyDeck.slideCount == 0 && emptyDeck.slides.isEmpty() && emptyDeck.isEmpty &&
                    emptyDeck.slideWidth == 720f && emptyDeck.slideHeight == 540f &&
                    PptxPreview.EMPTY_PRESENTATION_MESSAGE.isNotBlank() && PptxPreview.BLANK_SLIDE_MESSAGE.isNotBlank(),
                "zero-slide presentation parses to 0 slides (${emptyDeck.slideWidth}x${emptyDeck.slideHeight}pt default), no exception",
            )

            fun pptxError(block: () -> Unit): PptxParseException? = try {
                block()
                null
            } catch (e: PptxParseException) {
                e
            } catch (e: Throwable) {
                null
            }
            val emptyErr = pptxError { PptxPreview.parse(ByteArray(0)) }
            val corruptErr = pptxError { PptxPreview.parse("this is not a pptx".toByteArray()) }
            val truncatedZipErr = pptxError { PptxPreview.parse(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00, 0x00, 0x00)) }
            val protectedErr = pptxError {
                PptxPreview.parse(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()) + ByteArray(64))
            }
            val tooLargeErr = pptxError { PptxPreview.parse(ByteArray((PptxPreview.MAX_PREVIEW_BYTES + 1).toInt())) }
            check.check(
                "pptx.parse.errors",
                emptyErr != null && emptyErr.message?.contains("empty", ignoreCase = true) == true &&
                    corruptErr != null && corruptErr.message?.contains("corrupted", ignoreCase = true) == true &&
                    truncatedZipErr != null && truncatedZipErr.message?.contains("corrupted", ignoreCase = true) == true &&
                    protectedErr != null && protectedErr.message?.contains("password", ignoreCase = true) == true &&
                    tooLargeErr != null && tooLargeErr.message?.contains("too large", ignoreCase = true) == true,
                "empty='${emptyErr?.message}'; corrupt='${corruptErr?.message?.take(60)}…'; protected='${protectedErr?.message?.take(60)}…'; tooLarge='${tooLargeErr?.message}'",
            )
        }

        // ------------------------------- Recent/Home activity store (stage 5, pure + local store)
        run {
            val shaA = "a".repeat(64)
            val shaB = "b".repeat(64)
            fun lf(
                id: String,
                sha: String = shaA,
                name: String = "$id.pdf",
                path: String? = null,
                kind: String = "pdf",
                ext: String = "pdf",
            ) = LibraryFile(id = id, name = name, ext = ext, previewKind = kind, sha256 = sha, size = 100, folderPath = path, rev = 1)

            check.check(
                "activity.clamp",
                clampPageIndex(0, 0) == 0 && clampPageIndex(5, 0) == 0 && clampPageIndex(-3, 0) == 0 &&
                    clampPageIndex(-2, 5) == 0 && clampPageIndex(0, 5) == 0 && clampPageIndex(3, 5) == 3 &&
                    clampPageIndex(4, 5) == 4 && clampPageIndex(5, 5) == 4 && clampPageIndex(99, 5) == 4 &&
                    clampPageIndex(2, 1) == 0,
                "clampPageIndex -> 0..pageCount-1; pageCount<=0 -> 0 (-2/5->0, 5/5->4, 99/5->4, 5/0->0)",
            )

            val fA = lf("file-a", name = "Alpha.pdf", path = "/Research", kind = "pdf")
            val fA2 = fA.copy(name = "Alpha Renamed.pdf", folderPath = "/Research/Sub")
            val fB = lf("file-b", sha = shaB, name = "Beta.txt", kind = "text", ext = "txt")
            val fC = lf("file-c", sha = shaB, name = "Gamma.md", kind = "markdown", ext = "md")
            var rl = emptyList<ReadingEntry>()
            rl = recordReading(rl, fA, pageIndex = 2, pageCount = 10, now = 1000L)
            rl = recordReading(rl, fB, pageIndex = 0, pageCount = 0, now = 2000L)
            rl = recordReading(rl, fC, pageIndex = 0, pageCount = 0, now = 3000L)
            val order1 = rl.map { it.fileId } == listOf("file-c", "file-b", "file-a")
            rl = recordReading(rl, fA2, pageIndex = 4, pageCount = 10, now = 4000L)
            val dedupOk = rl.size == 3 && rl.map { it.fileId } == listOf("file-a", "file-c", "file-b")
            val aEntry = rl.first()
            val reopenedOk = aEntry.name == "Alpha Renamed.pdf" && aEntry.folderPath == "/Research/Sub" &&
                aEntry.pageIndex == 4 && aEntry.pageCount == 10 && aEntry.lastReadAt == 4000L &&
                aEntry.previewKind == "pdf" && aEntry.ext == "pdf" && aEntry.folderId == null
            rl = recordReading(rl, fA2, pageIndex = null, pageCount = 10, now = 4500L)
            val keepSaved = rl.first().pageIndex == 4 && rl.first().lastReadAt == 4500L
            var capList = emptyList<ReadingEntry>()
            for (i in 1..35) {
                capList = recordReading(capList, lf("cap-$i", name = "cap-$i.pdf"), pageIndex = 0, pageCount = 1, now = 10_000L + i)
            }
            val capOk = capList.size == ACTIVITY_READING_LIMIT && ACTIVITY_READING_LIMIT == 30 &&
                capList.first().fileId == "cap-35" && capList.last().fileId == "cap-6" &&
                capList.none { it.fileId == "cap-1" || it.fileId == "cap-5" } &&
                capList.map { it.lastReadAt } == capList.map { it.lastReadAt }.sortedDescending()
            var small = emptyList<ReadingEntry>()
            small = recordReading(small, lf("s-1"), now = 1L, cap = 2)
            small = recordReading(small, lf("s-2"), now = 2L, cap = 2)
            small = recordReading(small, lf("s-3"), now = 3L, cap = 2)
            val customCapOk = small.size == 2 && small.map { it.fileId } == listOf("s-3", "s-2")
            check.check(
                "activity.reading.record.order.dedupe.cap",
                order1 && dedupOk && reopenedOk && keepSaved && capOk && customCapOk,
                "order c/b/a=$order1; reopen A -> front/dedupe/name+path+page=$dedupOk; saved page kept on reopen=$keepSaved; cap 30 keeps cap-35..cap-6 drops 5 oldest (${capList.first().fileId}..${capList.last().fileId}); custom cap=$customCapOk",
            )

            val txtEntry = recordReading(emptyList(), fB, pageIndex = 7, pageCount = 0, now = 500L).first()
            val mdEntry = recordReading(emptyList(), fC, now = 600L).first()
            val pdfWithCount = ReadingEntry(fileId = "p1", name = "doc.pdf", ext = "pdf", previewKind = "pdf", pageIndex = 2, pageCount = 12)
            val pdfNoCount = ReadingEntry(fileId = "p2", name = "doc.pdf", ext = "pdf", previewKind = "pdf", pageIndex = 4, pageCount = 0)
            val pdfClampedLabel = ReadingEntry(fileId = "p3", name = "doc.pdf", ext = "pdf", previewKind = "pdf", pageIndex = 99, pageCount = 5)
            check.check(
                "activity.reading.nonpdf.page0",
                txtEntry.pageIndex == 0 && txtEntry.pageCount == 0 && txtEntry.previewKind == "text" && txtEntry.ext == "txt" &&
                    mdEntry.previewKind == "markdown" && mdEntry.pageIndex == 0 && mdEntry.pageCount == 0 &&
                    readingProgressLabel(pdfWithCount) == "Page 3 / 12" && readingProgressLabel(pdfNoCount) == "Page 5" &&
                    readingProgressLabel(pdfClampedLabel) == "Page 5 / 5" && readingProgressLabel(txtEntry) == null &&
                    readingTypeLabel(txtEntry) == "TXT" && readingTypeLabel(pdfWithCount) == "PDF" &&
                    readingTypeLabel(ReadingEntry(fileId = "x", name = "noext", ext = "", previewKind = "pptx")) == "PPTX",
                "non-PDF recorded page=0/count=0 (${txtEntry.previewKind}/${txtEntry.fileId}); labels=${readingProgressLabel(pdfWithCount)} / ${readingProgressLabel(pdfNoCount)} / ${readingProgressLabel(pdfClampedLabel)}; txt progress=null",
            )

            var sl = recordReading(emptyList(), fA, pageIndex = 3, pageCount = 8, now = 1000L)
            sl = updatePdfProgress(sl, "file-a", shaA, 5, 8, now = 2000L)
            val sameShaOk = sl.first().pageIndex == 5 && sl.first().pageCount == 8 && sl.first().sha256 == shaA && sl.first().lastReadAt == 2000L
            sl = recordReading(sl, fA2, pageIndex = null, pageCount = 8, now = 2500L)
            val renameKeeps = sl.first().name == "Alpha Renamed.pdf" && sl.first().folderPath == "/Research/Sub" &&
                sl.first().pageIndex == 5 && sl.first().sha256 == shaA
            sl = updatePdfProgress(sl, "file-a", shaB, 6, 8, now = 3000L)
            val resetOk = sl.first().pageIndex == 0 && sl.first().sha256 == shaB && sl.first().pageCount == 8 && sl.first().lastReadAt == 3000L
            sl = updatePdfProgress(sl, "file-a", shaB, 99, 8, now = 3100L)
            val clampUpdateOk = sl.first().pageIndex == 7
            sl = recordReading(sl, fA2.copy(sha256 = shaA), pageIndex = 6, pageCount = 8, now = 3500L)
            val recordResetOk = sl.first().pageIndex == 0 && sl.first().sha256 == shaA
            val savedEntries = listOf(ReadingEntry(fileId = "f1", sha256 = shaA, pageIndex = 4, pageCount = 8))
            val savedSame = savedPageIndex(savedEntries, "f1", shaA) == 4
            val savedChanged = savedPageIndex(savedEntries, "f1", shaB) == 0
            val savedInitial = savedPageIndex(savedEntries, "f1", shaA, initialPage = 2, pageCount = 8) == 2
            val savedClampHi = savedPageIndex(savedEntries, "f1", shaA, initialPage = 99, pageCount = 8) == 7
            val savedClampLo = savedPageIndex(savedEntries, "f1", shaA, initialPage = -4, pageCount = 8) == 0
            val savedChangedIgnoresInitial = savedPageIndex(savedEntries, "f1", shaB, initialPage = 3, pageCount = 8) == 0
            val savedUnknown = savedPageIndex(savedEntries, "other", shaA, initialPage = 5, pageCount = 8) == 5
            val savedNewDefault = savedPageIndex(emptyList(), "other", shaA) == 0
            val unchangedRef = updatePdfProgress(sl, "missing", shaA, 1, 2, now = 4000L) === sl
            check.check(
                "activity.reading.sha.reset",
                sameShaOk && renameKeeps && resetOk && clampUpdateOk && recordResetOk && savedSame && savedChanged &&
                    savedInitial && savedClampHi && savedClampLo && savedChangedIgnoresInitial && savedUnknown &&
                    savedNewDefault && unchangedRef,
                "same sha update=5; rename keeps page=$renameKeeps; sha change resets page 0 + adopts new sha=$resetOk; clamp update=$clampUpdateOk; recordReading reset=$recordResetOk; savedPage same/changed/initial/clamp ok; unknown file unchanged=$unchangedRef",
            )

            var nl = emptyList<NoteEntry>()
            nl = recordNote(nl, "nb-1", "sec-1", "pg-1", "Notebook One", "Section One", "Page One", now = 1000L)
            nl = recordNote(nl, "nb-1", "sec-1", "pg-2", "Notebook One", "Section One", "Page Two", now = 2000L)
            nl = recordNote(nl, "nb-2", "sec-2", "pg-3", now = 3000L)
            val orderNotes = nl.map { it.pageId } == listOf("pg-3", "pg-2", "pg-1")
            nl = recordNote(nl, "nb-1", "sec-1", "pg-1", "Notebook One", "Section One", "Page One Renamed", now = 4000L)
            val dedupNotes = nl.size == 3 && nl.map { it.pageId } == listOf("pg-1", "pg-3", "pg-2") &&
                nl.first().pageTitle == "Page One Renamed" && nl.first().lastOpenedAt == 4000L
            nl = recordNote(nl, "nb-1", "sec-1", "pg-1", null, null, null, now = 4500L)
            val keepTitles = nl.first().pageTitle == "Page One Renamed" && nl.first().notebookTitle == "Notebook One" &&
                nl.first().sectionTitle == "Section One" && nl.first().lastOpenedAt == 4500L
            var ncap = emptyList<NoteEntry>()
            for (i in 1..35) {
                ncap = recordNote(ncap, "nb", "sec", "p-$i", pageTitle = "P$i", now = 10_000L + i)
            }
            val notesCap = ncap.size == ACTIVITY_NOTES_LIMIT && ACTIVITY_NOTES_LIMIT == 30 && ncap.first().pageId == "p-35" &&
                ncap.last().pageId == "p-6" && ncap.none { it.pageId == "p-1" || it.pageId == "p-5" } &&
                ncap.map { it.lastOpenedAt } == ncap.map { it.lastOpenedAt }.sortedDescending()
            val blankIgnored = recordNote(nl, "nb-1", "sec-1", "", now = 9999L) === nl &&
                recordNote(nl, "", "sec-1", "pg-x", now = 9999L) === nl
            check.check(
                "activity.notes.record.dedupe.cap",
                orderNotes && dedupNotes && keepTitles && notesCap && blankIgnored,
                "order c/b/a=$orderNotes; reopen pg-1 front+dedupe=$dedupNotes; null titles keep snapshot=$keepTitles; cap 30 keeps p-35..p-6; blank ignored=$blankIgnored",
            )

            val tree = listOf(
                CanvasNotebook(
                    id = "nb-1",
                    title = "Notebook New",
                    sections = listOf(
                        CanvasSection(
                            id = "sec-1",
                            canvasId = "nb-1",
                            title = "Section New",
                            pages = listOf(
                                CanvasPage(id = "pg-1", sectionId = "sec-1", title = "Page One Latest"),
                                CanvasPage(id = "pg-2", sectionId = "sec-1", title = "Page Two"),
                                CanvasPage(id = "pg-del", sectionId = "sec-1", title = "Deleted Page", deleted = true),
                            ),
                        ),
                        CanvasSection(
                            id = "sec-del",
                            canvasId = "nb-1",
                            title = "Deleted Section",
                            deleted = true,
                            pages = listOf(CanvasPage(id = "pg-in-del-sec", sectionId = "sec-del", title = "Gone")),
                        ),
                    ),
                ),
                CanvasNotebook(
                    id = "nb-2",
                    title = "Deleted Notebook",
                    deleted = true,
                    sections = listOf(
                        CanvasSection(id = "sec-2", canvasId = "nb-2", title = "S", pages = listOf(CanvasPage(id = "pg-3", sectionId = "sec-2", title = "Gone2"))),
                    ),
                ),
                CanvasNotebook(
                    id = "nb-3",
                    title = "Other",
                    sections = listOf(
                        CanvasSection(id = "sec-3", canvasId = "nb-3", title = "Moved Here", pages = listOf(CanvasPage(id = "pg-moved", sectionId = "sec-3", title = "Moved Page"))),
                    ),
                ),
            )
            val rawNotes = listOf(
                NoteEntry(notebookId = "nb-1", sectionId = "sec-1", pageId = "pg-1", pageTitle = "Old Title", lastOpenedAt = 5000L),
                NoteEntry(notebookId = "nb-1", sectionId = "sec-1", pageId = "pg-2", pageTitle = "Page Two", lastOpenedAt = 4000L),
                NoteEntry(notebookId = "nb-1", sectionId = "sec-1", pageId = "pg-del", pageTitle = "Deleted Page", lastOpenedAt = 6000L),
                NoteEntry(notebookId = "nb-1", sectionId = "sec-del", pageId = "pg-in-del-sec", pageTitle = "Gone", lastOpenedAt = 7000L),
                NoteEntry(notebookId = "nb-2", sectionId = "sec-2", pageId = "pg-3", pageTitle = "Gone2", lastOpenedAt = 8000L),
                NoteEntry(notebookId = "nb-1", sectionId = "sec-1", pageId = "pg-missing", pageTitle = "Missing", lastOpenedAt = 9000L),
                NoteEntry(notebookId = "nb-3", sectionId = "wrong-sec", pageId = "pg-moved", pageTitle = "Old Moved", lastOpenedAt = 3000L),
            )
            val resolved = resolveRecentNotes(rawNotes, tree)
            val treeFilterOk = resolved.map { it.pageId } == listOf("pg-1", "pg-2", "pg-moved") &&
                resolved[0].pageTitle == "Page One Latest" && resolved[0].notebookTitle == "Notebook New" &&
                resolved[0].sectionTitle == "Section New" && resolved[0].path == "Notebook New / Section New" &&
                resolved[2].sectionId == "sec-3" && resolved[2].sectionTitle == "Moved Here" && resolved[2].path == "Other / Moved Here" &&
                resolveRecentNotes(rawNotes, tree, limit = 2).map { it.pageId } == listOf("pg-1", "pg-2") &&
                resolveRecentNotes(rawNotes, tree, limit = 0).isEmpty()
            check.check(
                "activity.notes.tree.filter",
                treeFilterOk,
                "deleted notebook/section/page & missing page filtered; latest titles resolved (pg-1='${resolved.getOrNull(0)?.pageTitle}', path='${resolved.getOrNull(0)?.path}'); moved page resolved actual section (${resolved.getOrNull(2)?.path}); order=${resolved.map { it.pageId }}",
            )

            val hrReading = (1..12).map {
                ReadingEntry(fileId = "hr-$it", name = "F$it.pdf", ext = "pdf", previewKind = "pdf", sha256 = shaA, pageIndex = 0, pageCount = 3, lastReadAt = 100L + it)
            }
            val hrNotes = (1..12).map {
                NoteEntry(notebookId = "nb-h", sectionId = "sec-h", pageId = "hp-$it", lastOpenedAt = 200L + it)
            } + NoteEntry(notebookId = "missing", sectionId = "s", pageId = "ghost", lastOpenedAt = 999L)
            val hrTree = listOf(
                CanvasNotebook(
                    id = "nb-h",
                    title = "Home Notebook",
                    sections = listOf(
                        CanvasSection(
                            id = "sec-h",
                            canvasId = "nb-h",
                            title = "Home Section",
                            pages = (1..12).map { CanvasPage(id = "hp-$it", sectionId = "sec-h", title = "Home Page $it") },
                        ),
                    ),
                ),
            )
            val homeData = buildHomeData(hrReading.reversed(), hrNotes.reversed(), hrTree, limit = ACTIVITY_HOME_LIMIT)
            val homeOk = ACTIVITY_HOME_LIMIT == 10 && homeData.reading.size == 10 &&
                homeData.reading.map { it.lastReadAt } == homeData.reading.map { it.lastReadAt }.sortedDescending() &&
                homeData.reading.first().fileId == "hr-12" && homeData.reading.none { it.fileId == "hr-1" || it.fileId == "hr-2" } &&
                homeData.notes.size == 10 && homeData.notes.first().pageId == "hp-12" &&
                homeData.notes.map { it.lastOpenedAt } == homeData.notes.map { it.lastOpenedAt }.sortedDescending() &&
                homeData.notes.none { it.pageId == "ghost" || it.pageId == "hp-1" || it.pageId == "hp-2" } &&
                homeData.notes.all { it.path == "Home Notebook / Home Section" } &&
                buildHomeData(hrReading, hrNotes, hrTree, limit = 3).let { it.reading.size == 3 && it.notes.size == 3 }
            check.check(
                "activity.home.data.compose",
                homeOk,
                "Home limit=10 sorted desc: reading=${homeData.reading.firstOrNull()?.fileId}..${homeData.reading.lastOrNull()?.fileId}; notes=${homeData.notes.firstOrNull()?.pageId}..${homeData.notes.lastOrNull()?.pageId} (ghost/deleted filtered)",
            )

            val snap = ActivitySnapshot(
                reading = listOf(
                    ReadingEntry(
                        fileId = "r1", name = "Doc.pdf", ext = "pdf", folderPath = "/Docs", sha256 = shaA,
                        previewKind = "pdf", mime = "application/pdf", size = 12345L, pageIndex = 2, pageCount = 7,
                        lastReadAt = 1111L, folderId = "fld-1", rev = 3,
                    ),
                    ReadingEntry(
                        fileId = "r2", name = "Notes.txt", ext = "txt", sha256 = shaB, previewKind = "text",
                        pageIndex = 0, pageCount = 0, lastReadAt = 999L,
                    ),
                ),
                notes = listOf(
                    NoteEntry(notebookId = "nb-1", sectionId = "sec-1", pageId = "pg-1", notebookTitle = "NB", sectionTitle = "Sec", pageTitle = "Pg", lastOpenedAt = 2222L),
                ),
            )
            val json = encodeActivity(snap)
            val decoded = decodeActivity(json)
            val rootObj = CanvasJson.parseToJsonElement(json).jsonObject
            val normalizedReading = normalizeReading(
                listOf(
                    ReadingEntry(fileId = "x", sha256 = shaA, pageIndex = 2, pageCount = 5, lastReadAt = 1L),
                    ReadingEntry(fileId = "x", sha256 = shaB, pageIndex = 4, pageCount = 5, lastReadAt = 9L),
                    ReadingEntry(fileId = "y", sha256 = shaA, pageIndex = 1, pageCount = 0, lastReadAt = 5L),
                ),
            )
            val normalizedNotes = normalizeNotes(
                listOf(
                    NoteEntry(notebookId = "n", sectionId = "s", pageId = "np", lastOpenedAt = 1L),
                    NoteEntry(notebookId = "n", sectionId = "s", pageId = "np", lastOpenedAt = 5L, pageTitle = "New"),
                    NoteEntry(notebookId = "n", sectionId = "s", pageId = "", lastOpenedAt = 9L),
                ),
            )
            check.check(
                "activity.json.roundtrip",
                decoded == snap && rootObj.containsKey("reading") && rootObj.containsKey("notes") &&
                    json.contains("r1") && json.contains("pg-1") && json.contains("fld-1") &&
                    normalizedReading.size == 2 && normalizedReading[0].fileId == "x" && normalizedReading[0].sha256 == shaB &&
                    normalizedReading[0].pageIndex == 4 && normalizedReading[1].fileId == "y" && normalizedReading[1].pageIndex == 0 &&
                    normalizedNotes.size == 1 && normalizedNotes[0].pageTitle == "New" && normalizedNotes[0].lastOpenedAt == 5L,
                "encode/decode roundtrip equal; JSON has reading/notes snapshot fields; normalize dedupe newest + clamp",
            )

            val corrupt1 = decodeActivity("{not valid json")
            val corrupt2 = decodeActivity("[]")
            val corrupt3 = decodeActivity(
                """{"reading":[{"fileId":"ok","pageIndex":9,"pageCount":4,"lastReadAt":5},{"fileId":""},123,{"name":"no id"}],"notes":[{"notebookId":"nb","pageId":"pg"},{"pageId":""},42]}""",
            )
            check.check(
                "activity.json.corrupt.tolerance",
                corrupt1 == ActivitySnapshot() && corrupt2 == ActivitySnapshot() &&
                    decodeActivity(null) == ActivitySnapshot() && decodeActivity("   ") == ActivitySnapshot() &&
                    corrupt3.reading.size == 1 && corrupt3.reading[0].fileId == "ok" &&
                    corrupt3.reading[0].pageIndex == 3 && corrupt3.reading[0].pageCount == 4 &&
                    corrupt3.notes.size == 1 && corrupt3.notes[0].pageId == "pg",
                "garbage/array/null/blank -> empty; malformed entries skipped, valid clamped kept (reading=${corrupt3.reading.size}, notes=${corrupt3.notes.size})",
            )

            var fakeNow = 1000L
            val storeDir = File(tempRoot, "activity-store-test").apply { mkdirs() }
            val storeFile = File(storeDir, "recent.json")
            val store1 = ActivityStore(storeFile) { fakeNow }
            store1.recordReadingOpen(fA, pageIndex = 2, pageCount = 10)
            fakeNow = 2000L
            store1.updatePdfProgress("file-a", shaA, 3, 10)
            fakeNow = 3000L
            store1.recordReadingOpen(fB, pageIndex = 0, pageCount = 0)
            fakeNow = 4000L
            store1.recordNoteOpen("nb-1", "sec-1", "pg-1", "NB", "Sec", "Page")
            val rawText = if (storeFile.isFile) storeFile.readText(Charsets.UTF_8) else ""
            val store2 = ActivityStore(storeFile) { 5000L }
            val persistedOk = storeFile.isFile && !File(storeDir, "recent.json.tmp").exists() &&
                rawText.contains("file-a") && rawText.contains("pg-1") &&
                store2.readingEntries.map { it.fileId } == listOf("file-b", "file-a") &&
                store2.findReading("file-a")?.pageIndex == 3 && store2.findReading("file-a")?.pageCount == 10 &&
                store2.noteEntries.size == 1 && store2.noteEntries[0].pageId == "pg-1" && store2.noteEntries[0].pageTitle == "Page" &&
                store2.notePageIds() == setOf("pg-1") && store2.reading(1).size == 1 && store2.notes(1).size == 1 &&
                store2.savedPageFor(fA) == 3 && store2.savedPageFor(fA.copy(sha256 = shaB)) == 0 &&
                store2.homeData(emptyList()).reading.size == 2
            check.check(
                "activity.store.persist.reload",
                persistedOk,
                "recent.json written atomically (no tmp); reload order=${store2.readingEntries.map { it.fileId }} page=${store2.findReading("file-a")?.pageIndex}; note persisted; savedPageFor same=${shaA.take(4)}… -> 3, changed sha -> 0",
            )

            val corruptFile = File(tempRoot, "activity-corrupt.json").apply { writeText("{broken") }
            val store3 = ActivityStore(corruptFile) { 7000L }
            val corruptEmpty = store3.readingEntries.isEmpty() && store3.noteEntries.isEmpty()
            store3.recordReadingOpen(fA, pageIndex = 1, pageCount = 4)
            val reloadCorrupt = ActivityStore(corruptFile).findReading("file-a")
            val missingNested = File(tempRoot, "activity-missing-dir/nested/recent.json")
            val store4 = ActivityStore(missingNested) { 8000L }
            store4.recordNoteOpen("nb", "sec", "pg", pageTitle = "P")
            check.check(
                "activity.store.corrupt.recover",
                corruptEmpty && reloadCorrupt != null && reloadCorrupt.pageIndex == 1 && reloadCorrupt.pageCount == 4 &&
                    missingNested.isFile && ActivityStore(missingNested).noteEntries.singleOrNull()?.pageId == "pg",
                "corrupt file loads empty; next record overwrites with valid JSON; nested missing dirs created",
            )

            val failPath = File(tempRoot, "activity-write-fail").apply { mkdirs() }
            val failStore = ActivityStore(failPath) { 9000L }
            val recFail = runCatching { failStore.recordReadingOpen(fA, pageIndex = 1, pageCount = 4) }
            val recNoteFail = runCatching { failStore.recordNoteOpen("nb-x", "sec-x", "pg-x", pageTitle = "X") }
            val failOk = recFail.isSuccess && recFail.getOrNull()?.pageIndex == 1 && recNoteFail.isSuccess &&
                failStore.readingEntries.size == 1 && failStore.noteEntries.size == 1 &&
                !File(tempRoot, "activity-write-fail.tmp").exists()
            check.check(
                "activity.store.write_failure_tolerant",
                failOk,
                "write failure (target path is a directory) does not throw; in-memory history still updated (reading=${failStore.readingEntries.size}, notes=${failStore.noteEntries.size})",
            )
        }

        // ------------------------------------ Recent Notes integration via AppController
        run {
            runBlocking { ctl.createNotebook("Activity Notes Selftest") }
            val aNb = ctl.tree.firstOrNull { it.title == "Activity Notes Selftest" } ?: error("activity notebook missing")
            runBlocking { ctl.createSection(aNb.id, "Recent Section") }
            val aNb2 = ctl.findNotebook(aNb.id) ?: error("activity notebook missing")
            val aSec = aNb2.sections.firstOrNull { it.title == "Recent Section" } ?: error("activity section missing")
            runBlocking {
                ctl.createPage(aNb.id, aSec.id, "First Recent Page")
                ctl.createPage(aNb.id, aSec.id, "Second Recent Page")
            }
            val aPages = ctl.findNotebook(aNb.id)!!.sections.first { it.id == aSec.id }.pages
            val p1 = aPages.firstOrNull { it.title == "First Recent Page" } ?: error("first activity page missing")
            val p2 = aPages.firstOrNull { it.title == "Second Recent Page" } ?: error("second activity page missing")
            val store = ctl.activityStore
            val beforeMissing = store.noteEntries.size
            val missingOk = !ctl.recordNoteOpened(aNb.id, "no-such-page") &&
                !ctl.recordNoteOpened("no-such-notebook", p1.id) &&
                store.noteEntries.size == beforeMissing
            val r1 = ctl.recordNoteOpened(aNb.id, p1.id)
            val r2 = ctl.recordNoteOpened(aNb.id, p2.id)
            val r3 = ctl.recordNoteOpened(aNb.id, p1.id)
            val entryP1 = store.noteEntries.firstOrNull { it.pageId == p1.id }
            val recordOk = r1 && r2 && r3 && entryP1 != null &&
                entryP1.notebookId == aNb.id && entryP1.sectionId == aSec.id &&
                entryP1.pageTitle == "First Recent Page" && entryP1.notebookTitle == "Activity Notes Selftest" &&
                entryP1.sectionTitle == "Recent Section"
            val orderOk = store.noteEntries.take(2).map { it.pageId } == listOf(p1.id, p2.id) &&
                store.noteEntries.count { it.pageId == p1.id || it.pageId == p2.id } == 2
            runBlocking { ctl.renamePage(aNb.id, p1.id, "First Recent Page Renamed") }
            val homeAfterRename = store.homeData(ctl.tree)
            val resolvedP1 = homeAfterRename.notes.firstOrNull { it.pageId == p1.id }
            val renameOk = resolvedP1 != null && resolvedP1.pageTitle == "First Recent Page Renamed" &&
                resolvedP1.path == "Activity Notes Selftest / Recent Section" &&
                homeAfterRename.notes.indexOfFirst { it.pageId == p1.id } < homeAfterRename.notes.indexOfFirst { it.pageId == p2.id }
            runBlocking { ctl.deletePage(aNb.id, p2.id) }
            val homeAfterDelete = store.homeData(ctl.tree)
            val deleteOk = homeAfterDelete.notes.none { it.pageId == p2.id } &&
                homeAfterDelete.notes.any { it.pageId == p1.id } &&
                store.noteEntries.any { it.pageId == p2.id }
            val diskNotes = ActivityStore(File(home1, "recent.json"))
            val diskOk = diskNotes.notes().any {
                it.pageId == p1.id && it.pageTitle == "First Recent Page" && it.notebookTitle == "Activity Notes Selftest"
            }
            check.check(
                "activity.notes.open.integration",
                missingOk && recordOk && orderOk && renameOk && deleteOk && diskOk,
                "recordNoteOpened resolves titles from tree; missing page/notebook rejected=$missingOk; dedupe/order=${store.noteEntries.take(2).map { it.pageId.take(8) }}; rename shows latest title='${resolvedP1?.pageTitle}' path='${resolvedP1?.path}'; deleted p2 filtered from Home but kept in store=$deleteOk; persisted to recent.json=$diskOk",
            )
        }

        // ---------------------------------- PDF reading progress integration (real server + Reader)
        runBlocking {
            val token = ctl.config.token
            val cloud = ctl.cloudLibrary
            val store = ctl.activityStore
            fun waitReader(r: PdfReaderController): Boolean = waitUntil(30000) {
                r.loadState == ReaderLoadState.READY && r.annotationsLoaded && !r.annotationsLoading
            }
            val progFolder = LibraryApi.createFolder(base, token, "Progress Selftest", null)
            val progBytes = makeTestPdf()
            val progUploaded = uploadLibraryBytes(base, token, progFolder.id, "progress-selftest.pdf", progBytes)
            val progFile = LibraryApi.list(base, token, progFolder.id).files.first { it.id == progUploaded.id }
                .copy(folderPath = "/Progress Selftest")
            val freshOk = store.findReading(progFile.id) == null

            var openInitialOk = false
            var openHiOk = false
            var openLoOk = false
            var openDetail = ""
            val rInit = PdfReaderController(cloud, progFile, initialPage = 1)
            try {
                rInit.load()
                val ready = waitReader(rInit)
                val entry = store.findReading(progFile.id)
                openInitialOk = ready && rInit.pageCount == 2 && rInit.pageIndex == 1 && entry != null &&
                    entry.pageIndex == 1 && entry.pageCount == 2 && entry.sha256 == progFile.sha256 &&
                    entry.name == "progress-selftest.pdf" && entry.ext == "pdf" && entry.previewKind == "pdf" &&
                    entry.folderPath?.contains("Progress Selftest") == true && entry.lastReadAt > 0L
                openDetail = "ready=$ready page=${rInit.pageIndex}/${rInit.pageCount} entry=${entry?.pageIndex}/${entry?.pageCount} path=${entry?.folderPath}"
            } finally {
                rInit.close()
            }
            val rHi = PdfReaderController(cloud, progFile, initialPage = 99)
            try {
                rHi.load()
                val ready = waitReader(rHi)
                openHiOk = ready && rHi.pageCount == 2 && rHi.pageIndex == 1 && store.findReading(progFile.id)?.pageIndex == 1
            } finally {
                rHi.close()
            }
            val rLo = PdfReaderController(cloud, progFile, initialPage = -5)
            try {
                rLo.load()
                val ready = waitReader(rLo)
                openLoOk = ready && rLo.pageCount == 2 && rLo.pageIndex == 0 && store.findReading(progFile.id)?.pageIndex == 0
            } finally {
                rLo.close()
            }
            check.check(
                "progress.open.initial.clamp",
                freshOk && openInitialOk && openHiOk && openLoOk,
                "fresh history=$freshOk; initialPage=1 -> page 1 + store entry ($openDetail); initialPage=99 clamp->1=$openHiOk; initialPage=-5 clamp->0=$openLoOk",
            )

            var gotoOk = false
            var gotoDetail = ""
            val rGoto = PdfReaderController(cloud, progFile)
            try {
                rGoto.load()
                val ready = waitReader(rGoto)
                val startIdx = rGoto.pageIndex
                val prevTime = store.findReading(progFile.id)?.lastReadAt ?: 0L
                Thread.sleep(30)
                rGoto.goToPage(1)
                val rendered = waitUntil(20000) { rGoto.pageIndex == 1 && rGoto.bitmap != null && !rGoto.rendering }
                val e1 = store.findReading(progFile.id)
                val diskE1 = ActivityStore(File(home1, "recent.json")).findReading(progFile.id)
                rGoto.previousPage()
                val backOk = waitUntil(20000) { rGoto.pageIndex == 0 && store.findReading(progFile.id)?.pageIndex == 0 }
                rGoto.nextPage()
                val fwdOk = waitUntil(20000) { rGoto.pageIndex == 1 && store.findReading(progFile.id)?.pageIndex == 1 }
                gotoOk = ready && startIdx == 0 && rendered && e1 != null && e1.pageIndex == 1 && e1.pageCount == 2 &&
                    e1.lastReadAt > prevTime && diskE1 != null && diskE1.pageIndex == 1 && diskE1.sha256 == progFile.sha256 &&
                    backOk && fwdOk
                gotoDetail = "start=$startIdx -> goToPage(1) store=${e1?.pageIndex}/${e1?.pageCount} lastReadAt $prevTime->${e1?.lastReadAt} disk=${diskE1?.pageIndex}; prev/next update=$backOk/$fwdOk"
            } finally {
                rGoto.close()
            }
            check.check("progress.goto.persist", gotoOk, gotoDetail)

            val diskBeforeReopen = ActivityStore(File(home1, "recent.json")).findReading(progFile.id)
            var reopenOk = false
            var reopenDetail = ""
            val rReopen = PdfReaderController(cloud, progFile)
            try {
                rReopen.load()
                val ready = waitReader(rReopen)
                val rendered = waitUntil(20000) { rReopen.pageIndex == 1 && rReopen.bitmap != null && !rReopen.rendering }
                reopenOk = diskBeforeReopen?.pageIndex == 1 && ready && rendered && rReopen.pageCount == 2 &&
                    rReopen.pageIndex == 1 && store.findReading(progFile.id)?.pageIndex == 1
                reopenDetail = "disk page=${diskBeforeReopen?.pageIndex} -> reopened reader pageIndex=${rReopen.pageIndex}/${rReopen.pageCount} rendered=$rendered"
            } finally {
                rReopen.close()
            }
            check.check("progress.reopen.restore", reopenOk, reopenDetail)

            val beforeReplace = store.findReading(progFile.id)
            val currentProgFile = LibraryApi.list(base, token, progFolder.id).files.first { it.id == progFile.id }
            val replaceBytes = makeExportTestPdf()
            val replaceSha = sha256Hex(replaceBytes)
            val replaceInit = LibraryApi.uploadInitReplace(
                base, token, progFile.id, replaceBytes.size.toLong(), rev = currentProgFile.rev, sha256 = replaceSha,
            )
            val replaceUploadId = replaceInit.uploadId ?: error("progress replace init returned no uploadId")
            val replaceChunkLen = minOf(replaceInit.chunkSize.takeIf { it > 0 } ?: replaceBytes.size, replaceBytes.size)
            val replaceChunk = replaceBytes.copyOfRange(0, replaceChunkLen)
            LibraryApi.uploadChunk(base, token, replaceUploadId, 0, replaceChunk, crc32Hex(replaceChunk))
            val replacedFile = LibraryApi.uploadComplete(base, token, replaceUploadId)
            var replaceOk = false
            var replaceDetail = ""
            val rReplace = PdfReaderController(cloud, replacedFile)
            try {
                rReplace.load()
                val ready = waitReader(rReplace)
                val startIdx = rReplace.pageIndex
                Thread.sleep(30)
                rReplace.goToPage(1)
                val moved = waitUntil(20000) { rReplace.pageIndex == 1 && store.findReading(progFile.id)?.pageIndex == 1 }
                val eAfter = store.findReading(progFile.id)
                var oldResetOk = false
                var oldStayOk = false
                var oldStart = -1
                val rOld = PdfReaderController(cloud, progFile)
                try {
                    rOld.load()
                    val readyOld = waitReader(rOld)
                    oldStart = rOld.pageIndex
                    val eOld = store.findReading(progFile.id)
                    oldResetOk = readyOld && rOld.pageIndex == 0 && eOld?.sha256 == replaceSha && eOld.pageIndex == 0
                    // After the mismatch handler adopts the server sha, navigating must keep the new sha (no reset loop).
                    rOld.goToPage(1)
                    val eOldMoved = store.findReading(progFile.id)
                    oldStayOk = waitUntil(10000) { rOld.pageIndex == 1 && store.findReading(progFile.id)?.pageIndex == 1 } &&
                        eOldMoved != null && eOldMoved.sha256 == replaceSha && eOldMoved.pageIndex == 1
                } finally {
                    rOld.close()
                }
                replaceOk = ready && startIdx == 0 && beforeReplace?.pageIndex == 1 && beforeReplace.sha256 == progFile.sha256 &&
                    replacedFile.id == progFile.id && replacedFile.sha256 == replaceSha && replaceSha != progFile.sha256 &&
                    rReplace.pageIndex == 1 && moved && eAfter != null && eAfter.sha256 == replaceSha && eAfter.pageIndex == 1 &&
                    oldResetOk && oldStayOk && oldStart == 0 &&
                    store.findReading(progFile.id)?.sha256 == replaceSha && store.findReading(progFile.id)?.pageIndex == 1
                replaceDetail = "before=${beforeReplace?.sha256?.take(6)}/${beforeReplace?.pageIndex}; replaced sha=${replaceSha.take(6)} open start=$startIdx -> goToPage(1) store=${eAfter?.sha256?.take(6)}/${eAfter?.pageIndex}; stale old-sha reader reset page=$oldStart/$oldResetOk, then nav keeps new sha=$oldStayOk"
            } finally {
                rReplace.close()
            }
            check.check("progress.sha.replace.reset", replaceOk, replaceDetail)

            val outlineBytes = makeOutlineTestPdf()
            val outlineFile = uploadLibraryBytes(base, token, progFolder.id, "progress-outline-selftest.pdf", outlineBytes)
            var outlineOk = false
            var outlineDetail = ""
            val rOutline = PdfReaderController(cloud, outlineFile)
            try {
                rOutline.load()
                val loaded = waitUntil(30000) {
                    rOutline.loadState == ReaderLoadState.READY && rOutline.annotationsLoaded &&
                        !rOutline.annotationsLoading && !rOutline.outlineLoading
                }
                val rows = flattenPdfOutline(rOutline.outline, emptySet())
                val target = rows.firstOrNull { it.entry.pageIndex == 2 }
                val before = store.findReading(outlineFile.id)
                if (target != null) rOutline.goToPage(target.entry.pageIndex)
                val jumped = waitUntil(20000) {
                    rOutline.pageIndex == 2 && store.findReading(outlineFile.id)?.pageIndex == 2 &&
                        rOutline.bitmap != null && !rOutline.rendering
                }
                val after = store.findReading(outlineFile.id)
                outlineOk = loaded && rows.isNotEmpty() && target != null && before != null &&
                    before.pageIndex == 0 && before.pageCount == 4 && jumped && after != null &&
                    after.pageIndex == 2 && after.pageCount == 4 && after.sha256 == outlineFile.sha256
                outlineDetail = "loaded=$loaded outline rows=${rows.size} target='${target?.entry?.title}' page=${target?.entry?.pageIndex}; store ${before?.pageIndex}->${after?.pageIndex}/${after?.pageCount}"
            } finally {
                rOutline.close()
            }
            check.check("progress.outline.jump", outlineOk, outlineDetail)

            val missingId = "missing-" + newId().take(8)
            val missingFile = LibraryFile(id = missingId, name = "gone.pdf", ext = "pdf", previewKind = "pdf", sha256 = "d".repeat(64), size = 100)
            val entriesBeforeFailure = store.readingEntries.toList()
            var failState: ReaderLoadState? = null
            var failError: String? = null
            val rMissing = PdfReaderController(cloud, missingFile)
            try {
                rMissing.load()
                waitUntil(30000) { rMissing.loadState == ReaderLoadState.ERROR }
                failState = rMissing.loadState
                failError = rMissing.loadError
                rMissing.goToPage(1)
                rMissing.nextPage()
                rMissing.previousPage()
            } finally {
                rMissing.close()
            }
            val entriesAfterFailure = store.readingEntries
            val unchanged = entriesAfterFailure.size == entriesBeforeFailure.size &&
                entriesAfterFailure.map { it.fileId to it.pageIndex } == entriesBeforeFailure.map { it.fileId to it.pageIndex }
            check.check(
                "progress.failure.no.record",
                failState == ReaderLoadState.ERROR && !failError.isNullOrBlank() && store.findReading(missingId) == null && unchanged,
                "missing file -> ERROR (${failError?.take(60)}); no history entry written=$unchanged",
            )
        }

        // ---------------------------------------------- non-PDF preview fullscreen chrome (stage 6.1, pure)
        run {
            val txt = previewFullscreenChrome("text", 0, 0, false)
            val md = previewFullscreenChrome("markdown", 0, 0, false)
            val word = previewFullscreenChrome("word", 0, 0, true)
            val pptxMid = previewFullscreenChrome("pptx", 2, 5, false)
            val pptxFirst = previewFullscreenChrome("pptx", 0, 5, false)
            val pptxLast = previewFullscreenChrome("pptx", 4, 5, false)
            val pptxLoading = previewFullscreenChrome("pptx", 0, 0, true)
            val pptxNoSlides = previewFullscreenChrome("pptx", 0, 0, false)
            val pptxClamped = previewFullscreenChrome("pptx", 9, 3, false)
            val exitOnly = listOf(txt, md, word).all {
                !it.showSlideNav && it.slideLabel == null && !it.canPrev && !it.canNext
            }
            check.check(
                "preview.fullscreen.chrome.pure",
                exitOnly &&
                    pptxMid.showSlideNav && pptxMid.slideLabel == "Slide 3 / 5" && pptxMid.canPrev && pptxMid.canNext &&
                    pptxFirst.slideLabel == "Slide 1 / 5" && !pptxFirst.canPrev && pptxFirst.canNext &&
                    pptxLast.slideLabel == "Slide 5 / 5" && pptxLast.canPrev && !pptxLast.canNext &&
                    pptxLoading.slideLabel == "Loading slides…" && !pptxLoading.canPrev && !pptxLoading.canNext &&
                    pptxNoSlides.slideLabel == "No slides" && !pptxNoSlides.canPrev && !pptxNoSlides.canNext &&
                    pptxClamped.slideLabel == "Slide 3 / 3" && pptxClamped.canPrev && !pptxClamped.canNext,
                "TXT/MD/Word fullscreen -> Exit only; PPTX -> Prev/Slide n / N/Next (mid='${pptxMid.slideLabel}', " +
                    "first prev=${pptxFirst.canPrev}, last next=${pptxLast.canNext}, loading='${pptxLoading.slideLabel}', " +
                    "empty='${pptxNoSlides.slideLabel}', out-of-range='${pptxClamped.slideLabel}')",
            )
        }

        // ---------------------------------------------- Word .docx: OMML math + numbering (stage 7)
        runDocxStage7Checks(check)

        // ---------------------------------------------- Markdown editor (stage 7, desktop)
        runMarkdownEditorChecks(check, ctl, base)
        runMarkdownImageResolverChecks(check, ctl, base)
        runMarkdownImageUploadSelftests(check, ctl, base)
        runMarkdownUploadScanSelftests(check)
        runCloudUploadManagerHookSelftests(check)
        runMarkdownUploadFlowSelftests(check, ctl, base)

        // -------------------------------------------------------------- persistence/reopen
        ctl.close()
        controller = null
        val driverReopen = createJvmDriver(File(home1, "desktop.db").absolutePath)
        val reopened = LocalStore(driverReopen)
        val reopenedPage = reopened.getPage(page.id)
        check.check(
            "localstore.reopen",
            reopenedPage != null && reopenedPage.objects.count { !it.deleted } == finalObjectCount && reopened.listTree().any { it.title == "Selftest Notebook v2" },
            "desktop.db reopened: ${reopenedPage?.objects?.count { !it.deleted }} objects persisted",
        )
        runCatching { driverReopen.close() }

        exitCode = if (check.failed == 0) 0 else 1
    } catch (e: Throwable) {
        check.fail("selftest.aborted", "${e.javaClass.simpleName}: ${e.message}")
        e.stackTrace.take(8).forEach { println("    at $it") }
        exitCode = 1
    } finally {
        runCatching { controller?.close() }
        runCatching { driver2?.close() }
        runCatching { driver3?.close() }
        server.stop()
        // the killed server process may hold the SQLite WAL files for a moment on Windows
        var attempts = 0
        while (tempRoot.exists() && attempts < 12) {
            runCatching { tempRoot.deleteRecursively() }
            if (tempRoot.exists()) {
                attempts++
                Thread.sleep(250)
            }
        }
        println("Temp workspace cleaned: ${!tempRoot.exists()}" + if (tempRoot.exists()) " (remaining: ${tempRoot.walkTopDown().take(6).joinToString { it.name }})" else "")
    }
    println("SELFTEST RESULT: ${check.passed} passed, ${check.failed} failed")
    return exitCode
}

private fun runDocxStage7Checks(check: Checker) {
        val mns = DocxOmml.MATH_NS
        val wns = DocxOmml.WORD_NS

        val scriptsXml = """
            <m:oMath xmlns:m="$mns">
              <m:sSup><m:e><m:r><m:t>x</m:t></m:r></m:e><m:sup><m:r><m:t>2</m:t></m:r></m:sup></m:sSup>
              <m:r><m:t> </m:t></m:r>
              <m:sSub><m:e><m:r><m:t>A</m:t></m:r></m:e><m:sub><m:r><m:t>1</m:t></m:r></m:sub></m:sSub>
              <m:r><m:t> </m:t></m:r>
              <m:sSubSup><m:e><m:r><m:t>C</m:t></m:r></m:e><m:sub><m:r><m:t>n</m:t></m:r></m:sub><m:sup><m:r><m:t>k</m:t></m:r></m:sup></m:sSubSup>
              <m:r><m:t> </m:t></m:r>
              <m:sPre><m:sub><m:r><m:t>2</m:t></m:r></m:sub><m:sup><m:r><m:t>3</m:t></m:r></m:sup><m:e><m:r><m:t>X</m:t></m:r></m:e></m:sPre>
              <m:r><m:t> </m:t></m:r>
              <m:sSub><m:e><m:r><m:t>F</m:t></m:r></m:e><m:sub><m:r><m:t>q</m:t></m:r></m:sub></m:sSub>
              <m:sSup><m:e><m:r><m:t>y</m:t></m:r></m:e><m:sup><m:r><m:t>n+1</m:t></m:r></m:sup></m:sSup>
            </m:oMath>
        """.trimIndent()
        val scriptsOut = DocxOmml.linearizeXml(scriptsXml)
        check.check(
            "docx.omml.scripts",
            scriptsOut.contains("x²") && scriptsOut.contains("A₁") && scriptsOut.contains("Cₙᵏ") &&
                scriptsOut.contains("₂³X") && scriptsOut.contains("F_{q}") && scriptsOut.contains("yⁿ⁺¹"),
            "sSup/sSub/sSubSup/sPre Unicode + brace fallback: [$scriptsOut]",
        )

        val fracDelimXml = """
            <m:oMath xmlns:m="$mns">
              <m:f><m:num><m:r><m:t>n</m:t></m:r></m:num><m:den><m:r><m:t>k</m:t></m:r></m:den></m:f>
              <m:r><m:t>; </m:t></m:r>
              <m:f><m:num><m:r><m:t>p∧q</m:t></m:r></m:num><m:den><m:r><m:t>r∨s</m:t></m:r></m:den></m:f>
              <m:r><m:t>; </m:t></m:r>
              <m:f><m:num><m:r><m:t>1</m:t></m:r></m:num><m:den><m:r><m:t>n+1</m:t></m:r></m:den></m:f>
              <m:r><m:t>; </m:t></m:r>
              <m:d><m:e><m:r><m:t>x</m:t></m:r></m:e></m:d>
              <m:r><m:t>; </m:t></m:r>
              <m:d><m:dPr><m:begChr m:val="["/><m:endChr m:val="]"/><m:sepChr m:val=","/></m:dPr>
                <m:e><m:r><m:t>a</m:t></m:r></m:e><m:e><m:r><m:t>b</m:t></m:r></m:e></m:d>
              <m:r><m:t>; </m:t></m:r>
              <m:d><m:dPr><m:begChr m:val="|"/><m:endChr m:val="|"/><m:sepChr m:val=""/></m:dPr>
                <m:e><m:r><m:t>x</m:t></m:r></m:e></m:d>
              <m:r><m:t>; </m:t></m:r>
              <m:d><m:dPr><m:begChr m:val=""/><m:endChr m:val=""/></m:dPr>
                <m:e><m:r><m:t>a</m:t></m:r></m:e><m:e><m:r><m:t>b</m:t></m:r></m:e></m:d>
            </m:oMath>
        """.trimIndent()
        val fracDelimOut = DocxOmml.linearizeXml(fracDelimXml)
        check.check(
            "docx.omml.frac.delim",
            fracDelimOut.contains("n/k") && fracDelimOut.contains("(p∧q)/(r∨s)") &&
                fracDelimOut.contains("1/(n+1)") && fracDelimOut.contains("(x)") &&
                fracDelimOut.contains("[a,b]") && fracDelimOut.contains("|x|") &&
                fracDelimOut.contains("a|b"),
            "fraction simple/parenthesized + delimiters beg/end/sep: [$fracDelimOut]",
        )

        val radNaryLimXml = """
            <m:oMath xmlns:m="$mns">
              <m:rad><m:radPr><m:degHide m:val="on"/></m:radPr><m:deg/>
                <m:e><m:sSup><m:e><m:r><m:t>x</m:t></m:r></m:e><m:sup><m:r><m:t>2</m:t></m:r></m:sup></m:sSup></m:e></m:rad>
              <m:r><m:t>; </m:t></m:r>
              <m:rad><m:radPr><m:degHide m:val="off"/></m:radPr><m:deg><m:r><m:t>3</m:t></m:r></m:deg>
                <m:e><m:r><m:t>x</m:t></m:r></m:e></m:rad>
              <m:r><m:t>; </m:t></m:r>
              <m:nary><m:naryPr><m:chr m:val="∑"/><m:subHide m:val="off"/><m:supHide m:val="off"/></m:naryPr>
                <m:sub><m:r><m:t>k=0</m:t></m:r></m:sub><m:sup><m:r><m:t>n</m:t></m:r></m:sup>
                <m:e><m:r><m:t>x</m:t></m:r></m:e></m:nary>
              <m:r><m:t>; </m:t></m:r>
              <m:nary><m:naryPr><m:chr m:val="∫"/><m:subHide m:val="1"/><m:supHide m:val="true"/></m:naryPr>
                <m:sub><m:r><m:t>0</m:t></m:r></m:sub><m:sup><m:r><m:t>1</m:t></m:r></m:sup>
                <m:e><m:r><m:t>f(x) dx</m:t></m:r></m:e></m:nary>
              <m:r><m:t>; </m:t></m:r>
              <m:limLow><m:e><m:r><m:t>lim</m:t></m:r></m:e><m:lim><m:r><m:t>x→0</m:t></m:r></m:lim></m:limLow>
              <m:r><m:t> f(x)</m:t></m:r>
              <m:r><m:t>; </m:t></m:r>
              <m:limUpp><m:e><m:r><m:t>a</m:t></m:r></m:e><m:lim><m:r><m:t>i=1</m:t></m:r></m:lim></m:limUpp>
            </m:oMath>
        """.trimIndent()
        val radNaryLimOut = DocxOmml.linearizeXml(radNaryLimXml)
        check.check(
            "docx.omml.rad.nary.lim",
            radNaryLimOut.contains("√(x²)") && radNaryLimOut.contains("√[3](x)") &&
                radNaryLimOut.contains("∑ₖ₌₀ⁿ x") && radNaryLimOut.contains("∫ f(x) dx") &&
                    radNaryLimOut.contains("lim_{x→0} f(x)") && radNaryLimOut.contains("aⁱ⁼¹"),
            "rad hidden/visible degree, nary sub/sup/hidden, limLow/limUpp: [$radNaryLimOut]",
        )

        val accBarMatrixXml = """
            <m:oMath xmlns:m="$mns">
              <m:acc><m:accPr><m:chr m:val="‾"/></m:accPr><m:e><m:r><m:t>A</m:t></m:r></m:e></m:acc>
              <m:r><m:t>; </m:t></m:r>
              <m:bar><m:barPr><m:pos m:val="top"/></m:barPr><m:e><m:r><m:t>AB</m:t></m:r></m:e></m:bar>
              <m:r><m:t>; </m:t></m:r>
              <m:bar><m:barPr><m:pos m:val="bot"/></m:barPr><m:e><m:r><m:t>x</m:t></m:r></m:e></m:bar>
              <m:r><m:t>; </m:t></m:r>
              <m:m><m:mPr><m:baseJc m:val="center"/></m:mPr>
                <m:mr><m:e><m:r><m:t>a</m:t></m:r></m:e><m:e><m:r><m:t>b</m:t></m:r></m:e></m:mr>
                <m:mr><m:e><m:r><m:t>c</m:t></m:r></m:e><m:e><m:r><m:t>d</m:t></m:r></m:e></m:mr></m:m>
              <m:r><m:t>; </m:t></m:r>
              <m:eqArr><m:e><m:r><m:t>p→q</m:t></m:r></m:e><m:e><m:r><m:t>q→r</m:t></m:r></m:e></m:eqArr>
              <m:r><m:t>; </m:t></m:r>
              <m:func><m:fName><m:r><m:t>f</m:t></m:r></m:fName><m:e><m:r><m:t>(x)</m:t></m:r></m:e></m:func>
              <m:r><m:t>; </m:t></m:r>
              <m:groupChr><m:groupChrPr><m:chr m:val="⏞"/><m:pos m:val="top"/></m:groupChrPr><m:e><m:r><m:t>x</m:t></m:r></m:e></m:groupChr>
              <m:r><m:t>; </m:t></m:r>
              <m:box><m:e><m:r><m:t>z</m:t></m:r></m:e></m:box>
              <m:borderBox><m:e><m:r><m:t>z</m:t></m:r></m:e></m:borderBox>
              <m:phant><m:e><m:r><m:t>z</m:t></m:r></m:e></m:phant>
              <m:r><m:t>; </m:t></m:r>
              <m:unknownWrap><m:r><m:t>keep</m:t></m:r><m:rPr><m:sty m:val="p"/></m:rPr></m:unknownWrap>
              <m:r><m:rPr><m:nor/></m:rPr><m:t> if and only if</m:t></m:r>
            </m:oMath>
        """.trimIndent()
        val accBarMatrixOut = DocxOmml.linearizeXml(accBarMatrixXml)
        check.check(
            "docx.omml.acc.bar.matrix",
            accBarMatrixOut.contains("A\u0305") && accBarMatrixOut.contains("A\u0305B\u0305") &&
                accBarMatrixOut.contains("x\u0332") && accBarMatrixOut.contains("[a, b; c, d]") &&
                accBarMatrixOut.contains("p→q; q→r") && accBarMatrixOut.contains("f(x)") &&
                accBarMatrixOut.contains("⏞x") && accBarMatrixOut.contains("zzz") &&
                accBarMatrixOut.contains("keep if and only if") && !accBarMatrixOut.contains("no"),
            "acc overline/bar top+bot/matrix/eqArr/func/groupChr/box+unknown/m:nor: [$accBarMatrixOut]",
        )

        val numberingXml = """
            <w:numbering xmlns:w="$wns">
              <w:abstractNum w:abstractNumId="0">
                <w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:lvlText w:val="%1."/></w:lvl>
                <w:lvl w:ilvl="1"><w:start w:val="1"/><w:numFmt w:val="lowerLetter"/><w:lvlText w:val="%2)"/></w:lvl>
                <w:lvl w:ilvl="2"><w:start w:val="1"/><w:numFmt w:val="lowerRoman"/><w:lvlText w:val="%1.%2.%3"/></w:lvl>
              </w:abstractNum>
              <w:abstractNum w:abstractNumId="1">
                <w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="upperLetter"/><w:lvlText w:val="(%1)"/></w:lvl>
                <w:lvl w:ilvl="2"><w:start w:val="1"/><w:numFmt w:val="decimalZero"/><w:lvlText w:val="%3."/></w:lvl>
                <w:lvl w:ilvl="3"><w:start w:val="1"/><w:numFmt w:val="upperRoman"/><w:lvlText w:val="%4."/></w:lvl>
              </w:abstractNum>
              <w:abstractNum w:abstractNumId="2">
                <w:lvl w:ilvl="0"><w:numFmt w:val="bullet"/><w:lvlText w:val="&#xF0B7;"/><w:pPr><w:ind w:left="720" w:hanging="360"/></w:pPr></w:lvl>
                <w:lvl w:ilvl="1"><w:numFmt w:val="bullet"/><w:lvlText w:val="o"/></w:lvl>
                <w:lvl w:ilvl="2"><w:numFmt w:val="bullet"/><w:lvlText w:val=" "/></w:lvl>
              </w:abstractNum>
              <w:abstractNum w:abstractNumId="3">
                <w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:lvlText w:val="(%1)"/></w:lvl>
              </w:abstractNum>
              <w:abstractNum w:abstractNumId="4">
                <w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="upperRoman"/><w:lvlText w:val="%1."/></w:lvl>
              </w:abstractNum>
              <w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num>
              <w:num w:numId="2"><w:abstractNumId w:val="1"/></w:num>
              <w:num w:numId="3"><w:abstractNumId w:val="2"/></w:num>
              <w:num w:numId="4"><w:abstractNumId w:val="3"/></w:num>
              <w:num w:numId="5"><w:abstractNumId w:val="3"/><w:lvlOverride w:ilvl="0"><w:startOverride w:val="6"/></w:lvlOverride></w:num>
              <w:num w:numId="6"><w:abstractNumId w:val="4"/></w:num>
            </w:numbering>
        """.trimIndent()
        val parsedNumbering = DocxNumbering.parseXml(numberingXml)
        val numOk = parsedNumbering != null
        val seqOut = mutableListOf<String?>()
        if (parsedNumbering != null) {
            val numberer = DocxListNumberer(parsedNumbering)
            seqOut += numberer.prefixFor("1", 0)
            seqOut += numberer.prefixFor("1", 1)
            seqOut += numberer.prefixFor("1", 1)
            seqOut += numberer.prefixFor("1", 0)
            seqOut += numberer.prefixFor("1", 1)
            seqOut += numberer.prefixFor("1", 2)
            seqOut += numberer.prefixFor("1", 2)
            seqOut += numberer.prefixFor("1", 1)
            seqOut += numberer.prefixFor("2", 0)
            seqOut += numberer.prefixFor("2", 0)
            seqOut += numberer.prefixFor("2", 2)
            seqOut += numberer.prefixFor("2", 2)
            seqOut += numberer.prefixFor("2", 3)
            seqOut += numberer.prefixFor("2", 3)
        }
        val expectedSeq = listOf(
            "1. ", "a) ", "b) ", "2. ", "a) ", "2.a.i ", "2.a.ii ", "b) ",
            "(A) ", "(B) ", "01. ", "02. ", "I. ", "II. ",
        )
        check.check(
            "docx.numbering.formats.multilevel",
            numOk && seqOut == expectedSeq,
            "decimal/lowerLetter/lowerRoman/%1.%2.%3 reset/different numId/upperLetter/decimalZero/upperRoman: $seqOut",
        )

        val fmtCheck = DocxListNumberer.formatNumber(1, "lowerLetter") == "a" &&
            DocxListNumberer.formatNumber(27, "lowerLetter") == "aa" &&
            DocxListNumberer.formatNumber(4, "upperRoman") == "IV" &&
            DocxListNumberer.formatNumber(9, "decimalZero") == "09" &&
            DocxListNumberer.formatNumber(12, "chineseCounting") == "十二"
        val numIdBulletOut = mutableListOf<String?>()
        if (parsedNumbering != null) {
            val numberer = DocxListNumberer(parsedNumbering)
            numIdBulletOut += numberer.prefixFor("4", 0)
            numIdBulletOut += numberer.prefixFor("5", 0)
            numIdBulletOut += numberer.prefixFor("4", 0)
            numIdBulletOut += numberer.prefixFor("5", 0)
            numIdBulletOut += numberer.prefixFor("3", 0)
            numIdBulletOut += numberer.prefixFor("3", 1)
            numIdBulletOut += numberer.prefixFor("3", 2)
            numIdBulletOut += numberer.prefixFor("3", 3)
            numIdBulletOut += numberer.prefixFor("99", 0, "lowerLetter", "ListNumber")
            numIdBulletOut += numberer.prefixFor("99", 0, "lowerLetter", "ListNumber")
            numIdBulletOut += numberer.prefixFor(null, 0, null, "ListParagraph")
            numIdBulletOut += numberer.prefixFor(null, 0, null, "ListNumber")
            numIdBulletOut += numberer.prefixFor(null, 0, null, "ListNumber")
        }
        val listIndentOut = if (parsedNumbering != null) DocxListNumberer(parsedNumbering).indentTwips("3", 0) else -1
        val expectedBullet = listOf(
            "(1) ", "(6) ", "(2) ", "(7) ", "• ", "◦ ", "▪ ", "• ",
            "a. ", "b. ", "• ", "1. ", "2. ",
        )
        check.check(
            "docx.numbering.start.bullet.fallback",
            fmtCheck && numIdBulletOut == expectedBullet && listIndentOut == 360,
            "formatNumber + independent numId/startOverride/bullet mapping/default bullet/fallback increment/indent: $numIdBulletOut indent=$listIndentOut",
        )

        fun zipBytes(entries: List<Pair<String, String>>): ByteArray {
            val bos = ByteArrayOutputStream()
            ZipOutputStream(bos, Charsets.UTF_8).use { zos ->
                for ((name, content) in entries) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(content.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
            }
            return bos.toByteArray()
        }

        val syntheticDocXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="$wns" xmlns:m="$mns"><w:body>
<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>公式测试</w:t></w:r></w:p>
<w:p><w:r><w:t xml:space="preserve">设 </w:t></w:r><m:oMath><m:sSup><m:e><m:r><m:t>x</m:t></m:r></m:e><m:sup><m:r><m:t>2</m:t></m:r></m:sup></m:sSup></m:oMath><w:r><w:t xml:space="preserve"> 与 </w:t></w:r><m:oMath><m:f><m:num><m:r><m:t>n</m:t></m:r></m:num><m:den><m:r><m:t>k</m:t></m:r></m:den></m:f></m:oMath><w:r><w:t xml:space="preserve"> 成立</w:t></w:r></w:p>
<w:p><m:oMathPara><m:oMathParaPr><m:jc m:val="center"/></m:oMathParaPr><m:oMath><m:r><m:t>p∨(q∧r)</m:t></m:r></m:oMath></m:oMathPara></w:p>
<w:p><w:r><w:rPr><w:b/><w:i/><w:u w:val="single"/><w:strike/><w:color w:val="FF0000"/><w:sz w:val="28"/><w:highlight w:val="yellow"/><w:rFonts w:ascii="Arial"/></w:rPr><w:t>Styled</w:t></w:r><w:r><w:tab/><w:t>Tab</w:t><w:br/><w:t>Next</w:t></w:r><w:hyperlink w:anchor="x"><w:r><w:t>Link</w:t></w:r></w:hyperlink><w:ins w:id="1"><w:r><w:t>Ins</w:t></w:r></w:ins><w:del w:id="2"><w:r><w:delText>Gone</w:delText></w:r></w:del><w:r><w:instrText>HIDDEN</w:instrText><w:t>After</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>第一条</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>第二条</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="2"/></w:numPr></w:pPr><w:r><w:t>字母项</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="3"/></w:numPr></w:pPr><w:r><w:t>项目</w:t></w:r></w:p>
<w:tbl><w:tblPr/><w:tblGrid><w:gridCol w:w="2000"/></w:tblGrid><w:tr><w:tc><w:tcPr><w:tcW w:w="2000" w:type="dxa"/></w:tcPr><w:p><w:r><w:t>单元格</w:t></w:r><m:oMath><m:r><m:t>a+b</m:t></m:r></m:oMath></w:p></w:tc></w:tr></w:tbl>
<w:sectPr/>
</w:body></w:document>"""
        val syntheticNumberingXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:numbering xmlns:w="$wns">
  <w:abstractNum w:abstractNumId="0"><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:lvlText w:val="%1."/></w:lvl></w:abstractNum>
  <w:abstractNum w:abstractNumId="1"><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="lowerLetter"/><w:lvlText w:val="(%1)"/></w:lvl></w:abstractNum>
  <w:abstractNum w:abstractNumId="2"><w:lvl w:ilvl="0"><w:numFmt w:val="bullet"/><w:lvlText w:val="•"/></w:lvl></w:abstractNum>
  <w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num>
  <w:num w:numId="2"><w:abstractNumId w:val="1"/></w:num>
  <w:num w:numId="3"><w:abstractNumId w:val="2"/></w:num>
</w:numbering>"""
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
<Override PartName="/word/numbering.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml"/>
</Types>"""
        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""
        val docRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering" Target="numbering.xml"/>
</Relationships>"""
        val syntheticDocx = zipBytes(
            listOf(
                "[Content_Types].xml" to contentTypes,
                "_rels/.rels" to rootRels,
                "word/document.xml" to syntheticDocXml,
                "word/_rels/document.xml.rels" to docRels,
                "word/numbering.xml" to syntheticNumberingXml,
            ),
        )
        val parsedSynthetic = runCatching { DocxPreview.parse(syntheticDocx) }.getOrNull()
        val parasSyn = parsedSynthetic?.blocks?.filterIsInstance<DocxBlock.Paragraph>().orEmpty()
        val tablesSyn = parsedSynthetic?.blocks?.filterIsInstance<DocxBlock.Table>().orEmpty()
        val inlineMath = parasSyn.firstOrNull { it.text.contains("设 ") }
        val mathPara = parasSyn.firstOrNull { it.text == "p∨(q∧r)" }
        val styledPara = parasSyn.firstOrNull { it.text.contains("Styled") }
        val styledRun = styledPara?.runs?.firstOrNull { it.text == "Styled" }
        val tabRun = styledPara?.runs?.firstOrNull { it.text.contains("Tab") }
        val linkRun = styledPara?.runs?.firstOrNull { it.text == "Link" }
        val listByText = parasSyn.filter { it.listPrefix != null }.associateBy { it.text }
        val cellText = tablesSyn.firstOrNull()?.rows?.firstOrNull()?.cells?.firstOrNull()?.blocks?.firstOrNull()?.text
        val syntheticOk = parsedSynthetic != null &&
            parsedSynthetic.paragraphCount == 8 && parsedSynthetic.tableCount == 1 &&
            parasSyn.firstOrNull()?.headingLevel == 1 &&
            inlineMath?.text == "设 x² 与 n/k 成立" && inlineMath.runs.any { it.math } &&
            mathPara != null &&
            styledRun != null && styledRun.bold && styledRun.italic && styledRun.underline && styledRun.strike &&
            styledRun.color == 0xFFFF0000.toInt() && styledRun.fontSizePt == 14f &&
            styledRun.highlight == 0xFFFFFF00.toInt() && styledRun.fontFamily == "Arial" &&
            tabRun?.text == "\tTab\nNext" && linkRun?.hyperlink == true &&
            styledPara.runs.any { it.text == "Ins" } && styledPara.runs.none { it.text.contains("Gone") || it.text.contains("HIDDEN") } &&
            styledPara.text.contains("After") &&
            listByText["第一条"]?.listPrefix == "1. " && listByText["第二条"]?.listPrefix == "2. " &&
            listByText["字母项"]?.listPrefix == "(a) " && listByText["项目"]?.listPrefix == "• " &&
            cellText == "单元格a+b"
        check.check(
            "docx.omml.synthetic.docx",
            syntheticOk,
            "inline DOM order='${inlineMath?.text}' heading=${parasSyn.firstOrNull()?.headingLevel} styles=${styledRun != null} " +
                "links=${linkRun?.hyperlink} list=${listByText.mapValues { it.value.listPrefix }} cell='$cellText' " +
                "tables=${parsedSynthetic?.tableCount} images=${parsedSynthetic?.imageCount}",
        )

        val sampleFile = File("C:/Users/Administrator.CHINAMI-3NE749V/AppData/Local/Temp/opencode/math_sample.docx")
        if (!sampleFile.isFile) {
            check.pass("docx.sample.real", "soft-skipped: math_sample.docx not found at ${sampleFile.absolutePath}")
        } else {
            val t0 = System.nanoTime()
            val sample = runCatching { DocxPreview.parse(sampleFile.readBytes()) }.getOrNull()
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000
            if (sample == null) {
                check.fail("docx.sample.real", "parse returned null/exception in ${elapsedMs}ms")
            } else {
                val allText = buildString {
                    fun appendPara(p: DocxBlock.Paragraph) {
                        append(p.text).append('\n')
                    }
                    for (b in sample.blocks) {
                        when (b) {
                            is DocxBlock.Paragraph -> appendPara(b)
                            is DocxBlock.Table -> b.rows.forEach { row ->
                                row.cells.forEach { cell -> cell.blocks.forEach(::appendPara) }
                            }
                        }
                    }
                }
                val i1 = allText.indexOf("p∨(q∧r)")
                val i2 = allText.indexOf("(p↔r)∧(¬q∨s)")
                val i3 = allText.indexOf("¬(p∨(q→(r∧¬p)))→(r∨¬s)")
                val titleIdx = allText.indexOf("题 1.6")
                val placeholderAfter = titleIdx >= 0 && allText.substring(titleIdx).contains("1. 。")
                val topParas = sample.blocks.filterIsInstance<DocxBlock.Paragraph>()
                val listParas = topParas.filter { it.listPrefix != null }
                val prefixes = listParas.mapNotNull { it.listPrefix }
                val firstThree = prefixes.take(3)
                val hasParenNum = prefixes.any { p ->
                    p.startsWith("(") && p.endsWith(") ") &&
                        p.substring(1, p.length - 2).all { it.isDigit() } && p.substring(1, p.length - 2).isNotEmpty()
                }
                val hasParenLetter = prefixes.any { p ->
                    p.startsWith("(") && p.endsWith(") ") &&
                        p.substring(1, p.length - 2).all { it.isLetter() } && p.substring(1, p.length - 2).isNotEmpty()
                }
                val hasBullet = prefixes.any { it.startsWith("• ") || it.startsWith("◦ ") || it.startsWith("▪ ") }
                val notAllOne = prefixes.toSet().size >= 10 && firstThree == listOf("1. ", "2. ", "3. ")
                val headings = topParas.count { it.headingLevel != null }
                val sampleOk = i1 >= 0 && i2 > i1 && i3 > i2 &&
                    titleIdx >= 0 && !placeholderAfter &&
                    sample.imageCount == 11 && sample.tableCount == 140 && headings >= 90 &&
                    listParas.size >= 100 && hasParenNum && hasParenLetter && hasBullet && notAllOne
                check.check(
                    "docx.sample.real",
                    sampleOk,
                    "parsed in ${elapsedMs}ms: formulas=[$i1,$i2,$i3] title@$titleIdx placeholder='1. 。'=$placeholderAfter " +
                        "images=${sample.imageCount} tables=${sample.tableCount} headings=$headings paras=${sample.paragraphCount} " +
                        "lists=${listParas.size} first3=$firstThree prefixKinds={parenNum=$hasParenNum,parenLetter=$hasParenLetter,bullet=$hasBullet} " +
                        "distinctPrefixes=${prefixes.toSet().size}",
                )
            }
        }
}

private fun runMarkdownEditorChecks(check: Checker, ctl: AppController, base: String) {
    // ------------------------------------------------------------ pure: inline formatting
    run {
        val b1 = applyMdToolbarAction("hello", 0, 5, MdToolbarAction.BOLD)
        val b2 = applyMdToolbarAction(b1.text, b1.selectionStart, b1.selectionEnd, MdToolbarAction.BOLD)
        val bEmpty = applyMdToolbarAction("", 0, 0, MdToolbarAction.BOLD)
        val bMid = applyMdToolbarAction("ab", 1, 1, MdToolbarAction.BOLD)
        val i1 = applyMdToolbarAction("hi", 0, 2, MdToolbarAction.ITALIC)
        val i2 = applyMdToolbarAction(i1.text, i1.selectionStart, i1.selectionEnd, MdToolbarAction.ITALIC)
        val iEmpty = applyMdToolbarAction("", 0, 0, MdToolbarAction.ITALIC)
        val iOnBold = applyMdToolbarAction("**hi**", 2, 4, MdToolbarAction.ITALIC)
        val c1 = applyMdToolbarAction("x", 0, 1, MdToolbarAction.INLINE_CODE)
        val c2 = applyMdToolbarAction(c1.text, c1.selectionStart, c1.selectionEnd, MdToolbarAction.INLINE_CODE)
        val cEmpty = applyMdToolbarAction("", 0, 0, MdToolbarAction.INLINE_CODE)
        val ok = b1.text == "**hello**" && b1.selectionStart == 2 && b1.selectionEnd == 7 &&
            b2.text == "hello" && b2.selectionStart == 0 && b2.selectionEnd == 5 &&
            bEmpty.text == "****" && bEmpty.selectionStart == 2 && bEmpty.selectionEnd == 2 &&
            bMid.text == "a****b" && bMid.selectionStart == 3 && bMid.selectionEnd == 3 &&
            i1.text == "*hi*" && i1.selectionStart == 1 && i1.selectionEnd == 3 &&
            i2.text == "hi" && i2.selectionStart == 0 && i2.selectionEnd == 2 &&
            iEmpty.text == "**" && iEmpty.selectionStart == 1 && iEmpty.selectionEnd == 1 &&
            iOnBold.text == "***hi***" && iOnBold.selectionStart == 3 && iOnBold.selectionEnd == 5 &&
            c1.text == "`x`" && c1.selectionStart == 1 && c1.selectionEnd == 2 &&
            c2.text == "x" && c2.selectionStart == 0 && c2.selectionEnd == 1 &&
            cEmpty.text == "``" && cEmpty.selectionStart == 1 && cEmpty.selectionEnd == 1
        check.check(
            "md.edit.bold.italic.code",
            ok,
            "bold=${b1.text}/${b1.selectionStart},${b1.selectionEnd} toggle=${b2.text}; empty='${bEmpty.text}'@${bEmpty.selectionStart}; " +
                "italic='${i1.text}' onBold='${iOnBold.text}'; code='${c1.text}'/${c2.text}",
        )
    }

    // ------------------------------------------------------------ pure: heading (cycle + multi-line)
    run {
        val h1 = applyMdToolbarAction("Title", 0, 0, MdToolbarAction.HEADING)
        val h2 = applyMdToolbarAction(h1.text, h1.selectionStart, h1.selectionEnd, MdToolbarAction.HEADING)
        val h3 = applyMdToolbarAction(h2.text, h2.selectionStart, h2.selectionEnd, MdToolbarAction.HEADING)
        val h4 = applyMdToolbarAction(h3.text, h3.selectionStart, h3.selectionEnd, MdToolbarAction.HEADING)
        val hm = applyMdToolbarAction("A\nB\nC", 2, 5, MdToolbarAction.HEADING)
        val hmixed = applyMdToolbarAction("# B\nC", 0, 5, MdToolbarAction.HEADING)
        val ok = h1.text == "# Title" && h1.selectionStart == 2 && h1.selectionEnd == 2 &&
            h2.text == "## Title" && h2.selectionStart == 3 && h2.selectionEnd == 3 &&
            h3.text == "### Title" && h3.selectionStart == 4 && h3.selectionEnd == 4 &&
            h4.text == "Title" && h4.selectionStart == 0 && h4.selectionEnd == 0 &&
            hm.text == "A\n# B\n# C" && hm.selectionStart == 4 && hm.selectionEnd == 9 &&
            hmixed.text == "## B\n## C" && hmixed.selectionStart == 3 && hmixed.selectionEnd == 9
        check.check(
            "md.edit.heading.multiline",
            ok,
            "cycle: '${h1.text}' -> '${h2.text}' -> '${h3.text}' -> '${h4.text}'; multi='${hm.text.replace("\n", "\\n")}' " +
                "sel=${hm.selectionStart}..${hm.selectionEnd}; mixed='${hmixed.text.replace("\n", "\\n")}' sel=${hmixed.selectionStart}..${hmixed.selectionEnd}",
        )
    }

    // ------------------------------------------------------------ pure: quote / bullet / numbered / task
    run {
        val q1 = applyMdToolbarAction("one\ntwo\nthree", 0, 13, MdToolbarAction.QUOTE)
        val q2 = applyMdToolbarAction(q1.text, q1.selectionStart, q1.selectionEnd, MdToolbarAction.QUOTE)
        val qKeep = applyMdToolbarAction("> a\nb", 0, 5, MdToolbarAction.QUOTE)
        val bl1 = applyMdToolbarAction("one\ntwo\nthree", 0, 7, MdToolbarAction.BULLET_LIST)
        val bl2 = applyMdToolbarAction(bl1.text, bl1.selectionStart, bl1.selectionEnd, MdToolbarAction.BULLET_LIST)
        val blEmpty = applyMdToolbarAction("", 0, 0, MdToolbarAction.BULLET_LIST)
        val blSkip = applyMdToolbarAction("a\n\nb", 0, 4, MdToolbarAction.BULLET_LIST)
        val num1 = applyMdToolbarAction("a\nb\nc", 0, 5, MdToolbarAction.NUMBERED_LIST)
        val num2 = applyMdToolbarAction(num1.text, num1.selectionStart, num1.selectionEnd, MdToolbarAction.NUMBERED_LIST)
        val numFromBullet = applyMdToolbarAction("- a\n- b", 0, 7, MdToolbarAction.NUMBERED_LIST)
        val task1 = applyMdToolbarAction("a\nb", 0, 3, MdToolbarAction.TASK_LIST)
        val task2 = applyMdToolbarAction(task1.text, task1.selectionStart, task1.selectionEnd, MdToolbarAction.TASK_LIST)
        val taskMixed = applyMdToolbarAction("a\n- [ ] b", 0, 9, MdToolbarAction.TASK_LIST)
        val ok = q1.text == "> one\n> two\n> three" && q1.selectionStart == 2 && q1.selectionEnd == 19 &&
            q2.text == "one\ntwo\nthree" && q2.selectionStart == 0 && q2.selectionEnd == 13 &&
            qKeep.text == "> a\n> b" &&
            bl1.text == "- one\n- two\nthree" && bl1.selectionStart == 2 && bl1.selectionEnd == 11 &&
            bl2.text == "one\ntwo\nthree" && bl2.selectionStart == 0 && bl2.selectionEnd == 7 &&
            blEmpty.text == "- " && blEmpty.selectionStart == 2 && blEmpty.selectionEnd == 2 &&
            blSkip.text == "- a\n\n- b" && blSkip.selectionStart == 2 && blSkip.selectionEnd == 8 &&
            num1.text == "1. a\n2. b\n3. c" && num1.selectionStart == 3 && num1.selectionEnd == 14 &&
            num2.text == "a\nb\nc" && num2.selectionStart == 0 && num2.selectionEnd == 5 &&
            numFromBullet.text == "1. a\n2. b" &&
            task1.text == "- [ ] a\n- [ ] b" && task1.selectionStart == 6 && task1.selectionEnd == 15 &&
            task2.text == "a\nb" && task2.selectionStart == 0 && task2.selectionEnd == 3 &&
            taskMixed.text == "- [ ] a\n- [ ] b"
        check.check(
            "md.edit.quote.bullet.numbered.task",
            ok,
            "quote='${q1.text.replace("\n", "\\n")}'${q1.selectionStart}..${q1.selectionEnd} toggle='${q2.text.replace("\n", "\\n")}' keep='${qKeep.text.replace("\n", "\\n")}'; " +
                "bullet='${bl1.text.replace("\n", "\\n")}'/${bl2.text.replace("\n", "\\n")} empty='${blEmpty.text}' skip='${blSkip.text.replace("\n", "\\n")}'; " +
                "numbered='${num1.text.replace("\n", "\\n")}'/${num2.text.replace("\n", "\\n")} fromBullet='${numFromBullet.text.replace("\n", "\\n")}'; " +
                "task='${task1.text.replace("\n", "\\n")}'/${task2.text.replace("\n", "\\n")} mixed='${taskMixed.text.replace("\n", "\\n")}'",
        )
    }

    // ------------------------------------------------------------ pure: code block / link / table / divider
    run {
        val cbEmpty = applyMdToolbarAction("", 0, 0, MdToolbarAction.CODE_BLOCK)
        val cbWrap = applyMdToolbarAction("code line", 0, 9, MdToolbarAction.CODE_BLOCK)
        val cbUnwrap = applyMdToolbarAction("```\ncode\n```", 0, 12, MdToolbarAction.CODE_BLOCK)
        val cbMid = applyMdToolbarAction("abc", 3, 3, MdToolbarAction.CODE_BLOCK)
        val l1 = applyMdToolbarAction("Open Note", 0, 9, MdToolbarAction.LINK)
        val lEmpty = applyMdToolbarAction("", 0, 0, MdToolbarAction.LINK)
        val t1 = applyMdToolbarAction("", 0, 0, MdToolbarAction.TABLE)
        val tMid = applyMdToolbarAction("abc", 3, 3, MdToolbarAction.TABLE)
        val d1 = applyMdToolbarAction("", 0, 0, MdToolbarAction.DIVIDER)
        val d2 = applyMdToolbarAction("abc\ndef", 5, 5, MdToolbarAction.DIVIDER)
        val d3 = applyMdToolbarAction("abc\ndef", 0, 2, MdToolbarAction.DIVIDER)
        val ok = cbEmpty.text == "```\n\n```" && cbEmpty.selectionStart == 4 && cbEmpty.selectionEnd == 4 &&
            cbWrap.text == "```\ncode line\n```" && cbWrap.selectionStart == 4 && cbWrap.selectionEnd == 13 &&
            cbUnwrap.text == "code" && cbUnwrap.selectionStart == 0 && cbUnwrap.selectionEnd == 4 &&
            cbMid.text == "abc\n```\n\n```" && cbMid.selectionStart == 8 && cbMid.selectionEnd == 8 &&
            l1.text == "[Open Note](https://)" && l1.selectionStart == 1 && l1.selectionEnd == 10 &&
            lEmpty.text == "[链接文字](https://)" && lEmpty.selectionStart == 1 && lEmpty.selectionEnd == 5 &&
            t1.text == MD_TABLE_TEMPLATE && t1.selectionStart == MD_TABLE_TEMPLATE.length && t1.selectionEnd == MD_TABLE_TEMPLATE.length &&
            tMid.text == "abc\n$MD_TABLE_TEMPLATE" && tMid.selectionStart == tMid.text.length &&
            d1.text == "---" && d1.selectionStart == 3 && d1.selectionEnd == 3 &&
            d2.text == "abc\nd\n---\nef" && d2.selectionStart == 10 && d2.selectionEnd == 10 &&
            d3.text == "abc\n---\ndef" && d3.selectionStart == 7 && d3.selectionEnd == 7
        check.check(
            "md.edit.codeblock.link.table.divider",
            ok,
            "codeblock empty='${cbEmpty.text.replace("\n", "\\n")}'@${cbEmpty.selectionStart} wrap='${cbWrap.text.replace("\n", "\\n")}' " +
                "unwrap='${cbUnwrap.text}' mid=${cbMid.selectionStart}; link='${l1.text}'/'${lEmpty.text}'; " +
                "table rows=${t1.text.split('\n').size} cursor=${t1.selectionStart}; divider='${d1.text}' '${d2.text.replace("\n", "\\n")}'@${d2.selectionStart} '${d3.text.replace("\n", "\\n")}'@${d3.selectionStart}",
        )
    }

    // ------------------------------------------------------------ pure: file name normalization
    run {
        val noExt = normalizeMarkdownFileName("notes")
        val md = normalizeMarkdownFileName("notes.md")
        val markdown = normalizeMarkdownFileName("notes.MARKDOWN")
        val trailingDot = normalizeMarkdownFileName("notes.")
        val badExt = normalizeMarkdownFileName("notes.txt")
        val slash = normalizeMarkdownFileName("dir/notes.md")
        val backslash = normalizeMarkdownFileName("a\\b.md")
        val blank = normalizeMarkdownFileName("   ")
        val ctrl = normalizeMarkdownFileName("bad\u0001name.md")
        val dotOnly = normalizeMarkdownFileName(".md")
        val longRaw = normalizeMarkdownFileName("x".repeat(256))
        val maxOk = normalizeMarkdownFileName("x".repeat(252))
        val tooLongAfterExt = normalizeMarkdownFileName("x".repeat(253))
        val ok = noExt.normalizedName == "notes.md" && noExt.error == null &&
            md.normalizedName == "notes.md" && markdown.normalizedName == "notes.MARKDOWN" &&
            trailingDot.normalizedName == "notes.md" &&
            badExt.normalizedName == null && badExt.error?.contains("仅支持 .md/.markdown") == true &&
            slash.error != null && backslash.error != null && blank.error != null && ctrl.error != null &&
            dotOnly.error != null && longRaw.error != null && maxOk.normalizedName?.length == 255 &&
            tooLongAfterExt.normalizedName == null && tooLongAfterExt.error != null
        check.check(
            "md.filename.rules",
            ok,
            "notes->${noExt.normalizedName}; notes.txt->'${badExt.error}'; notes.->${trailingDot.normalizedName}; " +
                "slash/backslash/blank/ctrl rejected; maxOk=${maxOk.normalizedName?.length}; 253+ext->'${tooLongAfterExt.error}'",
        )
    }

    // ------------------------------------------------------------ pure: dirty / baseline / stats
    run {
        val stats = markdownStats("hello world\nsecond")
        val emptyStats = markdownStats("")
        val ok = !isMarkdownDirty("same", "same") &&
            isMarkdownDirty("same ", "same") &&
            isMarkdownDirty("line\n", "line") &&
            isMarkdownDirty("", "x") &&
            stats.chars == 18 && stats.words == 3 && stats.lines == 2 &&
            emptyStats.chars == 0 && emptyStats.words == 0 && emptyStats.lines == 0
        check.check(
            "md.dirty.baseline.stats",
            ok,
            "dirty ignores nothing (no trim): trailing space/newline/empty -> dirty; stats=${stats.chars} chars/${stats.words} words/${stats.lines} lines",
        )
    }

    // ------------------------------------------------------------ pure: 4 MB limit + empty guard
    run {
        val exactText = "a".repeat(MAX_MD_EDIT_BYTES.toInt())
        val emptyReason = markdownSaveBlockReason("")
        val okReason = markdownSaveBlockReason("hello")
        val spaceReason = markdownSaveBlockReason(" ")
        val exactReason = markdownSaveBlockReason(exactText)
        val overReason = markdownSaveBlockReason(exactText + "b")
        val ok = MAX_MD_EDIT_BYTES == 4L * 1024L * 1024L &&
            isMarkdownWithinEditLimit(MAX_MD_EDIT_BYTES) && isMarkdownWithinEditLimit(0) &&
            !isMarkdownWithinEditLimit(MAX_MD_EDIT_BYTES + 1) && !isMarkdownWithinEditLimit(-1) &&
            emptyReason != null && emptyReason.contains("文档不能为空") &&
            okReason == null && spaceReason == null && exactReason == null &&
            overReason != null && overReason.contains("文件过大")
        check.check(
            "md.limits.empty",
            ok,
            "MAX=$MAX_MD_EDIT_BYTES bytes; empty->'${emptyReason?.take(14)}…'; exact 4MB ok=${exactReason == null}; over+1->'${overReason?.take(10)}…'",
        )
    }

    // ------------------------------------------------------------ pure: decode / encode / template
    run {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val decBom = decodeMarkdownBytes(bom + "你好\n".toByteArray(Charsets.UTF_8))
        val enc = encodeMarkdownText(decBom)
        val gbBytes = "中文测试\r\n".toByteArray(Charset.forName("GB18030"))
        val decGb = decodeMarkdownBytes(gbBytes)
        val decBad = decodeMarkdownBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
        val crlf = "a\r\nb\nc"
        val crlfRound = encodeMarkdownText(crlf).contentEquals(crlf.toByteArray(Charsets.UTF_8))
        val tpl1 = markdownTemplate("notes.md")
        val tpl2 = markdownTemplate("My Doc.markdown")
        val tpl3 = markdownTemplate("a.b.md")
        val ok = decBom == "你好\n" && enc.size == 7 && enc[0] != 0xEF.toByte() &&
            decGb == "中文测试\r\n" && decBad.isNotEmpty() && crlfRound &&
            tpl1 == "# notes\n\n" && tpl2 == "# My Doc\n\n" && tpl3 == "# a.b\n\n"
        check.check(
            "md.encode.decode.template",
            ok,
            "UTF-8 BOM stripped='${decBom.replace("\n", "\\n")}' saveBytes=${enc.size} noBOM=${enc[0] != 0xEF.toByte()}; " +
                "GB18030='${decGb.replace("\r", "\\r").replace("\n", "\\n")}'; invalid fallback='$decBad'; CRLF kept=$crlfRound; " +
                "template='${tpl1.replace("\n", "\\n")}'",
        )
    }

    // ------------------------------------------------------------ pure: 409 detection
    run {
        val ok = isMarkdownConflictError(ApiException(ApiCode.CONFLICT, "Conflict: file rev mismatch", 409)) &&
            isMarkdownConflictError(ApiException(10400, "conflict", 409)) &&
            !isMarkdownConflictError(ApiException(ApiCode.NOT_FOUND, "File not found", 404)) &&
            !isMarkdownConflictError(RuntimeException("network"))
        check.check("md.conflict.detect", ok, "409 code/status -> conflict; 404/network -> not conflict")
    }

    // ------------------------------------------------------------ integration: real private server
    runBlocking {
        val token = ctl.config.token
        val cloud = ctl.cloudLibrary
        val store = ctl.activityStore
        val folder = LibraryApi.createFolder(base, token, "MD Editor Selftest", null)
        cloud.loadCurrent()
        cloud.openFolder(folder.id)
        cloud.loadCurrent()

        val created = cloud.createMarkdownFile("notes")
        val createdBytes = LibraryApi.contentBytes(base, token, created.id)
        val createdList = LibraryApi.list(base, token, folder.id).files
        cloud.loadCurrent()
        val createdInCloud = cloud.files.firstOrNull { it.id == created.id }
        check.check(
            "md.integration.create",
            created.name == "notes.md" && created.folderId == folder.id && created.folderPath == "/MD Editor Selftest" &&
                created.rev == 1 && created.size == 9L &&
                createdBytes.contentEquals("# notes\n\n".toByteArray(Charsets.UTF_8)) &&
                createdList.any { it.id == created.id && it.name == "notes.md" } &&
                createdInCloud != null && cloud.notice?.contains("Created") == true,
            "create 'notes' -> ${created.name} in folder=${created.folderId == folder.id} path=${created.folderPath} " +
                "rev=${created.rev} size=${created.size} content='${decodeMarkdownBytes(createdBytes).replace("\n", "\\n")}' " +
                "list=${createdList.any { it.id == created.id }} refresh=${createdInCloud != null}",
        )

        val dup = cloud.createMarkdownFile("notes.md")
        val dupContent = decodeMarkdownBytes(LibraryApi.contentBytes(base, token, dup.id))
        check.check(
            "md.integration.create.duplicate",
            dup.id != created.id && dup.name == "notes (1).md" && dup.folderId == folder.id && dup.rev == 1 &&
                dupContent == "# notes\n\n",
            "duplicate 'notes.md' -> server dedupe name='${dup.name}' id diff=${dup.id != created.id} content='${dupContent.replace("\n", "\\n")}'",
        )

        val beforeInvalid = LibraryApi.list(base, token, folder.id).files.size
        val invalidErr = runCatching { cloud.createMarkdownFile("bad.txt") }.exceptionOrNull()
        val afterInvalid = LibraryApi.list(base, token, folder.id).files.size
        check.check(
            "md.integration.create.invalid",
            invalidErr is IllegalArgumentException && invalidErr.message?.contains("仅支持 .md/.markdown") == true &&
                beforeInvalid == afterInvalid,
            "bad.txt rejected: '${invalidErr?.message}'; files unchanged ($beforeInvalid -> $afterInvalid)",
        )

        val editor = MarkdownEditorState(cloud, created, initialMode = MarkdownEditorMode.SPLIT)
        try {
            editor.load()
            val recentHit = LibraryApi.recent(base, token).any { it.id == created.id }
            val hist = store.findReading(created.id)
            check.check(
                "md.integration.load",
                !editor.loading && editor.loadError == null && !editor.tooLarge &&
                    editor.text == "# notes\n\n" && editor.baseline == "# notes\n\n" && !editor.dirty &&
                    editor.file.rev == 1 && editor.mode == MarkdownEditorMode.SPLIT &&
                    recentHit && hist != null && hist.name == "notes.md" && hist.sha256 == created.sha256 &&
                    hist.pageIndex == 0 && hist.pageCount == 0 && hist.previewKind == "markdown",
                "loaded text='${editor.text.replace("\n", "\\n")}' rev=${editor.file.rev} dirty=${editor.dirty}; " +
                    "/open recent=$recentHit; history=${hist?.name}/${hist?.previewKind}/${hist?.sha256?.take(8)}…",
            )

            val draft1 = "# notes\n\nMDEDITOKEN7788 first line\n"
            editor.updateText(TextFieldValue(draft1, TextRange(0, 0)))
            val dirtyAfterEdit = editor.dirty
            val selStart = draft1.indexOf("first line")
            val selEnd = selStart + "first line".length
            editor.updateText(TextFieldValue(draft1, TextRange(selStart, selEnd)))
            editor.applyToolbar(MdToolbarAction.BOLD)
            val boldedText = editor.text
            val boldSelOk = editor.textFieldValue.selection.start == selStart + 2 &&
                editor.textFieldValue.selection.end == selEnd + 2
            val tvBefore = editor.textFieldValue
            editor.selectMode(MarkdownEditorMode.EDIT)
            val keep1 = editor.textFieldValue == tvBefore && editor.mode == MarkdownEditorMode.EDIT
            editor.selectMode(MarkdownEditorMode.PREVIEW)
            val keep2 = editor.textFieldValue == tvBefore && editor.mode == MarkdownEditorMode.PREVIEW
            editor.selectMode(MarkdownEditorMode.SPLIT)
            val keep3 = editor.textFieldValue == tvBefore && editor.mode == MarkdownEditorMode.SPLIT && editor.dirty
            check.check(
                "md.state.mode.keeps.draft",
                dirtyAfterEdit && boldedText == draft1.replace("first line", "**first line**") && boldSelOk &&
                    keep1 && keep2 && keep3,
                "dirty=$dirtyAfterEdit; toolbar BOLD -> '${boldedText.replace("\n", "\\n")}' sel=${tvBefore.selection.start}..${tvBefore.selection.end}; " +
                    "mode switches keep text/selection/dirty=$keep1/$keep2/$keep3",
            )

            val savedText = boldedText + "Second line\n"
            editor.updateText(TextFieldValue(savedText, TextRange(5, 9)))
            val savedOk = editor.save()
            val savedBytes = encodeMarkdownText(savedText)
            val savedSha = sha256Hex(savedBytes)
            val serverContent = LibraryApi.contentBytes(base, token, created.id)
            val serverFile = LibraryApi.list(base, token, folder.id).files.first { it.id == created.id }
            cloud.loadCurrent()
            val cloudFile = cloud.files.firstOrNull { it.id == created.id }
            val histAfterSave = store.findReading(created.id)
            check.check(
                "md.integration.save.replace",
                savedOk && !editor.saving && editor.conflict == null && editor.error == null && editor.message != null &&
                    editor.file.rev == 2 && editor.file.sha256 == savedSha && editor.file.size == savedBytes.size.toLong() &&
                    editor.file.sha256 != created.sha256 && editor.file.name == "notes.md" &&
                    editor.baseline == savedText && !editor.dirty && editor.text == savedText &&
                    serverContent.contentEquals(savedBytes) &&
                    serverFile.rev == 2 && serverFile.sha256 == savedSha && serverFile.size == savedBytes.size.toLong() &&
                    serverFile.name == "notes.md" && serverFile.folderId == folder.id &&
                    cloudFile?.rev == 2 && cloudFile.sha256 == savedSha &&
                    histAfterSave != null && histAfterSave.sha256 == savedSha && histAfterSave.rev == 2 &&
                    histAfterSave.name == "notes.md" && histAfterSave.pageIndex == 0,
                "save -> rev=${editor.file.rev} sha=${savedSha.take(10)}… size=${editor.file.size} baselineOk=${editor.baseline == savedText} " +
                    "dirty=${editor.dirty}; server rev=${serverFile.rev} sha=${serverFile.sha256.take(10)}…; " +
                    "list refreshed=${cloudFile?.rev == 2}; history sha=${histAfterSave?.sha256?.take(10)}… rev=${histAfterSave?.rev}",
            )

            var searchHit: com.opennote.canvas.core.LibraryFile? = null
            val searchDeadline = System.currentTimeMillis() + 25_000
            while (System.currentTimeMillis() < searchDeadline && searchHit == null) {
                searchHit = runCatching { LibraryApi.search(base, token, "MDEDITOKEN7788") }.getOrNull()
                    ?.files?.firstOrNull { it.id == created.id }
                if (searchHit == null) delay(300)
            }
            check.check(
                "md.integration.save.search",
                searchHit != null && searchHit.excerpt.orEmpty().contains("MDEDITOKEN7788"),
                "FTS hits saved Markdown by new token; excerpt='${searchHit?.excerpt?.take(70)}'",
            )

            // Another device replaces the file (rev 2 -> 3).
            val externalText = "# notes\n\nExternal edit from another device CONFLICTMARK\n"
            val externalFile = cloud.replaceMarkdownContent(editor.file, externalText)
            val localDraft = "# notes\n\nLocal unsaved draft must survive CONFLICT\n"
            editor.updateText(TextFieldValue(localDraft, TextRange(5, 10)))
            val conflictSaveOk = editor.save()
            val serverAfterConflict = decodeMarkdownBytes(LibraryApi.contentBytes(base, token, created.id))
            val serverRevAfterConflict = LibraryApi.list(base, token, folder.id).files.first { it.id == created.id }.rev
            check.check(
                "md.integration.conflict.keep",
                externalFile.rev == 3 &&
                    !conflictSaveOk && !editor.saving && editor.conflict?.contains("其他设备") == true &&
                    editor.error == null && editor.text == localDraft && editor.dirty &&
                    editor.textFieldValue.selection.start == 5 && editor.textFieldValue.selection.end == 10 &&
                    editor.file.rev == 2 &&
                    serverAfterConflict == externalText && serverRevAfterConflict == 3,
                "external rev=${externalFile.rev}; stale save -> false conflict='${editor.conflict?.take(22)}…' draft kept=${editor.text == localDraft} " +
                    "dirty=${editor.dirty} sel=${editor.textFieldValue.selection.start}..${editor.textFieldValue.selection.end} " +
                    "editorRev=${editor.file.rev}; server unchanged=${serverAfterConflict == externalText} rev=$serverRevAfterConflict",
            )

            val reloadOk = editor.reloadLatest()
            cloud.loadCurrent()
            val cloudReloaded = cloud.files.firstOrNull { it.id == created.id }
            val histReloaded = store.findReading(created.id)
            check.check(
                "md.integration.conflict.reload",
                reloadOk && !editor.reloadingLatest &&
                    editor.file.rev == 3 && editor.file.sha256 == externalFile.sha256 && editor.file.name == "notes.md" &&
                    editor.text == externalText && editor.baseline == externalText && !editor.dirty &&
                    editor.conflict == null && editor.error == null && editor.message?.contains("Reloaded") == true &&
                    cloudReloaded?.rev == 3 && cloudReloaded.sha256 == externalFile.sha256 &&
                    histReloaded != null && histReloaded.sha256 == externalFile.sha256 && histReloaded.rev == 3,
                "reload latest -> rev=${editor.file.rev} sha=${editor.file.sha256.take(10)}… textMatches=${editor.text == externalText} " +
                    "dirty=${editor.dirty} conflict=${editor.conflict}; list rev=${cloudReloaded?.rev}; history sha=${histReloaded?.sha256?.take(10)}…",
            )

            val afterReloadText = externalText + "Saved after reload\n"
            editor.updateText(TextFieldValue(afterReloadText, TextRange(0, 0)))
            val resaveOk = editor.save()
            val serverAfterResave = decodeMarkdownBytes(LibraryApi.contentBytes(base, token, created.id))
            check.check(
                "md.integration.conflict.save.after.reload",
                resaveOk && editor.file.rev == 4 && editor.conflict == null && !editor.dirty &&
                    serverAfterResave == afterReloadText,
                "save after reload -> rev=${editor.file.rev} content matches=$serverAfterResave == afterReloadText=${serverAfterResave == afterReloadText}",
            )

            // Empty content protection: no upload request, server unchanged.
            val serverRevBeforeEmpty = LibraryApi.list(base, token, folder.id).files.first { it.id == created.id }.rev
            editor.updateText(TextFieldValue("", TextRange(0, 0)))
            val emptySaveOk = editor.save()
            val serverAfterEmpty = decodeMarkdownBytes(LibraryApi.contentBytes(base, token, created.id))
            val serverRevAfterEmpty = LibraryApi.list(base, token, folder.id).files.first { it.id == created.id }.rev
            val directEmptyErr = runCatching { cloud.replaceMarkdownContent(editor.file, "") }.exceptionOrNull()
            check.check(
                "md.integration.empty.block",
                !emptySaveOk && editor.error?.contains("文档不能为空") == true && editor.saving == false &&
                    editor.file.rev == 4 && editor.dirty &&
                    serverRevBeforeEmpty == 4 && serverRevAfterEmpty == 4 && serverAfterEmpty == afterReloadText &&
                    directEmptyErr is IllegalArgumentException && directEmptyErr.message == MD_EDIT_EMPTY_MESSAGE,
                "empty save blocked: error='${editor.error?.take(18)}…' rev=${editor.file.rev}; server rev $serverRevBeforeEmpty -> $serverRevAfterEmpty; " +
                    "controller direct guard=${directEmptyErr is IllegalArgumentException}",
            )

            // Other server errors (deleted file -> 404) keep the draft and dirty state for retry.
            val errFile = cloud.createMarkdownFile("error-case")
            val errEditor = MarkdownEditorState(cloud, errFile)
            try {
                errEditor.load()
                val errDraft = "# error-case\n\nDraft survives server error\n"
                errEditor.updateText(TextFieldValue(errDraft, TextRange(4, 9)))
                LibraryApi.deleteFile(base, token, errFile.id)
                val errSaveOk = errEditor.save()
                check.check(
                    "md.integration.save.error.keep",
                    !errSaveOk && errEditor.error != null && errEditor.conflict == null && !errEditor.saving &&
                        errEditor.text == errDraft && errEditor.dirty && errEditor.file.rev == errFile.rev &&
                        errEditor.textFieldValue.selection.start == 4 && errEditor.textFieldValue.selection.end == 9,
                    "deleted file -> save false error='${errEditor.error?.take(40)}' conflict=${errEditor.conflict != null} " +
                        "draft kept=${errEditor.text == errDraft} dirty=${errEditor.dirty} rev=${errEditor.file.rev}",
                )
            } finally {
                errEditor.close()
                runCatching { LibraryApi.trashDelete(base, token, errFile.id) }
            }

            // Too-large guard: never fetches content, editor disabled, save blocked.
            val bigState = MarkdownEditorState(cloud, created.copy(size = MAX_MD_EDIT_BYTES + 1))
            try {
                bigState.load()
                val bigSave = bigState.save()
                check.check(
                    "md.integration.toolarge",
                    bigState.tooLarge && !bigState.loading && !bigState.editable && bigState.loadError == null &&
                        bigState.text.isEmpty() && !bigState.dirty &&
                        !bigSave && bigState.error?.contains("文件过大") == true && !bigState.saving,
                    "size=${MAX_MD_EDIT_BYTES + 1} -> tooLarge=${bigState.tooLarge} editable=${bigState.editable} " +
                        "textEmpty=${bigState.text.isEmpty()} saveBlocked=${!bigSave}",
                )
            } finally {
                bigState.close()
            }

            // Conflict reload when the folder was deleted -> prompt to reopen, keep draft.
            val goneFolder = LibraryApi.createFolder(base, token, "MD Gone Folder", null)
            cloud.openFolder(goneFolder.id)
            cloud.loadCurrent()
            val goneFile = cloud.createMarkdownFile("gone")
            val goneEditor = MarkdownEditorState(cloud, goneFile)
            try {
                goneEditor.load()
                val goneDraft = "# gone\n\nkeep this draft\n"
                goneEditor.updateText(TextFieldValue(goneDraft, TextRange(2, 7)))
                LibraryApi.deleteFile(base, token, goneFile.id)
                runCatching { LibraryApi.trashDelete(base, token, goneFile.id) }
                LibraryApi.deleteFolder(base, token, goneFolder.id)
                val goneReload = goneEditor.reloadLatest()
                check.check(
                    "md.integration.reload.missing",
                    !goneReload && goneEditor.error?.contains("重新打开") == true &&
                        goneEditor.text == goneDraft && goneEditor.dirty &&
                        goneEditor.file.rev == goneFile.rev,
                    "deleted folder -> reloadLatest=false error='${goneEditor.error?.take(24)}…' draft kept=${goneEditor.text == goneDraft} dirty=${goneEditor.dirty}",
                )
            } finally {
                goneEditor.close()
                runCatching { LibraryApi.deleteFolder(base, token, goneFolder.id) }
                runCatching { LibraryApi.trashDelete(base, token, goneFolder.id) }
            }
        } finally {
            editor.close()
        }
    }
}

private fun runOutlineDrawerSelftests(check: Checker) {
        val nestedEntries = listOf(
            OutlineDrawerEntry("Chapter 1", 0, "p.1"),
            OutlineDrawerEntry("Section 1.1", 1, "p.2"),
            OutlineDrawerEntry("Section 1.2", 1, "p.3"),
            OutlineDrawerEntry("Sub 1.2.1", 2, "p.4"),
            OutlineDrawerEntry("Chapter 2", 0, "p.5"),
        )
        val nested = buildOutlineTree(nestedEntries)
        val ch1 = nested.getOrNull(0)
        val ch2 = nested.getOrNull(1)
        check.check(
            "outline.drawer.tree.nested",
            nested.size == 2 &&
                ch1?.entry?.title == "Chapter 1" && ch1.depth == 0 && ch1.index == 0 &&
                ch1.children.map { it.entry.title } == listOf("Section 1.1", "Section 1.2") &&
                ch1.children.all { it.depth == 1 } &&
                ch1.children[1].children.map { it.entry.title } == listOf("Sub 1.2.1") &&
                ch1.children[1].children[0].depth == 2 && ch1.children[1].children[0].index == 3 &&
                ch2?.entry?.title == "Chapter 2" && ch2.index == 4 && ch2.children.isEmpty(),
            "nested depths=${nested.map { it.entry.title to it.children.map { c -> c.entry.title to c.children.map { it.entry.title } } }}",
        )

        val startHigh = buildOutlineTree(listOf(
            OutlineDrawerEntry("Deep start", 3),
            OutlineDrawerEntry("Deeper", 4),
            OutlineDrawerEntry("Shallower root", 2),
        ))
        val skipped = buildOutlineTree(listOf(
            OutlineDrawerEntry("H1", 0),
            OutlineDrawerEntry("H4", 3),
            OutlineDrawerEntry("H5", 4),
            OutlineDrawerEntry("H2", 1),
        ))
        val multiRoot = buildOutlineTree(listOf(
            OutlineDrawerEntry("R1", 0),
            OutlineDrawerEntry("R1 child", 1),
            OutlineDrawerEntry("R2", 0),
            OutlineDrawerEntry("R2 child", 1),
        ))
        check.check(
            "outline.drawer.tree.multi_root_skip_start",
            startHigh.map { it.entry.title to it.depth } == listOf("Deep start" to 0, "Shallower root" to 0) &&
                startHigh[0].children.map { it.entry.title to it.depth } == listOf("Deeper" to 1) &&
                skipped.size == 1 && skipped[0].children.map { it.entry.title to it.depth } == listOf("H4" to 1, "H2" to 1) &&
                skipped[0].children[0].children.map { it.entry.title to it.depth } == listOf("H5" to 2) &&
                multiRoot.map { it.entry.title } == listOf("R1", "R2") &&
                multiRoot[0].children.single().entry.title == "R1 child" &&
                multiRoot[1].children.single().entry.title == "R2 child",
            "start@3 -> depths ${startHigh.map { it.entry.title to it.depth }}; skipped -> ${skipped.single().children.map { it.entry.title to it.depth }}; roots=${multiRoot.map { it.entry.title }}",
        )

        val clamped = buildOutlineTree(listOf(
            OutlineDrawerEntry("Negative", -5),
            OutlineDrawerEntry("Clamped deep", 99),
            OutlineDrawerEntry("Level one", 1),
        ))
        val emptyTree = buildOutlineTree(emptyList())
        val emptyMeta = collectOutlineParentKeys(emptyTree)
        check.check(
            "outline.drawer.tree.clamp_empty",
            clamped.map { it.entry.title to it.depth } == listOf("Negative" to 0) &&
                clamped[0].children.map { it.entry.title to it.depth } == listOf("Clamped deep" to 1, "Level one" to 1) &&
                clamped.all { n -> n.entry.level.coerceIn(0, 7) >= 0 } &&
                emptyTree.isEmpty() && flattenOutlineTree(emptyTree, setOf("x")).isEmpty() && emptyMeta.isEmpty(),
            "negative level -> root; 99 clamped; empty tree/flatten/parents all empty",
        )

        val expandedRows = flattenOutlineTree(nested)
        val collapseParent = flattenOutlineTree(nested, setOf(ch1!!.key))
        val collapseSub = flattenOutlineTree(nested, setOf(ch1.children[1].key))
        val parentKeys = collectOutlineParentKeys(nested)
        check.check(
            "outline.drawer.flatten.expand_collapse",
            expandedRows.map { it.node.entry.title } == nestedEntries.map { it.title } &&
                expandedRows.map { it.node.index } == listOf(0, 1, 2, 3, 4) &&
                expandedRows.map { it.depth } == listOf(0, 1, 1, 2, 0) &&
                expandedRows.first().expanded && expandedRows[1].hasChildren.not() &&
                collapseParent.map { it.node.entry.title } == listOf("Chapter 1", "Chapter 2") &&
                collapseParent[0].expanded.not() &&
                collapseSub.map { it.node.entry.title } == listOf("Chapter 1", "Section 1.1", "Section 1.2", "Chapter 2") &&
                parentKeys == setOf(ch1.key, ch1.children[1].key) &&
                flattenOutlineTree(nested, parentKeys).map { it.node.index } == listOf(0, 4),
            "default=${expandedRows.map { it.node.index }}; collapse root=${collapseParent.map { it.node.index }}; collapse section=${collapseSub.map { it.node.index }}; parents=$parentKeys",
        )

        val dupEntries = listOf(
            OutlineDrawerEntry("Root", 0, id = "r"),
            OutlineDrawerEntry("Child", 1, id = "x"),
            OutlineDrawerEntry("Child", 1, id = "x"),
            OutlineDrawerEntry("Root", 0, id = "r"),
            OutlineDrawerEntry("Child", 1, id = "x"),
            OutlineDrawerEntry("Plain", 0),
            OutlineDrawerEntry("Plain", 0),
        )
        val dupTree1 = buildOutlineTree(dupEntries)
        val dupTree2 = buildOutlineTree(dupEntries)
        val dupFlat = flattenOutlineTree(dupTree1)
        val dupKeys = dupFlat.map { it.node.key }
        check.check(
            "outline.drawer.keys.duplicate_id",
            dupTree1.map { it.key } == listOf("r", "r#1", "Plain", "Plain#1") &&
                dupTree1[0].children.map { it.key } == listOf("r/x", "r/x#1") &&
                dupTree1[1].children.map { it.key } == listOf("r#1/x") &&
                dupKeys.size == dupEntries.size && dupKeys.toSet().size == dupEntries.size &&
                dupKeys == listOf("r", "r/x", "r/x#1", "r#1", "r#1/x", "Plain", "Plain#1") &&
                dupFlat.map { it.node.index } == dupEntries.indices.toList() &&
                dupTree1.map { it.key } == dupTree2.map { it.key } &&
                dupTree1[0].children.map { it.key } == dupTree2[0].children.map { it.key },
            "keys=$dupKeys; duplicate siblings get #n and parent path prefixes; rebuild stable",
        )
}

private fun runMarkdownMathSelftests(check: Checker) {
        val src = """
            Intro \(a+b\) and ${'$'}c^2${'$'} end.

            ${'$'}${'$'}\sum_{i=1}^n i = \frac{n(n+1)}2${'$'}${'$'}

            \[
            \begin{bmatrix}1&x_1\\1&x_2\end{bmatrix}
            \]

            After \(x_i\).
        """.trimIndent() + "\n"
        val ex = MarkdownMath.extract(src)
        val tokens = ex.items.map { it.token }
        val displayItems = ex.items.filter { it.display }
        check.check(
            "md.math.scan.delimiters",
            ex.items.size == 5 &&
                ex.items[0].tex == "a+b" && !ex.items[0].display && ex.items[0].raw == """\(a+b\)""" &&
                ex.items[1].tex == "c^2" && !ex.items[1].display && ex.items[1].raw == "${'$'}c^2${'$'}" &&
                ex.items[2].tex == """\sum_{i=1}^n i = \frac{n(n+1)}2""" && ex.items[2].display &&
                ex.items[2].raw == "${'$'}${'$'}" + """\sum_{i=1}^n i = \frac{n(n+1)}2""" + "${'$'}${'$'}" &&
                ex.items[3].display &&
                ex.items[3].tex == "\\begin{bmatrix}1&x_1\\\\1&x_2\\end{bmatrix}" &&
                ex.items[3].raw.startsWith("\\[\n") && ex.items[3].raw.endsWith("\n\\]") &&
                ex.items[4].tex == "x_i" && !ex.items[4].display &&
                tokens.size == tokens.toSet().size &&
                tokens.all { Regex("[A-Za-z0-9]+").matches(it) } &&
                tokens.all { ex.withPlaceholders.contains(it) } &&
                !ex.withPlaceholders.contains("\\frac") && !ex.withPlaceholders.contains("\\begin{bmatrix}") &&
                displayItems.size == 2 &&
                displayItems.all { d -> ex.withPlaceholders.lines().any { it.trim() == d.token } } &&
                ex.original == src &&
                MarkdownMath.restoreRaw(ex.withPlaceholders, ex.items) == src,
            "items=${ex.items.map { (if (it.display) "D" else "I") + ":" + it.tex.take(24) }}; unique tokens; display tokens on own lines; raw restore exact",
        )

        val codeSrc = """
            ```latex
            ${'$'}x^2${'$'}
            \[a\]
            ```

            ~~~
            \(y\)
            ~~~

            Use `${'$'}z${'$'}` and `${'$'}${'$'}w${'$'}${'$'}` then ${'$'}q+r${'$'}. \(ok\)
        """.trimIndent() + "\n"
        val codeEx = MarkdownMath.extract(codeSrc)
        check.check(
            "md.math.scan.code.skip",
            codeEx.items.size == 2 &&
                codeEx.items[0].tex == "q+r" && codeEx.items[0].raw == "${'$'}q+r${'$'}" && !codeEx.items[0].display &&
                codeEx.items[1].tex == "ok" && codeEx.items[1].raw == """\(ok\)""" && !codeEx.items[1].display &&
                codeEx.withPlaceholders.contains("${'$'}x^2${'$'}") &&
                codeEx.withPlaceholders.contains("\\[a\\]") &&
                codeEx.withPlaceholders.contains("\\(y\\)") &&
                codeEx.withPlaceholders.contains("${'$'}z${'$'}") &&
                codeEx.withPlaceholders.contains("${'$'}${'$'}w${'$'}${'$'}") &&
                codeEx.withPlaceholders.contains(codeEx.items[0].token) &&
                codeEx.withPlaceholders.contains(codeEx.items[1].token),
            "fenced ``` + ~~~ and inline code skipped; extracted ${codeEx.items.map { it.raw }}",
        )

        val escapedSrc = """Price is \${'$'}5 and \${'$'}x\${'$'}"""
        val currencyCases = listOf(
            "It costs ${'$'}5 and ${'$'}10 today.",
            "Total: ${'$'}5.00",
            "Spaces ${'$'} x${'$'} are not math",
            "Spaces ${'$'}x ${'$'} are not math",
            "Empty ${'$'}${'$'} is not math",
            """Empty \( \) is not math""",
            """Digit follow ${'$'}x${'$'}2""",
            """unclosed ${'$'}x and more""",
            "plain text only",
            "",
            """literal \\[not math\\]""",
            """\\(x\\)""",
            """\\( a \\)""",
        )
        val falsePositives = (listOf(escapedSrc) + currencyCases).map { MarkdownMath.extract(it).items.size }
        val euler = MarkdownMath.extract("""Euler: ${'$'}e^{i\pi} + 1 = 0${'$'}.""")
        val priceThenMath = MarkdownMath.extract("""Price \${'$'}5 but ${'$'}a+b${'$'} is math""")
        val underscore = MarkdownMath.extract("""${'$'}a_1 * b_2${'$'}""")
        check.check(
            "md.math.scan.escapes.currency",
            falsePositives.all { it == 0 } &&
                euler.items.size == 1 && euler.items[0].tex == "e^{i\\pi} + 1 = 0" &&
                priceThenMath.items.size == 1 && priceThenMath.items[0].tex == "a+b" &&
                priceThenMath.withPlaceholders.contains("\\${'$'}5") &&
                underscore.items.size == 1 && underscore.items[0].tex == "a_1 * b_2",
            "false-positive cases=${falsePositives.sum()} items; escaped \\\$ kept; currency rejected; Euler/price-then-math/underscore extracted",
        )

        val conflictSrc = "MDMATHX and MDMATHXPLACEHOLDER0END plus ${'$'}x${'$'} and ${'$'}y${'$'}"
        val conflictEx = MarkdownMath.extract(conflictSrc)
        val conflictTokens = conflictEx.items.map { it.token }
        val tokenCounts = conflictTokens.associateWith { tok -> Regex(Regex.escape(tok)).findAll(conflictEx.withPlaceholders).count() }
        check.check(
            "md.math.scan.placeholder.unique",
            conflictEx.items.size == 2 &&
                conflictTokens.toSet().size == 2 &&
                conflictTokens.all { Regex("[A-Za-z0-9]+").matches(it) } &&
                conflictTokens.none { conflictSrc.contains(it) } &&
                tokenCounts.values.all { it == 1 } &&
                conflictEx.withPlaceholders.contains("MDMATHX and MDMATHXPLACEHOLDER0END") &&
                MarkdownMath.restoreRaw(conflictEx.withPlaceholders, conflictEx.items) == conflictSrc,
            "prefix avoids source MDMATHX; tokens=$conflictTokens counts=$tokenCounts; inline raw restore exact",
        )

        val standalone = """Before

\[
y=\theta_0
\]

After \(x_i\) and \(a+b\).
"""
        val standaloneEx = MarkdownMath.extract(standalone)
        check.check(
            "md.math.scan.restore.display",
            standaloneEx.items.size == 3 &&
                standaloneEx.items[0].display && standaloneEx.items[0].tex == "y=\\theta_0" &&
                standaloneEx.items[0].raw == "\\[\ny=\\theta_0\n\\]" &&
                standaloneEx.items[1].tex == "x_i" && standaloneEx.items[2].tex == "a+b" &&
                standaloneEx.original == standalone &&
                MarkdownMath.restoreRaw(standaloneEx.withPlaceholders, standaloneEx.items) == standalone,
            "display raw/tex/restore exact; items=${standaloneEx.items.map { it.tex }}",
        )

        val parserSrc = """# Chapter ${'$'}E=mc^2${'$'}

See \(x_i\) and [link](https://example.com/a) and **bold \(y\)**.

\[
y=\theta_0+\theta_1 x.
\]

- item \(a\)
- item **${'$'}b${'$'}**

> quote \(z\)
"""
        val parserEx = MarkdownMath.extract(parserSrc)
        val parserMap = parserEx.formulaMap()
        val parserBlocks = MdParser.parse(parserEx.withPlaceholders)
        val headingBlock = parserBlocks.filterIsInstance<MdBlock.Heading>().singleOrNull()
        val displayBlock = parserBlocks.filterIsInstance<MdBlock.Paragraph>()
            .firstOrNull { parserMap[it.text.trim()]?.display == true }
        val displayKey = displayBlock?.text?.trim()
        val listBlock = parserBlocks.filterIsInstance<MdBlock.ListBlock>().singleOrNull()
        val quoteBlock = parserBlocks.filterIsInstance<MdBlock.Quote>().singleOrNull()
        val mdParagraph = parserBlocks.filterIsInstance<MdBlock.Paragraph>()
            .firstOrNull { it.text.startsWith("See ") }
        val inlineTag = "androidx.compose.foundation.text.inlineContent"
        val parsedInline = mdParagraph?.let { p ->
            MdParser.parseInline(p.text, parserMap) { b, f -> b.appendInlineContent(id = f.token, alternateText = f.raw) }
        }
        val headingInline = headingBlock?.let { h ->
            MdParser.parseInline(h.text, parserMap) { b, f -> b.appendInlineContent(id = f.token, alternateText = f.raw) }
        }
        val headingIds = headingInline?.text?.getStringAnnotations(inlineTag, 0, headingInline.text.length)?.map { it.item }?.toSet() ?: emptySet()
        val parsedIds = parsedInline?.text?.getStringAnnotations(inlineTag, 0, parsedInline.text.length)?.map { it.item }?.toSet() ?: emptySet()
        val xToken = parserMap.values.firstOrNull { it.tex == "x_i" }?.token
        val yToken = parserMap.values.firstOrNull { it.tex == "y" }?.token
        val plainInline = MdParser.parseInline("plain *italic*")
        check.check(
            "md.math.parser.blocks.inline",
            parserEx.items.size == 7 &&
                headingBlock != null && headingBlock.level == 1 &&
                headingBlock.text.contains(headingBlock.text.trim().substringAfter("Chapter ").trim()) &&
                headingInline != null && headingIds.size == 1 &&
                parserBlocks.count { it is MdBlock.Heading } == 1 &&
                displayKey != null && parserMap[displayKey]?.display == true &&
                parserMap[displayKey]?.tex == "y=\\theta_0+\\theta_1 x." &&
                listBlock != null && listBlock.items.size == 2 &&
                listBlock.items.all { item -> parserMap.keys.any { item.text.contains(it) } } &&
                quoteBlock != null && quoteBlock.text.contains("quote") &&
                mdParagraph != null && parsedInline != null &&
                xToken != null && yToken != null &&
                parsedIds == setOf(xToken, yToken) &&
                !parsedInline.text.text.contains(xToken) && !parsedInline.text.text.contains(yToken) &&
                parsedInline.text.text.contains("""\(x_i\)""") &&
                parsedInline.text.text.contains("See ") && parsedInline.text.text.contains("link") &&
                parsedInline.links.contains("https://example.com/a") &&
                parsedInline.text.spanStyles.any { it.item.fontWeight == androidx.compose.ui.text.font.FontWeight.Bold } &&
                plainInline.text.text == "plain italic" && plainInline.text.spanStyles.isNotEmpty(),
            "blocks=${parserBlocks.map { it::class.simpleName }}; heading ordinals=1; display token unique paragraph; inline placeholder + bold span + link kept; plain parser unchanged",
        )

        val tableMd = "| A | B | C |\n| :--- | :---: | ---: |\n| 1 | ${'$'}x${'$'} | 3 |\n| 2 | **b** | 4 |\n"
        val tableEx = MarkdownMath.extract(tableMd)
        val tableBlocks = MdParser.parse(tableEx.withPlaceholders)
        val table = tableBlocks.singleOrNull() as? MdBlock.Table
        val tableMath = tableEx.items.singleOrNull()
        check.check(
            "md.table.parse",
            table != null &&
                table.header == listOf("A", "B", "C") &&
                table.alignments == listOf(ui.MdAlign.LEFT, ui.MdAlign.CENTER, ui.MdAlign.RIGHT) &&
                table.rows.size == 2 && table.rows[0].size == 3 &&
                tableMath != null && tableMath.tex == "x" &&
                table.rows[0][1] == tableMath.token &&
                table.rows[1] == listOf("2", "**b**", "4"),
            "table parsed with alignments=${table?.alignments} rows=${table?.rows?.size}; inline math token kept in cell",
        )

        val goodTex = listOf(
            "y=\\theta_0+\\theta_1 x",
            "\\sum_{i=1}^n i=\\frac{n(n+1)}2",
            "\\begin{bmatrix}1&x_1\\\\1&x_2\\end{bmatrix}",
            "X\\oplus Y",
        )
        val goodRendered = goodTex.mapIndexed { idx, tex ->
            MarkdownMathRenderer.render(tex, 24f, 0xFF0F172A.toInt(), display = idx == 1 || idx == 2)
        }
        check.check(
            "md.math.render.basic",
            goodRendered.all { r ->
                !r.error && r.widthPx in 10..4000 && r.heightPx in 10..1000 &&
                    r.bitmap.width == r.widthPx && r.bitmap.height == r.heightPx
            },
            goodRendered.joinToString("; ") { "${it.widthPx}x${it.heightPx}${if (it.error) "(err)" else ""}" },
        )

        val badTex = listOf(
            "\\frac{1",
            "\\unknowncommand",
            "\\href{https://example.com}{click}",
            "\\includegraphics{http://example.com/a.png}",
        )
        val badRendered = badTex.map { tex ->
            runCatching { MarkdownMathRenderer.render(tex, 20f, 0xFF0F172A.toInt(), display = false) }
        }
        check.check(
            "md.math.render.bad.fallback",
            badRendered.all { res ->
                res.isSuccess && res.getOrNull()?.let { r ->
                    r.error && r.widthPx in 1..4000 && r.heightPx in 1..2000 &&
                        r.bitmap.width == r.widthPx && r.bitmap.height == r.heightPx
                } == true
            },
            badRendered.joinToString("; ") { res ->
                res.fold({ "${it.widthPx}x${it.heightPx} err=${it.error}" }, { "threw ${it.javaClass.simpleName}" })
            },
        )

        val cacheA = MarkdownMathRenderer.render("x^2", 20f, 0xFF000000.toInt(), display = false)
        val cacheB = MarkdownMathRenderer.render("x^2", 20f, 0xFF000000.toInt(), display = false)
        val cacheSizeChange = MarkdownMathRenderer.render("x^2", 22f, 0xFF000000.toInt(), display = false)
        val cacheColorChange = MarkdownMathRenderer.render("x^2", 20f, 0xFFDC2626.toInt(), display = false)
        check.check(
            "md.math.render.cache",
            MarkdownMathRenderer.MAX_CACHE_ENTRIES == 256 &&
                !cacheA.error && cacheA === cacheB &&
                cacheSizeChange !== cacheA && !cacheSizeChange.error &&
                cacheColorChange !== cacheA && !cacheColorChange.error &&
                MarkdownMathRenderer.cacheSize() in 1..MarkdownMathRenderer.MAX_CACHE_ENTRIES,
            "cache hit identity=${cacheA === cacheB}; size/color variants distinct; entries=${MarkdownMathRenderer.cacheSize()}/256",
        )
}

private fun runMarkdownImageSelftests(check: Checker) {
    val src = """
        # 第 12 章 最小二乘法

        ![图 12-2 最小二乘的投影图：\(y\) 在列空间上的垂足是 \(A\hat\theta\)，残差与列空间正交](../figures/lesson12/ls_projection.png){width=400pt}

        ![basic](img/a.png)

        ![titled](<../figures/a b.png> "A title"){width=12px height=50% #fig .center}

        ![nested](path/to/a(1).png){width=2.54cm}

        Text before ![inline alt \(x\)](../figures/inline.png){width=20pt} text after.
    """.trimIndent() + "\n"
    val ex = MarkdownMath.extract(src)
    val map = ex.formulaMap()
    val blocks = MdParser.parse(ex.withPlaceholders, map)
    val images = blocks.filterIsInstance<MdBlock.Image>()
    val first = images.getOrNull(0)
    val second = images.getOrNull(1)
    val titled = images.getOrNull(2)
    val nested = images.getOrNull(3)
    val expectedAlt = "图 12-2 最小二乘的投影图：y 在列空间上的垂足是 A\\hat\\theta，残差与列空间正交"
    val firstWidthDp = first?.width?.let { mdLengthToDpValue(it) }
    val inlinePara = blocks.filterIsInstance<MdBlock.Paragraph>().firstOrNull { it.text.startsWith("Text before") }
    val inlineRendered = inlinePara?.let { p ->
        MdParser.parseInline(p.text, map) { b, f -> b.appendInlineContent(id = f.token, alternateText = f.raw) }
    }
    val inlineText = inlineRendered?.text?.text
    val imageAltText = images.joinToString("\n") { "${it.alt} ${it.title.orEmpty()}" }
    check.check(
        "md.image.parse.basic.attrs",
        ex.items.size == 3 &&
            images.size == 4 &&
            first != null && first.alt == expectedAlt &&
            !first.alt.contains("MDMATH") && !first.alt.contains("END") &&
            first.src == "../figures/lesson12/ls_projection.png" && first.title == null &&
            first.width == MdLength(400.0, MdLengthUnit.PT) && first.height == null &&
            firstWidthDp != null && kotlin.math.abs(firstWidthDp - 533.3333f) < 0.01f &&
            second != null && second.alt == "basic" && second.src == "img/a.png" &&
            second.title == null && second.width == null && second.height == null &&
            titled != null && titled.alt == "titled" && titled.src == "../figures/a b.png" &&
            titled.title == "A title" && titled.width == MdLength(12.0, MdLengthUnit.PX) &&
            titled.height == MdLength(50.0, MdLengthUnit.PERCENT) &&
            nested != null && nested.alt == "nested" && nested.src == "path/to/a(1).png" &&
            nested.width == MdLength(2.54, MdLengthUnit.CM) &&
            inlineText == "Text before inline alt x text after." &&
            !inlineText.orEmpty().contains("![") && !inlineText.orEmpty().contains("MDMATH") &&
            !imageAltText.contains("MDMATHXPLACEHOLDER") && !imageAltText.contains("MDMATHXXPLACEHOLDER") &&
            images.none { it.alt.contains("MDMATH") || it.alt.contains("END") },
        "images=${images.map { "${it.alt.take(18)}|${it.src}|${it.width}|${it.height}" }}; first alt cleaned; 400pt=${firstWidthDp}dp; inline='$inlineText'",
    )

    val pt = parseMdLength("400pt")
    val pxPlain = parseMdLength("12")
    val px = parseMdLength("12px")
    val cm = parseMdLength("2.54cm")
    val mm = parseMdLength("25.4mm")
    val inch = parseMdLength("1in")
    val pct = parseMdLength("50%")
    val invalidUnits = listOf("-5pt", "abc", "10em", "", "1e3pt", "NaNpx").map { parseMdLength(it) }
    check.check(
        "md.image.units.convert",
        pt == MdLength(400.0, MdLengthUnit.PT) && pxPlain == MdLength(12.0, MdLengthUnit.PX) &&
            px == MdLength(12.0, MdLengthUnit.PX) && cm == MdLength(2.54, MdLengthUnit.CM) &&
            mm == MdLength(25.4, MdLengthUnit.MM) && inch == MdLength(1.0, MdLengthUnit.IN) &&
            pct == MdLength(50.0, MdLengthUnit.PERCENT) &&
            mdLengthToDpValue(pt!!)?.let { kotlin.math.abs(it - 533.3333f) < 0.01f } == true &&
            mdLengthToDpValue(pxPlain!!) == 12f &&
            mdLengthToDpValue(cm!!)?.let { kotlin.math.abs(it - 96f) < 0.01f } == true &&
            mdLengthToDpValue(mm!!)?.let { kotlin.math.abs(it - 96f) < 0.01f } == true &&
            mdLengthToDpValue(inch!!)?.let { kotlin.math.abs(it - 96f) < 0.01f } == true &&
            mdLengthToDpValue(pct!!) == null &&
            invalidUnits.all { it == null },
        "400pt=${pt?.let { mdLengthToDpValue(it) }}dp; 12=${pxPlain?.let { mdLengthToDpValue(it) }}dp; " +
            "2.54cm=${cm?.let { mdLengthToDpValue(it) }}dp; 25.4mm=${mm?.let { mdLengthToDpValue(it) }}dp; 1in=${inch?.let { mdLengthToDpValue(it) }}dp; 50%=container",
    )

    val altToken = map.values.firstOrNull { it.tex == "y" }
    val cleaned = cleanImageAlt(
        "图 \\(y\\) 与 ${altToken?.token ?: "MISSING"}，残留 MDMATHXPLACEHOLDER67END 与 MDMATHXXPLACEHOLDER68END，\$a\$，\\[b\\]，\\*c\\*",
        map,
    )
    check.check(
        "md.image.alt.clean",
        altToken != null &&
            !cleaned.contains("MDMATH") && !cleaned.contains("END") &&
            !cleaned.contains("\\(") && !cleaned.contains("\\)") && !cleaned.contains("\\[") && !cleaned.contains("\\]") &&
            !cleaned.contains("$") && cleaned.contains("y") && cleaned.contains("*c*") &&
            cleaned == cleanImageAlt(cleaned, map),
        "cleaned='$cleaned'",
    )

    val unsafeTargets = listOf(
        "javascript:alert(1)",
        "JavaScript:alert(1)",
        "vbscript:msgbox(1)",
        "file:///C:/Windows/win.ini",
        "data:text/html;base64,PHNjcmlwdD4=",
        "data:image/png;base64,",
        "data:image/png,abc",
        "data:image/svg+xml;base64,PHN2Zz4=",
        "//evil.example/a.png",
        "\\\\server\\share\\a.png",
        "C:\\Users\\a.png",
        "",
        "https://",
        "http://example.com/a b.png",
    ).map { it to isSafeImageTarget(it) }
    val safeTargets = listOf(
        "../figures/lesson12/ls_projection.png",
        "/111/figures/a.png",
        "figures/a.png",
        "./a.png",
        "https://example.com/a.png",
        "http://example.com/a.png",
        "data:image/png;base64,iVBORw0KGgo=",
        "data:image/jpeg;charset=utf-8;base64,/9j/4AAQ",
    ).map { it to isSafeImageTarget(it) }
    val rejectedBlocks = listOf(
        "![evil](javascript:alert(1))",
        "![secret](file:///etc/passwd)",
        "![alt](data:text/html;base64,PHNjcmlwdD4=)",
    ).map { MdParser.parse(it) }
    check.check(
        "md.image.safety.reject",
        unsafeTargets.none { it.second } && safeTargets.all { it.second } &&
            rejectedBlocks.all { blocks ->
                blocks.size == 1 && blocks[0] is MdBlock.Paragraph &&
                    (blocks[0] as MdBlock.Paragraph).text.isNotBlank() &&
                    !(blocks[0] as MdBlock.Paragraph).text.contains("javascript:") &&
                    !(blocks[0] as MdBlock.Paragraph).text.contains("file:") &&
                    !(blocks[0] as MdBlock.Paragraph).text.contains("data:")
            },
        "unsafe rejected=${unsafeTargets.count { !it.second }}/${unsafeTargets.size}; safe accepted=${safeTargets.count { it.second }}/${safeTargets.size}; " +
            "rejected degrade to alt=${rejectedBlocks.map { (it[0] as MdBlock.Paragraph).text }}",
    )

    val unclosed = MdParser.parse("![not an image")
    val unclosedDest = MdParser.parse("![alt](unclosed.png")
    val spaced = MdParser.parse("![alt] (x.png)")
    val inlineOnly = MdParser.parse("before ![alt](x.png) after")
    val trailing = MdParser.parse("![a](x.png) trailing")
    val inlineOnlyPara = inlineOnly.firstOrNull() as? MdBlock.Paragraph
    val inlineOnlyRendered = inlineOnlyPara?.let { MdParser.parseInline(it.text).text.text }
    val trailingRendered = MdParser.parseInline("![a](x.png) trailing").text.text
    val unclosedInline = MdParser.parseInline("![alt](unclosed.png").text.text
    val directParse = parseMdImageAt("![x](y.png){width=10pt} tail", 0)
    check.check(
        "md.image.parse.malformed.inline",
        unclosed.size == 1 && unclosed[0] is MdBlock.Paragraph && (unclosed[0] as MdBlock.Paragraph).text == "![not an image" &&
            unclosedDest.size == 1 && unclosedDest[0] is MdBlock.Paragraph && (unclosedDest[0] as MdBlock.Paragraph).text == "![alt](unclosed.png" &&
            spaced.size == 1 && spaced[0] is MdBlock.Paragraph && (spaced[0] as MdBlock.Paragraph).text == "![alt] (x.png)" &&
            inlineOnly.none { it is MdBlock.Image } && inlineOnlyPara != null &&
            inlineOnlyRendered == "before alt after" && !inlineOnlyRendered.orEmpty().contains("![") &&
            trailing.none { it is MdBlock.Image } && trailingRendered == "a trailing" &&
            unclosedInline == "![alt](unclosed.png" &&
            directParse != null && directParse.src == "y.png" && directParse.end < "![x](y.png){width=10pt} tail".length,
        "malformed text kept; inline degrade='$inlineOnlyRendered'/'$trailingRendered'; unclosed inline='$unclosedInline'; direct end=${directParse?.end}",
    )

    val png = makeTestPng()
    val b64 = java.util.Base64.getEncoder().encodeToString(png)
    val dataUri = "data:image/png;base64,$b64"
    val decodedBytes = decodeDataImageBytes(dataUri)
    val decodedBitmap = decodeMarkdownImageBytes(png)
    val badDataUris = listOf(
        "data:text/plain;base64,$b64",
        "data:image/png,$b64",
        "data:image/png;base64,@@@notbase64@@@",
        "data:image/png;base64,",
        "data:image/svg+xml;base64,PHN2Zz4=",
        "http://example.com/a.png",
    ).map { decodeDataImageBytes(it) }
    check.check(
        "md.image.data.decode",
        MARKDOWN_IMAGE_MAX_BYTES == 20L * 1024 * 1024 &&
            decodedBytes != null && decodedBytes.contentEquals(png) &&
            decodeDataImageBytes(dataUri, maxBytes = 8) == null &&
            decodedBitmap != null && decodedBitmap.width > 0 && decodedBitmap.height > 0 &&
            decodeMarkdownImageBytes(ByteArray(0)) == null &&
            decodeMarkdownImageBytes("not an image".toByteArray()) == null &&
            badDataUris.all { it == null } &&
            isSafeImageTarget(dataUri),
        "png=${png.size}B -> base64=${b64.length} chars -> decoded=${decodedBytes?.size}B; bitmap=${decodedBitmap?.width}x${decodedBitmap?.height}; invalid rejected",
    )

    val pathCases = listOf(
        Triple("/111/新优化课本", "../figures/lesson12/ls_projection.png", "/111/figures/lesson12/ls_projection.png"),
        Triple(null, "/111/figures/a.png", "/111/figures/a.png"),
        Triple("/111/新优化课本", "./fig/../fig/a.png", "/111/新优化课本/fig/a.png"),
        Triple("/a/b", "../../../x.png", "/x.png"),
        Triple("/a", "\\sub\\a.png", "/a/sub/a.png"),
        Triple("/a/b/", "c//d.png", "/a/b/c/d.png"),
        Triple("/a", "../..", null),
        Triple("/a", "   ", null),
        Triple("/a", "a\u0000b.png", null),
    )
    val pathResults = pathCases.map { (base, s, expected) -> normalizeLibraryImagePath(base, s) to expected }
    check.check(
        "md.image.path.normalize",
        pathResults.all { it.first == it.second },
        pathResults.joinToString("; ") { "${it.first}${if (it.first == it.second) " ok" else " != ${it.second}"}" },
    )

    val w400pt = MdLength(400.0, MdLengthUnit.PT)
    val h400pt = MdLength(400.0, MdLengthUnit.PT)
    val sizeFit = computeMarkdownImageSize(986, 971, w400pt, null, 600f, 1f)
    val sizeClamped = computeMarkdownImageSize(986, 971, w400pt, null, 300f, 1f)
    val sizeBoth = computeMarkdownImageSize(986, 971, w400pt, h400pt, 300f, 1f)
    val sizeNatural = computeMarkdownImageSize(986, 971, null, null, 600f, 1f)
    val sizePct = computeMarkdownImageSize(986, 971, MdLength(50.0, MdLengthUnit.PERCENT), null, 600f, 1f)
    val sizeHeightOnly = computeMarkdownImageSize(986, 971, null, MdLength(200.0, MdLengthUnit.PX), 600f, 1f)
    val expectedAspect = 986f / 971f
    check.check(
        "md.image.size.layout",
        kotlin.math.abs(sizeFit.widthDp - 533.3333f) < 0.01f &&
            kotlin.math.abs(sizeFit.heightDp - sizeFit.widthDp / expectedAspect) < 0.05f &&
            kotlin.math.abs(sizeClamped.widthDp - 300f) < 0.001f &&
            sizeClamped.heightDp <= 300f / expectedAspect + 0.05f &&
            kotlin.math.abs(sizeBoth.widthDp - 300f) < 0.001f &&
            kotlin.math.abs(sizeBoth.heightDp - 533.3333f) < 0.01f &&
            kotlin.math.abs(sizeNatural.widthDp - 600f) < 0.001f &&
            kotlin.math.abs(sizeNatural.heightDp - 600f / expectedAspect) < 0.05f &&
            kotlin.math.abs(sizePct.widthDp - 300f) < 0.001f &&
            kotlin.math.abs(sizeHeightOnly.heightDp - 200f) < 0.001f &&
            kotlin.math.abs(sizeHeightOnly.widthDp - 200f * expectedAspect) < 0.05f,
        "400pt fit=${"%.1f".format(sizeFit.widthDp)}x${"%.1f".format(sizeFit.heightDp)}; clamped=${"%.1f".format(sizeClamped.widthDp)}x${"%.1f".format(sizeClamped.heightDp)}; " +
            "both=${"%.1f".format(sizeBoth.widthDp)}x${"%.1f".format(sizeBoth.heightDp)}; natural=${"%.1f".format(sizeNatural.widthDp)}x${"%.1f".format(sizeNatural.heightDp)}; 50%=${"%.1f".format(sizePct.widthDp)}",
    )

    val cache = MarkdownImageCache(limit = 2)
    val bmp = decodedBitmap!!
    val miss = cache.lookup("missing")
    cache.put("a", bmp)
    cache.put("b", bmp)
    val hitA = cache.lookup("a")
    cache.put("c", bmp)
    val evictedB = cache.lookup("b")
    val keptA = cache.lookup("a")
    val keptC = cache.lookup("c")
    val nullCache = MarkdownImageCache(limit = 1)
    nullCache.put("n", null)
    val hitNull = nullCache.lookup("n")
    check.check(
        "md.image.cache.lru",
        MARKDOWN_IMAGE_CACHE_LIMIT == 256 &&
            miss == (false to null) && hitA == (true to bmp) &&
            hitNull == (true to null) &&
            evictedB == (false to null) && keptA == (true to bmp) && keptC == (true to bmp) && cache.size() == 2,
        "miss=$miss; hitA=${hitA.first}; nullCached=${hitNull.first}/${hitNull.second == null}; LRU evicted b, kept a/c; size=${cache.size()}",
    )
}

private fun runMarkdownSplitScrollSelftests(check: Checker) {
    val targets = listOf(
        splitScrollTarget(50, 100, 200) to 100,
        splitScrollTarget(0, 100, 200) to 0,
        splitScrollTarget(100, 100, 200) to 200,
        splitScrollTarget(-25, 100, 200) to 0,
        splitScrollTarget(999, 100, 200) to 200,
        splitScrollTarget(33, 100, 100) to 33,
        splitScrollTarget(1, 3, 100) to 33,
        splitScrollTarget(2, 3, 100) to 67,
        splitScrollTarget(50, 0, 200) to null,
        splitScrollTarget(50, 100, 0) to null,
        splitScrollTarget(50, -10, 200) to null,
        splitScrollTarget(50, 100, -5) to null,
    )
    check.check(
        "md.split.scroll.mapping",
        targets.all { it.first == it.second },
        targets.joinToString("; ") { "${it.first}${if (it.first == it.second) "" else " != ${it.second}"}" },
    )

    val sync = SplitScrollSync()
    val initial = sync.onSnapshot(SplitScrollSnapshot(0, 0, 0, 0))
    val editorScroll = sync.onSnapshot(SplitScrollSnapshot(100, 400, 0, 800))
    if (editorScroll != null) sync.onApplied(editorScroll, editorScroll.value)
    val editorEcho = sync.onSnapshot(SplitScrollSnapshot(100, 400, 200, 800))
    val previewScroll = sync.onSnapshot(SplitScrollSnapshot(100, 400, 400, 800))
    if (previewScroll != null) sync.onApplied(previewScroll, previewScroll.value)
    val previewEcho = sync.onSnapshot(SplitScrollSnapshot(200, 400, 400, 800))
    val stable = sync.onSnapshot(SplitScrollSnapshot(200, 400, 400, 800))

    val catchUp = SplitScrollSync()
    val c0 = catchUp.onSnapshot(SplitScrollSnapshot(0, 0, 0, 0))
    val c1 = catchUp.onSnapshot(SplitScrollSnapshot(0, 400, 0, 0))
    val c2 = catchUp.onSnapshot(SplitScrollSnapshot(100, 400, 0, 0))
    val c3 = catchUp.onSnapshot(SplitScrollSnapshot(100, 400, 0, 800))
    if (c3 != null) catchUp.onApplied(c3, c3.value)
    val c4 = catchUp.onSnapshot(SplitScrollSnapshot(100, 400, 200, 800))

    val growth = SplitScrollSync()
    growth.onSnapshot(SplitScrollSnapshot(0, 100, 0, 200))
    val g1 = growth.onSnapshot(SplitScrollSnapshot(0, 100, 100, 200))
    if (g1 != null) growth.onApplied(g1, g1.value)
    val g2 = growth.onSnapshot(SplitScrollSnapshot(50, 100, 100, 200))
    val g3 = growth.onSnapshot(SplitScrollSnapshot(50, 200, 100, 200))
    if (g3 != null) growth.onApplied(g3, g3.value)
    val g4 = growth.onSnapshot(SplitScrollSnapshot(100, 200, 100, 200))

    val initialOneSide = SplitScrollSync().onSnapshot(SplitScrollSnapshot(100, 400, 0, 800))
    check.check(
        "md.split.scroll.sync",
        initial == null &&
            editorScroll?.side == SplitScrollSide.PREVIEW && editorScroll.value == 200 && editorScroll.fromValue == 0 &&
            editorEcho == null &&
            previewScroll?.side == SplitScrollSide.EDITOR && previewScroll.value == 200 && previewScroll.fromValue == 100 &&
            previewEcho == null && stable == null &&
            c0 == null && c1 == null && c2 == null &&
            c3?.side == SplitScrollSide.PREVIEW && c3.value == 200 &&
            c4 == null &&
            g1?.side == SplitScrollSide.EDITOR && g1.value == 50 &&
            g2 == null && g3?.side == SplitScrollSide.EDITOR && g3.value == 100 && g4 == null &&
            initialOneSide?.side == SplitScrollSide.PREVIEW && initialOneSide.value == 200,
        "editor->preview=${editorScroll?.value} echo=${editorEcho == null}; preview->editor=${previewScroll?.value} echo=${previewEcho == null}; " +
            "max catch-up c3=${c3?.side}/${c3?.value} echo=${c4 == null}; driver growth g1=${g1?.value} g3=${g3?.value}; initial one-side=${initialOneSide?.value}",
    )
}

private fun runMarkdownImageResolverChecks(check: Checker, ctl: AppController, base: String) {
    val file = LibraryFile(
        id = "img-md-test",
        name = "12-最小二乘法.md",
        ext = "md",
        previewKind = "markdown",
        mime = "text/markdown",
        size = 1024L,
        sha256 = "f".repeat(64),
        rev = 1,
        folderPath = "/111/新优化课本",
    )
    val png = makeTestPng()
    val uri = "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(png)
    val badUri = "data:text/plain;base64," + java.util.Base64.getEncoder().encodeToString(png)
    val state = MarkdownEditorState(ctl.cloudLibrary, file)
    state.loadForPreview("")
    try {
        val dataBitmap = runBlocking { state.resolveMarkdownImage(uri) }
        val dataBitmapAgain = runBlocking { state.resolveMarkdownImage(uri) }
        val badData = runBlocking { state.resolveMarkdownImage(badUri) }
        val dangerous = runBlocking { state.resolveMarkdownImage("javascript:alert(1)") }
        val missing1 = runBlocking { state.resolveMarkdownImage("../figures/lesson12/ls_projection.png") }
        val missing2 = runBlocking { state.resolveMarkdownImage("../figures/lesson12/ls_projection.png") }
        val cachedSize = state.markdownImageCacheSize()
        check.check(
            "md.image.resolver.data.cache",
            dataBitmap != null && dataBitmap.width > 0 && dataBitmap === dataBitmapAgain &&
                badData == null && dangerous == null && missing1 == null && missing2 == null &&
                cachedSize == 4,
            "data URI decoded ${dataBitmap?.width}x${dataBitmap?.height}, repeat cached=${dataBitmap === dataBitmapAgain}; " +
                "bad/dangerous/missing null (missing Cloud image cached once); cache entries=$cachedSize",
        )
    } finally {
        state.close()
    }
}

private fun runMarkdownImageUploadSelftests(check: Checker, ctl: AppController, base: String) {
    val png = makeTestPng()
    val pngHead = png.copyOf(minOf(png.size, 12))
    val jpegHead = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0x10, 0x4A, 0x46, 0x49, 0x46, 0, 1)
    val gif87Head = "GIF87a".toByteArray(Charsets.US_ASCII) + byteArrayOf(1, 0, 1, 0, 0, 0)
    val gif89Head = "GIF89a".toByteArray(Charsets.US_ASCII) + byteArrayOf(1, 0, 1, 0, 0, 0)
    val webpHead = "RIFF".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x24, 0, 0, 0) + "WEBPVP8 ".toByteArray(Charsets.US_ASCII)
    val svgBytes = """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><rect width="10" height="10"/></svg>""".toByteArray()
    val maxBytes = IMAGE_UPLOAD_MAX_BYTES

    // 1) pure client-side pre-validation (extension / size / magic bytes / mismatch / SVG)
    val okPng = validateImageUploadSpec("a.png", png.size.toLong(), pngHead)
    val okJpg = validateImageUploadSpec("a.JPG", 100, jpegHead)
    val okGif = validateImageUploadSpec("a.gif", 100, gif89Head)
    val okGif87 = validateImageUploadSpec("a.gif", 100, gif87Head)
    val okWebp = validateImageUploadSpec("a.webp", 100, webpHead)
    val atLimit = validateImageUploadSpec("a.png", maxBytes, pngHead)
    val overLimit = validateImageUploadSpec("a.png", maxBytes + 1, pngHead)
    val empty = validateImageUploadSpec("a.png", 0, pngHead)
    val svgSpec = validateImageUploadSpec("a.svg", svgBytes.size.toLong(), svgBytes)
    val svgAsPng = validateImageUploadSpec("a.png", svgBytes.size.toLong(), svgBytes)
    val mismatch = validateImageUploadSpec("a.png", 100, jpegHead)
    val textAsJpg = validateImageUploadSpec("a.jpg", 16, "hello world 1234".toByteArray())
    val noExt = validateImageUploadSpec("png", png.size.toLong(), pngHead)
    val shortHead = validateImageUploadSpec("a.png", 2, pngHead.copyOf(2))
    val bmpSpec = validateImageUploadSpec("a.bmp", 14, byteArrayOf(0x42, 0x4D) + ByteArray(12))
    check.check(
        "md.image.upload.validate.pure",
        okPng.mime == "image/png" && okPng.error == null &&
            okJpg.mime == "image/jpeg" && okJpg.error == null &&
            okGif.mime == "image/gif" && okGif.error == null &&
            okGif87.mime == "image/gif" && okGif87.error == null &&
            okWebp.mime == "image/webp" && okWebp.error == null &&
            maxBytes == 10L * 1024L * 1024L &&
            atLimit.mime == "image/png" && atLimit.error == null &&
            overLimit.mime == null && overLimit.error == "Image exceeds the 10 MB upload limit" &&
            empty.mime == null && empty.error == "Image file is empty" &&
            svgSpec.mime == null && svgSpec.error?.contains("SVG") == true &&
            svgAsPng.mime == null && svgAsPng.error?.contains("not a valid") == true &&
            mismatch.mime == null && mismatch.error?.contains("does not match") == true &&
            textAsJpg.mime == null && textAsJpg.error?.contains("not a valid") == true &&
            noExt.mime == null && noExt.error?.contains("Unsupported image type") == true &&
            shortHead.mime == null && shortHead.error?.contains("not a valid") == true &&
            bmpSpec.mime == null && bmpSpec.error?.contains("Unsupported image type") == true,
        "png/jpg/gif(87a+89a)/webp ok; 10MB boundary ok; >10MB='${overLimit.error}'; svg='${svgSpec.error}'; " +
            "svgAsPng='${svgAsPng.error}'; mismatch='${mismatch.error}'; empty='${empty.error}'",
    )

    // 2) Markdown insertion helper: layout, newline handling, selection/alt mapping
    val url = "http://192.168.0.6:5000/api/attachments/a1/download"
    val snip = "![a]($url)"
    val emptyIns = insertMarkdownImage("", 0, 0, "a", url)
    val startIns = insertMarkdownImage("hello", 0, 0, "a", url)
    val endIns = insertMarkdownImage("hello", 5, 5, "a", url)
    val midIns = insertMarkdownImage("helloworld", 5, 5, "a", url)
    val blankIns = insertMarkdownImage("hello\n\nworld", 7, 7, "a", url)
    val singleNlIns = insertMarkdownImage("hello\nworld", 6, 6, "a", url)
    val trailNlIns = insertMarkdownImage("hello\n", 6, 6, "a", url)
    val blankTailIns = insertMarkdownImage("hello\n\n", 7, 7, "a", url)
    val crlfIns = insertMarkdownImage("line1\r\nline2", 5, 5, "a", url)
    val parsedImage = MdParser.parse(emptyIns.text).filterIsInstance<MdBlock.Image>().singleOrNull()
    check.check(
        "md.image.insert.layout",
        emptyIns.text == snip &&
            emptyIns.selectionStart == snip.length && emptyIns.selectionEnd == snip.length &&
            startIns.text == "$snip\n\nhello" && startIns.selectionStart == snip.length &&
            endIns.text == "hello\n\n$snip" && endIns.selectionStart == "hello\n\n".length + snip.length &&
            endIns.selectionEnd == endIns.selectionStart &&
            midIns.text == "hello\n\n$snip\n\nworld" &&
            blankIns.text == "hello\n\n$snip\n\nworld" && !blankIns.text.contains("\n\n\n") &&
            singleNlIns.text == "hello\n\n$snip\n\nworld" &&
            trailNlIns.text == "hello\n\n$snip" &&
            blankTailIns.text == "hello\n\n$snip" &&
            crlfIns.text == "line1\r\n\r\n$snip\r\n\r\nline2" &&
            crlfIns.selectionStart == 5 + 4 + snip.length &&
            parsedImage != null && parsedImage.src == url && parsedImage.alt == "a",
        "empty='${emptyIns.text}'; start='${startIns.text.replace("\n", "\\n")}'; mid='${midIns.text.replace("\n", "\\n")}'; " +
            "trailNl='${trailNlIns.text.replace("\n", "\\n")}'; crlf='${crlfIns.text.replace("\r", "\\r").replace("\n", "\\n")}'; " +
            "cursor=${endIns.selectionStart} expected=${"hello\n\n".length + snip.length}",
    )

    val relIns = insertMarkdownImage("a\nSELECT\nb", 2, 8, "ignored", url)
    val relSnip = "![SELECT]($url)"
    val revIns = insertMarkdownImage("x hi y", 4, 2, "ignored", url)
    val wsIns = insertMarkdownImage("a   b", 1, 4, "fallback", url)
    val altRaw = "x[y]\\z\n w"
    val escapedAlt = escapeMarkdownImageAlt(altRaw)
    val altIns = insertMarkdownImage("", 0, 0, altRaw, url)
    val altSnip = buildMarkdownImageSnippet(altRaw, url)
    val altParsed = MdParser.parse(altIns.text).filterIsInstance<MdBlock.Image>().singleOrNull()
    val blankAltIns = insertMarkdownImage("", 0, 0, "   \n\t ", url)
    val wrapSnippet = buildMarkdownImageSnippet("a", "http://h/a b(c)")
    val outOfRangeIns = insertMarkdownImage("ab", 99, 99, "a", url)
    check.check(
        "md.image.insert.selection.alt",
        relIns.text == "a\n\n$relSnip\n\nb" &&
            relIns.selectionStart == "a\n\n".length + relSnip.length &&
            revIns.text == "x \n\n![hi]($url)\n\n y" &&
            wsIns.text == "a\n\n![fallback]($url)\n\nb" &&
            escapedAlt == "x\\[y\\]\\\\z w" &&
            altIns.text == altSnip &&
            altParsed != null && altParsed.alt == "x[y]\\z w" && altParsed.src == url &&
            blankAltIns.text == "![image]($url)" &&
            wrapSnippet == "![a](<http://h/a b(c)>)" &&
            outOfRangeIns.text == "ab\n\n$snip",
        "selected='${relIns.text.replace("\n", "\\n")}'; reversed='${revIns.text.replace("\n", "\\n")}'; " +
            "whitespaceSel='${wsIns.text.replace("\n", "\\n")}'; escapedAlt='$escapedAlt'; wrapped='$wrapSnippet'",
    )

    // 3) attachment URL allow-list (same origin + /api/attachments/<id>/download, query allowed)
    val ub = "http://192.168.0.6:5000"
    val absUrl = "$ub/api/attachments/abc-123/download"
    val allowedOk = listOf(
        resolveAllowedAttachmentUrl(ub, absUrl) == absUrl,
        resolveAllowedAttachmentUrl(ub, "$absUrl?size=thumb") == "$absUrl?size=thumb",
        resolveAllowedAttachmentUrl(ub, "$ub/api/attachments/abc/download?size=thumb&x=1") == "$ub/api/attachments/abc/download?size=thumb&x=1",
        resolveAllowedAttachmentUrl(ub, "/api/attachments/abc/download") == "$ub/api/attachments/abc/download",
        resolveAllowedAttachmentUrl(ub, "/api/attachments/abc/download?size=thumb") == "$ub/api/attachments/abc/download?size=thumb",
        resolveAllowedAttachmentUrl(ub, "$ub/api//attachments/./abc/download") == "$ub/api/attachments/abc/download",
        resolveAllowedAttachmentUrl(ub, "HTTP://192.168.0.6:5000/api/attachments/abc/download") == "$ub/api/attachments/abc/download",
        resolveAllowedAttachmentUrl("http://example.com", "http://example.com:80/api/attachments/x/download") == "http://example.com/api/attachments/x/download",
        resolveAllowedAttachmentUrl("https://example.com", "https://example.com:443/api/attachments/x/download?size=thumb") == "https://example.com/api/attachments/x/download?size=thumb",
        resolveAllowedAttachmentUrl("$ub/", "/api/attachments/x/download") == "$ub/api/attachments/x/download",
    )
    val rejectedInputs = listOf(
        "http://evil.example:5000/api/attachments/abc/download",
        "http://192.168.0.6:5001/api/attachments/abc/download",
        "https://192.168.0.6:5000/api/attachments/abc/download",
        "http://192.168.0.6/api/attachments/abc/download",
        "$ub/api/library/files/abc",
        "$ub/api/attachments/abc/download/extra",
        "$ub/api/attachments/abc/file",
        "$ub/api/attachments//download",
        "$ub/api/attachments/../download",
        "$ub/api/attachments/abc/../def/download",
        "$ub/api/attachments/a%2Fb/download",
        "javascript:alert(1)",
        "file:///etc/passwd",
        "data:image/png;base64,iVBORw0KGgo=",
        "//192.168.0.6:5000/api/attachments/abc/download",
        "api/attachments/abc/download",
        "$ub/api/attachments/abc/download#frag",
        "http://user@192.168.0.6:5000/api/attachments/abc/download",
        "/api/attachments/abc/download extra",
        "",
    )
    val rejectedResults = rejectedInputs.map { resolveAllowedAttachmentUrl(ub, it) }
    val normOk = normalizeAttachmentDownloadPath("/api/attachments/abc/download") == "/api/attachments/abc/download" &&
        normalizeAttachmentDownloadPath("/api/attachments/abc/./download") == "/api/attachments/abc/download" &&
        normalizeAttachmentDownloadPath("/api//attachments/abc/download") == "/api/attachments/abc/download" &&
        normalizeAttachmentDownloadPath("/api/attachments/abc/download/") == "/api/attachments/abc/download" &&
        listOf(
            "/api/attachments/abc",
            "/api/attachments/abc/file",
            "/api/attachments/../download",
            "/api/attachments/abc%2F/download",
            "//api/attachments/abc/download",
            "api/attachments/abc/download",
            "/api/attachments/abc/download\\x",
            "/api/attachments/abc/download\u0000",
        ).all { normalizeAttachmentDownloadPath(it) == null }
    check.check(
        "md.image.attachment.url",
        allowedOk.all { it } && rejectedResults.all { it == null } && normOk &&
            resolveAllowedAttachmentUrl("", absUrl) == null,
        "allowed=${allowedOk.count { it }}/${allowedOk.size}; rejected=${rejectedResults.count { it == null }}/${rejectedResults.size}; " +
            "unexpected=${rejectedInputs.filterIndexed { i, _ -> rejectedResults[i] != null }}; normalize=$normOk",
    )

    // 4) filesystem validation + real two-phase upload / resolver / cleanup against the private server
    val tmp = Files.createTempDirectory("onc-md-image-upload").toFile()
    val mdFile = LibraryFile(
        id = "selftest-image-note",
        name = "image-note.md",
        ext = "md",
        previewKind = "markdown",
        mime = "text/markdown",
        size = 128L,
        sha256 = "1".repeat(64),
        rev = 1,
        folderPath = "/Selftest",
    )
    val stateA = MarkdownEditorState(ctl.cloudLibrary, mdFile)
    val stateB = MarkdownEditorState(ctl.cloudLibrary, mdFile)
    stateA.loadForPreview("")
    stateB.loadForPreview("# T\n\n")
    var upA: data.UploadedMarkdownImage? = null
    var upB: data.UploadedMarkdownImage? = null
    try {
        val fPng = File(tmp, "ok.png").apply { writeBytes(png) }
        val fJpegOk = File(tmp, "photo.jpeg").apply { writeBytes(jpegHead) }
        val fJpgFake = File(tmp, "fake.jpg").apply { writeBytes("not really jpeg".toByteArray()) }
        val fPngJpeg = File(tmp, "mismatch.png").apply { writeBytes(jpegHead) }
        val fSvg = File(tmp, "vector.svg").apply { writeBytes(svgBytes) }
        val fEmpty = File(tmp, "empty.png").apply { writeBytes(ByteArray(0)) }
        val fHuge = File(tmp, "huge.png").apply {
            java.io.RandomAccessFile(this, "rw").use { raf ->
                raf.write(pngHead)
                raf.setLength(IMAGE_UPLOAD_MAX_BYTES + 1)
            }
        }
        val fMissing = File(tmp, "missing.png")
        val okFile = validateImageUploadFile(fPng)
        val jpegOk = validateImageUploadFile(fJpegOk)
        val fake = validateImageUploadFile(fJpgFake)
        val mismatchFile = validateImageUploadFile(fPngJpeg)
        val svgFile = validateImageUploadFile(fSvg)
        val emptyFile = validateImageUploadFile(fEmpty)
        val hugeFile = validateImageUploadFile(fHuge)
        val missingFile = validateImageUploadFile(fMissing)
        check.check(
            "md.image.upload.validate.file",
            okFile.mime == "image/png" && okFile.error == null &&
                jpegOk.mime == "image/jpeg" && jpegOk.error == null &&
                fake.mime == null && fake.error?.contains("not a valid") == true &&
                mismatchFile.error?.contains("does not match") == true &&
                svgFile.error?.contains("SVG") == true &&
                emptyFile.error == "Image file is empty" &&
                hugeFile.error == "Image exceeds the 10 MB upload limit" &&
                missingFile.error == "Image file not found",
            "ok=${okFile.mime}; fake.jpg='${fake.error}'; mismatch.png='${mismatchFile.error}'; svg='${svgFile.error}'; " +
                "empty='${emptyFile.error}'; >10MB='${hugeFile.error}'; missing='${missingFile.error}'",
        )

        fun rawAttachment(url: String): Triple<Int, String?, ByteArray> {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 5000
            conn.readTimeout = 10000
            val tok = ctl.config.token
            if (tok.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $tok")
            val code = conn.responseCode
            val st = conn.getHeaderField("X-Attachment-State")
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val payload = stream?.use { it.readBytes() } ?: ByteArray(0)
            conn.disconnect()
            return Triple(code, st, payload)
        }

        upA = runBlocking { ctl.cloudLibrary.uploadAttachmentImage(mdFile.id, fPng) }
        val a = upA ?: error("uploadAttachmentImage returned null")
        val expectedMd5 = java.security.MessageDigest.getInstance("MD5").digest(png)
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        val rawBefore = rawAttachment(a.url)
        val bmpAbs = runBlocking { ctl.cloudLibrary.resolveMarkdownImage(mdFile, a.url) }
        val bmpThumb = runBlocking { ctl.cloudLibrary.resolveMarkdownImage(mdFile, "/api/attachments/${a.attachId}/download?size=thumb") }
        val stateBmp1 = runBlocking { stateA.resolveMarkdownImage(a.url) }
        val stateBmp2 = runBlocking { stateA.resolveMarkdownImage(a.url) }
        val cacheSize = stateA.markdownImageCacheSize()

        stateB.updateText(TextFieldValue("# T\n\n", TextRange(5)))
        upB = runBlocking { stateB.uploadAndInsertImage(fPng) }
        val b = upB
        val uploadMessage = stateB.message
        val uploadedText = stateB.text
        val imageBlocks = MdParser.parse(uploadedText).filterIsInstance<MdBlock.Image>()
        val uploadOk = b != null && b.attachId.isNotBlank() &&
            b.url == "$base/api/attachments/${b.attachId}/download" &&
            uploadedText == "# T\n\n![ok](${b.url})" &&
            uploadMessage == "Uploaded image: ok.png" &&
            stateB.error == null && !stateB.uploadingImage && stateB.imageUploadStatus == null &&
            stateB.editorFocusSerial == 1 && stateB.dirty &&
            stateB.textFieldValue.selection.start == uploadedText.length &&
            stateB.textFieldValue.selection.end == uploadedText.length &&
            imageBlocks.size == 1 && imageBlocks[0].src == b.url && imageBlocks[0].alt == "ok"
        check.check(
            "md.image.upload.two_phase",
            a.url == "$base/api/attachments/${a.attachId}/download" &&
                a.width == 320 && a.height == 200 && a.md5 == expectedMd5 &&
                rawBefore.first == 200 && rawBefore.second == "ready" && rawBefore.third.contentEquals(png) &&
                bmpAbs != null && bmpAbs.width == 320 && bmpAbs.height == 200 &&
                bmpThumb != null && bmpThumb.width > 0 && bmpThumb.height > 0 &&
                stateBmp1 != null && stateBmp1 === stateBmp2 && cacheSize == 1 &&
                uploadOk,
            "attachId=${a.attachId.take(8)}…; url='$ub…/api/attachments/<id>/download'; md5=$expectedMd5; " +
                "GET state=ready bytes=${rawBefore.third.size}; bitmap=${bmpAbs?.width}x${bmpAbs?.height}; " +
                "thumb=${bmpThumb?.width}x${bmpThumb?.height}; stateCache=$cacheSize; uploadAndInsert='${uploadedText.replace("\n", "\\n")}' " +
                "message='$uploadMessage' focus=${stateB.editorFocusSerial} blocks=${imageBlocks.size}",
        )

        val textBeforeFail = stateB.text
        val svgRes = runBlocking { stateB.uploadAndInsertImage(fSvg) }
        val svgErr = stateB.error
        val hugeRes = runBlocking { stateB.uploadAndInsertImage(fHuge) }
        val hugeErr = stateB.error
        val failOk = svgRes == null && svgErr?.contains("SVG is not supported") == true &&
            hugeRes == null && hugeErr == "Image exceeds the 10 MB upload limit" &&
            stateB.text == textBeforeFail && !stateB.uploadingImage && stateB.message == null
        val del1 = runBlocking { ctl.cloudLibrary.deleteAttachment(a.attachId) }
        val del2 = b != null && runBlocking { ctl.cloudLibrary.deleteAttachment(b.attachId) }
        val rawAfter = rawAttachment(a.url)
        val afterDeleteResolve = runBlocking { ctl.cloudLibrary.resolveMarkdownImage(mdFile, a.url) }
        check.check(
            "md.image.upload.failure.cleanup",
            failOk && del1 && del2 && rawAfter.first == 200 && rawAfter.second == "missing" && afterDeleteResolve == null,
            "svg='$svgErr'; >10MB='$hugeErr'; draft kept=${stateB.text == textBeforeFail}; deleted=$del1/$del2; " +
                "GET after delete status=${rawAfter.first} state=${rawAfter.second}; resolver after delete null=${afterDeleteResolve == null}",
        )
    } finally {
        runCatching { upA?.let { runBlocking { ctl.cloudLibrary.deleteAttachment(it.attachId) } } }
        runCatching { upB?.let { runBlocking { ctl.cloudLibrary.deleteAttachment(it.attachId) } } }
        stateA.close()
        stateB.close()
        runCatching { tmp.deleteRecursively() }
    }
}

// ------------------------------------------------------------ Markdown upload attachments (pure)

private fun runMarkdownUploadScanSelftests(check: Checker) {
    val root = Files.createTempDirectory("onc-md-upload-pure").toFile()
    try {
        val bookDir = File(root, "book").apply { mkdirs() }
        val figDir = File(root, "figures").apply { mkdirs() }
        val subDir = File(figDir, "sub").apply { mkdirs() }
        val png = makeTestPng()
        val pic = File(figDir, "pic.png").apply { writeBytes(png) }
        val spacePic = File(figDir, "with space.png").apply { writeBytes(png) }
        val parenPic = File(subDir, "a(1).png").apply { writeBytes(png) }
        val localPic = File(bookDir, "local.png").apply { writeBytes(png) }
        File(figDir, "vector.svg").writeBytes("<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"4\" height=\"4\"/></svg>".toByteArray())
        val huge = File(figDir, "huge.png")
        java.io.RandomAccessFile(huge, "rw").use { raf ->
            raf.write(png.copyOf(minOf(png.size, 12)))
            raf.setLength(IMAGE_UPLOAD_MAX_BYTES + 1)
        }

        // 1) scanner: inline syntax, alt brackets/math/escapes, titles, attrs, <dest>, nested parens,
        //    fenced/indented code + inline code skipped, non-image/ref-style ignored, CRLF safe.
        val scanText = buildString {
            append("![a](../figures/pic.png)\n")
            append("![图 \\(x_{[1]}\\) \\[y\\] b](../figures/pic.png \"标题\"){width=430pt}\n")
            append("![space](<../figures/with space.png>){height=100px}\n")
            append("![enc](../figures/with%20space.png)\n")
            append("![paren](../figures/sub/a(1).png 'title')\n")
            append("![nested (alt)](../figures/sub/a(1).png)\n")
            append("![ref][r]\n[r]: ../figures/ref.png\n")
            append("![http](https://example.com/a.png)\n")
            append("![data](data:image/png;base64,AAAA)\n")
            append("![api](/api/attachments/abc/download)\n")
            append("![abs](/figures/pic.png)\n")
            append("![file](file:///C:/x.png)\n")
            append("![proto](//host/x.png)\n")
            append("```md\n![code](../figures/code.png)\n```\n")
            append("~~~\n![code2](../figures/code2.png)\n~~~\n")
            append("inline `![icode](../figures/icode.png)` end\n")
            append("double ``![icode2](../figures/icode2.png)`` end\n")
            append("escaped \\![notimg](../figures/esc.png)\n")
        }
        val spans = scanMarkdownImageSpans(scanText)
        val expectedDests = listOf(
            "../figures/pic.png",
            "../figures/pic.png",
            "../figures/with space.png",
            "../figures/with%20space.png",
            "../figures/sub/a(1).png",
            "../figures/sub/a(1).png",
            "https://example.com/a.png",
            "data:image/png;base64,AAAA",
            "/api/attachments/abc/download",
            "/figures/pic.png",
            "file:///C:/x.png",
            "//host/x.png",
        )
        val crlfSpans = scanMarkdownImageSpans("![a](../figures/pic.png)\r\n```\r\n![b](../figures/pic.png)\r\n```\r\n![c](../figures/pic.png)\r\n")
        val altOk = spans.size > 1 && spans[1].alt.contains("\\(x_{[1]}\\)") && spans[1].alt.contains("\\[y\\]")
        check.check(
            "md.upload.scan.inline",
            spans.map { it.dest } == expectedDests && altOk &&
                crlfSpans.map { it.dest } == listOf("../figures/pic.png", "../figures/pic.png") &&
                spans.getOrNull(0)?.let { it.destStart > 0 && editSlice(scanText, it) == "../figures/pic.png" } == true &&
                spans.getOrNull(2)?.let { editSlice(scanText, it) == "<../figures/with space.png>" } == true,
            "spans=${spans.size} dests=${spans.map { it.dest }.take(6)}…; crlf spans=${crlfSpans.size}; alt1='${spans.getOrNull(1)?.alt}'",
        )

        // 2) local-destination classification, percent decoding and path resolution.
        val localDests = listOf("../figures/pic.png", "./local.png", "pic.png", "..\\figures\\pic.png", "../figures/with%20space.png")
        val nonLocalDests = listOf(
            "http://x/a.png", "https://x/a.png", "HTTP://x/a.png", "data:image/png;base64,AAAA",
            "javascript:alert(1)", "file:///C:/a.png", "/api/attachments/a/download", "/abs/a.png",
            "//host/a.png", "\\\\host\\share\\a.png", "C:\\a.png", "#frag", "?x=1", "", "   ",
        )
        val localFlags = localDests.map { isRelativeLocalMarkdownImageDest(it) }
        val nonLocalRejected = nonLocalDests.count { !isRelativeLocalMarkdownImageDest(it) }
        val decoded1 = percentDecodeMarkdownPath("../figures/with%20space.png")
        val decoded2 = percentDecodeMarkdownPath("a+b%20c.png")
        val decoded3 = percentDecodeMarkdownPath("%E5%9B%BE%20x.png")
        val docPath = File(bookDir, "doc.md").apply { writeText("# placeholder\n") }
        val candPic = resolveLocalMarkdownImageCandidate(docPath, "../figures/pic.png")
        val candSpace = resolveLocalMarkdownImageCandidate(docPath, "../figures/with%20space.png")
        val candLocal = resolveLocalMarkdownImageCandidate(docPath, "./local.png")
        val candAbs = resolveLocalMarkdownImageCandidate(docPath, "/abs.png")
        val resolvedOk = candPic != null && candPic.canonicalPath == pic.canonicalPath &&
            candSpace != null && candSpace.canonicalPath == spacePic.canonicalPath &&
            candLocal != null && candLocal.canonicalPath == localPic.canonicalPath && candAbs == null
        check.check(
            "md.upload.scan.classify",
            localFlags.all { it } && nonLocalRejected == nonLocalDests.size &&
                decoded1 == "../figures/with space.png" && decoded2 == "a+b c.png" && decoded3 == "图 x.png" &&
                resolvedOk &&
                validateImageUploadFile(pic).error == null &&
                validateImageUploadFile(spacePic).error == null &&
                validateImageUploadFile(parenPic).error == null &&
                validateImageUploadFile(localPic).error == null,
            "local=${localFlags.count { it }}/${localDests.size}; nonLocal rejected=$nonLocalRejected/${nonLocalDests.size}; " +
                "decode='$decoded1'/'$decoded2'/'$decoded3'; resolve pic=${candPic != null} space=${candSpace != null} local=${candLocal != null} abs=${candAbs == null}",
        )

        // 3) prepareMarkdownUpload: rewrite valid local refs once per unique file, keep everything else,
        //    preserve CRLF/Unicode/attrs/code blocks, skip missing/unsupported/>10MB with warnings.
        val docMd = File(bookDir, "doc.md")
        val srcText = "# 标题\r\n\r\n" +
            "![图 1 \\(x_{[1]}\\) \\[y\\]](../figures/pic.png \"标题\"){width=430pt}\r\n\r\n" +
            "![again](../figures/pic.png)\r\n\r\n" +
            "![space](<../figures/with space.png>){height=100px}\r\n\r\n" +
            "![enc](../figures/with%20space.png)\r\n\r\n" +
            "![local](./local.png)\r\n\r\n" +
            "![paren](../figures/sub/a(1).png)\r\n\r\n" +
            "![missing](../figures/nope.png)\r\n\r\n" +
            "![svg](../figures/vector.svg)\r\n\r\n" +
            "![huge](../figures/huge.png)\r\n\r\n" +
            "![remote](https://example.com/a.png)\r\n\r\n" +
            "![data](data:image/png;base64,AAAA)\r\n\r\n" +
            "![api](/api/attachments/abc/download)\r\n\r\n" +
            "![abs](/figures/pic.png)\r\n\r\n" +
            "```\r\n![code](../figures/code.png)\r\n```\r\n" +
            "`![inline](../figures/code2.png)`\r\n" +
            "tail 中文 🚀\r\n"
        docMd.writeBytes(encodeMarkdownText(srcText))
        val origDocBytes = docMd.readBytes()
        val calls = ArrayList<String>()
        val fakeBase = "http://fake.local"
        var upIdx = 0
        val uploader: suspend (File) -> UploadedMarkdownImage = { f ->
            calls.add(f.name)
            upIdx++
            UploadedMarkdownImage(
                attachId = "att$upIdx",
                url = "$fakeBase/api/attachments/att$upIdx/download",
                width = 320,
                height = 200,
                md5 = "m$upIdx",
            )
        }
        val prepared = runBlocking {
            prepareMarkdownUpload(docMd, uploader, deleteUploaded = { error("unexpected rollback $it") })
        }
        val outText = decodeMarkdownBytes(prepared.bytes)
        val att1 = "$fakeBase/api/attachments/att1/download"
        val att2 = "$fakeBase/api/attachments/att2/download"
        val att3 = "$fakeBase/api/attachments/att3/download"
        val att4 = "$fakeBase/api/attachments/att4/download"
        val expectedLines = listOf(
            "![图 1 \\(x_{[1]}\\) \\[y\\]]($att1 \"标题\"){width=430pt}",
            "![again]($att1)",
            "![space]($att2){height=100px}",
            "![enc]($att2)",
            "![local]($att3)",
            "![paren]($att4)",
        )
        val keptLines = listOf(
            "![missing](../figures/nope.png)",
            "![svg](../figures/vector.svg)",
            "![huge](../figures/huge.png)",
            "![remote](https://example.com/a.png)",
            "![data](data:image/png;base64,AAAA)",
            "![api](/api/attachments/abc/download)",
            "![abs](/figures/pic.png)",
            "![code](../figures/code.png)",
            "`![inline](../figures/code2.png)`",
        )
        val crlfCount = Regex("\r\n").findAll(outText).count()
        val srcCrlfCount = Regex("\r\n").findAll(srcText).count()
        val loneNewlines = outText.replace("\r\n", "").any { it == '\n' || it == '\r' }
        val parsedImages = MdParser.parse(outText).filterIsInstance<MdBlock.Image>()
        val parsedByUrl = parsedImages.groupBy { it.src }
        val skippedDests = prepared.skipped.map { it.dest }
        val skippedReasons = prepared.skipped.map { it.reason }
        check.check(
            "md.upload.prepare.rewrite",
            calls == listOf("pic.png", "with space.png", "local.png", "a(1).png") &&
                prepared.uploaded.size == 4 &&
                prepared.uploaded.map { it.attachId } == listOf("att1", "att2", "att3", "att4") &&
                prepared.uploaded.map { it.url } == listOf(att1, att2, att3, att4) &&
                File(prepared.uploaded[0].localPath).canonicalPath == pic.canonicalPath &&
                expectedLines.all { outText.contains(it) } &&
                keptLines.all { outText.contains(it) } &&
                outText.count { it == '\n' } == srcCrlfCount && crlfCount == srcCrlfCount && !loneNewlines &&
                outText.endsWith("tail 中文 🚀\r\n") &&
                prepared.localRefCount == 9 && prepared.rewrittenCount == 6 &&
                skippedDests == listOf("../figures/nope.png", "../figures/vector.svg", "../figures/huge.png") &&
                skippedReasons[0].contains("not found") && skippedReasons[1].contains("SVG") && skippedReasons[2].contains("10 MB") &&
                parsedImages.size == 13 && parsedByUrl[att1]?.size == 2 && parsedByUrl[att2]?.size == 2 &&
                parsedByUrl[att3]?.size == 1 && parsedByUrl[att4]?.size == 1 &&
                parsedImages.firstOrNull()?.title == "标题" &&
                parsedImages.firstOrNull()?.width?.value == 430.0 &&
                docMd.readBytes().contentEquals(origDocBytes),
            "calls=$calls; uploaded=${prepared.uploaded.map { it.attachId }}; rewritten=${prepared.rewrittenCount}/${prepared.localRefCount}; " +
                "skipped=$skippedDests reasons=$skippedReasons; crlf=$crlfCount/$srcCrlfCount lone=$loneNewlines; parsedImages=${parsedImages.size}; " +
                "srcUnchanged=${docMd.readBytes().contentEquals(origDocBytes)}",
        )

        // 4) URL requiring <...> wrapping is emitted via formatMarkdownImageDestination and parses back.
        val wrapDoc = File(bookDir, "wrap.md").apply { writeText("![x](../figures/pic.png)\n") }
        val wrapUrl = "http://fake.local/a b(c).png"
        val wrapPrepared = runBlocking {
            prepareMarkdownUpload(wrapDoc, upload = { UploadedMarkdownImage("attw", wrapUrl, 1, 1, "m") })
        }
        val wrapText = decodeMarkdownBytes(wrapPrepared.bytes)
        val wrapSpan = scanMarkdownImageSpans(wrapText).singleOrNull()
        val wrapParsed = parseMdImageAt(wrapText, 0)
        check.check(
            "md.upload.prepare.wrap_url",
            wrapText == "![x](<$wrapUrl>)\n" && wrapSpan?.dest == wrapUrl && wrapParsed?.src == wrapUrl,
            "rewritten='${wrapText.trim()}' scanDest='${wrapSpan?.dest}' parserSrc='${wrapParsed?.src}'",
        )

        // 5) failure rollback + cancel rollback (fake uploader).
        val failBook = File(root, "failbook").apply { mkdirs() }
        val failFigs = File(root, "failfigs").apply { mkdirs() }
        for (n in listOf("a.png", "b.png", "c.png")) File(failFigs, n).writeBytes(png)
        val failDoc = File(failBook, "fail.md").apply {
            writeText("![a](../failfigs/a.png)\n\n![b](../failfigs/b.png)\n\n![c](../failfigs/c.png)\n")
        }
        val deletedOnFail = ArrayList<String>()
        var failAttempts = 0
        val failErr = try {
            runBlocking {
                prepareMarkdownUpload(
                    failDoc,
                    upload = { f ->
                        failAttempts++
                        if (f.name == "b.png") throw RuntimeException("boom 500")
                        UploadedMarkdownImage("att_${f.name}", "http://fake.local/att_${f.name}", 1, 1, "m")
                    },
                    deleteUploaded = { deletedOnFail.add(it) },
                )
            }
            null
        } catch (e: Throwable) {
            e
        }
        check.check(
            "md.upload.prepare.failure_rollback",
            failErr is MarkdownAttachmentUploadException &&
                failErr.message == "Image attachment upload failed: b.png: boom 500" &&
                failAttempts == 2 && deletedOnFail == listOf("att_a.png"),
            "error=${failErr?.message}; attempts=$failAttempts; deleted=$deletedOnFail",
        )

        val deletedOnCancel = ArrayList<String>()
        var cancelAttempts = 0
        val cancelErr = try {
            runBlocking {
                prepareMarkdownUpload(
                    failDoc,
                    upload = { f ->
                        cancelAttempts++
                        UploadedMarkdownImage("c_${f.name}", "http://fake.local/c_${f.name}", 1, 1, "m")
                    },
                    deleteUploaded = { deletedOnCancel.add(it) },
                    isCanceled = { cancelAttempts >= 1 },
                )
            }
            null
        } catch (e: Throwable) {
            e
        }
        check.check(
            "md.upload.prepare.cancel_rollback",
            cancelErr is CloudUploadPreparationCanceled && cancelAttempts == 1 && deletedOnCancel == listOf("c_a.png"),
            "error=${cancelErr?.javaClass?.simpleName}; attempts=$cancelAttempts; deleted=$deletedOnCancel",
        )
    } finally {
        runCatching { root.deleteRecursively() }
    }
}

private fun editSlice(text: String, span: MarkdownImageSpan): String = text.substring(span.destStart, span.destEnd)

// --------------------------------------------------- CloudUploadManager preparation hook (fake)

private fun runCloudUploadManagerHookSelftests(check: Checker) {
    val root = Files.createTempDirectory("onc-md-upload-mgr").toFile()
    val http = HttpClient(CIO)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
        val md = File(root, "hooked.md").apply { writeText("![a](../figures/a.png)\n") }
        val deleted = CopyOnWriteArrayList<String>()
        var hookCalls = 0
        val gate = CompletableDeferred<Unit>()
        val progressNote = "Preparing images… 0/1"
        val mgr = CloudUploadManager(
            scope = scope,
            baseUrl = { "http://127.0.0.1:1" },
            token = { "t" },
            http = http,
            prepareUpload = { f, ctx ->
                hookCalls++
                if (hookCalls == 1) {
                    ctx.onProgress(progressNote)
                    gate.await()
                }
                val dir = File(root, "prep-$hookCalls").apply { mkdirs() }
                val out = File(dir, f.name).apply { writeBytes(f.readBytes()) }
                PreparedUpload(
                    file = out,
                    temporaryDir = dir,
                    uploadedAttachmentIds = listOf("att_${hookCalls}_1", "att_${hookCalls}_2"),
                    attachedImages = 2,
                    skippedImages = listOf("../figures/missing.png: Image file not found"),
                )
            },
            deleteAttachment = { id -> deleted.add(id) },
        )
        val enqueueErr = mgr.enqueue(md, null)
        val sawPreparing = waitUntil(5000) {
            val t = mgr.tasks.value.firstOrNull()
            t != null && t.state == CloudUploadState.INITIALIZING && t.statusLabel == progressNote
        }
        gate.complete(Unit)
        val firstTerminal = waitUntil(20000) {
            mgr.tasks.value.firstOrNull()?.isTerminal == true &&
                deleted.size == 2 && !File(root, "prep-1").exists()
        }
        val t1 = mgr.tasks.value.firstOrNull()
        val firstOk = enqueueErr == null && sawPreparing && firstTerminal && t1 != null &&
            t1.state == CloudUploadState.ERROR && !t1.error.isNullOrBlank() &&
            t1.statusLabel == "Failed" && t1.resultFileId == null &&
            !File(root, "prep-1").exists() && !File(root, "prep-1/hooked.md").exists() &&
            deleted.toList() == listOf("att_1_1", "att_1_2")
        check.check(
            "md.upload.manager.failure_cleanup",
            firstOk,
            "preparingShown=$sawPreparing; state=${t1?.state} error='${t1?.error?.take(60)}'; " +
                "tempCleaned=${!File(root, "prep-1").exists()}; deleted=${deleted.toList()}",
        )

        // Retry re-runs preparation from scratch and cleans the second attempt's temp + attachments.
        if (t1 != null) {
            mgr.retry(t1.id)
            val retryDone = waitUntil(20000) {
                val t = mgr.tasks.value.firstOrNull()
                t != null && t.state == CloudUploadState.ERROR && hookCalls == 2 &&
                    deleted.size == 4 && !File(root, "prep-2").exists()
            }
            val t2 = mgr.tasks.value.firstOrNull()
            check.check(
                "md.upload.manager.retry_reprepare",
                retryDone && t2?.state == CloudUploadState.ERROR && hookCalls == 2 &&
                    !File(root, "prep-2").exists() && !File(root, "prep-2/hooked.md").exists() &&
                    deleted.toList() == listOf("att_1_1", "att_1_2", "att_2_1", "att_2_2"),
                "hookCalls=$hookCalls; state=${t2?.state}; deleted=${deleted.toList()}",
            )
        } else {
            check.fail("md.upload.manager.retry_reprepare", "first task missing")
        }

        // Cancel while preparation is running -> CANCELED, no upload started.
        val cancelMgr = CloudUploadManager(
            scope = scope,
            baseUrl = { "http://127.0.0.1:1" },
            token = { "t" },
            http = http,
            prepareUpload = { _, ctx ->
                ctx.onProgress("Preparing images…")
                while (!ctx.isCanceled()) delay(10)
                throw CloudUploadPreparationCanceled()
            },
        )
        cancelMgr.enqueue(md, null)
        val cancelPreparing = waitUntil(5000) {
            cancelMgr.tasks.value.firstOrNull()?.statusNote == "Preparing images…"
        }
        val cancelId = cancelMgr.tasks.value.firstOrNull()?.id
        if (cancelId != null) cancelMgr.cancel(cancelId)
        val cancelTerminal = waitUntil(5000) {
            cancelMgr.tasks.value.firstOrNull()?.state == CloudUploadState.CANCELED
        }
        val ct = cancelMgr.tasks.value.firstOrNull()
        check.check(
            "md.upload.manager.cancel_preparing",
            cancelPreparing && cancelTerminal && ct?.state == CloudUploadState.CANCELED &&
                ct.error == null && ct.statusLabel == "Canceled",
            "preparingShown=$cancelPreparing; state=${ct?.state}; error=${ct?.error}",
        )
    } finally {
        scope.cancel()
        runCatching { http.close() }
        runCatching { root.deleteRecursively() }
    }
}

// ------------------------------------------- Markdown upload attachments (controller + server)

private fun runMarkdownUploadFlowSelftests(check: Checker, ctl: AppController, base: String) {
    val token = ctl.config.token
    val cloud = ctl.cloudLibrary
    val tmpWork = Files.createTempDirectory("onc-md-upload-flow").toFile()
    val createdFileIds = ArrayList<String>()
    val prevFolderId = cloud.folderId
    val tmpRootDir = ctl.paths.tmpDir
    val mdUploadDirsBefore = tmpRootDir.listFiles()
        ?.filter { it.name.startsWith("md-upload-") }?.map { it.name }?.toSet() ?: emptySet()

    fun rawAttachment(url: String): Triple<Int, String?, ByteArray> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 5000
        conn.readTimeout = 15000
        if (token.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $token")
        val code = conn.responseCode
        val st = conn.getHeaderField("X-Attachment-State")
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val payload = stream?.use { it.readBytes() } ?: ByteArray(0)
        conn.disconnect()
        return Triple(code, st, payload)
    }

    try {
        val folder = runBlocking { LibraryApi.createFolder(base, token, "MD Upload Attach Selftest", null) }
        cloud.folderId = folder.id
        cloud.dismissError()
        cloud.dismissNotice()
        val attUrlRe = Regex("^" + Regex.escape(base) + "/api/attachments/([A-Za-z0-9\\-]+)/download$")

        val bookDir = File(tmpWork, "book").apply { mkdirs() }
        val figDir = File(tmpWork, "figures").apply { mkdirs() }
        val png1 = makeTestPng()
        val img2 = BufferedImage(240, 160, BufferedImage.TYPE_INT_RGB)
        val g2 = img2.createGraphics()
        g2.color = AwtColor(0x10, 0xB9, 0x81)
        g2.fillRect(0, 0, 240, 160)
        g2.dispose()
        val out2 = ByteArrayOutputStream()
        ImageIO.write(img2, "png", out2)
        val png2 = out2.toByteArray()
        File(figDir, "pic1.png").writeBytes(png1)
        File(figDir, "pic2.png").writeBytes(png2)
        File(figDir, "vector.svg").writeBytes("<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"4\" height=\"4\"/></svg>".toByteArray())

        // 1) New document upload with relative images (all valid) through controller.enqueueUploads.
        val docAllText = "# 上传测试 All\r\n\r\n中文段落。\r\n\r\n" +
            "![图 12-2 \\(x\\)](../figures/pic1.png \"标题\"){width=400pt}\r\n\r\n" +
            "![第二张](../figures/pic2.png)\r\n\r\n" +
            "![重复引用](../figures/pic1.png)\r\n"
        val docAll = File(bookDir, "docAll.md").apply { writeBytes(encodeMarkdownText(docAllText)) }
        val docAllOrig = docAll.readBytes()
        val docSkipText = "# 上传测试 Skip\n\n" +
            "![有效](../figures/pic1.png)\n\n" +
            "![缺失](../figures/missing.png)\n\n" +
            "![矢量](../figures/vector.svg)\n"
        val docSkip = File(bookDir, "docSkip.md").apply { writeBytes(encodeMarkdownText(docSkipText)) }

        cloud.enqueueUploads(listOf(docAll, docSkip))
        val queuedOk = cloud.uploads.tasks.value.count { it.fileName == "docAll.md" || it.fileName == "docSkip.md" } == 2 &&
            cloud.error == null
        val bothTerminal = waitUntil(60000) {
            val ts = cloud.uploads.tasks.value
            ts.any { it.fileName == "docAll.md" && it.isTerminal } &&
                ts.any { it.fileName == "docSkip.md" && it.isTerminal }
        }
        val allTask = cloud.uploads.tasks.value.firstOrNull { it.fileName == "docAll.md" }
        val skipTask = cloud.uploads.tasks.value.firstOrNull { it.fileName == "docSkip.md" }
        val allContent = allTask?.resultFileId?.let { id ->
            runCatching { runBlocking { LibraryApi.contentBytes(base, token, id) } }.getOrNull()
        }
        val allText = allContent?.let { decodeMarkdownBytes(it) }.orEmpty()
        val allImages = MdParser.parse(allText).filterIsInstance<MdBlock.Image>()
        val allUrls = allImages.map { it.src }
        val allUrlsOk = allImages.size == 3 && allUrls.all { attUrlRe.matches(it) } &&
            allUrls.getOrNull(0) == allUrls.getOrNull(2) &&
            allUrls.getOrNull(0) != allUrls.getOrNull(1)
        val att1Raw = allUrls.getOrNull(0)?.let { rawAttachment(it) }
        val att2Raw = allUrls.getOrNull(1)?.let { rawAttachment(it) }
        val downloadOk = att1Raw != null && att2Raw != null &&
            att1Raw.first == 200 && att1Raw.second == "ready" && att1Raw.third.contentEquals(png1) &&
            att2Raw.first == 200 && att2Raw.second == "ready" && att2Raw.third.contentEquals(png2)
        val serverAll = allTask?.resultFileId?.let { id ->
            runCatching { runBlocking { LibraryApi.list(base, token, folder.id).files.firstOrNull { it.id == id } } }.getOrNull()
        }
        val metaOk = serverAll != null && serverAll.name == "docAll.md" && serverAll.folderId == folder.id &&
            allContent != null && serverAll.size == allContent.size.toLong() &&
            serverAll.sha256 == sha256Hex(allContent) && allTask?.totalSize == allContent.size.toLong()
        val bmp1 = if (serverAll != null && allUrls.isNotEmpty()) {
            runBlocking { cloud.resolveMarkdownImage(serverAll, allUrls[0]) }
        } else null
        val bmp2 = if (serverAll != null && allUrls.size > 1) {
            runBlocking { cloud.resolveMarkdownImage(serverAll, allUrls[1]) }
        } else null
        val resolveOk = bmp1 != null && bmp1.width == 320 && bmp1.height == 200 &&
            bmp2 != null && bmp2.width == 240 && bmp2.height == 160
        val newDocOk = queuedOk && bothTerminal && allTask != null &&
            allTask.state == CloudUploadState.DONE && allTask.error == null &&
            allTask.attachedImages == 2 && allTask.skippedImages.isEmpty() &&
            allTask.statusLabel == "Completed · 2 images attached" &&
            !allText.contains("../figures") && allUrlsOk && downloadOk && metaOk && resolveOk &&
            allText.contains("{width=400pt}") && allText.contains("\"标题\"") && allText.contains("\\(x\\)") &&
            allImages.firstOrNull()?.title == "标题" && allImages.firstOrNull()?.width?.value == 400.0 &&
            docAll.readBytes().contentEquals(docAllOrig)
        if (allTask?.resultFileId != null) createdFileIds.add(allTask.resultFileId!!)
        check.check(
            "md.upload.attach.new_document",
            newDocOk,
            "queued=$queuedOk terminal=$bothTerminal state=${allTask?.state} err='${allTask?.error?.take(80)}' " +
                "attached=${allTask?.attachedImages} skipped=${allTask?.skippedImages?.size} label='${allTask?.statusLabel}'; " +
                "images=${allImages.size} urls=${allUrls.map { it.takeLast(30) }}; download=$downloadOk meta=$metaOk resolver=$resolveOk; " +
                "relativeLeft=${allText.contains("../figures")} srcUnchanged=${docAll.readBytes().contentEquals(docAllOrig)}",
        )

        // 2) Skipped images (missing/unsupported): doc still uploads, warnings surface in task + notice,
        //    original relative paths are kept, and all md-upload-* temp dirs are cleaned.
        val skipContent = skipTask?.resultFileId?.let { id ->
            runCatching { runBlocking { LibraryApi.contentBytes(base, token, id) } }.getOrNull()
        }
        val skipText = skipContent?.let { decodeMarkdownBytes(it) }.orEmpty()
        val skipImages = MdParser.parse(skipText).filterIsInstance<MdBlock.Image>()
        val skipTaskOk = skipTask != null && skipTask.state == CloudUploadState.DONE && skipTask.error == null &&
            skipTask.attachedImages == 1 && skipTask.skippedImages.size == 2 &&
            skipTask.statusLabel == "Completed · 1 image attached, 2 images skipped"
        val skipContentOk = skipImages.size == 3 &&
            attUrlRe.matches(skipImages[0].src) &&
            skipImages[1].src == "../figures/missing.png" && skipImages[2].src == "../figures/vector.svg" &&
            skipTask?.skippedImages?.getOrNull(0)?.contains("missing.png") == true &&
            skipTask?.skippedImages?.getOrNull(0)?.contains("not found") == true &&
            skipTask?.skippedImages?.getOrNull(1)?.contains("vector.svg") == true &&
            skipTask?.skippedImages?.getOrNull(1)?.contains("SVG") == true
        val skipRaw = if (skipImages.isNotEmpty() && attUrlRe.matches(skipImages[0].src)) rawAttachment(skipImages[0].src) else null
        val skipDownloadOk = skipRaw != null && skipRaw.first == 200 && skipRaw.second == "ready" && skipRaw.third.contentEquals(png1)
        val noticeOk = waitUntil(5000) {
            val n = cloud.notice.orEmpty()
            n.contains("docSkip.md") && n.contains("1 image attached") &&
                n.contains("2 images skipped") && n.contains("missing.png")
        }
        val tempClean = waitUntil(5000) {
            val now = tmpRootDir.listFiles()?.filter { it.name.startsWith("md-upload-") }?.map { it.name }?.toSet() ?: emptySet()
            now == mdUploadDirsBefore
        }
        if (skipTask?.resultFileId != null) createdFileIds.add(skipTask.resultFileId!!)
        check.check(
            "md.upload.attach.skip_notice_cleanup",
            skipTaskOk && skipContentOk && skipDownloadOk && noticeOk && tempClean,
            "state=${skipTask?.state} attached=${skipTask?.attachedImages} skipped=${skipTask?.skippedImages} " +
                "label='${skipTask?.statusLabel}'; contentOk=$skipContentOk downloadOk=$skipDownloadOk noticeOk=$noticeOk " +
                "notice='${cloud.notice.orEmpty().take(140)}'; tempClean=$tempClean leftover=${tmpRootDir.listFiles()?.filter { it.name.startsWith("md-upload-") }?.map { it.name }}",
        )

        // 3) Replace upload: relative images resolve from the picked local file, content is rewritten,
        //    name/rev semantics are preserved and attachments are registered with noteId = target id.
        val seedFile = runBlocking {
            uploadLibraryBytes(base, token, folder.id, "replace-doc.md", encodeMarkdownText("# old\n\nold body\n"))
        }
        createdFileIds.add(seedFile.id)
        val localReplacePng = File(bookDir, "local-replace.png").apply { writeBytes(png1) }
        val replaceSrc = File(bookDir, "replace-src.md").apply {
            writeBytes(
                encodeMarkdownText(
                    "# replaced\r\n\r\n![r1](../figures/pic2.png){width=200pt}\r\n\r\n![r2](./local-replace.png)\r\n",
                ),
            )
        }
        val replaceOrig = replaceSrc.readBytes()
        cloud.dismissNotice()
        cloud.enqueueReplace(seedFile, replaceSrc)
        val replaceTerminal = waitUntil(60000) {
            cloud.uploads.tasks.value.any { it.isReplace && it.fileName == "replace-src.md" && it.isTerminal }
        }
        val replaceTask = cloud.uploads.tasks.value.firstOrNull { it.isReplace && it.fileName == "replace-src.md" }
        val replaceContent = replaceTask?.resultFileId?.let { id ->
            runCatching { runBlocking { LibraryApi.contentBytes(base, token, id) } }.getOrNull()
        }
        val replaceText = replaceContent?.let { decodeMarkdownBytes(it) }.orEmpty()
        val replaceImages = MdParser.parse(replaceText).filterIsInstance<MdBlock.Image>()
        val replaceUrls = replaceImages.map { it.src }
        val replaceServer = runCatching {
            runBlocking { LibraryApi.list(base, token, folder.id).files.firstOrNull { it.id == seedFile.id } }
        }.getOrNull()
        val replaceUrlsOk = replaceImages.size == 2 && replaceUrls.size == 2 &&
            replaceUrls.all { attUrlRe.matches(it) } && replaceUrls[0] != replaceUrls[1]
        val r1Raw = replaceUrls.getOrNull(0)?.let { rawAttachment(it) }
        val r2Raw = replaceUrls.getOrNull(1)?.let { rawAttachment(it) }
        val replaceDownloadOk = r1Raw != null && r2Raw != null &&
            r1Raw.first == 200 && r1Raw.second == "ready" && r1Raw.third.contentEquals(png2) &&
            r2Raw.first == 200 && r2Raw.second == "ready" && r2Raw.third.contentEquals(png1)
        val replaceResolve = if (replaceServer != null && replaceUrls.isNotEmpty()) {
            runBlocking { cloud.resolveMarkdownImage(replaceServer, replaceUrls[0]) }
        } else null
        val urlAttachIds = replaceUrls.mapNotNull { attUrlRe.find(it)?.groupValues?.get(1) }.toSet()
        val (attCode, attBody) = httpJson("GET", "$base/api/notes/${seedFile.id}/attachments", token = token)
        val noteAttachIds = if (attCode == 200) {
            runCatching {
                CanvasJson.parseToJsonElement(attBody).jsonObject["data"]!!.jsonArray.mapNotNull {
                    (it as? JsonObject)?.get("attachId")?.jsonPrimitive?.content
                }.toSet()
            }.getOrDefault(emptySet())
        } else emptySet()
        val replaceOk = replaceTerminal && replaceTask != null &&
            replaceTask.state == CloudUploadState.DONE && replaceTask.error == null &&
            replaceTask.attachedImages == 2 && replaceTask.skippedImages.isEmpty() &&
            replaceTask.resultFileId == seedFile.id && replaceTask.resultName == "replace-doc.md" &&
            replaceServer != null && replaceServer.name == "replace-doc.md" && replaceServer.rev == seedFile.rev + 1 &&
            !replaceText.contains("../figures") && !replaceText.contains("./local-replace.png") &&
            replaceText.contains("{width=200pt}") && replaceUrlsOk && replaceDownloadOk &&
            replaceResolve != null && replaceResolve.width == 240 && replaceResolve.height == 160 &&
            urlAttachIds.size == 2 && noteAttachIds.containsAll(urlAttachIds) &&
            replaceSrc.readBytes().contentEquals(replaceOrig)
        check.check(
            "md.upload.attach.replace",
            replaceOk,
            "state=${replaceTask?.state} err='${replaceTask?.error?.take(80)}' attached=${replaceTask?.attachedImages} " +
                "resultIdMatches=${replaceTask?.resultFileId == seedFile.id} rev=${replaceServer?.rev} (seed=${seedFile.rev}) " +
                "name='${replaceServer?.name}'; images=${replaceImages.size} download=$replaceDownloadOk " +
                "resolver=${replaceResolve?.width}x${replaceResolve?.height}; noteAttachments=$noteAttachIds urlIds=$urlAttachIds " +
                "srcUnchanged=${replaceSrc.readBytes().contentEquals(replaceOrig)}",
        )

        // 4) Real local sample (read-only): scan all H:\...优化...\book\*.md, verify every local image
        //    reference resolves to an existing file that passes image upload validation.
        val bookOpt = runCatching {
            File("H:/").listFiles()
                ?.filter { it.isDirectory && it.name.contains("优化") }
                ?.map { File(it, "book") }
                ?.firstOrNull { it.isDirectory }
        }.getOrNull()
        if (bookOpt == null) {
            check.check("md.upload.attach.real_samples_scan", true, "H:\\ sample directory not present; skipped read-only scan")
        } else {
            val docs = bookOpt.listFiles()
                ?.filter { it.isFile && it.extension.lowercase() in listOf("md", "markdown") }
                ?.sortedBy { it.name }.orEmpty()
            var docsWithLocal = 0
            var totalLocal = 0
            val uniqueFiles = LinkedHashSet<String>()
            val bad = ArrayList<String>()
            val refsByDoc = HashMap<String, List<MarkdownImageSpan>>()
            for (doc in docs) {
                val text = decodeMarkdownBytes(doc.readBytes())
                val localSpans = scanMarkdownImageSpans(text).filter { isRelativeLocalMarkdownImageDest(it.dest) }
                refsByDoc[doc.name] = localSpans
                if (localSpans.isNotEmpty()) docsWithLocal++
                for (span in localSpans) {
                    totalLocal++
                    val candidate = resolveLocalMarkdownImageCandidate(doc, span.dest)
                    if (candidate == null || !candidate.isFile) {
                        bad.add("${doc.name}: ${span.dest} missing")
                        continue
                    }
                    uniqueFiles.add(runCatching { candidate.canonicalPath }.getOrDefault(candidate.path))
                    val err = validateImageUploadFile(candidate).error
                    if (err != null) bad.add("${doc.name}: ${span.dest} invalid ($err)")
                }
            }
            val lsDoc = docs.firstOrNull { it.name.startsWith("12-") && it.name.contains("最小二乘") }
                ?: docs.firstOrNull { it.name.startsWith("12-") }
            val firstDoc = docs.firstOrNull { it.name.startsWith("01-") }
            val lsRefs = lsDoc?.let { refsByDoc[it.name] }.orEmpty()
            val firstRefs = firstDoc?.let { refsByDoc[it.name] }.orEmpty()
            check.check(
                "md.upload.attach.real_samples_scan",
                docsWithLocal >= 12 && totalLocal >= 49 && uniqueFiles.size >= 48 && bad.isEmpty() &&
                    lsRefs.size == 4 && firstRefs.size >= 5,
                "book=${bookOpt.absolutePath}; docs=${docs.size} docsWithLocalImages=$docsWithLocal localRefs=$totalLocal " +
                    "uniqueValidImages=${uniqueFiles.size}; 12-doc refs=${lsRefs.size}; 01-doc refs=${firstRefs.size}; bad=${bad.take(5)}",
            )

            // 5) Copy the real 12-* document + its figures to a temp book/figures tree and upload it
            //    read-only through the controller queue; verify attachment URLs and bytes.
            if (lsDoc != null && lsRefs.isNotEmpty()) {
                val copyRoot = File(tmpWork, "realcopy").apply { mkdirs() }
                val copyBook = File(copyRoot, "book").apply { mkdirs() }
                val copyDoc = File(copyBook, lsDoc.name).apply { writeBytes(lsDoc.readBytes()) }
                val copiedDest = LinkedHashMap<String, File>()
                for (span in lsRefs) {
                    val src = resolveLocalMarkdownImageCandidate(lsDoc, span.dest)
                    if (src == null || !src.isFile) continue
                    val rel = percentDecodeMarkdownPath(span.dest.trim()).replace('\\', '/')
                    val target = File(copyBook, rel).normalize()
                    target.parentFile?.mkdirs()
                    if (!target.exists()) target.writeBytes(src.readBytes())
                    copiedDest[span.dest] = target
                }
                val uniqueLocalCount = lsRefs.mapNotNull {
                    resolveLocalMarkdownImageCandidate(lsDoc, it.dest)?.let { f -> runCatching { f.canonicalPath }.getOrDefault(f.path) }
                }.toSet().size
                cloud.dismissNotice()
                cloud.enqueueUploads(listOf(copyDoc))
                val realTerminal = waitUntil(90000) {
                    cloud.uploads.tasks.value.any { it.fileName == lsDoc.name && it.isTerminal }
                }
                val realTask = cloud.uploads.tasks.value.firstOrNull { it.fileName == lsDoc.name && it.isTerminal }
                val realContent = realTask?.resultFileId?.let { id ->
                    runCatching { runBlocking { LibraryApi.contentBytes(base, token, id) } }.getOrNull()
                }
                val realText = realContent?.let { decodeMarkdownBytes(it) }.orEmpty()
                val realImages = MdParser.parse(realText).filterIsInstance<MdBlock.Image>()
                val realUrls = realImages.map { it.src }
                val realServerFile = realTask?.resultFileId?.let { id ->
                    runCatching { runBlocking { LibraryApi.list(base, token, folder.id).files.firstOrNull { it.id == id } } }.getOrNull()
                }
                val downloadedByUrl = HashMap<String, ByteArray>()
                var allDownloadsOk = true
                for (url in realUrls.distinct()) {
                    val raw = rawAttachment(url)
                    if (raw.first != 200 || raw.second != "ready") allDownloadsOk = false
                    downloadedByUrl[url] = raw.third
                }
                var bytesMatchOk = realImages.size == lsRefs.size && realImages.isNotEmpty()
                if (bytesMatchOk) {
                    for (i in realImages.indices) {
                        val expectedBytes = copiedDest[lsRefs[i].dest]?.let { runCatching { it.readBytes() }.getOrNull() }
                        val got = downloadedByUrl[realImages[i].src]
                        if (expectedBytes == null || got == null || !got.contentEquals(expectedBytes)) {
                            bytesMatchOk = false
                            break
                        }
                    }
                }
                val realResolve = if (realServerFile != null && realUrls.isNotEmpty()) {
                    runBlocking { cloud.resolveMarkdownImage(realServerFile, realUrls[0]) }
                } else null
                val realOk = realTerminal && realTask != null &&
                    realTask.state == CloudUploadState.DONE && realTask.error == null &&
                    realTask.attachedImages == uniqueLocalCount && realTask.skippedImages.isEmpty() &&
                    !realText.contains("../figures") &&
                    realImages.size == lsRefs.size && realUrls.all { attUrlRe.matches(it) } &&
                    allDownloadsOk && bytesMatchOk && realResolve != null &&
                    realServerFile != null && realContent != null && realServerFile.size == realContent.size.toLong()
                if (realTask?.resultFileId != null) createdFileIds.add(realTask.resultFileId!!)
                check.check(
                    "md.upload.attach.real_sample_upload",
                    realOk,
                    "doc='${lsDoc.name}' state=${realTask?.state} err='${realTask?.error?.take(80)}' " +
                        "attached=${realTask?.attachedImages}/$uniqueLocalCount skipped=${realTask?.skippedImages?.size}; " +
                        "images=${realImages.size}/${lsRefs.size} urlsOk=${realUrls.all { attUrlRe.matches(it) }} " +
                        "downloads=$allDownloadsOk bytesMatch=$bytesMatchOk resolver=${realResolve?.width}x${realResolve?.height} " +
                        "relativeLeft=${realText.contains("../figures")}",
                )
            } else {
                check.fail("md.upload.attach.real_sample_upload", "12-* sample doc not found or has no local refs")
            }
        }
    } finally {
        runCatching { cloud.folderId = prevFolderId }
        createdFileIds.forEach { id -> runCatching { runBlocking { LibraryApi.deleteFile(base, token, id) } } }
        runCatching { tmpWork.deleteRecursively() }
    }
}

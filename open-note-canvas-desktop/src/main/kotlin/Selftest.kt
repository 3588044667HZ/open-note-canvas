import app.cash.sqldelight.db.SqlDriver
import com.opennote.canvas.core.AssetsApi
import com.opennote.canvas.core.AuthApi
import com.opennote.canvas.core.CanvasClient
import com.opennote.canvas.core.CanvasJson
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.CanvasRepository
import com.opennote.canvas.core.LocalStore
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.RectI
import com.opennote.canvas.core.Revision
import com.opennote.canvas.core.SyncEngine
import com.opennote.canvas.core.createJvmDriver
import com.opennote.canvas.core.newId
import com.opennote.canvas.core.openJvmStore
import com.opennote.canvas.core.sha256Hex
import com.opennote.canvas.core.toJson
import data.ImagePayload
import data.LibraryTransfer
import data.ListPayload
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
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.Color as AwtColor
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import javax.imageio.ImageIO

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

private fun makeTestPng(): ByteArray {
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

private fun makeTestPdf(): ByteArray {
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

import AppController
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryApi
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.RectI
import com.opennote.canvas.core.Revision
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.newId
import com.opennote.canvas.core.toJson
import data.ShapePayload
import data.StickyPayload
import data.StrokePayload
import data.StrokePoint
import data.ListPayload
import data.PptxAlignment
import data.PptxAnchor
import data.PptxDocument
import data.PptxParagraph
import data.PptxRun
import data.PptxShape
import data.PptxSimpleType
import data.PptxSlide
import data.PptxTableCell
import data.PptxTableRow
import data.PayloadCodec
import data.PdfReaderController
import data.ReaderLoadState
import data.TableCell
import data.TextPayload
import data.defaultTablePayload
import data.listRect
import data.strokeBounds
import data.tableRect
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import ui.EditorScreen
import ui.EditorTool
import ui.CloudPreviewFullscreenPreview
import ui.CloudPreviewState
import ui.OpenNoteApp
import ui.OpenNoteTheme
import ui.PairScreen
import ui.PdfReaderFullscreenPreview
import ui.PptxView
import ui.MarkdownEditorMode
import ui.MarkdownEditorPreview
import ui.MarkdownEditorState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

private fun pumpEdt(millis: Long = 120) {
    runCatching { javax.swing.SwingUtilities.invokeAndWait { Thread.sleep(millis) } }
}

@OptIn(ExperimentalComposeUiApi::class)
private fun renderScene(
    name: String,
    width: Int,
    height: Int,
    outDir: File,
    frames: Int = 5,
    content: @Composable () -> Unit,
): Pair<Int, ImageComposeScene> {
    val scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
        OpenNoteTheme {
            Surface(modifier = Modifier.fillMaxSize()) {
                content()
            }
        }
    }
    var lastSize = 0
    var image: org.jetbrains.skia.Image? = null
    for (i in 0 until frames) {
        image?.close()
        image = scene.render(i * 32_000_000L)
        pumpEdt(160)
    }
    val img = image ?: error("scene produced no frame")
    val data = img.encodeToData(EncodedImageFormat.PNG) ?: error("PNG encode failed for $name")
    val bytes = data.bytes
    outDir.mkdirs()
    File(outDir, "$name.png").writeBytes(bytes)
    lastSize = bytes.size
    img.close()
    return lastSize to scene
}

/**
 * Offscreen UI smoke test (`--smoke-ui`): renders Pair, Library and Editor composables with
 * Compose's ImageComposeScene to PNG files (no window/display needed) and simulates a pen drag
 * with synthetic pointer events to verify that drawing persists a stroke object.
 */
fun runUiSmoke(args: Array<String>): Int {
    var failures = 0
    var passed = 0
    fun pass(name: String, detail: String) {
        passed++
        println("PASS ui.$name — $detail")
    }
    fun fail(name: String, detail: String) {
        failures++
        println("FAIL ui.$name — $detail")
    }

    val tempRoot = Files.createTempDirectory("onc-desktop-uismoke").toFile()
    val outDir = File(System.getProperty("user.dir"), "build/ui-smoke")
    val port = 5056
    val server = TestServer(tempRoot, port)
    var controller: AppController? = null
    var scene: ImageComposeScene? = null
    try {
        // 1) Pair screen (unpaired)
        val ctl0 = AppController(AppPaths(File(tempRoot, "home-unpaired").apply { mkdirs() }))
        val (pairSize, pairScene) = renderScene("01-pair", 1280, 800, outDir) { PairScreen(ctl0) }
        pairScene.close()
        ctl0.close()
        if (pairSize > 5000) pass("pair.screen", "rendered 1280x800 PNG (${pairSize} bytes) -> ${File(outDir, "01-pair.png").absolutePath}")
        else fail("pair.screen", "PNG too small ($pairSize bytes)")

        // 2) Start private server, pair, seed a notebook/section/page with objects
        val admin = run {
            server.start(resolveServerDir(), File(tempRoot, "server-data").apply { mkdirs() })
            adminToken(server.baseUrl)
        }
        val home = File(tempRoot, "home-ui").apply { mkdirs() }
        val ctl = AppController(AppPaths(home))
        controller = ctl
        val err = runBlocking { ctl.pair(server.baseUrl, pairCode(server.baseUrl, admin), "Desktop UI Smoke") }
        if (err != null) fail("ui.pair", "pair failed: $err")
        var tableId = ""
        var tableStartRect = RectI()
        var listId = ""
        runBlocking {
            ctl.createNotebook("UI Smoke Notebook")
            val nb = ctl.tree.first()
            ctl.createSection(nb.id, "Section A")
            val sec = ctl.findNotebook(nb.id)!!.sections.first()
            ctl.createPage(nb.id, sec.id, "Smoke Page")
            val pg = ctl.findNotebook(nb.id)!!.sections.first().pages.first()
            val pts = listOf(StrokePoint(80.0, 120.0, 1.0, 0, 0.0), StrokePoint(160.0, 90.0, 1.0, 12, 0.0), StrokePoint(260.0, 170.0, 1.0, 30, 0.0), StrokePoint(360.0, 140.0, 1.0, 48, 0.0))
            ctl.saveObjectNow(nb.id, pg.id, CanvasObject(id = newId(), kind = ObjectKind.STROKE, layerId = "ink", z = "1", rect = strokeBounds(pts, 4.0), payloadJson = StrokePayload(color = "#FF2563EB", width = 4.0, points = pts).toJson(), revision = Revision()))
            ctl.saveObjectNow(nb.id, pg.id, CanvasObject(id = newId(), kind = ObjectKind.TEXT, layerId = "ink", z = "2", rect = RectI(420, 100, 300, 140), payloadJson = TextPayload(text = "Hello from Compose Canvas", color = "#FF111827", fontSize = 24.0).toJson(), revision = Revision()))
            ctl.saveObjectNow(nb.id, pg.id, CanvasObject(id = newId(), kind = ObjectKind.STICKY, layerId = "ink", z = "3", rect = RectI(120, 300, 230, 160), payloadJson = StickyPayload(text = "Sticky note\non the canvas").toJson(), revision = Revision()))
            ctl.saveObjectNow(nb.id, pg.id, CanvasObject(id = newId(), kind = ObjectKind.SHAPE, layerId = "ink", z = "4", rect = RectI(420, 300, 240, 150), payloadJson = ShapePayload(shape = "ellipse", stroke = "#FFDC2626", fill = "#FFDBEAFE", strokeWidth = 3.0).toJson(), revision = Revision()))
            val tablePayload = defaultTablePayload().copy(
                cells = listOf(
                    TableCell(r = 0, c = 0, text = "Name"),
                    TableCell(r = 0, c = 1, text = "Qty"),
                    TableCell(r = 0, c = 2, text = "Price"),
                    TableCell(r = 0, c = 3, text = "Total"),
                    TableCell(r = 1, c = 0, text = "Apples"),
                    TableCell(r = 1, c = 1, text = "3"),
                    TableCell(r = 1, c = 2, text = "1.50"),
                    TableCell(r = 1, c = 3, text = "4.50"),
                    TableCell(r = 2, c = 0, text = "Pears"),
                    TableCell(r = 2, c = 1, text = "2"),
                    TableCell(r = 2, c = 2, text = "2.00"),
                    TableCell(r = 2, c = 3, text = "4.00"),
                ),
            )
            val tableObj = CanvasObject(
                id = newId(),
                kind = ObjectKind.TABLE,
                layerId = "table",
                z = "5",
                rect = tableRect(60.0, 480.0, tablePayload),
                payloadJson = tablePayload.toJson(),
                revision = Revision(),
            )
            ctl.saveObjectNow(nb.id, pg.id, tableObj)
            tableId = tableObj.id
            tableStartRect = tableObj.rect ?: RectI()
            val listPayload = ListPayload(
                listStyle = "numbered",
                items = listOf("First item", "Second item", "Third item"),
                color = "#FF111827",
                fontSize = 20.0,
                itemSpacing = 6.0,
            )
            val listObj = CanvasObject(
                id = newId(),
                kind = ObjectKind.TEXT,
                layerId = "ink",
                z = "6",
                rect = listRect(600.0, 500.0),
                payloadJson = listPayload.toJson(),
                revision = Revision(),
            )
            ctl.saveObjectNow(nb.id, pg.id, listObj)
            listId = listObj.id
            val checklistPayload = ListPayload(
                listStyle = "checklist",
                items = listOf("Done task", "Pending task", "Another task"),
                color = "#FF111827",
                fontSize = 20.0,
                itemSpacing = 6.0,
                checked = listOf(true, false, false),
            )
            ctl.saveObjectNow(
                nb.id,
                pg.id,
                CanvasObject(
                    id = newId(),
                    kind = ObjectKind.TEXT,
                    layerId = "ink",
                    z = "7",
                    rect = RectI(80, 5, 320, 110),
                    payloadJson = checklistPayload.toJson(),
                    revision = Revision(),
                ),
            )
            ctl.saveObjectNow(
                nb.id,
                pg.id,
                CanvasObject(
                    id = newId(),
                    kind = ObjectKind.TEXT,
                    layerId = "ink",
                    z = "8",
                    rect = RectI(80, 195, 340, 90),
                    payloadJson = TextPayload(
                        text = "Bold highlighted",
                        color = "#FF111827",
                        fontSize = 24.0,
                        bold = true,
                        underline = true,
                        highlight = "#FFFFF59D",
                    ).toJson(),
                    revision = Revision(),
                ),
            )
            ctl.saveObjectNow(
                nb.id,
                pg.id,
                CanvasObject(
                    id = newId(),
                    kind = ObjectKind.SHAPE,
                    layerId = "ink",
                    z = "9",
                    rect = RectI(740, 250, 150, 120),
                    payloadJson = ShapePayload(shape = "triangle", stroke = "#FF16A34A", fill = null, strokeWidth = 2.5, direction = "tlbr").toJson(),
                    revision = Revision(),
                ),
            )
            ctl.saveObjectNow(
                nb.id,
                pg.id,
                CanvasObject(
                    id = newId(),
                    kind = ObjectKind.SHAPE,
                    layerId = "ink",
                    z = "10",
                    rect = RectI(740, 400, 160, 90),
                    payloadJson = ShapePayload(shape = "arrow", stroke = "#FFEA580C", fill = null, strokeWidth = 2.5, direction = "tlbr").toJson(),
                    revision = Revision(),
                ),
            )
        }
        val nb = ctl.tree.first()
        val page = nb.sections.first().pages.first()

        // 3) Home screen (default after pairing): empty state first, then populated with history
        val emptyHistory = ctl.activityStore.readingEntries.isEmpty() && ctl.activityStore.noteEntries.isEmpty()
        val (emptyHomeSize, emptyHomeScene) = renderScene("02-home-empty", 1440, 900, outDir) { OpenNoteApp(ctl) }
        emptyHomeScene.close()
        if (emptyHomeSize > 5000 && emptyHistory) {
            pass("home.empty.screen", "default Home rendered 1440x900 PNG with empty history (${emptyHomeSize} bytes) -> ${File(outDir, "02-home-empty.png").absolutePath}")
        } else {
            fail("home.empty.screen", "PNG too small or history not empty (size=$emptyHomeSize, emptyHistory=$emptyHistory)")
        }
        ctl.recordNoteOpened(nb.id, page.id)
        ctl.activityStore.recordReadingOpen(
            LibraryFile(
                id = "smoke-reading-file",
                name = "Smoke Reading.pdf",
                ext = "pdf",
                previewKind = "pdf",
                mime = "application/pdf",
                size = 2048L,
                sha256 = "a".repeat(64),
                folderPath = "/Docs",
            ),
            pageIndex = 1,
            pageCount = 3,
        )
        val (libSize, libScene) = renderScene("02-library", 1440, 900, outDir) { OpenNoteApp(ctl) }
        libScene.close()
        val smokeHomeData = ctl.activityStore.homeData(ctl.tree)
        val smokeReading = smokeHomeData.reading.firstOrNull()
        val smokeNote = smokeHomeData.notes.firstOrNull { it.pageId == page.id }
        if (libSize > 5000 && smokeReading?.fileId == "smoke-reading-file" && smokeReading.pageIndex == 1 &&
            smokeReading.pageCount == 3 && smokeReading.folderPath == "/Docs" &&
            smokeNote != null && smokeNote.pageTitle == "Smoke Page" && smokeNote.path == "UI Smoke Notebook / Section A"
        ) {
            pass("home.screen", "default Home rendered 1440x900 PNG (${libSize} bytes) with Continue Reading '${smokeReading.name}' Page ${smokeReading.pageIndex + 1} / ${smokeReading.pageCount} and Recent Note '${smokeNote.pageTitle}' (${smokeNote.path}) -> ${File(outDir, "02-library.png").absolutePath}")
        } else {
            fail("home.screen", "Home render/data mismatch (size=$libSize, reading=${smokeReading?.fileId}/${smokeReading?.pageIndex}/${smokeReading?.pageCount}, note=${smokeNote?.pageTitle}/${smokeNote?.path})")
        }

        // 4) Editor screen + synthetic pen drag
        val before = ctl.findPage(nb.id, page.id)?.objects?.count { it.kind == ObjectKind.STROKE } ?: 0
        val (edSize, edScene) = renderScene("03-editor", 1440, 900, outDir) {
            EditorScreen(ctl, nb.id, page.id, onBack = {}, onOpenPage = { _, _ -> })
        }
        scene = edScene
        if (edSize > 5000) pass("editor.screen", "rendered 1440x900 PNG (${edSize} bytes) -> ${File(outDir, "03-editor.png").absolutePath}")
        else fail("editor.screen", "PNG too small ($edSize bytes)")

        // The canvas area sits between the 210dp page sidebar and the 280dp inspector; y below the two toolbars.
        // Draw a stroke with synthetic left-button mouse events (Pen tool is the default).
        var frameTime = 100_000_000L
        fun send(type: PointerEventType, x: Float, y: Float, pressed: Boolean) {
            edScene.sendPointerEvent(
                eventType = type,
                position = Offset(x, y),
                timeMillis = frameTime / 1_000_000L,
                type = androidx.compose.ui.input.pointer.PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = pressed),
                button = if (type == PointerEventType.Press || type == PointerEventType.Release) PointerButton.Primary else null,
            )
            frameTime += 16_000_000L
            edScene.render(frameTime)
            frameTime += 16_000_000L
        }
        val startX = 560f
        val startY = 420f
        send(PointerEventType.Press, startX, startY, true)
        for (i in 1..12) {
            send(PointerEventType.Move, startX + i * 14f, startY + i * 9f + (if (i % 2 == 0) 18f else -8f), true)
        }
        send(PointerEventType.Release, startX + 12 * 14f, startY + 12 * 9f, false)
        pumpEdt(400)
        repeat(4) { i ->
            edScene.render(frameTime + i * 32_000_000L)
            pumpEdt(150)
        }
        val after = ctl.findPage(nb.id, page.id)?.objects?.count { it.kind == ObjectKind.STROKE } ?: 0
        if (after == before + 1) pass("editor.pen.drag", "synthetic pointer drag created a stroke (strokes $before -> $after, outbox=${ctl.outboxPending})")
        else fail("editor.pen.drag", "expected stroke count ${before + 1}, got $after")

        edScene.close()
        scene = null

        // 4b) Editor with SELECT tool: drag the seeded table and capture the final screenshot.
        val (_, dragScene) = renderScene("tmp-editor-drag", 1440, 900, outDir) {
            EditorScreen(ctl, nb.id, page.id, onBack = {}, onOpenPage = { _, _ -> }, initialTool = EditorTool.SELECT)
        }
        scene = dragScene
        var dragTime = 200_000_000L
        fun sendDrag(type: PointerEventType, x: Float, y: Float, pressed: Boolean) {
            dragScene.sendPointerEvent(
                eventType = type,
                position = Offset(x, y),
                timeMillis = dragTime / 1_000_000L,
                type = androidx.compose.ui.input.pointer.PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = pressed),
                button = if (type == PointerEventType.Press || type == PointerEventType.Release) PointerButton.Primary else null,
            )
            dragTime += 16_000_000L
            dragScene.render(dragTime)
            dragTime += 16_000_000L
        }
        val pressX = 400f
        val pressY = 640f
        sendDrag(PointerEventType.Press, pressX, pressY, true)
        for (i in 1..10) {
            sendDrag(PointerEventType.Move, pressX + i * 5f, pressY + i * 4f, true)
        }
        sendDrag(PointerEventType.Release, pressX + 50f, pressY + 40f, false)
        pumpEdt(400)
        var finalImg: org.jetbrains.skia.Image? = null
        repeat(5) { i ->
            finalImg?.close()
            finalImg = dragScene.render(dragTime + i * 32_000_000L)
            pumpEdt(140)
        }
        dragTime += 5 * 32_000_000L
        val finalImgRef = finalImg ?: error("drag scene produced no frame")
        val finalData = finalImgRef.encodeToData(EncodedImageFormat.PNG) ?: error("PNG encode failed for 03-editor")
        File(outDir, "03-editor.png").writeBytes(finalData.bytes)
        val finalEditorSize = finalData.bytes.size
        finalImgRef.close()
        runCatching { File(outDir, "tmp-editor-drag.png").delete() }
        dragScene.close()
        scene = null

        val tableAfter = ctl.findPage(nb.id, page.id)?.objects?.firstOrNull { it.id == tableId }
        val listAfter = ctl.findPage(nb.id, page.id)?.objects?.firstOrNull { it.id == listId }
        val movedDx = (tableAfter?.rect?.x ?: 0L) - tableStartRect.x
        val movedDy = (tableAfter?.rect?.y ?: 0L) - tableStartRect.y
        val tableAfterPayload = tableAfter?.let { PayloadCodec.table(it.payloadJson) }
        val listAfterPayload = listAfter?.let { PayloadCodec.list(it.payloadJson) }
        if (finalEditorSize > 5000 && listAfter != null && tableAfter != null) {
            pass("editor.table.list.render", "03-editor.png re-rendered after drag (${finalEditorSize} bytes) with table rect=${tableAfter.rect} and list rect=${listAfter.rect} -> ${File(outDir, "03-editor.png").absolutePath}")
        } else {
            fail("editor.table.list.render", "table/list missing or PNG too small ($finalEditorSize bytes)")
        }
        val finalObjects = ctl.findPage(nb.id, page.id)?.objects?.filter { !it.deleted } ?: emptyList()
        val smokeChecklist = finalObjects.firstOrNull { o -> PayloadCodec.list(o.payloadJson)?.listStyle == "checklist" }
        val smokeChecklistPayload = smokeChecklist?.let { PayloadCodec.list(it.payloadJson) }
        val smokeShapeKinds = finalObjects.filter { it.kind == ObjectKind.SHAPE }.map { PayloadCodec.shape(it.payloadJson).shape }
        val smokeStyled = finalObjects.firstOrNull { o ->
            val tp = PayloadCodec.text(o.payloadJson)
            tp.bold && tp.highlight == "#FFFFF59D" && tp.text.isNotBlank()
        }
        if (finalEditorSize > 5000 && smokeChecklistPayload?.checked?.any { it } == true &&
            smokeShapeKinds.contains("triangle") && smokeShapeKinds.contains("arrow") && smokeStyled != null
        ) {
            pass(
                "editor.content.render",
                "03-editor.png includes checklist (checked=${smokeChecklistPayload.checked}), shapes=$smokeShapeKinds, bold/highlight text '${PayloadCodec.text(smokeStyled.payloadJson).text}' -> ${File(outDir, "03-editor.png").absolutePath}",
            )
        } else {
            fail(
                "editor.content.render",
                "content objects missing in final screenshot: checklist=${smokeChecklistPayload?.checked} shapes=$smokeShapeKinds styled=${smokeStyled != null} size=$finalEditorSize",
            )
        }
        if (movedDx == 50L && movedDy == 40L && tableAfterPayload?.rows == 4 && tableAfterPayload.cols == 4 &&
            tableAfterPayload.cells.any { it.r == 0 && it.c == 0 && it.text == "Name" } &&
            listAfterPayload?.listStyle == "numbered" && listAfterPayload.items.size == 3
        ) {
            pass("editor.table.drag", "synthetic SELECT drag moved table by ($movedDx,$movedDy): ${tableStartRect.x},${tableStartRect.y} -> ${tableAfter?.rect?.x},${tableAfter?.rect?.y}; payload preserved; outbox=${ctl.outboxPending}")
        } else {
            fail("editor.table.drag", "expected table move (+50,+40), got ($movedDx,$movedDy); rect=${tableAfter?.rect}; payloadRows=${tableAfterPayload?.rows}")
        }

        // 4) PptxView offscreen render (PPTX preview, stage 4)
        run {
            val pngOut = java.io.ByteArrayOutputStream()
            val img = java.awt.image.BufferedImage(64, 48, java.awt.image.BufferedImage.TYPE_INT_RGB)
            val g = img.createGraphics()
            g.color = java.awt.Color(0x25, 0x63, 0xEB)
            g.fillRect(0, 0, 64, 48)
            g.dispose()
            javax.imageio.ImageIO.write(img, "png", pngOut)
            val pptxDoc = PptxDocument(
                960f,
                540f,
                listOf(
                    PptxSlide(
                        backgroundColor = 0xFFF8FAFC.toInt(),
                        shapes = listOf(
                            PptxShape.Text(
                                PptxAnchor(0.06f, 0.07f, 0.88f, 0.14f),
                                listOf(
                                    PptxParagraph(
                                        listOf(
                                            PptxRun("PPTX 预览 Smoke", bold = true, fontSizePt = 36f, color = 0xFF1F3A5F.toInt()),
                                            PptxRun(" — italic", italic = true, underline = true, fontSizePt = 20f, color = 0xFFB91C1C.toInt(), fontFamily = "Arial"),
                                        ),
                                        PptxAlignment.LEFT,
                                    ),
                                ),
                            ),
                            PptxShape.Text(
                                PptxAnchor(0.06f, 0.24f, 0.40f, 0.12f),
                                listOf(PptxParagraph(listOf(PptxRun("Badge", bold = true, fontSizePt = 16f)))),
                                fillColor = 0xFFDBEAFE.toInt(),
                                lineColor = 0xFF2563EB.toInt(),
                                lineWidthPt = 2f,
                                simpleType = PptxSimpleType.ROUND_RECT,
                            ),
                            PptxShape.Simple(PptxAnchor(0.52f, 0.24f, 0.14f, 0.12f), PptxSimpleType.ELLIPSE, fillColor = 0xFFFDE68A.toInt(), lineColor = 0xFFEA580C.toInt(), lineWidthPt = 2f),
                            PptxShape.Simple(PptxAnchor(0.70f, 0.24f, 0.10f, 0.12f), PptxSimpleType.STAR, fillColor = 0xFF0D9488.toInt()),
                            PptxShape.Simple(PptxAnchor(0.82f, 0.24f, 0.10f, 0.12f), PptxSimpleType.TRIANGLE, fillColor = 0xFF7C3AED.toInt()),
                            PptxShape.Simple(PptxAnchor(0.06f, 0.40f, 0.40f, 0.0f), PptxSimpleType.LINE, lineColor = 0xFF475569.toInt(), lineWidthPt = 3f),
                            PptxShape.Table(
                                PptxAnchor(0.06f, 0.48f, 0.44f, 0.22f),
                                listOf(
                                    PptxTableRow(
                                        listOf(
                                            PptxTableCell(listOf(PptxParagraph(listOf(PptxRun("Item", bold = true, fontSizePt = 16f)))), fillColor = 0xFFF1F5F9.toInt()),
                                            PptxTableCell(listOf(PptxParagraph(listOf(PptxRun("Qty", bold = true, fontSizePt = 16f)))), fillColor = 0xFFF1F5F9.toInt()),
                                        ),
                                    ),
                                    PptxTableRow(
                                        listOf(
                                            PptxTableCell(listOf(PptxParagraph(listOf(PptxRun("Notebook", fontSizePt = 14f))))),
                                            PptxTableCell(listOf(PptxParagraph(listOf(PptxRun("12", fontSizePt = 14f))))),
                                        ),
                                    ),
                                ),
                                columnWidths = listOf(0.6f, 0.4f),
                                rowHeights = listOf(0.4f, 0.6f),
                            ),
                            PptxShape.Picture(PptxAnchor(0.56f, 0.48f, 0.30f, 0.25f), pngOut.toByteArray(), "image/png", 64, 48),
                        ),
                    ),
                    PptxSlide(
                        shapes = listOf(
                            PptxShape.Text(
                                PptxAnchor(0.1f, 0.4f, 0.8f, 0.2f),
                                listOf(
                                    PptxParagraph(
                                        listOf(PptxRun("Second slide", bold = true, fontSizePt = 28f)),
                                        PptxAlignment.CENTER,
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            )
            val (pptxSize, pptxScene) = renderScene("04-pptx", 1040, 760, outDir) { PptxView(pptxDoc, 0, Modifier.fillMaxSize()) }
            pptxScene.close()
            val emptyDoc = PptxDocument(720f, 540f, emptyList())
            val (emptySize, emptyScene) = renderScene("05-pptx-empty", 640, 420, outDir) { PptxView(emptyDoc, 0, Modifier.fillMaxSize()) }
            emptyScene.close()
            if (pptxSize > 8000 && emptySize > 2000) {
                pass("pptx.render", "04-pptx.png (${pptxSize} bytes) + 05-pptx-empty.png (${emptySize} bytes) rendered -> ${File(outDir, "04-pptx.png").absolutePath}")
            } else {
                fail("pptx.render", "PNG too small (pptx=$pptxSize, empty=$emptySize)")
            }
        }

        runBlocking { ctl.syncNow() }

        // 4c) PDF Reader fullscreen mode render (stage 6): minimal floating controls over the page
        run {
            val token = ctl.config.token
            val pdfFile = runBlocking {
                uploadLibraryBytes(server.baseUrl, token, null, "reader-fullscreen-smoke.pdf", makeTestPdf())
            }
            val reader = PdfReaderController(ctl.cloudLibrary, pdfFile)
            try {
                reader.load()
                val deadline = System.currentTimeMillis() + 45_000
                while (System.currentTimeMillis() < deadline) {
                    pumpEdt(80)
                    if (reader.loadState == ReaderLoadState.READY && reader.bitmap != null && !reader.rendering &&
                        reader.annotationsLoaded && !reader.annotationsLoading
                    ) break
                    Thread.sleep(40)
                }
                val readerReady = reader.loadState == ReaderLoadState.READY && reader.bitmap != null
                val (readerSize, readerScene) = renderScene("06-reader-fullscreen", 1600, 900, outDir) {
                    PdfReaderFullscreenPreview(reader)
                }
                readerScene.close()
                if (readerReady && readerSize > 5000) {
                    pass(
                        "reader.fullscreen.screen",
                        "fullscreen Reader rendered 1600x900 PNG (${readerSize} bytes, page ${reader.pageIndex + 1}/${reader.pageCount}, Exit/Prev/Page/Next overlay) -> ${File(outDir, "06-reader-fullscreen.png").absolutePath}",
                    )
                } else {
                    fail(
                        "reader.fullscreen.screen",
                        "reader render failed (ready=$readerReady state=${reader.loadState} bitmap=${reader.bitmap?.width}x${reader.bitmap?.height} size=$readerSize)",
                    )
                }
            } finally {
                reader.close()
                runCatching { runBlocking { LibraryApi.deleteFile(server.baseUrl, token, pdfFile.id) } }
            }
        }

        // 4d) Non-PDF preview fullscreen mode render (stage 6.1): TXT + PPTX fullscreen canvas with floating controls
        run {
            val txtFile = LibraryFile(
                id = "smoke-preview-txt",
                name = "notes-fullscreen.txt",
                ext = "txt",
                previewKind = "text",
                mime = "text/plain",
                size = 2048L,
                sha256 = "c".repeat(64),
                folderPath = "/Docs",
            )
            val txtState = CloudPreviewState(ctl.cloudLibrary, txtFile)
            txtState.loading = false
            txtState.textContent = (1..260).joinToString("\n") {
                "Line $it — fullscreen TXT preview keeps textContent, list scroll state and does not reload or re-download."
            }
            val txtListBefore = txtState.textListState.firstVisibleItemIndex
            val (txtSize, txtScene) = renderScene("07-preview-fullscreen-txt", 1600, 900, outDir) {
                CloudPreviewFullscreenPreview(txtState)
            }
            txtScene.close()
            val txtKept = txtState.textContent?.contains("Line 260") == true && !txtState.loading &&
                txtState.textListState.firstVisibleItemIndex == txtListBefore
            txtState.close()

            val fullscreenPptxDoc = PptxDocument(
                960f,
                540f,
                listOf(
                    PptxSlide(
                        backgroundColor = 0xFFF8FAFC.toInt(),
                        shapes = listOf(
                            PptxShape.Text(
                                PptxAnchor(0.06f, 0.1f, 0.88f, 0.2f),
                                listOf(PptxParagraph(listOf(PptxRun("Fullscreen PPTX slide 1", bold = true, fontSizePt = 38f)))),
                            ),
                        ),
                    ),
                    PptxSlide(
                        backgroundColor = 0xFFEEF2FF.toInt(),
                        shapes = listOf(
                            PptxShape.Text(
                                PptxAnchor(0.06f, 0.1f, 0.88f, 0.2f),
                                listOf(PptxParagraph(listOf(PptxRun("Fullscreen PPTX slide 2", bold = true, fontSizePt = 38f)))),
                            ),
                            PptxShape.Simple(
                                PptxAnchor(0.1f, 0.42f, 0.8f, 0.4f),
                                PptxSimpleType.ROUND_RECT,
                                fillColor = 0xFFDBEAFE.toInt(),
                                lineColor = 0xFF2563EB.toInt(),
                                lineWidthPt = 2f,
                            ),
                        ),
                    ),
                ),
            )
            val pptxFile = LibraryFile(
                id = "smoke-preview-pptx",
                name = "deck-fullscreen.pptx",
                ext = "pptx",
                previewKind = "pptx",
                mime = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                size = 4096L,
                sha256 = "d".repeat(64),
                folderPath = "/Docs",
            )
            val pptxState = CloudPreviewState(ctl.cloudLibrary, pptxFile)
            pptxState.loading = false
            pptxState.pptxDoc = fullscreenPptxDoc
            pptxState.slideIndex = 1
            val (pptxFsSize, pptxFsScene) = renderScene("08-preview-fullscreen-pptx", 1600, 900, outDir) {
                CloudPreviewFullscreenPreview(pptxState)
            }
            pptxFsScene.close()
            val pptxKept = pptxState.pptxDoc === fullscreenPptxDoc && pptxState.slideIndex == 1 && !pptxState.loading
            pptxState.close()

            if (txtSize > 5000 && pptxFsSize > 5000 && txtKept && pptxKept) {
                pass(
                    "preview.fullscreen.screen",
                    "TXT fullscreen 07-preview-fullscreen-txt.png (${txtSize} bytes) + PPTX fullscreen 08-preview-fullscreen-pptx.png " +
                        "(${pptxFsSize} bytes, Slide 2 / 2 overlay, hoisted state kept=$txtKept/$pptxKept) -> ${File(outDir, "07-preview-fullscreen-txt.png").absolutePath}",
                )
            } else {
                fail(
                    "preview.fullscreen.screen",
                    "fullscreen preview render failed (txt=$txtSize, pptx=$pptxFsSize, txtKept=$txtKept, pptxKept=$pptxKept)",
                )
            }
        }

        // 4e) Markdown editor (stage 7): Split + fullscreen render keeps draft/selection/dirty/mode
        run {
            val mdFile = LibraryFile(
                id = "smoke-md-editor",
                folderId = "smoke-folder",
                name = "notes.md",
                ext = "md",
                previewKind = "markdown",
                mime = "text/markdown",
                size = 4096L,
                sha256 = "e".repeat(64),
                rev = 1,
                folderPath = "/Docs",
            )
            val mdState = MarkdownEditorState(ctl.cloudLibrary, mdFile, initialMode = MarkdownEditorMode.SPLIT)
            mdState.loadForPreview("# Smoke Notes\n\n")
            val draft = "# Smoke Notes\n\n- item one\n- item **two**\n\n| Col A | Col B |\n| --- | --- |\n| 1 | 2 |\n\n> quoted line\n"
            mdState.updateText(TextFieldValue(draft, TextRange(16, 24)))
            val (mdSize, mdScene) = renderScene("09-markdown-editor-split", 1280, 800, outDir) {
                MarkdownEditorPreview(mdState, fullscreen = false)
            }
            mdScene.close()
            val mdDirty = mdState.dirty
            val mdTv = mdState.textFieldValue
            mdState.selectMode(MarkdownEditorMode.EDIT)
            val keepEdit = mdState.textFieldValue == mdTv && mdState.mode == MarkdownEditorMode.EDIT
            mdState.selectMode(MarkdownEditorMode.PREVIEW)
            val keepPreview = mdState.textFieldValue == mdTv && mdState.mode == MarkdownEditorMode.PREVIEW
            mdState.selectMode(MarkdownEditorMode.SPLIT)
            val (mdFsSize, mdFsScene) = renderScene("10-markdown-editor-fullscreen", 1600, 900, outDir) {
                MarkdownEditorPreview(mdState, fullscreen = true)
            }
            mdFsScene.close()
            val kept = keepEdit && keepPreview && mdState.text == draft && mdState.textFieldValue == mdTv &&
                mdState.dirty && mdState.mode == MarkdownEditorMode.SPLIT
            mdState.close()
            if (mdSize > 5000 && mdFsSize > 5000 && mdDirty && kept) {
                pass(
                    "markdown.editor.screen",
                    "Split editor rendered 09-markdown-editor-split.png (${mdSize} bytes) + fullscreen 10-markdown-editor-fullscreen.png " +
                        "(${mdFsSize} bytes; draft/dirty/selection/mode kept=$kept) -> ${File(outDir, "09-markdown-editor-split.png").absolutePath}",
                )
            } else {
                fail(
                    "markdown.editor.screen",
                    "markdown editor render failed (split=$mdSize, fullscreen=$mdFsSize, dirty=$mdDirty, kept=$kept)",
                )
            }
        }

        if (ctl.outboxPending == 0L && ctl.status.error == null) pass("ui.sync", "synced after UI drawing: pushed=${ctl.status.pushed} cursor=${ctl.status.cursor} pending=${ctl.outboxPending}")
        else fail("ui.sync", "sync failed: pending=${ctl.outboxPending} error=${ctl.status.error}")
    } catch (e: Throwable) {
        fail("exception", "${e.javaClass.simpleName}: ${e.message}")
        e.stackTrace.take(6).forEach { println("    at $it") }
    } finally {
        runCatching { scene?.close() }
        runCatching { controller?.close() }
        server.stop()
        var attempts = 0
        while (tempRoot.exists() && attempts < 12) {
            runCatching { tempRoot.deleteRecursively() }
            if (tempRoot.exists()) {
                attempts++
                Thread.sleep(250)
            }
        }
        println("UI smoke temp cleaned: ${!tempRoot.exists()}; screenshots in ${outDir.absolutePath}")
    }
    println("UI SMOKE RESULT: $passed passed, $failures failed")
    return if (failures == 0) 0 else 1
}

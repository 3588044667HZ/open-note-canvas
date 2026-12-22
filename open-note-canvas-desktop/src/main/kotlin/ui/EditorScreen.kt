package ui

import AppController
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.CanvasPage
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.RectI
import com.opennote.canvas.core.Revision
import com.opennote.canvas.core.toJson
import data.CellStyle
import data.ListPayload
import data.PayloadCodec
import data.SHAPE_KINDS
import data.StickyPayload
import data.TableCell
import data.TableColumn
import data.TablePayload
import data.TextPayload
import data.defaultListPayload
import data.defaultTablePayload
import data.heightUnits
import data.normalizeChecked
import data.normalized
import data.parseHexColor
import data.widthUnits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

private fun editorToolIcon(tool: EditorTool): String = when (tool) {
    EditorTool.HAND -> Bi.HAND_INDEX
    EditorTool.PEN -> Bi.PEN_FILL
    EditorTool.TEXT -> Bi.TYPE
    EditorTool.STICKY -> Bi.STICKY
    EditorTool.SHAPE -> Bi.BOUNDING_BOX
    EditorTool.TABLE -> Bi.TABLE
    EditorTool.LIST -> Bi.LIST_UL
    EditorTool.TODO -> Bi.UI_CHECKS
    EditorTool.SELECT -> Bi.CURSOR
    EditorTool.ERASE -> Bi.ERASER_FILL
}

@Composable
fun EditorScreen(
    controller: AppController,
    canvasId: String,
    pageId: String,
    onBack: () -> Unit,
    onOpenPage: (String, String) -> Unit,
    initialTool: EditorTool = EditorTool.PEN,
) {
    val notebook = controller.findNotebook(canvasId) ?: return
    val page = controller.findPage(canvasId, pageId) ?: return
    val vs = remember(pageId) { EditorViewState().apply { tool = initialTool } }
    val objects = remember(page.objects) { page.objects.filter { !it.deleted } }
    val bgSha = page.backgroundAssetId
    val bgRef = bgSha?.let { runCatching { controller.store.getAsset(it) }.getOrNull() }
    val bgWorldSize: Size = when {
        bgRef != null && bgRef.pixelWidth > 0 && bgRef.pixelHeight > 0 -> Size(bgRef.pixelWidth * 0.75f, bgRef.pixelHeight * 0.75f)
        bgSha != null -> Size(842f, 595f)
        else -> Size.Zero
    }

    var prompt by remember { mutableStateOf<PromptSpec?>(null) }
    var confirm by remember { mutableStateOf<ConfirmSpec?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var inspectorVisible by remember { mutableStateOf(true) }
    val imageCache = remember(pageId) { mutableStateMapOf<String, ImageBitmap>() }
    val uiScope = rememberCoroutineScope()

    val assetShas = buildList {
        bgSha?.takeIf { it.isNotBlank() }?.let { add(it) }
        objects.forEach { o -> o.asset?.sha256?.takeIf { it.isNotBlank() }?.let { add(it) } }
    }.distinct()

    LaunchedEffect(pageId, assetShas) {
        for (sha in assetShas) {
            if (imageCache.containsKey(sha)) continue
            val bytes = withContext(Dispatchers.IO) { controller.assets.ensureLocal(sha) } ?: continue
            val bmp = withContext(Dispatchers.Default) {
                runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
            } ?: continue
            imageCache[sha] = bmp
        }
    }

    val addPageAndOpen: () -> Unit = {
        controller.scope.launch {
            var nb = controller.findNotebook(canvasId)
            if (nb != null && nb.sections.isEmpty()) {
                controller.createSection(canvasId, "Section 1")
                nb = controller.findNotebook(canvasId)
            }
            val secId = controller.sectionOfPage(canvasId, pageId)?.id ?: nb?.sections?.firstOrNull()?.id
            if (secId != null) {
                val count = nb?.sections?.sumOf { it.pages.size } ?: 0
                val created = controller.createPage(canvasId, secId, "Page ${count + 1}")
                if (created != null) onOpenPage(canvasId, created.id)
            }
        }
    }

    val viewCenterWorld: () -> Pair<Double, Double> = {
        if (viewport.width > 0 && viewport.height > 0) {
            val cx = (viewport.width / 2f - vs.offset.x) / vs.scale
            val cy = (viewport.height / 2f - vs.offset.y) / vs.scale
            cx.toDouble() to cy.toDouble()
        } else {
            300.0 to 240.0
        }
    }

    Column(Modifier.fillMaxSize().background(PanelBg)) {
        // ------------------------------------------------------------ top bar 1
        Row(
            modifier = Modifier.fillMaxWidth().background(Color.White).horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolbarButton(label = "Library", icon = Bi.CHEVRON_LEFT, accent = true, onClick = onBack)
            Text(
                "${notebook.title.ifBlank { "Notebook" }}  /  ${page.title.ifBlank { "Page" }}",
                fontWeight = FontWeight.SemiBold,
                color = InkSlate,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            ToolbarButton(label = "Rename", icon = Bi.PENCIL) {
                prompt = PromptSpec("Rename page", "Page title", page.title, "Rename") { title ->
                    controller.scope.launch { controller.renamePage(canvasId, pageId, title) }
                }
            }
            ToolbarButton(label = "Add page", icon = Bi.PLUS_LG, onClick = addPageAndOpen)
            ToolbarButton(label = "Delete", icon = Bi.TRASH) {
                confirm = ConfirmSpec(
                    title = "Delete page?",
                    text = "“${page.title.ifBlank { "Untitled" }}” will be soft-deleted locally and synced.",
                    onConfirm = {
                        val next = notebook.sections.flatMap { it.pages }.firstOrNull { it.id != pageId }
                        controller.scope.launch {
                            controller.deletePage(canvasId, pageId)
                            if (next != null) onOpenPage(canvasId, next.id) else onBack()
                        }
                    },
                )
            }
            Spacer(Modifier.width(14.dp))
            ToolbarButton(label = "Image", icon = Bi.IMAGE) {
                val file = FilePick.openFile("Insert image", listOf("png", "jpg", "jpeg", "gif", "bmp", "webp"))
                if (file != null) {
                    controller.scope.launch {
                        val center = viewCenterWorld()
                        val created = controller.insertImageObject(canvasId, pageId, file, center)
                        if (created != null) vs.selectedId = created.id
                    }
                }
            }
            ToolbarButton(label = "PDF", icon = Bi.FILE_EARMARK_PDF) {
                val file = FilePick.openFile("Insert PDF as page background", listOf("pdf"))
                if (file != null) controller.scope.launch { controller.importPdfBackground(canvasId, pageId, file) }
            }
            ToolbarButton(label = "Export PDF", icon = Bi.FILE_EARMARK_ARROW_DOWN) {
                val dest = FilePick.saveFile("Export notebook as PDF", "${safeName(notebook.title)}-${dateStamp()}.pdf", listOf("pdf"))
                if (dest != null) controller.scope.launch { controller.exportNotebookPdf(canvasId, dest) }
            }
            ToolbarButton(label = "Export ZIP", icon = Bi.FILE_EARMARK_ZIP) {
                val dest = FilePick.saveFile("Export notebook as ZIP", "${safeName(notebook.title)}-${dateStamp()}.zip", listOf("zip"))
                if (dest != null) controller.scope.launch { controller.exportLibraryZip(dest, canvasId) }
            }
            ToolbarButton(label = "Import ZIP", icon = Bi.FILE_EARMARK_ARROW_UP) {
                val src = FilePick.openFile("Import library ZIP", listOf("zip"))
                if (src != null) controller.scope.launch { controller.importLibraryZip(src) }
            }
            ToolbarButton(label = if (controller.status.syncing) "Syncing…" else "Sync", icon = Bi.ARROW_REPEAT, accent = true, enabled = !controller.status.syncing) {
                controller.scope.launch { controller.syncNow() }
            }
            ToolbarButton(
                label = "Inspector",
                icon = Bi.LAYOUT_SIDEBAR_INSET_REVERSE,
                selected = inspectorVisible,
                onClick = { inspectorVisible = !inspectorVisible },
            )
        }
        HorizontalDivider(color = PanelBorder)

        // ------------------------------------------------------------ top bar 2
        Row(
            modifier = Modifier.fillMaxWidth().background(Color(0xFFF8FAFC)).horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (t in EditorTool.entries) {
                ToolbarButton(label = t.label, icon = editorToolIcon(t), selected = vs.tool == t) { vs.tool = t }
            }
            Spacer(Modifier.width(10.dp))
            when (vs.tool) {
                EditorTool.STICKY -> {
                    for (hex in UiPalette.stickyColors) {
                        ColorSwatch(hex, selected = vs.stickyColor == hex) { vs.stickyColor = hex }
                    }
                }
                EditorTool.SHAPE -> {
                    for (hex in UiPalette.shapeColors) {
                        ColorSwatch(hex, selected = vs.shapeColor == hex) { vs.shapeColor = hex }
                    }
                    Spacer(Modifier.width(6.dp))
                    Box {
                        ToolbarButton(label = "Shape: ${shapeLabel(vs.shapeKind)}", icon = Bi.BOUNDING_BOX) { vs.shapePickerOpen = true }
                        DropdownMenu(
                            expanded = vs.shapePickerOpen,
                            onDismissRequest = { vs.shapePickerOpen = false },
                        ) {
                            for (kind in SHAPE_KINDS) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            shapeLabel(kind),
                                            fontWeight = if (vs.shapeKind == kind) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (vs.shapeKind == kind) InkBlue else InkSlate,
                                        )
                                    },
                                    onClick = {
                                        vs.shapeKind = kind
                                        vs.shapePickerOpen = false
                                    },
                                )
                            }
                        }
                    }
                }
                else -> {
                    for (hex in UiPalette.penColors) {
                        ColorSwatch(hex, selected = vs.penColor == hex) { vs.penColor = hex }
                    }
                }
            }
            if (vs.tool == EditorTool.PEN) {
                Spacer(Modifier.width(6.dp))
                ToolbarButton(label = "Thin", selected = vs.penWidth == 2f) { vs.penWidth = 2f }
                ToolbarButton(label = "Medium", selected = vs.penWidth == 3f) { vs.penWidth = 3f }
                ToolbarButton(label = "Thick", selected = vs.penWidth == 8f) { vs.penWidth = 8f }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                "tool: ${vs.tool.label}  ·  zoom ${(vs.scale * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = MutedText,
            )
        }
        HorizontalDivider(color = PanelBorder)
        MessageBanner(controller.message) { controller.dismissMessage() }

        Row(Modifier.weight(1f).fillMaxWidth()) {
            PageSidebar(controller, notebook, pageId, onOpenPage, onAddPage = addPageAndOpen)
            Box(Modifier.width(1.dp).fillMaxHeight().background(PanelBorder))

            // ------------------------------------------------------------ canvas
            Box(Modifier.weight(1f).fillMaxHeight().background(CanvasBg).onSizeChanged { viewport = it }) {
                EditorCanvas(
                    vs = vs,
                    controller = controller,
                    canvasId = canvasId,
                    pageId = pageId,
                    objects = objects,
                    bgSha = bgSha,
                    bgWorldSize = bgWorldSize,
                    imageCache = imageCache,
                )
                // zoom controls overlay
                Row(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).background(Color.White, RoundedCornerShape(8.dp)).padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToolbarButton(label = "", icon = Bi.ZOOM_OUT, contentDescription = "Zoom out") {
                        vs.scale = (vs.scale / 1.15f).coerceIn(0.1f, 12f)
                    }
                    Text("${(vs.scale * 100).toInt()}%", modifier = Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.labelMedium, color = InkSlate)
                    ToolbarButton(label = "", icon = Bi.ZOOM_IN, contentDescription = "Zoom in") {
                        vs.scale = (vs.scale * 1.15f).coerceIn(0.1f, 12f)
                    }
                    ToolbarButton(label = "Reset", icon = Bi.ARROWS_ANGLE_CONTRACT) {
                        vs.scale = 1f
                        vs.offset = Offset.Zero
                    }
                }
                Text(
                    "Pen: drag to draw  ·  Right/Middle drag or Hand: pan  ·  Wheel: zoom  ·  Select: click/drag to move, Delete key/Erase: remove",
                    modifier = Modifier.align(Alignment.BottomStart).padding(12.dp).background(Color(0xCCFFFFFF), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedText,
                )
            }
            if (inspectorVisible) {
                Box(Modifier.width(1.dp).fillMaxHeight().background(PanelBorder))
                InspectorPanel(
                    controller, canvasId, pageId, page, objects, vs,
                    onDeselect = { vs.selectedId = null },
                    onHide = { inspectorVisible = false },
                )
            }
        }
    }

    prompt?.let { spec -> TextPromptDialog(spec, onDismiss = { prompt = null }) }
    confirm?.let { spec -> ConfirmDialog(spec, onDismiss = { confirm = null }) }
}

@Composable
private fun PageSidebar(
    controller: AppController,
    notebook: CanvasNotebook,
    currentPageId: String,
    onOpenPage: (String, String) -> Unit,
    onAddPage: () -> Unit,
) {
    Column(Modifier.width(210.dp).fillMaxHeight().background(Color.White)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Pages", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), color = InkSlate)
            ToolbarButton(label = "Add", icon = Bi.PLUS_LG, onClick = onAddPage)
        }
        HorizontalDivider(color = PanelBorder)
        LazyColumn(Modifier.fillMaxSize()) {
            for (sec in notebook.sections) {
                item(key = "sec-${sec.id}") {
                    Text(
                        sec.title.ifBlank { "Section" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedText,
                        modifier = Modifier.fillMaxWidth().background(Color(0xFFF1F5F9)).padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                items(sec.pages.size, key = { idx -> sec.pages[idx].id }) { idx ->
                    val p = sec.pages[idx]
                    val current = p.id == currentPageId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (current) Color(0xFFDBEAFE) else Color.White)
                            .clickable { onOpenPage(notebook.id, p.id) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            p.title.ifBlank { "Untitled" },
                            color = if (current) InkBlue else InkSlate,
                            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectorPanel(
    controller: AppController,
    canvasId: String,
    pageId: String,
    page: CanvasPage,
    objects: List<CanvasObject>,
    vs: EditorViewState,
    onDeselect: () -> Unit,
    onHide: () -> Unit,
) {
    val selected = objects.firstOrNull { it.id == vs.selectedId }
    Column(
        Modifier.width(280.dp).fillMaxHeight().background(Color.White).verticalScroll(rememberScrollState()).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Inspector",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = InkSlate,
                modifier = Modifier.weight(1f),
            )
            ToolbarButton(label = "Hide", icon = Bi.LAYOUT_SIDEBAR_INSET, onClick = onHide)
        }
        Spacer(Modifier.height(8.dp))
        if (selected == null) {
            PageInspector(controller, canvasId, pageId, page, objects)
        } else {
            ObjectInspector(controller, canvasId, pageId, selected, onDeselect)
        }
    }
}

@Composable
private fun PageInspector(controller: AppController, canvasId: String, pageId: String, page: CanvasPage, objects: List<CanvasObject>) {
    Text("Page", fontWeight = FontWeight.SemiBold, color = InkSlate)
    Text("${page.title.ifBlank { "Untitled" }} · ${objects.size} object(s)", style = MaterialTheme.typography.bodySmall, color = MutedText)
    Spacer(Modifier.height(10.dp))
    Text(
        "Click an object with Select to edit it here. Use Text / Sticky tools and click on the canvas to create them; choose Select to hit-test and Delete/Erase to remove.",
        style = MaterialTheme.typography.bodySmall, color = MutedText,
    )
    Spacer(Modifier.height(12.dp))
    HorizontalDivider(color = PanelBorder)
    Spacer(Modifier.height(10.dp))
    Text("Background", fontWeight = FontWeight.SemiBold, color = InkSlate)
    val bgSha = page.backgroundAssetId
    if (bgSha.isNullOrBlank()) {
        Text("No background image. Use “Insert PDF” to rasterize a PDF page as the page background.", style = MaterialTheme.typography.bodySmall, color = MutedText)
    } else {
        val link = controller.assets.linkFor(pageId)
        Text("asset ${bgSha.take(12)}…", style = MaterialTheme.typography.labelSmall, color = MutedText)
        if (link != null) {
            Spacer(Modifier.height(6.dp))
            Text("PDF: ${link.name.ifBlank { "document.pdf" }}", style = MaterialTheme.typography.bodySmall, color = InkSlate, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("page ${link.pageIndex + 1} / ${link.pageCount}", style = MaterialTheme.typography.bodySmall, color = MutedText)
            Spacer(Modifier.height(4.dp))
            Row {
                ToolbarButton(label = "Prev", icon = Bi.CHEVRON_LEFT, enabled = link.pageIndex > 0) {
                    controller.scope.launch { controller.changePdfPage(canvasId, pageId, link.pageIndex - 1) }
                }
                ToolbarButton(label = "Next", icon = Bi.CHEVRON_RIGHT, enabled = link.pageIndex < link.pageCount - 1) {
                    controller.scope.launch { controller.changePdfPage(canvasId, pageId, link.pageIndex + 1) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        ToolbarButton(label = "Clear background", icon = Bi.X_CIRCLE) {
            controller.scope.launch { controller.clearPageBackground(canvasId, pageId) }
        }
    }
    Spacer(Modifier.height(12.dp))
    HorizontalDivider(color = PanelBorder)
    Spacer(Modifier.height(8.dp))
    Text("id ${page.id}", style = MaterialTheme.typography.labelSmall, color = MutedText)
}

@Composable
private fun ObjectInspector(
    controller: AppController,
    canvasId: String,
    pageId: String,
    obj: CanvasObject,
    onDeselect: () -> Unit,
) {
    val listPayload = if (obj.kind == ObjectKind.TEXT) PayloadCodec.list(obj.payloadJson) else null
    val kindLabel = when {
        obj.kind == ObjectKind.TABLE -> "Table"
        listPayload != null -> if (listPayload.listStyle == "checklist") "Checklist" else "List"
        else -> when (obj.kind) {
            ObjectKind.STROKE -> "Stroke"
            ObjectKind.TEXT -> "Text"
            ObjectKind.STICKY -> "Sticky note"
            ObjectKind.SHAPE -> "Shape"
            ObjectKind.IMAGE -> "Image"
            else -> obj.kind.name.lowercase()
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Selected: $kindLabel", fontWeight = FontWeight.SemiBold, color = InkSlate, modifier = Modifier.weight(1f))
        ToolbarButton(label = "", icon = Bi.X_LG, contentDescription = "Deselect", onClick = onDeselect)
    }
    Spacer(Modifier.height(8.dp))

    when (obj.kind) {
        ObjectKind.TABLE -> TableObjectEditor(controller, canvasId, pageId, obj)
        ObjectKind.TEXT -> if (listPayload != null) ListObjectEditor(controller, canvasId, pageId, obj)
        else TextObjectEditor(controller, canvasId, pageId, obj)
        ObjectKind.STICKY -> TextObjectEditor(controller, canvasId, pageId, obj)
        ObjectKind.STROKE -> {
            val p = PayloadCodec.stroke(obj.payloadJson)
            Row(verticalAlignment = Alignment.CenterVertically) {
                ColorSwatch(p.color, selected = true) {}
                Text("${p.points.size} point(s) · width ${"%.1f".format(p.width)}", style = MaterialTheme.typography.bodySmall, color = InkSlate)
            }
            Text("brush: ${p.brush}", style = MaterialTheme.typography.labelSmall, color = MutedText)
            obj.rect?.let { Text("rect  x=${it.x}  y=${it.y}  w=${it.w}  h=${it.h}", style = MaterialTheme.typography.labelSmall, color = MutedText) }
        }
        ObjectKind.SHAPE -> {
            val p = PayloadCodec.shape(obj.payloadJson)
            Row(verticalAlignment = Alignment.CenterVertically) {
                ColorSwatch(p.stroke, selected = true) {}
                Text("${p.shape} · stroke ${"%.1f".format(p.strokeWidth)}", style = MaterialTheme.typography.bodySmall, color = InkSlate)
            }
            obj.rect?.let { Text("rect  x=${it.x}  y=${it.y}  w=${it.w}  h=${it.h}", style = MaterialTheme.typography.labelSmall, color = MutedText) }
        }
        ObjectKind.IMAGE -> {
            val p = PayloadCodec.image(obj.payloadJson)
            Text("name: ${p.name.ifBlank { "(unnamed)" }}", style = MaterialTheme.typography.bodySmall, color = InkSlate)
            Text("mime: ${obj.asset?.mime ?: p.mime}", style = MaterialTheme.typography.bodySmall, color = MutedText)
            Text("sha256: ${(obj.asset?.sha256 ?: p.assetSha256).take(16)}…", style = MaterialTheme.typography.labelSmall, color = MutedText)
            obj.rect?.let { Text("rect  x=${it.x}  y=${it.y}  w=${it.w}  h=${it.h}", style = MaterialTheme.typography.labelSmall, color = MutedText) }
        }
        else -> Text("No inspector for ${obj.kind.name.lowercase()}.", style = MaterialTheme.typography.bodySmall, color = MutedText)
    }

    Spacer(Modifier.height(12.dp))
    Text("rev clock ${obj.revision.clock} · device ${obj.revision.deviceId.take(14)}", style = MaterialTheme.typography.labelSmall, color = MutedText)
    Spacer(Modifier.height(8.dp))
    ToolbarButton(label = "Delete object", icon = Bi.TRASH) {
        controller.deleteObject(canvasId, pageId, obj)
        onDeselect()
    }
}

private fun shapeLabel(kind: String): String = when (kind) {
    "rect" -> "Rect"
    "ellipse" -> "Ellipse"
    "line" -> "Line"
    "arrow" -> "Arrow"
    "triangle" -> "Triangle"
    "diamond" -> "Diamond"
    "star" -> "Star"
    else -> kind.replaceFirstChar { it.uppercase() }
}

@Composable
private fun TextObjectEditor(controller: AppController, canvasId: String, pageId: String, obj: CanvasObject) {
    val isSticky = obj.kind == ObjectKind.STICKY
    if (isSticky) {
        val sticky = PayloadCodec.sticky(obj.payloadJson)
        val initialText = sticky.text
        var text by remember(obj.id) { mutableStateOf(initialText) }

        // Debounced save: after the user stops typing for a moment, persist a new revision.
        LaunchedEffect(obj.id, text) {
            if (text == initialText) return@LaunchedEffect
            delay(450)
            val updated = obj.copy(payloadJson = sticky.copy(text = text).toJson(), revision = Revision())
            controller.saveObjectNow(canvasId, pageId, updated)
        }

        Text("Note text", style = MaterialTheme.typography.labelMedium, color = MutedText)
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().height(150.dp),
            placeholder = { Text("Sticky note text…") },
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "color ${sticky.color} · saved after you pause typing",
            style = MaterialTheme.typography.labelSmall, color = MutedText,
        )
        obj.rect?.let { Text("rect  x=${it.x}  y=${it.y}  w=${it.w}  h=${it.h}", style = MaterialTheme.typography.labelSmall, color = MutedText) }
        return
    }

    val initial = remember(obj.id) { PayloadCodec.text(obj.payloadJson) }
    var payload by remember(obj.id) { mutableStateOf(initial) }
    var savedPayload by remember(obj.id) { mutableStateOf(initial) }

    fun latestObj(): CanvasObject =
        controller.findPage(canvasId, pageId)?.objects?.firstOrNull { it.id == obj.id } ?: obj

    fun persistNow(p: TextPayload) {
        payload = p
        savedPayload = p
        val cur = latestObj()
        controller.saveObjectNow(canvasId, pageId, cur.copy(payloadJson = p.toJson(), revision = Revision()))
    }

    LaunchedEffect(obj.id, payload) {
        if (payload == savedPayload) return@LaunchedEffect
        delay(450)
        savedPayload = payload
        val cur = latestObj()
        controller.saveObjectNow(canvasId, pageId, cur.copy(payloadJson = payload.toJson(), revision = Revision()))
    }

    Text("Text content", style = MaterialTheme.typography.labelMedium, color = MutedText)
    Spacer(Modifier.height(4.dp))
    OutlinedTextField(
        value = payload.text,
        onValueChange = { payload = payload.copy(text = it) },
        modifier = Modifier.fillMaxWidth().height(150.dp),
        placeholder = { Text("Type text…") },
    )
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        ToolbarButton(label = "", icon = Bi.TYPE_BOLD, contentDescription = "Bold", selected = payload.bold) {
            persistNow(payload.copy(bold = !payload.bold))
        }
        ToolbarButton(label = "", icon = Bi.TYPE_ITALIC, contentDescription = "Italic", selected = payload.italic) {
            persistNow(payload.copy(italic = !payload.italic))
        }
        ToolbarButton(label = "", icon = Bi.TYPE_UNDERLINE, contentDescription = "Underline", selected = payload.underline) {
            persistNow(payload.copy(underline = !payload.underline))
        }
    }
    Spacer(Modifier.height(2.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Font size", style = MaterialTheme.typography.labelMedium, color = MutedText, modifier = Modifier.padding(end = 6.dp))
        ToolbarButton(label = "", icon = Bi.DASH, contentDescription = "Decrease font size") {
            persistNow(payload.copy(fontSize = (payload.fontSize - 2.0).coerceIn(8.0, 72.0)))
        }
        Text("${payload.fontSize.toInt()}", style = MaterialTheme.typography.labelMedium, color = InkSlate)
        ToolbarButton(label = "", icon = Bi.PLUS, contentDescription = "Increase font size") {
            persistNow(payload.copy(fontSize = (payload.fontSize + 2.0).coerceIn(8.0, 72.0)))
        }
    }
    Spacer(Modifier.height(4.dp))
    Text("Highlight", style = MaterialTheme.typography.labelMedium, color = MutedText)
    Spacer(Modifier.height(4.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        ToolbarButton(label = "None", icon = Bi.X_CIRCLE, selected = payload.highlight.isEmpty()) {
            persistNow(payload.copy(highlight = ""))
        }
        for (hex in UiPalette.highlightColors) {
            ColorSwatch(hex, selected = payload.highlight == hex) {
                persistNow(payload.copy(highlight = hex))
            }
        }
    }
    Text(
        "Yellow · Green · Blue · Pink",
        style = MaterialTheme.typography.labelSmall, color = MutedText,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        "color ${payload.color} · size ${payload.fontSize.toInt()}" +
            (if (payload.bold) " · bold" else "") +
            (if (payload.italic) " · italic" else "") +
            (if (payload.underline) " · underline" else "") +
            (if (payload.highlight.isNotEmpty()) " · highlight ${payload.highlight}" else ""),
        style = MaterialTheme.typography.labelSmall, color = MutedText,
    )
    obj.rect?.let { Text("rect  x=${it.x}  y=${it.y}  w=${it.w}  h=${it.h}", style = MaterialTheme.typography.labelSmall, color = MutedText) }
}

private fun updateTableCellText(p: TablePayload, r: Int, c: Int, text: String): TablePayload {
    val existing = p.cells.firstOrNull { it.r == r && it.c == c }
    val others = p.cells.filterNot { it.r == r && it.c == c }
    val cells = if (text.isEmpty()) {
        others
    } else {
        val cell = (existing ?: TableCell(r = r, c = c)).copy(text = text)
        others + cell
    }
    return p.copy(cells = cells)
}

@Composable
private fun TableObjectEditor(controller: AppController, canvasId: String, pageId: String, obj: CanvasObject) {
    val initial = remember(obj.id) { PayloadCodec.table(obj.payloadJson)?.normalized() ?: defaultTablePayload() }
    var payload by remember(obj.id) { mutableStateOf(initial) }
    var savedPayload by remember(obj.id) { mutableStateOf(initial) }

    fun latestObj(): CanvasObject =
        controller.findPage(canvasId, pageId)?.objects?.firstOrNull { it.id == obj.id } ?: obj

    fun persist(p: TablePayload) {
        val norm = p.normalized()
        payload = norm
        savedPayload = norm
        val cur = latestObj()
        val rect = RectI(
            x = cur.rect?.x ?: 0L,
            y = cur.rect?.y ?: 0L,
            w = norm.widthUnits().roundToLong().coerceAtLeast(1L),
            h = norm.heightUnits().roundToLong().coerceAtLeast(1L),
        )
        controller.saveObjectNow(canvasId, pageId, cur.copy(rect = rect, payloadJson = norm.toJson(), revision = Revision()))
    }

    LaunchedEffect(obj.id, payload) {
        if (payload == savedPayload) return@LaunchedEffect
        delay(450)
        val p = payload.normalized()
        savedPayload = p
        val cur = latestObj()
        val rect = RectI(
            x = cur.rect?.x ?: 0L,
            y = cur.rect?.y ?: 0L,
            w = p.widthUnits().roundToLong().coerceAtLeast(1L),
            h = p.heightUnits().roundToLong().coerceAtLeast(1L),
        )
        controller.saveObjectNow(canvasId, pageId, cur.copy(rect = rect, payloadJson = p.toJson(), revision = Revision()))
    }

    val base = payload.normalized()
    var selectedR by remember(obj.id) { mutableStateOf(0) }
    var selectedC by remember(obj.id) { mutableStateOf(0) }
    val sr = selectedR.coerceIn(0, base.rows - 1)
    val sc = selectedC.coerceIn(0, base.cols - 1)
    Text("Table · ${base.rows} × ${base.cols}", style = MaterialTheme.typography.labelMedium, color = MutedText)
    Spacer(Modifier.height(4.dp))
    Row {
        ToolbarButton(label = "Row", icon = Bi.PLUS_LG, contentDescription = "Add row") {
            persist(base.copy(rows = base.rows + 1, rowHeights = base.rowHeights + 42.0))
        }
        ToolbarButton(label = "Row", icon = Bi.DASH, contentDescription = "Remove row", enabled = base.rows > 1) {
            val newRows = base.rows - 1
            persist(
                base.copy(
                    rows = newRows,
                    rowHeights = base.rowHeights.take(newRows),
                    cells = base.cells.filter { it.r < newRows },
                ),
            )
        }
    }
    Row {
        ToolbarButton(label = "Column", icon = Bi.PLUS_LG, contentDescription = "Add column") {
            persist(base.copy(cols = base.cols + 1, columns = base.columns + TableColumn()))
        }
        ToolbarButton(label = "Column", icon = Bi.DASH, contentDescription = "Remove column", enabled = base.cols > 1) {
            val newCols = base.cols - 1
            persist(
                base.copy(
                    cols = newCols,
                    columns = base.columns.take(newCols),
                    cells = base.cells.filter { it.c < newCols },
                ),
            )
        }
    }
    Spacer(Modifier.height(4.dp))
    Text("Pick a cell, then edit it below (row 1 is the header)", style = MaterialTheme.typography.labelSmall, color = MutedText)
    Spacer(Modifier.height(2.dp))
    for (r in 0 until base.rows) {
        Row(Modifier.fillMaxWidth()) {
            for (c in 0 until base.cols) {
                val cellText = base.cells.firstOrNull { it.r == r && it.c == c }?.text ?: ""
                val isSelected = r == sr && c == sc
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(1.dp)
                        .height(30.dp)
                        .background(if (isSelected) Color(0xFFDBEAFE) else if (r == 0) Color(0xFFF1F5F9) else Color.White)
                        .border(1.dp, if (isSelected) InkBlue else PanelBorder, RoundedCornerShape(3.dp))
                        .clickable {
                            selectedR = r
                            selectedC = c
                        }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        cellText.ifEmpty { if (r == 0) "H${c + 1}" else "R${r + 1}C${c + 1}" },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (cellText.isEmpty()) MutedText else InkSlate,
                        fontWeight = if (r == 0) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    val selectedText = base.cells.firstOrNull { it.r == sr && it.c == sc }?.text ?: ""
    Text(
        if (sr == 0) "Header cell ${sc + 1}" else "Cell row ${sr + 1}, column ${sc + 1}",
        style = MaterialTheme.typography.labelMedium,
        color = MutedText,
    )
    Spacer(Modifier.height(3.dp))
    OutlinedTextField(
        value = selectedText,
        onValueChange = { newText ->
            payload = updateTableCellText(payload, sr, sc, newText)
        },
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("Type cell text…") },
    )
    Spacer(Modifier.height(4.dp))
    Text(
        "font ${base.fontSize.toInt()} · border ${base.borders.width.toInt()} · color ${base.color}",
        style = MaterialTheme.typography.labelSmall,
        color = MutedText,
    )
    obj.rect?.let { Text("rect  x=${it.x}  y=${it.y}  w=${it.w}  h=${it.h}", style = MaterialTheme.typography.labelSmall, color = MutedText) }
}

@Composable
private fun ListObjectEditor(controller: AppController, canvasId: String, pageId: String, obj: CanvasObject) {
    val initial = remember(obj.id) { PayloadCodec.list(obj.payloadJson) ?: defaultListPayload() }
    val initialChecked = normalizeChecked(initial.checked, initial.items.size)
    var itemsText by remember(obj.id) { mutableStateOf(initial.items.joinToString("\n")) }
    var listStyle by remember(obj.id) { mutableStateOf(initial.listStyle) }
    var fontSize by remember(obj.id) { mutableStateOf(initial.fontSize) }
    var checked by remember(obj.id) { mutableStateOf(initialChecked) }
    var savedPayload by remember(obj.id) { mutableStateOf(initial.copy(checked = initialChecked)) }

    fun buildPayload(style: String, text: String, size: Double, checkedList: List<Boolean>): ListPayload {
        val items = if (text.isEmpty()) emptyList() else text.split("\n")
        return initial.copy(
            listStyle = style,
            items = items,
            fontSize = size,
            color = initial.color,
            itemSpacing = initial.itemSpacing,
            checked = normalizeChecked(checkedList, items.size),
        )
    }

    fun latestObj(): CanvasObject =
        controller.findPage(canvasId, pageId)?.objects?.firstOrNull { it.id == obj.id } ?: obj

    fun applyPayload(p: ListPayload, immediate: Boolean) {
        val norm = p.copy(checked = normalizeChecked(p.checked, p.items.size))
        itemsText = norm.items.joinToString("\n")
        listStyle = norm.listStyle
        fontSize = norm.fontSize
        checked = norm.checked
        savedPayload = norm
        if (immediate) {
            val cur = latestObj()
            controller.saveObjectNow(canvasId, pageId, cur.copy(payloadJson = norm.toJson(), revision = Revision()))
        }
    }

    fun toggleChecked(index: Int) {
        val next = checked.toMutableList()
        while (next.size <= index) next.add(false)
        next[index] = !next[index]
        applyPayload(buildPayload(listStyle, itemsText, fontSize, next), immediate = true)
    }

    val current = buildPayload(listStyle, itemsText, fontSize, checked)
    LaunchedEffect(obj.id, itemsText, listStyle, fontSize, checked) {
        if (current == savedPayload) return@LaunchedEffect
        delay(450)
        savedPayload = current
        val cur = latestObj()
        controller.saveObjectNow(canvasId, pageId, cur.copy(payloadJson = current.toJson(), revision = Revision()))
    }

    Text("List style", style = MaterialTheme.typography.labelMedium, color = MutedText)
    Spacer(Modifier.height(4.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        ToolbarButton(label = "", icon = Bi.LIST_UL, contentDescription = "Bullet list", selected = listStyle == "bullet") {
            applyPayload(buildPayload("bullet", itemsText, fontSize, checked), immediate = true)
        }
        ToolbarButton(label = "", icon = Bi.LIST_OL, contentDescription = "Numbered list", selected = listStyle == "numbered") {
            applyPayload(buildPayload("numbered", itemsText, fontSize, checked), immediate = true)
        }
        ToolbarButton(label = "", icon = Bi.CHECK2_SQUARE, contentDescription = "Checklist", selected = listStyle == "checklist") {
            applyPayload(buildPayload("checklist", itemsText, fontSize, checked), immediate = true)
        }
    }
    Spacer(Modifier.height(4.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Font size", style = MaterialTheme.typography.labelMedium, color = MutedText, modifier = Modifier.padding(end = 6.dp))
        ToolbarButton(label = "", icon = Bi.DASH, contentDescription = "Decrease font size") {
            val next = (fontSize - 2.0).coerceIn(8.0, 48.0)
            applyPayload(buildPayload(listStyle, itemsText, next, checked), immediate = true)
        }
        Text("${fontSize.toInt()}", style = MaterialTheme.typography.labelMedium, color = InkSlate)
        ToolbarButton(label = "", icon = Bi.PLUS, contentDescription = "Increase font size") {
            val next = (fontSize + 2.0).coerceIn(8.0, 48.0)
            applyPayload(buildPayload(listStyle, itemsText, next, checked), immediate = true)
        }
    }
    Spacer(Modifier.height(6.dp))
    if (listStyle == "checklist") {
        val previewItems = if (itemsText.isEmpty()) emptyList() else itemsText.split("\n")
        val previewChecked = normalizeChecked(checked, previewItems.size)
        Text("Checklist items", style = MaterialTheme.typography.labelMedium, color = MutedText)
        Spacer(Modifier.height(4.dp))
        for ((idx, item) in previewItems.withIndex()) {
            val isOn = previewChecked.getOrElse(idx) { false }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .background(if (isOn) InkBlue else Color.White, RoundedCornerShape(4.dp))
                        .border(1.dp, InkBlue, RoundedCornerShape(4.dp))
                        .clickable { toggleChecked(idx) }
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (isOn) "✓" else " ",
                        color = if (isOn) Color.White else InkBlue,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    item.ifEmpty { "(empty)" },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isOn) MutedText else InkSlate,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
    }
    Text("Items (one per line)", style = MaterialTheme.typography.labelMedium, color = MutedText)
    Spacer(Modifier.height(4.dp))
    OutlinedTextField(
        value = itemsText,
        onValueChange = { itemsText = it },
        modifier = Modifier.fillMaxWidth().height(150.dp),
        placeholder = { Text("One item per line…") },
    )
    Spacer(Modifier.height(6.dp))
    Text(
        "color ${initial.color} · size ${fontSize.toInt()} · " +
            when (listStyle) {
                "numbered" -> "numbered"
                "checklist" -> "checklist (${normalizeChecked(checked, if (itemsText.isEmpty()) 0 else itemsText.split("\n").size).count { it }} checked)"
                else -> "bullet"
            } +
            " · saved after you pause typing",
        style = MaterialTheme.typography.labelSmall,
        color = MutedText,
    )
    obj.rect?.let { Text("rect  x=${it.x}  y=${it.y}  w=${it.w}  h=${it.h}", style = MaterialTheme.typography.labelSmall, color = MutedText) }
}

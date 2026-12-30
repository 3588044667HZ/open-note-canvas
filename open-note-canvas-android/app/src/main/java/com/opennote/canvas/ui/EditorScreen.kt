package com.opennote.canvas.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opennote.canvas.AppState
import com.opennote.canvas.TextRequest
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.CanvasPage
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.data.Cell
import com.opennote.canvas.data.InkCodec
import com.opennote.canvas.data.ListPayload
import com.opennote.canvas.data.TableCellStyle
import com.opennote.canvas.data.TableColumn
import com.opennote.canvas.data.TablePayload
import com.opennote.canvas.data.TextPayload
import com.opennote.canvas.data.isChecklist
import com.opennote.canvas.data.normalized
import com.opennote.canvas.data.objectKindLabel
import com.opennote.canvas.data.tableHeightOf
import com.opennote.canvas.data.tableWidthOf
import kotlin.math.roundToInt

private sealed class EditorDialog {
    object AddPage : EditorDialog()
    data class RenamePage(val id: String, val current: String) : EditorDialog()
    data class DeletePage(val id: String, val title: String) : EditorDialog()
    data class EditTable(val obj: CanvasObject) : EditorDialog()
    data class EditList(val obj: CanvasObject) : EditorDialog()
    data class EditText(val obj: CanvasObject) : EditorDialog()
}

internal fun toolIcon(tool: Tool): String = when (tool) {
    Tool.PEN -> Bi.VECTOR_PEN
    Tool.TEXT -> Bi.TYPE
    Tool.STICKY -> Bi.STICKY
    Tool.TABLE -> Bi.TABLE
    Tool.LIST -> Bi.LIST_UL
    Tool.TODO -> Bi.UI_CHECKS
    Tool.RECT -> Bi.SQUARE
    Tool.OVAL -> Bi.CIRCLE
    Tool.LINE -> Bi.SLASH
    Tool.ARROW -> Bi.ARROW_UP_RIGHT
    Tool.TRIANGLE -> Bi.TRIANGLE
    Tool.DIAMOND -> Bi.DIAMOND
    Tool.STAR -> Bi.STAR
    Tool.ERASER -> Bi.ERASER_FILL
    Tool.SELECT -> Bi.CURSOR
    Tool.PAN -> Bi.ARROWS_MOVE
}

internal fun toolContentDescription(tool: Tool): String = tool.label

internal enum class ToolGroup(
    val title: String,
    val defaultTool: Tool,
    val tools: List<Tool>,
) {
    PEN("Pen", Tool.PEN, listOf(Tool.PEN, Tool.ERASER)),
    SELECT("Select & Pan", Tool.SELECT, listOf(Tool.SELECT, Tool.PAN)),
    SHAPE(
        "Shapes",
        Tool.RECT,
        listOf(Tool.RECT, Tool.OVAL, Tool.LINE, Tool.ARROW, Tool.TRIANGLE, Tool.DIAMOND, Tool.STAR),
    ),
    CONTENT("Content", Tool.TEXT, listOf(Tool.TEXT, Tool.STICKY, Tool.TABLE, Tool.LIST, Tool.TODO)),
}

internal val toolGroups: List<ToolGroup> = ToolGroup.entries.toList()

internal fun toolGroupOf(tool: Tool): ToolGroup = when (tool) {
    Tool.PEN, Tool.ERASER -> ToolGroup.PEN
    Tool.SELECT, Tool.PAN -> ToolGroup.SELECT
    Tool.RECT, Tool.OVAL, Tool.LINE, Tool.ARROW, Tool.TRIANGLE, Tool.DIAMOND, Tool.STAR -> ToolGroup.SHAPE
    Tool.TEXT, Tool.STICKY, Tool.TABLE, Tool.LIST, Tool.TODO -> ToolGroup.CONTENT
}

internal fun toolForGroup(
    group: ToolGroup,
    currentTool: Tool,
    lastUsed: Map<ToolGroup, Tool> = emptyMap(),
): Tool {
    if (currentTool in group.tools) return currentTool
    val remembered = lastUsed[group]
    return if (remembered != null && remembered in group.tools) remembered else group.defaultTool
}

internal fun toolGroupContentDescription(group: ToolGroup, shownTool: Tool): String =
    "${group.title} tools, current ${shownTool.label}"

@Composable
fun EditorScreen(app: AppState) {
    val page = app.currentPage ?: return
    val notebookId = app.openNotebookId ?: return
    val sectionId = app.openSectionId ?: return

    val configuration = LocalConfiguration.current
    val screenWidthDp = configuration.screenWidthDp
    val isNarrow = screenWidthDp < 700
    val drawerWidth = minOf(screenWidthDp.dp * 0.82f, 300.dp)
    val toolPanelWidth = minOf(264.dp, (screenWidthDp - 24).coerceAtLeast(180).dp)

    var tool by remember { mutableStateOf(Tool.PEN) }
    val lastToolByGroup = remember { mutableStateMapOf<ToolGroup, Tool>() }
    var openToolGroup by remember { mutableStateOf<ToolGroup?>(null) }
    var color by remember { mutableStateOf(InkPalette.colors[0].second) }
    var strokeWidth by remember { mutableStateOf(4f) }
    var showPages by remember(isNarrow) { mutableStateOf(!isNarrow) }
    var dialog by remember { mutableStateOf<EditorDialog?>(null) }
    val transform = remember(page.id) { CanvasTransform() }
    val scrimInteraction = remember { MutableInteractionSource() }

    BackHandler(enabled = isNarrow && showPages) { showPages = false }

    val notebook = app.tree.firstOrNull { it.id == notebookId }
    val section = notebook?.sections?.firstOrNull { it.id == sectionId }
    val pages = section?.pages ?: emptyList()

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.insertImage(uri)
    }
    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.loadPdf(uri)
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TopBarIconButton(
                        icon = Bi.CHEVRON_LEFT,
                        contentDescription = "Back",
                        onClick = { app.closeEditor() },
                    )
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(
                            text = page.title.ifBlank { "(untitled page)" },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${notebook?.title.orEmpty()} / ${section?.title.orEmpty()} · ${page.objects.size} object(s) · pending ${app.pendingCount} · ${app.syncStatus}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TopBarIconButton(
                        icon = Bi.JOURNAL_TEXT,
                        contentDescription = if (showPages) "Hide pages" else "Pages",
                        highlighted = showPages,
                        isToggle = true,
                        onClick = { showPages = !showPages },
                    )
                    TopBarIconButton(
                        icon = Bi.ARROW_REPEAT,
                        contentDescription = if (app.syncing) "Syncing" else "Sync",
                        enabled = !app.syncing,
                        emphasized = true,
                        onClick = { app.syncNow(showMessage = true) },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (group in toolGroups) {
                        val activeGroup = toolGroupOf(tool) == group
                        val shownTool = toolForGroup(group, tool, lastToolByGroup)
                        Box {
                            ToolGroupButton(
                                icon = toolIcon(shownTool),
                                contentDescription = toolGroupContentDescription(group, shownTool),
                                selected = activeGroup,
                                expanded = openToolGroup == group,
                                onClick = {
                                    openToolGroup = if (openToolGroup == group) null else group
                                },
                            )
                            DropdownMenu(
                                expanded = openToolGroup == group,
                                onDismissRequest = {
                                    if (openToolGroup == group) openToolGroup = null
                                },
                                modifier = Modifier.width(toolPanelWidth),
                                shape = RoundedCornerShape(14.dp),
                                containerColor = MaterialTheme.colorScheme.surface,
                                tonalElevation = 0.dp,
                                shadowElevation = 6.dp,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                            ) {
                                ToolGroupMenu(
                                    group = group,
                                    currentTool = tool,
                                    onSelect = { t ->
                                        tool = t
                                        lastToolByGroup[group] = t
                                        openToolGroup = null
                                        if (t != Tool.SELECT) app.selectObject(null)
                                    },
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for ((_, c) in InkPalette.colors) {
                        ColorDot(color = c, selected = color == c) { color = c }
                    }
                    ToolbarSeparator()
                    for (w in InkPalette.widths) {
                        WidthDot(width = w, selected = strokeWidth == w) { strokeWidth = w }
                    }
                    ToolbarSeparator()
                    CompactIconButton(icon = Bi.DASH, contentDescription = "Zoom out") { transform.zoomBy(0.8f) }
                    Box(
                        modifier = Modifier.width(40.dp).height(26.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${(transform.scale * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            fontSize = 11.sp,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    CompactIconButton(icon = Bi.PLUS, contentDescription = "Zoom in") { transform.zoomBy(1.25f) }
                    CompactIconButton(icon = Bi.ARROWS_ANGLE_CONTRACT, contentDescription = "Reset view") { transform.reset() }
                }
            }
        }
        HorizontalDivider()

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            Row(modifier = Modifier.fillMaxSize()) {
                if (!isNarrow && showPages) {
                    PageSidebar(
                        app = app,
                        pages = pages,
                        notebookId = notebookId,
                        sectionId = sectionId,
                        onAddPage = { dialog = EditorDialog.AddPage },
                        onRenamePage = { p -> dialog = EditorDialog.RenamePage(p.id, p.title) },
                        onDeletePage = { p -> dialog = EditorDialog.DeletePage(p.id, p.title) },
                        onInsertImage = { imagePicker.launch(arrayOf("image/*")) },
                        onInsertPdf = { pdfPicker.launch(arrayOf("application/pdf")) },
                        width = 220.dp,
                    )
                    VerticalDivider()
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    key(page.id) {
                        CanvasView(
                            page = page,
                            assets = app.assets,
                            tool = tool,
                            color = color,
                            strokeWidth = strokeWidth,
                            selectedObjectId = app.selectedObjectId,
                            transform = transform,
                            onStroke = { pts, c, w -> app.addStroke(pts, c, w) },
                            onShape = { x1, y1, x2, y2, shape, c, w -> app.addShape(x1, y1, x2, y2, shape, c, w) },
                            onTapText = { x, y ->
                                app.pendingText = TextRequest(
                                    x = x,
                                    y = y,
                                    kind = if (tool == Tool.STICKY) ObjectKind.STICKY else ObjectKind.TEXT,
                                )
                            },
                            onAddTable = { x, y -> app.addTable(x, y) },
                            onAddList = { x, y -> app.addList(x, y) },
                            onAddChecklist = { x, y -> app.addChecklist(x, y) },
                            onMoveObject = { obj, dx, dy -> app.moveObject(page.id, obj, dx, dy) },
                            onSelect = { obj -> app.selectObject(obj?.id) },
                            onErase = { obj -> app.deleteObject(obj.id) },
                        )
                    }

                    val selected = app.selectedObjectId?.let { id -> page.objects.firstOrNull { it.id == id } }
                    if (selected != null) {
                        val label = objectKindLabel(selected.kind, selected.payloadJson)
                        val isTable = selected.kind == ObjectKind.TABLE
                        val isList = selected.kind == ObjectKind.TEXT && InkCodec.listOf(selected.payloadJson) != null
                        val isText = selected.kind == ObjectKind.TEXT && !isList && InkCodec.textOf(selected.payloadJson) != null
                        Surface(
                            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                            shape = RoundedCornerShape(8.dp),
                            shadowElevation = 3.dp,
                            color = MaterialTheme.colorScheme.surface,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 10.dp, end = 4.dp),
                            ) {
                                Text(
                                    text = "Selected: $label",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                if (isTable || isList || isText) {
                                    IconActionButton(
                                        icon = Bi.PENCIL_SQUARE,
                                        contentDescription = "Edit $label",
                                        size = 34.dp,
                                        iconSize = 16.sp,
                                        onClick = {
                                            dialog = when {
                                                isTable -> EditorDialog.EditTable(selected)
                                                isList -> EditorDialog.EditList(selected)
                                                else -> EditorDialog.EditText(selected)
                                            }
                                        },
                                    )
                                }
                                IconActionButton(
                                    icon = Bi.TRASH,
                                    contentDescription = "Delete $label",
                                    tint = MaterialTheme.colorScheme.error,
                                    size = 34.dp,
                                    iconSize = 16.sp,
                                    onClick = { app.deleteObject(selected.id) },
                                )
                                IconActionButton(
                                    icon = Bi.X_LG,
                                    contentDescription = "Clear selection",
                                    size = 34.dp,
                                    iconSize = 15.sp,
                                    onClick = { app.selectObject(null) },
                                )
                            }
                        }
                    }
                }
            }

            if (isNarrow && showPages) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x66000000))
                        .clickable(
                            interactionSource = scrimInteraction,
                            indication = null,
                            onClick = { showPages = false },
                        ),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight()
                        .width(drawerWidth)
                        .shadow(6.dp)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent().changes.forEach { it.consume() }
                                }
                            }
                        },
                ) {
                    PageSidebar(
                        app = app,
                        pages = pages,
                        notebookId = notebookId,
                        sectionId = sectionId,
                        onAddPage = { dialog = EditorDialog.AddPage },
                        onRenamePage = { p -> dialog = EditorDialog.RenamePage(p.id, p.title) },
                        onDeletePage = { p -> dialog = EditorDialog.DeletePage(p.id, p.title) },
                        onInsertImage = { imagePicker.launch(arrayOf("image/*")) },
                        onInsertPdf = { pdfPicker.launch(arrayOf("application/pdf")) },
                        width = drawerWidth,
                        onClose = { showPages = false },
                        onPageSelected = { showPages = false },
                    )
                }
            }
        }
    }

    val currentDialog = dialog
    when (currentDialog) {
        null -> Unit
        EditorDialog.AddPage -> TextInputDialog(
            title = "New page",
            label = "Title",
            initial = "Page ${pages.size + 1}",
            confirmLabel = "Create",
            onDismiss = { dialog = null },
            onConfirm = { title ->
                dialog = null
                app.createPage(notebookId, sectionId, title, open = true)
                if (isNarrow) showPages = false
            },
        )
        is EditorDialog.RenamePage -> TextInputDialog(
            title = "Rename page",
            label = "Title",
            initial = currentDialog.current,
            onDismiss = { dialog = null },
            onConfirm = { title ->
                dialog = null
                app.renamePage(notebookId, currentDialog.id, title)
            },
        )
        is EditorDialog.DeletePage -> ConfirmDialog(
            title = "Delete page",
            text = "Delete page \"${currentDialog.title}\"?",
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                app.deletePage(notebookId, sectionId, currentDialog.id)
            },
        )
        is EditorDialog.EditTable -> TableEditDialog(
            obj = currentDialog.obj,
            onDismiss = { dialog = null },
            onSave = { table ->
                dialog = null
                val latest = app.currentPage?.objects?.firstOrNull { it.id == currentDialog.obj.id } ?: currentDialog.obj
                app.updateTable(latest, table)
            },
        )
        is EditorDialog.EditList -> ListEditDialog(
            obj = currentDialog.obj,
            onDismiss = { dialog = null },
            onSave = { list ->
                dialog = null
                val latest = app.currentPage?.objects?.firstOrNull { it.id == currentDialog.obj.id } ?: currentDialog.obj
                app.updateList(latest, list)
            },
        )
        is EditorDialog.EditText -> TextEditDialog(
            obj = currentDialog.obj,
            onDismiss = { dialog = null },
            onSave = { payload ->
                dialog = null
                val latest = app.currentPage?.objects?.firstOrNull { it.id == currentDialog.obj.id } ?: currentDialog.obj
                app.updateText(latest, payload)
            },
        )
    }
}

private fun cellTextAt(t: TablePayload, r: Int, c: Int): String =
    t.cells.lastOrNull { it.r == r && it.c == c }?.text ?: ""

private fun setCellText(t: TablePayload, r: Int, c: Int, text: String): TablePayload {
    val idx = t.cells.indexOfLast { it.r == r && it.c == c }
    val cells = if (idx >= 0) {
        t.cells.toMutableList().also { it[idx] = it[idx].copy(text = text) }
    } else {
        t.cells + Cell(r = r, c = c, rowSpan = 1, colSpan = 1, text = text, style = TableCellStyle())
    }
    return t.copy(cells = cells)
}

private fun addTableRow(t: TablePayload): TablePayload {
    val n = t.normalized()
    val h = n.rowHeights.lastOrNull() ?: 42f
    return n.copy(rows = n.rows + 1, rowHeights = n.rowHeights + h)
}

private fun removeTableRow(t: TablePayload): TablePayload {
    val n = t.normalized()
    if (n.rows <= 1) return n
    val rows = n.rows - 1
    return n.copy(
        rows = rows,
        rowHeights = n.rowHeights.take(rows),
        cells = n.cells.filter { it.r < rows && it.c < n.cols },
    )
}

private fun addTableCol(t: TablePayload): TablePayload {
    val n = t.normalized()
    val w = n.columns.lastOrNull()?.width ?: 120f
    return n.copy(cols = n.cols + 1, columns = n.columns + TableColumn(w))
}

private fun removeTableCol(t: TablePayload): TablePayload {
    val n = t.normalized()
    if (n.cols <= 1) return n
    val cols = n.cols - 1
    return n.copy(
        cols = cols,
        columns = n.columns.take(cols),
        cells = n.cells.filter { it.r < n.rows && it.c < cols },
    )
}

@Composable
private fun TableEditDialog(
    obj: CanvasObject,
    onDismiss: () -> Unit,
    onSave: (TablePayload) -> Unit,
) {
    var table by remember(obj.id, obj.revision.clock, obj.payloadJson) {
        mutableStateOf((InkCodec.tableOf(obj.payloadJson) ?: TablePayload()).normalized())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit table (${table.rows}x${table.cols})", fontSize = 16.sp) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DialogSmallButton("+ Row") { table = addTableRow(table) }
                    DialogSmallButton("- Row") { table = removeTableRow(table) }
                    DialogSmallButton("+ Col") { table = addTableCol(table) }
                    DialogSmallButton("- Col") { table = removeTableCol(table) }
                }
                Text(
                    text = "Rect ${tableWidthOf(table)}x${tableHeightOf(table)} · edit cells below",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    for (r in 0 until table.rows) {
                        Row {
                            for (c in 0 until table.cols) {
                                val isHeader = r == 0
                                BasicTextField(
                                    value = cellTextAt(table, r, c),
                                    onValueChange = { table = setCellText(table, r, c, it) },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        fontSize = 12.sp,
                                        color = Color(0xFF111827),
                                        fontWeight = if (isHeader) FontWeight.Bold else FontWeight.Normal,
                                    ),
                                    modifier = Modifier
                                        .padding(1.dp)
                                        .width(72.dp)
                                        .height(32.dp)
                                        .background(if (isHeader) Color(0xFFF3F4F6) else Color.White)
                                        .border(1.dp, Color(0xFF9CA3AF))
                                        .padding(horizontal = 4.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(table.normalized()) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ListEditDialog(
    obj: CanvasObject,
    onDismiss: () -> Unit,
    onSave: (ListPayload) -> Unit,
) {
    val initial = remember(obj.id, obj.revision.clock, obj.payloadJson) {
        InkCodec.listOf(obj.payloadJson) ?: ListPayload()
    }
    var list by remember(initial) { mutableStateOf(initial) }
    var itemsText by remember(initial) { mutableStateOf(initial.items.joinToString("\n")) }
    val previewItems = itemsText.split('\n')
    fun checkedSized(count: Int): List<Boolean> = List(count) { i -> list.checked.getOrNull(i) ?: false }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isChecklist(list)) "Edit checklist" else "Edit list", fontSize = 16.sp) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    Text("Style:", style = MaterialTheme.typography.labelMedium)
                    ToolLabeledButton(
                        icon = Bi.LIST_UL,
                        label = "Bullet",
                        selected = list.listStyle == "bullet",
                    ) {
                        list = list.copy(listStyle = "bullet")
                    }
                    ToolLabeledButton(
                        icon = Bi.LIST_OL,
                        label = "Numbered",
                        selected = list.listStyle == "numbered",
                    ) {
                        list = list.copy(listStyle = "numbered")
                    }
                    ToolLabeledButton(
                        icon = Bi.CHECK2_SQUARE,
                        label = "Checklist",
                        selected = isChecklist(list),
                    ) {
                        list = list.copy(listStyle = "checklist", checked = checkedSized(previewItems.size))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Font size:", style = MaterialTheme.typography.labelMedium)
                    DialogSmallButton("-") { list = list.copy(fontSize = (list.fontSize - 2f).coerceIn(8f, 96f)) }
                    Text(
                        text = "${list.fontSize.toInt()}",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    DialogSmallButton("+") { list = list.copy(fontSize = (list.fontSize + 2f).coerceIn(8f, 96f)) }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Items (one per line)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(2.dp))
                BasicTextField(
                    value = itemsText,
                    onValueChange = { itemsText = it },
                    textStyle = TextStyle(fontSize = 14.sp, color = Color(0xFF111827)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .background(Color.White)
                        .border(1.dp, Color(0xFF9CA3AF))
                        .padding(6.dp),
                )
                if (isChecklist(list)) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Checked items",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val checkedNow = checkedSized(previewItems.size)
                    previewItems.forEachIndexed { idx, item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = checkedNow.getOrNull(idx) ?: false,
                                onCheckedChange = { value ->
                                    val next = checkedNow.toMutableList()
                                    next[idx] = value
                                    list = list.copy(checked = next)
                                },
                            )
                            Text(
                                text = item.ifBlank { "(empty)" },
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val items = itemsText.split('\n')
                val checked = List(items.size) { i -> list.checked.getOrNull(i) ?: false }
                onSave(list.copy(items = items, checked = checked))
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun TextEditDialog(
    obj: CanvasObject,
    onDismiss: () -> Unit,
    onSave: (TextPayload) -> Unit,
) {
    val initial = remember(obj.id, obj.revision.clock, obj.payloadJson) {
        InkCodec.textOf(obj.payloadJson) ?: TextPayload()
    }
    var payload by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit text", fontSize = 16.sp) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                TextStyleControls(style = payload, onChange = { payload = it })
                Spacer(Modifier.height(6.dp))
                BasicTextField(
                    value = payload.text,
                    onValueChange = { payload = payload.copy(text = it) },
                    textStyle = TextStyle(fontSize = 14.sp, color = Color(0xFF111827)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(96.dp)
                        .background(Color.White)
                        .border(1.dp, Color(0xFF9CA3AF))
                        .padding(6.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(payload) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun TextStyleControls(
    style: TextPayload,
    onChange: (TextPayload) -> Unit,
) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            ToolIconButton(icon = Bi.TYPE_BOLD, contentDescription = "Bold", selected = style.bold) {
                onChange(style.copy(bold = !style.bold))
            }
            ToolIconButton(icon = Bi.TYPE_ITALIC, contentDescription = "Italic", selected = style.italic) {
                onChange(style.copy(italic = !style.italic))
            }
            ToolIconButton(icon = Bi.TYPE_UNDERLINE, contentDescription = "Underline", selected = style.underline) {
                onChange(style.copy(underline = !style.underline))
            }
            Spacer(Modifier.width(2.dp))
            Text("Size:", style = MaterialTheme.typography.labelMedium)
            DialogSmallButton("-") { onChange(style.copy(fontSize = (style.fontSize - 2f).coerceIn(8f, 96f))) }
            Text(
                text = "${style.fontSize.toInt()}",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            DialogSmallButton("+") { onChange(style.copy(fontSize = (style.fontSize + 2f).coerceIn(8f, 96f))) }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            Text("Highlight:", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(4.dp))
            val swatches = listOf(
                "None" to "",
                "Yellow" to "#FFFFF59D",
                "Green" to "#FFC8E6C9",
                "Blue" to "#FFBBDEFB",
                "Pink" to "#FFF8BBD0",
            )
            for ((name, hex) in swatches) {
                ToolTextPill(label = name, selected = style.highlight.equals(hex, ignoreCase = true)) {
                    onChange(style.copy(highlight = hex))
                }
            }
        }
    }
}

@Composable
private fun DialogSmallButton(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        modifier = Modifier.height(32.dp),
    ) {
        Text(label, fontSize = 12.sp)
    }
}

@Composable
private fun PageSidebar(
    app: AppState,
    pages: List<CanvasPage>,
    notebookId: String,
    sectionId: String,
    onAddPage: () -> Unit,
    onRenamePage: (CanvasPage) -> Unit,
    onDeletePage: (CanvasPage) -> Unit,
    onInsertImage: () -> Unit,
    onInsertPdf: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 220.dp,
    onClose: (() -> Unit)? = null,
    onPageSelected: () -> Unit = {},
) {
    Column(
        modifier = modifier
            .width(width)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Pages (${pages.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            IconActionButton(
                icon = Bi.PLUS_LG,
                contentDescription = "Add page",
                container = MaterialTheme.colorScheme.surfaceVariant,
                onClick = onAddPage,
            )
            if (onClose != null) {
                IconActionButton(
                    icon = Bi.X_LG,
                    contentDescription = "Close pages",
                    container = MaterialTheme.colorScheme.surfaceVariant,
                    onClick = onClose,
                )
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(pages, key = { it.id }) { p ->
                val selected = p.id == app.openPageId
                val pageTitle = p.title.ifBlank { "(untitled)" }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable {
                            app.openPage(notebookId, sectionId, p.id)
                            onPageSelected()
                        }
                        .padding(start = 6.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = pageTitle,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${if (p.id == app.openPageId) app.currentPage?.objects?.size ?: p.objects.size else p.objects.size} obj" +
                                if (!p.backgroundAssetId.isNullOrBlank()) " · bg" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconActionButton(
                        icon = Bi.PENCIL,
                        contentDescription = "Rename page $pageTitle",
                        size = 34.dp,
                        iconSize = 15.sp,
                        onClick = { onRenamePage(p) },
                    )
                    IconActionButton(
                        icon = Bi.TRASH,
                        contentDescription = "Delete page $pageTitle",
                        tint = MaterialTheme.colorScheme.error,
                        size = 34.dp,
                        iconSize = 15.sp,
                        onClick = { onDeletePage(p) },
                    )
                }
            }
        }
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconActionButton(
                icon = Bi.IMAGE,
                contentDescription = "Insert image",
                container = MaterialTheme.colorScheme.surfaceVariant,
                onClick = onInsertImage,
            )
            IconActionButton(
                icon = Bi.FILE_EARMARK_PDF,
                contentDescription = "Insert PDF",
                container = MaterialTheme.colorScheme.surfaceVariant,
                onClick = onInsertPdf,
            )
        }
    }
}

@Composable
private fun TopBarIconButton(
    icon: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    emphasized: Boolean = false,
    isToggle: Boolean = false,
) {
    val container = when {
        emphasized -> MaterialTheme.colorScheme.primary
        highlighted -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val content = when {
        emphasized -> MaterialTheme.colorScheme.onPrimary
        highlighted -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .size(38.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(10.dp))
            .background(container)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                role = Role.Button
                if (isToggle) selected = highlighted
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center,
    ) {
        BiIcon(icon = icon, contentDescription = null, tint = content, size = 18.sp)
    }
}

@Composable
private fun ToolIconButton(
    icon: String,
    contentDescription: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val background = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val foreground = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                role = Role.Button
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(background),
            contentAlignment = Alignment.Center,
        ) {
            BiIcon(icon = icon, contentDescription = null, tint = foreground, size = 18.sp)
        }
    }
}

@Composable
private fun ToolGroupButton(
    icon: String,
    contentDescription: String,
    selected: Boolean,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val background = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val foreground = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                role = Role.Button
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(background)
                .border(
                    width = if (expanded) 1.dp else 0.dp,
                    color = if (expanded) MaterialTheme.colorScheme.primary else Color.Transparent,
                    shape = RoundedCornerShape(10.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            BiIcon(
                icon = icon,
                contentDescription = null,
                tint = foreground,
                size = 18.sp,
                modifier = Modifier.padding(bottom = 2.dp),
            )
            BiIcon(
                icon = Bi.CHEVRON_DOWN,
                contentDescription = null,
                tint = foreground.copy(alpha = 0.75f),
                size = 8.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 2.dp, bottom = 1.dp),
            )
        }
    }
}

@Composable
private fun ToolGroupMenu(
    group: ToolGroup,
    currentTool: Tool,
    onSelect: (Tool) -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(
            text = group.title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
        )
        for (row in group.tools.chunked(4)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (t in row) {
                    ToolMenuItem(
                        tool = t,
                        selected = t == currentTool,
                        onClick = { onSelect(t) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolMenuItem(
    tool: Tool,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val background = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val foreground = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    Column(
        modifier = Modifier
            .width(58.dp)
            .height(54.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .border(if (selected) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = toolContentDescription(tool)
                role = Role.Button
                this.selected = selected
            }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        BiIcon(icon = toolIcon(tool), contentDescription = null, tint = foreground, size = 18.sp)
        Spacer(Modifier.height(2.dp))
        Text(
            text = tool.label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 11.sp,
            lineHeight = 12.sp,
            color = foreground,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ToolLabeledButton(
    icon: String,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val background = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val foreground = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.selected = selected
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        BiIcon(icon = icon, contentDescription = null, tint = foreground, size = 16.sp)
        Text(
            text = label,
            color = foreground,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ToolTextPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val background = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val foreground = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = Modifier
            .padding(horizontal = 2.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(background)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.selected = selected
            }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = foreground,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ColorDot(color: Long, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(if (selected) 20.dp else 18.dp)
                .clip(CircleShape)
                .background(Color(color.toInt()))
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else Color(0x33000000),
                    shape = CircleShape,
                ),
        )
    }
}

@Composable
private fun WidthDot(width: Float, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else Color(0x22000000),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size((4f + width).coerceAtMost(12f).dp)
                    .clip(CircleShape)
                    .background(Color(0xFF111827)),
            )
        }
    }
}

@Composable
private fun ToolbarSeparator() {
    Box(
        modifier = Modifier
            .padding(horizontal = 3.dp)
            .width(1.dp)
            .height(16.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

@Composable
private fun CompactIconButton(icon: String, contentDescription: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .padding(horizontal = 1.dp)
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                role = Role.Button
            },
        contentAlignment = Alignment.Center,
    ) {
        BiIcon(
            icon = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            size = 15.sp,
        )
    }
}

@Composable
private fun IconActionButton(
    icon: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    container: Color = Color.Transparent,
    size: Dp = 36.dp,
    iconSize: TextUnit = 17.sp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(9.dp))
            .background(container)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                role = Role.Button
            },
        contentAlignment = Alignment.Center,
    ) {
        BiIcon(icon = icon, contentDescription = null, tint = tint, size = iconSize)
    }
}

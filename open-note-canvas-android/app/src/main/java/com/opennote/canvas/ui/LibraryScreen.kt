package com.opennote.canvas.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.opennote.canvas.AppState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed class LibDialog {
    object NewNotebook : LibDialog()
    data class NewSection(val notebookId: String) : LibDialog()
    data class NewPage(val notebookId: String, val sectionId: String) : LibDialog()
    data class RenameNotebook(val id: String, val current: String) : LibDialog()
    data class RenameSection(val notebookId: String, val id: String, val current: String) : LibDialog()
    data class RenamePage(val notebookId: String, val id: String, val current: String) : LibDialog()
    data class DeleteNotebook(val id: String, val title: String) : LibDialog()
    data class DeleteSection(val notebookId: String, val id: String, val title: String) : LibDialog()
    data class DeletePage(val notebookId: String, val sectionId: String, val id: String, val title: String) : LibDialog()
}

@Composable
fun LibraryScreen(app: AppState) {
    var topTab by rememberSaveable { mutableStateOf(0) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 4.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TopSwitchTab(
                        label = "Home",
                        selected = topTab == 0,
                        onClick = { topTab = 0 },
                        modifier = Modifier.weight(1f),
                    )
                    TopSwitchTab(
                        label = "Notes",
                        selected = topTab == 1,
                        onClick = { topTab = 1 },
                        modifier = Modifier.weight(1f),
                    )
                    TopSwitchTab(
                        label = "Cloud Library",
                        selected = topTab == 2,
                        onClick = { topTab = 2 },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (topTab) {
                    0 -> HomeScreen(
                        app = app,
                        onOpenNotes = { topTab = 1 },
                        onOpenLibrary = { topTab = 2 },
                        onOpenReading = { entry ->
                            app.cloudLibrary.ensureLoaded()
                            app.cloudLibrary.onFileClick(entry.toLibraryFile())
                        },
                        onSearchAll = { showSearch = true },
                    )
                    1 -> NotesLibraryScreen(app, onSearchAll = { showSearch = true })
                    else -> CloudLibraryScreen(
                        state = app.cloudLibrary,
                        onSearchAll = { showSearch = true },
                        onOpenAsCanvasNote = { file ->
                            app.cloudLibrary.closePreview()
                            app.importLibraryPdfAsNotebook(file)
                        },
                        pdfImporting = app.pdfImporting,
                        pdfImportFileId = app.pdfImportFileId,
                        pdfImportProgress = app.pdfImportProgress,
                    )
                }
            }
        }

        app.cloudLibrary.ui.preview?.let { preview ->
            key(preview.nonce) {
                CloudLibraryPreviewOverlay(
                    file = preview.file,
                    state = app.cloudLibrary,
                    onClose = { app.cloudLibrary.closePreview() },
                    onOpenAsCanvasNote = { file ->
                        app.cloudLibrary.closePreview()
                        app.importLibraryPdfAsNotebook(file)
                    },
                    pdfImporting = app.pdfImporting,
                    initialPage = preview.initialPage,
                )
            }
        }

        if (showSearch) {
            UnifiedSearchScreen(
                app = app,
                onClose = { showSearch = false },
                onOpenNotePage = { notebookId, sectionId, pageId ->
                    showSearch = false
                    app.openPage(notebookId, sectionId, pageId)
                },
                onOpenCloudFolder = { folderId ->
                    showSearch = false
                    topTab = 2
                    app.cloudLibrary.ensureLoaded()
                    app.cloudLibrary.enterFolder(folderId)
                },
                onOpenCloudFile = { file ->
                    showSearch = false
                    topTab = 2
                    app.cloudLibrary.ensureLoaded()
                    app.cloudLibrary.onFileClick(file)
                },
            )
        }
    }
}

@Composable
private fun TopSwitchTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val foreground = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .padding(horizontal = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = foreground,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            style = MaterialTheme.typography.titleSmall,
        )
    }
}

@Composable
private fun NotesLibraryScreen(app: AppState, onSearchAll: () -> Unit = {}) {
    val tree = app.tree
    var selectedNotebookId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSectionId by rememberSaveable { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<LibDialog?>(null) }
    var confirmUnpair by remember { mutableStateOf(false) }

    val notebook = tree.firstOrNull { it.id == selectedNotebookId } ?: tree.firstOrNull()
    val section = notebook?.sections?.firstOrNull { it.id == selectedSectionId } ?: notebook?.sections?.firstOrNull()

    LaunchedEffect(tree.map { it.id }) {
        if (selectedNotebookId == null || tree.none { it.id == selectedNotebookId }) {
            selectedNotebookId = tree.firstOrNull()?.id
        }
    }
    LaunchedEffect(notebook?.id, notebook?.sections?.map { it.id }) {
        val sections = notebook?.sections ?: emptyList()
        if (selectedSectionId == null || sections.none { it.id == selectedSectionId }) {
            selectedSectionId = sections.firstOrNull()?.id
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.importZip(uri)
    }

    val context = LocalContext.current
    var pendingExport by remember { mutableStateOf<String?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        val what = pendingExport
        pendingExport = null
        when (what) {
            "zip" -> app.exportZip()
            "pdf" -> app.exportPdf()
        }
    }
    fun startExport(kind: String) {
        val needsPermission = Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingExport = kind
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else if (kind == "zip") {
            app.exportZip()
        } else {
            app.exportPdf()
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Open Note Canvas",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = statusLine(app),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = onSearchAll) { Text("Search all") }
                    Spacer(Modifier.width(2.dp))
                    Button(onClick = { app.syncNow(showMessage = true) }, enabled = !app.syncing) {
                        Text(if (app.syncing) "Syncing..." else "Sync")
                    }
                }
                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { startExport("zip") }, enabled = !app.exporting) { Text("Export ZIP") }
                    TextButton(onClick = { startExport("pdf") }, enabled = !app.exporting) { Text("Export PDF") }
                    TextButton(onClick = { importLauncher.launch(arrayOf("*/*")) }, enabled = !app.exporting) { Text("Import ZIP") }
                    TextButton(onClick = { confirmUnpair = true }) { Text("Unpair") }
                    if (app.exporting) {
                        Text("Working...", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxSize()) {
            PaneColumn(
                title = "Notebooks (${tree.size})",
                addLabel = "Notebook",
                onAdd = { dialog = LibDialog.NewNotebook },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) {
                if (tree.isEmpty()) {
                    item { EmptyHint("No notebooks yet.\nTap \"+ Notebook\" to create one.") }
                }
                items(tree, key = { it.id }) { nb ->
                    TreeItemRow(
                        title = nb.title.ifBlank { "(untitled notebook)" },
                        subtitle = "${nb.sections.size} section(s)",
                        selected = nb.id == notebook?.id,
                        onClick = {
                            selectedNotebookId = nb.id
                            selectedSectionId = null
                        },
                        onRename = { dialog = LibDialog.RenameNotebook(nb.id, nb.title) },
                        onDelete = { dialog = LibDialog.DeleteNotebook(nb.id, nb.title) },
                    )
                }
            }
            VerticalDivider()
            PaneColumn(
                title = "Sections (${notebook?.sections?.size ?: 0})",
                addLabel = "Section",
                onAdd = notebook?.let { nb -> { dialog = LibDialog.NewSection(nb.id) } },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) {
                val sections = notebook?.sections ?: emptyList()
                if (notebook == null) {
                    item { EmptyHint("Create or select a notebook first.") }
                } else if (sections.isEmpty()) {
                    item { EmptyHint("No sections yet.\nTap \"+ Section\" to create one.") }
                }
                items(sections, key = { it.id }) { sec ->
                    val nb = notebook ?: return@items
                    TreeItemRow(
                        title = sec.title.ifBlank { "(untitled section)" },
                        subtitle = "${sec.pages.size} page(s)",
                        selected = sec.id == section?.id,
                        onClick = { selectedSectionId = sec.id },
                        onRename = { dialog = LibDialog.RenameSection(nb.id, sec.id, sec.title) },
                        onDelete = { dialog = LibDialog.DeleteSection(nb.id, sec.id, sec.title) },
                    )
                }
            }
            VerticalDivider()
            PaneColumn(
                title = "Pages (${section?.pages?.size ?: 0})",
                addLabel = "Page",
                onAdd = if (notebook != null && section != null) {
                    { dialog = LibDialog.NewPage(notebook.id, section.id) }
                } else null,
                modifier = Modifier.weight(1.25f).fillMaxHeight(),
            ) {
                val pages = section?.pages ?: emptyList()
                if (section == null) {
                    item { EmptyHint("Create or select a section to see pages.") }
                } else if (pages.isEmpty()) {
                    item { EmptyHint("No pages yet.\nTap \"+ Page\" to create one.") }
                }
                items(pages, key = { it.id }) { page ->
                    val nb = notebook ?: return@items
                    val sec = section ?: return@items
                    PageRow(
                        title = page.title.ifBlank { "(untitled page)" },
                        subtitle = pageSubtitle(page),
                        onClick = { app.openPage(nb.id, sec.id, page.id) },
                        onRename = { dialog = LibDialog.RenamePage(nb.id, page.id, page.title) },
                        onDelete = { dialog = LibDialog.DeletePage(nb.id, sec.id, page.id, page.title) },
                    )
                }
            }
        }
    }

    val currentDialog = dialog
    when (currentDialog) {
        null -> Unit
        LibDialog.NewNotebook -> TextInputDialog(
            title = "New notebook",
            label = "Title",
            initial = "Notebook ${tree.size + 1}",
            confirmLabel = "Create",
            onDismiss = { dialog = null },
            onConfirm = { title ->
                dialog = null
                app.createNotebook(title)
            },
        )
        is LibDialog.NewSection -> TextInputDialog(
            title = "New section",
            label = "Title",
            initial = "Section ${(notebook?.sections?.size ?: 0) + 1}",
            confirmLabel = "Create",
            onDismiss = { dialog = null },
            onConfirm = { title ->
                dialog = null
                app.createSection(currentDialog.notebookId, title)
            },
        )
        is LibDialog.NewPage -> TextInputDialog(
            title = "New page",
            label = "Title",
            initial = "Page ${(section?.pages?.size ?: 0) + 1}",
            confirmLabel = "Create",
            onDismiss = { dialog = null },
            onConfirm = { title ->
                dialog = null
                app.createPage(currentDialog.notebookId, currentDialog.sectionId, title)
            },
        )
        is LibDialog.RenameNotebook -> TextInputDialog(
            title = "Rename notebook",
            label = "Title",
            initial = currentDialog.current,
            onDismiss = { dialog = null },
            onConfirm = { title ->
                dialog = null
                app.renameNotebook(currentDialog.id, title)
            },
        )
        is LibDialog.RenameSection -> TextInputDialog(
            title = "Rename section",
            label = "Title",
            initial = currentDialog.current,
            onDismiss = { dialog = null },
            onConfirm = { title ->
                dialog = null
                app.renameSection(currentDialog.notebookId, currentDialog.id, title)
            },
        )
        is LibDialog.RenamePage -> TextInputDialog(
            title = "Rename page",
            label = "Title",
            initial = currentDialog.current,
            onDismiss = { dialog = null },
            onConfirm = { title ->
                dialog = null
                app.renamePage(currentDialog.notebookId, currentDialog.id, title)
            },
        )
        is LibDialog.DeleteNotebook -> ConfirmDialog(
            title = "Delete notebook",
            text = "Delete \"${currentDialog.title}\" and its sections/pages?",
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                app.deleteNotebook(currentDialog.id)
            },
        )
        is LibDialog.DeleteSection -> ConfirmDialog(
            title = "Delete section",
            text = "Delete \"${currentDialog.title}\" and its pages?",
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                app.deleteSection(currentDialog.notebookId, currentDialog.id)
            },
        )
        is LibDialog.DeletePage -> ConfirmDialog(
            title = "Delete page",
            text = "Delete page \"${currentDialog.title}\"?",
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                app.deletePage(currentDialog.notebookId, currentDialog.sectionId, currentDialog.id)
            },
        )
    }

    if (confirmUnpair) {
        ConfirmDialog(
            title = "Unpair device",
            text = "Remove the saved token and return to pairing? Local notebooks stay on this device.",
            confirmLabel = "Unpair",
            onDismiss = { confirmUnpair = false },
            onConfirm = {
                confirmUnpair = false
                app.unpair()
            },
        )
    }
}

internal fun statusLine(app: AppState): String {
    val sync = if (app.lastSyncAt > 0L) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(app.lastSyncAt))
    } else {
        "never"
    }
    val device = app.deviceId.take(8).ifBlank { "-" }
    return "Device $device · Pending outbox ${app.pendingCount} · Last sync $sync · ${app.syncStatus}"
}

private fun pageSubtitle(page: com.opennote.canvas.core.CanvasPage): String {
    val parts = mutableListOf("${page.objects.size} object(s)")
    if (!page.backgroundAssetId.isNullOrBlank()) parts.add("PDF/image background")
    return parts.joinToString(" · ")
}

@Composable
private fun PaneColumn(
    title: String,
    addLabel: String,
    onAdd: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (onAdd != null) {
                TextButton(
                    onClick = onAdd,
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    modifier = Modifier.height(30.dp),
                ) {
                    Text("+ $addLabel", fontSize = 12.sp)
                }
            }
        }
        HorizontalDivider()
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            content = content,
        )
    }
}

@Composable
private fun TreeItemRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val background = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        TextButton(
            onClick = onRename,
            contentPadding = PaddingValues(horizontal = 4.dp),
            modifier = Modifier.widthIn(min = 30.dp),
        ) {
            Text("Edit", fontSize = 11.sp)
        }
        TextButton(
            onClick = onDelete,
            contentPadding = PaddingValues(horizontal = 4.dp),
            modifier = Modifier.widthIn(min = 30.dp),
        ) {
            Text("Del", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun PageRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 2.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Text("Open", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 4.dp))
        TextButton(
            onClick = onRename,
            contentPadding = PaddingValues(horizontal = 4.dp),
            modifier = Modifier.widthIn(min = 30.dp),
        ) {
            Text("Edit", fontSize = 11.sp)
        }
        TextButton(
            onClick = onDelete,
            contentPadding = PaddingValues(horizontal = 4.dp),
            modifier = Modifier.widthIn(min = 30.dp),
        ) {
            Text("Del", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

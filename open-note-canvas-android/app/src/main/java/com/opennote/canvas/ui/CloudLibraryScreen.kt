package com.opennote.canvas.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryFolder
import com.opennote.canvas.core.LibraryTrashItem
import com.opennote.canvas.core.canPreview
import com.opennote.canvas.core.effectivePreviewKind
import com.opennote.canvas.core.isFolder
import com.opennote.canvas.core.isPptx
import com.opennote.canvas.core.isWordDocx
import com.opennote.canvas.library.CloudLibraryState
import com.opennote.canvas.library.CloudLibraryUiState
import com.opennote.canvas.library.CloudLibraryView
import com.opennote.canvas.library.CloudUploadMode
import com.opennote.canvas.library.CloudUploadStatus
import com.opennote.canvas.library.CloudUploadTask
import com.opennote.canvas.library.PdfNotebookImport
import java.util.Locale

private sealed interface CloudDialogState {
    data object NewFolder : CloudDialogState
    data object NewMarkdown : CloudDialogState
    data class RenameFolder(val folder: LibraryFolder) : CloudDialogState
    data class RenameFile(val file: LibraryFile) : CloudDialogState
    data class Move(val target: CloudMoveTarget) : CloudDialogState
    data class DeleteFolder(val folder: LibraryFolder) : CloudDialogState
    data class DeleteFile(val file: LibraryFile) : CloudDialogState
    data class PurgeTrash(val item: LibraryTrashItem) : CloudDialogState
    data object EmptyTrash : CloudDialogState
    data class ReplaceConfirm(val file: LibraryFile) : CloudDialogState
}

private class CloudFileRowActions(
    val onOpen: (LibraryFile) -> Unit,
    val onPreview: (LibraryFile) -> Unit,
    val onDownload: (LibraryFile) -> Unit,
    val onFavorite: (LibraryFile) -> Unit,
    val onRename: (LibraryFile) -> Unit,
    val onMove: (LibraryFile) -> Unit,
    val onReplace: (LibraryFile) -> Unit,
    val onDelete: (LibraryFile) -> Unit,
    val onOpenAsCanvasNote: (LibraryFile) -> Unit,
    val pdfImporting: Boolean,
    val pdfImportFileId: String?,
)

/**
 * Cloud Library screen (Notes | Cloud Library top-level module).
 * All Files / Favorites / Recent / Trash / Search, folder & file operations, chunked uploads,
 * replace upload, streaming downloads and in-app previews (PDF/TXT/MD/docx/pptx).
 */
@Composable
fun CloudLibraryScreen(
    state: CloudLibraryState,
    onSearchAll: () -> Unit = {},
    onOpenAsCanvasNote: (LibraryFile) -> Unit = {},
    pdfImporting: Boolean = false,
    pdfImportFileId: String? = null,
    pdfImportProgress: String? = null,
) {
    val ui = state.ui
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var dialog by remember { mutableStateOf<CloudDialogState?>(null) }
    var replaceTarget by remember { mutableStateOf<LibraryFile?>(null) }
    var pendingDownload by remember { mutableStateOf<LibraryFile?>(null) }

    LaunchedEffect(Unit) {
        state.ensureLoaded()
    }

    LaunchedEffect(ui.message) {
        val m = ui.message ?: return@LaunchedEffect
        Toast.makeText(context, m, Toast.LENGTH_SHORT).show()
        state.clearMessage()
    }

    // Upload: SAF multi-select with */* then validate extension (no storage permission needed).
    val uploadPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) state.enqueueUploads(uris)
    }
    // Replace upload: SAF single select.
    val replacePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val target = replaceTarget
        replaceTarget = null
        if (uri != null && target != null) state.enqueueReplace(target, uri)
    }
    // API 26-28 download permission (public Downloads/MyCloudLibrary).
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        val pending = pendingDownload
        pendingDownload = null
        if (pending != null) state.download(pending)
    }
    fun startDownload(file: LibraryFile) {
        val needsPermission = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingDownload = file
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            state.download(file)
        }
    }

    val fileActions = CloudFileRowActions(
        onOpen = { state.onFileClick(it) },
        onPreview = { state.openPreview(it) },
        onDownload = { startDownload(it) },
        onFavorite = { state.toggleFavorite(it) },
        onRename = { dialog = CloudDialogState.RenameFile(it) },
        onMove = { dialog = CloudDialogState.Move(CloudMoveTarget.File(it)) },
        onReplace = { dialog = CloudDialogState.ReplaceConfirm(it) },
        onDelete = { dialog = CloudDialogState.DeleteFile(it) },
        onOpenAsCanvasNote = onOpenAsCanvasNote,
        pdfImporting = pdfImporting,
        pdfImportFileId = pdfImportFileId,
    )

    Box(modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            CloudHeader(ui, state, focusManager, onSearchAll)
            CloudTabs(ui, state)
            if (pdfImporting) {
                Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = pdfImportProgress ?: "Importing PDF as canvas note...",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 3.dp))
                    }
                }
            }
            if (ui.busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            if (ui.searchActive) {
                SearchContent(
                    state = state,
                    ui = ui,
                    actions = fileActions,
                    modifier = Modifier.weight(1f),
                )
            } else {
                when (ui.view) {
                    CloudLibraryView.ALL -> {
                        FolderActionsRow(
                            onNewFolder = { dialog = CloudDialogState.NewFolder },
                            onUpload = { uploadPicker.launch(arrayOf("*/*")) },
                            onNewMarkdown = { dialog = CloudDialogState.NewMarkdown },
                        )
                        BreadcrumbRow(ui, state)
                        FolderContent(
                            state = state,
                            ui = ui,
                            actions = fileActions,
                            onDialog = { dialog = it },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    CloudLibraryView.FAVORITES -> FileListContent(
                        state = state,
                        ui = ui,
                        files = ui.favorites,
                        emptyHint = "No favorite files yet.",
                        actions = fileActions,
                        showPath = true,
                        modifier = Modifier.weight(1f),
                    )
                    CloudLibraryView.RECENT -> FileListContent(
                        state = state,
                        ui = ui,
                        files = ui.recent,
                        emptyHint = "No recently opened files yet.",
                        actions = fileActions,
                        showPath = true,
                        modifier = Modifier.weight(1f),
                    )
                    CloudLibraryView.TRASH -> TrashContent(
                        state = state,
                        ui = ui,
                        onPurge = { dialog = CloudDialogState.PurgeTrash(it) },
                        onEmpty = { dialog = CloudDialogState.EmptyTrash },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            DownloadBar(ui)
            UploadPanel(ui, state)
        }
    }

    // ---------- dialogs ----------
    when (val d = dialog) {
        null -> Unit
        CloudDialogState.NewFolder -> CloudTextInputDialog(
            title = "New folder",
            label = "Folder name",
            initialValue = "",
            confirmLabel = "Create",
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                state.createFolder(it)
            },
        )
        CloudDialogState.NewMarkdown -> CloudTextInputDialog(
            title = "New Markdown",
            label = "File name",
            initialValue = "",
            confirmLabel = "Create",
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                state.createMarkdown(it)
            },
        )
        is CloudDialogState.RenameFolder -> CloudTextInputDialog(
            title = "Rename folder",
            label = "Folder name",
            initialValue = d.folder.name,
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                state.renameFolder(d.folder, it)
            },
        )
        is CloudDialogState.RenameFile -> CloudTextInputDialog(
            title = "Rename file (keep extension)",
            label = "File name",
            initialValue = fileStem(d.file.name, d.file.ext),
            suffix = dotExt(d.file.ext),
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                state.renameFile(d.file, it)
            },
        )
        is CloudDialogState.Move -> {
            LaunchedEffect(d) { state.loadMoveFolders() }
            CloudMoveDialog(
                target = d.target,
                allFolders = ui.moveFolders,
                loading = ui.moveFoldersLoading,
                onDismiss = { dialog = null },
                onSelect = { targetId ->
                    dialog = null
                    when (val t = d.target) {
                        is CloudMoveTarget.Folder -> state.moveFolder(t.folder, targetId)
                        is CloudMoveTarget.File -> state.moveFile(t.file, targetId)
                    }
                },
            )
        }
        is CloudDialogState.DeleteFolder -> CloudConfirmDialog(
            title = "Move to Trash",
            message = "Folder \"${d.folder.name}\" and everything inside will be moved to Trash. You can restore it from Trash.",
            confirmLabel = "Move to Trash",
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                state.deleteFolder(d.folder)
            },
        )
        is CloudDialogState.DeleteFile -> CloudConfirmDialog(
            title = "Move to Trash",
            message = "\"${d.file.name}\" will be moved to Trash. You can restore it from Trash.",
            confirmLabel = "Move to Trash",
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                state.deleteFile(d.file)
            },
        )
        is CloudDialogState.PurgeTrash -> CloudConfirmDialog(
            title = "Delete permanently",
            message = if (d.item.isFolder) {
                "Permanently delete folder \"${d.item.name}\"?\n" +
                    "Files inside will be kept as unfiled and placed in the root directory; " +
                    "the folder structure will be permanently removed. This cannot be undone."
            } else {
                "Permanently delete file \"${d.item.name}\"?\nThis cannot be undone."
            },
            confirmLabel = "Delete forever",
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                state.purgeTrashItem(d.item)
            },
        )
        CloudDialogState.EmptyTrash -> CloudConfirmDialog(
            title = "Empty Trash",
            message = "Permanently delete ${ui.trash.size} item(s) in Trash? This cannot be undone.\n" +
                "Note: files inside deleted folders are kept as unfiled in root; " +
                "individually deleted files are permanently removed.",
            confirmLabel = "Empty Trash",
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                state.emptyTrash()
            },
        )
        is CloudDialogState.ReplaceConfirm -> CloudConfirmDialog(
            title = "Replace upload",
            message = "This will overwrite the original content of \"${d.file.name}\". The previous content cannot be recovered.\n" +
                "Only a file with the same extension (${dotExt(d.file.ext) ?: "same as original"}) is allowed.",
            confirmLabel = "Choose file and replace",
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                replaceTarget = d.file
                replacePicker.launch(arrayOf("*/*"))
            },
        )
    }

}

// ---------- header / tabs ----------

@Composable
private fun CloudHeader(
    ui: CloudLibraryUiState,
    state: CloudLibraryState,
    focusManager: androidx.compose.ui.focus.FocusManager,
    onSearchAll: () -> Unit = {},
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Cloud Library",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onSearchAll) { Text("Search all") }
            TextButton(onClick = { state.refresh() }) { Text("Refresh") }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = ui.searchQuery,
                onValueChange = { state.onSearchQueryChange(it) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Search files and folders") },
                trailingIcon = {
                    if (ui.searchQuery.isNotEmpty()) {
                        TextButton(
                            onClick = { state.clearSearch() },
                            contentPadding = PaddingValues(horizontal = 4.dp),
                        ) { Text("Clear", fontSize = 12.sp) }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    focusManager.clearFocus()
                    state.submitSearch()
                }),
            )
            TextButton(onClick = {
                focusManager.clearFocus()
                state.submitSearch()
            }) { Text("Search") }
        }
    }
}

@Composable
private fun CloudTabs(ui: CloudLibraryUiState, state: CloudLibraryState) {
    val views = listOf(
        CloudLibraryView.ALL,
        CloudLibraryView.FAVORITES,
        CloudLibraryView.RECENT,
        CloudLibraryView.TRASH,
    )
    val labels = listOf("All Files", "Favorites", "Recent", "Trash")
    TabRow(selectedTabIndex = views.indexOf(ui.view).coerceAtLeast(0)) {
        views.forEachIndexed { index, view ->
            Tab(
                selected = ui.view == view && !ui.searchActive,
                onClick = { state.selectView(view) },
                text = { Text(labels[index], maxLines = 1, fontSize = 13.sp) },
            )
        }
    }
}

@Composable
private fun FolderActionsRow(
    onNewFolder: () -> Unit,
    onUpload: () -> Unit,
    onNewMarkdown: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(onClick = onNewFolder) { Text("New Folder") }
        FilledTonalButton(onClick = onNewMarkdown) { Text("New Markdown") }
        Button(onClick = onUpload) { Text("Upload") }
        Text(
            text = "Allowed: doc, docx, ppt, pptx, pdf, txt, md, markdown · max 500MB",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BreadcrumbRow(ui: CloudLibraryUiState, state: CloudLibraryState) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val atRoot = ui.currentFolderId == null
        Text(
            text = "Root",
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            softWrap = false,
            color = if (atRoot) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable(enabled = !atRoot) { state.enterFolder(null) },
        )
        ui.breadcrumb.forEachIndexed { index, crumb ->
            Text(
                text = "  >  ",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
            val isLast = index == ui.breadcrumb.lastIndex
            Text(
                text = crumb.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                softWrap = false,
                color = if (isLast) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(enabled = !isLast) {
                    crumb.id?.let { state.enterFolder(it) }
                },
            )
        }
    }
}

// ---------- content lists ----------

@Composable
private fun FolderContent(
    state: CloudLibraryState,
    ui: CloudLibraryUiState,
    actions: CloudFileRowActions,
    onDialog: (CloudDialogState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasItems = ui.folders.isNotEmpty() || ui.files.isNotEmpty()
    Column(modifier.fillMaxWidth()) {
        when {
            ui.loading && !hasItems -> CloudLoadingBox(Modifier.weight(1f).fillMaxWidth(), hint = "Loading...")
            ui.error != null && !hasItems -> CloudErrorBox(Modifier.weight(1f).fillMaxWidth(), ui.error!!) {
                state.refresh()
            }
            !hasItems -> CloudEmptyBox(
                Modifier.weight(1f).fillMaxWidth(),
                hint = "This folder is empty.\nUse New Folder, New Markdown or Upload to add content.",
            )
            else -> {
                if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                ui.error?.let { err -> ErrorBanner(err) { state.refresh() } }
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(ui.folders, key = { "folder_${it.id}" }) { folder ->
                        CloudFolderRow(
                            folder = folder,
                            onClick = { state.enterFolder(folder.id) },
                            onRename = { onDialog(CloudDialogState.RenameFolder(folder)) },
                            onMove = { onDialog(CloudDialogState.Move(CloudMoveTarget.Folder(folder))) },
                            onDelete = { onDialog(CloudDialogState.DeleteFolder(folder)) },
                        )
                    }
                    items(ui.files, key = { "file_${it.id}" }) { file ->
                        CloudFileRow(file = file, showPath = false, actions = actions)
                    }
                }
            }
        }
    }
}

@Composable
private fun FileListContent(
    state: CloudLibraryState,
    ui: CloudLibraryUiState,
    files: List<LibraryFile>,
    emptyHint: String,
    actions: CloudFileRowActions,
    showPath: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        when {
            ui.loading && files.isEmpty() -> CloudLoadingBox(Modifier.weight(1f).fillMaxWidth(), hint = "Loading...")
            ui.error != null && files.isEmpty() -> CloudErrorBox(Modifier.weight(1f).fillMaxWidth(), ui.error!!) {
                state.refresh()
            }
            files.isEmpty() -> CloudEmptyBox(Modifier.weight(1f).fillMaxWidth(), hint = emptyHint)
            else -> {
                if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                ui.error?.let { err -> ErrorBanner(err) { state.refresh() } }
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(files, key = { it.id }) { file ->
                        CloudFileRow(file = file, showPath = showPath, actions = actions)
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchContent(
    state: CloudLibraryState,
    ui: CloudLibraryUiState,
    actions: CloudFileRowActions,
    modifier: Modifier = Modifier,
) {
    val empty = ui.searchFiles.isEmpty() && ui.searchFolders.isEmpty()
    Column(modifier.fillMaxWidth()) {
        when {
            ui.searchLoading && empty -> CloudLoadingBox(
                Modifier.weight(1f).fillMaxWidth(),
                hint = "Searching...",
            )
            ui.searchError != null && empty -> CloudErrorBox(
                Modifier.weight(1f).fillMaxWidth(),
                ui.searchError!!,
            ) { state.submitSearch() }
            empty && !ui.searchLoading -> CloudEmptyBox(
                Modifier.weight(1f).fillMaxWidth(),
                hint = "No matching files or folders.",
            )
            else -> {
                if (ui.searchLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                ui.searchError?.let { err -> ErrorBanner(err) { state.submitSearch() } }
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if (ui.searchFolders.isNotEmpty()) {
                        item(key = "search_folders_header") {
                            SectionHeader("Folders (${ui.searchFolders.size})")
                        }
                        items(ui.searchFolders, key = { "sf_${it.id}" }) { folder ->
                            SearchFolderRow(folder) { state.enterFolder(folder.id) }
                        }
                    }
                    if (ui.searchFiles.isNotEmpty()) {
                        item(key = "search_files_header") {
                            SectionHeader("Files (${ui.searchFiles.size})")
                        }
                        items(ui.searchFiles, key = { "sfile_${it.id}" }) { file ->
                            CloudFileRow(file = file, showPath = true, actions = actions)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrashContent(
    state: CloudLibraryState,
    ui: CloudLibraryUiState,
    onPurge: (LibraryTrashItem) -> Unit,
    onEmpty: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Trash · kept for 30 days",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (ui.trashBusy || (ui.loading && ui.trash.isNotEmpty())) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            TextButton(
                onClick = onEmpty,
                enabled = ui.trash.isNotEmpty() && !ui.trashBusy && !ui.loading,
            ) {
                Text("Empty Trash", color = MaterialTheme.colorScheme.error)
            }
        }
        when {
            ui.loading && ui.trash.isEmpty() -> CloudLoadingBox(
                Modifier.weight(1f).fillMaxWidth(),
                hint = "Loading...",
            )
            ui.error != null && ui.trash.isEmpty() -> CloudErrorBox(
                Modifier.weight(1f).fillMaxWidth(),
                ui.error!!,
            ) { state.refresh() }
            ui.trash.isEmpty() -> CloudEmptyBox(
                Modifier.weight(1f).fillMaxWidth(),
                hint = "Trash is empty.",
            )
            else -> {
                if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                ui.error?.let { err -> ErrorBanner(err) { state.refresh() } }
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(ui.trash, key = { it.id }) { item ->
                        TrashRow(
                            item = item,
                            busy = ui.trashBusy || ui.loading,
                            onRestore = { state.restoreTrashItem(item) },
                            onPurge = { onPurge(item) },
                        )
                    }
                }
            }
        }
    }
}

// ---------- rows ----------

@Composable
private fun CloudFolderRow(
    folder: LibraryFolder,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Folder",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .background(
                        MaterialTheme.colorScheme.primaryContainer,
                        RoundedCornerShape(4.dp),
                    )
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = folder.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val fc = folder.fileCount
                val dc = folder.folderCount
                if (fc != null || dc != null) {
                    Text(
                        text = "${fc ?: 0} file(s) · ${dc ?: 0} subfolder(s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactButton("Open") { onClick() }
            CompactButton("Rename") { onRename() }
            CompactButton("Move") { onMove() }
            CompactButton("Delete", color = MaterialTheme.colorScheme.error) { onDelete() }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
    }
}

@Composable
private fun SearchFolderRow(folder: LibraryFolder, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Folder",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .background(
                        MaterialTheme.colorScheme.primaryContainer,
                        RoundedCornerShape(4.dp),
                    )
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = folder.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Location: ${folder.path ?: "/"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
    }
}

@Composable
private fun CloudFileRow(file: LibraryFile, showPath: Boolean, actions: CloudFileRowActions) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { actions.onOpen(file) }
                .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!file.canPreview) {
                        Spacer(Modifier.width(6.dp))
                        DownloadOnlyBadge()
                    } else if (file.isWordDocx) {
                        Spacer(Modifier.width(6.dp))
                        WordBadge()
                    } else if (file.isPptx) {
                        Spacer(Modifier.width(6.dp))
                        PptxBadge()
                    }
                    if (file.favorite) {
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "★",
                            color = Color(0xFFF9A825),
                            fontSize = 13.sp,
                        )
                    }
                }
                Text(
                    text = buildString {
                        append(formatBytes(file.size))
                        textStatusLabel(file)?.let { append(" · ").append(it) }
                        file.effectivePreviewKind.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (showPath && !file.folderPath.isNullOrBlank()) {
                    Text(
                        text = "Location: ${file.folderPath}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val excerpt = file.excerpt
                if (showPath && !excerpt.isNullOrBlank()) {
                    Text(
                        text = excerpt,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val isPdf = PdfNotebookImport.isPdfFile(file.name, file.ext, file.effectivePreviewKind)
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (file.canPreview) {
                CompactButton("Preview") { actions.onPreview(file) }
            }
            if (isPdf) {
                val importingThis = actions.pdfImporting && actions.pdfImportFileId == file.id
                CompactButton(
                    label = if (importingThis) "Importing…" else "Open as canvas note",
                    enabled = !actions.pdfImporting,
                ) { actions.onOpenAsCanvasNote(file) }
            }
            CompactButton(if (file.canPreview) "Download" else "Download only") { actions.onDownload(file) }
            CompactButton(if (file.favorite) "Unfavorite" else "Favorite") { actions.onFavorite(file) }
            CompactButton("Rename") { actions.onRename(file) }
            CompactButton("Move") { actions.onMove(file) }
            CompactButton("Replace") { actions.onReplace(file) }
            CompactButton("Delete", color = MaterialTheme.colorScheme.error) { actions.onDelete(file) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
    }
}

@Composable
private fun CompactButton(
    label: String,
    color: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        modifier = Modifier.height(30.dp).widthIn(min = 30.dp),
    ) {
        Text(
            label,
            fontSize = 11.sp,
            color = if (enabled) color else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            maxLines = 1,
        )
    }
}

@Composable
private fun TrashRow(
    item: LibraryTrashItem,
    busy: Boolean,
    onRestore: () -> Unit,
    onPurge: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (item.isFolder) "Folder" else "File",
                style = MaterialTheme.typography.labelSmall,
                color = if (item.isFolder) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val detail = if (item.isFolder) {
                    "Folder · ${item.fileCount} file(s), ${item.folderCount} subfolder(s) · ${formatBytes(item.size)}"
                } else {
                    "File · ${formatBytes(item.size)}"
                }
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val remain = item.remainDays?.let { "Remaining $it day(s)" } ?: "Expired"
                val deleted = item.deletedAt?.take(16)?.replace('T', ' ')?.let { "Deleted $it · " } ?: ""
                Text(
                    text = deleted + remain,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                TextButton(
                    onClick = onRestore,
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) { Text("Restore", fontSize = 12.sp) }
                TextButton(
                    onClick = onPurge,
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) { Text("Delete forever", fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
    }
}

// ---------- download / upload panels ----------

@Composable
private fun DownloadBar(ui: CloudLibraryUiState) {
    val d = ui.download ?: return
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Downloading: ${d.name}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val p = d.progress
                Text(
                    text = if (p != null) "${(p * 100).toInt()}%" else formatBytes(d.bytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val p = d.progress
            if (p != null) {
                LinearProgressIndicator(
                    progress = { p },
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 2.dp))
            }
        }
    }
}

@Composable
private fun UploadPanel(ui: CloudLibraryUiState, state: CloudLibraryState) {
    if (ui.uploads.isEmpty()) return
    val hasFinished = ui.uploads.any {
        it.status != CloudUploadStatus.PENDING && it.status != CloudUploadStatus.UPLOADING
    }
    Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Upload queue (${ui.uploads.size})",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                if (hasFinished) {
                    TextButton(onClick = { state.clearFinishedUploads() }) {
                        Text("Clear finished", fontSize = 12.sp)
                    }
                }
            }
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 170.dp),
            ) {
                items(ui.uploads, key = { it.id }) { task ->
                    UploadTaskRow(
                        task = task,
                        onCancel = { state.cancelUpload(task.id) },
                        onRetry = { state.retryUpload(task.id) },
                        onRemove = { state.removeUpload(task.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun UploadTaskRow(
    task: CloudUploadTask,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = task.name + if (task.mode == CloudUploadMode.REPLACE) " (replace)" else "",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = uploadStatusText(task),
                style = MaterialTheme.typography.labelSmall,
                color = uploadStatusColor(task),
                maxLines = 1,
            )
            when (task.status) {
                CloudUploadStatus.PENDING, CloudUploadStatus.UPLOADING -> {
                    TextButton(
                        onClick = onCancel,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp),
                    ) { Text("Cancel", fontSize = 11.sp) }
                }
                CloudUploadStatus.FAILED, CloudUploadStatus.CANCELLED -> {
                    TextButton(
                        onClick = onRetry,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp),
                    ) { Text("Retry", fontSize = 11.sp) }
                    TextButton(
                        onClick = onRemove,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp),
                    ) { Text("Remove", fontSize = 11.sp) }
                }
                CloudUploadStatus.DONE, CloudUploadStatus.INSTANT -> {
                    TextButton(
                        onClick = onRemove,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp),
                    ) { Text("Remove", fontSize = 11.sp) }
                }
            }
        }
        if (task.status != CloudUploadStatus.DONE && task.status != CloudUploadStatus.INSTANT) {
            LinearProgressIndicator(
                progress = { task.progress },
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            )
        }
        task.error?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun uploadStatusText(task: CloudUploadTask): String = when (task.status) {
    CloudUploadStatus.PENDING -> "Queued"
    CloudUploadStatus.UPLOADING ->
        "Uploading ${(task.progress * 100).toInt()}% · ${formatBytes(task.sentBytes)} / ${formatBytes(task.totalSize)}"
    CloudUploadStatus.DONE -> "Done"
    CloudUploadStatus.INSTANT -> "Instant upload"
    CloudUploadStatus.FAILED -> "Failed"
    CloudUploadStatus.CANCELLED -> "Cancelled"
}

@Composable
private fun uploadStatusColor(task: CloudUploadTask): Color = when (task.status) {
    CloudUploadStatus.FAILED -> MaterialTheme.colorScheme.error
    CloudUploadStatus.DONE, CloudUploadStatus.INSTANT -> Color(0xFF2E7D32)
    CloudUploadStatus.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.primary
}

// ---------- small widgets ----------

@Composable
private fun ErrorBanner(message: String, onRetry: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = onRetry,
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) { Text("Retry") }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

@Composable
private fun DownloadOnlyBadge() {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(4.dp),
    ) {
        Text(
            text = "Download only",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun WordBadge() {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(4.dp),
    ) {
        Text(
            text = "Word",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun PptxBadge() {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(4.dp),
    ) {
        Text(
            text = "PPTX",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun CloudEmptyBox(modifier: Modifier = Modifier, hint: String) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(20.dp),
        )
    }
}

// ---------- helpers ----------

private fun textStatusLabel(file: LibraryFile): String? = when (file.textStatus) {
    "pending" -> "indexing"
    "empty" -> "no text"
    "failed" -> "index failed"
    else -> null
}

private fun fileStem(name: String, ext: String): String {
    val clean = ext.trimStart('.')
    if (clean.isNotEmpty() && name.lowercase().endsWith(".${clean.lowercase()}")) {
        return name.dropLast(clean.length + 1)
    }
    val dot = name.lastIndexOf('.')
    return if (dot > 0) name.substring(0, dot) else name
}

/** Extension shown with a leading dot (handles server ext with or without dot). */
private fun dotExt(ext: String?): String? {
    val clean = ext?.trim()?.trimStart('.')?.lowercase().orEmpty()
    return if (clean.isEmpty()) null else ".$clean"
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.lastIndex) {
        v /= 1024
        i++
    }
    return String.format(Locale.US, "%.1f %s", v, units[i])
}

package ui

import AppController
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryFolder
import com.opennote.canvas.core.LibrarySearchResult
import com.opennote.canvas.core.LibraryTrashItem
import com.opennote.canvas.core.canPreview
import com.opennote.canvas.core.effectivePreviewKind
import com.opennote.canvas.core.isFolder
import com.opennote.canvas.core.isPptx
import com.opennote.canvas.core.isWordDocx
import com.opennote.canvas.core.libraryExtOf
import data.CLOUD_ALLOWED_EXTS
import data.CloudDownloadState
import data.CloudLibraryController
import data.CloudNavView
import data.CloudUploadState
import data.CloudUploadTask
import data.PdfImportUiState
import data.cloudFileExt
import data.formatCloudSize
import data.isPdfLibraryFile
import data.normalizeMarkdownFileName
import kotlinx.coroutines.delay
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun CloudLibraryView(
    controller: CloudLibraryController,
    appController: AppController,
    modifier: Modifier = Modifier,
    onSearchAll: () -> Unit = {},
    onOpenPage: (String, String) -> Unit = { _, _ -> },
) {
    val uploadTasks by controller.uploads.tasks.collectAsState()
    var prompt by remember { mutableStateOf<CloudPromptSpec?>(null) }
    var confirm by remember { mutableStateOf<CloudConfirmSpec?>(null) }
    var moveDialog by remember { mutableStateOf<CloudMoveDialogState?>(null) }
    var previewFile by remember { mutableStateOf<LibraryFile?>(null) }

    val sessionKey = "${appController.config.serverUrl}|${appController.config.token}"
    LaunchedEffect(controller.view, controller.folderId, controller.searchQuery, controller.reloadKey, sessionKey) {
        controller.loadCurrent()
    }

    // Debounced search (450 ms) + immediate trigger on Enter / button.
    LaunchedEffect(controller.searchInput) {
        val q = controller.searchInput.trim()
        if (q.isEmpty()) {
            if (controller.searchQuery.isNotEmpty()) controller.searchQuery = ""
        } else if (q != controller.searchQuery) {
            delay(450)
            controller.searchQuery = q
        }
    }

    // ------------------------------------------------------------ file actions

    fun startDownload(file: LibraryFile) {
        val dest = CloudFilePick.saveAs("Save ${file.name}", File(cloudDownloadDir(), file.name)) ?: return
        controller.startDownload(file, dest)
    }

    fun withCurrentFolderPath(file: LibraryFile): LibraryFile {
        if (!file.folderPath.isNullOrBlank() || controller.breadcrumb.isEmpty()) return file
        val path = controller.breadcrumb.joinToString("/") { it.name }.trim('/')
        return if (path.isBlank()) file else file.copy(folderPath = "/$path")
    }

    fun openFileByClick(file: LibraryFile) {
        val target = withCurrentFolderPath(file)
        if (target.canPreview) previewFile = target else startDownload(target)
    }

    fun openAsCanvasNote(file: LibraryFile) {
        if (!isPdfLibraryFile(file)) return
        if (controller.pdfImport != null) return
        controller.openPdfAsCanvasNote(file, onOpenPage)
    }

    fun chooseAndUpload() {
        val picked = CloudFilePick.openMany("Choose files to upload", CLOUD_ALLOWED_EXTS, appController.paths.home)
        controller.enqueueUploads(picked)
    }

    fun chooseAndReplace(file: LibraryFile) {
        val ext = cloudExtWithDot(file).removePrefix(".")
        val exts = if (ext.isNotBlank()) listOf(ext) else null
        val picked = CloudFilePick.openSingle("Choose replacement file (only .$ext)", exts, appController.paths.home) ?: return
        controller.enqueueReplace(file, picked)
    }

    // ---------------------------------------------------------- folder actions

    fun promptCreateFolder() {
        prompt = CloudPromptSpec(
            title = "New folder",
            label = "Folder name",
            confirmLabel = "Create",
            validate = { validateCloudPlainName(it) },
            onConfirm = { name -> controller.createFolder(name) },
        )
    }

    fun promptCreateMarkdown() {
        prompt = CloudPromptSpec(
            title = "New Markdown",
            label = "File name",
            confirmLabel = "Create",
            hint = "Created in the current folder. \".md\" is appended when no extension is given; only .md / .markdown are supported.",
            normalize = { normalizeMarkdownFileName(it).normalizedName ?: it.trim() },
            validate = { normalizeMarkdownFileName(it).error },
            onConfirm = { name ->
                controller.createMarkdownAndOpen(name) { created ->
                    previewFile = withCurrentFolderPath(created)
                }
            },
        )
    }

    fun promptRenameFolder(folder: LibraryFolder) {
        prompt = CloudPromptSpec(
            title = "Rename folder",
            label = "Folder name",
            initial = folder.name,
            confirmLabel = "Save",
            validate = { validateCloudPlainName(it) },
            onConfirm = { name -> controller.renameFolder(folder, name) },
        )
    }

    fun promptMoveFolder(folder: LibraryFolder) {
        controller.loadFolders { result ->
            val all = result.getOrNull() ?: return@loadFolders
            val options = buildCloudMoveOptions(all, excludeRootId = folder.id)
            moveDialog = CloudMoveDialogState(
                title = "Move folder \"${folder.name}\"",
                currentFolderId = folder.parentId,
                options = options,
                onConfirm = { dest ->
                    if (dest != folder.parentId) controller.moveFolder(folder, dest)
                },
            )
        }
    }

    fun promptDeleteFolder(folder: LibraryFolder) {
        confirm = CloudConfirmSpec(
            title = "Delete folder",
            text = "Move folder \"${folder.name}\" to Trash?\nThe folder and all its subfolders and files will be moved to Trash and can be restored later.",
            confirmLabel = "Move to Trash",
            danger = true,
            onConfirm = { controller.deleteFolder(folder) },
        )
    }

    // ------------------------------------------------------------ file dialogs

    fun promptRenameFile(file: LibraryFile) {
        val ext = cloudExtWithDot(file)
        prompt = CloudPromptSpec(
            title = "Rename file",
            label = "File name",
            initial = file.name,
            confirmLabel = "Save",
            hint = "Keep the original extension $ext; it is appended automatically if you omit it.",
            normalize = { normalizeCloudFileRename(it, file.name, ext) },
            validate = { validateCloudFileRename(it, ext) },
            onConfirm = { name -> controller.renameFile(file, name) },
        )
    }

    fun promptMoveFile(file: LibraryFile) {
        controller.loadFolders { result ->
            val all = result.getOrNull() ?: return@loadFolders
            val options = buildCloudMoveOptions(all)
            moveDialog = CloudMoveDialogState(
                title = "Move file \"${file.name}\"",
                currentFolderId = file.folderId,
                options = options,
                onConfirm = { dest ->
                    if (dest != file.folderId) controller.moveFile(file, dest)
                },
            )
        }
    }

    fun promptDeleteFile(file: LibraryFile) {
        confirm = CloudConfirmSpec(
            title = "Delete file",
            text = "Move file \"${file.name}\" to Trash?\nThe file can be restored from Trash later.",
            confirmLabel = "Move to Trash",
            danger = true,
            onConfirm = { controller.deleteFile(file) },
        )
    }

    fun promptReplaceFile(file: LibraryFile) {
        val ext = cloudExtWithDot(file)
        confirm = CloudConfirmSpec(
            title = "Replace upload",
            text = "The new file will permanently overwrite the content of \"${file.name}\". The old content cannot be recovered.\n\nOnly files with the same extension ($ext) are accepted. After replacing, the version becomes ${file.rev + 1} and the search index is rebuilt.",
            confirmLabel = "Choose file & replace",
            danger = true,
            onConfirm = { chooseAndReplace(file) },
        )
    }

    // ----------------------------------------------------------- trash actions

    fun promptRestore(item: LibraryTrashItem) {
        controller.restoreTrash(item)
    }

    fun promptPurge(item: LibraryTrashItem) {
        val text = if (item.isFolder) {
            "Permanently delete folder \"${item.name}\"? This cannot be undone.\n\nFiles inside the folder will be kept as unfiled files and moved to the root directory; the folder structure and the rest of its contents will be removed."
        } else {
            "Permanently delete file \"${item.name}\"? This cannot be undone. The content and index will be removed."
        }
        confirm = CloudConfirmSpec(
            title = "Delete forever",
            text = text,
            confirmLabel = "Delete forever",
            danger = true,
            onConfirm = { controller.purgeTrash(item) },
        )
    }

    fun promptEmptyTrash() {
        confirm = CloudConfirmSpec(
            title = "Empty trash",
            text = "Empty the Trash? This cannot be undone.\n\nFiles inside trashed folders are kept as unfiled files and moved to the root directory; all other files, contents and index entries will be permanently deleted.",
            confirmLabel = "Empty trash",
            danger = true,
            onConfirm = { controller.emptyTrash() },
        )
    }

    LaunchedEffect(controller.pendingOpenFile) {
        val pending = controller.consumePendingOpenFile() ?: return@LaunchedEffect
        if (pending.canPreview) previewFile = pending else startDownload(pending)
    }

    val files = controller.files
    val folders = controller.folders
    val trashItems = controller.trashItems
    val pdfImport = controller.pdfImport
    val importingPdf = pdfImport != null

    Row(modifier.fillMaxSize().background(PanelBg)) {
        CloudSidebar(
            appController = appController,
            view = controller.view,
            onSelect = { controller.selectView(it) },
        )

        Column(Modifier.weight(1f).fillMaxHeight()) {
            CloudTopBar(
                searchInput = controller.searchInput,
                onSearchInput = { controller.searchInput = it },
                onSearchSubmit = {
                    if (controller.searchInput.isBlank()) controller.exitSearch() else controller.submitSearch()
                },
                onSearchClear = { controller.exitSearch() },
                view = controller.view,
                onNewFolder = { promptCreateFolder() },
                onNewMarkdown = { promptCreateMarkdown() },
                onUpload = { chooseAndUpload() },
                onRefresh = { controller.reload() },
                loading = controller.loading,
                onSearchAll = onSearchAll,
                showNewMarkdown = controller.searchQuery.isBlank(),
            )

            CloudBreadcrumbBar(
                view = controller.view,
                searchQuery = controller.searchQuery,
                breadcrumb = controller.breadcrumb,
                onGoRoot = { controller.openFolder(null) },
                onGoCrumb = { crumb -> controller.openFolder(crumb.id) },
                onBackToList = { controller.exitSearch() },
                trashCount = trashItems.size,
                onEmptyTrash = { promptEmptyTrash() },
                trashVisible = controller.view == CloudNavView.TRASH && controller.searchQuery.isBlank(),
            )

            controller.error?.let { msg ->
                CloudBanner(
                    text = msg,
                    bg = SoftRedBg,
                    fg = RedText,
                    actionLabel = "Retry",
                    onAction = { controller.reload() },
                    onDismiss = { controller.dismissError() },
                )
            }
            controller.notice?.let { msg ->
                CloudBanner(
                    text = msg,
                    bg = SoftGreenBg,
                    fg = GreenText,
                    onDismiss = { controller.dismissNotice() },
                )
            }
            controller.activeDownload?.let { dl ->
                ActiveDownloadCard(dl)
            }
            pdfImport?.let { st ->
                PdfImportBanner(st)
            }

            Card(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, PanelBorder),
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(Modifier.fillMaxSize()) {
                    if (controller.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = InkBlue)
                    val searching = controller.searchQuery.isNotBlank()
                    Box(Modifier.fillMaxSize()) {
                        when {
                            searching -> {
                                val res = controller.searchResult
                                when {
                                    controller.loading && res == null -> CenterLoading("Searching…")
                                    res == null -> {}
                                    res.files.isEmpty() && res.folders.isEmpty() -> EmptyState(
                                        title = "No matches found",
                                        subtitle = "No files or folders match \"${controller.searchQuery}\". Try a shorter keyword.",
                                    )
                                    else -> SearchResultsList(
                                        result = res,
                                        onOpenFolder = { f -> controller.openFolder(f.id) },
                                        onRenameFolder = { promptRenameFolder(it) },
                                        onMoveFolder = { promptMoveFolder(it) },
                                        onDeleteFolder = { promptDeleteFolder(it) },
                                        onOpenFile = { openFileByClick(it) },
                                        onPreviewFile = { previewFile = withCurrentFolderPath(it) },
                                        onDownloadFile = { startDownload(it) },
                                        onToggleFavorite = { controller.toggleFavorite(it) },
                                        onRenameFile = { promptRenameFile(it) },
                                        onMoveFile = { promptMoveFile(it) },
                                        onReplaceFile = { promptReplaceFile(it) },
                                        onDeleteFile = { promptDeleteFile(it) },
                                        onOpenAsNote = { openAsCanvasNote(it) },
                                        importingPdf = importingPdf,
                                    )
                                }
                            }
                            controller.view == CloudNavView.TRASH -> {
                                when {
                                    controller.loading && trashItems.isEmpty() -> CenterLoading("Loading Trash…")
                                    trashItems.isEmpty() -> EmptyState(
                                        title = "Trash is empty",
                                        subtitle = "Deleted files and folders appear here first and can be restored at any time.",
                                    )
                                    else -> LazyColumn(Modifier.fillMaxSize()) {
                                        items(trashItems, key = { it.id }) { item ->
                                            TrashRow(
                                                item = item,
                                                onRestore = { promptRestore(item) },
                                                onPurge = { promptPurge(item) },
                                            )
                                            HorizontalDivider(color = PanelBorder)
                                        }
                                    }
                                }
                            }
                            else -> {
                                when {
                                    controller.loading && files.isEmpty() && folders.isEmpty() -> CenterLoading("Loading…")
                                    files.isEmpty() && folders.isEmpty() -> EmptyState(
                                        title = when (controller.view) {
                                            CloudNavView.FAVORITES -> "No favorite files yet"
                                            CloudNavView.RECENT -> "No recently opened files"
                                            else -> "This folder is empty"
                                        },
                                        subtitle = when (controller.view) {
                                            CloudNavView.FAVORITES -> "Click \"Favorite\" on a file row to keep it here."
                                            CloudNavView.RECENT -> "Previewing or downloading a file records it here."
                                            else -> "Use \"Upload files\" or \"New folder\" to organize your documents."
                                        },
                                    )
                                    else -> LazyColumn(Modifier.fillMaxSize()) {
                                        if (folders.isNotEmpty()) {
                                            item { SectionHeader("Folders (${folders.size})") }
                                            items(folders, key = { "folder-${it.id}" }) { folder ->
                                                FolderRow(
                                                    folder = folder,
                                                    pathLabel = null,
                                                    onOpen = { controller.openFolder(folder.id) },
                                                    onRename = { promptRenameFolder(folder) },
                                                    onMove = { promptMoveFolder(folder) },
                                                    onDelete = { promptDeleteFolder(folder) },
                                                )
                                                HorizontalDivider(color = PanelBorder)
                                            }
                                        }
                                        if (files.isNotEmpty()) {
                                            item { SectionHeader("Files (${files.size})") }
                                            items(files, key = { "file-${it.id}" }) { file ->
                                                FileRow(
                                                    file = file,
                                                    subtitleOverride = null,
                                                    showFolderPath = false,
                                                    onOpen = { openFileByClick(file) },
                                                    onPreview = { previewFile = withCurrentFolderPath(file) },
                                                    onDownload = { startDownload(file) },
                                                    onToggleFavorite = { controller.toggleFavorite(file) },
                                                    onRename = { promptRenameFile(file) },
                                                    onMove = { promptMoveFile(file) },
                                                    onReplace = { promptReplaceFile(file) },
                                                    onDelete = { promptDeleteFile(file) },
                                                    onOpenAsNote = if (isPdfLibraryFile(file)) ({ openAsCanvasNote(file) }) else null,
                                                    importingAsNote = importingPdf,
                                                )
                                                HorizontalDivider(color = PanelBorder)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (uploadTasks.isNotEmpty()) {
                UploadQueuePanel(
                    tasks = uploadTasks,
                    onCancel = { controller.uploads.cancel(it) },
                    onRetry = { controller.uploads.retry(it) },
                    onRemove = { controller.uploads.remove(it) },
                    onClearFinished = { controller.uploads.clearFinished() },
                )
            }
        }
    }

    prompt?.let { spec -> CloudTextPromptDialog(spec = spec, onDismiss = { prompt = null }) }
    confirm?.let { spec -> CloudConfirmDialog(spec = spec, onDismiss = { confirm = null }) }
    moveDialog?.let { state -> CloudMoveDialog(state = state, onDismiss = { moveDialog = null }) }
    previewFile?.let { file ->
        CloudPreviewDialog(
            controller = controller,
            file = file,
            onDismiss = { previewFile = null },
            onOpenAsNotebook = if (isPdfLibraryFile(file)) ({
                previewFile = null
                openAsCanvasNote(file)
            }) else null,
        )
    }
}

// ------------------------------------------------------------------ sidebar

@Composable
private fun CloudSidebar(
    appController: AppController,
    view: CloudNavView,
    onSelect: (CloudNavView) -> Unit,
) {
    Row(Modifier.width(210.dp).fillMaxHeight()) {
        Column(Modifier.weight(1f).fillMaxHeight().background(Color.White).padding(vertical = 18.dp)) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("Cloud Library", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = InkSlate)
                Spacer(Modifier.height(2.dp))
                Text("Library v1", style = MaterialTheme.typography.bodySmall, color = MutedText)
            }
            Spacer(Modifier.height(18.dp))
            CloudNavView.values().forEach { item ->
                val selected = view == item
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) SoftBlueBg else Color.Transparent)
                        .clickable { onSelect(item) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .height(16.dp)
                            .background(if (selected) InkBlue else Color.Transparent, RoundedCornerShape(2.dp)),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        item.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) InkBlue else InkSlate,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            HorizontalDivider(color = PanelBorder)
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(
                    appController.config.deviceName.ifBlank { "This device" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = InkSlate,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    appController.config.serverUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(PanelBorder))
    }
}

// ------------------------------------------------------------------ top bar

@Composable
private fun CloudTopBar(
    searchInput: String,
    onSearchInput: (String) -> Unit,
    onSearchSubmit: () -> Unit,
    onSearchClear: () -> Unit,
    view: CloudNavView,
    onNewFolder: () -> Unit,
    onNewMarkdown: () -> Unit,
    onUpload: () -> Unit,
    onRefresh: () -> Unit,
    loading: Boolean,
    onSearchAll: () -> Unit,
    showNewMarkdown: Boolean = true,
) {
    Column(Modifier.fillMaxWidth().background(Color.White)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = searchInput,
                onValueChange = onSearchInput,
                placeholder = { Text("Search file names, contents or folders…", style = MaterialTheme.typography.bodyMedium) },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                textStyle = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .widthIn(min = 220.dp, max = 420.dp)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && (ev.key == Key.Enter || ev.key == Key.NumPadEnter)) {
                            onSearchSubmit()
                            true
                        } else {
                            false
                        }
                    },
            )
            OutlinedButton(onClick = onSearchSubmit, enabled = searchInput.isNotBlank()) { Text("Search") }
            if (searchInput.isNotBlank()) {
                TextButton(onClick = onSearchClear) { Text("Clear") }
            }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = onSearchAll) { Text("Search all") }
            if (view == CloudNavView.ALL) {
                Button(onClick = onNewFolder) { Text("New folder") }
                if (showNewMarkdown) {
                    Button(onClick = onNewMarkdown) { Text("New Markdown") }
                }
                Button(onClick = onUpload) { Text("Upload files") }
            }
            OutlinedButton(onClick = onRefresh, enabled = !loading) { Text("Refresh") }
        }
        HorizontalDivider(color = PanelBorder)
    }
}

@Composable
private fun CloudBreadcrumbBar(
    view: CloudNavView,
    searchQuery: String,
    breadcrumb: List<com.opennote.canvas.core.LibraryBreadcrumb>,
    onGoRoot: () -> Unit,
    onGoCrumb: (com.opennote.canvas.core.LibraryBreadcrumb) -> Unit,
    onBackToList: () -> Unit,
    trashCount: Int,
    onEmptyTrash: () -> Unit,
    trashVisible: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (searchQuery.isNotBlank()) {
            Text("Search results: ", style = MaterialTheme.typography.bodyMedium, color = MutedText)
            Text("\"$searchQuery\"", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = InkSlate)
            Spacer(Modifier.weight(1f))
            CloudAction("Back to list", onClick = onBackToList)
        } else {
            when (view) {
                CloudNavView.ALL -> {
                    CloudAction("Root", color = if (breadcrumb.isEmpty()) MutedText else InkBlue, onClick = onGoRoot)
                    breadcrumb.forEachIndexed { idx, crumb ->
                        Text(" / ", color = MutedText, style = MaterialTheme.typography.bodyMedium)
                        if (idx == breadcrumb.lastIndex) {
                            Text(
                                crumb.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = InkSlate,
                            )
                        } else {
                            CloudAction(crumb.name, onClick = { onGoCrumb(crumb) })
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (breadcrumb.isEmpty()) "Location: root" else "Current folder: ${breadcrumb.last().name}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                    )
                }
                CloudNavView.FAVORITES -> Text("Favorite files", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = InkSlate)
                CloudNavView.RECENT -> Text("Recently opened files", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = InkSlate)
                CloudNavView.TRASH -> {
                    Text("Trash ($trashCount)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = InkSlate)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Permanently deleting a folder keeps its inner files as unfiled files at the root",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                    )
                    Spacer(Modifier.weight(1f))
                    if (trashVisible && trashCount > 0) {
                        OutlinedButton(onClick = onEmptyTrash) { Text("Empty trash", color = DangerRed) }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------- rows

@Composable
private fun SectionHeader(text: String) {
    Box(Modifier.fillMaxWidth().background(PanelBg).padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = MutedText, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun FolderBadge(height: Dp = 40.dp) {
    Box(
        modifier = Modifier
            .height(height)
            .width((height.value * 0.92f).dp)
            .background(Color(0xFFFEF3C7), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text("DIR", color = Color(0xFFB45309), fontWeight = FontWeight.Bold, fontSize = (height.value * 0.24f).sp)
    }
}

fun previewKindLabel(file: LibraryFile): String = when (file.effectivePreviewKind.lowercase()) {
    "word" -> "Word preview (.docx)"
    "pptx" -> "PPTX preview (.pptx)"
    "pdf" -> "PDF reader (annotations)"
    "text" -> "Text preview"
    "markdown" -> "Markdown editor"
    else -> "Download only"
}

@Composable
fun FileBadge(file: LibraryFile, height: Dp = 40.dp) {
    val ext = file.ext.trimStart('.').ifBlank { libraryExtOf(file.name) }.uppercase().ifBlank { "FILE" }
    val (bg, fg) = when (file.effectivePreviewKind.lowercase()) {
        "pdf" -> Color(0xFFFEE2E2) to Color(0xFFB91C1C)
        "text" -> Color(0xFFDBEAFE) to Color(0xFF1D4ED8)
        "markdown" -> Color(0xFFE0E7FF) to Color(0xFF4338CA)
        "word" -> Color(0xFFE0F2FE) to Color(0xFF0369A1)
        "pptx" -> Color(0xFFFFEDD5) to Color(0xFFC2410C)
        else -> if (ext.startsWith("PPT")) Color(0xFFFFEDD5) to Color(0xFFC2410C) else Color(0xFFE2E8F0) to Color(0xFF334155)
    }
    Box(
        modifier = Modifier
            .height(height)
            .width((height.value * 0.86f).dp)
            .background(bg, RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(ext.take(4), color = fg, fontWeight = FontWeight.Bold, fontSize = (height.value * 0.26f).sp)
    }
}

@Composable
private fun CloudChip(text: String, bg: Color, fg: Color) {
    Box(
        Modifier.background(bg, RoundedCornerShape(10.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun TextStatusChip(status: String) {
    when (status) {
        "pending" -> CloudChip("Indexing", SoftAmberBg, AmberText)
        "ready" -> CloudChip("Indexed", SoftGreenBg, GreenText)
        "empty" -> CloudChip("No text", Color(0xFFF1F5F9), MutedText)
        "failed" -> CloudChip("Index failed", SoftRedBg, RedText)
    }
}

@Composable
fun CloudAction(
    label: String,
    color: Color = InkBlue,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = if (enabled) color else Color(0xFFCBD5E1),
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

@Composable
private fun FolderRow(
    folder: LibraryFolder,
    pathLabel: String?,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable { onOpen() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FolderBadge()
        Column(Modifier.weight(1f)) {
            Text(
                text = folder.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = InkSlate,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detail = if (pathLabel != null) {
                "Path: $pathLabel · ${folder.folderCount ?: 0} subfolder(s) · ${folder.fileCount ?: 0} file(s)"
            } else {
                "${folder.folderCount ?: 0} subfolder(s) · ${folder.fileCount ?: 0} file(s)"
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MutedText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            CloudAction("Open", onClick = onOpen)
            CloudAction("Rename", onClick = onRename)
            CloudAction("Move", onClick = onMove)
            CloudAction("Delete", color = DangerRed, onClick = onDelete)
        }
    }
}

@Composable
private fun FileRow(
    file: LibraryFile,
    subtitleOverride: String?,
    showFolderPath: Boolean,
    onOpen: () -> Unit,
    onPreview: () -> Unit,
    onDownload: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onReplace: () -> Unit,
    onDelete: () -> Unit,
    onOpenAsNote: (() -> Unit)? = null,
    importingAsNote: Boolean = false,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FileBadge(file)
        Column(Modifier.weight(1f)) {
            Text(
                text = file.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = if (file.canPreview) InkBlue else InkSlate,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable { onOpen() },
            )
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    !file.canPreview -> CloudChip("Download only", Color(0xFFF1F5F9), Color(0xFF475569))
                    file.isWordDocx -> CloudChip("Word", SoftBlueBg, InkBlue)
                    file.isPptx -> CloudChip("PPTX", Color(0xFFFFEDD5), Color(0xFFC2410C))
                }
                TextStatusChip(file.textStatus)
                if (file.favorite) CloudChip("Favorite", SoftGreenBg, GreenText)
                if (showFolderPath) {
                    Text(
                        "Location: ${file.folderPath ?: "/"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val excerpt = file.excerpt
            if (!excerpt.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    excerpt,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF475569),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                subtitleOverride ?: "${formatCloudSize(file.size)} · version ${file.rev} · ${previewKindLabel(file)}",
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (file.canPreview) {
                CloudAction("Preview", onClick = onPreview)
            }
            if (onOpenAsNote != null && isPdfLibraryFile(file)) {
                CloudAction(
                    if (importingAsNote) "Importing…" else "Open as note",
                    enabled = !importingAsNote,
                    onClick = onOpenAsNote,
                )
            }
            CloudAction("Download", onClick = onDownload)
            CloudAction(if (file.favorite) "Unfavorite" else "Favorite", onClick = onToggleFavorite)
            Box {
                CloudAction("More ▾", onClick = { menuOpen = true })
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (onOpenAsNote != null && isPdfLibraryFile(file)) {
                        DropdownMenuItem(
                            text = { Text(if (importingAsNote) "Opening as canvas note…" else "Open as canvas note") },
                            enabled = !importingAsNote,
                            onClick = { menuOpen = false; onOpenAsNote() },
                        )
                        HorizontalDivider(color = PanelBorder)
                    }
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = { menuOpen = false; onRename() },
                    )
                    DropdownMenuItem(
                        text = { Text("Move") },
                        onClick = { menuOpen = false; onMove() },
                    )
                    DropdownMenuItem(
                        text = { Text("Replace upload") },
                        onClick = { menuOpen = false; onReplace() },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = DangerRed) },
                        onClick = { menuOpen = false; onDelete() },
                    )
                }
            }
        }
    }
}

@Composable
private fun TrashRow(item: LibraryTrashItem, onRestore: () -> Unit, onPurge: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (item.isFolder) {
            FolderBadge()
        } else {
            Box(
                modifier = Modifier
                    .height(40.dp)
                    .width(34.dp)
                    .background(Color(0xFFE2E8F0), RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text("FILE", color = Color(0xFF334155), fontWeight = FontWeight.Bold, fontSize = 9.sp)
            }
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, color = InkSlate, maxLines = 1, overflow = TextOverflow.Ellipsis)
                CloudChip(if (item.isFolder) "Folder" else "File", Color(0xFFF1F5F9), Color(0xFF475569))
            }
            val detail = if (item.isFolder) {
                "Contains ${item.folderCount} subfolder(s), ${item.fileCount} file(s) · ${formatCloudSize(item.size)}"
            } else {
                "Size ${formatCloudSize(item.size)}"
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MutedText)
            Text(
                "Deleted ${formatCloudTime(item.deletedAt)} · ${item.remainDays ?: 0} day(s) remaining",
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            CloudAction("Restore", onClick = onRestore)
            CloudAction("Delete forever", color = DangerRed, onClick = onPurge)
        }
    }
}

@Composable
private fun SearchResultsList(
    result: LibrarySearchResult,
    onOpenFolder: (LibraryFolder) -> Unit,
    onRenameFolder: (LibraryFolder) -> Unit,
    onMoveFolder: (LibraryFolder) -> Unit,
    onDeleteFolder: (LibraryFolder) -> Unit,
    onOpenFile: (LibraryFile) -> Unit,
    onPreviewFile: (LibraryFile) -> Unit,
    onDownloadFile: (LibraryFile) -> Unit,
    onToggleFavorite: (LibraryFile) -> Unit,
    onRenameFile: (LibraryFile) -> Unit,
    onMoveFile: (LibraryFile) -> Unit,
    onReplaceFile: (LibraryFile) -> Unit,
    onDeleteFile: (LibraryFile) -> Unit,
    onOpenAsNote: (LibraryFile) -> Unit,
    importingPdf: Boolean,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        if (result.folders.isNotEmpty()) {
            item { SectionHeader("Folders (${result.folders.size})") }
            items(result.folders, key = { "s-folder-${it.id}" }) { folder ->
                FolderRow(
                    folder = folder,
                    pathLabel = folder.path ?: folder.name,
                    onOpen = { onOpenFolder(folder) },
                    onRename = { onRenameFolder(folder) },
                    onMove = { onMoveFolder(folder) },
                    onDelete = { onDeleteFolder(folder) },
                )
                HorizontalDivider(color = PanelBorder)
            }
        }
        if (result.files.isNotEmpty()) {
            item { SectionHeader("Files (${result.files.size})") }
            items(result.files, key = { "s-file-${it.id}" }) { file ->
                FileRow(
                    file = file,
                    subtitleOverride = "${formatCloudSize(file.size)} · version ${file.rev} · ${previewKindLabel(file)}",
                    showFolderPath = true,
                    onOpen = { onOpenFile(file) },
                    onPreview = { onPreviewFile(file) },
                    onDownload = { onDownloadFile(file) },
                    onToggleFavorite = { onToggleFavorite(file) },
                    onRename = { onRenameFile(file) },
                    onMove = { onMoveFile(file) },
                    onReplace = { onReplaceFile(file) },
                    onDelete = { onDeleteFile(file) },
                    onOpenAsNote = if (isPdfLibraryFile(file)) ({ onOpenAsNote(file) }) else null,
                    importingAsNote = importingPdf,
                )
                HorizontalDivider(color = PanelBorder)
            }
        }
    }
}

// ------------------------------------------------------------------ upload queue

@Composable
private fun UploadQueuePanel(
    tasks: List<CloudUploadTask>,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearFinished: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp, top = 2.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, PanelBorder),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Upload queue (${tasks.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = InkSlate)
                Spacer(Modifier.weight(1f))
                if (tasks.any { it.isTerminal }) {
                    CloudAction("Clear finished", onClick = onClearFinished)
                }
            }
            Spacer(Modifier.height(4.dp))
            Column(Modifier.heightIn(max = 196.dp).verticalScroll(rememberScrollState())) {
                tasks.forEachIndexed { idx, task ->
                    if (idx > 0) HorizontalDivider(color = PanelBorder)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val ext = cloudFileExt(task.fileName).removePrefix(".").uppercase().ifBlank { "FILE" }
                        Box(
                            modifier = Modifier
                                .height(32.dp)
                                .width(38.dp)
                                .background(Color(0xFFE2E8F0), RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(ext.take(4), color = Color(0xFF334155), fontWeight = FontWeight.Bold, fontSize = 10.sp)
                        }
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    task.fileName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = InkSlate,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (task.isReplace) CloudChip("Replace", SoftAmberBg, AmberText)
                            }
                            val statusLine = buildString {
                                append(task.statusLabel)
                                append(" · ${formatCloudSize(task.uploadedBytes)} / ${formatCloudSize(task.totalSize)}")
                                if (!task.error.isNullOrBlank()) append(" · ${task.error}")
                            }
                            Text(
                                statusLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (!task.error.isNullOrBlank()) DangerRed else MutedText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { task.progress },
                                modifier = Modifier.fillMaxWidth(),
                                color = when (task.state) {
                                    CloudUploadState.ERROR -> DangerRed
                                    CloudUploadState.CANCELED -> MutedText
                                    CloudUploadState.DONE, CloudUploadState.INSTANT -> AccentTeal
                                    else -> InkBlue
                                },
                            )
                        }
                        if (!task.isTerminal) {
                            CloudAction("Cancel", color = DangerRed, onClick = { onCancel(task.id) })
                        }
                        if (task.state == CloudUploadState.ERROR || task.state == CloudUploadState.CANCELED) {
                            CloudAction("Retry", onClick = { onRetry(task.id) })
                        }
                        if (task.isTerminal) {
                            CloudAction("Remove", color = MutedText, onClick = { onRemove(task.id) })
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ helpers

@Composable
private fun PdfImportBanner(state: PdfImportUiState) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = SoftBlueBg),
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "Open as canvas note: \"${state.fileName}\" — ${state.stage}",
                style = MaterialTheme.typography.bodyMedium,
                color = InkSlate,
            )
            if (state.totalPages > 0) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "Page ${state.page} / ${state.totalPages}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedText,
                )
            }
            Spacer(Modifier.height(6.dp))
            if (state.fraction != null) {
                LinearProgressIndicator(progress = { state.fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ActiveDownloadCard(dl: CloudDownloadState) {
    val label = if (dl.fraction != null) {
        "Downloading \"${dl.name}\"… ${(dl.fraction * 100).toInt()}% (${formatCloudSize(dl.done)} / ${formatCloudSize(dl.total)})"
    } else {
        "Downloading \"${dl.name}\"… ${formatCloudSize(dl.done)}"
    }
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = SoftBlueBg),
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = InkSlate)
            Spacer(Modifier.height(6.dp))
            if (dl.fraction != null) {
                LinearProgressIndicator(progress = { dl.fraction }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CloudBanner(
    text: String,
    bg: Color,
    fg: Color,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .background(bg, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = fg, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (actionLabel != null && onAction != null) {
            CloudAction(actionLabel, color = fg, onClick = onAction)
        }
        if (onDismiss != null) {
            CloudAction("Close", color = fg, onClick = onDismiss)
        }
    }
}

@Composable
private fun CenterLoading(text: String) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(Modifier.width(30.dp).height(30.dp), strokeWidth = 3.dp)
        Spacer(Modifier.height(12.dp))
        Text(text, color = MutedText, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = InkSlate)
        Spacer(Modifier.height(8.dp))
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MutedText)
    }
}

private fun formatCloudTime(iso: String?): String {
    if (iso.isNullOrBlank()) return "—"
    return runCatching {
        Instant.parse(iso).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }.getOrDefault(iso)
}

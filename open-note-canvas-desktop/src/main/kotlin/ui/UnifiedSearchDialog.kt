package ui

import AppController
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryFolder
import com.opennote.canvas.core.isWordDocx
import com.opennote.canvas.core.isPptx
import data.NOTE_SEARCH_KIND_NOTEBOOK
import data.NOTE_SEARCH_MATCH_TITLE
import data.NoteSearchResult
import data.UNIFIED_SEARCH_DEBOUNCE_MS
import data.UnifiedSearchController
import data.isPdfLibraryFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun UnifiedSearchDialog(
    controller: AppController,
    onDismiss: () -> Unit,
    onOpenNotePage: (notebookId: String, pageId: String) -> Unit,
    onOpenNotebook: (notebookId: String) -> Unit,
    onOpenLibraryFolder: (LibraryFolder) -> Unit,
    onOpenLibraryFile: (LibraryFile) -> Unit,
) {
    val cloud = controller.cloudLibrary
    val search = remember(controller) {
        UnifiedSearchController(
            notesTree = { controller.tree },
            librarySearch = { q, limit -> withContext(Dispatchers.IO) { cloud.searchLibrary(q, limit) } },
            paired = { controller.paired },
        )
    }
    DisposableEffect(search) {
        onDispose { search.close() }
    }
    DialogWindow(
        onCloseRequest = onDismiss,
        title = "Search all - Open Note Canvas",
        state = rememberDialogState(width = 940.dp, height = 720.dp),
    ) {
        OpenNoteTheme {
            Surface(Modifier.fillMaxSize(), color = Color.White) {
                UnifiedSearchContent(
                    search = search,
                    onClose = onDismiss,
                    onOpenNotePage = onOpenNotePage,
                    onOpenNotebook = onOpenNotebook,
                    onOpenLibraryFolder = onOpenLibraryFolder,
                    onOpenLibraryFile = onOpenLibraryFile,
                )
            }
        }
    }
}

@Composable
private fun UnifiedSearchContent(
    search: UnifiedSearchController,
    onClose: () -> Unit,
    onOpenNotePage: (String, String) -> Unit,
    onOpenNotebook: (String) -> Unit,
    onOpenLibraryFolder: (LibraryFolder) -> Unit,
    onOpenLibraryFile: (LibraryFile) -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    LaunchedEffect(Unit) {
        delay(60)
        runCatching { focusRequester.requestFocus() }
    }
    LaunchedEffect(search.query) {
        val q = search.query.trim()
        if (q.isEmpty()) {
            search.clearResults()
        } else {
            delay(UNIFIED_SEARCH_DEBOUNCE_MS)
            search.search(q)
        }
    }
    Column(Modifier.fillMaxSize().padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Search all", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = InkSlate)
            Spacer(Modifier.width(10.dp))
            Text("Notes + Cloud Library", style = MaterialTheme.typography.bodySmall, color = MutedText)
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = onClose) { Text("Close") }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = search.query,
                onValueChange = { search.query = it },
                placeholder = { Text("Search notebooks, pages, note text and Cloud Library…", style = MaterialTheme.typography.bodyMedium) },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (ev.key) {
                            Key.Enter, Key.NumPadEnter -> {
                                search.search(search.query, force = true)
                                true
                            }
                            Key.Escape -> {
                                onClose()
                                true
                            }
                            else -> false
                        }
                    },
            )
            Button(
                onClick = { search.search(search.query, force = true) },
                enabled = search.query.isNotBlank(),
            ) { Text("Search") }
        }
        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = PanelBorder)
        val q = search.activeQuery
        when {
            search.query.isBlank() -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "Search all your notes and the Cloud Library",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = InkSlate,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Type a keyword, then press Enter (or wait a moment). Results are grouped into Notes and Cloud Library.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MutedText,
                        )
                    }
                }
            }
            q.isBlank() -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("Type a keyword to search…", color = MutedText)
                }
            }
            else -> {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
                    item(key = "hdr-notes") { SearchSectionHeader("Notes", search.notesResults.size, search.notesLoading) }
                    search.notesError?.let { msg ->
                        item(key = "notes-error") { SearchSectionMessage(msg, isError = true) }
                    }
                    if (!search.notesLoading && search.notesError == null && search.notesResults.isEmpty()) {
                        item(key = "notes-empty") {
                            SearchSectionMessage(
                                if (search.notesSearched) "No matching notes (notebooks, page titles or note text)." else "Searching notes…",
                            )
                        }
                    }
                    items(search.notesResults, key = { "note-${it.kind}-${it.notebookId}-${it.pageId ?: ""}" }) { r ->
                        NoteResultRow(r) {
                            if (r.kind == NOTE_SEARCH_KIND_NOTEBOOK) {
                                onOpenNotebook(r.notebookId)
                            } else {
                                r.pageId?.let { onOpenNotePage(r.notebookId, it) }
                            }
                        }
                    }
                    item(key = "hdr-library") {
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = PanelBorder)
                        SearchSectionHeader("Cloud Library", search.libraryResultCount, search.libraryLoading)
                    }
                    val libError = search.libraryError
                    if (libError != null) {
                        item(key = "lib-error") {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(libError, color = RedText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                CloudAction("Retry", onClick = { search.search(search.query, force = true) })
                            }
                        }
                    } else if (search.libraryLoading) {
                        item(key = "lib-loading") {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text("Searching Cloud Library…", color = MutedText, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    } else if (search.librarySearched && search.libraryResult != null) {
                        val lib = search.libraryResult!!
                        if (lib.folders.isEmpty() && lib.files.isEmpty()) {
                            item(key = "lib-empty") { SearchSectionMessage("No matching Cloud Library folders or files.") }
                        }
                    }
                    val lib = search.libraryResult
                    if (lib != null) {
                        if (lib.folders.isNotEmpty()) {
                            item(key = "lib-folders-hdr") { SearchSubHeader("Folders (${lib.folders.size})") }
                            items(lib.folders, key = { "lfolder-${it.id}" }) { folder ->
                                LibraryFolderResultRow(folder) { onOpenLibraryFolder(folder) }
                            }
                        }
                        if (lib.files.isNotEmpty()) {
                            item(key = "lib-files-hdr") { SearchSubHeader("Files (${lib.files.size})") }
                            items(lib.files, key = { "lfile-${it.id}" }) { file ->
                                LibraryFileResultRow(file) { onOpenLibraryFile(file) }
                            }
                        }
                    }
                    if (search.notesSearched && search.librarySearched && !search.libraryLoading &&
                        search.libraryError == null && search.notesError == null && !search.hasAnyResults
                    ) {
                        item(key = "all-empty") {
                            Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                                Text("No results for \"$q\" in Notes or Cloud Library.", color = MutedText, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchSectionHeader(title: String, count: Int, loading: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = InkSlate)
        Spacer(Modifier.width(8.dp))
        StatusChip("$count")
        if (loading) {
            Spacer(Modifier.width(6.dp))
            CircularProgressIndicator(Modifier.width(16.dp).height(16.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun SearchSubHeader(text: String) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = MutedText, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SearchSectionMessage(text: String, isError: Boolean = false) {
    Text(
        text,
        color = if (isError) RedText else MutedText,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
    )
}

@Composable
private fun NoteResultRow(result: NoteSearchResult, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFFF8FAFC))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val isNotebook = result.kind == NOTE_SEARCH_KIND_NOTEBOOK
            StatusChip(
                when {
                    isNotebook -> "Notebook"
                    result.matchIn == NOTE_SEARCH_MATCH_TITLE -> "Page · Title"
                    else -> "Page · Content"
                },
                color = if (isNotebook) InkBlue else InkSlate,
                bg = if (isNotebook) SoftBlueBg else Color(0xFFE2E8F0),
            )
            Text(
                result.title,
                fontWeight = FontWeight.SemiBold,
                color = InkSlate,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        if (result.path.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(result.path, style = MaterialTheme.typography.bodySmall, color = MutedText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (result.snippet.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(result.snippet, style = MaterialTheme.typography.bodySmall, color = Color(0xFF334155), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun LibraryFolderResultRow(folder: LibraryFolder, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FolderBadge(height = 32.dp)
        Column(Modifier.weight(1f)) {
            Text(folder.name, fontWeight = FontWeight.Medium, color = InkBlue, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val path = folder.path?.takeIf { it.isNotBlank() } ?: "/"
            Text(
                "Folder · $path · ${folder.folderCount ?: 0} subfolder(s) · ${folder.fileCount ?: 0} file(s)",
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LibraryFileResultRow(file: LibraryFile, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FileBadge(file, height = 32.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    file.name,
                    fontWeight = FontWeight.Medium,
                    color = InkBlue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isPdfLibraryFile(file)) StatusChip("PDF", color = RedText, bg = SoftRedBg)
                else if (file.isWordDocx) StatusChip("Word", color = InkBlue, bg = SoftBlueBg)
                else if (file.isPptx) StatusChip("PPTX", color = Color(0xFFC2410C), bg = Color(0xFFFFEDD5))
            }
            Text(
                "File · ${file.folderPath?.takeIf { it.isNotBlank() } ?: "/"} · ${previewKindLabel(file)}",
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val excerpt = file.excerpt
            if (!excerpt.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(excerpt, style = MaterialTheme.typography.bodySmall, color = Color(0xFF334155), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

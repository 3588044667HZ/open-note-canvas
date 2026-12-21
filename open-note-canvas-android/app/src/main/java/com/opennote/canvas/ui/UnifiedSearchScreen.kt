package com.opennote.canvas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opennote.canvas.AppState
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryFolder
import com.opennote.canvas.core.effectivePreviewKind
import com.opennote.canvas.library.NoteSearchResult
import com.opennote.canvas.library.UnifiedNoteSearch
import com.opennote.canvas.library.UnifiedSearchState
import kotlinx.coroutines.delay

/**
 * Full-screen unified search overlay: Notes (local Canvas tree) + Cloud Library (core
 * LibraryApi.search). Both sections show their own loading/empty/error/count state; the Library
 * error never hides Notes results.
 */
@Composable
fun UnifiedSearchScreen(
    app: AppState,
    onClose: () -> Unit,
    onOpenNotePage: (notebookId: String, sectionId: String, pageId: String) -> Unit,
    onOpenCloudFolder: (folderId: String) -> Unit,
    onOpenCloudFile: (LibraryFile) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember {
        UnifiedSearchState(
            scope = scope,
            notesProvider = { app.tree },
            session = app.session,
            onUnauthorized = { app.unpair() },
        )
    }
    DisposableEffect(Unit) {
        onDispose { state.dispose() }
    }
    BackHandler(onBack = onClose)

    val ui = state.ui
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { focusRequester.requestFocus() }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Search all",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClose) { Text("Close") }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = ui.query,
                    onValueChange = { state.onQueryChange(it) },
                    modifier = Modifier.weight(1f).focusRequester(focusRequester),
                    singleLine = true,
                    placeholder = { Text("Search notes and Cloud Library") },
                    trailingIcon = {
                        if (ui.query.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    state.clear()
                                    runCatching { focusRequester.requestFocus() }
                                },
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

            val q = ui.query.trim()
            if (q.isEmpty()) {
                Box(
                    Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Search your notes and Cloud Library.\nType a keyword to start.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    // ---------------------------------------------------------- Notes
                    item(key = "notes_header") {
                        SearchSectionHeader(
                            title = "Notes",
                            count = if (ui.notesSearched && ui.notesError == null) ui.notesResults.size else null,
                            loading = ui.notesLoading,
                        )
                    }
                    when {
                        ui.notesError != null -> item(key = "notes_error") {
                            SearchErrorRow(ui.notesError!!) { state.submitSearch() }
                        }
                        ui.notesLoading && !ui.notesSearched -> item(key = "notes_loading") {
                            SearchLoadingRow("Searching notes...")
                        }
                        ui.notesSearched && ui.notesResults.isEmpty() -> item(key = "notes_empty") {
                            SearchEmptyRow("No matching notes.")
                        }
                        else -> {
                            if (ui.notesLoading) item(key = "notes_loading_more") {
                                SearchLoadingRow("Searching notes...")
                            }
                            itemsIndexed(
                                ui.notesResults,
                                key = { idx, r ->
                                    "note_${r.kind}_${r.notebookId}_${r.sectionId.orEmpty()}_${r.pageId.orEmpty()}_$idx"
                                },
                            ) { _, r ->
                                NoteResultRow(r) {
                                    if (r.kind == UnifiedNoteSearch.KIND_NOTEBOOK) {
                                        val target = UnifiedNoteSearch.firstPageOf(app.tree, r.notebookId)
                                        if (target == null) {
                                            app.message = "Notebook \"${r.title}\" has no pages yet"
                                        } else {
                                            onOpenNotePage(target.first, target.second, target.third)
                                        }
                                    } else {
                                        val sec = r.sectionId
                                        val page = r.pageId
                                        if (sec != null && page != null) {
                                            onOpenNotePage(r.notebookId, sec, page)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // -------------------------------------------------- Cloud Library
                    item(key = "cloud_header") {
                        SearchSectionHeader(
                            title = "Cloud Library",
                            count = if (ui.librarySearched && ui.libraryError == null) ui.libraryResultCount else null,
                            loading = ui.libraryLoading,
                        )
                    }
                    when {
                        ui.libraryError != null -> item(key = "cloud_error") {
                            SearchErrorRow(ui.libraryError!!) { state.retryLibrary() }
                        }
                        ui.libraryLoading && !ui.librarySearched -> item(key = "cloud_loading") {
                            SearchLoadingRow("Searching Cloud Library...")
                        }
                        ui.librarySearched && ui.libraryResultCount == 0 -> item(key = "cloud_empty") {
                            SearchEmptyRow("No matching library files or folders.")
                        }
                        else -> {
                            if (ui.libraryLoading) item(key = "cloud_loading_more") {
                                SearchLoadingRow("Searching Cloud Library...")
                            }
                            items(ui.libraryFolders, key = { "cloud_folder_${it.id}" }) { folder ->
                                LibraryFolderResultRow(folder) { onOpenCloudFolder(folder.id) }
                            }
                            items(ui.libraryFiles, key = { "cloud_file_${it.id}" }) { file ->
                                LibraryFileResultRow(file) { onOpenCloudFile(file) }
                            }
                        }
                    }

                    if (ui.bothSettledEmpty) {
                        item(key = "all_empty") {
                            Box(
                                Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 18.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "No results for \"$q\"",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    item(key = "bottom_spacer") { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}

@Composable
private fun SearchSectionHeader(title: String, count: Int?, loading: Boolean) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (count != null) "$title ($count)" else title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            if (loading) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun SearchLoadingRow(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SearchEmptyRow(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

@Composable
private fun SearchErrorRow(message: String, onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) { Text("Retry") }
    }
}

@Composable
private fun SearchBadge(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 2.dp),
    )
}

@Composable
private fun NoteResultRow(result: NoteSearchResult, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SearchBadge(if (result.kind == UnifiedNoteSearch.KIND_NOTEBOOK) "Notebook" else "Page")
                Spacer(Modifier.width(8.dp))
                Text(
                    text = result.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (result.path.isNotBlank()) {
                Text(
                    text = result.path,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (result.snippet.isNotBlank()) {
                Text(
                    text = result.snippet,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
    }
}

@Composable
private fun LibraryFolderResultRow(folder: LibraryFolder, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SearchBadge("Folder")
            Spacer(Modifier.width(8.dp))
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
private fun LibraryFileResultRow(file: LibraryFile, onClick: () -> Unit) {
    val kindLabel = file.effectivePreviewKind
        .takeIf { it.isNotBlank() }
        ?.uppercase()
        ?: file.ext.trimStart('.').uppercase().ifBlank { "FILE" }
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SearchBadge(kindLabel)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (!file.folderPath.isNullOrBlank()) {
                Text(
                    text = "Location: ${file.folderPath}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            val excerpt = file.excerpt
            if (!excerpt.isNullOrBlank()) {
                Text(
                    text = excerpt,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
    }
}

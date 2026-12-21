package com.opennote.canvas.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opennote.canvas.AppState
import com.opennote.canvas.library.RecentLogic
import com.opennote.canvas.library.ReadingEntry
import com.opennote.canvas.library.ResolvedNote
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Home (recent / continue): Continue Reading from the local reading history and Recent Notes
 * resolved against the live notebook tree. Quick links open Notes / Cloud Library, Search all
 * opens the existing unified search, and new-note reuses the existing page creation flow.
 */
@Composable
fun HomeScreen(
    app: AppState,
    onOpenNotes: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenReading: (ReadingEntry) -> Unit,
    onSearchAll: () -> Unit,
) {
    val version = app.recentVersion
    val reading = remember(version) {
        app.recentStore.reading(RecentLogic.HOME_LIMIT)
    }
    val recentNotes = remember(version, app.tree) {
        val stored = app.recentStore.notes(RecentLogic.MAX_ENTRIES)
        RecentLogic.resolveRecentNotes(stored, app.tree, RecentLogic.HOME_LIMIT)
    }
    var quickCreate by remember { mutableStateOf<Triple<String, String, Int>?>(null) }

    fun requestNewNote() {
        val nb = app.tree.firstOrNull { !it.deleted }
        val sec = nb?.sections?.firstOrNull { !it.deleted }
        if (nb == null || sec == null) {
            app.message = "Create a notebook and section in Notes first"
            onOpenNotes()
        } else {
            quickCreate = Triple(nb.id, sec.id, sec.pages.size + 1)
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
                    TextButton(onClick = onOpenLibrary) { Text("打开图书馆 / Cloud Library") }
                    TextButton(onClick = onOpenNotes) { Text("打开笔记 / Notes") }
                    TextButton(onClick = { requestNewNote() }) { Text("新建笔记") }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "reading_header") {
                HomeSectionHeader(title = "Continue Reading", count = reading.size)
            }
            if (reading.isEmpty()) {
                item(key = "reading_empty") {
                    HomeEmptyCard(
                        "No reading history yet.\nOpen a PDF or document in Cloud Library to continue reading.",
                    )
                }
            } else {
                items(reading, key = { "reading_${it.fileId}" }) { entry ->
                    ContinueReadingCard(entry = entry, onClick = { onOpenReading(entry) })
                }
            }

            item(key = "notes_header") {
                Box(Modifier.padding(top = 6.dp)) {
                    HomeSectionHeader(title = "Recent Notes", count = recentNotes.size)
                }
            }
            if (recentNotes.isEmpty()) {
                item(key = "notes_empty") {
                    HomeEmptyCard(
                        "No recent notes yet.\nOpen or create a note to get started.",
                    )
                }
            } else {
                items(recentNotes, key = { "note_${it.pageId}" }) { note ->
                    RecentNoteCard(
                        note = note,
                        onClick = { app.openPage(note.notebookId, note.sectionId, note.pageId) },
                    )
                }
            }

            item(key = "home_bottom_spacer") { Spacer(Modifier.height(16.dp)) }
        }
    }

    val target = quickCreate
    if (target != null) {
        TextInputDialog(
            title = "New note",
            label = "Page title",
            initial = "Page ${target.third}",
            confirmLabel = "Create",
            onDismiss = { quickCreate = null },
            onConfirm = { title ->
                quickCreate = null
                app.createPage(target.first, target.second, title, open = true)
            },
        )
    }
}

@Composable
private fun HomeSectionHeader(title: String, count: Int) {
    Text(
        text = "$title ($count)",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
    )
}

@Composable
private fun HomeEmptyCard(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun TypeBadge(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun ContinueReadingCard(entry: ReadingEntry, onClick: () -> Unit) {
    val time = formatRecentTime(entry.lastReadAt)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        TypeBadge(entry.typeLabel)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name.ifBlank { "(unnamed file)" },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!entry.folderPath.isNullOrBlank()) {
                Text(
                    text = entry.folderPath!!,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Row(
                modifier = Modifier.padding(top = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (entry.isPdf) {
                    Text(
                        text = entry.progressLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (time.isNotBlank()) {
                        Text(
                            text = " · ",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (time.isNotBlank()) {
                    Text(
                        text = time,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Text(
            text = if (entry.isPdf) "Resume" else "Open",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, top = 2.dp),
        )
    }
}

@Composable
private fun RecentNoteCard(note: ResolvedNote, onClick: () -> Unit) {
    val time = formatRecentTime(note.lastOpenedAt)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        TypeBadge("NOTE")
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = note.pageTitle,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = note.path,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (time.isNotBlank()) {
                Text(
                    text = time,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Text(
            text = "Open",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, top = 2.dp),
        )
    }
}

internal fun formatRecentTime(timestamp: Long): String {
    if (timestamp <= 0L) return ""
    return runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
    }.getOrDefault("")
}

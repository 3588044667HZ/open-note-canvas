package ui

import AppController
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.ACTIVITY_HOME_LIMIT
import data.HomeData
import data.ReadingEntry
import data.ResolvedNote
import data.buildHomeData
import data.readingProgressLabel
import data.readingTypeLabel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun formatRecentTime(timestamp: Long, now: Long = System.currentTimeMillis()): String {
    if (timestamp <= 0L) return "—"
    return runCatching {
        val zone = ZoneId.systemDefault()
        val dt = Instant.ofEpochMilli(timestamp).atZone(zone)
        val nowDt = Instant.ofEpochMilli(now).atZone(zone)
        when {
            dt.toLocalDate() == nowDt.toLocalDate() ->
                dt.format(DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()))
            dt.year == nowDt.year ->
                dt.format(DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.getDefault()))
            else ->
                dt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.getDefault()))
        }
    }.getOrDefault("—")
}

@Composable
fun HomeScreen(
    controller: AppController,
    onOpenReading: (ReadingEntry) -> Unit,
    onOpenNote: (ResolvedNote) -> Unit,
    onOpenCloudLibrary: () -> Unit,
    onOpenNotes: () -> Unit,
    onNewNote: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reading = controller.activityStore.readingEntries
    val notes = controller.activityStore.noteEntries
    val tree = controller.tree
    val data = remember(reading, notes, tree) { buildHomeData(reading, notes, tree, ACTIVITY_HOME_LIMIT) }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Welcome back",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = InkSlate,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "Continue where you left off, or jump back into a recent note.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedText,
                )
            }
            Button(onClick = onOpenCloudLibrary) { Text("Open Cloud Library") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = onOpenNotes) { Text("Open Notes") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = onNewNote) { Text("New note") }
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            HomeSectionCard(
                title = "Continue Reading",
                count = data.reading.size,
                modifier = Modifier.weight(1f),
            ) {
                if (data.reading.isEmpty()) {
                    HomeEmptyState(
                        title = "Nothing to continue yet",
                        subtitle = "Open a PDF, TXT, Markdown, Word or PPTX file in Cloud Library and it will appear here.",
                    )
                } else {
                    data.reading.forEachIndexed { index, entry ->
                        ReadingRow(entry = entry, onClick = { onOpenReading(entry) })
                        if (index != data.reading.lastIndex) {
                            HorizontalDivider(color = PanelBorder, modifier = Modifier.padding(horizontal = 14.dp))
                        }
                    }
                }
            }
            HomeSectionCard(
                title = "Recent Notes",
                count = data.notes.size,
                modifier = Modifier.weight(1f),
            ) {
                if (data.notes.isEmpty()) {
                    HomeEmptyState(
                        title = "No recent notes yet",
                        subtitle = "Create a new note or open a page from Notes to see it here.",
                    )
                } else {
                    data.notes.forEachIndexed { index, note ->
                        RecentNoteRow(note = note, onClick = { onOpenNote(note) })
                        if (index != data.notes.lastIndex) {
                            HorizontalDivider(color = PanelBorder, modifier = Modifier.padding(horizontal = 14.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeSectionCard(
    title: String,
    count: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, PanelBorder),
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = InkSlate,
                    modifier = Modifier.weight(1f),
                )
                Text("$count", style = MaterialTheme.typography.labelSmall, color = MutedText)
            }
            HorizontalDivider(color = PanelBorder)
            content()
        }
    }
}

@Composable
private fun HomeEmptyState(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 22.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = InkSlate)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MutedText)
    }
}

@Composable
private fun ReadingRow(entry: ReadingEntry, onClick: () -> Unit) {
    val file = remember(entry) { entry.toLibraryFile() }
    val progress = readingProgressLabel(entry)
    val folderPath = entry.folderPath?.takeIf { it.isNotBlank() }
    val subtitle = buildList {
        add(readingTypeLabel(entry))
        if (folderPath != null) add(folderPath)
        add(formatRecentTime(entry.lastReadAt))
    }.joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FileBadge(file, height = 38.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    entry.name.ifBlank { "(unnamed file)" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = InkSlate,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (progress != null) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .background(SoftBlueBg, RoundedCornerShape(10.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(progress, color = InkBlue, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RecentNoteRow(note: ResolvedNote, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(38.dp)
                .background(Color(0xFFE0E7FF), RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("NOTE", color = Color(0xFF4338CA), fontWeight = FontWeight.Bold, fontSize = 10.sp)
        }
        Column(Modifier.weight(1f)) {
            Text(
                note.pageTitle,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = InkSlate,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "${note.notebookTitle} / ${note.sectionTitle}",
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            formatRecentTime(note.lastOpenedAt),
            style = MaterialTheme.typography.labelSmall,
            color = MutedText,
            maxLines = 1,
        )
    }
}

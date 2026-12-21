package ui

import AppController
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opennote.canvas.core.CanvasNotebook
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class HomeTab { HOME, NOTES, CLOUD }

@Composable
fun LibraryScreen(controller: AppController, onOpenPage: (String, String) -> Unit) {
    var selectedNotebookId by remember { mutableStateOf<String?>(controller.tree.firstOrNull()?.id) }
    var prompt by remember { mutableStateOf<PromptSpec?>(null) }
    var confirm by remember { mutableStateOf<ConfirmSpec?>(null) }
    var homeTab by remember { mutableStateOf(HomeTab.HOME) }
    var unifiedSearchOpen by remember { mutableStateOf(false) }

    // Keep selection valid when notebooks are deleted/imported.
    LaunchedEffect(controller.tree.map { it.id }) {
        if (selectedNotebookId == null || controller.tree.none { it.id == selectedNotebookId }) {
            selectedNotebookId = controller.tree.firstOrNull()?.id
        }
    }

    val selectedNotebook: CanvasNotebook? = controller.tree.firstOrNull { it.id == selectedNotebookId }

    fun quickNewNote() {
        controller.scope.launch {
            if (controller.tree.none { !it.deleted }) {
                controller.createNotebook("My Notebook")
            }
            val targetNotebook = controller.tree.firstOrNull { !it.deleted } ?: return@launch
            if (targetNotebook.sections.none { !it.deleted }) {
                controller.createSection(targetNotebook.id, "Notes")
            }
            val notebook = controller.findNotebook(targetNotebook.id) ?: return@launch
            val section = notebook.sections.firstOrNull { !it.deleted } ?: return@launch
            val created = controller.createPage(
                notebook.id,
                section.id,
                "Page ${section.pages.count { !it.deleted } + 1}",
            )
            if (created != null) onOpenPage(notebook.id, created.id)
        }
    }

    Column(Modifier.fillMaxSize().background(PanelBg)) {
        // ------------------------------------------------------------- top bar
        Row(
            modifier = Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Open Note Canvas", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = InkSlate)
            Spacer(Modifier.width(14.dp))
            ToolbarButton(label = "Home", selected = homeTab == HomeTab.HOME) { homeTab = HomeTab.HOME }
            ToolbarButton(label = "Notes", selected = homeTab == HomeTab.NOTES) { homeTab = HomeTab.NOTES }
            ToolbarButton(label = "Cloud Library", selected = homeTab == HomeTab.CLOUD) { homeTab = HomeTab.CLOUD }
            ToolbarButton(label = "Search all") { unifiedSearchOpen = true }
            Spacer(Modifier.weight(1f))
            val st = controller.status
            StatusChip(
                text = when (st.online) {
                    true -> "online"
                    false -> "offline"
                    null -> "idle"
                },
                color = when (st.online) {
                    true -> Color(0xFF166534)
                    false -> Color(0xFF991B1B)
                    null -> MutedText
                },
                bg = when (st.online) {
                    true -> Color(0xFFDCFCE7)
                    false -> Color(0xFFFEE2E2)
                    null -> Color(0xFFF1F5F9)
                },
            )
            StatusChip("outbox ${controller.outboxPending}")
            StatusChip("cursor ${st.cursor}")
            Spacer(Modifier.width(6.dp))
            ToolbarButton(label = if (st.syncing) "Syncing…" else "Sync", accent = true, enabled = !st.syncing) {
                controller.scope.launch { controller.syncNow() }
            }
            ToolbarButton(label = "Export ZIP") {
                val dest = FilePick.saveFile("Export library as ZIP", "opennote-library-${dateStamp()}.zip", listOf("zip"))
                if (dest != null) controller.scope.launch { controller.exportLibraryZip(dest) }
            }
            ToolbarButton(label = "Import ZIP") {
                val src = FilePick.openFile("Import library ZIP", listOf("zip"))
                if (src != null) controller.scope.launch { controller.importLibraryZip(src) }
            }
            ToolbarButton(label = "Connection test") {
                controller.scope.launch { controller.validateConnection() }
            }
            ToolbarButton(label = "Unpair") {
                confirm = ConfirmSpec(
                    title = "Unpair this device?",
                    text = "The device token is removed from this computer and revoked on the server (best effort). Your local library stays on disk and can be re-paired later.",
                    confirmLabel = "Unpair",
                    onConfirm = { controller.scope.launch { controller.unpair() } },
                )
            }
        }
        HorizontalDivider(color = PanelBorder)

        if (homeTab == HomeTab.CLOUD) {
            CloudLibraryView(
                controller = controller.cloudLibrary,
                appController = controller,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onSearchAll = { unifiedSearchOpen = true },
                onOpenPage = onOpenPage,
            )
        } else {
        // ---------------------------------------------------------- status strip
        val st = controller.status
        Row(
            modifier = Modifier.fillMaxWidth().background(Color(0xFFF1F5F9)).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val deviceShort = controller.config.deviceId.take(18)
            Text(
                "device ${controller.config.deviceName.ifBlank { "Desktop" }} (${deviceShort})  ·  ${controller.config.serverUrl}  ·  " +
                    "pending ops: ${controller.outboxPending}  ·  last sync: ${formatStatus(controller)}",
                style = MaterialTheme.typography.bodySmall,
                color = if (st.error != null) Color(0xFF991B1B) else Color(0xFF334155),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        MessageBanner(controller.message) { controller.dismissMessage() }
        HorizontalDivider(color = PanelBorder)

        if (homeTab == HomeTab.HOME) {
            HomeScreen(
                controller = controller,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onOpenReading = { entry ->
                    homeTab = HomeTab.CLOUD
                    controller.cloudLibrary.requestOpenFile(entry.toLibraryFile())
                },
                onOpenNote = { note -> onOpenPage(note.notebookId, note.pageId) },
                onOpenCloudLibrary = { homeTab = HomeTab.CLOUD },
                onOpenNotes = { homeTab = HomeTab.NOTES },
                onNewNote = { quickNewNote() },
            )
        } else {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            // ------------------------------------------------------ notebooks list
            Column(Modifier.width(320.dp).fillMaxHeight().background(Color.White)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Notebooks (${controller.tree.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    ToolbarButton(label = "+ New") {
                        prompt = PromptSpec("New notebook", "Notebook title", "", "Create") { title ->
                            controller.scope.launch { controller.createNotebook(title) }
                        }
                    }
                }
                HorizontalDivider(color = PanelBorder)
                if (controller.tree.isEmpty()) {
                    Column(Modifier.padding(18.dp)) {
                        Text("No notebooks yet.", style = MaterialTheme.typography.bodyMedium, color = MutedText)
                        Spacer(Modifier.height(6.dp))
                        Text("Create one, import a ZIP archive, or sync to pull notebooks from your other devices.", style = MaterialTheme.typography.bodySmall, color = MutedText)
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(controller.tree, key = { it.id }) { nb ->
                            val selected = nb.id == selectedNotebookId
                            val pageCount = nb.sections.sumOf { it.pages.size }
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                                    .border(if (selected) 2.dp else 1.dp, if (selected) InkBlue else PanelBorder, RoundedCornerShape(10.dp))
                                    .clickable { selectedNotebookId = nb.id },
                                colors = CardDefaults.cardColors(containerColor = if (selected) Color(0xFFEFF6FF) else Color.White),
                                shape = RoundedCornerShape(10.dp),
                                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(nb.title.ifBlank { "Untitled notebook" }, fontWeight = FontWeight.SemiBold, color = InkSlate, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(2.dp))
                                    Text("${nb.sections.size} section(s) · $pageCount page(s)", style = MaterialTheme.typography.bodySmall, color = MutedText)
                                }
                            }
                        }
                    }
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(PanelBorder))

            // --------------------------------------------------- notebook details
            Column(Modifier.weight(1f).fillMaxHeight()) {
                if (selectedNotebook == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Select or create a notebook to see its sections and pages.", color = MutedText)
                    }
                } else {
                    val nb = selectedNotebook
                    Row(
                        modifier = Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(nb.title.ifBlank { "Untitled notebook" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = InkSlate, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("id ${nb.id}", style = MaterialTheme.typography.labelSmall, color = MutedText)
                        }
                        ToolbarButton(label = "Rename") {
                            prompt = PromptSpec("Rename notebook", "Notebook title", nb.title, "Rename") { title ->
                                controller.scope.launch { controller.renameNotebook(nb.id, title) }
                            }
                        }
                        ToolbarButton(label = "+ Section") {
                            prompt = PromptSpec("New section", "Section title", "Section ${nb.sections.size + 1}", "Create") { title ->
                                controller.scope.launch { controller.createSection(nb.id, title) }
                            }
                        }
                        ToolbarButton(label = "Export ZIP") {
                            val dest = FilePick.saveFile("Export notebook as ZIP", "${safeName(nb.title)}-${dateStamp()}.zip", listOf("zip"))
                            if (dest != null) controller.scope.launch { controller.exportLibraryZip(dest, nb.id) }
                        }
                        ToolbarButton(label = "Export PDF") {
                            val dest = FilePick.saveFile("Export notebook as PDF", "${safeName(nb.title)}-${dateStamp()}.pdf", listOf("pdf"))
                            if (dest != null) controller.scope.launch { controller.exportNotebookPdf(nb.id, dest) }
                        }
                        ToolbarButton(label = "Delete") {
                            confirm = ConfirmSpec(
                                title = "Delete notebook?",
                                text = "“${nb.title.ifBlank { "Untitled" }}” and its sections/pages will be soft-deleted locally, enqueued for sync, and deleted on the server.",
                                onConfirm = { controller.scope.launch { controller.deleteNotebook(nb.id) } },
                            )
                        }
                    }
                    HorizontalDivider(color = PanelBorder)
                    if (nb.sections.isEmpty()) {
                        Column(Modifier.padding(22.dp)) {
                            Text("This notebook has no sections yet.", color = MutedText)
                            Spacer(Modifier.height(8.dp))
                            Text("Use “+ Section” to add one, then create pages inside it.", style = MaterialTheme.typography.bodySmall, color = MutedText)
                        }
                    } else {
                        LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
                            items(nb.sections, key = { it.id }) { sec ->
                                Card(
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White),
                                    shape = RoundedCornerShape(12.dp),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                ) {
                                    Column(Modifier.padding(14.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text(sec.title.ifBlank { "Untitled section" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = InkSlate)
                                                Text("${sec.pages.size} page(s)", style = MaterialTheme.typography.labelSmall, color = MutedText)
                                            }
                                            ToolbarButton(label = "+ Page") {
                                                prompt = PromptSpec("New page", "Page title", "Page ${sec.pages.size + 1}", "Create") { title ->
                                                    controller.scope.launch { controller.createPage(nb.id, sec.id, title) }
                                                }
                                            }
                                            ToolbarButton(label = "Rename") {
                                                prompt = PromptSpec("Rename section", "Section title", sec.title, "Rename") { title ->
                                                    controller.scope.launch { controller.renameSection(nb.id, sec.id, title) }
                                                }
                                            }
                                            ToolbarButton(label = "Delete") {
                                                confirm = ConfirmSpec(
                                                    title = "Delete section?",
                                                    text = "“${sec.title.ifBlank { "Untitled" }}” and its ${sec.pages.size} page(s) will be soft-deleted and synced.",
                                                    onConfirm = { controller.scope.launch { controller.deleteSection(nb.id, sec.id) } },
                                                )
                                            }
                                        }
                                        if (sec.pages.isEmpty()) {
                                            Spacer(Modifier.height(8.dp))
                                            Text("No pages in this section.", style = MaterialTheme.typography.bodySmall, color = MutedText)
                                        } else {
                                            Spacer(Modifier.height(8.dp))
                                            Column {
                                                for (p in sec.pages) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(vertical = 2.dp)
                                                            .background(Color(0xFFF8FAFC), RoundedCornerShape(8.dp))
                                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        Column(Modifier.weight(1f)) {
                                                            Text(p.title.ifBlank { "Untitled page" }, color = InkSlate, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                            Text(
                                                                "id ${p.id.take(8)}… · ${p.objects.size} object(s)" +
                                                                    (p.backgroundAssetId?.let { " · bg ${it.take(8)}…" } ?: ""),
                                                                style = MaterialTheme.typography.labelSmall, color = MutedText,
                                                            )
                                                        }
                                                        ToolbarButton(label = "Open", selected = true) { onOpenPage(nb.id, p.id) }
                                                        ToolbarButton(label = "Rename") {
                                                            prompt = PromptSpec("Rename page", "Page title", p.title, "Rename") { title ->
                                                                controller.scope.launch { controller.renamePage(nb.id, p.id, title) }
                                                            }
                                                        }
                                                        ToolbarButton(label = "Delete") {
                                                            confirm = ConfirmSpec(
                                                                title = "Delete page?",
                                                                text = "“${p.title.ifBlank { "Untitled" }}” will be soft-deleted locally, enqueued as delete_page, and deleted on the server.",
                                                                onConfirm = { controller.scope.launch { controller.deletePage(nb.id, p.id) } },
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
        }
    }

    prompt?.let { spec ->
        TextPromptDialog(spec, onDismiss = { prompt = null })
    }
    confirm?.let { spec ->
        ConfirmDialog(spec, onDismiss = { confirm = null })
    }
    if (unifiedSearchOpen) {
        UnifiedSearchDialog(
            controller = controller,
            onDismiss = { unifiedSearchOpen = false },
            onOpenNotePage = { notebookId, pageId ->
                unifiedSearchOpen = false
                homeTab = HomeTab.NOTES
                selectedNotebookId = notebookId
                onOpenPage(notebookId, pageId)
            },
            onOpenNotebook = { notebookId ->
                val nb = controller.findNotebook(notebookId)
                val firstPage = nb?.sections?.flatMap { it.pages }?.firstOrNull { !it.deleted }
                unifiedSearchOpen = false
                homeTab = HomeTab.NOTES
                selectedNotebookId = notebookId
                if (firstPage != null) {
                    onOpenPage(notebookId, firstPage.id)
                } else {
                    controller.message =
                        "\"${nb?.title?.ifBlank { "Untitled notebook" } ?: "Notebook"}\" has no pages yet. Create a page in the notebook list first."
                }
            },
            onOpenLibraryFolder = { folder ->
                unifiedSearchOpen = false
                homeTab = HomeTab.CLOUD
                controller.cloudLibrary.openFolder(folder.id)
            },
            onOpenLibraryFile = { file ->
                unifiedSearchOpen = false
                homeTab = HomeTab.CLOUD
                controller.cloudLibrary.requestOpenFile(file)
            },
        )
    }
}

fun dateStamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

fun safeName(name: String): String {
    val cleaned = name.trim().map { ch -> if (ch.isLetterOrDigit() || ch == '-' || ch == '_') ch else '_' }.joinToString("")
    return cleaned.ifBlank { "notebook" }.take(40)
}

fun formatStatus(controller: AppController): String {
    val st = controller.status
    val ts = st.lastSyncAt?.let { SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(it)) } ?: "never"
    return if (st.syncing) "syncing…" else "$ts (${st.summary})" + (st.error?.let { " — $it" } ?: "")
}

package ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryFolder
import data.cloudFileExt
import java.io.File
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.filechooser.FileNameExtensionFilter

data class CloudPromptSpec(
    val title: String,
    val label: String,
    val initial: String = "",
    val confirmLabel: String = "OK",
    val hint: String? = null,
    val normalize: (String) -> String = { it.trim() },
    val validate: (String) -> String? = { null },
    val onConfirm: (String) -> Unit,
)

data class CloudConfirmSpec(
    val title: String,
    val text: String,
    val confirmLabel: String = "Confirm",
    val danger: Boolean = true,
    val onConfirm: () -> Unit,
)

data class CloudFolderOption(val id: String?, val label: String)

data class CloudMoveDialogState(
    val title: String,
    val currentFolderId: String?,
    val options: List<CloudFolderOption>,
    val onConfirm: (String?) -> Unit,
)

fun cloudExtWithDot(file: LibraryFile): String {
    val fromName = cloudFileExt(file.name)
    if (fromName.isNotBlank()) return fromName
    val e = file.ext.trim().trimStart('.').lowercase()
    return if (e.isBlank()) "" else ".$e"
}

/** Validates a plain folder/file name; returns an error message or null. */
fun validateCloudPlainName(name: String): String? {
    val t = name.trim()
    if (t.isEmpty()) return "Name cannot be empty"
    if (t == "." || t == "..") return "Invalid name"
    if (t.length > 255) return "Name is too long (max 255 characters)"
    if (t.any { it == '/' || it == '\\' || it.code < 32 || it.code == 127 }) {
        return "Name cannot contain / \\ or control characters"
    }
    return null
}

/** Rejects a file rename that drops or changes the original extension. */
fun validateCloudFileRename(newName: String, originalExt: String): String? {
    validateCloudPlainName(newName)?.let { return it }
    val ext = originalExt.lowercase()
    if (ext.isNotBlank() && !newName.lowercase().endsWith(ext)) {
        return "Rename must keep the original extension $originalExt"
    }
    if (newName.length <= ext.length) return "File name cannot be empty"
    return null
}

fun normalizeCloudFileRename(raw: String, originalName: String, originalExt: String): String {
    val t = raw.trim()
    val ext = originalExt.ifBlank { cloudFileExt(originalName) }
    if (ext.isBlank()) return t
    if (t.lowercase().endsWith(ext.lowercase())) return t
    if (!t.contains('.')) return t + ext
    return t
}

fun buildCloudFolderPaths(folders: List<LibraryFolder>): Map<String, String> {
    val byId = folders.associateBy { it.id }
    fun pathOf(id: String): String {
        val names = mutableListOf<String>()
        val seen = HashSet<String>()
        var cur: String? = id
        while (cur != null && seen.add(cur)) {
            val f = byId[cur] ?: break
            names.add(f.name)
            cur = f.parentId
        }
        return names.reversed().joinToString(" / ")
    }
    return folders.associate { it.id to pathOf(it.id) }
}

fun cloudDescendantFolderIds(folders: List<LibraryFolder>, rootId: String): Set<String> {
    val children = folders.groupBy { it.parentId }
    val out = linkedSetOf<String>()
    val stack = ArrayDeque<String>()
    stack.addLast(rootId)
    while (stack.isNotEmpty()) {
        val cur = stack.removeLast()
        children[cur].orEmpty().forEach { child ->
            if (out.add(child.id)) stack.addLast(child.id)
        }
    }
    return out
}

/** Builds the move-target list; excludes [excludeRootId] and all its descendants (for folders). */
fun buildCloudMoveOptions(folders: List<LibraryFolder>, excludeRootId: String? = null): List<CloudFolderOption> {
    val paths = buildCloudFolderPaths(folders)
    val excluded = if (excludeRootId != null) cloudDescendantFolderIds(folders, excludeRootId) + excludeRootId else emptySet()
    val list = mutableListOf<CloudFolderOption>()
    list.add(CloudFolderOption(null, "Root /"))
    folders
        .filter { it.id !in excluded }
        .sortedWith(compareBy({ (paths[it.id] ?: it.name).lowercase() }, { it.id }))
        .forEach { f -> list.add(CloudFolderOption(f.id, paths[f.id] ?: f.name)) }
    return list
}

fun cloudDownloadDir(): File {
    val downloads = File(System.getProperty("user.home"), "Downloads")
    if (downloads.isDirectory) return downloads
    runCatching { downloads.mkdirs() }
    return if (downloads.isDirectory) downloads else File(System.getProperty("user.home"))
}

@Composable
fun CloudTextPromptDialog(spec: CloudPromptSpec, onDismiss: () -> Unit) {
    var text by remember(spec) { mutableStateOf(spec.initial) }
    var error by remember(spec) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(spec.title, fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        error = null
                    },
                    label = { Text(spec.label) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                spec.hint?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MutedText)
                }
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val normalized = spec.normalize(text)
                val err = spec.validate(normalized)
                if (err != null) {
                    error = err
                } else {
                    onDismiss()
                    spec.onConfirm(normalized)
                }
            }) { Text(spec.confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun CloudConfirmDialog(spec: CloudConfirmSpec, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(spec.title, fontWeight = FontWeight.SemiBold) },
        text = { Text(spec.text, style = MaterialTheme.typography.bodyMedium, color = InkSlate) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                spec.onConfirm()
            }) {
                Text(spec.confirmLabel, color = if (spec.danger) DangerRed else InkBlue, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun CloudMoveDialog(state: CloudMoveDialogState, onDismiss: () -> Unit) {
    var selected by remember(state) { mutableStateOf(state.currentFolderId) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(state.title, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.width(460.dp)) {
                Text("Choose destination folder:", style = MaterialTheme.typography.bodySmall, color = MutedText)
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .background(PanelBg, RoundedCornerShape(8.dp)),
                ) {
                    items(state.options, key = { it.id ?: "__root__" }) { opt ->
                        val isSelected = opt.id == selected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selected = opt.id }
                                .background(if (isSelected) SoftBlueBg else Color.Transparent)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = isSelected, onClick = { selected = opt.id })
                            Text(
                                text = opt.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkSlate,
                                modifier = Modifier.padding(start = 4.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = state.options.isNotEmpty(),
                onClick = {
                    onDismiss()
                    state.onConfirm(selected)
                },
            ) { Text("Move here") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

object CloudFilePick {
    private fun makeChooser(title: String, extensions: List<String>?, multi: Boolean): JFileChooser {
        val fc = JFileChooser()
        fc.dialogTitle = title
        fc.isMultiSelectionEnabled = multi
        fc.fileSelectionMode = JFileChooser.FILES_ONLY
        if (!extensions.isNullOrEmpty()) {
            val clean = extensions.map { it.removePrefix(".").lowercase() }.filter { it.isNotBlank() }
            if (clean.isNotEmpty()) {
                fc.fileFilter = FileNameExtensionFilter("Supported files (${clean.joinToString(", ") { "*.$it" }})", *clean.toTypedArray())
            }
        }
        return fc
    }

    fun openMany(title: String, extensions: List<String>? = null, startDir: File? = null): List<File> {
        val fc = makeChooser(title, extensions, multi = true)
        if (startDir != null && startDir.exists()) fc.currentDirectory = startDir
        return if (fc.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) fc.selectedFiles?.toList().orEmpty() else emptyList()
    }

    fun openSingle(title: String, extensions: List<String>? = null, startDir: File? = null): File? {
        val fc = makeChooser(title, extensions, multi = false)
        if (startDir != null && startDir.exists()) fc.currentDirectory = startDir
        return if (fc.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) fc.selectedFile else null
    }

    fun saveAs(title: String, defaultFile: File): File? {
        val fc = JFileChooser()
        fc.dialogTitle = title
        fc.fileSelectionMode = JFileChooser.FILES_ONLY
        defaultFile.parentFile?.mkdirs()
        if (defaultFile.parentFile?.exists() == true) fc.currentDirectory = defaultFile.parentFile
        fc.selectedFile = defaultFile
        if (fc.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null
        val dest = fc.selectedFile ?: return null
        if (dest.exists()) {
            val ans = JOptionPane.showConfirmDialog(
                null,
                "File already exists:\n${dest.absolutePath}\nOverwrite?",
                "Confirm overwrite",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE,
            )
            if (ans != JOptionPane.YES_OPTION) return null
        }
        return dest
    }
}

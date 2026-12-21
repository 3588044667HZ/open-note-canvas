package com.opennote.canvas.ui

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryFolder

/** Target of a move operation (folder or file). */
sealed interface CloudMoveTarget {
    data class Folder(val folder: LibraryFolder) : CloudMoveTarget
    data class File(val file: LibraryFile) : CloudMoveTarget

    val displayName: String
        get() = when (this) {
            is Folder -> folder.name
            is File -> file.name
        }
}

/** Single-input dialog (new folder / rename; [suffix] shows the fixed file extension). */
@Composable
fun CloudTextInputDialog(
    title: String,
    label: String,
    initialValue: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    suffix: String? = null,
    confirmLabel: String = "OK",
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(label) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (value.isNotBlank()) onConfirm(value)
                    }),
                )
                if (!suffix.isNullOrEmpty()) {
                    Text(
                        text = suffix,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value) },
                enabled = value.isNotBlank(),
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** Move target picker: root + all active folders (folder itself and descendants excluded). */
@Composable
fun CloudMoveDialog(
    target: CloudMoveTarget,
    allFolders: List<LibraryFolder>,
    loading: Boolean,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
) {
    val currentParentId = when (target) {
        is CloudMoveTarget.Folder -> target.folder.parentId
        is CloudMoveTarget.File -> target.file.folderId
    }
    val excludedIds = remember(target, allFolders) {
        when (target) {
            is CloudMoveTarget.File -> emptySet()
            is CloudMoveTarget.Folder -> descendantsIncludingSelf(target.folder.id, allFolders)
        }
    }
    val pathLabels = remember(allFolders) { buildFolderPathLabels(allFolders) }
    val candidates = remember(allFolders, excludedIds, pathLabels) {
        allFolders
            .filter { it.id !in excludedIds }
            .sortedBy { pathLabels[it.id] ?: it.name }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = target.displayName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Loading folders...", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    ) {
                        item(key = "__root__") {
                            CloudMoveTargetRow(
                                name = "Root",
                                selected = currentParentId == null,
                                onClick = { onSelect(null) },
                            )
                        }
                        items(candidates, key = { it.id }) { folder ->
                            CloudMoveTargetRow(
                                name = pathLabels[folder.id] ?: folder.name,
                                selected = currentParentId == folder.id,
                                onClick = { onSelect(folder.id) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun CloudMoveTargetRow(name: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent,
            )
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = ">",
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Text(
                text = "Current",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** Confirmation dialog (move to trash / permanent delete / empty trash / replace upload). */
@Composable
fun CloudConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    destructive: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = confirmLabel,
                    color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** Folder id -> "A / B / C" path label. */
internal fun buildFolderPathLabels(folders: List<LibraryFolder>): Map<String, String> {
    val byId = folders.associateBy { it.id }
    val cache = HashMap<String, String>()
    for (folder in folders) {
        if (cache.containsKey(folder.id)) continue
        val names = ArrayList<String>()
        val seen = HashSet<String>()
        var cur: String? = folder.id
        while (cur != null && seen.add(cur)) {
            val f = byId[cur] ?: break
            names.add(f.name)
            cur = f.parentId
        }
        cache[folder.id] = names.reversed().joinToString(" / ").ifEmpty { "/" }
    }
    return cache
}

/** self + descendant folder ids (used to exclude invalid move targets; server still validates). */
private fun descendantsIncludingSelf(rootId: String, folders: List<LibraryFolder>): Set<String> {
    val children = folders.groupBy { it.parentId }
    val result = HashSet<String>()
    val queue = ArrayDeque<String>()
    queue.add(rootId)
    while (queue.isNotEmpty()) {
        val cur = queue.removeFirst()
        if (!result.add(cur)) continue
        children[cur]?.forEach { queue.add(it.id) }
    }
    return result
}

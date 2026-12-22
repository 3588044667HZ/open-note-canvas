package ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.parseHexColor
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

data class PromptSpec(
    val title: String,
    val label: String,
    val initial: String = "",
    val confirmLabel: String = "OK",
    val onConfirm: (String) -> Unit,
)

data class ConfirmSpec(
    val title: String,
    val text: String,
    val confirmLabel: String = "Delete",
    val onConfirm: () -> Unit,
)

@Composable
fun TextPromptDialog(spec: PromptSpec, onDismiss: () -> Unit) {
    var text by remember(spec) { mutableStateOf(spec.initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(spec.title, fontWeight = FontWeight.SemiBold) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(spec.label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                spec.onConfirm(text)
                onDismiss()
            }) { Text(spec.confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun ConfirmDialog(spec: ConfirmSpec, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(spec.title, fontWeight = FontWeight.SemiBold) },
        text = { Text(spec.text) },
        confirmButton = {
            TextButton(onClick = {
                spec.onConfirm()
                onDismiss()
            }) { Text(spec.confirmLabel, color = DangerRed) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun ToolbarButton(
    label: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    accent: Boolean = false,
    icon: String? = null,
    contentDescription: String = label,
    onClick: () -> Unit,
) {
    val bg = when {
        selected -> InkBlue
        else -> Color.White
    }
    val fg = when {
        !enabled -> Color(0xFF94A3B8)
        selected -> Color.White
        accent -> InkBlue
        else -> InkSlate
    }
    Box(
        modifier = Modifier
            .padding(end = 6.dp)
            .background(bg, RoundedCornerShape(6.dp))
            .then(
                if (selected) Modifier else Modifier.background(Color.White, RoundedCornerShape(6.dp))
            )
            .then(
                if (contentDescription.isNotBlank()) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                }
            )
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = if (label.isBlank()) 7.dp else 10.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (icon != null) {
                BiIcon(icon = icon, contentDescription = null, tint = fg, size = 15.sp)
            }
            if (label.isNotBlank()) {
                Text(label, color = fg, style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
fun ColorSwatch(hex: String, selected: Boolean, onClick: () -> Unit) {
    val color = parseHexColor(hex)
    Box(
        modifier = Modifier
            .padding(end = 6.dp)
            .background(if (selected) InkBlue else Color.Transparent, RoundedCornerShape(6.dp))
            .padding(3.dp)
            .background(color, RoundedCornerShape(4.dp))
            .clickable { onClick() }
            .padding(9.dp),
    )
}

@Composable
fun MessageBanner(message: String?, onDismiss: () -> Unit) {
    if (message.isNullOrBlank()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFFE0F2FE))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(message, modifier = Modifier.weight(1f), color = Color(0xFF075985), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = onDismiss) { Text("Dismiss") }
    }
}

@Composable
fun StatusChip(text: String, color: Color = InkSlate, bg: Color = Color(0xFFF1F5F9)) {
    Box(
        modifier = Modifier
            .padding(end = 6.dp)
            .background(bg, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text, color = color, style = MaterialTheme.typography.labelSmall)
    }
}

object FilePick {
    private fun startDir(): File? {
        val downloads = File(System.getProperty("user.home"), "Downloads")
        return if (downloads.isDirectory) downloads else null
    }

    fun openFile(title: String, extensions: List<String>? = null): File? {
        val chooser = JFileChooser()
        chooser.dialogTitle = title
        startDir()?.let { chooser.currentDirectory = it }
        if (!extensions.isNullOrEmpty()) {
            chooser.fileFilter = FileNameExtensionFilter("${extensions.joinToString(", ") { it.uppercase() }} files", *extensions.toTypedArray())
        }
        val result = chooser.showOpenDialog(null)
        return if (result == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }

    fun saveFile(title: String, defaultName: String, extensions: List<String>? = null): File? {
        val chooser = JFileChooser()
        chooser.dialogTitle = title
        val dir = startDir()
        chooser.selectedFile = if (dir != null) File(dir, defaultName) else File(defaultName)
        if (!extensions.isNullOrEmpty()) {
            chooser.fileFilter = FileNameExtensionFilter("${extensions.joinToString(", ") { it.uppercase() }} files", *extensions.toTypedArray())
        }
        val result = chooser.showSaveDialog(null)
        if (result != JFileChooser.APPROVE_OPTION) return null
        var file = chooser.selectedFile
        if (!extensions.isNullOrEmpty() && extensions.none { file.name.lowercase().endsWith("." + it.lowercase()) }) {
            file = File(file.parentFile, file.name + "." + extensions.first())
        }
        return file
    }
}

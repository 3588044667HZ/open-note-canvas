package com.opennote.canvas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opennote.canvas.AppState
import com.opennote.canvas.PdfImport
import com.opennote.canvas.TextRequest
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.data.TextPayload

@Composable
fun AppRoot(app: AppState) {
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(app.message) {
        val m = app.message ?: return@LaunchedEffect
        snackbar.showSnackbar(m, duration = SnackbarDuration.Short)
        app.consumeMessage()
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .displayCutoutPadding(),
        ) {
            when {
                !app.paired -> PairScreen(app)
                app.currentPage != null && app.openPageId != null -> EditorScreen(app)
                else -> LibraryScreen(app)
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 6.dp),
        )

        app.pendingText?.let { req ->
            TextEntryDialog(
                req = req,
                onDismiss = { app.pendingText = null },
                onConfirm = { text, style ->
                    app.pendingText = null
                    app.confirmText(req, text, style)
                },
            )
        }

        app.pendingPdf?.let { pdf -> PdfImportDialog(pdf, app) }

        val alertTitle = app.alertTitle
        if (alertTitle != null) {
            AlertDialog(
                onDismissRequest = { app.dismissAlert() },
                title = { Text(alertTitle) },
                text = {
                    Text(
                        text = app.alertBody ?: "",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                },
                confirmButton = {
                    TextButton(onClick = { app.dismissAlert() }) { Text("OK") }
                },
            )
        }
    }
}

@Composable
fun PairScreen(app: AppState) {
    var url by remember { mutableStateOf(app.baseUrl) }
    var name by remember { mutableStateOf(app.deviceName) }
    var code by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Open Note Canvas",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "Pair this device with your canvas sync server",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Server URL") },
                    placeholder = { Text("http://10.0.2.2:5000") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !app.pairing,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Device name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !app.pairing,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("Pair code") },
                    placeholder = { Text("ABCD-EFGH") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !app.pairing,
                )
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { app.pair(url, code, name) },
                        enabled = !app.pairing && url.isNotBlank() && code.isNotBlank(),
                    ) {
                        Text(if (app.pairing) "Pairing..." else "Pair device")
                    }
                    if (app.pairing) {
                        Spacer(Modifier.width(12.dp))
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }
                val err = app.pairError
                if (err != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Ask the server admin for a pair code (POST /api/admin/devices/pair-code).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun TextEntryDialog(
    req: TextRequest,
    onDismiss: () -> Unit,
    onConfirm: (String, TextPayload) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var style by remember { mutableStateOf(TextPayload()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (req.kind == ObjectKind.STICKY) "New sticky note" else "New text") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (req.kind != ObjectKind.STICKY) {
                    TextStyleControls(style = style, onChange = { style = it })
                    Spacer(Modifier.height(6.dp))
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Content") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text, style) }, enabled = text.isNotBlank()) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun PdfImportDialog(pdf: PdfImport, app: AppState) {
    var index by remember(pdf.file.absolutePath) { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = { app.pendingPdf = null },
        title = { Text("Insert PDF as page background") },
        text = {
            Column {
                Text("Pages in document: ${pdf.pageCount}")
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { if (index > 0) index-- }, enabled = index > 0) { Text("Prev") }
                    Text(
                        text = "Page ${index + 1} / ${pdf.pageCount}",
                        modifier = Modifier.padding(horizontal = 8.dp),
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(onClick = { if (index < pdf.pageCount - 1) index++ }, enabled = index < pdf.pageCount - 1) { Text("Next") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { app.confirmPdfImport(index) }) { Text("Use page ${index + 1}") }
        },
        dismissButton = { TextButton(onClick = { app.pendingPdf = null }) { Text("Cancel") } },
    )
}

@Composable
fun TextInputDialog(
    title: String,
    label: String,
    initial: String = "",
    confirmLabel: String = "Save",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = value.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String = "Delete",
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirmLabel, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

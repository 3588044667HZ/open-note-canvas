package com.opennote.canvas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.library.CloudLibraryState
import com.opennote.canvas.library.CloudTextPreview
import com.opennote.canvas.library.MarkdownEdit
import com.opennote.canvas.library.MarkdownEditorMode
import com.opennote.canvas.library.MarkdownEditorPhase
import com.opennote.canvas.library.MarkdownEditorState
import com.opennote.canvas.library.MarkdownEditorUiState
import com.opennote.canvas.library.MarkdownOutline
import com.opennote.canvas.library.MarkdownTool
import com.opennote.canvas.library.OutlineEntry
import com.opennote.canvas.library.PreviewFullscreen
import com.opennote.canvas.library.toLibraryMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val EditorFullscreenControlBackground = Color(0xD9101418)

private enum class MarkdownEditorDialog { UNSAVED, CONFLICT, RELOAD_CONFIRM }

/**
 * Full-screen Markdown editor overlay (replaces the old read-only MD preview overlay).
 * Top bar: Back / file name / dirty marker / Edit-Preview toggle / Save / Fullscreen.
 * Edit mode: horizontally scrollable formatting toolbar + scrollable monospace BasicTextField
 * (selection/copy/paste). Preview mode: live CloudMarkdownView of the current draft.
 * Fullscreen reuses PreviewFullscreen/PreviewSystemBars and keeps minimal floating Exit + mode +
 * Save controls; Back exits fullscreen first, then confirms unsaved changes (Save / Don't save /
 * Cancel). Draft text, selection, mode and scroll states survive mode/fullscreen switches.
 */
@Composable
fun MarkdownEditorOverlay(
    file: LibraryFile,
    state: CloudLibraryState,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val editor = remember(file.id) {
        MarkdownEditorState(initialFile = file, backend = state.markdownBackend())
    }
    LaunchedEffect(editor) { editor.load() }
    DisposableEffect(editor) {
        onDispose {
            editor.dispose()
            restoreActivitySystemBars(activity)
        }
    }
    val editScroll = rememberScrollState()
    val previewListState = rememberLazyListState()
    val editorFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val editLineHeightPx = with(density) { 20.sp.toPx() }
    val editTopPaddingPx = with(density) { 10.dp.toPx() }
    var dialog by remember { mutableStateOf<MarkdownEditorDialog?>(null) }
    var outlineOpen by remember(file.id) { mutableStateOf(false) }
    var previewScrollNonce by remember(file.id) { mutableIntStateOf(0) }
    var previewScrollRequest by remember(file.id) { mutableStateOf<MarkdownScrollRequest?>(null) }
    val ui = editor.ui
    val outlineEntries = remember(outlineOpen, editor.text) {
        if (outlineOpen) MarkdownOutline.parse(editor.text) else emptyList()
    }

    val closeEditor: () -> Unit = {
        restoreActivitySystemBars(activity)
        onClose()
    }
    val requestBack: () -> Unit = {
        if (outlineOpen) {
            outlineOpen = false
        } else if (dialog != null) {
            dialog = null
        } else {
            val st = editor.ui
            when {
                st.fullscreen -> editor.setFullscreen(false)
                editor.dirty -> dialog = MarkdownEditorDialog.UNSAVED
                else -> closeEditor()
            }
        }
    }
    val selectOutlineEntry: (OutlineEntry) -> Unit = { entry ->
        val headingIndex = outlineEntries.indexOfFirst { it.id == entry.id }
        val mode = ui.mode
        val phase = ui.phase
        outlineOpen = false
        if (mode == MarkdownEditorMode.EDIT && phase == MarkdownEditorPhase.READY) {
            val text = editor.text
            val offset = (entry.offset ?: 0).coerceIn(0, text.length)
            editor.onTextChange(TextFieldValue(text, selection = TextRange(offset)))
            runCatching { editorFocus.requestFocus() }
            val line = entry.line ?: 0
            scope.launch {
                val target = ((line - 1).coerceAtLeast(0) * editLineHeightPx + editTopPaddingPx).toInt()
                editScroll.animateScrollTo(target.coerceIn(0, editScroll.maxValue))
            }
        } else if (mode == MarkdownEditorMode.PREVIEW && headingIndex >= 0) {
            previewScrollNonce++
            previewScrollRequest = MarkdownScrollRequest(headingIndex = headingIndex, nonce = previewScrollNonce)
        }
    }

    LaunchedEffect(ui.conflict) {
        if (ui.conflict) dialog = MarkdownEditorDialog.CONFLICT
    }

    Dialog(
        onDismissRequest = { requestBack() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogView = LocalView.current
        val dialogActivity = remember(dialogView, activity) {
            dialogView.context.findActivity() ?: activity
        }
        BackHandler(enabled = true) { requestBack() }
        DisposableEffect(ui.fullscreen, dialogView, dialogActivity) {
            val controllers = collectSystemBarControllers(dialogView, dialogActivity)
            applySystemBars(controllers, ui.fullscreen)
            onDispose { restoreSystemBars(controllers) }
        }
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Box(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (PreviewFullscreen.contentHasSystemBarPadding(ui.fullscreen)) {
                                Modifier.statusBarsPadding().navigationBarsPadding()
                            } else {
                                Modifier
                            },
                        )
                        .imePadding(),
                ) {
                    if (PreviewFullscreen.topBarVisible(ui.fullscreen)) {
                        MarkdownEditorTopBar(
                            editor = editor,
                            ui = ui,
                            onBack = { requestBack() },
                            onFullscreen = { editor.setFullscreen(true) },
                            onOutline = { outlineOpen = true },
                        )
                    } else {
                        Spacer(Modifier.fillMaxWidth().statusBarsPadding().height(52.dp))
                    }
                    if (ui.phase == MarkdownEditorPhase.READY) {
                        if (ui.conflict) {
                            EditorConflictBanner(
                                reloading = ui.reloading,
                                onReload = { dialog = MarkdownEditorDialog.RELOAD_CONFIRM },
                            )
                        }
                        ui.error?.let { message ->
                            EditorErrorBanner(
                                text = message,
                                onRetry = if (!ui.saving) ({ editor.save() }) else null,
                            )
                        }
                    }
                    MarkdownEditorBody(
                        editor = editor,
                        ui = ui,
                        state = state,
                        editScroll = editScroll,
                        previewListState = previewListState,
                        editorFocus = editorFocus,
                        previewScrollRequest = previewScrollRequest,
                        onPreviewScrollHandled = { previewScrollRequest = null },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
                if (PreviewFullscreen.floatingControlsVisible(ui.fullscreen)) {
                    MarkdownFullscreenControls(
                        editor = editor,
                        ui = ui,
                        onOutline = { outlineOpen = true },
                    )
                }
                if (outlineOpen) {
                    DocumentOutlineDrawer(
                        entries = outlineEntries,
                        loading = ui.phase == MarkdownEditorPhase.LOADING,
                        onDismiss = { outlineOpen = false },
                        onSelect = selectOutlineEntry,
                    )
                }
            }
        }
    }

    when (dialog) {
        MarkdownEditorDialog.UNSAVED -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("未保存的修改") },
            text = { Text("“${editor.file.name}”有未保存的修改。关闭前要保存吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        dialog = null
                        editor.save(onSuccess = { closeEditor() })
                    },
                    enabled = !editor.saving,
                ) { Text("保存") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { dialog = null }) { Text("取消") }
                    TextButton(
                        onClick = {
                            dialog = null
                            closeEditor()
                        },
                    ) { Text("不保存", color = MaterialTheme.colorScheme.error) }
                }
            },
        )
        MarkdownEditorDialog.CONFLICT -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("保存冲突") },
            text = {
                Text(
                    "${MarkdownEdit.CONFLICT_MESSAGE}。当前草稿已保留，未覆盖服务器内容。" +
                        "可重新加载最新内容（将放弃本地修改），或保留草稿稍后重试保存。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    dialog = MarkdownEditorDialog.RELOAD_CONFIRM
                }) { Text("重新加载最新内容") }
            },
            dismissButton = {
                TextButton(onClick = { dialog = null }) { Text("保留草稿") }
            },
        )
        MarkdownEditorDialog.RELOAD_CONFIRM -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("重新加载最新内容") },
            text = { Text("将放弃本地未保存的修改，并用服务器上的最新版本替换编辑器内容。确定继续？") },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    editor.reloadLatest()
                }) { Text("放弃修改并重新加载", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { dialog = null }) { Text("取消") }
            },
        )
        null -> Unit
    }
}

// ------------------------------------------------------------------ top bar

@Composable
private fun MarkdownEditorTopBar(
    editor: MarkdownEditorState,
    ui: MarkdownEditorUiState,
    onBack: () -> Unit,
    onFullscreen: () -> Unit,
    onOutline: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onBack,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp),
            ) { Text("Back", fontSize = 12.sp, maxLines = 1) }
            Row(
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = ui.file.name.ifBlank { "Markdown" },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (editor.dirty) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "● 未保存",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                    )
                }
            }
            TextButton(
                onClick = { editor.save() },
                enabled = ui.ready && !ui.saving,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp),
            ) { Text(if (ui.saving) "Saving…" else "Save", fontSize = 12.sp, maxLines = 1) }
            TextButton(
                onClick = onFullscreen,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp),
            ) { Text("Fullscreen", fontSize = 11.sp, maxLines = 1) }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditorModeTab(
                label = "Edit",
                selected = ui.mode == MarkdownEditorMode.EDIT,
                enabled = ui.ready,
            ) { editor.setMode(MarkdownEditorMode.EDIT) }
            Spacer(Modifier.width(4.dp))
            EditorModeTab(
                label = "Preview",
                selected = ui.mode == MarkdownEditorMode.PREVIEW,
                enabled = ui.ready,
            ) { editor.setMode(MarkdownEditorMode.PREVIEW) }
            Spacer(Modifier.width(4.dp))
            TextButton(
                onClick = onOutline,
                enabled = ui.ready,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
            ) {
                BiIcon(Bi.LIST_NESTED, contentDescription = "Outline", size = 15.sp)
                Spacer(Modifier.width(3.dp))
                Text("Outline", fontSize = 12.sp, maxLines = 1)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = editorStatusText(ui, editor.dirty, editor.text.length),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun editorStatusText(ui: MarkdownEditorUiState, dirty: Boolean, length: Int): String = when {
    ui.phase == MarkdownEditorPhase.LOADING -> "加载中…"
    ui.phase == MarkdownEditorPhase.TOO_LARGE -> "文件过大（只读）"
    ui.phase == MarkdownEditorPhase.ERROR -> "加载失败"
    ui.reloading -> "重新加载中…"
    ui.saving -> "保存中…"
    dirty -> "未保存 · $length 字符"
    else -> "${ui.message ?: "已保存"} · $length 字符"
}

@Composable
private fun EditorModeTab(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val background = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val foreground = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    TextButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = foreground, containerColor = background),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
        modifier = Modifier.height(30.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

// ------------------------------------------------------- fullscreen controls

@Composable
private fun MarkdownFullscreenControls(
    editor: MarkdownEditorState,
    ui: MarkdownEditorUiState,
    onOutline: () -> Unit,
) {
    val controlColors = ButtonDefaults.textButtonColors(
        contentColor = Color.White,
        disabledContentColor = Color.White.copy(alpha = 0.38f),
    )
    Box(Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(8.dp),
            shape = RoundedCornerShape(20.dp),
            color = EditorFullscreenControlBackground,
            contentColor = Color.White,
            tonalElevation = 0.dp,
            shadowElevation = 2.dp,
        ) {
            TextButton(
                onClick = { editor.setFullscreen(false) },
                colors = controlColors,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp),
            ) { Text("Exit fullscreen", fontSize = 12.sp, maxLines = 1) }
        }
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(8.dp),
            shape = RoundedCornerShape(20.dp),
            color = EditorFullscreenControlBackground,
            contentColor = Color.White,
            tonalElevation = 0.dp,
            shadowElevation = 2.dp,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                if (editor.dirty) {
                    Text(
                        text = "●",
                        color = Color(0xFFFFB300),
                        fontSize = 11.sp,
                        modifier = Modifier.padding(start = 6.dp, end = 2.dp),
                    )
                }
                TextButton(
                    onClick = { editor.setMode(MarkdownEditorMode.EDIT) },
                    enabled = ui.ready,
                    colors = controlColors,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text(
                        "Edit",
                        fontSize = 12.sp,
                        maxLines = 1,
                        color = if (ui.mode == MarkdownEditorMode.EDIT) Color.White else Color.White.copy(alpha = 0.55f),
                        fontWeight = if (ui.mode == MarkdownEditorMode.EDIT) FontWeight.Bold else FontWeight.Normal,
                    )
                }
                TextButton(
                    onClick = { editor.setMode(MarkdownEditorMode.PREVIEW) },
                    enabled = ui.ready,
                    colors = controlColors,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text(
                        "Preview",
                        fontSize = 12.sp,
                        maxLines = 1,
                        color = if (ui.mode == MarkdownEditorMode.PREVIEW) Color.White else Color.White.copy(alpha = 0.55f),
                        fontWeight = if (ui.mode == MarkdownEditorMode.PREVIEW) FontWeight.Bold else FontWeight.Normal,
                    )
                }
                TextButton(
                    onClick = { editor.save() },
                    enabled = ui.ready && !ui.saving,
                    colors = controlColors,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) { Text(if (ui.saving) "Saving…" else "Save", fontSize = 12.sp, maxLines = 1) }
                TextButton(
                    onClick = onOutline,
                    enabled = ui.ready,
                    colors = controlColors,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    BiIcon(
                        icon = Bi.LIST_NESTED,
                        contentDescription = "Outline",
                        tint = if (ui.ready) Color.White else Color.White.copy(alpha = 0.38f),
                        size = 15.sp,
                    )
                    Spacer(Modifier.width(3.dp))
                    Text("Outline", fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}

// ------------------------------------------------------------------- banners

@Composable
private fun EditorConflictBanner(reloading: Boolean, onReload: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${MarkdownEdit.CONFLICT_MESSAGE}。草稿已保留，未覆盖服务器内容。",
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onReload,
                enabled = !reloading,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
            ) { Text(if (reloading) "重新加载中…" else "重新加载最新", fontSize = 12.sp, maxLines = 1) }
        }
    }
}

@Composable
private fun EditorErrorBanner(text: String, onRetry: (() -> Unit)?) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (onRetry != null) {
                TextButton(
                    onClick = onRetry,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp),
                ) { Text("重试", fontSize = 12.sp, maxLines = 1) }
            }
        }
    }
}

// ---------------------------------------------------------------------- body

@Composable
private fun MarkdownEditorBody(
    editor: MarkdownEditorState,
    ui: MarkdownEditorUiState,
    state: CloudLibraryState,
    editScroll: androidx.compose.foundation.ScrollState,
    previewListState: LazyListState,
    editorFocus: FocusRequester,
    previewScrollRequest: MarkdownScrollRequest?,
    onPreviewScrollHandled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val attachmentResolver = remember(state) {
        MarkdownAttachmentResolver { src -> state.resolveMarkdownAttachment(src) }
    }
    Box(modifier) {
        when (ui.phase) {
            MarkdownEditorPhase.LOADING -> CloudLoadingBox(
                Modifier.fillMaxSize(),
                hint = "Loading document...",
            )
            MarkdownEditorPhase.ERROR -> CloudErrorBox(
                Modifier.fillMaxSize(),
                ui.loadError ?: "Failed to load document",
            ) { editor.load() }
            MarkdownEditorPhase.TOO_LARGE -> MarkdownTooLargeView(
                file = ui.file,
                state = state,
                onDownload = { state.download(ui.file) },
                modifier = Modifier.fillMaxSize(),
            )
            MarkdownEditorPhase.READY -> when (ui.mode) {
                MarkdownEditorMode.EDIT -> Column(Modifier.fillMaxSize()) {
                    MarkdownFormatToolbar(enabled = ui.ready) { tool -> editor.applyTool(tool) }
                    HorizontalDivider()
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surface)
                            .verticalScroll(editScroll)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        BasicTextField(
                            value = editor.value,
                            onValueChange = { editor.onTextChange(it) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 320.dp)
                                .focusRequester(editorFocus),
                            textStyle = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
                MarkdownEditorMode.PREVIEW -> CloudMarkdownView(
                    markdown = editor.text,
                    modifier = Modifier.fillMaxSize(),
                    state = previewListState,
                    scrollRequest = previewScrollRequest,
                    onScrollRequestHandled = onPreviewScrollHandled,
                    attachmentResolver = attachmentResolver,
                )
            }
        }
    }
}

@Composable
private fun MarkdownFormatToolbar(enabled: Boolean, onTool: (MarkdownTool) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        MarkdownTool.entries.forEach { tool ->
            TextButton(
                onClick = { onTool(tool) },
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp),
                modifier = Modifier.height(32.dp).widthIn(min = 32.dp),
            ) {
                Text(tool.label, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

// ------------------------------------------------------- oversized fallback

private sealed interface ReadOnlyPreviewLoad {
    data object Loading : ReadOnlyPreviewLoad
    data class Success(val data: CloudTextPreview) : ReadOnlyPreviewLoad
    data class Error(val message: String) : ReadOnlyPreviewLoad
}

/**
 * File is larger than MAX_MD_EDIT_BYTES: never loaded into the editor. Offers Download and a
 * read-only degraded preview that streams only the first 4MB (existing CloudMarkdownView).
 */
@Composable
private fun MarkdownTooLargeView(
    file: LibraryFile,
    state: CloudLibraryState,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var readOnly by remember(file.id) { mutableStateOf(false) }
    if (!readOnly) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(20.dp),
            ) {
                Text(
                    text = MarkdownEdit.TOO_LARGE_MESSAGE,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onDownload) { Text("Download") }
                    TextButton(onClick = { readOnly = true }) { Text("只读预览") }
                }
            }
        }
        return
    }
    var retry by remember(file.id) { mutableIntStateOf(0) }
    var load by remember(file.id) { mutableStateOf<ReadOnlyPreviewLoad>(ReadOnlyPreviewLoad.Loading) }
    LaunchedEffect(file.id, retry) {
        load = ReadOnlyPreviewLoad.Loading
        load = try {
            ReadOnlyPreviewLoad.Success(state.loadTextPreview(file))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ReadOnlyPreviewLoad.Error(e.toLibraryMessage())
        }
    }
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "只读预览（超大文件，仅显示前 4MB）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { readOnly = false },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
            ) { Text("返回", fontSize = 12.sp) }
            TextButton(
                onClick = onDownload,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
            ) { Text("Download", fontSize = 12.sp) }
        }
        when (val s = load) {
            ReadOnlyPreviewLoad.Loading -> CloudLoadingBox(
                Modifier.weight(1f).fillMaxWidth(),
                hint = "Loading document...",
            )
            is ReadOnlyPreviewLoad.Error -> CloudErrorBox(
                Modifier.weight(1f).fillMaxWidth(),
                s.message,
            ) { retry++ }
            is ReadOnlyPreviewLoad.Success -> CloudMarkdownView(
                markdown = s.data.text,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                truncated = s.data.truncated,
                attachmentResolver = MarkdownAttachmentResolver { src ->
                    state.resolveMarkdownAttachment(src)
                },
            )
        }
    }
}

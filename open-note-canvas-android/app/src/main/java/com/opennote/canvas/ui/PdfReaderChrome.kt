package com.opennote.canvas.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opennote.canvas.library.PdfAnnotationPalette
import com.opennote.canvas.library.PdfReaderState
import com.opennote.canvas.library.PdfReaderTool
import com.opennote.canvas.library.PdfReaderUiState
import com.opennote.canvas.library.PdfStrokeWidths
import com.opennote.canvas.library.PdfZoom
import kotlin.math.abs

private val BookmarkGold = Color(0xFFFFD54F)
private val ReaderToolbarTools = listOf(
    PdfReaderTool.HIGHLIGHT,
    PdfReaderTool.PEN,
    PdfReaderTool.UNDERLINE,
    PdfReaderTool.STRIKEOUT,
    PdfReaderTool.NOTE,
    PdfReaderTool.ERASER,
)

/**
 * Compact colored app bar inspired by mainstream tablet note apps: navigation and page actions on
 * the left, reading/annotation mode on the right, secondary actions in the overflow menu.
 */
@Composable
internal fun ReaderTopBar(
    reader: PdfReaderState,
    ui: PdfReaderUiState,
    onClose: () -> Unit,
    onDownload: () -> Unit,
    onOpenAsCanvasNote: (() -> Unit)? = null,
    pdfImporting: Boolean = false,
    onFullscreen: () -> Unit = {},
    onOutline: () -> Unit = {},
    onEdit: () -> Unit = {},
    onPages: () -> Unit = {},
    onAnnotations: () -> Unit = {},
) {
    val bookmarked = ui.annotations.any {
        it.kind == com.opennote.canvas.core.AnnotationKinds.BOOKMARK && it.pageIndex == ui.pageIndex
    }
    val ready = !ui.loading && ui.error == null && ui.pageCount > 0
    val bookmarkEnabled = ready && !ui.bookmarkBusy && !ui.shaMismatch &&
        ui.annotationsLoaded && !ui.annotationsLoading
    val editingEnabled = ready && reader.sourcePdfFile() != null && !ui.exporting
    var menuOpen by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        tonalElevation = 2.dp,
        shadowElevation = 2.dp,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().statusBarsPadding()) {
            val wide = maxWidth >= 470.dp
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReaderTopIconButton(Bi.ARROW_LEFT, "Close", onClose)
                ReaderTopIconButton(Bi.GRID, "Page thumbnails", onPages, enabled = ready)
                ReaderTopIconButton(
                    icon = if (bookmarked) Bi.BOOKMARK_FILL else Bi.BOOKMARK,
                    description = if (bookmarked) "Remove bookmark" else "Bookmark",
                    onClick = { reader.toggleBookmark(ui.pageIndex) },
                    enabled = bookmarkEnabled,
                    isSelected = bookmarked,
                    selectedTint = BookmarkGold,
                )
                ReaderTopIconButton(Bi.PENCIL_SQUARE, "Edit pages", onEdit, enabled = editingEnabled)
                if (wide) {
                    Text(
                        text = reader.file.name,
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 6.dp),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                ReaderTopIconButton(
                    icon = Bi.EYE,
                    description = "Reading mode",
                    onClick = { reader.setTool(PdfReaderTool.PAN) },
                    enabled = ready,
                    isSelected = ui.tool == PdfReaderTool.PAN,
                )
                ReaderTopIconButton(
                    icon = Bi.PEN_FILL,
                    description = "Annotate",
                    onClick = { reader.setTool(ui.lastTool) },
                    enabled = ready,
                    isSelected = ui.tool != PdfReaderTool.PAN,
                )
                ReaderTopIconButton(Bi.FULLSCREEN, "Fullscreen", onFullscreen, enabled = ready)
                Box {
                    ReaderTopIconButton(
                        icon = Bi.THREE_DOTS_VERTICAL,
                        description = "More actions",
                        onClick = { menuOpen = true },
                    )
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        containerColor = MaterialTheme.colorScheme.surface,
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = reader.file.name,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 240.dp),
                                )
                            },
                            onClick = {},
                            enabled = false,
                        )
                        HorizontalDivider()
                        ReaderMenuItem(Bi.STICKY_FILL, "Annotations (${ui.annotations.size})") {
                            menuOpen = false
                            onAnnotations()
                        }
                        ReaderMenuItem(Bi.GRID, "Page thumbnails", enabled = ready) {
                            menuOpen = false
                            onPages()
                        }
                        ReaderMenuItem(Bi.LIST_NESTED, "Outline", enabled = ready) {
                            menuOpen = false
                            onOutline()
                        }
                        ReaderMenuItem(Bi.PENCIL_SQUARE, "Edit pages", enabled = editingEnabled) {
                            menuOpen = false
                            onEdit()
                        }
                        HorizontalDivider()
                        ReaderMenuItem(
                            icon = Bi.FILE_EARMARK_PDF,
                            label = if (ui.exporting) "Exporting..." else "Export annotated PDF",
                            enabled = ready && !ui.exporting,
                        ) {
                            menuOpen = false
                            reader.exportAnnotatedPdf()
                        }
                        if (onOpenAsCanvasNote != null) {
                            ReaderMenuItem(
                                icon = Bi.JOURNAL_TEXT,
                                label = if (pdfImporting) "Importing..." else "Open as note",
                                enabled = ready && !pdfImporting,
                            ) {
                                menuOpen = false
                                onOpenAsCanvasNote()
                            }
                        }
                        ReaderMenuItem(Bi.DOWNLOAD, "Download original") {
                            menuOpen = false
                            onDownload()
                        }
                        HorizontalDivider()
                        ReaderMenuItem(
                            icon = Bi.ZOOM_IN,
                            label = "Zoom in (${PdfZoom.percent(ui.zoom)}%)",
                            enabled = ready && ui.zoom < PdfZoom.MAX - 1e-4f,
                        ) { reader.zoomIn() }
                        ReaderMenuItem(
                            icon = Bi.ZOOM_OUT,
                            label = "Zoom out",
                            enabled = ready && ui.zoom > PdfZoom.MIN + 1e-4f,
                        ) { reader.zoomOut() }
                        ReaderMenuItem(
                            icon = Bi.ARROWS_ANGLE_CONTRACT,
                            label = "Fit page",
                            enabled = ready && (ui.zoom > PdfZoom.MIN + 1e-4f || ui.panX != 0f || ui.panY != 0f),
                        ) {
                            menuOpen = false
                            reader.resetZoom()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderMenuItem(
    icon: String,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label, fontSize = 13.sp) },
        leadingIcon = { BiIcon(icon, contentDescription = null, size = 17.sp) },
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun ReaderTopIconButton(
    icon: String,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    isSelected: Boolean = false,
    selectedTint: Color? = null,
) {
    val contentColor = LocalContentColor.current
    val tint = when {
        !enabled -> contentColor.copy(alpha = 0.38f)
        isSelected && selectedTint != null -> selectedTint
        else -> contentColor
    }
    val background = if (isSelected && selectedTint == null) contentColor.copy(alpha = 0.16f) else Color.Transparent
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(background)
            .clickable(enabled = enabled) { onClick() }
            .semantics {
                contentDescription = description
                selected = isSelected
            },
        contentAlignment = Alignment.Center,
    ) {
        BiIcon(icon, contentDescription = null, tint = tint, size = 18.sp)
    }
}

/** Single-row horizontally scrollable annotation toolbar: history, tools, colors, stroke width. */
@Composable
internal fun ReaderToolBar(
    reader: PdfReaderState,
    ui: PdfReaderUiState,
    ready: Boolean,
    undoEnabled: Boolean,
    redoEnabled: Boolean,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 1.dp,
        shadowElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            ReaderToolbarIconButton(Bi.ARROW_COUNTERCLOCKWISE, "Undo", undoEnabled) { reader.undo() }
            ReaderToolbarIconButton(Bi.ARROW_CLOCKWISE, "Redo", redoEnabled) { reader.redo() }
            ReaderToolbarDivider()
            for (tool in ReaderToolbarTools) {
                val isSelected = ui.tool == tool
                val tint = if (isSelected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        )
                        .clickable(enabled = ready) { reader.setTool(tool) }
                        .semantics {
                            contentDescription = tool.label
                            selected = isSelected
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    BiIcon(pdfToolIcon(tool), contentDescription = null, tint = tint, size = 17.sp)
                    if (isSelected) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 3.dp)
                                .width(14.dp)
                                .height(2.dp)
                                .background(
                                    Color(PdfAnnotationPalette.parseColor(ui.color)),
                                    RoundedCornerShape(1.dp),
                                ),
                        )
                    }
                }
            }
            ReaderToolbarDivider()
            for (hex in PdfAnnotationPalette.COLORS) {
                ReaderColorSwatch(
                    hex = hex,
                    isSelected = ui.color.equals(hex, ignoreCase = true),
                    enabled = ready,
                ) { reader.setColor(hex) }
            }
            ReaderToolbarDivider()
            for (width in PdfStrokeWidths.PRESETS) {
                ReaderWidthSwatch(
                    width = width,
                    colorHex = ui.color,
                    isSelected = abs(ui.strokeWidth - width) < 0.05f,
                    enabled = ready,
                ) { reader.setStrokeWidth(width) }
            }
        }
    }
}

@Composable
private fun ReaderToolbarIconButton(
    icon: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val tint = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onClick() }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        BiIcon(icon, contentDescription = null, tint = tint, size = 17.sp)
    }
}

@Composable
private fun ReaderToolbarDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 3.dp)
            .width(1.dp)
            .height(22.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    )
}

@Composable
private fun ReaderColorSwatch(
    hex: String,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val color = Color(PdfAnnotationPalette.parseColor(hex))
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled) { onClick() }
            .semantics {
                contentDescription = "Color ${pdfColorName(hex)}"
                selected = isSelected
            },
        contentAlignment = Alignment.Center,
    ) {
        if (isSelected) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape),
            )
        }
        Box(
            modifier = Modifier
                .size(if (isSelected) 19.dp else 22.dp)
                .clip(CircleShape)
                .background(color)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), CircleShape),
        )
    }
}

@Composable
private fun ReaderWidthSwatch(
    width: Float,
    colorHex: String,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val color = Color(PdfAnnotationPalette.parseColor(colorHex))
    val label = PdfStrokeWidths.label(width)
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (isSelected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
            )
            .clickable(enabled = enabled) { onClick() }
            .semantics {
                contentDescription = "Stroke width $label pt"
                selected = isSelected
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp, 14.dp)) {
            val stroke = (width.coerceIn(1f, 6f) * 0.7f).dp.toPx()
            val y = size.height / 2f
            drawLine(
                color = color,
                start = Offset(1.dp.toPx(), y),
                end = Offset(size.width - 1.dp.toPx(), y),
                strokeWidth = stroke.coerceAtLeast(1.dp.toPx()),
                cap = StrokeCap.Round,
            )
        }
    }
}

/** Floating page pill on the page, e.g. `< 213 / 473 >`, tap the number to open page thumbnails. */
@Composable
internal fun PdfPageNavigatorPill(
    ui: PdfReaderUiState,
    ready: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPages: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.height(34.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReaderOverlayIconButton(
                icon = Bi.CHEVRON_LEFT,
                description = "Previous page",
                enabled = ready && ui.pageIndex > 0,
                onClick = onPrev,
                sizeDp = 30,
            )
            Text(
                text = "${ui.pageIndex + 1} / ${ui.pageCount.coerceAtLeast(1)}",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = ready) { onPages() }
                    .padding(horizontal = 5.dp, vertical = 5.dp),
            )
            ReaderOverlayIconButton(
                icon = Bi.CHEVRON_RIGHT,
                description = "Next page",
                enabled = ready && ui.pageIndex < ui.pageCount - 1,
                onClick = onNext,
                sizeDp = 30,
            )
        }
    }
}

/**
 * Collapsible right-edge pen-size palette. The 4 presets echo the reference app's side palette,
 * with a colored pen glyph + numeric PDF stroke width and a collapse button.
 */
@Composable
internal fun PdfWidthPalette(
    ui: PdfReaderUiState,
    expanded: Boolean,
    onToggle: () -> Unit,
    onSelect: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val penColor = Color(PdfAnnotationPalette.parseColor(ui.color))
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 3.dp,
    ) {
        if (!expanded) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clickable { onToggle() }
                    .semantics { contentDescription = "Show pen sizes" },
                contentAlignment = Alignment.Center,
            ) {
                BiIcon(Bi.PEN_FILL, contentDescription = null, tint = penColor, size = 17.sp)
            }
        } else {
            Column(
                modifier = Modifier.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                for (width in PdfStrokeWidths.PRESETS) {
                    val isSelected = abs(ui.strokeWidth - width) < 0.05f
                    val label = PdfStrokeWidths.label(width)
                    Row(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .width(58.dp)
                            .height(34.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            )
                            .clickable { onSelect(width) }
                            .semantics {
                                contentDescription = "Pen size $label pt"
                                selected = isSelected
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        BiIcon(Bi.PEN_FILL, contentDescription = null, tint = penColor, size = 15.sp)
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = label,
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .padding(vertical = 3.dp)
                        .width(36.dp)
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                )
                ReaderOverlayIconButton(
                    icon = Bi.CHEVRON_RIGHT,
                    description = "Collapse pen sizes",
                    enabled = true,
                    onClick = onToggle,
                    sizeDp = 30,
                )
            }
        }
    }
}

@Composable
internal fun PdfZoomPill(
    ui: PdfReaderUiState,
    ready: Boolean,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.height(32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReaderOverlayIconButton(
                icon = Bi.DASH,
                description = "Zoom out",
                enabled = ready && ui.zoom > PdfZoom.MIN + 1e-4f,
                onClick = onZoomOut,
                sizeDp = 28,
            )
            Text(
                text = "${PdfZoom.percent(ui.zoom)}%",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = ready) { onReset() }
                    .padding(horizontal = 4.dp, vertical = 5.dp),
            )
            ReaderOverlayIconButton(
                icon = Bi.PLUS,
                description = "Zoom in",
                enabled = ready && ui.zoom < PdfZoom.MAX - 1e-4f,
                onClick = onZoomIn,
                sizeDp = 28,
            )
        }
    }
}

@Composable
internal fun ReaderHintChip(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        tonalElevation = 0.dp,
        shadowElevation = 2.dp,
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
internal fun ReaderOverlayIconButton(
    icon: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    sizeDp: Int = 32,
) {
    val base = LocalContentColor.current
    val tint = if (enabled) base else base.copy(alpha = 0.32f)
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled) { onClick() }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        BiIcon(icon, contentDescription = null, tint = tint, size = (sizeDp * 0.48f).sp)
    }
}

private fun pdfToolIcon(tool: PdfReaderTool): String = when (tool) {
    PdfReaderTool.HIGHLIGHT -> Bi.HIGHLIGHTER
    PdfReaderTool.PEN -> Bi.PEN_FILL
    PdfReaderTool.UNDERLINE -> Bi.TYPE_UNDERLINE
    PdfReaderTool.STRIKEOUT -> Bi.TYPE_STRIKETHROUGH
    PdfReaderTool.NOTE -> Bi.STICKY_FILL
    PdfReaderTool.ERASER -> Bi.ERASER_FILL
    PdfReaderTool.PAN -> Bi.HAND_INDEX
}

private fun pdfColorName(hex: String): String = when (hex.uppercase()) {
    PdfAnnotationPalette.YELLOW -> "yellow"
    PdfAnnotationPalette.GREEN -> "green"
    PdfAnnotationPalette.BLUE -> "blue"
    PdfAnnotationPalette.PINK -> "pink"
    PdfAnnotationPalette.RED -> "red"
    else -> hex
}

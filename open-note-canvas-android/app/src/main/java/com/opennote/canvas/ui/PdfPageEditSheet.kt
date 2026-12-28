package com.opennote.canvas.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.library.PdfEditPlan
import com.opennote.canvas.library.PdfPageEntry
import com.opennote.canvas.library.toLibraryMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal const val EDIT_THUMBNAIL_CACHE_LIMIT = 36
private const val EDIT_THUMBNAIL_CONCURRENCY = 2
private val EditCardBorder = Color(0xFFD8CFBD)

/**
 * Full-screen overlaid page editor for a PDF in the reader: reorder (move up/down), rotate
 * (left/right, 90-degree steps), delete (keeping at least one page), reset and save as a new
 * Cloud Library copy. The edit plan is pure/immutable ([PdfEditPlan]); thumbnails are lazily
 * rendered from the reader's session and cached in a small LRU keyed by original page index, so
 * reordering/rotating never re-renders and memory stays bounded.
 */
@Composable
internal fun PdfPageEditSheet(
    pageCount: Int,
    originalFileName: String,
    onRenderThumbnail: suspend (originalIndex: Int) -> Bitmap?,
    onSaveCopy: suspend (PdfEditPlan) -> LibraryFile,
    onClose: () -> Unit,
    onSaved: (LibraryFile) -> Unit,
) {
    var plan by remember(pageCount) { mutableStateOf(PdfEditPlan(pageCount)) }
    var saving by remember(pageCount) { mutableStateOf(false) }
    var error by remember(pageCount) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val thumbnails = remember(pageCount) { EditThumbnailCache(EDIT_THUMBNAIL_CACHE_LIMIT) }
    val loadSemaphore = remember(pageCount) { Semaphore(EDIT_THUMBNAIL_CONCURRENCY) }

    BackHandler(enabled = true) {
        if (!saving) onClose()
    }

    fun startSave() {
        if (saving || !plan.isModified || plan.remainingPages <= 0) return
        val snapshot = plan
        saving = true
        error = null
        scope.launch {
            try {
                val created = onSaveCopy(snapshot)
                saving = false
                onSaved(created)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                saving = false
                error = when (e) {
                    is OutOfMemoryError -> "Out of memory"
                    else -> e.toLibraryMessage()
                }
            }
        }
    }

    val loadThumbnail: suspend (Int) -> Unit = { originalIndex ->
        if (thumbnails.get(originalIndex) == null) {
            loadSemaphore.withPermit {
                if (thumbnails.get(originalIndex) == null) {
                    val bmp = try {
                        onRenderThumbnail(originalIndex)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        null
                    }
                    if (bmp != null) thumbnails.put(originalIndex, bmp.asImageBitmap())
                }
            }
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Surface(tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { if (!saving) onClose() },
                            enabled = !saving,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp),
                        ) {
                            BiIcon(Bi.ARROW_LEFT, contentDescription = "Back", size = 15.sp)
                            Spacer(Modifier.width(3.dp))
                            Text("Back", fontSize = 12.sp, maxLines = 1)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                            Text(
                                text = "Edit pages",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${plan.remainingPages} of ${plan.pageCount} pages" +
                                    (if (plan.isModified) " · modified" else "") +
                                    " · $originalFileName",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(
                            onClick = {
                                if (!saving) {
                                    plan = plan.reset()
                                    error = null
                                }
                            },
                            enabled = plan.isModified && !saving,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) { Text("Reset", fontSize = 12.sp, maxLines = 1) }
                        FilledTonalButton(
                            onClick = { startSave() },
                            enabled = plan.isModified && !saving && plan.remainingPages > 0,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) { Text(if (saving) "Saving…" else "Save copy", fontSize = 12.sp, maxLines = 1) }
                    }
                    if (saving) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    error?.let { err ->
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Save failed: $err",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = { startSave() },
                                    enabled = !saving && plan.isModified && plan.remainingPages > 0,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Text(
                                        "Retry",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val columns = when {
                    maxWidth < 340.dp -> 2
                    maxWidth < 600.dp -> 3
                    else -> 4
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(
                        items = plan.pages,
                        key = { _, entry -> entry.originalIndex },
                    ) { index, entry ->
                        PdfEditPageCard(
                            index = index,
                            entry = entry,
                            pageCount = plan.pages.size,
                            saving = saving,
                            image = thumbnails.get(entry.originalIndex),
                            onLoadThumbnail = { loadThumbnail(entry.originalIndex) },
                            onRotateLeft = {
                                if (!saving) plan = plan.rotateLeft(index)
                            },
                            onRotateRight = {
                                if (!saving) plan = plan.rotateRight(index)
                            },
                            onMoveUp = {
                                if (!saving) plan = plan.moveUp(index)
                            },
                            onMoveDown = {
                                if (!saving) plan = plan.moveDown(index)
                            },
                            onDelete = {
                                if (!saving) plan = plan.delete(index)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfEditPageCard(
    index: Int,
    entry: PdfPageEntry,
    pageCount: Int,
    saving: Boolean,
    image: ImageBitmap?,
    onLoadThumbnail: suspend () -> Unit,
    onRotateLeft: () -> Unit,
    onRotateRight: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    LaunchedEffect(entry.originalIndex, image == null) {
        if (image == null) onLoadThumbnail()
    }
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(1.dp, EditCardBorder, shape)
            .padding(5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.White)
                .clipToBounds(),
            contentAlignment = Alignment.Center,
        ) {
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = "Page ${entry.originalIndex + 1} thumbnail",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { rotationZ = entry.rotationDelta.toFloat() },
                )
            } else {
                Text(
                    text = "…",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (entry.rotationDelta != 0) {
                Surface(
                    modifier = Modifier.align(Alignment.TopEnd).padding(3.dp),
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.88f),
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Text(
                        text = "${entry.rotationDelta}°",
                        fontSize = 9.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = "Page ${index + 1}",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "orig. ${entry.originalIndex + 1}",
            style = MaterialTheme.typography.labelSmall,
            fontSize = 9.sp,
            lineHeight = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditIconButton(
                icon = Bi.ARROW_COUNTERCLOCKWISE,
                contentDescription = "Rotate page ${index + 1} left",
                enabled = !saving,
                onClick = onRotateLeft,
            )
            EditIconButton(
                icon = Bi.ARROW_CLOCKWISE,
                contentDescription = "Rotate page ${index + 1} right",
                enabled = !saving,
                onClick = onRotateRight,
            )
            EditIconButton(
                icon = Bi.TRASH,
                contentDescription = "Delete page ${index + 1}",
                enabled = !saving && pageCount > 1,
                onClick = onDelete,
                tint = MaterialTheme.colorScheme.error,
            )
        }
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditIconButton(
                icon = Bi.CHEVRON_UP,
                contentDescription = "Move page ${index + 1} up",
                enabled = !saving && index > 0,
                onClick = onMoveUp,
            )
            EditIconButton(
                icon = Bi.CHEVRON_DOWN,
                contentDescription = "Move page ${index + 1} down",
                enabled = !saving && index < pageCount - 1,
                onClick = onMoveDown,
            )
        }
    }
}

@Composable
private fun EditIconButton(
    icon: String,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val color = if (enabled) tint else tint.copy(alpha = 0.3f)
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        BiIcon(
            icon = icon,
            contentDescription = contentDescription,
            tint = color,
            size = 15.sp,
        )
    }
}

/** Bounded LRU cache of edit thumbnails keyed by original page index (snapshot-state backed). */
private class EditThumbnailCache(private val maxEntries: Int) {
    private val order = object : LinkedHashMap<Int, Unit>(maxEntries, 0.75f, true) {}
    private val state = mutableStateMapOf<Int, ImageBitmap>()

    fun get(key: Int): ImageBitmap? = state[key]

    fun put(key: Int, image: ImageBitmap) {
        order[key] = Unit
        state[key] = image
        while (order.size > maxEntries) {
            val eldest = order.keys.firstOrNull() ?: break
            order.remove(eldest)
            state.remove(eldest)
        }
    }
}

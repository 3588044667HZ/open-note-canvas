package com.opennote.canvas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opennote.canvas.library.OutlineEntry
import com.opennote.canvas.library.OutlineRow
import com.opennote.canvas.library.OutlineTree
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Shared outline drawer overlay: translucent scrim + right-side drawer (~min(82% width, 320dp)),
 * "Outline" header with a close button, a hierarchical tree built from the flat [entries] with
 * per-parent expand/collapse chevrons and a Collapse all / Expand all toggle, loading and
 * "No outline" states. All parents start expanded. Back and scrim taps dismiss it. Compose it
 * last in the preview/reader root Box so it covers the whole preview and intercepts Back first.
 */
@Composable
fun DocumentOutlineDrawer(
    entries: List<OutlineEntry>,
    onDismiss: () -> Unit,
    onSelect: (OutlineEntry) -> Unit,
    modifier: Modifier = Modifier,
    currentId: String? = null,
    loading: Boolean = false,
) {
    BackHandler { onDismiss() }
    val scrimInteraction = remember { MutableInteractionSource() }
    val drawerInteraction = remember { MutableInteractionSource() }
    val tree = remember(entries) { OutlineTree.build(entries) }
    val collapsibleKeys = remember(tree) { OutlineTree.collapsibleKeys(tree) }
    var collapsed by remember(entries) { mutableStateOf(emptySet<String>()) }
    val visibleRows = remember(tree, collapsed) { OutlineTree.flatten(tree, collapsed) }
    val allCollapsed = collapsibleKeys.isNotEmpty() && collapsed.containsAll(collapsibleKeys)
    val currentEntry = remember(entries, currentId) { entries.firstOrNull { it.id == currentId } }
    val listState = rememberLazyListState()
    var scrollRequestId by remember(entries) { mutableStateOf<String?>(null) }
    var scrollRequest by remember(entries) { mutableStateOf(0) }

    // Expand ancestors only when the drawer opens or the current target changes, so a manual
    // collapse (including Collapse all) is never undone by a recomposition.
    LaunchedEffect(currentId, entries) {
        if (currentId != null) {
            collapsed = OutlineTree.expandToCurrent(tree, collapsed, currentId)
            scrollRequestId = currentId
            scrollRequest++
        }
    }

    // Runs after visibleRows reflects the expanded state; leaves two rows of context above.
    LaunchedEffect(scrollRequest, visibleRows) {
        val targetId = scrollRequestId ?: return@LaunchedEffect
        val index = OutlineTree.indexOfEntryId(visibleRows, targetId)
        if (index >= 0) {
            listState.scrollToItem((index - 2).coerceAtLeast(0))
            scrollRequestId = null
        }
    }

    val locateCurrent = {
        val targetId = currentId
        if (targetId != null) {
            collapsed = OutlineTree.expandToCurrent(tree, collapsed, targetId)
            scrollRequestId = targetId
            scrollRequest++
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val drawerWidth = minOf(maxWidth * 0.82f, 320.dp)
        Box(
            Modifier
                .matchParentSize()
                .background(Color.Black.copy(alpha = 0.32f))
                .clickable(
                    interactionSource = scrimInteraction,
                    indication = null,
                    onClickLabel = "Close outline",
                    onClick = onDismiss,
                ),
        )
        Surface(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(drawerWidth)
                .clickable(
                    interactionSource = drawerInteraction,
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Outline",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (currentEntry != null) {
                            Text(
                                text = currentEntry.title,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (currentEntry != null) {
                        TextButton(
                            onClick = locateCurrent,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp),
                        ) {
                            BiIcon(Bi.BOOKMARK, contentDescription = "Locate current", size = 14.sp)
                        }
                    }
                    if (collapsibleKeys.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                collapsed = if (allCollapsed) emptySet() else collapsibleKeys
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp),
                        ) {
                            Text(
                                text = if (allCollapsed) "Expand all" else "Collapse all",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        }
                    }
                    TextButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        BiIcon(Bi.X_LG, contentDescription = "Close outline", size = 16.sp)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                when {
                    entries.isEmpty() && loading -> CloudLoadingBox(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        hint = "Loading outline...",
                    )

                    entries.isEmpty() -> Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "No outline",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }

                    else -> LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        state = listState,
                        contentPadding = PaddingValues(vertical = 6.dp),
                    ) {
                        items(visibleRows, key = { it.key }) { row ->
                            OutlineDrawerRow(
                                row = row,
                                selected = row.entry.id == currentId,
                                onToggle = {
                                    collapsed = if (row.key in collapsed) {
                                        collapsed - row.key
                                    } else {
                                        collapsed + row.key
                                    }
                                },
                                onClick = { onSelect(row.entry) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OutlineDrawerRow(
    row: OutlineRow,
    selected: Boolean,
    onToggle: () -> Unit,
    onClick: () -> Unit,
) {
    val entry = row.entry
    val indentDp = row.depth.coerceIn(0, 12) * 14
    val primary = MaterialTheme.colorScheme.primary
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                else Color.Transparent,
            )
            .clickable(onClick = onClick),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = (6 + indentDp).dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(20.dp)
                    .background(
                        if (selected) primary else Color.Transparent,
                        RoundedCornerShape(2.dp),
                    ),
            )
            Spacer(Modifier.width(5.dp))
            if (row.hasChildren) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clickable(
                            onClickLabel = if (row.collapsed) "Expand ${entry.title}" else "Collapse ${entry.title}",
                            onClick = onToggle,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    BiIcon(
                        icon = if (row.collapsed) Bi.CHEVRON_RIGHT else Bi.CHEVRON_DOWN,
                        contentDescription = if (row.collapsed) "Expand ${entry.title}" else "Collapse ${entry.title}",
                        size = 12.sp,
                        tint = if (selected) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Spacer(Modifier.width(28.dp))
            }
            Text(
                text = entry.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = when {
                    selected -> FontWeight.Bold
                    row.hasChildren -> FontWeight.Medium
                    else -> FontWeight.Normal
                },
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val page = entry.pageIndex
            if (page != null) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${page + 1}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Pure parsing/validation helpers for the Word preview outline bridge protocol:
 * JS posts `onOutline` with `{"items":[{"id":"docx-outline-0","level":1,"title":"..."}]}`.
 */
internal object WordOutlineJson {
    const val MAX_ENTRIES = 500
    const val MAX_TITLE_LENGTH = 300
    private const val MAX_ID_LENGTH = 64
    private const val PREFIX = "docx-outline-"
    private val ID_BODY = Regex("^[A-Za-z0-9_-]+$")
    private val WHITESPACE = Regex("\\s+")

    /** Ids are restricted to a DOM-safe charset so they can be embedded in JS without quoting. */
    fun isSafeId(id: String?): Boolean {
        if (id == null || !id.startsWith(PREFIX)) return false
        val body = id.removePrefix(PREFIX)
        return body.isNotEmpty() && body.length <= MAX_ID_LENGTH && ID_BODY.matches(body)
    }

    /** Builds the evaluateJavascript call for scrolling to a validated outline element id. */
    fun scrollScript(id: String?): String? {
        if (!isSafeId(id)) return null
        return "(function(){try{return !!(window.__docxOutlineScrollTo&&window.__docxOutlineScrollTo('$id'));}" +
            "catch(e){return false;}})();"
    }

    /** Parses the JS `onOutline` JSON payload; malformed entries are skipped, never throws. */
    fun parse(json: String?): List<OutlineEntry> {
        if (json.isNullOrBlank()) return emptyList()
        val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val arr = root["items"] as? JsonArray ?: return emptyList()
        val out = ArrayList<OutlineEntry>(minOf(arr.size, MAX_ENTRIES))
        val seen = HashSet<String>()
        for (el in arr) {
            if (out.size >= MAX_ENTRIES) break
            val obj = el as? JsonObject ?: continue
            val rawId = (obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val id = rawId?.takeIf { isSafeId(it) } ?: continue
            val level = (obj["level"] as? JsonPrimitive)?.content?.trim()?.toIntOrNull()
            if (level == null || level !in 1..6) continue
            val rawTitle = (obj["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
            val title = rawTitle.replace(WHITESPACE, " ").trim()
            if (title.isEmpty()) continue
            if (!seen.add(id)) continue
            out.add(
                OutlineEntry(
                    id = id,
                    title = title.take(MAX_TITLE_LENGTH),
                    level = level,
                ),
            )
        }
        return out
    }
}

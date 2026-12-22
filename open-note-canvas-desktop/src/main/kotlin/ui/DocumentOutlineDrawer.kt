package ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

const val OUTLINE_DRAWER_WIDTH_DP = 320
const val OUTLINE_DRAWER_MAX_INDENT = 7
const val OUTLINE_DRAWER_INDENT_STEP_DP = 16

/**
 * Shared Desktop outline drawer overlay (PDF / Word / Markdown):
 * dimmed scrim + right-side 320dp drawer with "Outline" header, Bootstrap Icon list/close
 * controls and a lazy hierarchical list of entries with expand/collapse chevrons and a compact
 * "Collapse all" / "Expand all" toggle. Empty state is "No outline". Clicking an entry calls
 * [onSelect] (callers jump and close); clicking the scrim or pressing Esc calls [onDismiss].
 * Must be placed last inside a full-size Box so it layers above the preview/editor content.
 */
@Composable
fun DocumentOutlineDrawer(
    entries: List<OutlineDrawerEntry>,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Outline",
    loading: Boolean = false,
    loadingText: String = "Loading outline…",
    emptyTitle: String = "No outline",
    emptyHint: String? = null,
    selectedIndex: Int? = null,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    val tree = remember(entries) { buildOutlineTree(entries) }
    val parentKeys = remember(tree) { collectOutlineParentKeys(tree) }
    var collapsedKeys by remember(entries) { mutableStateOf(emptySet<String>()) }
    val allCollapsed = parentKeys.isNotEmpty() && collapsedKeys.containsAll(parentKeys)
    val visibleRows = remember(tree, collapsedKeys) { flattenOutlineTree(tree, collapsedKeys) }
    Box(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                    onDismiss()
                    true
                } else {
                    false
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x59000000))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        Row(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(OUTLINE_DRAWER_WIDTH_DP.dp)
                .fillMaxHeight()
                .shadow(16.dp)
                .background(Color.White)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        }
                    }
                },
        ) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(PanelBorder))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BiIcon(Bi.LIST, contentDescription = null, tint = InkBlue, size = 17.sp)
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = InkSlate,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (parentKeys.isNotEmpty()) {
                        val toggleLabel = if (allCollapsed) "Expand all" else "Collapse all"
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(role = Role.Button) {
                                    collapsedKeys = if (allCollapsed) emptySet() else parentKeys
                                }
                                .semantics { contentDescription = toggleLabel }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                toggleLabel,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = InkBlue,
                                maxLines = 1,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .border(1.dp, PanelBorder, RoundedCornerShape(6.dp))
                            .clickable(role = Role.Button, onClick = onDismiss)
                            .semantics { contentDescription = "Close outline" },
                        contentAlignment = Alignment.Center,
                    ) {
                        BiIcon(Bi.X_LG, contentDescription = null, tint = MutedText, size = 13.sp)
                    }
                }
                HorizontalDivider(color = PanelBorder)
                when {
                    loading && entries.isEmpty() -> Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(Modifier.size(26.dp), color = InkBlue, strokeWidth = 3.dp)
                        Spacer(Modifier.height(10.dp))
                        Text(loadingText, color = MutedText, style = MaterialTheme.typography.bodySmall)
                    }
                    entries.isEmpty() -> Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        BiIcon(Bi.LIST_NESTED, contentDescription = null, tint = Color(0xFF94A3B8), size = 30.sp)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            emptyTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = InkSlate,
                        )
                        if (!emptyHint.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                emptyHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedText,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 6.dp),
                    ) {
                        itemsIndexed(visibleRows, key = { _, row -> row.node.key }) { _, row ->
                            val node = row.node
                            OutlineDrawerRow(
                                entry = node.entry,
                                depth = row.depth,
                                hasChildren = row.hasChildren,
                                expanded = row.expanded,
                                selected = selectedIndex == node.index,
                                onClick = { onSelect(node.index) },
                                onToggle = { key ->
                                    collapsedKeys = if (key in collapsedKeys) collapsedKeys - key else collapsedKeys + key
                                },
                                nodeKey = node.key,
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
    entry: OutlineDrawerEntry,
    depth: Int,
    hasChildren: Boolean,
    expanded: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onToggle: (String) -> Unit,
    nodeKey: String,
) {
    val indent = (depth.coerceIn(0, OUTLINE_DRAWER_MAX_INDENT) * OUTLINE_DRAWER_INDENT_STEP_DP).dp
    val iconTint = if (selected) InkBlue else Color(0xFF94A3B8)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) SoftBlueBg else Color.White)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 12.dp + indent, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (hasChildren) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(role = Role.Button) { onToggle(nodeKey) }
                    .semantics {
                        contentDescription = if (expanded) "Collapse ${entry.title}" else "Expand ${entry.title}"
                    },
                contentAlignment = Alignment.Center,
            ) {
                BiIcon(
                    if (expanded) Bi.CHEVRON_DOWN else Bi.CHEVRON_RIGHT,
                    contentDescription = null,
                    tint = iconTint,
                    size = 11.sp,
                )
            }
        } else {
            Spacer(Modifier.size(18.dp))
        }
        Text(
            entry.title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (depth == 0 || selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) InkBlue else InkSlate,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        entry.hint?.let { hint ->
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = if (selected) InkBlue else MutedText,
                maxLines = 1,
            )
        }
    }
}

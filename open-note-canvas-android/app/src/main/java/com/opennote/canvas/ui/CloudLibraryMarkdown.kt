package com.opennote.canvas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opennote.canvas.library.MarkdownOutline

internal const val CLOUD_MD_URL_TAG = "library_md_url"

/** Request to scroll the read-only Markdown preview to the heading with ordinal [headingIndex]. */
data class MarkdownScrollRequest(val headingIndex: Int, val nonce: Int = 0)

/** Lightweight read-only Markdown block. */
sealed interface CloudMdBlock {
    data class Heading(val level: Int, val text: AnnotatedString) : CloudMdBlock
    data class Paragraph(val text: AnnotatedString) : CloudMdBlock
    data class CodeBlock(val code: String) : CloudMdBlock
    data class Quote(val text: AnnotatedString) : CloudMdBlock
    data class ListItem(val marker: String, val depth: Int, val text: AnnotatedString) : CloudMdBlock
    data object Divider : CloudMdBlock
}

private fun isHttpUrl(url: String): Boolean =
    url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

/** Parses inline syntax: bold, italic, strikethrough, inline code, links (http/https only). No raw HTML. */
internal fun parseCloudMarkdownInline(source: String, linkColor: Color): AnnotatedString {
    val builder = AnnotatedString.Builder()
    appendInline(builder, source, linkColor, 0)
    return builder.toAnnotatedString()
}

private fun appendInline(
    b: AnnotatedString.Builder,
    s: String,
    linkColor: Color,
    depth: Int,
) {
    if (depth > 4) {
        b.append(s)
        return
    }
    var i = 0
    val n = s.length
    while (i < n) {
        val c = s[i]
        // inline code
        if (c == '`') {
            val end = s.indexOf('`', i + 1)
            if (end > i) {
                b.pushStyle(SpanStyle(fontFamily = FontFamily.Monospace))
                b.append(s.substring(i + 1, end))
                b.pop()
                i = end + 1
                continue
            }
        }
        // link [label](url)
        if (c == '[') {
            val close = findClosing(s, i, '[', ']')
            if (close > i && close + 1 < n && s[close + 1] == '(') {
                val paren = findClosing(s, close + 1, '(', ')')
                if (paren > close + 1) {
                    val rawLabel = s.substring(i + 1, close)
                    val rawTarget = s.substring(close + 2, paren).trim()
                    val url = rawTarget.substringBefore(' ').trim()
                    val label = rawLabel.ifBlank { rawTarget }
                    if (isHttpUrl(url)) {
                        val start = b.length
                        appendInline(b, label, linkColor, depth + 1)
                        val end = b.length
                        if (end > start) {
                            b.addStyle(
                                SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                                start,
                                end,
                            )
                            b.addStringAnnotation(CLOUD_MD_URL_TAG, url, start, end)
                        }
                        i = paren + 1
                        continue
                    }
                }
            }
        }
        // bold **text** / __text__
        if ((c == '*' || c == '_') && i + 1 < n && s[i + 1] == c) {
            val marker = "$c$c"
            val end = s.indexOf(marker, i + 2)
            if (end > i + 1) {
                b.pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                appendInline(b, s.substring(i + 2, end), linkColor, depth + 1)
                b.pop()
                i = end + 2
                continue
            }
        }
        // italic *text* / _text_
        if (c == '*' || c == '_') {
            val end = s.indexOf(c, i + 1)
            if (end > i + 1 && !s[i + 1].isWhitespace() && !s[end - 1].isWhitespace()) {
                b.pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                appendInline(b, s.substring(i + 1, end), linkColor, depth + 1)
                b.pop()
                i = end + 1
                continue
            }
        }
        // strikethrough ~~text~~
        if (c == '~' && i + 1 < n && s[i + 1] == '~') {
            val end = s.indexOf("~~", i + 2)
            if (end > i + 1) {
                b.pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                appendInline(b, s.substring(i + 2, end), linkColor, depth + 1)
                b.pop()
                i = end + 2
                continue
            }
        }
        // backslash escape
        if (c == '\\' && i + 1 < n) {
            b.append(s[i + 1])
            i += 2
            continue
        }
        b.append(c)
        i++
    }
}

private fun findClosing(s: String, openIndex: Int, open: Char, close: Char): Int {
    var depth = 0
    var i = openIndex
    while (i < s.length) {
        val ch = s[i]
        if (ch == '\\') {
            i += 2
            continue
        }
        if (ch == open) depth++
        if (ch == close) {
            depth--
            if (depth == 0) return i
        }
        i++
    }
    return -1
}

private val HR_RE = Regex("^([-*_])(\\s*\\1){2,}$")
private val UL_RE = Regex("^(\\s*)([-*+])\\s+(.*)$")
private val OL_RE = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")

/** Lightweight block parser: headings/paragraphs/code blocks/lists/quotes/dividers. Raw HTML is text. */
internal fun parseCloudMarkdown(source: String, linkColor: Color): List<CloudMdBlock> {
    val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val blocks = ArrayList<CloudMdBlock>()
    val para = ArrayList<String>()

    fun flushParagraph() {
        if (para.isNotEmpty()) {
            blocks.add(CloudMdBlock.Paragraph(parseCloudMarkdownInline(para.joinToString(" ").trim(), linkColor)))
            para.clear()
        }
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            flushParagraph()
            val fence = trimmed.take(3)
            val code = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trim().startsWith(fence)) {
                if (code.isNotEmpty()) code.append('\n')
                code.append(lines[i])
                i++
            }
            if (i < lines.size) i++
            blocks.add(CloudMdBlock.CodeBlock(code.toString()))
            continue
        }
        if (trimmed.isEmpty()) {
            flushParagraph()
            i++
            continue
        }
        val heading = MarkdownOutline.parseAtxHeading(line)
        if (heading != null) {
            flushParagraph()
            blocks.add(
                CloudMdBlock.Heading(
                    heading.first,
                    parseCloudMarkdownInline(heading.second, linkColor),
                ),
            )
            i++
            continue
        }
        if (para.isNotEmpty()) {
            val setextLevel = MarkdownOutline.parseSetextLevel(line)
            if (setextLevel != null) {
                val content = para.joinToString(" ").trim()
                para.clear()
                blocks.add(
                    CloudMdBlock.Heading(
                        setextLevel,
                        parseCloudMarkdownInline(content, linkColor),
                    ),
                )
                i++
                continue
            }
        }
        if (HR_RE.matches(trimmed)) {
            flushParagraph()
            blocks.add(CloudMdBlock.Divider)
            i++
            continue
        }
        if (trimmed.startsWith(">")) {
            flushParagraph()
            val quoteLines = ArrayList<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                quoteLines.add(lines[i].trim().removePrefix(">").trimStart())
                i++
            }
            blocks.add(CloudMdBlock.Quote(parseCloudMarkdownInline(quoteLines.joinToString("\n"), linkColor)))
            continue
        }
        val ul = UL_RE.find(line)
        if (ul != null) {
            flushParagraph()
            val depth = (ul.groupValues[1].length / 2).coerceAtMost(4)
            blocks.add(CloudMdBlock.ListItem("•", depth, parseCloudMarkdownInline(ul.groupValues[3], linkColor)))
            i++
            continue
        }
        val ol = OL_RE.find(line)
        if (ol != null) {
            flushParagraph()
            val depth = (ol.groupValues[1].length / 2).coerceAtMost(4)
            blocks.add(
                CloudMdBlock.ListItem(
                    "${ol.groupValues[2]}.",
                    depth,
                    parseCloudMarkdownInline(ol.groupValues[3], linkColor),
                ),
            )
            i++
            continue
        }
        para.add(trimmed)
        i++
    }
    flushParagraph()
    return blocks
}

/** Compose read-only Markdown renderer (no network, no raw HTML execution). */
@Composable
fun CloudMarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
    truncated: Boolean = false,
    state: LazyListState = rememberLazyListState(),
    scrollRequest: MarkdownScrollRequest? = null,
    onScrollRequestHandled: () -> Unit = {},
    attachmentResolver: MarkdownAttachmentResolver? = null,
) {
    val usesWebPreview = remember(markdown) { requiresWebMarkdownPreview(markdown) }
    if (usesWebPreview) {
        MarkdownMathWebView(
            markdown = markdown,
            modifier = modifier,
            truncated = truncated,
            scrollRequest = scrollRequest,
            onScrollRequestHandled = onScrollRequestHandled,
            attachmentResolver = attachmentResolver,
        )
        return
    }
    val linkColor = MaterialTheme.colorScheme.primary
    val blocks = remember(markdown, linkColor) { parseCloudMarkdown(markdown, linkColor) }
    val headingBlockIndexes = remember(blocks) {
        blocks.mapIndexedNotNull { index, block ->
            if (block is CloudMdBlock.Heading && block.text.text.isNotBlank()) index else null
        }
    }
    val handledState = rememberUpdatedState(onScrollRequestHandled)
    LaunchedEffect(scrollRequest, headingBlockIndexes, truncated, markdown.isBlank()) {
        val request = scrollRequest ?: return@LaunchedEffect
        if (!markdown.isBlank()) {
            val blockIndex = headingBlockIndexes.getOrNull(request.headingIndex)
            if (blockIndex != null) {
                state.scrollToItem(blockIndex + if (truncated) 1 else 0)
            }
        }
        handledState.value()
    }
    if (markdown.isBlank()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("Empty document", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val typography = MaterialTheme.typography
    val bodyStyle = typography.bodyMedium.copy(
        fontSize = 13.5.sp,
        lineHeight = 21.sp,
        color = MaterialTheme.colorScheme.onSurface,
    )
    val bodyMutedStyle = bodyStyle.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val codeStyle = typography.bodyMedium.copy(
        fontSize = 12.sp,
        lineHeight = 18.sp,
        color = MaterialTheme.colorScheme.onSurface,
    )
    val headingStyles = listOf(
        typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold),
        typography.titleMedium.copy(fontSize = 17.5.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
        typography.titleSmall.copy(fontSize = 15.5.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold),
        typography.titleSmall.copy(fontSize = 14.5.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold),
        typography.titleSmall.copy(fontSize = 13.5.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold),
        typography.titleSmall.copy(fontSize = 13.5.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold),
    )
    LazyColumn(
        modifier = modifier.background(MaterialTheme.colorScheme.surface),
        state = state,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (truncated) {
            item {
                Text(
                    text = "Content is large; showing the first part only",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        itemsIndexed(blocks) { _, block ->
            when (block) {
                is CloudMdBlock.Heading -> {
                    val style = headingStyles[(block.level - 1).coerceIn(0, headingStyles.lastIndex)]
                    InlineCloudMarkdownText(block.text, style)
                }
                is CloudMdBlock.Paragraph -> {
                    InlineCloudMarkdownText(block.text, bodyStyle)
                }
                is CloudMdBlock.CodeBlock -> {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        SelectionContainer {
                            Text(
                                text = block.code.ifEmpty { " " },
                                fontFamily = FontFamily.Monospace,
                                style = codeStyle,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp),
                            )
                        }
                    }
                }
                is CloudMdBlock.Quote -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        )
                        Spacer(Modifier.width(10.dp))
                        InlineCloudMarkdownText(
                            block.text,
                            bodyMutedStyle,
                        )
                    }
                }
                is CloudMdBlock.ListItem -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = (block.depth * 14).dp),
                    ) {
                        Text(
                            text = block.marker,
                            style = bodyStyle,
                            modifier = Modifier.width(20.dp),
                        )
                        Box(Modifier.weight(1f)) {
                            InlineCloudMarkdownText(block.text, bodyStyle)
                        }
                    }
                }
                CloudMdBlock.Divider -> HorizontalDivider(Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

@Composable
private fun InlineCloudMarkdownText(text: AnnotatedString, style: TextStyle) {
    val hasLinks = remember(text) {
        text.getStringAnnotations(CLOUD_MD_URL_TAG, 0, text.length).isNotEmpty()
    }
    if (hasLinks) {
        val uriHandler = LocalUriHandler.current
        @Suppress("DEPRECATION")
        ClickableText(
            text = text,
            style = style,
            onClick = { offset ->
                val ann = text.getStringAnnotations(CLOUD_MD_URL_TAG, offset, offset).firstOrNull()
                    ?: text.getStringAnnotations(CLOUD_MD_URL_TAG, offset, offset + 1).firstOrNull()
                    ?: text.getStringAnnotations(CLOUD_MD_URL_TAG, (offset - 1).coerceAtLeast(0), offset).firstOrNull()
                if (ann != null && isHttpUrl(ann.item)) {
                    runCatching { uriHandler.openUri(ann.item) }
                }
            },
        )
    } else {
        SelectionContainer {
            Text(text = text, style = style)
        }
    }
}

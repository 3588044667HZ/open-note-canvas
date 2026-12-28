package com.opennote.canvas.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.opennote.canvas.library.MarkdownAttachment
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

private const val MD_ASSET_HOST = "appassets.androidplatform.net"
private const val MD_PREVIEW_PREFIX = "/md-preview/"
private const val MD_ATTACHMENTS_PATH = "/md-preview/attachments"
private const val MD_PREVIEW_URL = "https://$MD_ASSET_HOST/md-preview/index.html"
private const val MD_ASSET_ROOT = "md-preview"
private const val MD_LOG_TAG = "OpenNoteMd"
private const val MAX_ATTACHMENT_SRC_LENGTH = 4096
private const val ATTACHMENT_RESOLVE_TIMEOUT_MS = 25_000L

/** Resolves a Markdown attachment image URL to a locally cached file + MIME (may hit network). */
fun interface MarkdownAttachmentResolver {
    suspend fun resolve(src: String): MarkdownAttachment?
}

/** True when the URL is an external http/https link (never the local appassets host). */
internal fun isHttpPreviewLink(url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.length > 4096) return false
    val lower = trimmed.lowercase(Locale.ROOT)
    val rest = when {
        lower.startsWith("http://") -> trimmed.substring(7)
        lower.startsWith("https://") -> trimmed.substring(8)
        else -> return false
    }
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    val hostPort = authority.substringAfterLast('@')
    val host = if (hostPort.startsWith("[")) {
        hostPort.substringBefore(']') + "]"
    } else {
        hostPort.substringBefore(':')
    }
    if (host.isEmpty()) return false
    return !host.equals(MD_ASSET_HOST, ignoreCase = true)
}

/**
 * Pure detector matching the JS math scanner used by assets/md-preview/app.js.
 * Supports inline `$...$`, display `$$...$$`, inline `\(...\)`, display `\[...\]`;
 * skips fenced code blocks and inline code spans, honors `\$` and rejects obvious
 * currency/whitespace false positives for single `$`.
 */
internal fun hasMarkdownMath(source: String): Boolean {
    val n = source.length
    var i = 0
    var atLineStart = true
    while (i < n) {
        if (atLineStart) {
            val fence = matchFenceLine(source, i)
            if (fence != null) {
                i = findFenceEnd(source, fence)
                atLineStart = false
                continue
            }
            atLineStart = false
        }
        val c = source[i]
        if (c == '\n') {
            i++
            atLineStart = true
            continue
        }
        if (c == '`') {
            var k = 0
            while (i + k < n && source[i + k] == '`') k++
            var j = i + k
            var close = -1
            while (j < n) {
                if (source[j] == '`') {
                    var r = 0
                    while (j + r < n && source[j + r] == '`') r++
                    if (r == k) {
                        close = j + r
                        break
                    }
                    j += r
                } else {
                    j++
                }
            }
            i = if (close >= 0) close else i + k
            continue
        }
        if (c == '\\') {
            if (i + 1 < n) {
                when (source[i + 1]) {
                    '(' -> {
                        val close = source.indexOf("\\)", i + 2)
                        if (close > i + 1 && source.substring(i + 2, close).isNotBlank()) return true
                        i += 2
                    }
                    '[' -> {
                        val close = source.indexOf("\\]", i + 2)
                        if (close > i + 1 && source.substring(i + 2, close).isNotBlank()) return true
                        i += 2
                    }
                    else -> i += 2
                }
                continue
            }
            i++
            continue
        }
        if (c == '$') {
            if (i + 1 < n && source[i + 1] == '$') {
                var j = i + 2
                var close = -1
                while (j < n - 1) {
                    if (source[j] == '$' && source[j + 1] == '$' && !isEscapedAt(source, j)) {
                        close = j
                        break
                    }
                    j++
                }
                if (close > i + 1 && source.substring(i + 2, close).isNotBlank()) return true
                i += 2
                continue
            }
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            if (i + 1 < n && !isMarkdownSpace(next)) {
                var j = i + 1
                var found = -1
                while (j < n) {
                    val ch = source[j]
                    if (ch == '\n' || ch == '\r') break
                    if (ch == '\\') {
                        j += 2
                        continue
                    }
                    if (ch == '$') {
                        if (j > i + 1 && !isMarkdownSpace(source[j - 1])) {
                            val after = if (j + 1 < n) source[j + 1] else '\u0000'
                            if (after == '\u0000' || after !in '0'..'9') {
                                if (source.substring(i + 1, j).isNotBlank()) {
                                    found = j
                                    break
                                }
                            }
                        }
                    }
                    j++
                }
                if (found >= 0) return true
            }
            i++
            continue
        }
        i++
    }
    return false
}

/**
 * Pure detector for Markdown image syntax (`![alt](target)`) outside fenced code blocks and
 * inline code. Used so documents with images (even without math) render in the WebView, where
 * server attachment URLs can be rewritten to the local attachment cache.
 */
internal fun hasMarkdownImages(source: String): Boolean {
    val n = source.length
    var i = 0
    var atLineStart = true
    while (i < n) {
        if (atLineStart) {
            val fence = matchFenceLine(source, i)
            if (fence != null) {
                i = findFenceEnd(source, fence)
                atLineStart = false
                continue
            }
            atLineStart = false
        }
        val c = source[i]
        if (c == '\n') {
            i++
            atLineStart = true
            continue
        }
        if (c == '`') {
            var k = 0
            while (i + k < n && source[i + k] == '`') k++
            var j = i + k
            var close = -1
            while (j < n) {
                if (source[j] == '`') {
                    var r = 0
                    while (j + r < n && source[j + r] == '`') r++
                    if (r == k) {
                        close = j + r
                        break
                    }
                    j += r
                } else {
                    j++
                }
            }
            i = if (close >= 0) close else i + k
            continue
        }
        if (c == '\\') {
            i += 2
            continue
        }
        if (c == '!' && i + 1 < n && source[i + 1] == '[') {
            val closeBracket = findMdClosing(source, i + 1, '[', ']')
            if (closeBracket > i + 1 && closeBracket + 1 < n && source[closeBracket + 1] == '(') {
                val closeParen = findMdClosing(source, closeBracket + 1, '(', ')')
                if (closeParen > closeBracket + 1) {
                    val target = source.substring(closeBracket + 2, closeParen).trim()
                    if (target.isNotEmpty()) return true
                }
            }
        }
        i++
    }
    return false
}

/** True when Markdown needs the WebView renderer (math and/or images). */
internal fun requiresWebMarkdownPreview(source: String): Boolean =
    hasMarkdownMath(source) || hasMarkdownImages(source)

private fun findMdClosing(s: String, openIndex: Int, open: Char, close: Char): Int {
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

private val ATTACHMENT_IMAGE_SRC_RE = Regex(
    "^(?:https?://[^/?#@\\s]+)?/api/attachments/([A-Za-z0-9._-]{1,128})/download(?:\\?size=thumb)?$",
    RegexOption.IGNORE_CASE,
)

/**
 * Pure Kotlin mirror of the app.js attachment-image matcher: host-agnostic `http(s)://...` or
 * root-relative `/api/attachments/<id>/download(?size=thumb)` (case-insensitive path). The
 * Kotlin cache layer still validates same-origin against the session base URL.
 */
internal fun isMarkdownAttachmentImageSrc(src: String): Boolean {
    val trimmed = src.trim()
    if (trimmed.isEmpty() || trimmed.length > MAX_ATTACHMENT_SRC_LENGTH) return false
    for (ch in trimmed) {
        if (ch <= ' ' || ch == '\u007F' || ch == '#') return false
    }
    val match = ATTACHMENT_IMAGE_SRC_RE.matchEntire(trimmed) ?: return false
    val id = match.groupValues[1]
    if (id == "." || id == ".." || id.contains("..")) return false
    return true
}

private fun isMarkdownSpace(ch: Char): Boolean =
    ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '\u000C' || ch == '\u00A0'

private fun isEscapedAt(source: String, index: Int): Boolean {
    var count = 0
    var k = index - 1
    while (k >= 0 && source[k] == '\\') {
        count++
        k--
    }
    return count % 2 == 1
}

private data class MdFence(val char: Char, val length: Int, val lineEnd: Int)

private fun matchFenceLine(source: String, start: Int): MdFence? {
    var lineEnd = source.indexOf('\n', start)
    if (lineEnd < 0) lineEnd = source.length
    val line = source.substring(start, lineEnd)
    var p = 0
    while (p < line.length && p < 3 && line[p] == ' ') p++
    if (p >= line.length) return null
    val fc = line[p]
    if (fc != '`' && fc != '~') return null
    var len = 0
    while (p + len < line.length && line[p + len] == fc) len++
    if (len < 3) return null
    if (fc == '`' && line.indexOf('`', p + len) >= 0) return null
    return MdFence(fc, len, lineEnd)
}

private fun findFenceEnd(source: String, fence: MdFence): Int {
    var pos = if (fence.lineEnd < source.length) fence.lineEnd + 1 else source.length
    while (pos < source.length) {
        var le = source.indexOf('\n', pos)
        if (le < 0) le = source.length
        val line = source.substring(pos, le)
        var p = 0
        while (p < line.length && p < 3 && line[p] == ' ') p++
        var run = 0
        while (p + run < line.length && line[p + run] == fence.char) run++
        if (run >= fence.length) {
            var rest = p + run
            var ok = true
            while (rest < line.length) {
                val ch = line[rest]
                if (ch != ' ' && ch != '\t' && ch != '\r') {
                    ok = false
                    break
                }
                rest++
            }
            if (ok) return le
        }
        pos = if (le < source.length) le + 1 else source.length
    }
    return source.length
}

internal fun colorToCssHex(color: Color): String {
    val argb = color.toArgb()
    return String.format(Locale.US, "#%06X", argb and 0xFFFFFF)
}

/** Quotes a Kotlin string as a JSON string literal. */
internal fun jsStringLiteral(value: String): String {
    val sb = StringBuilder(value.length + 16)
    sb.append('"')
    for (ch in value) {
        when (ch) {
            '\\' -> sb.append("\\\\")
            '"' -> sb.append("\\\"")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            '\b' -> sb.append("\\b")
            '\u000C' -> sb.append("\\f")
            '\u2028' -> sb.append("\\u2028")
            '\u2029' -> sb.append("\\u2029")
            else -> {
                if (ch < ' ') {
                    sb.append(String.format(Locale.US, "\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
    }
    sb.append('"')
    return sb.toString()
}

/** Quotes a Kotlin string as a JSON string literal (output of [jsStringLiteral] is valid JSON). */
internal fun jsonStringLiteral(value: String): String = jsStringLiteral(value)

/**
 * Builds the JSON payload pulled by app.js through the JavaScript bridge. `themeJson` is an
 * internally generated JSON object and is embedded as-is so large documents avoid re-serializing
 * nested objects.
 */
internal fun markdownPreviewContentPayload(
    version: Int,
    markdown: String,
    themeJson: String,
    truncated: Boolean,
): String {
    val theme = themeJson.trim().let { if (it.startsWith("{") && it.endsWith("}")) it else "{}" }
    return buildString(markdown.length + theme.length + 64) {
        append("{\"version\":")
        append(version)
        append(",\"markdown\":")
        append(jsonStringLiteral(markdown))
        append(",\"theme\":")
        append(theme)
        append(",\"truncated\":")
        append(if (truncated) "true" else "false")
        append('}')
    }
}

internal fun markdownPreviewScrollPayload(serial: Int, index: Int): String =
    "{\"serial\":$serial,\"index\":$index}"

internal fun markdownPreviewThemeJson(
    bg: Color,
    fg: Color,
    muted: Color,
    primary: Color,
    codeBg: Color,
    divider: Color,
): String = buildString {
    append('{')
    append("\"bg\":\"").append(colorToCssHex(bg)).append("\",")
    append("\"fg\":\"").append(colorToCssHex(fg)).append("\",")
    append("\"muted\":\"").append(colorToCssHex(muted)).append("\",")
    append("\"primary\":\"").append(colorToCssHex(primary)).append("\",")
    append("\"codeBg\":\"").append(colorToCssHex(codeBg)).append("\",")
    append("\"divider\":\"").append(colorToCssHex(divider)).append("\"")
    append('}')
}

/**
 * Offline WebView renderer used only when the Markdown contains math. Loads the bundled
 * assets/md-preview page (markdown-it + KaTeX), serves only whitelisted appassets resources,
 * blocks all navigation and opens http/https links through the host UriHandler.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MarkdownMathWebView(
    markdown: String,
    modifier: Modifier = Modifier,
    truncated: Boolean = false,
    scrollRequest: MarkdownScrollRequest? = null,
    onScrollRequestHandled: () -> Unit = {},
    attachmentResolver: MarkdownAttachmentResolver? = null,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val colors = MaterialTheme.colorScheme
    val bgHex = colorToCssHex(colors.surface)
    val themeJson = remember(
        colors.surface,
        colors.onSurface,
        colors.onSurfaceVariant,
        colors.primary,
        colors.surfaceVariant,
        colors.outlineVariant,
    ) {
        markdownPreviewThemeJson(
            bg = colors.surface,
            fg = colors.onSurface,
            muted = colors.onSurfaceVariant,
            primary = colors.primary,
            codeBg = colors.surfaceVariant,
            divider = colors.outlineVariant,
        )
    }
    val openUrlState = rememberUpdatedState<(String) -> Unit> { url ->
        runCatching { uriHandler.openUri(url) }
    }
    val handledState = rememberUpdatedState(onScrollRequestHandled)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val loadErrorState = remember { mutableStateOf<String?>(null) }
    val loadError by loadErrorState
    val attachmentResolverRef = remember { AtomicReference<MarkdownAttachmentResolver?>(null) }

    val bridge = remember {
        MarkdownPreviewBridge(
            mainHandler = mainHandler,
            onReady = {},
            onOpenUrl = { url -> openUrlState.value(url) },
            onError = { message ->
                Log.w(MD_LOG_TAG, "Markdown preview error: $message")
                loadErrorState.value = message
            },
            onRendered = {
                if (loadErrorState.value != null) loadErrorState.value = null
            },
            onScrollRequestHandled = { handledState.value() },
        )
    }

    val webView = remember {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(android.graphics.Color.parseColor(bgHex))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                builtInZoomControls = false
                displayZoomControls = false
                setSupportZoom(false)
                textZoom = 100
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
            webViewClient = MarkdownAssetWebViewClient(
                appContext = context.applicationContext,
                onOpenUrl = { url -> openUrlState.value(url) },
                onLoadError = { message ->
                    Log.w(MD_LOG_TAG, "Markdown preview load error: $message")
                    loadErrorState.value = message
                },
                attachmentResolver = { src -> attachmentResolverRef.get()?.resolve(src) },
            )
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    if (consoleMessage != null) {
                        Log.w(
                            MD_LOG_TAG,
                            "JS console [${consoleMessage.messageLevel()}] ${consoleMessage.message()} " +
                                "(${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})",
                        )
                    }
                    return true
                }
            }
            addJavascriptInterface(bridge, "AndroidMdPreview")
            loadUrl(MD_PREVIEW_URL)
        }
    }

    LaunchedEffect(webView, bgHex) {
        runCatching { webView.setBackgroundColor(android.graphics.Color.parseColor(bgHex)) }
    }

    SideEffect {
        attachmentResolverRef.set(attachmentResolver)
        bridge.updateContent(
            markdown = markdown,
            themeJson = themeJson,
            truncated = truncated,
        )
    }

    LaunchedEffect(bridge, scrollRequest?.nonce, scrollRequest?.headingIndex) {
        val request = scrollRequest ?: return@LaunchedEffect
        if (request.headingIndex >= 0) {
            bridge.updateScroll(request.headingIndex)
        } else {
            handledState.value()
        }
    }

    DisposableEffect(webView) {
        onDispose {
            runCatching {
                webView.stopLoading()
                webView.removeJavascriptInterface("AndroidMdPreview")
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        }
    }

    Box(modifier.background(colors.surface)) {
        AndroidView(
            factory = { webView },
            modifier = Modifier.fillMaxSize(),
        )
        val error = loadError
        if (error != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.surface),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = error,
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

private data class MarkdownPreviewContentSnapshot(
    val version: Int,
    val markdown: String,
    val themeJson: String,
    val truncated: Boolean,
)

private data class MarkdownPreviewScrollSnapshot(
    val serial: Int,
    val index: Int,
)

/**
 * Thread-safe snapshot store for the pull-based JavaScript bridge. Content updates bump the
 * version only when markdown/theme/truncated actually change; every scroll request bumps serial.
 */
internal class MarkdownPreviewBridgeState {
    private val contentLock = Any()
    private val scrollLock = Any()

    @Volatile
    private var content: MarkdownPreviewContentSnapshot? = null

    @Volatile
    private var scroll: MarkdownPreviewScrollSnapshot = MarkdownPreviewScrollSnapshot(0, -1)

    fun updateContent(markdown: String, themeJson: String, truncated: Boolean) {
        synchronized(contentLock) {
            val previous = content
            if (previous != null &&
                previous.markdown == markdown &&
                previous.themeJson == themeJson &&
                previous.truncated == truncated
            ) {
                return
            }
            content = MarkdownPreviewContentSnapshot(
                version = (previous?.version ?: 0) + 1,
                markdown = markdown,
                themeJson = themeJson,
                truncated = truncated,
            )
        }
    }

    fun contentVersion(): Int = content?.version ?: 0

    fun contentPayload(): String {
        val snapshot = content
            ?: return markdownPreviewContentPayload(0, "", "{}", false)
        return markdownPreviewContentPayload(
            version = snapshot.version,
            markdown = snapshot.markdown,
            themeJson = snapshot.themeJson,
            truncated = snapshot.truncated,
        )
    }

    fun updateScroll(index: Int) {
        synchronized(scrollLock) {
            val previous = scroll
            scroll = MarkdownPreviewScrollSnapshot(
                serial = previous.serial + 1,
                index = index,
            )
        }
    }

    fun scrollSerial(): Int = scroll.serial

    fun scrollPayload(): String {
        val snapshot = scroll
        return markdownPreviewScrollPayload(snapshot.serial, snapshot.index)
    }
}

/**
 * JS bridge: the page actively pulls content/scroll snapshots, so no script injection from
 * native code is needed. Callbacks are posted back to the main thread.
 */
class MarkdownPreviewBridge(
    private val mainHandler: Handler,
    private val onReady: () -> Unit,
    private val onOpenUrl: (String) -> Unit = {},
    private val onError: (String) -> Unit = {},
    private val onRendered: () -> Unit = {},
    private val onScrollRequestHandled: () -> Unit = {},
) {
    private val state = MarkdownPreviewBridgeState()

    fun updateContent(markdown: String, themeJson: String, truncated: Boolean) {
        state.updateContent(markdown, themeJson, truncated)
    }

    fun updateScroll(index: Int) {
        state.updateScroll(index)
    }

    @JavascriptInterface
    fun onReady() {
        mainHandler.post { onReady() }
    }

    @JavascriptInterface
    fun openUrl(url: String?) {
        val u = url?.trim().orEmpty()
        if (!isHttpPreviewLink(u)) return
        mainHandler.post { onOpenUrl(u) }
    }

    @JavascriptInterface
    fun onError(message: String?) {
        val msg = message?.take(500)?.takeIf { it.isNotBlank() } ?: "Failed to render Markdown"
        mainHandler.post { onError(msg) }
    }

    @JavascriptInterface
    fun onRendered() {
        mainHandler.post { onRendered() }
    }

    @JavascriptInterface
    fun getContentVersion(): Int = state.contentVersion()

    @JavascriptInterface
    fun getContentPayload(): String = state.contentPayload()

    @JavascriptInterface
    fun getScrollPayload(): String = state.scrollPayload()

    @JavascriptInterface
    fun ackScroll(serial: Int) {
        if (serial <= 0) return
        mainHandler.post {
            if (state.scrollSerial() == serial) onScrollRequestHandled()
        }
    }
}

/**
 * Serves only static assets under https://appassets.androidplatform.net/md-preview/; every other
 * request (external network/fonts/images/other paths) returns 404. Navigation is blocked and
 * http/https link clicks are forwarded to the host.
 */
private class MarkdownAssetWebViewClient(
    private val appContext: Context,
    private val onOpenUrl: (String) -> Unit,
    private val onLoadError: (String) -> Unit,
    private val attachmentResolver: (suspend (String) -> MarkdownAttachment?)? = null,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val url = request?.url?.toString()
        if (url != null && isHttpPreviewLink(url)) onOpenUrl(url)
        return true
    }

    @Deprecated("Deprecated in Android")
    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
        if (url != null && isHttpPreviewLink(url)) onOpenUrl(url)
        return true
    }

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse {
        val url: Uri = request?.url ?: return notFound()
        if (url.scheme != "https" || url.host != MD_ASSET_HOST) return notFound()
        val method = request.method?.uppercase(Locale.ROOT)
        if (method != null && method != "GET" && method != "HEAD") return notFound()
        val path = url.path ?: return notFound()
        if (path == MD_ATTACHMENTS_PATH) return attachmentResponse(url)
        if (!path.startsWith(MD_PREVIEW_PREFIX)) return notFound()
        val rel = path.removePrefix(MD_PREVIEW_PREFIX)
        return when {
            rel == "index.html" -> assetResponse(rel, "text/html", "utf-8")
            rel == "app.js" || rel == "katex.min.js" || rel == "markdown-it.min.js" ->
                assetResponse(rel, "application/javascript", "utf-8")
            rel == "style.css" || rel == "katex.min.css" -> assetResponse(rel, "text/css", "utf-8")
            rel.startsWith("fonts/") && FONT_NAME.matches(rel.removePrefix("fonts/")) ->
                assetResponse(rel, "font/woff2", null)
            else -> notFound()
        }
    }

    /**
     * Serves `/md-preview/attachments?src=<original>` from the local attachment cache (fetching
     * on miss through the resolver). `shouldInterceptRequest` runs on a WebView background
     * thread, so blocking on the suspend resolver with a bounded timeout is safe. Any failure,
     * timeout, invalid URL or missing resolver yields 404 (never a remote fetch).
     */
    private fun attachmentResponse(url: Uri): WebResourceResponse {
        val resolver = attachmentResolver ?: return notFound()
        val src = url.getQueryParameter("src")?.trim().orEmpty()
        if (src.isEmpty() || src.length > MAX_ATTACHMENT_SRC_LENGTH) return notFound()
        val attachment = try {
            runBlocking {
                withTimeoutOrNull(ATTACHMENT_RESOLVE_TIMEOUT_MS) { resolver(src) }
            }
        } catch (_: Exception) {
            null
        } ?: return notFound()
        val file = attachment.file
        if (!file.isFile || file.length() <= 0L) return notFound()
        val mime = attachment.mime.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        return try {
            WebResourceResponse(
                mime,
                null,
                200,
                "OK",
                mapOf("Cache-Control" to "no-store"),
                FileInputStream(file),
            )
        } catch (_: Exception) {
            notFound()
        }
    }

    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
        val description = error?.description ?: "unknown error"
        val mainFrame = request?.isForMainFrame == true
        Log.w(MD_LOG_TAG, "WebView load error mainFrame=$mainFrame description=$description")
        if (isFatalPreviewResource(request)) {
            onLoadError("Failed to load preview page: $description")
        }
    }

    override fun onReceivedHttpError(
        view: WebView?,
        request: WebResourceRequest?,
        errorResponse: WebResourceResponse?,
    ) {
        val mainFrame = request?.isForMainFrame == true
        Log.w(MD_LOG_TAG, "WebView HTTP error mainFrame=$mainFrame status=${errorResponse?.statusCode}")
        if (isFatalPreviewResource(request)) {
            onLoadError("Failed to load preview page (HTTP ${errorResponse?.statusCode ?: 0})")
        }
    }

    private fun isFatalPreviewResource(request: WebResourceRequest?): Boolean {
        if (request == null) return false
        if (request.isForMainFrame) return true
        val path = request.url?.path ?: return false
        return path == "${MD_PREVIEW_PREFIX}app.js" ||
            path == "${MD_PREVIEW_PREFIX}markdown-it.min.js" ||
            path == "${MD_PREVIEW_PREFIX}katex.min.js"
    }

    private fun assetResponse(rel: String, mime: String, encoding: String?): WebResourceResponse {
        return try {
            val stream: InputStream = appContext.assets.open("$MD_ASSET_ROOT/$rel")
            WebResourceResponse(
                mime,
                encoding,
                200,
                "OK",
                mapOf("Cache-Control" to "no-store"),
                stream,
            )
        } catch (_: Exception) {
            notFound()
        }
    }

    private fun notFound(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        404,
        "Not Found",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )

    companion object {
        private val FONT_NAME = Regex("[A-Za-z0-9_-]+\\.woff2")
    }
}

package com.opennote.canvas.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.library.CloudLibraryState
import com.opennote.canvas.library.toLibraryMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

internal const val PPTX_ASSET_HOST = "appassets.androidplatform.net"
internal const val PPTX_PREVIEW_PREFIX = "/office/"
internal const val PPTX_DOCUMENT_REL = "input/document"
internal const val PPTX_MIME = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
private const val PPTX_PREVIEW_URL = "https://$PPTX_ASSET_HOST/office/index.html?kind=pptx"
private const val PPTX_ASSET_ROOT = "office"
private const val PPTX_BRIDGE_NAME = "AndroidPptxPreview"
private const val PPTX_RENDER_TIMEOUT_MS = 120_000L
private val PPTX_SAFE_REL_NAME = Regex("[A-Za-z0-9_-][A-Za-z0-9._-]*")

/** MIME type and optional text encoding for an allow-listed office resource. */
internal data class PptxAssetSpec(val mime: String, val encoding: String?)

/**
 * Resolves a relative path under `/office/` against the preview whitelist. Only index.html,
 * pptx_host.js, input/document, assets/<name>, licenses/<name> and fonts/<name> are allowed;
 * anything else (traversal, nested paths, unknown files) returns null -> HTTP 404.
 */
internal fun pptxAssetSpec(relPath: String): PptxAssetSpec? {
    if (relPath.isEmpty() || relPath.contains("..")) return null
    if (relPath == "index.html") return PptxAssetSpec("text/html", "utf-8")
    if (relPath == "pptx_host.js") return PptxAssetSpec("application/javascript", "utf-8")
    if (relPath == PPTX_DOCUMENT_REL) return PptxAssetSpec(PPTX_MIME, null)
    val slash = relPath.indexOf('/')
    if (slash <= 0) return null
    val dir = relPath.substring(0, slash)
    val name = relPath.substring(slash + 1)
    if (!PPTX_SAFE_REL_NAME.matches(name)) return null
    return when (dir) {
        "assets" -> PptxAssetSpec(mimeForAssetName(name), encodingForAssetName(name))
        "licenses" -> PptxAssetSpec(if (name.endsWith(".md", ignoreCase = true)) "text/markdown" else "text/plain", "utf-8")
        "fonts" -> if (name == "index.json") {
            PptxAssetSpec("application/json", "utf-8")
        } else {
            PptxAssetSpec(mimeForAssetName(name), encodingForAssetName(name))
        }
        else -> null
    }
}

private fun mimeForAssetName(name: String): String {
    val lower = name.lowercase()
    return when {
        lower.endsWith(".js") || lower.endsWith(".mjs") -> "application/javascript"
        lower.endsWith(".css") -> "text/css"
        lower.endsWith(".html") -> "text/html"
        lower.endsWith(".json") -> "application/json"
        lower.endsWith(".wasm") -> "application/wasm"
        lower.endsWith(".ttf") -> "font/ttf"
        lower.endsWith(".otf") -> "font/otf"
        lower.endsWith(".woff2") -> "font/woff2"
        lower.endsWith(".woff") -> "font/woff"
        lower.endsWith(".svg") -> "image/svg+xml"
        lower.endsWith(".png") -> "image/png"
        lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
        lower.endsWith(".gif") -> "image/gif"
        lower.endsWith(".webp") -> "image/webp"
        lower.endsWith(".txt") -> "text/plain"
        else -> "application/octet-stream"
    }
}

private fun encodingForAssetName(name: String): String? {
    val lower = name.lowercase()
    val text = lower.endsWith(".js") || lower.endsWith(".mjs") || lower.endsWith(".css") ||
        lower.endsWith(".html") || lower.endsWith(".json") || lower.endsWith(".svg") ||
        lower.endsWith(".txt")
    return if (text) "utf-8" else null
}

/** Accepts either a JSON object with `sections` or a plain integer string from the JS bridge. */
internal fun parsePptxSections(json: String?): Int {
    val raw = json?.trim().orEmpty()
    if (raw.isEmpty()) return 0
    raw.toIntOrNull()?.let { return it }
    val match = Regex("\"sections\"\\s*:\\s*(\\d+)").find(raw) ?: return 0
    return match.groupValues[1].toIntOrNull() ?: 0
}

private sealed interface PptxPreviewPhase {
    data object Downloading : PptxPreviewPhase
    data object Rendering : PptxPreviewPhase
    data object Ready : PptxPreviewPhase
    data class Error(val message: String) : PptxPreviewPhase
}

/** Holds the downloaded .pptx temp file; deletes it on retry / file change / dispose. */
private class PptxTempFile {
    var file: File? = null

    fun delete() {
        val f = file
        file = null
        if (f != null) runCatching { f.delete() }
    }
}

/**
 * PowerPoint (.pptx) preview: download with token into a temp cache file, then render offline with
 * the bundled office renderer (assets/office) inside a WebView. Only appassets whitelist resources
 * under /office/ are served; every other URL returns 404 and navigation is disabled.
 */
@Composable
fun CloudPptxPreviewContent(
    file: LibraryFile,
    state: CloudLibraryState,
    modifier: Modifier = Modifier,
) {
    var retry by remember(file.id) { mutableIntStateOf(0) }
    var phase by remember(file.id) { mutableStateOf<PptxPreviewPhase>(PptxPreviewPhase.Downloading) }
    var pptxFile by remember(file.id) { mutableStateOf<File?>(null) }
    val holder = remember(file.id) { PptxTempFile() }

    DisposableEffect(file.id, retry) {
        onDispose { holder.delete() }
    }

    LaunchedEffect(file.id, retry) {
        phase = PptxPreviewPhase.Downloading
        pptxFile = null
        holder.delete()
        try {
            val f = state.preparePptxPreview(file)
            holder.file = f
            pptxFile = f
            phase = PptxPreviewPhase.Rendering
        } catch (e: CancellationException) {
            holder.delete()
            throw e
        } catch (e: Exception) {
            holder.delete()
            phase = PptxPreviewPhase.Error(e.toLibraryMessage().ifBlank { "Failed to load presentation" })
        }
    }

    LaunchedEffect(file.id, retry, phase) {
        if (phase == PptxPreviewPhase.Rendering) {
            delay(PPTX_RENDER_TIMEOUT_MS)
            if (phase == PptxPreviewPhase.Rendering) {
                holder.delete()
                phase = PptxPreviewPhase.Error("Rendering timed out. Retry or download the presentation.")
            }
        }
    }

    Box(modifier.fillMaxWidth().background(Color(0xFFE8EAED))) {
        when (val p = phase) {
            PptxPreviewPhase.Downloading -> CloudLoadingBox(Modifier.fillMaxSize(), hint = "Downloading presentation...")
            is PptxPreviewPhase.Error -> CloudErrorBox(Modifier.fillMaxSize(), p.message) {
                phase = PptxPreviewPhase.Downloading
                retry++
            }
            PptxPreviewPhase.Rendering, PptxPreviewPhase.Ready -> {
                val f = pptxFile
                if (f != null) {
                    Box(Modifier.fillMaxSize()) {
                        PptxWebView(
                            pptxFile = f,
                            modifier = Modifier.fillMaxSize(),
                            onReady = { sections ->
                                if (phase == PptxPreviewPhase.Rendering || phase == PptxPreviewPhase.Ready) {
                                    phase = if (sections > 0) {
                                        PptxPreviewPhase.Ready
                                    } else {
                                        PptxPreviewPhase.Error("Presentation is empty or could not be parsed")
                                    }
                                }
                            },
                            onError = { message ->
                                if (phase == PptxPreviewPhase.Rendering || phase == PptxPreviewPhase.Ready) {
                                    phase = PptxPreviewPhase.Error(message.ifBlank { "Failed to render presentation" })
                                }
                            },
                        )
                        if (p == PptxPreviewPhase.Rendering) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background),
                            ) {
                                CloudLoadingBox(Modifier.fillMaxSize(), hint = "Rendering presentation...")
                            }
                        }
                    }
                } else {
                    CloudLoadingBox(Modifier.fillMaxSize(), hint = "Downloading presentation...")
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PptxWebView(
    pptxFile: File,
    onReady: (Int) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val readyState = rememberUpdatedState(onReady)
    val errorState = rememberUpdatedState(onError)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val webView = remember(pptxFile.absolutePath) {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(android.graphics.Color.WHITE)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                builtInZoomControls = true
                displayZoomControls = false
                setSupportZoom(true)
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
            webViewClient = PptxAssetWebViewClient(
                appContext = context.applicationContext,
                pptxFile = pptxFile,
                onLoadError = { message -> errorState.value(message) },
            )
            addJavascriptInterface(
                AndroidPptxPreview(
                    mainHandler = mainHandler,
                    onReady = { sections -> readyState.value(sections) },
                    onError = { message -> errorState.value(message) },
                ),
                PPTX_BRIDGE_NAME,
            )
            loadUrl(PPTX_PREVIEW_URL)
        }
    }

    DisposableEffect(webView) {
        onDispose {
            runCatching {
                webView.stopLoading()
                webView.removeJavascriptInterface(PPTX_BRIDGE_NAME)
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        }
    }

    AndroidView(factory = { webView }, modifier = modifier)
}

/** Minimal JS bridge exposed as window.AndroidPptxPreview; only onReady/onError, posted to main thread. */
class AndroidPptxPreview(
    private val mainHandler: Handler,
    private val onReady: (Int) -> Unit,
    private val onError: (String) -> Unit,
) {
    @JavascriptInterface
    fun onReady(json: String?) {
        val sections = parsePptxSections(json)
        mainHandler.post { onReady(sections) }
    }

    @JavascriptInterface
    fun onError(message: String?) {
        val msg = message?.takeIf { it.isNotBlank() } ?: "Failed to render presentation"
        mainHandler.post { onError(msg) }
    }
}

/**
 * Serves only allow-listed resources under https://appassets.androidplatform.net/office/ and the
 * downloaded document at /office/input/document; every other request (external network/images/other
 * paths) returns 404.
 */
private class PptxAssetWebViewClient(
    private val appContext: Context,
    private val pptxFile: File,
    private val onLoadError: (String) -> Unit,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

    @Deprecated("Deprecated in Android")
    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean = true

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse {
        val url: Uri = request?.url ?: return notFound()
        if (url.scheme != "https" || url.host != PPTX_ASSET_HOST) return notFound()
        val method = request.method?.uppercase()
        if (method != null && method != "GET" && method != "HEAD") return notFound()
        val path = url.path ?: return notFound()
        if (!path.startsWith(PPTX_PREVIEW_PREFIX)) return notFound()
        val rel = path.removePrefix(PPTX_PREVIEW_PREFIX)
        val spec = pptxAssetSpec(rel) ?: return notFound()
        return if (rel == PPTX_DOCUMENT_REL) documentResponse(spec) else assetResponse(rel, spec)
    }

    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
        if (request?.isForMainFrame == true) {
            onLoadError("Failed to load preview page: ${error?.description ?: "unknown error"}")
        }
    }

    override fun onReceivedHttpError(
        view: WebView?,
        request: WebResourceRequest?,
        errorResponse: WebResourceResponse?,
    ) {
        if (request?.isForMainFrame == true) {
            onLoadError("Failed to load preview page (HTTP ${errorResponse?.statusCode ?: 0})")
        }
    }

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        onLoadError("Preview renderer stopped unexpectedly. Retry or download the presentation.")
        return true
    }

    private fun assetResponse(rel: String, spec: PptxAssetSpec): WebResourceResponse {
        return try {
            val stream: InputStream = appContext.assets.open("$PPTX_ASSET_ROOT/$rel")
            WebResourceResponse(
                spec.mime,
                spec.encoding,
                200,
                "OK",
                mapOf("Cache-Control" to "no-store"),
                stream,
            )
        } catch (_: Exception) {
            notFound()
        }
    }

    private fun documentResponse(spec: PptxAssetSpec): WebResourceResponse {
        return try {
            if (!pptxFile.isFile) return notFound()
            val length = pptxFile.length()
            val headers = mutableMapOf(
                "Cache-Control" to "no-store",
                "Content-Length" to length.toString(),
            )
            WebResourceResponse(spec.mime, spec.encoding, 200, "OK", headers, FileInputStream(pptxFile))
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
}

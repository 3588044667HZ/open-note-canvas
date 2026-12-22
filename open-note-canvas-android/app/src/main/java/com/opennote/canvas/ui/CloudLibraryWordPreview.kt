package com.opennote.canvas.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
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
import com.opennote.canvas.library.OutlineEntry
import com.opennote.canvas.library.toLibraryMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

private const val WORD_ASSET_HOST = "appassets.androidplatform.net"
private const val WORD_PREVIEW_PREFIX = "/word-preview/"
private const val WORD_PREVIEW_URL = "https://$WORD_ASSET_HOST/word-preview/index.html"
private const val WORD_DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
private const val ASSET_ROOT = "word-preview"
private const val RENDER_TIMEOUT_MS = 120_000L

/** A pending jump to a Word outline element; [nonce] lets repeated taps re-trigger scrolling. */
data class WordOutlineScrollRequest(val id: String, val nonce: Int = 0)

private sealed interface WordPreviewPhase {
    data object Downloading : WordPreviewPhase
    data object Rendering : WordPreviewPhase
    data object Ready : WordPreviewPhase
    data class Error(val message: String) : WordPreviewPhase
}

/** Holds the cached .docx file served to the WebView; the LibraryPreviewCache owns its lifecycle. */
private class WordTempFile {
    var file: File? = null

    fun clear() {
        file = null
    }
}

/**
 * Word (.docx) preview: download with token into a temp cache file (OMML formulas are linearized
 * to text in an IO preprocessed copy when present), then render offline with docx-preview inside
 * a WebView. Only appassets whitelist resources are served; all other URLs are blocked (404) and
 * navigation is disabled.
 */
@Composable
fun CloudWordPreviewContent(
    file: LibraryFile,
    state: CloudLibraryState,
    modifier: Modifier = Modifier,
    onOutline: (List<OutlineEntry>) -> Unit = {},
    scrollRequest: WordOutlineScrollRequest? = null,
) {
    var retry by remember(file.id) { mutableIntStateOf(0) }
    var phase by remember(file.id) { mutableStateOf<WordPreviewPhase>(WordPreviewPhase.Downloading) }
    var docxFile by remember(file.id) { mutableStateOf<File?>(null) }
    val holder = remember(file.id) { WordTempFile() }

    DisposableEffect(file.id, retry) {
        onDispose { holder.clear() }
    }

    LaunchedEffect(file.id, retry) {
        phase = WordPreviewPhase.Downloading
        docxFile = null
        holder.clear()
        onOutline(emptyList())
        try {
            val f = state.prepareWordPreview(file)
            holder.file = f
            docxFile = f
            phase = WordPreviewPhase.Rendering
        } catch (e: CancellationException) {
            holder.clear()
            throw e
        } catch (e: Exception) {
            holder.clear()
            phase = WordPreviewPhase.Error(e.toLibraryMessage().ifBlank { "Failed to load Word document" })
        }
    }

    LaunchedEffect(file.id, retry, phase) {
        if (phase == WordPreviewPhase.Rendering) {
            delay(RENDER_TIMEOUT_MS)
            if (phase == WordPreviewPhase.Rendering) {
                holder.clear()
                phase = WordPreviewPhase.Error("Rendering timed out. Retry or download the document.")
            }
        }
    }

    Box(modifier.fillMaxWidth().background(Color(0xFFEFE8D4))) {
        when (val p = phase) {
            WordPreviewPhase.Downloading -> CloudLoadingBox(Modifier.fillMaxSize(), hint = "Downloading document...")
            is WordPreviewPhase.Error -> CloudErrorBox(Modifier.fillMaxSize(), p.message) {
                phase = WordPreviewPhase.Downloading
                retry++
            }
            WordPreviewPhase.Rendering, WordPreviewPhase.Ready -> {
                val f = docxFile
                if (f != null) {
                    Box(Modifier.fillMaxSize()) {
                        WordWebView(
                            docxFile = f,
                            modifier = Modifier.fillMaxSize(),
                            onOutline = onOutline,
                            scrollRequest = scrollRequest,
                            onReady = { sections ->
                                phase = if (sections > 0) {
                                    WordPreviewPhase.Ready
                                } else {
                                    WordPreviewPhase.Error("Document is empty or could not be parsed")
                                }
                            },
                            onError = { message ->
                                phase = WordPreviewPhase.Error(message.ifBlank { "Failed to render Word document" })
                            },
                        )
                        if (p == WordPreviewPhase.Rendering) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background),
                            ) {
                                CloudLoadingBox(Modifier.fillMaxSize(), hint = "Rendering document...")
                            }
                        }
                    }
                } else {
                    CloudLoadingBox(Modifier.fillMaxSize(), hint = "Downloading document...")
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WordWebView(
    docxFile: File,
    onReady: (Int) -> Unit,
    onError: (String) -> Unit,
    onOutline: (List<OutlineEntry>) -> Unit,
    scrollRequest: WordOutlineScrollRequest?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val readyState = rememberUpdatedState(onReady)
    val errorState = rememberUpdatedState(onError)
    val outlineState = rememberUpdatedState(onOutline)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val webView = remember(docxFile.absolutePath) {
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
                textZoom = 100
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
            webViewClient = WordAssetWebViewClient(
                appContext = context.applicationContext,
                docxFile = docxFile,
                onLoadError = { message -> errorState.value(message) },
            )
            addJavascriptInterface(
                WordPreviewBridge(
                    mainHandler = mainHandler,
                    onReady = { sections -> readyState.value(sections) },
                    onError = { message -> errorState.value(message) },
                    onOutline = { items -> outlineState.value(items) },
                ),
                "AndroidWordPreview",
            )
            loadUrl(WORD_PREVIEW_URL)
        }
    }

    LaunchedEffect(webView, scrollRequest) {
        val request = scrollRequest ?: return@LaunchedEffect
        val script = WordOutlineJson.scrollScript(request.id) ?: return@LaunchedEffect
        webView.evaluateJavascript(script, null)
    }

    DisposableEffect(webView) {
        onDispose {
            runCatching {
                webView.stopLoading()
                webView.removeJavascriptInterface("AndroidWordPreview")
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        }
    }

    AndroidView(factory = { webView }, modifier = modifier)
}

/** Minimal JS bridge exposing only onReady / onOutline / onError, posted back to the main thread. */
class WordPreviewBridge(
    private val mainHandler: Handler,
    private val onReady: (Int) -> Unit,
    private val onError: (String) -> Unit,
    private val onOutline: (List<OutlineEntry>) -> Unit = {},
) {
    @JavascriptInterface
    fun onReady(json: String?) {
        val sections = runCatching { JSONObject(json ?: "{}").optInt("sections", 0) }.getOrDefault(0)
        mainHandler.post { onReady(sections) }
    }

    @JavascriptInterface
    fun onError(message: String?) {
        val msg = message?.takeIf { it.isNotBlank() } ?: "Failed to render Word document"
        mainHandler.post { onError(msg) }
    }

    @JavascriptInterface
    fun onOutline(json: String?) {
        val items = WordOutlineJson.parse(json)
        mainHandler.post { onOutline(items) }
    }
}

/**
 * Serves only static assets under https://appassets.androidplatform.net/word-preview/ and
 * document.docx; every other request (external network/images/other paths) returns 404.
 */
private class WordAssetWebViewClient(
    private val appContext: Context,
    private val docxFile: File,
    private val onLoadError: (String) -> Unit,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

    @Deprecated("Deprecated in Android")
    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean = true

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse {
        val url: Uri = request?.url ?: return notFound()
        if (url.scheme != "https" || url.host != WORD_ASSET_HOST) return notFound()
        val method = request.method?.uppercase()
        if (method != null && method != "GET" && method != "HEAD") return notFound()
        val path = url.path ?: return notFound()
        if (!path.startsWith(WORD_PREVIEW_PREFIX)) return notFound()
        val rel = path.removePrefix(WORD_PREVIEW_PREFIX)
        return when {
            rel == "index.html" -> assetResponse(rel, "text/html", "utf-8")
            rel == "docx-preview.js" || rel == "app.js" -> assetResponse(rel, "application/javascript", "utf-8")
            rel == "style.css" -> assetResponse(rel, "text/css", "utf-8")
            rel == "document.docx" -> docxResponse()
            rel.startsWith("licenses/") && LICENSE_NAME.matches(rel.removePrefix("licenses/")) ->
                assetResponse(rel, "text/plain", "utf-8")
            else -> notFound()
        }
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

    private fun assetResponse(rel: String, mime: String, encoding: String?): WebResourceResponse {
        return try {
            val stream: InputStream = appContext.assets.open("$ASSET_ROOT/$rel")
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

    private fun docxResponse(): WebResourceResponse {
        return try {
            if (!docxFile.isFile) return notFound()
            val length = docxFile.length()
            val stream = FileInputStream(docxFile)
            val headers = mutableMapOf(
                "Cache-Control" to "no-store",
                "Content-Length" to length.toString(),
            )
            WebResourceResponse(WORD_DOCX_MIME, null, 200, "OK", headers, stream)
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
        private val LICENSE_NAME = Regex("[A-Za-z0-9._-]+")
    }
}

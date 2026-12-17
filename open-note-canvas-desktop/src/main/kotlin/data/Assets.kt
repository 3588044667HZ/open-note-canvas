package data

import DesktopConfig
import AppPaths
import com.opennote.canvas.core.AssetRef
import com.opennote.canvas.core.AssetsApi
import com.opennote.canvas.core.CanvasJson
import com.opennote.canvas.core.LocalStore
import com.opennote.canvas.core.sha256Hex
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import kotlinx.serialization.Serializable
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO

@Serializable
data class PdfPageLink(
    val pdfSha: String = "",
    val pageIndex: Int = 0,
    val pageCount: Int = 1,
    val pngSha: String = "",
    val name: String = "",
)

@Serializable
data class PdfPageLinks(
    val pages: Map<String, PdfPageLink> = emptyMap(),
)

class PdfLinkStore(private val file: File) {
    fun load(): PdfPageLinks {
        if (!file.exists()) return PdfPageLinks()
        return runCatching {
            CanvasJson.decodeFromString(PdfPageLinks.serializer(), file.readText(Charsets.UTF_8))
        }.getOrElse { PdfPageLinks() }
    }

    fun save(links: PdfPageLinks) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(CanvasJson.encodeToString(PdfPageLinks.serializer(), links), Charsets.UTF_8)
        }
    }
}

data class PdfImportResult(
    val pdfSha: String,
    val pdfRef: AssetRef,
    val pngRef: AssetRef,
    val pageCount: Int,
    val pageIndex: Int = 0,
    val fileName: String = "",
)

fun guessMime(name: String, bytes: ByteArray? = null): String {
    val lower = name.lowercase()
    if (bytes != null && bytes.size >= 4) {
        if (bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte()) {
            return "application/pdf"
        }
    }
    return when {
        lower.endsWith(".png") -> "image/png"
        lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
        lower.endsWith(".gif") -> "image/gif"
        lower.endsWith(".bmp") -> "image/bmp"
        lower.endsWith(".webp") -> "image/webp"
        lower.endsWith(".pdf") -> "application/pdf"
        else -> "application/octet-stream"
    }
}

fun mimeFromExtension(path: String): String = guessMime(path)

fun imageDimensions(bytes: ByteArray): Pair<Int, Int> {
    val viaImageIo = runCatching {
        ImageIO.read(ByteArrayInputStream(bytes))?.let { it.width to it.height }
    }.getOrNull()
    if (viaImageIo != null && viaImageIo.first > 0) return viaImageIo
    val viaSkia = runCatching {
        val img = org.jetbrains.skia.Image.makeFromEncoded(bytes)
        try {
            img.width to img.height
        } finally {
            img.close()
        }
    }.getOrNull()
    return viaSkia ?: (0 to 0)
}

/**
 * Manages local asset copies (`~/.open-note-canvas/assets/<sha256>`) and syncs them with the
 * server through core [AssetsApi]. Network failures never block local imports (offline-first).
 */
class AssetManager(
    private val paths: AppPaths,
    private val store: LocalStore,
    private val configProvider: () -> DesktopConfig,
) {
    private val http: HttpClient = HttpClient(CIO) {
        install(HttpTimeout) {
            requestTimeoutMillis = 120_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 120_000
        }
    }

    private val pdfLinkStore = PdfLinkStore(paths.pdfPagesFile)
    private var links: PdfPageLinks = pdfLinkStore.load()

    @Synchronized
    fun linkFor(pageId: String): PdfPageLink? = links.pages[pageId]

    @Synchronized
    fun setLink(pageId: String, link: PdfPageLink) {
        links = links.copy(pages = links.pages + (pageId to link))
        pdfLinkStore.save(links)
    }

    @Synchronized
    fun linkedPdfShas(): Set<String> = links.pages.values.map { it.pdfSha }.filter { it.isNotBlank() }.toSet()

    @Synchronized
    fun removeLink(pageId: String) {
        if (pageId in links.pages) {
            links = links.copy(pages = links.pages - pageId)
            pdfLinkStore.save(links)
        }
    }

    fun localFile(sha: String): File = paths.assetFile(sha)

    fun readLocal(sha: String): ByteArray? {
        if (sha.isBlank()) return null
        val f = paths.assetFile(sha)
        if (!f.exists() || f.length() == 0L) return null
        return runCatching { f.readBytes() }.getOrNull()
    }

    private fun writeLocal(sha: String, bytes: ByteArray) {
        paths.assetsDir.mkdirs()
        paths.assetFile(sha).writeBytes(bytes)
    }

    suspend fun uploadIfPaired(sha: String, bytes: ByteArray, mime: String): Boolean {
        val cfg = configProvider()
        if (cfg.token.isBlank() || cfg.serverUrl.isBlank()) return false
        return runCatching {
            AssetsApi.upload(cfg.serverUrl.trimEnd('/'), cfg.token, bytes, mime, httpClient = http)
            true
        }.getOrDefault(false)
    }

    /** Downloads the asset from the server if it is not present locally. */
    suspend fun ensureLocal(sha: String, fallbackMime: String = ""): ByteArray? {
        readLocal(sha)?.let { return it }
        val cfg = configProvider()
        if (cfg.token.isBlank() || sha.isBlank()) return null
        val bytes = runCatching {
            AssetsApi.download(cfg.serverUrl.trimEnd('/'), cfg.token, sha, httpClient = http)
        }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null
        writeLocal(sha, bytes)
        val existing = store.getAsset(sha)
        val mime = existing?.mime?.takeIf { it.isNotBlank() } ?: fallbackMime.ifBlank { "application/octet-stream" }
        val dims = if (mime.startsWith("image/")) imageDimensions(bytes) else (0 to 0)
        store.upsertAsset(
            AssetRef(
                sha256 = sha,
                mime = mime,
                size = bytes.size.toLong(),
                pixelWidth = existing?.pixelWidth?.takeIf { it > 0 } ?: dims.first,
                pixelHeight = existing?.pixelHeight?.takeIf { it > 0 } ?: dims.second,
                dpi = existing?.dpi ?: 96,
            ),
            paths.assetFile(sha).absolutePath,
        )
        return bytes
    }

    private suspend fun registerImage(bytes: ByteArray, mime: String, name: String): AssetRef {
        val sha = sha256Hex(bytes)
        writeLocal(sha, bytes)
        val (w, h) = imageDimensions(bytes)
        val ref = AssetRef(
            sha256 = sha,
            mime = mime,
            size = bytes.size.toLong(),
            pixelWidth = w,
            pixelHeight = h,
            dpi = 96,
        )
        store.upsertAsset(ref, paths.assetFile(sha).absolutePath)
        uploadIfPaired(sha, bytes, mime)
        return ref
    }

    suspend fun importImage(bytes: ByteArray, mime: String, name: String = ""): AssetRef =
        registerImage(bytes, mime.ifBlank { guessMime(name, bytes) }, name)

    suspend fun importPdf(bytes: ByteArray, fileName: String = "document.pdf"): PdfImportResult {
        val pdfSha = sha256Hex(bytes)
        writeLocal(pdfSha, bytes)
        val pdfRef = AssetRef(
            sha256 = pdfSha,
            mime = "application/pdf",
            size = bytes.size.toLong(),
            pixelWidth = 0,
            pixelHeight = 0,
            dpi = 0,
        )
        store.upsertAsset(pdfRef, paths.assetFile(pdfSha).absolutePath)
        uploadIfPaired(pdfSha, bytes, "application/pdf")
        val count = PdfUtil.pageCount(bytes)
        val png = PdfUtil.renderPagePng(bytes, 0)
        val pngRef = registerImage(png, "image/png", "pdf-page-1.png")
        return PdfImportResult(
            pdfSha = pdfSha,
            pdfRef = pdfRef,
            pngRef = pngRef,
            pageCount = count,
            pageIndex = 0,
            fileName = fileName,
        )
    }

    /** Renders [pageIndex] of a stored PDF asset to PNG, uploads+registers it and returns the image ref. */
    suspend fun renderPdfPage(pdfSha: String, pageIndex: Int): AssetRef? {
        val pdfBytes = ensureLocal(pdfSha, "application/pdf") ?: return null
        val png = runCatching { PdfUtil.renderPagePng(pdfBytes, pageIndex) }.getOrNull() ?: return null
        return registerImage(png, "image/png", "pdf-page-${pageIndex + 1}.png")
    }

    /** All locally stored asset bytes (used for export bundles). */
    fun assetsBytesFor(store: LocalStore): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        for (ref in store.listAssets()) {
            val bytes = readLocal(ref.sha256) ?: continue
            out[ref.sha256] = bytes
        }
        return out
    }

    fun close() {
        runCatching { http.close() }
    }
}

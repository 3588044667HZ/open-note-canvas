package ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI

/** Loads images referenced by Markdown (e.g. Cloud Library relative paths or data: URIs). */
typealias MarkdownImageResolver = suspend (String) -> ImageBitmap?

enum class MdLengthUnit { PX, PT, CM, MM, IN, PERCENT }

/** Parsed Pandoc-style image length (e.g. `400pt`, `12px`, `50%`). */
data class MdLength(val value: Double, val unit: MdLengthUnit)

internal const val MD_IMAGE_MAX_DIMENSION_DP = 1600f

private val mdLengthRe = Regex("""^([0-9]+(?:\.[0-9]+)?|\.[0-9]+)\s*(px|pt|cm|mm|in|%)?$""", RegexOption.IGNORE_CASE)
private val mdAttrRe = Regex("""(?:^|\s)(width|height)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s}]+))""", RegexOption.IGNORE_CASE)
private val mdPlaceholderRe = Regex("""MDMATHX+PLACEHOLDER\d+END""")
private val mdSchemeRe = Regex("""^([A-Za-z][A-Za-z0-9+.\-]*):""")
private val mdDataImageHeaderRe = Regex("""^image/[a-z0-9.+\-]+$""", RegexOption.IGNORE_CASE)
private const val MAX_DATA_IMAGE_URI_CHARS = 30_000_000

internal fun parseMdLength(raw: String): MdLength? {
    val s = raw.trim().trim('"', '\'')
    val m = mdLengthRe.matchEntire(s) ?: return null
    val value = m.groupValues[1].toDoubleOrNull() ?: return null
    if (!value.isFinite() || value < 0.0 || value > 100_000.0) return null
    val unit = when (m.groupValues[2].lowercase()) {
        "", "px" -> MdLengthUnit.PX
        "pt" -> MdLengthUnit.PT
        "cm" -> MdLengthUnit.CM
        "mm" -> MdLengthUnit.MM
        "in" -> MdLengthUnit.IN
        "%" -> MdLengthUnit.PERCENT
        else -> return null
    }
    return MdLength(value, unit)
}

/** Converts absolute units to dp (96 dpi CSS px). Percentages are container-relative and return null. */
internal fun mdLengthToDpValue(length: MdLength): Float? = when (length.unit) {
    MdLengthUnit.PX -> length.value.toFloat()
    MdLengthUnit.PT -> (length.value * 96.0 / 72.0).toFloat()
    MdLengthUnit.CM -> (length.value * 96.0 / 2.54).toFloat()
    MdLengthUnit.MM -> (length.value * 96.0 / 25.4).toFloat()
    MdLengthUnit.IN -> (length.value * 96.0).toFloat()
    MdLengthUnit.PERCENT -> null
}

internal data class ParsedMdImage(
    val alt: String,
    val src: String,
    val title: String?,
    val width: MdLength?,
    val height: MdLength?,
    val end: Int,
)

private fun parseMdImageAttributes(body: String): Pair<MdLength?, MdLength?> {
    var width: MdLength? = null
    var height: MdLength? = null
    for (m in mdAttrRe.findAll(body)) {
        val key = m.groupValues[1].lowercase()
        val value = listOf(m.groupValues[2], m.groupValues[3], m.groupValues[4]).firstOrNull { it.isNotEmpty() } ?: continue
        when (key) {
            "width" -> if (width == null) width = parseMdLength(value)
            "height" -> if (height == null) height = parseMdLength(value)
        }
    }
    return width to height
}

/**
 * Parses an image starting at [start] (`![alt](dest "title"){width=.. height=..}`) within [text].
 * Supports `<dest>`, nested parentheses in destinations, escaped characters, quoted titles and
 * Pandoc attribute suffix (`#id .class` are ignored; `width`/`height` are parsed). Returns null on
 * any malformed syntax so callers can fall back to plain text.
 */
internal fun parseMdImageAt(text: String, start: Int): ParsedMdImage? {
    if (start < 0 || start + 1 >= text.length || text[start] != '!' || text[start + 1] != '[') return null
    var i = start + 2
    val alt = StringBuilder()
    var depth = 0
    var closed = -1
    while (i < text.length) {
        val ch = text[i]
        if (ch == '\\' && i + 1 < text.length) {
            alt.append(ch).append(text[i + 1])
            i += 2
            continue
        }
        if (ch == '[') {
            depth++
            alt.append(ch)
            i++
            continue
        }
        if (ch == ']') {
            if (depth == 0) {
                closed = i
                break
            }
            depth--
            alt.append(ch)
            i++
            continue
        }
        alt.append(ch)
        i++
    }
    if (closed < 0 || closed + 1 >= text.length || text[closed + 1] != '(') return null
    var j = closed + 2
    while (j < text.length && text[j].isWhitespace()) j++
    if (j >= text.length) return null
    val dest: String
    if (text[j] == '<') {
        j++
        val sb = StringBuilder()
        var found = false
        while (j < text.length) {
            val ch = text[j]
            if (ch == '\\' && j + 1 < text.length) {
                sb.append(text[j + 1])
                j += 2
                continue
            }
            if (ch == '>') {
                found = true
                j++
                break
            }
            if (ch == '\n' || ch == '<' || ch.code < 32) return null
            sb.append(ch)
            j++
        }
        if (!found) return null
        dest = sb.toString().trim()
    } else {
        val sb = StringBuilder()
        var paren = 0
        while (j < text.length) {
            val ch = text[j]
            if (ch == '\\' && j + 1 < text.length) {
                sb.append(text[j + 1])
                j += 2
                continue
            }
            if (ch == '(') {
                paren++
                sb.append(ch)
                j++
                continue
            }
            if (ch == ')') {
                if (paren == 0) break
                paren--
                sb.append(ch)
                j++
                continue
            }
            if (ch.isWhitespace()) break
            if (ch.code < 32) return null
            sb.append(ch)
            j++
        }
        if (paren != 0) return null
        dest = sb.toString().trim()
    }
    if (dest.isEmpty()) return null
    while (j < text.length && text[j].isWhitespace()) j++
    var title: String? = null
    if (j < text.length && (text[j] == '"' || text[j] == '\'' || text[j] == '(')) {
        val open = text[j]
        val closeCh = if (open == '(') ')' else open
        j++
        val sb = StringBuilder()
        var found = false
        while (j < text.length) {
            val ch = text[j]
            if (ch == '\\' && j + 1 < text.length) {
                sb.append(text[j + 1])
                j += 2
                continue
            }
            if (ch == closeCh) {
                found = true
                j++
                break
            }
            if (ch == '\n') return null
            sb.append(ch)
            j++
        }
        if (!found) return null
        title = sb.toString()
        while (j < text.length && text[j].isWhitespace()) j++
    }
    if (j >= text.length || text[j] != ')') return null
    j++
    var width: MdLength? = null
    var height: MdLength? = null
    var k = j
    while (k < text.length && (text[k] == ' ' || text[k] == '\t')) k++
    if (k < text.length && text[k] == '{') {
        val close = text.indexOf('}', k + 1)
        if (close > k) {
            val parsed = parseMdImageAttributes(text.substring(k + 1, close))
            width = parsed.first
            height = parsed.second
            j = close + 1
        }
    }
    return ParsedMdImage(alt.toString(), dest, title, width, height, j)
}

/** Turns extracted math placeholder tokens back into readable TeX text and strips delimiters. */
internal fun cleanImageAlt(alt: String, mathTokens: Map<String, MathFormula> = emptyMap()): String {
    var s = alt
    if (mathTokens.isNotEmpty()) {
        val ordered = mathTokens.entries.sortedByDescending { it.key.length }
        for ((token, formula) in ordered) {
            if (s.contains(token)) {
                val readable = formula.tex.trim().replace(Regex("""\s+"""), " ").ifBlank {
                    formula.raw.trim().trim('$').removePrefix("\\(").removePrefix("\\[").removeSuffix("\\)").removeSuffix("\\]")
                }
                s = s.replace(token, readable)
            }
        }
    }
    s = mdPlaceholderRe.replace(s, "")
    // Only math parentheses delimiters are stripped here; escaped literal square brackets in
    // image alt text (e.g. `\[y\]`) must be unescaped below instead of being deleted.
    s = s.replace(Regex("""\\\(|\\\)"""), "")
    s = s.replace("$$", "").replace("$", "")
    s = s.replace(Regex("""\\([\\`*_{}\[\]()#+\-.!~|<>])"""), "$1")
    s = s.replace(Regex("""\s+"""), " ").trim()
    return s
}

/**
 * Only `data:image/<subtype>;base64`, `http(s)` URLs and relative/absolute library paths are accepted.
 * Dangerous schemes (`javascript:`, `vbscript:`, `file:`, ...) and protocol-relative/UNC targets
 * are rejected.
 */
internal fun isSafeImageTarget(raw: String): Boolean {
    val s = raw.trim()
    if (s.isEmpty()) return false
    if (s.any { it.code < 32 || it.code == 127 }) return false
    if (s.startsWith("data:", ignoreCase = true)) {
        if (s.length > MAX_DATA_IMAGE_URI_CHARS) return false
        val comma = s.indexOf(',')
        if (comma < 0) return false
        val header = s.substring(5, comma).trim()
        val parts = header.split(';')
        if (parts.isEmpty() || !mdDataImageHeaderRe.matches(parts[0])) return false
        val subtype = parts[0].lowercase()
        if (subtype.contains("svg") || subtype.contains("xml")) return false
        if (parts.drop(1).none { it.trim().equals("base64", ignoreCase = true) }) return false
        return s.substring(comma + 1).isNotBlank()
    }
    if (s.length > 4096) return false
    val scheme = mdSchemeRe.find(s)?.groupValues?.get(1)?.lowercase()
    if (scheme != null) {
        return when (scheme) {
            "http", "https" -> isSafeHttpUrl(s)
            else -> false
        }
    }
    if (s.startsWith("//") || s.startsWith("\\\\")) return false
    return true
}

// ---------------------------------------------------------------- image upload helpers

internal const val IMAGE_UPLOAD_MAX_BYTES: Long = 10L * 1024 * 1024
internal val IMAGE_UPLOAD_EXTENSIONS: List<String> = listOf("png", "jpg", "jpeg", "gif", "webp")

private const val MAX_ATTACHMENT_URL_CHARS = 4096
private const val IMAGE_UPLOAD_ALLOWED_HINT = ".jpg, .jpeg, .png, .gif, .webp"

internal data class ImageUploadCheck(val mime: String?, val error: String?)

private fun expectedImageMimeForExtension(ext: String): String? = when (ext) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    else -> null
}

private fun imageExtensionError(ext: String): ImageUploadCheck {
    val svgNote = if (ext == "svg") " (SVG is not supported)" else ""
    return ImageUploadCheck(null, "Unsupported image type$svgNote. Allowed: $IMAGE_UPLOAD_ALLOWED_HINT")
}

/** Identifies the real image format from its magic bytes; returns null for anything else (incl. SVG). */
internal fun sniffUploadImageMime(head: ByteArray): String? {
    if (head.size >= 4 &&
        head[0] == 0x89.toByte() && head[1] == 0x50.toByte() &&
        head[2] == 0x4E.toByte() && head[3] == 0x47.toByte()
    ) {
        return "image/png"
    }
    if (head.size >= 3 &&
        head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()
    ) {
        return "image/jpeg"
    }
    if (head.size >= 6) {
        val gif = String(head, 0, 6, Charsets.US_ASCII)
        if (gif == "GIF87a" || gif == "GIF89a") return "image/gif"
    }
    if (head.size >= 12) {
        val riff = String(head, 0, 4, Charsets.US_ASCII)
        val webp = String(head, 8, 4, Charsets.US_ASCII)
        if (riff == "RIFF" && webp == "WEBP") return "image/webp"
    }
    return null
}

/**
 * Pure client-side pre-validation for attachment image uploads: allowed extension, non-empty,
 * `<= maxBytes` (default 10 MB), magic bytes matching a supported raster format and matching the
 * declared extension (disguised/mismatched or SVG/other content is rejected).
 */
internal fun validateImageUploadSpec(
    fileName: String,
    sizeBytes: Long,
    head: ByteArray,
    maxBytes: Long = IMAGE_UPLOAD_MAX_BYTES,
): ImageUploadCheck {
    val ext = fileName.trim().substringAfterLast('.', "").lowercase()
    if (ext.isEmpty() || ext !in IMAGE_UPLOAD_EXTENSIONS) return imageExtensionError(ext)
    if (sizeBytes <= 0L) return ImageUploadCheck(null, "Image file is empty")
    if (sizeBytes > maxBytes) {
        val limitMb = maxBytes / (1024L * 1024L)
        return ImageUploadCheck(null, "Image exceeds the $limitMb MB upload limit")
    }
    val mime = sniffUploadImageMime(head)
        ?: return ImageUploadCheck(null, "File is not a valid PNG, JPEG, GIF or WebP image")
    val expected = expectedImageMimeForExtension(ext)
        ?: return ImageUploadCheck(null, "Unsupported image type")
    if (mime != expected) {
        return ImageUploadCheck(null, "File content ($mime) does not match the .$ext extension")
    }
    return ImageUploadCheck(mime, null)
}

/** Filesystem wrapper around [validateImageUploadSpec] (reads only the file size and first 12 bytes). */
internal fun validateImageUploadFile(file: File, maxBytes: Long = IMAGE_UPLOAD_MAX_BYTES): ImageUploadCheck {
    if (!file.exists() || !file.isFile) return ImageUploadCheck(null, "Image file not found")
    val ext = file.name.substringAfterLast('.', "").lowercase()
    if (ext.isEmpty() || ext !in IMAGE_UPLOAD_EXTENSIONS) return imageExtensionError(ext)
    val len = file.length()
    if (len <= 0L) return ImageUploadCheck(null, "Image file is empty")
    if (len > maxBytes) {
        val limitMb = maxBytes / (1024L * 1024L)
        return ImageUploadCheck(null, "Image exceeds the $limitMb MB upload limit")
    }
    val head = try {
        file.inputStream().use { ins ->
            val buf = ByteArray(12)
            val n = ins.read(buf)
            if (n <= 0) ByteArray(0) else buf.copyOf(n)
        }
    } catch (_: Throwable) {
        return ImageUploadCheck(null, "Could not read image file")
    }
    return validateImageUploadSpec(file.name, len, head, maxBytes)
}

private fun defaultPortForScheme(scheme: String): Int = if (scheme.equals("https", ignoreCase = true)) 443 else 80

private fun effectivePort(uri: URI): Int =
    if (uri.port >= 0) uri.port else defaultPortForScheme(uri.scheme ?: "")

/**
 * Normalizes an attachment download path (`/api/attachments/<id>/download`): collapses empty/`.`
 * segments, rejects `..`, backslashes, whitespace, percent-escapes and any other shape. Returns
 * the canonical path or null.
 */
internal fun normalizeAttachmentDownloadPath(rawPath: String): String? {
    if (rawPath.isEmpty() || !rawPath.startsWith("/") || rawPath.startsWith("//")) return null
    if (rawPath.any { it == '\\' || it.code < 32 || it.code == 127 }) return null
    val parts = ArrayList<String>()
    for (seg in rawPath.split('/')) {
        when (seg) {
            "", "." -> Unit
            ".." -> return null
            else -> {
                if (seg.any { it == '%' || it == '?' || it == '#' || it.isWhitespace() }) return null
                parts.add(seg)
            }
        }
    }
    if (parts.size != 4) return null
    if (parts[0] != "api" || parts[1] != "attachments" || parts[3] != "download") return null
    return "/" + parts.joinToString("/")
}

/**
 * Returns the fetchable attachment URL if [raw] is either a root-relative
 * `/api/attachments/<id>/download` path (optionally with query, e.g. `?size=thumb`) or an absolute
 * http(s) URL with the same origin (scheme + host + port) as [baseUrl] and that exact path shape.
 * Every other URL/path (other host/port/scheme, non-attachment paths, userinfo, fragments, `..`
 * traversal, `javascript:`/`file:`/`data:`/protocol-relative) returns null.
 */
internal fun resolveAllowedAttachmentUrl(baseUrl: String, raw: String): String? {
    val base = baseUrl.trim().trimEnd('/')
    if (base.isEmpty()) return null
    val s = raw.trim()
    if (s.isEmpty() || s.length > MAX_ATTACHMENT_URL_CHARS) return null
    if (s.any { it.code < 32 || it.code == 127 || it.isWhitespace() }) return null
    val baseUri = try {
        URI(base)
    } catch (_: Exception) {
        return null
    }
    val baseScheme = baseUri.scheme?.lowercase() ?: return null
    if (baseScheme != "http" && baseScheme != "https") return null
    val baseHost = baseUri.host?.lowercase() ?: return null
    val basePort = effectivePort(baseUri)

    if (s.startsWith("/")) {
        if (s.startsWith("//")) return null
        val uri = try {
            URI(s)
        } catch (_: Exception) {
            return null
        }
        if (uri.scheme != null || uri.rawAuthority != null || uri.rawFragment != null) return null
        val path = normalizeAttachmentDownloadPath(uri.rawPath ?: return null) ?: return null
        val query = uri.rawQuery
        return base + path + if (query != null) "?$query" else ""
    }

    val lower = s.lowercase()
    if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
    val uri = try {
        URI(s)
    } catch (_: Exception) {
        return null
    }
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "http" && scheme != "https") return null
    if (uri.rawUserInfo != null) return null
    val host = uri.host?.lowercase() ?: return null
    if (scheme != baseScheme || host != baseHost || effectivePort(uri) != basePort) return null
    if (uri.rawFragment != null) return null
    val path = normalizeAttachmentDownloadPath(uri.rawPath ?: return null) ?: return null
    val query = uri.rawQuery
    return base + path + if (query != null) "?$query" else ""
}

internal data class MarkdownImageInsertion(val text: String, val selectionStart: Int, val selectionEnd: Int)

private val mdAltWhitespaceRe = Regex("""\s+""")

/** Collapses whitespace/newlines and escapes `\`, `[` and `]` for safe use as Markdown image alt text. */
internal fun escapeMarkdownImageAlt(raw: String): String {
    val collapsed = raw.replace(mdAltWhitespaceRe, " ").trim()
    val sb = StringBuilder(collapsed.length + 8)
    for (ch in collapsed) {
        when (ch) {
            '\\' -> sb.append("\\\\")
            '[' -> sb.append("\\[")
            ']' -> sb.append("\\]")
            else -> if (ch.code >= 32 && ch.code != 127) sb.append(ch)
        }
    }
    return sb.toString()
}

internal fun formatMarkdownImageDestination(url: String): String {
    val u = url.trim().replace("\r", "").replace("\n", "")
    if (u.isEmpty()) return u
    return if (u.any { it.isWhitespace() || it == '(' || it == ')' || it == '<' || it == '>' }) {
        "<" + u.replace("<", "%3C").replace(">", "%3E") + ">"
    } else {
        u
    }
}

internal fun buildMarkdownImageSnippet(alt: String, url: String): String {
    val safeAlt = escapeMarkdownImageAlt(alt).ifBlank { "image" }
    return "![$safeAlt](${formatMarkdownImageDestination(url)})"
}

private fun countLineBreaks(s: String, nl: String): Int {
    var count = 0
    var i = 0
    while (i < s.length) {
        if (s.startsWith(nl, i)) {
            count++
            i += nl.length
        } else if (s[i] == '\r' || s[i] == '\n') {
            count++
            i++
        } else {
            i++
        }
    }
    return count
}

private fun markdownImagePrefix(before: String, nl: String): String {
    if (before.isEmpty()) return ""
    val lastNonWs = before.indexOfLast { !it.isWhitespace() }
    if (lastNonWs < 0) {
        return if (before.contains('\n')) "" else nl
    }
    val breaks = countLineBreaks(before.substring(lastNonWs + 1), nl)
    return when {
        breaks >= 2 -> ""
        breaks == 1 -> nl
        else -> nl + nl
    }
}

private fun markdownImageSuffix(after: String, nl: String): String {
    if (after.isBlank()) return ""
    return when {
        after.startsWith(nl + nl) -> ""
        after.startsWith(nl) -> nl
        else -> nl + nl
    }
}

/**
 * Inserts a standalone `![alt](url)` paragraph at the current selection/cursor without touching
 * text outside the selection. Selected non-blank text becomes the alt (otherwise [alt] is used,
 * with `[`/`]`/`\\` escaped and whitespace collapsed) and is replaced. Blank-line separation is
 * added only when missing, existing newline style (LF/CRLF) is preserved, and the returned
 * selection is placed right after the inserted snippet.
 */
internal fun insertMarkdownImage(
    text: String,
    selectionStart: Int,
    selectionEnd: Int,
    alt: String,
    url: String,
): MarkdownImageInsertion {
    val len = text.length
    val start = minOf(selectionStart, selectionEnd).coerceIn(0, len)
    val end = maxOf(selectionStart, selectionEnd).coerceIn(0, len)
    val before = text.substring(0, start)
    val selected = text.substring(start, end)
    val after = text.substring(end)
    val nl = if (text.contains("\r\n")) "\r\n" else "\n"
    val altSource = if (selected.isNotBlank()) selected else alt
    val snippet = buildMarkdownImageSnippet(altSource, url)
    val prefix = markdownImagePrefix(before, nl)
    val suffix = markdownImageSuffix(after, nl)
    val out = before + prefix + snippet + suffix + after
    val cursor = before.length + prefix.length + snippet.length
    return MarkdownImageInsertion(out, cursor, cursor)
}

internal data class ImageDisplaySize(val widthDp: Float, val heightDp: Float)

internal fun computeMarkdownImageSize(
    naturalWidthPx: Int,
    naturalHeightPx: Int,
    width: MdLength?,
    height: MdLength?,
    containerWidthDp: Float,
    density: Float,
): ImageDisplaySize {
    val maxW = if (containerWidthDp.isFinite() && containerWidthDp > 0f) containerWidthDp else 320f
    val nw = naturalWidthPx.coerceAtLeast(1).toFloat()
    val nh = naturalHeightPx.coerceAtLeast(1).toFloat()
    val aspect = nw / nh
    val d = density.coerceAtLeast(0.01f)
    val naturalW = nw / d
    val naturalH = nh / d
    val maxH = MD_IMAGE_MAX_DIMENSION_DP

    fun attrWidth(len: MdLength?): Float? = when (len?.unit) {
        null -> null
        MdLengthUnit.PERCENT -> maxW * (len.value.toFloat() / 100f)
        else -> mdLengthToDpValue(len)
    }

    fun attrHeight(len: MdLength?): Float? = when (len?.unit) {
        null, MdLengthUnit.PERCENT -> null
        else -> mdLengthToDpValue(len)
    }

    val wAttr = attrWidth(width)?.takeIf { it.isFinite() && it > 0f }?.coerceIn(1f, maxW)
    val hAttr = attrHeight(height)?.takeIf { it.isFinite() && it > 0f }?.coerceIn(1f, maxH)
    return when {
        wAttr != null && hAttr != null -> ImageDisplaySize(wAttr, hAttr)
        wAttr != null -> {
            val h = (wAttr / aspect).coerceIn(1f, maxH)
            val w = if (wAttr / aspect > maxH) (h * aspect).coerceIn(1f, maxW) else wAttr
            ImageDisplaySize(w, h)
        }
        hAttr != null -> {
            var h = hAttr
            var w = h * aspect
            if (w > maxW) {
                w = maxW
                h = (w / aspect).coerceIn(1f, maxH)
            }
            ImageDisplaySize(w.coerceAtLeast(1f), h.coerceAtLeast(1f))
        }
        else -> {
            val w = naturalW.coerceIn(1f, maxW)
            val h = (w / aspect).coerceIn(1f, maxH)
            val finalW = if (w / aspect > maxH) (h * aspect).coerceIn(1f, maxW) else w
            ImageDisplaySize(finalW, h)
        }
    }
}

private sealed interface MarkdownImageLoadState {
    data object Loading : MarkdownImageLoadState
    data object NotLoaded : MarkdownImageLoadState
    data object NotFound : MarkdownImageLoadState
    data class Loaded(val bitmap: ImageBitmap) : MarkdownImageLoadState
}

@Composable
internal fun MarkdownImageBlock(
    image: MdBlock.Image,
    formulaByToken: Map<String, MathFormula>,
    imageResolver: MarkdownImageResolver?,
    modifier: Modifier = Modifier,
) {
    val alt = remember(image.alt, formulaByToken) {
        cleanImageAlt(image.alt, formulaByToken).ifBlank { "Image" }
    }
    val title = remember(image.title) { image.title?.let { cleanImageAlt(it, formulaByToken) } }
    val loadState by produceState<MarkdownImageLoadState>(
        initialValue = if (imageResolver == null) MarkdownImageLoadState.NotLoaded else MarkdownImageLoadState.Loading,
        key1 = image.src,
        key2 = imageResolver,
    ) {
        if (imageResolver == null) {
            value = MarkdownImageLoadState.NotLoaded
            return@produceState
        }
        value = MarkdownImageLoadState.Loading
        val bitmap = try {
            withContext(Dispatchers.IO) { imageResolver(image.src) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        value = if (bitmap != null) MarkdownImageLoadState.Loaded(bitmap) else MarkdownImageLoadState.NotFound
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val containerWidth = if (maxWidth.value.isFinite() && maxWidth.value > 0f) maxWidth else 320.dp
        val density = LocalDensity.current
        when (val state = loadState) {
            is MarkdownImageLoadState.Loaded -> {
                val size = computeMarkdownImageSize(
                    naturalWidthPx = state.bitmap.width,
                    naturalHeightPx = state.bitmap.height,
                    width = image.width,
                    height = image.height,
                    containerWidthDp = containerWidth.value,
                    density = density.density,
                )
                Image(
                    bitmap = state.bitmap,
                    contentDescription = alt,
                    modifier = Modifier
                        .size(size.widthDp.coerceAtLeast(1f).dp, size.heightDp.coerceAtLeast(1f).dp)
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, PanelBorder, RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Fit,
                )
            }
            else -> {
                val loading = state is MarkdownImageLoadState.Loading
                val status = when (state) {
                    MarkdownImageLoadState.Loading -> "Loading image…"
                    MarkdownImageLoadState.NotLoaded -> "Image not loaded"
                    else -> "Image not found"
                }
                val widthAttr = when (image.width?.unit) {
                    null -> null
                    MdLengthUnit.PERCENT -> containerWidth * (image.width.value.toFloat() / 100f)
                    else -> mdLengthToDpValue(image.width)?.dp
                }?.takeIf { it.value.isFinite() && it.value > 0f }?.coerceAtMost(containerWidth)
                MarkdownImagePlaceholderCard(
                    alt = alt,
                    src = image.src,
                    title = title,
                    status = status,
                    loading = loading,
                    width = widthAttr ?: containerWidth,
                )
            }
        }
    }
}

@Composable
private fun MarkdownImagePlaceholderCard(
    alt: String,
    src: String,
    title: String?,
    status: String,
    loading: Boolean,
    width: Dp,
) {
    Column(
        modifier = Modifier
            .width(width)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFF8FAFC))
            .border(1.dp, PanelBorder, RoundedCornerShape(10.dp))
            .semantics { contentDescription = alt }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                status,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (loading) InkBlue else MutedText,
            )
        }
        Text(
            alt,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = InkSlate,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            if (title.isNullOrBlank()) src else "$title · $src",
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = MutedText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

package data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import ui.formatMarkdownImageDestination
import ui.markdownFenceMarker
import ui.validateImageUploadFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/** One inline Markdown image occurrence: `![alt](dest "title"){attrs}`. */
data class MarkdownImageSpan(
    val alt: String,
    /** Destination as Markdown sees it (escapes resolved; angle brackets stripped). */
    val dest: String,
    /** Start of the destination token in the source text (includes `<` for `<dest>`). */
    val destStart: Int,
    /** Exclusive end of the destination token (includes `>` for `<dest>`). */
    val destEnd: Int,
    val imageStart: Int,
    val imageEnd: Int,
)

data class MarkdownUploadedAttachment(
    val attachId: String,
    val url: String,
    val localPath: String,
    val sourceDest: String,
)

data class MarkdownSkippedImage(
    val dest: String,
    val resolvedPath: String?,
    val reason: String,
)

data class PreparedMarkdownUpload(
    val bytes: ByteArray,
    val uploaded: List<MarkdownUploadedAttachment>,
    val skipped: List<MarkdownSkippedImage>,
    /** Number of image destinations rewritten to attachment URLs. */
    val rewrittenCount: Int,
    /** Number of local relative image references found (including repeated/skipped ones). */
    val localRefCount: Int,
)

class MarkdownAttachmentUploadException(
    val imageName: String,
    val reason: String,
    cause: Throwable? = null,
) : Exception("Image attachment upload failed: $imageName: $reason", cause)

private val mdUploadSchemeRe = Regex("""^[A-Za-z][A-Za-z0-9+.\-]*:""")
private val mdUploadDriveRe = Regex("""^[A-Za-z]:""")
private const val MD_ASCII_PUNCTUATION = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"

/**
 * Scans inline Markdown images (`![alt](dest "title"){attrs}`) while skipping fenced code blocks
 * (``` / ~~~) and inline code spans. Reference-style images (`![alt][ref]`) are not scanned.
 * Alt text may contain nested brackets, escapes and math (`\(...\)`); destinations may be
 * `<...>` or bare with balanced parentheses / escapes; titles and `{...}` attributes are skipped.
 */
fun scanMarkdownImageSpans(text: String): List<MarkdownImageSpan> {
    val spans = ArrayList<MarkdownImageSpan>()
    var pos = 0
    var fence: String? = null
    while (pos <= text.length) {
        val nl = text.indexOf('\n', pos)
        val rawEnd = if (nl < 0) text.length else nl
        val lineEnd = if (rawEnd > pos && text[rawEnd - 1] == '\r') rawEnd - 1 else rawEnd
        val trimmed = text.substring(pos, lineEnd).trim()
        val fm = markdownFenceMarker(trimmed)
        if (fence != null) {
            if (trimmed.startsWith(fence) && trimmed.drop(fence.length).trim().isEmpty()) fence = null
        } else if (fm != null) {
            fence = fm
        } else {
            scanInlineImagesInLine(text, pos, lineEnd, spans)
        }
        if (nl < 0) break
        pos = nl + 1
    }
    return spans
}

private fun scanInlineImagesInLine(text: String, start: Int, end: Int, out: MutableList<MarkdownImageSpan>) {
    var i = start
    while (i < end) {
        val c = text[i]
        if (c == '\\' && i + 1 < end) {
            i += 2
            continue
        }
        if (c == '`') {
            var run = 0
            while (i + run < end && text[i + run] == '`') run++
            val close = findClosingBacktickRun(text, i + run, end, run)
            if (close >= 0) {
                i = close + run
                continue
            }
            i += run
            continue
        }
        if (c == '!' && i + 1 < end && text[i + 1] == '[') {
            val parsed = parseImageSpanAt(text, i, end)
            if (parsed != null) {
                out.add(parsed)
                i = parsed.imageEnd
                continue
            }
        }
        i++
    }
}

private fun findClosingBacktickRun(text: String, from: Int, limit: Int, run: Int): Int {
    var i = from
    while (i < limit) {
        if (text[i] == '`') {
            var j = i
            while (j < limit && text[j] == '`') j++
            if (j - i == run) return i
            i = j
        } else {
            i++
        }
    }
    return -1
}

private fun unescapeMarkdownDestination(raw: String): String {
    if ('\\' !in raw) return raw
    val sb = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        val ch = raw[i]
        if (ch == '\\' && i + 1 < raw.length && raw[i + 1] in MD_ASCII_PUNCTUATION) {
            sb.append(raw[i + 1])
            i += 2
            continue
        }
        sb.append(ch)
        i++
    }
    return sb.toString()
}

private fun parseImageSpanAt(text: String, start: Int, limit: Int): MarkdownImageSpan? {
    if (start + 1 >= limit || text[start] != '!' || text[start + 1] != '[') return null
    var i = start + 2
    val alt = StringBuilder()
    var depth = 0
    var closed = -1
    while (i < limit) {
        val ch = text[i]
        if (ch == '\\' && i + 1 < limit) {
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
    if (closed < 0 || closed + 1 >= limit || text[closed + 1] != '(') return null
    var j = closed + 2
    while (j < limit && text[j].isWhitespace()) j++
    if (j >= limit) return null
    val destStart: Int
    val destEnd: Int
    val destRaw: String
    if (text[j] == '<') {
        val sb = StringBuilder()
        var k = j + 1
        var found = false
        while (k < limit) {
            val ch = text[k]
            if (ch == '\\' && k + 1 < limit) {
                sb.append(ch).append(text[k + 1])
                k += 2
                continue
            }
            if (ch == '>') {
                found = true
                k++
                break
            }
            if (ch == '<' || ch.code < 32) return null
            sb.append(ch)
            k++
        }
        if (!found) return null
        destStart = j
        destEnd = k
        destRaw = sb.toString().trim()
    } else {
        val sb = StringBuilder()
        var paren = 0
        var k = j
        while (k < limit) {
            val ch = text[k]
            if (ch == '\\' && k + 1 < limit) {
                sb.append(ch).append(text[k + 1])
                k += 2
                continue
            }
            if (ch == '(') {
                paren++
                sb.append(ch)
                k++
                continue
            }
            if (ch == ')') {
                if (paren == 0) break
                paren--
                sb.append(ch)
                k++
                continue
            }
            if (ch.isWhitespace()) break
            if (ch.code < 32) return null
            sb.append(ch)
            k++
        }
        if (paren != 0) return null
        destStart = j
        destEnd = k
        destRaw = sb.toString().trim()
    }
    val dest = unescapeMarkdownDestination(destRaw)
    if (dest.isEmpty()) return null
    var k = destEnd
    while (k < limit && text[k].isWhitespace()) k++
    if (k < limit && (text[k] == '"' || text[k] == '\'' || text[k] == '(')) {
        val open = text[k]
        val closeCh = if (open == '(') ')' else open
        k++
        var found = false
        while (k < limit) {
            val ch = text[k]
            if (ch == '\\' && k + 1 < limit) {
                k += 2
                continue
            }
            if (ch == closeCh) {
                found = true
                k++
                break
            }
            k++
        }
        if (!found) return null
        while (k < limit && text[k].isWhitespace()) k++
    }
    if (k >= limit || text[k] != ')') return null
    k++
    var m = k
    while (m < limit && (text[m] == ' ' || text[m] == '\t')) m++
    if (m < limit && text[m] == '{') {
        val close = text.indexOf('}', m + 1)
        if (close in (m + 1) until limit) k = close + 1
    }
    return MarkdownImageSpan(alt.toString(), dest, destStart, destEnd, start, k)
}

/**
 * True when [dest] is a relative local path eligible for attachment upload: not an http(s)/data/
 * javascript/file scheme, not protocol-relative/UNC, not absolute (`/...`), not `/api/...`.
 */
fun isRelativeLocalMarkdownImageDest(dest: String): Boolean {
    val s = dest.trim()
    if (s.isEmpty()) return false
    if (s.any { it.code < 32 || it.code == 127 }) return false
    if (s.startsWith("//") || s.startsWith("\\\\")) return false
    if (s.startsWith("/")) return false
    if (s.startsWith("#") || s.startsWith("?")) return false
    if (mdUploadSchemeRe.containsMatchIn(s)) return false
    return true
}

/** Percent-decodes `%XX` UTF-8 sequences without treating `+` as a space. */
fun percentDecodeMarkdownPath(raw: String): String {
    if ('%' !in raw) return raw
    val out = StringBuilder(raw.length)
    val pending = ByteArrayOutputStream()
    fun flush() {
        if (pending.size() > 0) {
            out.append(String(pending.toByteArray(), Charsets.UTF_8))
            pending.reset()
        }
    }
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        if (c == '%' && i + 2 < raw.length) {
            val hi = Character.digit(raw[i + 1], 16)
            val lo = Character.digit(raw[i + 2], 16)
            if (hi >= 0 && lo >= 0) {
                pending.write((hi shl 4) or lo)
                i += 3
                continue
            }
        }
        flush()
        out.append(c)
        i++
    }
    flush()
    return out.toString()
}

/**
 * Resolves a local relative image destination against the Markdown file's parent directory
 * (`sourceFile.parentFile + dest`). Returns the normalized candidate (which may not exist yet),
 * or null when [dest] is not a relative local path.
 */
fun resolveLocalMarkdownImageCandidate(sourceFile: File, dest: String): File? {
    if (!isRelativeLocalMarkdownImageDest(dest)) return null
    val decoded = percentDecodeMarkdownPath(dest.trim()).replace('\\', '/')
    if (decoded.isEmpty() || decoded.startsWith("/") || mdUploadDriveRe.containsMatchIn(decoded)) return null
    val base = sourceFile.absoluteFile.parentFile ?: return null
    return File(base, decoded).normalize()
}

private fun localFileKey(file: File): String {
    val path = runCatching { file.canonicalPath }.getOrElse { file.absoluteFile.normalize().path }
    return if (File.separatorChar == '\\') path.lowercase(Locale.ROOT) else path
}

private suspend fun rollbackUploadedAttachments(
    uploaded: List<MarkdownUploadedAttachment>,
    deleteUploaded: suspend (String) -> Unit,
) {
    if (uploaded.isEmpty()) return
    withContext(NonCancellable) {
        for (a in uploaded) {
            runCatching { deleteUploaded(a.attachId) }
        }
    }
}

/**
 * Rewrites local relative image destinations in a Markdown file to attachment URLs returned by
 * [upload]. Missing/oversized/unsupported images are skipped (original dest kept) and reported in
 * skipped warnings. Each unique local image is uploaded once even when referenced multiple times.
 * If any upload fails (or is canceled), previously uploaded attachments are deleted best-effort
 * and the whole operation throws (no partial result). The source file is never modified.
 */
suspend fun prepareMarkdownUpload(
    sourceFile: File,
    upload: suspend (File) -> UploadedMarkdownImage,
    deleteUploaded: suspend (String) -> Unit = {},
    isCanceled: () -> Boolean = { false },
    onProgress: (Int, Int) -> Unit = { _, _ -> },
): PreparedMarkdownUpload {
    val rawBytes = try {
        sourceFile.readBytes()
    } catch (e: Throwable) {
        throw IllegalStateException("Could not read Markdown file: ${sourceFile.name}")
    }
    val text = decodeMarkdownBytes(rawBytes)
    val spans = scanMarkdownImageSpans(text)

    val ready = LinkedHashMap<String, File>()
    val skippedByKey = HashMap<String, String>()
    val warnings = ArrayList<MarkdownSkippedImage>()
    val occurrences = ArrayList<Pair<MarkdownImageSpan, String?>>()
    var localRefCount = 0

    for (span in spans) {
        if (!isRelativeLocalMarkdownImageDest(span.dest)) {
            occurrences.add(span to null)
            continue
        }
        val candidate = resolveLocalMarkdownImageCandidate(sourceFile, span.dest)
        if (candidate == null) {
            occurrences.add(span to null)
            continue
        }
        localRefCount++
        val key = localFileKey(candidate)
        if (key !in ready && key !in skippedByKey) {
            val check = validateImageUploadFile(candidate)
            if (check.error != null) {
                skippedByKey[key] = check.error
                warnings.add(MarkdownSkippedImage(span.dest, candidate.path, check.error))
            } else {
                ready[key] = candidate
            }
        }
        occurrences.add(span to key)
    }

    val uploaded = ArrayList<MarkdownUploadedAttachment>()
    val urls = HashMap<String, String>()
    var done = 0
    try {
        for ((key, imageFile) in ready) {
            if (isCanceled()) throw CloudUploadPreparationCanceled()
            onProgress(done, ready.size)
            val result = try {
                upload(imageFile)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudUploadPreparationCanceled) {
                throw e
            } catch (e: Throwable) {
                val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                throw MarkdownAttachmentUploadException(imageFile.name, reason, e)
            }
            if (result.attachId.isNotBlank()) {
                uploaded.add(
                    MarkdownUploadedAttachment(
                        attachId = result.attachId,
                        url = result.url,
                        localPath = imageFile.absolutePath,
                        sourceDest = imageFile.name,
                    ),
                )
            }
            if (result.attachId.isBlank() || result.url.isBlank()) {
                throw MarkdownAttachmentUploadException(imageFile.name, "Server returned an incomplete attachment response")
            }
            urls[key] = result.url
            done++
            onProgress(done, ready.size)
            if (isCanceled()) throw CloudUploadPreparationCanceled()
        }
    } catch (e: Throwable) {
        rollbackUploadedAttachments(uploaded, deleteUploaded)
        throw e
    }

    val sb = StringBuilder(text.length + 64 * uploaded.size)
    var cursor = 0
    var rewritten = 0
    for ((span, key) in occurrences) {
        if (key == null) continue
        val url = urls[key] ?: continue
        if (span.destStart < cursor) continue
        sb.append(text, cursor, span.destStart)
        sb.append(formatMarkdownImageDestination(url))
        cursor = span.destEnd
        rewritten++
    }
    sb.append(text, cursor, text.length)
    val outBytes = encodeMarkdownText(sb.toString())
    return PreparedMarkdownUpload(
        bytes = outBytes,
        uploaded = uploaded,
        skipped = warnings,
        rewrittenCount = rewritten,
        localRefCount = localRefCount,
    )
}

package ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.scilab.forge.jlatexmath.TeXConstants
import org.scilab.forge.jlatexmath.TeXFormula
import java.awt.Color as AwtColor
import java.awt.Font as AwtFont
import java.awt.RenderingHints
import java.awt.image.BufferedImage

/** One extracted math formula. [raw] keeps the original source (including delimiters). */
data class MathFormula(
    val token: String,
    val tex: String,
    val display: Boolean,
    val raw: String,
)

/** Result of extracting formulas from Markdown before Markdown parsing. */
data class ExtractedMarkdown(
    val original: String,
    val withPlaceholders: String,
    val items: List<MathFormula>,
) {
    fun formulaMap(): Map<String, MathFormula> = items.associateBy { it.token }
}

/**
 * Pure Markdown math scanner/extractor. Supports inline `$...$`, display `$$...$$`,
 * inline `\(...\)` and display `\[...\]`. Fenced code blocks and inline code spans are skipped;
 * `\$` is honored; single `$` rejects whitespace/currency false positives. Display formulas are
 * replaced with a token placed on its own paragraph so Markdown parsing cannot merge them with
 * surrounding text. Tokens contain only ASCII letters/digits and use a prefix absent from source.
 */
object MarkdownMath {
    private const val TOKEN_BASE_PREFIX = "MDMATHX"

    private fun isMdSpace(ch: Char): Boolean =
        ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '\u000C' || ch == '\u00A0'

    private fun uniquePrefix(source: String): String {
        var prefix = TOKEN_BASE_PREFIX
        while (source.contains(prefix)) prefix += "X"
        return prefix
    }

    private fun findClosingDelimiter(source: String, from: Int, close: Char): Int {
        var j = from
        while (j + 1 < source.length) {
            if (source[j] == '\\') {
                if (source[j + 1] == close) return j
                j += 2
            } else {
                j++
            }
        }
        return -1
    }

    private fun findClosingDoubleDollar(source: String, from: Int): Int {
        var j = from
        while (j + 1 < source.length) {
            if (source[j] == '\\') {
                j += 2
                continue
            }
            if (source[j] == '$' && source[j + 1] == '$') return j
            j++
        }
        return -1
    }

    private fun findClosingSingleDollar(source: String, from: Int): Int {
        var j = from
        val n = source.length
        while (j < n) {
            val ch = source[j]
            if (ch == '\n' || ch == '\r') break
            if (ch == '\\') {
                j += 2
                continue
            }
            if (ch == '$') {
                if (j > from && !isMdSpace(source[j - 1])) {
                    val content = source.substring(from, j)
                    if (content.isNotBlank()) {
                        val after = if (j + 1 < n) source[j + 1] else '\u0000'
                        if (after == '\u0000' || after !in '0'..'9') return j
                    }
                }
            }
            j++
        }
        return -1
    }

    private data class Fence(val char: Char, val length: Int, val lineEnd: Int)

    private fun matchFenceLine(source: String, start: Int): Fence? {
        var lineEnd = source.indexOf('\n', start)
        if (lineEnd < 0) lineEnd = source.length
        val line = source.substring(start, lineEnd).trimEnd('\r')
        var p = 0
        while (p < line.length && p < 3 && line[p] == ' ') p++
        if (p >= line.length) return null
        val fc = line[p]
        if (fc != '`' && fc != '~') return null
        var len = 0
        while (p + len < line.length && line[p + len] == fc) len++
        if (len < 3) return null
        if (fc == '`' && line.indexOf('`', p + len) >= 0) return null
        return Fence(fc, len, lineEnd)
    }

    private fun findFenceEnd(source: String, fence: Fence): Int {
        var pos = if (fence.lineEnd < source.length) fence.lineEnd + 1 else source.length
        while (pos < source.length) {
            var le = source.indexOf('\n', pos)
            if (le < 0) le = source.length
            val line = source.substring(pos, le).trimEnd('\r')
            var p = 0
            while (p < line.length && p < 3 && line[p] == ' ') p++
            var run = 0
            while (p + run < line.length && line[p + run] == fence.char) run++
            if (run >= fence.length) {
                var rest = p + run
                var ok = true
                while (rest < line.length) {
                    val ch = line[rest]
                    if (ch != ' ' && ch != '\t') {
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

    private fun appendDisplayToken(out: StringBuilder, source: String, start: Int, end: Int, token: String) {
        val n = source.length
        var lineStart = start
        while (lineStart > 0 && source[lineStart - 1] != '\n') lineStart--
        val prefix = source.substring(lineStart, start)
        val prefixHasContent = prefix.any { it != ' ' && it != '\t' && it != '\r' }
        if (prefixHasContent) {
            out.append("\n\n")
        } else if (lineStart > 0) {
            val prevEnd = lineStart - 1
            var prevStart = prevEnd
            while (prevStart > 0 && source[prevStart - 1] != '\n') prevStart--
            val prevLine = source.substring(prevStart, prevEnd).trimEnd('\r')
            if (prevLine.isNotBlank()) out.append('\n')
        }
        out.append(token)

        var k = end
        while (k < n && (source[k] == ' ' || source[k] == '\t' || source[k] == '\r')) k++
        if (k >= n) return
        if (source[k] != '\n') {
            out.append("\n\n")
        } else {
            val nextStart = k + 1
            var nextEnd = source.indexOf('\n', nextStart)
            if (nextEnd < 0) nextEnd = n
            val nextLine = source.substring(nextStart, nextEnd).trimEnd('\r')
            if (nextLine.isNotBlank()) out.append('\n')
        }
    }

    fun extract(markdown: String): ExtractedMarkdown {
        val items = mutableListOf<MathFormula>()
        val prefix = uniquePrefix(markdown)
        fun nextToken(): String = prefix + "PLACEHOLDER" + items.size + "END"
        val out = StringBuilder(markdown.length + 32)
        val n = markdown.length
        var i = 0
        var atLineStart = true

        while (i < n) {
            if (atLineStart) {
                val fence = matchFenceLine(markdown, i)
                if (fence != null) {
                    val end = findFenceEnd(markdown, fence)
                    out.append(markdown, i, end)
                    i = end
                    atLineStart = false
                    continue
                }
                atLineStart = false
            }
            val c = markdown[i]
            if (c == '\n') {
                out.append(c)
                i++
                atLineStart = true
                continue
            }
            if (c == '\r') {
                out.append(c)
                i++
                continue
            }
            if (c == '`') {
                var k = 0
                while (i + k < n && markdown[i + k] == '`') k++
                var j = i + k
                var close = -1
                while (j < n) {
                    if (markdown[j] == '`') {
                        var r = 0
                        while (j + r < n && markdown[j + r] == '`') r++
                        if (r == k) {
                            close = j + r
                            break
                        }
                        j += r
                    } else {
                        j++
                    }
                }
                if (close >= 0) {
                    out.append(markdown, i, close)
                    i = close
                } else {
                    out.append(markdown, i, i + k)
                    i += k
                }
                continue
            }
            if (c == '\\') {
                if (i + 1 < n) {
                    val next = markdown[i + 1]
                    if (next == '(') {
                        val close = findClosingDelimiter(markdown, i + 2, ')')
                        if (close > i + 1) {
                            val inner = markdown.substring(i + 2, close)
                            if (inner.isNotBlank()) {
                                val token = nextToken()
                                val tex = inner.replace("\r\n", "\n").replace('\r', '\n').trim()
                                val raw = markdown.substring(i, close + 2)
                                items.add(MathFormula(token, tex, display = false, raw = raw))
                                out.append(token)
                                i = close + 2
                                continue
                            }
                        }
                        out.append(markdown, i, i + 2)
                        i += 2
                        continue
                    }
                    if (next == '[') {
                        val close = findClosingDelimiter(markdown, i + 2, ']')
                        if (close > i + 1) {
                            val inner = markdown.substring(i + 2, close)
                            if (inner.isNotBlank()) {
                                val token = nextToken()
                                val tex = inner.replace("\r\n", "\n").replace('\r', '\n').trim()
                                val raw = markdown.substring(i, close + 2)
                                items.add(MathFormula(token, tex, display = true, raw = raw))
                                appendDisplayToken(out, markdown, i, close + 2, token)
                                i = close + 2
                                continue
                            }
                        }
                        out.append(markdown, i, i + 2)
                        i += 2
                        continue
                    }
                    out.append(markdown, i, i + 2)
                    i += 2
                    continue
                }
                out.append(c)
                i++
                continue
            }
            if (c == '$') {
                if (i + 1 < n && markdown[i + 1] == '$') {
                    val close = findClosingDoubleDollar(markdown, i + 2)
                    if (close >= i + 2) {
                        val inner = markdown.substring(i + 2, close)
                        if (inner.isNotBlank()) {
                            val token = nextToken()
                            val tex = inner.replace("\r\n", "\n").replace('\r', '\n').trim()
                            val raw = markdown.substring(i, close + 2)
                            items.add(MathFormula(token, tex, display = true, raw = raw))
                            appendDisplayToken(out, markdown, i, close + 2, token)
                            i = close + 2
                            continue
                        }
                    }
                    out.append("$$")
                    i += 2
                    continue
                }
                if (i + 1 < n && !isMdSpace(markdown[i + 1])) {
                    val close = findClosingSingleDollar(markdown, i + 1)
                    if (close > i + 1) {
                        val inner = markdown.substring(i + 1, close)
                        if (inner.isNotBlank()) {
                            val token = nextToken()
                            val tex = inner.replace("\r\n", "\n").replace('\r', '\n').trim()
                            val raw = markdown.substring(i, close + 1)
                            items.add(MathFormula(token, tex, display = false, raw = raw))
                            out.append(token)
                            i = close + 1
                            continue
                        }
                    }
                }
                out.append(c)
                i++
                continue
            }
            out.append(c)
            i++
        }
        return ExtractedMarkdown(markdown, out.toString(), items)
    }

    /** Restores placeholder tokens in [withPlaceholders] back to each formula's original source. */
    fun restoreRaw(withPlaceholders: String, items: List<MathFormula>): String {
        if (items.isEmpty()) return withPlaceholders
        val map = items.associateBy { it.token }
        val tokens = map.keys.sortedByDescending { it.length }
        val sb = StringBuilder(withPlaceholders.length)
        var i = 0
        val n = withPlaceholders.length
        while (i < n) {
            var matched: MathFormula? = null
            for (t in tokens) {
                if (withPlaceholders.startsWith(t, i)) {
                    matched = map[t]
                    break
                }
            }
            if (matched != null) {
                sb.append(matched.raw)
                i += matched.token.length
            } else {
                sb.append(withPlaceholders[i])
                i++
            }
        }
        return sb.toString()
    }
}

/** Result of rendering one formula to a transparent bitmap. [error] is true for fallback images. */
data class MathRenderResult(
    val bitmap: ImageBitmap,
    val widthPx: Int,
    val heightPx: Int,
    val error: Boolean,
)

/**
 * Offline, bounded JLaTeXMath renderer with a synchronized LRU cache keyed by
 * tex + fontSizePx + color + display. Failures (bad TeX, forbidden macros, oversize results)
 * fall back to a readable monospace image instead of throwing. No network or shell access.
 */
object MarkdownMathRenderer {
    const val MAX_CACHE_ENTRIES = 256
    const val MAX_CACHE_PIXELS = 8_000_000L
    const val MAX_TEX_CHARS = 16_000
    const val MAX_IMAGE_SIDE = 12_000
    const val MAX_IMAGE_PIXELS = 2_000_000L

    private data class CacheKey(
        val tex: String,
        val fontSizePx: Float,
        val colorArgb: Int,
        val display: Boolean,
    )

    private val lock = Any()
    private val cache = LinkedHashMap<CacheKey, MathRenderResult>(64, 0.75f, true)
    private var cachedPixels = 0L

    private val forbiddenMacro = Regex(
        """\\(?:href|url|includegraphics|html|htmlClass|htmlId|htmlStyle|cssId|class|style|input|include|includeonly|write|openout|openin|read|catcode|special|usepackage|require|newcommand|renewcommand|providecommand|def|edef|gdef|xdef|let|futurelet|csname|method|jlm|execute|directlua)(?![A-Za-z])""",
    )

    private fun isForbidden(tex: String): Boolean = forbiddenMacro.containsMatchIn(tex)

    private fun hasUnbalancedBraces(tex: String): Boolean {
        var depth = 0
        var i = 0
        val n = tex.length
        while (i < n) {
            val ch = tex[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (ch == '{') {
                depth++
                if (depth > 200) return true
            } else if (ch == '}') {
                depth--
                if (depth < 0) return true
            }
            i++
        }
        return depth != 0
    }

    internal fun cacheSize(): Int = synchronized(lock) { cache.size }

    fun render(
        tex: String,
        fontSizePx: Float,
        colorArgb: Int,
        display: Boolean,
    ): MathRenderResult = synchronized(lock) {
        val cleanTex = tex.trim()
        val sizePx = fontSizePx.coerceIn(6f, 96f)
        val key = CacheKey(cleanTex, sizePx, colorArgb, display)
        cache[key]?.let { return it }
        val result = renderUncached(cleanTex, sizePx, colorArgb, display)
        cache[key] = result
        cachedPixels += result.widthPx.toLong() * result.heightPx.toLong()
        val it = cache.entries.iterator()
        while (cache.size > MAX_CACHE_ENTRIES || cachedPixels > MAX_CACHE_PIXELS) {
            if (cache.size <= 1 || !it.hasNext()) break
            val entry = it.next()
            cachedPixels -= entry.value.widthPx.toLong() * entry.value.heightPx.toLong()
            it.remove()
        }
        result
    }

    fun render(
        formula: MathFormula,
        fontSizePx: Float,
        color: androidx.compose.ui.graphics.Color,
    ): MathRenderResult = render(formula.tex, fontSizePx, color.toArgb(), formula.display)

    private fun renderUncached(tex: String, sizePx: Float, colorArgb: Int, display: Boolean): MathRenderResult {
        if (tex.isEmpty() || tex.length > MAX_TEX_CHARS || isForbidden(tex) || hasUnbalancedBraces(tex)) {
            return renderFallback(tex, sizePx, colorArgb, display)
        }
        return try {
            val formula = TeXFormula(tex)
            val style = if (display) TeXConstants.STYLE_DISPLAY else TeXConstants.STYLE_TEXT
            val icon = formula.createTeXIcon(style, sizePx)
            val w = icon.iconWidth
            val h = icon.iconHeight
            if (w <= 0 || h <= 0 || w > MAX_IMAGE_SIDE || h > MAX_IMAGE_SIDE ||
                w.toLong() * h.toLong() > MAX_IMAGE_PIXELS
            ) {
                renderFallback(tex, sizePx, colorArgb, display)
            } else {
                val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
                val g = image.createGraphics()
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                    g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                    g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
                    icon.setForeground(AwtColor(colorArgb, true))
                    icon.paintIcon(null, g, 0, 0)
                } finally {
                    g.dispose()
                }
                MathRenderResult(image.toComposeImageBitmap(), w, h, error = false)
            }
        } catch (_: Throwable) {
            renderFallback(tex, sizePx, colorArgb, display)
        }
    }

    private fun renderFallback(tex: String, sizePx: Float, colorArgb: Int, display: Boolean): MathRenderResult {
        return try {
            val delimited = (if (display) "\\[" else "\\(") + tex + (if (display) "\\]" else "\\)")
            val text = if (delimited.length > 4000) delimited.take(4000) + "..." else delimited
            val font = AwtFont(AwtFont.MONOSPACED, AwtFont.PLAIN, sizePx.toInt().coerceIn(8, 72))
            val probe = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
            val pg = probe.createGraphics()
            val fm = pg.getFontMetrics(font)
            pg.dispose()
            val lineHeight = fm.height.coerceAtLeast(font.size + 2)
            val maxLineWidth = if (display) 1100 else 900
            val maxLines = 24
            val lines = ArrayList<String>()
            val cur = StringBuilder()
            var curWidth = 0
            fun flush() {
                lines.add(cur.toString())
                cur.setLength(0)
                curWidth = 0
            }
            for (rawCh in text) {
                if (rawCh == '\n') {
                    flush()
                    if (lines.size >= maxLines) break
                    continue
                }
                val cw = fm.charWidth(rawCh).coerceAtLeast(1)
                if (cur.isNotEmpty() && curWidth + cw > maxLineWidth) {
                    flush()
                    if (lines.size >= maxLines) break
                }
                cur.append(rawCh)
                curWidth += cw
            }
            if (lines.size < maxLines && cur.isNotEmpty()) flush()
            if (lines.isEmpty()) lines.add("")
            val maxW = lines.maxOf { line ->
                line.sumOf { ch -> fm.charWidth(ch).coerceAtLeast(1).toLong() }.toInt()
            }
            val pad = 4
            val width = (maxW + pad * 2).coerceIn(8, MAX_IMAGE_SIDE)
            val height = (lines.size * lineHeight + pad * 2).coerceIn(8, MAX_IMAGE_SIDE)
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
            val g = image.createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                g.color = AwtColor(colorArgb, true)
                g.font = font
                val ascent = fm.ascent
                var y = pad + ascent
                for (line in lines) {
                    g.drawString(line, pad, y)
                    y += lineHeight
                }
            } finally {
                g.dispose()
            }
            MathRenderResult(image.toComposeImageBitmap(), width, height, error = true)
        } catch (_: Throwable) {
            val tiny = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
            MathRenderResult(tiny.toComposeImageBitmap(), 1, 1, error = true)
        }
    }
}

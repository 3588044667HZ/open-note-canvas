package com.opennote.canvas.library

import com.opennote.canvas.core.AnnotationKinds
import com.opennote.canvas.core.LibraryAnnotation
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Reader annotation tools (bookmark is a top-bar toggle rather than a drag tool). */
enum class PdfReaderTool(val kind: String, val label: String) {
    HIGHLIGHT(AnnotationKinds.HIGHLIGHT, "Highlighter"),
    UNDERLINE(AnnotationKinds.UNDERLINE, "Underline"),
    STRIKEOUT(AnnotationKinds.STRIKEOUT, "Strikeout"),
    PEN(AnnotationKinds.INK, "Pen"),
    NOTE(AnnotationKinds.NOTE, "Note"),
    ERASER("eraser", "Eraser"),
    PAN("pan", "Pan"),
    ;

    val isTextSelection: Boolean
        get() = this == HIGHLIGHT || this == UNDERLINE || this == STRIKEOUT
}

/** Shared palette and defaults from PDF_ANNOTATION_CONTRACT §1/§4/§6. */
object PdfAnnotationPalette {
    const val YELLOW = "#FFD85A"
    const val GREEN = "#A8E6A3"
    const val BLUE = "#9CCBFF"
    const val PINK = "#FFB3C7"
    const val RED = "#FF8A80"
    const val DEFAULT_COLOR = YELLOW

    val COLORS: List<String> = listOf(YELLOW, GREEN, BLUE, PINK, RED)

    private val HEX_PATTERN = Regex("^#[0-9A-Fa-f]{6}$")

    fun isValid(hex: String): Boolean = HEX_PATTERN.matches(hex)

    /** Parses "#RRGGBB" into an opaque ARGB long (0xFFRRGGBB); invalid input falls back to yellow. */
    fun parseColor(hex: String): Long {
        val clean = hex.trim()
        if (!isValid(clean)) return 0xFFFFD85AL
        val rgb = clean.substring(1).toLong(16)
        return 0xFF000000L or rgb
    }
}

object PdfAnnotationDefaults {
    const val HIGHLIGHT_OPACITY = 0.4
    const val OPACITY = 1.0
    const val WIDTH = 2.5
    const val MAX_QUOTE_CHARS = 10_000
    const val MAX_NOTE_CHARS = 20_000
    const val ID_PATTERN = "^[A-Za-z0-9_-]{4,80}$"

    private val idRegex = Regex(ID_PATTERN)

    /** Generates an annotation id "an" + 32 hex chars (satisfies ^[A-Za-z0-9_-]{4,80}$). */
    fun newId(): String = "an" + UUID.randomUUID().toString().replace("-", "")

    fun isValidId(id: String): Boolean = idRegex.matches(id)
}

/** Stroke widths for ink/underline/strikeout annotations (PDF points). */
object PdfStrokeWidths {
    val PRESETS: List<Float> = listOf(1.5f, 2.5f, 4.0f, 6.0f)
    const val MIN = 1.0f
    const val MAX = 8.0f
    const val DEFAULT = PdfAnnotationDefaults.WIDTH.toFloat()

    fun clamp(value: Float): Float = if (!value.isFinite()) DEFAULT else value.coerceIn(MIN, MAX)

    fun label(value: Float): String {
        val clean = clamp(value)
        return if (clean == clean.toInt().toFloat()) clean.toInt().toString()
        else String.format(Locale.US, "%.1f", clean)
    }
}

/** Normalized page rect: origin top-left, x right, y down, all coordinates in 0..1. */
data class NormRect(
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
) {
    val width: Float get() = x1 - x0
    val height: Float get() = y1 - y0
    val centerX: Float get() = (x0 + x1) * 0.5f
    val centerY: Float get() = (y0 + y1) * 0.5f

    fun containsCenterX(x: Float): Boolean = x in x0..x1
    fun containsCenterY(y: Float): Boolean = y in y0..y1
    fun containsCenter(other: NormRect): Boolean = containsCenterX(other.centerX) && containsCenterY(other.centerY)
}

/** A PDF text fragment: text plus its normalized bounding rectangle (top-left origin). */
data class TextFragment(val text: String, val rect: NormRect)

/** Result of applying a selection rectangle to a page's text fragments. */
data class TextSelection(val rects: List<NormRect>, val quote: String) {
    val isEmpty: Boolean get() = rects.isEmpty() || quote.isBlank()
}

/** Normalized ink point (page coordinates 0..1, top-left origin). */
data class NormPoint(val x: Float, val y: Float)

/** Pure normalization helpers. */
object PdfAnnotationGeometry {
    const val MIN_RECT_SIZE = 1e-5f
    const val INK_MIN_POINT_DISTANCE = 0.004f
    const val INK_MIN_STROKE_LENGTH = 0.012f

    fun clamp01(v: Float): Float = if (v.isNaN()) 0f else v.coerceIn(0f, 1f)

    fun normalizePoint(x: Float, y: Float): NormPoint = NormPoint(clamp01(x), clamp01(y))

    /** Normalizes a pixel point on a page box of [widthPx] x [heightPx] into 0..1. */
    fun normalizedPoint(px: Float, py: Float, widthPx: Float, heightPx: Float): NormPoint? {
        if (widthPx <= 0f || heightPx <= 0f) return null
        return NormPoint(clamp01(px / widthPx), clamp01(py / heightPx))
    }

    /** Builds a clamped normalized rect from two normalized corners; null if degenerate. */
    fun normalizeRect(ax: Float, ay: Float, bx: Float, by: Float): NormRect? {
        val x0 = clamp01(min(ax, bx))
        val x1 = clamp01(max(ax, bx))
        val y0 = clamp01(min(ay, by))
        val y1 = clamp01(max(ay, by))
        return sanitizeRect(x0, y0, x1, y1)
    }

    /** Builds a clamped normalized rect from a pixel drag on a page box of [widthPx] x [heightPx]. */
    fun normalizedSelection(px0: Float, py0: Float, px1: Float, py1: Float, widthPx: Float, heightPx: Float): NormRect? {
        if (widthPx <= 0f || heightPx <= 0f) return null
        return normalizeRect(px0 / widthPx, py0 / heightPx, px1 / widthPx, py1 / heightPx)
    }

    fun sanitizeRect(x0: Float, y0: Float, x1: Float, y1: Float): NormRect? {
        val ax = clamp01(min(x0, x1))
        val bx = clamp01(max(x0, x1))
        val ay = clamp01(min(y0, y1))
        val by = clamp01(max(y0, y1))
        if (bx - ax <= MIN_RECT_SIZE || by - ay <= MIN_RECT_SIZE) return null
        return NormRect(ax, ay, bx, by)
    }

    fun distance(a: NormPoint, b: NormPoint): Float =
        hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).toFloat()

    /** Appends a point only when it is at least [minDistance] away from the previous kept point. */
    fun addInkPoint(
        points: List<NormPoint>,
        point: NormPoint,
        minDistance: Float = INK_MIN_POINT_DISTANCE,
    ): List<NormPoint> {
        val p = normalizePoint(point.x, point.y)
        if (points.isEmpty()) return listOf(p)
        return if (distance(points.last(), p) >= minDistance) points + p else points
    }

    /** Drops over-dense consecutive points (distance below [minDistance]). */
    fun filterInkPoints(raw: List<NormPoint>, minDistance: Float = INK_MIN_POINT_DISTANCE): List<NormPoint> {
        val out = ArrayList<NormPoint>(raw.size)
        for (p in raw) {
            val np = normalizePoint(p.x, p.y)
            if (out.isEmpty() || distance(out.last(), np) >= minDistance) out.add(np)
        }
        return out
    }

    /**
     * Produces one saveable ink stroke from raw touch points: filters dense points and returns an
     * empty list for strokes that are too short (a tap/dot or total path length below [minLength]).
     */
    fun buildInkStroke(
        raw: List<NormPoint>,
        minDistance: Float = INK_MIN_POINT_DISTANCE,
        minLength: Float = INK_MIN_STROKE_LENGTH,
    ): List<NormPoint> {
        val kept = filterInkPoints(raw, minDistance)
        if (kept.size < 2) return emptyList()
        var length = 0f
        for (i in 1 until kept.size) length += distance(kept[i - 1], kept[i])
        if (length < minLength) return emptyList()
        return kept
    }
}

/**
 * Text selection algorithm (pure): collect fragments whose center falls inside the selection
 * rectangle, cluster them into lines by y-center, sort each line by x, merge one rect per line,
 * and build the quote with newlines between lines (trimmed).
 */
object PdfTextSelection {
    fun select(
        fragments: List<TextFragment>,
        selection: NormRect,
        lineTolerance: Float? = null,
    ): TextSelection {
        val sel = PdfAnnotationGeometry.sanitizeRect(selection.x0, selection.y0, selection.x1, selection.y1)
            ?: return TextSelection(emptyList(), "")
        val candidates = fragments.filter { f ->
            f.text.isNotBlank() &&
                PdfAnnotationGeometry.sanitizeRect(f.rect.x0, f.rect.y0, f.rect.x1, f.rect.y1) != null &&
                sel.containsCenter(f.rect)
        }
        if (candidates.isEmpty()) return TextSelection(emptyList(), "")

        val heights = candidates.map { it.rect.height }.sorted()
        val medianHeight = heights[heights.size / 2]
        val tolerance = lineTolerance ?: (medianHeight * 0.6f).coerceIn(0.003f, 0.03f)

        val byY = candidates.sortedWith(
            compareBy<TextFragment> { it.rect.centerY }.thenBy { it.rect.x0 }.thenBy { it.rect.x1 },
        )
        val lines = ArrayList<MutableList<TextFragment>>()
        val lineCenters = ArrayList<Float>()
        for (f in byY) {
            val idx = lines.lastIndex
            if (idx >= 0 && abs(f.rect.centerY - lineCenters[idx]) <= tolerance) {
                lines[idx].add(f)
                val count = lines[idx].size
                lineCenters[idx] = (lineCenters[idx] * (count - 1) + f.rect.centerY) / count
            } else {
                lines.add(mutableListOf(f))
                lineCenters.add(f.rect.centerY)
            }
        }

        val rects = ArrayList<NormRect>(lines.size)
        val lineTexts = ArrayList<String>(lines.size)
        for (line in lines) {
            val sorted = line.sortedWith(
                compareBy<TextFragment> { it.rect.x0 }.thenBy { it.rect.x1 }.thenBy { it.rect.centerY },
            )
            val x0 = sorted.minOf { it.rect.x0 }
            val y0 = sorted.minOf { it.rect.y0 }
            val x1 = sorted.maxOf { it.rect.x1 }
            val y1 = sorted.maxOf { it.rect.y1 }
            val merged = PdfAnnotationGeometry.normalizeRect(x0, y0, x1, y1) ?: continue
            rects.add(merged)

            val sb = StringBuilder()
            var prev: TextFragment? = null
            for (f in sorted) {
                val text = f.text.trim()
                if (text.isEmpty()) continue
                val p = prev
                if (p != null && needsSpaceBetween(p, f, text)) sb.append(' ')
                sb.append(text)
                prev = f
            }
            val lineText = sb.toString().trim()
            if (lineText.isNotEmpty()) lineTexts.add(lineText)
        }

        val quote = lineTexts.joinToString("\n").trim()
        if (rects.isEmpty() || quote.isBlank()) return TextSelection(emptyList(), "")
        return TextSelection(rects, quote)
    }

    private fun needsSpaceBetween(prev: TextFragment, next: TextFragment, nextText: String): Boolean {
        val prevText = prev.text.trim()
        if (prevText.isEmpty() || nextText.isEmpty()) return false
        val a = prevText.last()
        val b = nextText.first()
        if (!isLatinWordChar(a) || !isLatinWordChar(b)) return false
        val gap = next.rect.x0 - prev.rect.x1
        val h = max(prev.rect.height, next.rect.height).coerceAtLeast(0.001f)
        return gap > h * 0.12f
    }

    private fun isLatinWordChar(c: Char): Boolean = c.isLetterOrDigit() && !isCjk(c)

    private fun isCjk(c: Char): Boolean {
        val code = c.code
        return code in 0x2E80..0x9FFF ||
            code in 0xAC00..0xD7AF ||
            code in 0xF900..0xFAFF ||
            code in 0xFF00..0xFFEF ||
            code in 0x3000..0x303F
    }
}

/**
 * Page coordinate conversion shared by the PdfBox text layer and the PdfRenderer page bitmap.
 * Input: points in crop-box local space, top-left origin, y down (PDFBox getXDirAdj/getYDirAdj).
 * Output: normalized 0..1 coordinates in displayed (rotated clockwise by /Rotate) page space.
 */
object PdfPageGeometry {
    fun normalizeRotation(rotation: Int): Int {
        val r = ((rotation % 360) + 360) % 360
        return if (r == 90 || r == 180 || r == 270) r else 0
    }

    /** Page size in points after crop box and /Rotate (matches PdfRenderer.Page width/height). */
    fun displaySize(cropWidth: Float, cropHeight: Float, rotation: Int): Pair<Float, Float> {
        val rot = normalizeRotation(rotation)
        return if (rot == 90 || rot == 270) cropHeight to cropWidth else cropWidth to cropHeight
    }

    fun mapPointToNormalized(
        x: Float,
        y: Float,
        cropWidth: Float,
        cropHeight: Float,
        rotation: Int,
    ): NormPoint? {
        if (cropWidth <= 0f || cropHeight <= 0f) return null
        val rot = normalizeRotation(rotation)
        val (dw, dh) = displaySize(cropWidth, cropHeight, rot)
        val dx: Float
        val dy: Float
        when (rot) {
            90 -> {
                dx = cropHeight - y
                dy = x
            }
            180 -> {
                dx = cropWidth - x
                dy = cropHeight - y
            }
            270 -> {
                dx = y
                dy = cropWidth - x
            }
            else -> {
                dx = x
                dy = y
            }
        }
        return PdfAnnotationGeometry.normalizedPoint(dx, dy, dw, dh)
    }

    fun mapRectToNormalized(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        cropWidth: Float,
        cropHeight: Float,
        rotation: Int,
    ): NormRect? {
        if (cropWidth <= 0f || cropHeight <= 0f) return null
        val rot = normalizeRotation(rotation)
        val (dw, dh) = displaySize(cropWidth, cropHeight, rot)
        val left = min(x0, x1)
        val right = max(x0, x1)
        val top = min(y0, y1)
        val bottom = max(y0, y1)
        val dx: Float
        val dy: Float
        val dx2: Float
        val dy2: Float
        when (rot) {
            90 -> {
                dx = cropHeight - bottom
                dy = left
                dx2 = cropHeight - top
                dy2 = right
            }
            180 -> {
                dx = cropWidth - right
                dy = cropHeight - bottom
                dx2 = cropWidth - left
                dy2 = cropHeight - top
            }
            270 -> {
                dx = top
                dy = cropWidth - right
                dx2 = bottom
                dy2 = cropWidth - left
            }
            else -> {
                dx = left
                dy = top
                dx2 = right
                dy2 = bottom
            }
        }
        return PdfAnnotationGeometry.normalizeRect(dx / dw, dy / dh, dx2 / dw, dy2 / dh)
    }
}

/** JSON anchor encode/decode for the contract §1 anchor shapes. */
object PdfAnnotationAnchors {
    val EMPTY: JsonObject = JsonObject(emptyMap())

    private fun round5(v: Float): Double {
        val d = v.toDouble()
        if (!d.isFinite()) return 0.0
        return ((d * 100000.0).roundToLong() / 100000.0).coerceIn(0.0, 1.0)
    }

    private fun rectToJson(r: NormRect): JsonArray? {
        var x0 = round5(r.x0)
        var y0 = round5(r.y0)
        var x1 = round5(r.x1)
        var y1 = round5(r.y1)
        if (x0 > x1) {
            val t = x0
            x0 = x1
            x1 = t
        }
        if (y0 > y1) {
            val t = y0
            y0 = y1
            y1 = t
        }
        if (x1 <= x0) x1 = min(1.0, x0 + 0.00001)
        if (y1 <= y0) y1 = min(1.0, y0 + 0.00001)
        if (x1 <= x0 || y1 <= y0 || x0 < 0.0 || y0 < 0.0 || x1 > 1.0 || y1 > 1.0) return null
        return JsonArray(listOf(JsonPrimitive(x0), JsonPrimitive(y0), JsonPrimitive(x1), JsonPrimitive(y1)))
    }

    private fun JsonElement?.number(): Double? = (this as? JsonPrimitive)?.doubleOrNull

    fun rectsAnchor(rects: List<NormRect>): JsonObject {
        val arr = rects.mapNotNull { rectToJson(it) }
        return JsonObject(mapOf("rects" to JsonArray(arr)))
    }

    fun parseRects(anchor: JsonObject): List<NormRect> {
        val arr = anchor["rects"] as? JsonArray ?: return emptyList()
        val out = ArrayList<NormRect>(arr.size)
        for (el in arr) {
            val a = el as? JsonArray ?: continue
            if (a.size < 4) continue
            val x0 = a[0].number() ?: continue
            val y0 = a[1].number() ?: continue
            val x1 = a[2].number() ?: continue
            val y1 = a[3].number() ?: continue
            val rect = PdfAnnotationGeometry.normalizeRect(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat())
            if (rect != null) out.add(rect)
        }
        return out
    }

    fun strokeAnchor(points: List<NormPoint>): JsonObject {
        val stroke = JsonArray(
            points.map { p ->
                JsonArray(listOf(JsonPrimitive(round5(p.x)), JsonPrimitive(round5(p.y))))
            },
        )
        return JsonObject(mapOf("strokes" to JsonArray(listOf(stroke))))
    }

    fun parseStrokes(anchor: JsonObject): List<List<NormPoint>> {
        val strokes = anchor["strokes"] as? JsonArray ?: return emptyList()
        val out = ArrayList<List<NormPoint>>(strokes.size)
        for (strokeEl in strokes) {
            val stroke = strokeEl as? JsonArray ?: continue
            val points = ArrayList<NormPoint>(stroke.size)
            for (ptEl in stroke) {
                val pt = ptEl as? JsonArray ?: continue
                if (pt.size < 2) continue
                val x = pt[0].number() ?: continue
                val y = pt[1].number() ?: continue
                points.add(PdfAnnotationGeometry.normalizePoint(x.toFloat(), y.toFloat()))
            }
            if (points.size >= 2) out.add(points)
        }
        return out
    }

    fun noteAnchor(x: Float, y: Float): JsonObject = JsonObject(
        mapOf(
            "x" to JsonPrimitive(round5(PdfAnnotationGeometry.clamp01(x))),
            "y" to JsonPrimitive(round5(PdfAnnotationGeometry.clamp01(y))),
        ),
    )

    fun parseNoteAnchor(anchor: JsonObject): NormPoint? {
        val x = anchor["x"].number() ?: return null
        val y = anchor["y"].number() ?: return null
        if (!x.isFinite() || !y.isFinite()) return null
        return PdfAnnotationGeometry.normalizePoint(x.toFloat(), y.toFloat())
    }
}

/** Presentation helpers for the annotations panel (pure). */
object PdfAnnotationInfo {
    fun kindLabel(kind: String): String = when (kind.lowercase(Locale.US)) {
        AnnotationKinds.HIGHLIGHT -> "Highlight"
        AnnotationKinds.UNDERLINE -> "Underline"
        AnnotationKinds.STRIKEOUT -> "Strikeout"
        AnnotationKinds.INK -> "Ink"
        AnnotationKinds.NOTE -> "Note"
        AnnotationKinds.BOOKMARK -> "Bookmark"
        else -> kind.ifBlank { "Annotation" }
    }

    fun summary(annotation: LibraryAnnotation): String = when (annotation.kind.lowercase(Locale.US)) {
        AnnotationKinds.HIGHLIGHT,
        AnnotationKinds.UNDERLINE,
        AnnotationKinds.STRIKEOUT,
        -> annotation.quote.trim().ifBlank { "Text selection" }

        AnnotationKinds.INK -> {
            val strokes = PdfAnnotationAnchors.parseStrokes(annotation.anchor)
            val points = strokes.sumOf { it.size }
            if (strokes.isEmpty()) "Ink" else "Ink · ${strokes.size} stroke(s), $points point(s)"
        }
        AnnotationKinds.NOTE -> annotation.note.trim().ifBlank { "Note" }
        AnnotationKinds.BOOKMARK -> "Page bookmark"
        else -> annotation.quote.trim().ifBlank { annotation.note.trim() }
    }

    fun sort(annotations: List<LibraryAnnotation>): List<LibraryAnnotation> =
        annotations.sortedWith(
            compareBy<LibraryAnnotation> { it.pageIndex }
                .thenBy { it.createdAt.ifBlank { "\uFFFF" } }
                .thenBy { it.id },
        )
}

/**
 * Pure Eraser hit testing (contract §2). Coordinates are normalized page space (0..1, top-left).
 * Bookmarks never participate; the nearest hit wins (distance to shape, then to center, then list order).
 */
object PdfEraser {
    const val RECT_TOLERANCE = 0.004f
    const val NOTE_RADIUS = 0.035f
    const val INK_MIN_THRESHOLD = 0.015f
    const val INK_WIDTH_FACTOR = 1.5f
    const val DEFAULT_WIDTH_PT = 2.5f

    fun inkThreshold(annotationWidthPt: Double, pageWidthPt: Float): Float {
        val w = annotationWidthPt.toFloat().let { if (it.isFinite() && it > 0f) it else DEFAULT_WIDTH_PT }
        val pageW = if (pageWidthPt.isFinite() && pageWidthPt > 1f) pageWidthPt else 595f
        return max(INK_MIN_THRESHOLD, (w / pageW) * INK_WIDTH_FACTOR)
    }

    private data class Candidate(
        val annotation: LibraryAnnotation,
        val distance: Float,
        val centerDistance: Float,
        val order: Int,
    )

    private fun rectDistance(point: NormPoint, rect: NormRect, tolerance: Float): Float? {
        val inside = point.x >= rect.x0 - tolerance && point.x <= rect.x1 + tolerance &&
            point.y >= rect.y0 - tolerance && point.y <= rect.y1 + tolerance
        if (!inside) return null
        val dx = when {
            point.x < rect.x0 -> rect.x0 - point.x
            point.x > rect.x1 -> point.x - rect.x1
            else -> 0f
        }
        val dy = when {
            point.y < rect.y0 -> rect.y0 - point.y
            point.y > rect.y1 -> point.y - rect.y1
            else -> 0f
        }
        return sqrt(dx * dx + dy * dy)
    }

    private fun pointToSegmentDistance(p: NormPoint, a: NormPoint, b: NormPoint): Float {
        val vx = b.x - a.x
        val vy = b.y - a.y
        val wx = p.x - a.x
        val wy = p.y - a.y
        val len2 = vx * vx + vy * vy
        val t = if (len2 <= 1e-12f) 0f else ((wx * vx + wy * vy) / len2).coerceIn(0f, 1f)
        val cx = a.x + t * vx
        val cy = a.y + t * vy
        return hypot((p.x - cx).toDouble(), (p.y - cy).toDouble()).toFloat()
    }

    fun hitTest(
        point: NormPoint,
        annotations: List<LibraryAnnotation>,
        pageWidthPt: Float = 595f,
        @Suppress("UNUSED_PARAMETER")
        pageHeightPt: Float = 842f,
        rectTolerance: Float = RECT_TOLERANCE,
        noteRadius: Float = NOTE_RADIUS,
    ): LibraryAnnotation? {
        val p = PdfAnnotationGeometry.normalizePoint(point.x, point.y)
        var best: Candidate? = null
        annotations.forEachIndexed { index, a ->
            val kind = a.kind.lowercase(Locale.US)
            var distance: Float? = null
            var centerDistance = Float.MAX_VALUE
            when (kind) {
                AnnotationKinds.HIGHLIGHT,
                AnnotationKinds.UNDERLINE,
                AnnotationKinds.STRIKEOUT,
                -> {
                    var bestEdge = Float.MAX_VALUE
                    var bestCenter = Float.MAX_VALUE
                    for (r in PdfAnnotationAnchors.parseRects(a.anchor)) {
                        val d = rectDistance(p, r, rectTolerance) ?: continue
                        val cd = hypot((p.x - r.centerX).toDouble(), (p.y - r.centerY).toDouble()).toFloat()
                        if (d < bestEdge || (d == bestEdge && cd < bestCenter)) {
                            bestEdge = d
                            bestCenter = cd
                        }
                    }
                    if (bestEdge < Float.MAX_VALUE) {
                        distance = bestEdge
                        centerDistance = bestCenter
                    }
                }

                AnnotationKinds.INK -> {
                    val threshold = inkThreshold(a.width, pageWidthPt)
                    var bestSeg = Float.MAX_VALUE
                    for (stroke in PdfAnnotationAnchors.parseStrokes(a.anchor)) {
                        if (stroke.size < 2) continue
                        for (i in 1 until stroke.size) {
                            val d = pointToSegmentDistance(p, stroke[i - 1], stroke[i])
                            if (d < bestSeg) bestSeg = d
                        }
                    }
                    if (bestSeg <= threshold) {
                        distance = bestSeg
                        centerDistance = bestSeg
                    }
                }

                AnnotationKinds.NOTE -> {
                    val anchor = PdfAnnotationAnchors.parseNoteAnchor(a.anchor)
                    if (anchor != null) {
                        val d = PdfAnnotationGeometry.distance(p, anchor)
                        if (d <= noteRadius) {
                            distance = d
                            centerDistance = d
                        }
                    }
                }

                else -> Unit
            }
            val d = distance ?: return@forEachIndexed
            val cand = Candidate(a, d, centerDistance, index)
            val cur = best
            if (cur == null ||
                cand.distance < cur.distance ||
                (cand.distance == cur.distance && cand.centerDistance < cur.centerDistance)
            ) {
                best = cand
            }
        }
        return best?.annotation
    }
}

/** Undo/Redo action model (contract §1). Snapshots hold the full post/pre-operation annotation. */
sealed interface AnnotationHistoryAction {
    data class Create(val snapshot: LibraryAnnotation) : AnnotationHistoryAction
    data class Delete(val snapshot: LibraryAnnotation) : AnnotationHistoryAction
    data class EditNote(val id: String, val beforeNote: String, val afterNote: String) : AnnotationHistoryAction
}

/**
 * Pure in-memory undo/redo stack. Pushing a new action clears redo; capacity is capped at [maxSize]
 * (oldest undo entries are dropped). Undo/redo move entries between stacks only after the caller
 * confirms the remote operation succeeded.
 */
class AnnotationHistory(private val maxSize: Int = DEFAULT_MAX) {
    private val undoStack = ArrayDeque<AnnotationHistoryAction>()
    private val redoStack = ArrayDeque<AnnotationHistoryAction>()

    init {
        require(maxSize > 0) { "maxSize must be positive" }
    }

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoSize: Int get() = undoStack.size
    val redoSize: Int get() = redoStack.size

    fun peekUndo(): AnnotationHistoryAction? = undoStack.lastOrNull()
    fun peekRedo(): AnnotationHistoryAction? = redoStack.lastOrNull()

    fun push(action: AnnotationHistoryAction) {
        undoStack.addLast(action)
        while (undoStack.size > maxSize) undoStack.removeFirst()
        redoStack.clear()
    }

    /** Moves the top undo entry onto the redo stack after a successful undo. */
    fun completeUndo(): AnnotationHistoryAction? {
        val action = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(action)
        return action
    }

    /** Moves the top redo entry back onto the undo stack after a successful redo. */
    fun completeRedo(): AnnotationHistoryAction? {
        val action = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(action)
        return action
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }

    companion object {
        const val DEFAULT_MAX = 50
    }
}

/** Export file naming: original name without a trailing ".pdf" (case-insensitive) + " (annotated).pdf". */
fun exportAnnotatedName(originalName: String): String {
    val name = originalName.trim()
    val hasPdfSuffix = name.length > 4 && name.regionMatches(name.length - 4, ".pdf", 0, 4, ignoreCase = true)
    val stem = if (hasPdfSuffix) name.substring(0, name.length - 4) else name
    return "$stem (annotated).pdf"
}

/** PDF user-space rect (bottom-left origin, x right, y up, x0 <= x1, y0 <= y1). */
data class PdfUserRect(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    val width: Float get() = x1 - x0
    val height: Float get() = y1 - y0
}

/**
 * Inverse of [PdfPageGeometry]: converts normalized annotations in displayed (post-/Rotate)
 * top-left page space into PDF user space (unrotated crop box coordinates, bottom-left origin)
 * so that appended content renders at the same displayed location after the page /Rotate.
 */
object PdfExportGeometry {
    fun rgb01(hex: String): FloatArray {
        val argb = PdfAnnotationPalette.parseColor(hex)
        val r = ((argb shr 16) and 0xFF).toFloat() / 255f
        val g = ((argb shr 8) and 0xFF).toFloat() / 255f
        val b = (argb and 0xFF).toFloat() / 255f
        return floatArrayOf(r, g, b)
    }

    fun opacity01(opacity: Double): Float {
        val v = opacity.toFloat()
        return if (!v.isFinite()) 1f else v.coerceIn(0f, 1f)
    }

    fun strokeWidthPt(width: Double, minWidth: Float = 1.0f): Float {
        val v = width.toFloat()
        return if (!v.isFinite() || v <= 0f) max(minWidth, PdfAnnotationDefaults.WIDTH.toFloat())
        else max(v, minWidth)
    }

    fun bookmarkTitle(pageNumber1Based: Int, indexOnPage1Based: Int): String =
        if (indexOnPage1Based <= 1) "Bookmark p.$pageNumber1Based"
        else "Bookmark p.$pageNumber1Based ($indexOnPage1Based)"

    fun displayPointToPdfUserSpace(
        point: NormPoint,
        cropLowerLeftX: Float,
        cropLowerLeftY: Float,
        cropUpperRightX: Float,
        cropUpperRightY: Float,
        rotation: Int,
    ): NormPoint? {
        val cropW = cropUpperRightX - cropLowerLeftX
        val cropH = cropUpperRightY - cropLowerLeftY
        if (cropW <= 0f || cropH <= 0f) return null
        val rot = PdfPageGeometry.normalizeRotation(rotation)
        val nx = PdfAnnotationGeometry.clamp01(point.x)
        val ny = PdfAnnotationGeometry.clamp01(point.y)
        val (displayW, displayH) = PdfPageGeometry.displaySize(cropW, cropH, rot)
        val dx = nx * displayW
        val dy = ny * displayH
        val cx: Float
        val cy: Float
        when (rot) {
            90 -> {
                cx = dy
                cy = cropH - dx
            }
            180 -> {
                cx = cropW - dx
                cy = cropH - dy
            }
            270 -> {
                cx = cropW - dy
                cy = dx
            }
            else -> {
                cx = dx
                cy = dy
            }
        }
        return NormPoint(cropLowerLeftX + cx, cropUpperRightY - cy)
    }

    fun displayRectToPdfUserSpace(
        rect: NormRect,
        cropLowerLeftX: Float,
        cropLowerLeftY: Float,
        cropUpperRightX: Float,
        cropUpperRightY: Float,
        rotation: Int,
    ): PdfUserRect? {
        val a = displayPointToPdfUserSpace(
            NormPoint(rect.x0, rect.y0), cropLowerLeftX, cropLowerLeftY, cropUpperRightX, cropUpperRightY, rotation,
        ) ?: return null
        val b = displayPointToPdfUserSpace(
            NormPoint(rect.x1, rect.y1), cropLowerLeftX, cropLowerLeftY, cropUpperRightX, cropUpperRightY, rotation,
        ) ?: return null
        val x0 = min(a.x, b.x)
        val x1 = max(a.x, b.x)
        val y0 = min(a.y, b.y)
        val y1 = max(a.y, b.y)
        if (x1 - x0 <= 0f || y1 - y0 <= 0f) return null
        return PdfUserRect(x0, y0, x1, y1)
    }
}

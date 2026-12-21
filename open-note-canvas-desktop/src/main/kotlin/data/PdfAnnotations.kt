package data

import com.opennote.canvas.core.LibraryAnnotation
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

// ------------------------------------------------------------ constants

const val DEFAULT_ANNOTATION_COLOR = "#FFD85A"
const val HIGHLIGHT_OPACITY = 0.4
const val DEFAULT_ANNOTATION_OPACITY = 1.0
const val DEFAULT_ANNOTATION_WIDTH = 2.5

const val INK_MIN_POINT_DISTANCE = 0.003f
const val INK_MIN_STROKE_LENGTH = 0.012f

const val ANNOTATION_HISTORY_LIMIT = 50
const val ERASE_RECT_TOLERANCE = 0.004f
const val ERASE_INK_MIN_THRESHOLD = 0.015f
const val ERASE_NOTE_THRESHOLD = 0.035f

data class AnnotationPaletteEntry(val name: String, val hex: String)

val AnnotationPalette: List<AnnotationPaletteEntry> = listOf(
    AnnotationPaletteEntry("Yellow", "#FFD85A"),
    AnnotationPaletteEntry("Green", "#A8E6A3"),
    AnnotationPaletteEntry("Blue", "#9CCBFF"),
    AnnotationPaletteEntry("Pink", "#FFB3C7"),
    AnnotationPaletteEntry("Red", "#FF8A80"),
)

/** Parses `#RRGGBB` into an ARGB long suitable for Compose `Color(...)`; falls back to yellow. */
fun annotationColorArgb(hex: String): Long {
    val clean = hex.trim().removePrefix("#")
    if (clean.length != 6) return 0xFFFFD85A
    val v = clean.toLongOrNull(16) ?: return 0xFFFFD85A
    return 0xFF000000L or v
}

private val ANNOTATION_ID_REGEX = Regex("^[A-Za-z0-9_-]{4,80}$")

fun newAnnotationId(): String = "an" + UUID.randomUUID().toString().replace("-", "")

fun isValidAnnotationId(id: String): Boolean = ANNOTATION_ID_REGEX.matches(id)

// ------------------------------------------------------------- geometry

/** Normalized page point: origin top-left, x right, y down, both in 0..1. */
data class NormPoint(val x: Float, val y: Float)

/** Normalized page rectangle: 0 <= x0 < x1 <= 1, 0 <= y0 < y1 <= 1. */
data class PdfRect(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    val width: Float get() = x1 - x0
    val height: Float get() = y1 - y0
    val centerX: Float get() = (x0 + x1) / 2f
    val centerY: Float get() = (y0 + y1) / 2f
}

/** A piece of extracted PDF text (word/run) in normalized page coordinates. */
data class TextFragment(
    val text: String,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
) {
    val centerX: Float get() = (x0 + x1) / 2f
    val centerY: Float get() = (y0 + y1) / 2f
    val width: Float get() = x1 - x0
    val height: Float get() = y1 - y0
}

data class SelectionResult(val rects: List<PdfRect>, val quote: String)

fun clampNorm(v: Float): Float = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f

fun normPoint(x: Float, y: Float): NormPoint = NormPoint(clampNorm(x), clampNorm(y))

/** Builds a normalized rect from any two corners (clamped to 0..1, ordered). */
fun normalizedRect(ax: Float, ay: Float, bx: Float, by: Float): PdfRect {
    val x = min(clampNorm(ax), clampNorm(bx))
    val y = min(clampNorm(ay), clampNorm(by))
    val x1 = max(clampNorm(ax), clampNorm(bx))
    val y1 = max(clampNorm(ay), clampNorm(by))
    return PdfRect(x, y, x1, y1)
}

// ------------------------------------------------------ text selection

/**
 * Pure text selection algorithm (contract §4):
 * - collect fragments whose center falls inside [selection]
 * - cluster into rows by vertical center proximity
 * - within each row sort by x and merge into one bounding rect per row
 * - quote = row texts joined with '\n', fragments in a row joined with spaces when needed, trimmed
 */
fun selectTextFragments(fragments: List<TextFragment>, selection: PdfRect): SelectionResult {
    val sel = normalizedRect(selection.x0, selection.y0, selection.x1, selection.y1)
    if (sel.width <= 0f || sel.height <= 0f) return SelectionResult(emptyList(), "")

    val hits = fragments.filter { f ->
        f.text.isNotBlank() &&
            f.centerX >= sel.x0 && f.centerX <= sel.x1 &&
            f.centerY >= sel.y0 && f.centerY <= sel.y1
    }
    if (hits.isEmpty()) return SelectionResult(emptyList(), "")

    val sorted = hits.sortedWith(compareBy({ it.centerY }, { it.centerX }))
    val avgHeight = sorted.map { it.height.coerceAtLeast(0.001f) }.average().toFloat()
    val lineTolerance = (avgHeight * 0.55f).coerceAtLeast(0.003f)

    data class Row(val centerY: Float, val items: MutableList<TextFragment>)

    val rows = mutableListOf<Row>()
    for (f in sorted) {
        val existing = rows.firstOrNull { abs(it.centerY - f.centerY) <= lineTolerance }
        if (existing != null) existing.items.add(f) else rows.add(Row(f.centerY, mutableListOf(f)))
    }

    val orderedRows = rows.sortedBy { row -> row.items.minOf { it.y0 } }
    val rects = mutableListOf<PdfRect>()
    val lines = mutableListOf<String>()

    for (row in orderedRows) {
        val items = row.items.sortedWith(compareBy({ it.x0 }, { it.x1 }))
        var rx0 = 1f
        var ry0 = 1f
        var rx1 = 0f
        var ry1 = 0f
        val sb = StringBuilder()
        var prev: TextFragment? = null
        for (f in items) {
            rx0 = min(rx0, f.x0)
            ry0 = min(ry0, f.y0)
            rx1 = max(rx1, f.x1)
            ry1 = max(ry1, f.y1)
            val t = f.text.trim()
            if (t.isNotEmpty()) {
                if (sb.isNotEmpty()) {
                    val p = prev
                    if (p != null) {
                        val gap = f.x0 - p.x1
                        val gapTolerance = 0.05f * max(p.height, f.height).coerceAtLeast(0.001f)
                        val needsSpace = gap > gapTolerance &&
                            !sb.endsWith(" ") && !t.startsWith(" ") &&
                            !isCjk(sb.last()) && !isCjk(t.first())
                        if (needsSpace) sb.append(' ')
                    }
                }
                sb.append(t)
                prev = f
            }
        }
        val rect = normalizedRect(rx0, ry0, rx1, ry1)
        if (rect.width > 1e-4f && rect.height > 1e-4f) rects.add(rect)
        val line = sb.toString().trim()
        if (line.isNotEmpty()) lines.add(line)
    }

    val quote = lines.joinToString("\n").trim()
    if (rects.isEmpty() || quote.isEmpty()) return SelectionResult(emptyList(), "")
    return SelectionResult(rects, quote)
}

private fun isCjk(ch: Char): Boolean {
    val code = ch.code
    return code in 0x2E80..0x9FFF || code in 0xF900..0xFAFF || code in 0xFF00..0xFFEF || code in 0x3000..0x303F
}

// ---------------------------------------------------------- ink helper

/** Removes duplicate/over-dense points and clamps every point to 0..1. */
fun filterInkPoints(
    raw: List<NormPoint>,
    minDistance: Float = INK_MIN_POINT_DISTANCE,
): List<NormPoint> {
    val out = mutableListOf<NormPoint>()
    for (p in raw) {
        val q = normPoint(p.x, p.y)
        val last = out.lastOrNull()
        if (last == null || hypot(q.x - last.x, q.y - last.y) >= minDistance) out.add(q)
    }
    return out
}

fun inkPathLength(points: List<NormPoint>): Float {
    var total = 0f
    for (i in 1 until points.size) {
        total += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
    }
    return total
}

/** Filters a raw pen stroke; returns an empty list when it is too short or has too few points. */
fun processInkStroke(
    raw: List<NormPoint>,
    minDistance: Float = INK_MIN_POINT_DISTANCE,
    minLength: Float = INK_MIN_STROKE_LENGTH,
): List<NormPoint> {
    val pts = filterInkPoints(raw, minDistance)
    if (pts.size < 2) return emptyList()
    if (inkPathLength(pts) < minLength) return emptyList()
    return pts
}

// ---------------------------------------------------------- anchor JSON

private fun round5(v: Float): Double {
    val clamped = clampNorm(v).toDouble()
    return Math.round(clamped * 100_000.0) / 100_000.0
}

private fun jsonNum(v: Float): JsonPrimitive = JsonPrimitive(round5(v))

fun rectsAnchor(rects: List<PdfRect>): JsonObject = buildJsonObject {
    put(
        "rects",
        JsonArray(
            rects.mapNotNull { r ->
                val x0 = round5(r.x0)
                val y0 = round5(r.y0)
                val x1 = round5(r.x1)
                val y1 = round5(r.y1)
                if (x0 < x1 && y0 < y1) {
                    JsonArray(listOf(JsonPrimitive(x0), JsonPrimitive(y0), JsonPrimitive(x1), JsonPrimitive(y1)))
                } else {
                    null
                }
            },
        ),
    )
}

fun inkAnchor(points: List<NormPoint>): JsonObject = buildJsonObject {
    put(
        "strokes",
        JsonArray(
            listOf(
                JsonArray(
                    points.map { p ->
                        JsonArray(listOf(jsonNum(p.x), jsonNum(p.y)))
                    },
                ),
            ),
        ),
    )
}

fun noteAnchor(x: Float, y: Float): JsonObject = buildJsonObject {
    put("x", round5(x))
    put("y", round5(y))
}

fun bookmarkAnchor(): JsonObject = JsonObject(emptyMap())

private fun JsonObject.number(key: String): Float? =
    (this[key] as? JsonPrimitive)?.content?.toFloatOrNull()

fun parseRects(anchor: JsonObject): List<PdfRect> {
    val arr = anchor["rects"] as? JsonArray ?: return emptyList()
    return arr.mapNotNull { el ->
        val nums = (el as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.toFloatOrNull() }
            ?: return@mapNotNull null
        if (nums.size != 4) return@mapNotNull null
        val rect = normalizedRect(nums[0], nums[1], nums[2], nums[3])
        if (rect.width > 0f && rect.height > 0f) rect else null
    }
}

fun parseStrokes(anchor: JsonObject): List<List<NormPoint>> {
    val arr = anchor["strokes"] as? JsonArray ?: return emptyList()
    return arr.mapNotNull { strokeEl ->
        val strokeArr = strokeEl as? JsonArray ?: return@mapNotNull null
        val pts = strokeArr.mapNotNull { ptEl ->
            val nums = (ptEl as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.toFloatOrNull() }
                ?: return@mapNotNull null
            if (nums.size >= 2 && nums[0].isFinite() && nums[1].isFinite()) normPoint(nums[0], nums[1]) else null
        }
        if (pts.size >= 2) pts else null
    }
}

fun parseNotePoint(anchor: JsonObject): NormPoint? {
    val x = anchor.number("x") ?: return null
    val y = anchor.number("y") ?: return null
    if (!x.isFinite() || !y.isFinite()) return null
    return normPoint(x, y)
}

// ---------------------------------------------------------- annotations

val annotationOrder: Comparator<LibraryAnnotation> =
    compareBy<LibraryAnnotation>({ it.pageIndex }, { it.createdAt }, { it.id })

fun sortedAnnotations(list: List<LibraryAnnotation>): List<LibraryAnnotation> = list.sortedWith(annotationOrder)

fun annotationKindLabel(kind: String): String = when (kind) {
    "highlight" -> "Highlight"
    "underline" -> "Underline"
    "strikeout" -> "Strikeout"
    "ink" -> "Ink"
    "note" -> "Note"
    "bookmark" -> "Bookmark"
    else -> kind.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
}

fun annotationSummary(a: LibraryAnnotation): String = when (a.kind) {
    "highlight", "underline", "strikeout" -> a.quote.ifBlank { "(no text)" }
    "note" -> a.note.ifBlank { "(empty note)" }
    "bookmark" -> "Bookmark on page ${a.pageIndex + 1}"
    "ink" -> {
        val strokes = parseStrokes(a.anchor)
        val pts = strokes.sumOf { it.size }
        "Ink stroke${if (strokes.size == 1) "" else "s"} (${strokes.size}, $pts pts)"
    }
    else -> a.quote.ifBlank { a.note }
}

// ------------------------------------------------------------ eraser hit test

private fun pointSegmentDistance(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
    val dx = bx - ax
    val dy = by - ay
    val len2 = dx * dx + dy * dy
    if (len2 <= 1e-12f) return hypot(px - ax, py - ay)
    val t = (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
    return hypot(px - (ax + t * dx), py - (ay + t * dy))
}

/**
 * Pure eraser hit test for a normalized click point on the current page.
 * - highlight/underline/strikeout: point inside (or within [ERASE_RECT_TOLERANCE] of) any rect.
 * - ink: distance to any polyline segment <= max(0.015, (width / pageWidthPt) * 1.5) in x-normalized units,
 *   scaling y by pageHeightPt / pageWidthPt so the tolerance is physically isotropic.
 * - note: distance to the note point <= 0.035 (same isotropic metric, note marker is a circle).
 * - bookmark (and unknown kinds) never hit. Closest hit wins; ties keep list order.
 */
fun eraseHitTest(
    point: NormPoint,
    annotations: List<LibraryAnnotation>,
    pageWidthPt: Float,
    pageHeightPt: Float,
): LibraryAnnotation? {
    val p = normPoint(point.x, point.y)
    val wPt = if (pageWidthPt.isFinite() && pageWidthPt > 0f) pageWidthPt else 612f
    val hPt = if (pageHeightPt.isFinite() && pageHeightPt > 0f) pageHeightPt else 792f
    val aspect = hPt / wPt
    var best: LibraryAnnotation? = null
    var bestDist = Float.MAX_VALUE
    for (a in annotations) {
        val dist: Float = when (a.kind) {
            "highlight", "underline", "strikeout" -> {
                var bestRect = Float.MAX_VALUE
                for (r in parseRects(a.anchor)) {
                    val inside = p.x >= r.x0 - ERASE_RECT_TOLERANCE && p.x <= r.x1 + ERASE_RECT_TOLERANCE &&
                        p.y >= r.y0 - ERASE_RECT_TOLERANCE && p.y <= r.y1 + ERASE_RECT_TOLERANCE
                    if (inside) {
                        val dx = max(max(r.x0 - p.x, p.x - r.x1), 0f)
                        val dy = max(max(r.y0 - p.y, p.y - r.y1), 0f)
                        val d = hypot(dx, dy)
                        if (d < bestRect) bestRect = d
                    }
                }
                bestRect
            }
            "ink" -> {
                val widthPt = if (a.width.isFinite() && a.width > 0.0) a.width.toFloat() else DEFAULT_ANNOTATION_WIDTH.toFloat()
                val threshold = max(ERASE_INK_MIN_THRESHOLD, (widthPt / wPt) * 1.5f)
                var bestInk = Float.MAX_VALUE
                for (stroke in parseStrokes(a.anchor)) {
                    for (i in 1 until stroke.size) {
                        val d = pointSegmentDistance(
                            p.x, p.y * aspect,
                            stroke[i - 1].x, stroke[i - 1].y * aspect,
                            stroke[i].x, stroke[i].y * aspect,
                        )
                        if (d < bestInk) bestInk = d
                    }
                }
                if (bestInk <= threshold) bestInk else Float.MAX_VALUE
            }
            "note" -> {
                val c = parseNotePoint(a.anchor) ?: continue
                val d = hypot(p.x - c.x, (p.y - c.y) * aspect)
                if (d <= ERASE_NOTE_THRESHOLD) d else Float.MAX_VALUE
            }
            else -> Float.MAX_VALUE
        }
        if (dist < Float.MAX_VALUE && dist < bestDist) {
            bestDist = dist
            best = a
        }
    }
    return best
}

// ------------------------------------------------------- undo/redo history

sealed class AnnotationAction {
    abstract val annotationId: String

    data class Create(val snapshot: LibraryAnnotation) : AnnotationAction() {
        override val annotationId: String get() = snapshot.id
    }

    data class Delete(val snapshot: LibraryAnnotation) : AnnotationAction() {
        override val annotationId: String get() = snapshot.id
    }

    data class EditNote(val id: String, val beforeNote: String, val afterNote: String) : AnnotationAction() {
        override val annotationId: String get() = id
    }
}

/**
 * Pure undo/redo stack for reader annotation actions (max [maxSize] entries).
 * Push clears redo; Undo/Redo callers peek first, perform the server call,
 * then commit to move the pointer only on success.
 */
class AnnotationHistory(maxSize: Int = ANNOTATION_HISTORY_LIMIT) {
    private val limit = maxSize.coerceAtLeast(1)
    private val undoStack = mutableListOf<AnnotationAction>()
    private val redoStack = mutableListOf<AnnotationAction>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoSize: Int get() = undoStack.size
    val redoSize: Int get() = redoStack.size

    fun push(action: AnnotationAction) {
        undoStack.add(action)
        while (undoStack.size > limit) undoStack.removeAt(0)
        redoStack.clear()
    }

    fun peekUndo(): AnnotationAction? = undoStack.lastOrNull()

    fun peekRedo(): AnnotationAction? = redoStack.lastOrNull()

    fun commitUndo(): AnnotationAction? {
        val action = undoStack.removeLastOrNull() ?: return null
        redoStack.add(action)
        return action
    }

    fun commitRedo(): AnnotationAction? {
        val action = redoStack.removeLastOrNull() ?: return null
        undoStack.add(action)
        return action
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}

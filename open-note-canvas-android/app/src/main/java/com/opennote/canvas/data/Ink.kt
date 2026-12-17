package com.opennote.canvas.data

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import com.opennote.canvas.core.CanvasJson
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.RectI
import com.opennote.canvas.core.Revision
import com.opennote.canvas.core.newId
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToLong

/**
 * Pen sample in page world coordinates. [x]/[y] are canvas pixels at 100% zoom,
 * [p] is pointer pressure (1.0 when the digitizer has none), [t] is uptime millis,
 * [tilt] is reserved for stylus tilt (0 when unavailable).
 */
@Serializable
data class InkPoint(
    val x: Float,
    val y: Float,
    val p: Float = 1f,
    val t: Long = 0L,
    val tilt: Float = 0f,
)

@Serializable
data class StrokePayload(
    val points: List<InkPoint> = emptyList(),
    val color: Long = 0xFF111827L,
    val width: Float = 4f,
    val tool: String = "pen",
)

@Serializable
data class TextPayload(
    val text: String = "",
    val color: Long = 0xFF111827L,
    val fontSize: Float = 28f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val highlight: String = "",
)

@Serializable
data class StickyPayload(
    val text: String = "",
    val color: Long = 0xFFFFE082L,
    val textColor: Long = 0xFF111827L,
)

@Serializable
data class ShapePayload(
    val shape: String = "rect",
    val color: Long = 0xFF111827L,
    val width: Float = 4f,
    val fill: Boolean = false,
    val direction: String = "tlbr",
)

// ------------------------------------------------------------------ table/list

@Serializable
data class TableColumn(val width: Float = 120f)

@Serializable
data class TableCellStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val color: String = "#FF111827",
    val fill: String = "",
)

@Serializable
data class Borders(
    val width: Float = 1f,
    val color: String = "#FF9CA3AF",
    val style: String = "solid",
)

@Serializable
data class Fills(
    val header: String = "#FFF3F4F6",
    val body: String = "#FFFFFFFF",
)

@Serializable
data class Cell(
    val r: Int = 0,
    val c: Int = 0,
    val rowSpan: Int = 1,
    val colSpan: Int = 1,
    val text: String = "",
    val style: TableCellStyle = TableCellStyle(),
)

@Serializable
data class TablePayload(
    val rows: Int = 4,
    val cols: Int = 4,
    val columns: List<TableColumn> = List(4) { TableColumn(120f) },
    val rowHeights: List<Float> = List(4) { 42f },
    val cells: List<Cell> = emptyList(),
    val borders: Borders = Borders(),
    val fills: Fills = Fills(),
    val fontSize: Float = 16f,
    val color: String = "#FF111827",
    val clip: Boolean = true,
)

@Serializable
data class ListPayload(
    val listStyle: String = "bullet",
    val items: List<String> = listOf("Item 1", "Item 2", "Item 3"),
    val color: String = "#FF111827",
    val fontSize: Float = 20f,
    val itemSpacing: Float = 6f,
    val checked: List<Boolean> = emptyList(),
)

object InkCodec {
    fun strokeToJson(p: StrokePayload): String = CanvasJson.encodeToString(StrokePayload.serializer(), p)
    fun strokeOf(json: String): StrokePayload? =
        runCatching { CanvasJson.decodeFromString(StrokePayload.serializer(), json) }.getOrNull()

    fun textToJson(p: TextPayload): String = CanvasJson.encodeToString(TextPayload.serializer(), p)
    fun textOf(json: String): TextPayload? {
        // List payloads are stored in TEXT objects too; never decode them as plain text.
        if (listOf(json) != null) return null
        return runCatching { CanvasJson.decodeFromString(TextPayload.serializer(), json) }.getOrNull()
    }

    fun stickyToJson(p: StickyPayload): String = CanvasJson.encodeToString(StickyPayload.serializer(), p)
    fun stickyOf(json: String): StickyPayload? =
        runCatching { CanvasJson.decodeFromString(StickyPayload.serializer(), json) }.getOrNull()

    fun shapeToJson(p: ShapePayload): String = CanvasJson.encodeToString(ShapePayload.serializer(), p)
    fun shapeOf(json: String): ShapePayload? =
        runCatching { CanvasJson.decodeFromString(ShapePayload.serializer(), json) }.getOrNull()

    fun tableToJson(p: TablePayload): String = CanvasJson.encodeToString(TablePayload.serializer(), p)
    fun tableOf(json: String): TablePayload? =
        runCatching { CanvasJson.decodeFromString(TablePayload.serializer(), json) }.getOrNull()

    fun listToJson(p: ListPayload): String = CanvasJson.encodeToString(ListPayload.serializer(), p)

    /** Returns a list payload only when the JSON object declares `listStyle` or `items`. */
    fun listOf(json: String): ListPayload? {
        val obj = runCatching { CanvasJson.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
        if (!obj.containsKey("listStyle") && !obj.containsKey("items")) return null
        return runCatching { CanvasJson.decodeFromString(ListPayload.serializer(), json) }.getOrNull()
    }
}

fun colorFromHex(hex: String, fallback: Long = 0xFF111827L): Int {
    val s = hex.trim().removePrefix("#")
    return try {
        when (s.length) {
            8 -> s.toLong(16).toInt()
            6 -> (0xFF000000L or s.toLong(16)).toInt()
            else -> fallback.toInt()
        }
    } catch (_: Throwable) {
        fallback.toInt()
    }
}

fun objectKindLabel(kind: ObjectKind, payloadJson: String): String = when {
    kind == ObjectKind.TABLE -> "Table"
    kind == ObjectKind.TEXT && InkCodec.listOf(payloadJson)?.let { isChecklist(it) } == true -> "Checklist"
    kind == ObjectKind.TEXT && InkCodec.listOf(payloadJson) != null -> "List"
    else -> kind.name.lowercase()
}

fun isChecklist(lp: ListPayload): Boolean = lp.listStyle.equals("checklist", ignoreCase = true)

/** Pads missing checked entries with false and truncates extras so checked stays parallel to items. */
fun ListPayload.normalized(): ListPayload {
    val n = items.size
    val c = List(n) { i -> checked.getOrNull(i) ?: false }
    return if (checked.size == n) this else copy(checked = c)
}

fun TablePayload.normalized(): TablePayload {
    val rCount = rows.coerceAtLeast(1)
    val cCount = cols.coerceAtLeast(1)
    val widths = List(cCount) { i -> columns.getOrNull(i)?.width?.takeIf { it > 0f } ?: 120f }
    val heights = List(rCount) { i -> rowHeights.getOrNull(i)?.takeIf { it > 0f } ?: 42f }
    return copy(rows = rCount, cols = cCount, columns = widths.map { TableColumn(it) }, rowHeights = heights)
}

fun tableWidthOf(table: TablePayload): Long {
    val t = table.normalized()
    return t.columns.fold(0f) { acc, col -> acc + col.width }.roundToLong().coerceAtLeast(1L)
}

fun tableHeightOf(table: TablePayload): Long {
    val t = table.normalized()
    return t.rowHeights.fold(0f) { acc, h -> acc + h }.roundToLong().coerceAtLeast(1L)
}

fun defaultTable(x: Float, y: Float): CanvasObject = CanvasObject(
    id = newId(),
    kind = ObjectKind.TABLE,
    layerId = "table",
    z = "0",
    rect = RectI(x.roundToLong(), y.roundToLong(), 480L, 168L),
    payloadJson = InkCodec.tableToJson(TablePayload()),
    revision = Revision(),
)

fun defaultList(x: Float, y: Float): CanvasObject = CanvasObject(
    id = newId(),
    kind = ObjectKind.TEXT,
    layerId = "ink",
    z = "0",
    rect = RectI(x.roundToLong(), y.roundToLong(), 320L, 140L),
    payloadJson = InkCodec.listToJson(ListPayload()),
    revision = Revision(),
)

fun defaultChecklist(x: Float, y: Float): CanvasObject = CanvasObject(
    id = newId(),
    kind = ObjectKind.TEXT,
    layerId = "ink",
    z = "0",
    rect = RectI(x.roundToLong(), y.roundToLong(), 320L, 140L),
    payloadJson = InkCodec.listToJson(
        ListPayload(
            listStyle = "checklist",
            items = listOf("Item 1", "Item 2", "Item 3"),
            checked = listOf(false, false, false),
        ),
    ),
    revision = Revision(),
)

/** Configures [paint] for a styled [TextPayload] at [textSize] target units. */
fun configureTextPaint(paint: Paint, sp: TextPayload, textSize: Float) {
    paint.isAntiAlias = true
    paint.color = sp.color.toInt()
    paint.textSize = textSize
    paint.typeface = when {
        sp.bold && sp.italic -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
        sp.bold -> Typeface.DEFAULT_BOLD
        sp.italic -> Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
        else -> Typeface.DEFAULT
    }
    paint.isUnderlineText = sp.underline
}

/** Highlight ARGB int for [TextPayload.highlight]; 0 when unset/invalid. */
fun highlightColorOf(sp: TextPayload): Int {
    if (sp.highlight.isBlank()) return 0
    val c = colorFromHex(sp.highlight, 0)
    return if (android.graphics.Color.alpha(c) == 0) 0 else c
}

/** Word/character wrapping text painter shared by the on-screen canvas and PDF export. */
fun drawWrappedText(
    canvas: Canvas,
    text: String,
    x: Float,
    y: Float,
    paint: Paint,
    maxWidth: Float,
    lineHeight: Float,
    highlightColor: Int = 0,
): Float {
    var cy = y
    val hlPaint = if (highlightColor != 0) Paint().apply {
        isAntiAlias = true
        style = Paint.Style.FILL
        color = highlightColor
    } else null
    fun drawLine(line: String) {
        if (hlPaint != null) {
            val tw = paint.measureText(line)
            val top = cy - paint.textSize * 0.92f
            val bottom = cy + paint.textSize * 0.28f
            canvas.drawRect(x - 1f, top, x + tw + 1f, bottom, hlPaint)
        }
        canvas.drawText(line, x, cy, paint)
    }
    for (raw in text.split('\n')) {
        if (raw.isEmpty()) {
            cy += lineHeight
            continue
        }
        var line = ""
        for (ch in raw) {
            val candidate = line + ch
            if (paint.measureText(candidate) > maxWidth && line.isNotEmpty()) {
                drawLine(line)
                cy += lineHeight
                line = ch.toString()
            } else {
                line = candidate
            }
        }
        if (line.isNotEmpty()) {
            drawLine(line)
            cy += lineHeight
        }
    }
    return cy
}

/**
 * Builds the outline of a SHAPE payload inside the target-coordinate rect
 * ([left],[top],[w],[h]). Supports rect, ellipse, line, arrow, triangle, diamond, star.
 */
fun buildShapePath(shape: String, direction: String, left: Float, top: Float, w: Float, h: Float): Path {
    val path = Path()
    val right = left + w
    val bottom = top + h
    val cx = left + w / 2f
    val cy = top + h / 2f
    when (shape.lowercase()) {
        "ellipse" -> {
            path.addOval(left, top, right, bottom, Path.Direction.CW)
        }
        "line", "arrow" -> {
            if (direction.equals("trbl", ignoreCase = true)) {
                path.moveTo(right, top)
                path.lineTo(left, bottom)
            } else {
                path.moveTo(left, top)
                path.lineTo(right, bottom)
            }
        }
        "triangle" -> {
            path.moveTo(cx, top)
            path.lineTo(right, bottom)
            path.lineTo(left, bottom)
            path.close()
        }
        "diamond" -> {
            path.moveTo(cx, top)
            path.lineTo(right, cy)
            path.lineTo(cx, bottom)
            path.lineTo(left, cy)
            path.close()
        }
        "star" -> {
            val rx = w / 2f
            val ry = h / 2f
            val inner = 0.4f
            for (i in 0 until 10) {
                val angle = Math.toRadians((-90 + i * 36).toDouble())
                val f = if (i % 2 == 0) 1f else inner
                val px = cx + (Math.cos(angle) * rx * f).toFloat()
                val py = cy + (Math.sin(angle) * ry * f).toFloat()
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
        }
        else -> {
            path.addRect(left, top, right, bottom, Path.Direction.CW)
        }
    }
    return path
}

/**
 * Draws a SHAPE payload in target units (screen px or PDF pt). [scale] converts world
 * units to target units so stroke widths and arrowheads stay proportional.
 */
fun drawShape(canvas: Canvas, sp: ShapePayload, left: Float, top: Float, w: Float, h: Float, scale: Float) {
    val shape = sp.shape.lowercase()
    val strokeW = (sp.width * scale).coerceAtLeast(1f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = sp.color.toInt()
        style = Paint.Style.STROKE
        strokeWidth = strokeW
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    if (shape == "rect" || shape == "ellipse") {
        if (sp.fill) paint.style = Paint.Style.FILL
        val path = buildShapePath(shape, sp.direction, left, top, w, h)
        canvas.drawPath(path, paint)
        return
    }
    if (shape == "line" || shape == "arrow") {
        val trbl = sp.direction.equals("trbl", ignoreCase = true)
        val sx0 = if (trbl) left + w else left
        val sy0 = top
        val ex = if (trbl) left else left + w
        val ey = top + h
        val linePath = buildShapePath(shape, sp.direction, left, top, w, h)
        canvas.drawPath(linePath, paint)
        if (shape == "arrow") {
            val dx = ex - sx0
            val dy = ey - sy0
            val len = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (len > 0.5f) {
                val ux = dx / len
                val uy = dy / len
                val hl = minOf(12f * scale, len * 0.5f).coerceAtLeast(4f * scale).coerceAtMost(len)
                val hw = hl * 0.85f
                val bx = ex - ux * hl
                val by = ey - uy * hl
                val px = -uy
                val py = ux
                val head = Path()
                head.moveTo(ex, ey)
                head.lineTo(bx + px * hw / 2f, by + py * hw / 2f)
                head.lineTo(bx - px * hw / 2f, by - py * hw / 2f)
                head.close()
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = sp.color.toInt()
                    style = Paint.Style.FILL
                }
                canvas.drawPath(head, fillPaint)
            }
        }
        return
    }
    if (sp.fill) paint.style = Paint.Style.FILL
    canvas.drawPath(buildShapePath(shape, sp.direction, left, top, w, h), paint)
}

/**
 * Draws a TABLE payload with its top-left corner at ([left], [top]) in canvas units.
 * [scale] converts world units to canvas units (viewport zoom for screen, 1 for PDF).
 */
fun drawTable(canvas: Canvas, raw: TablePayload, left: Float, top: Float, scale: Float) {
    val t = raw.normalized()
    val colLeft = FloatArray(t.cols + 1)
    for (c in 0 until t.cols) colLeft[c + 1] = colLeft[c] + t.columns[c].width * scale
    val rowTop = FloatArray(t.rows + 1)
    for (r in 0 until t.rows) rowTop[r + 1] = rowTop[r] + t.rowHeights[r] * scale
    val totalW = colLeft[t.cols]
    val totalH = rowTop[t.rows]

    val cellMap = HashMap<Pair<Int, Int>, Cell>()
    for (cell in t.cells) {
        if (cell.r in 0 until t.rows && cell.c in 0 until t.cols) cellMap[cell.r to cell.c] = cell
    }

    // Cell fills (header/body defaults, per-cell override).
    val fillPaint = Paint().apply { isAntiAlias = true; style = Paint.Style.FILL }
    for (r in 0 until t.rows) {
        for (c in 0 until t.cols) {
            val cell = cellMap[r to c]
            val hex = cell?.style?.fill?.takeIf { it.isNotBlank() }
                ?: if (r == 0) t.fills.header else t.fills.body
            if (hex.isNotBlank()) {
                fillPaint.color = colorFromHex(hex, 0)
                canvas.drawRect(left + colLeft[c], top + rowTop[r], left + colLeft[c + 1], top + rowTop[r + 1], fillPaint)
            }
        }
    }

    // Grid borders.
    val borderWidth = (t.borders.width * scale).coerceAtLeast(1f)
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = colorFromHex(t.borders.color, 0xFF9CA3AF)
        strokeWidth = borderWidth
        when (t.borders.style.lowercase()) {
            "dashed", "dash" -> pathEffect = DashPathEffect(floatArrayOf(4f * scale, 3f * scale), 0f)
            "dotted", "dot" -> pathEffect = DashPathEffect(floatArrayOf(borderWidth, borderWidth * 2f), 0f)
        }
    }
    canvas.drawRect(left, top, left + totalW, top + totalH, borderPaint)
    for (r in 1 until t.rows) {
        val y = top + rowTop[r]
        canvas.drawLine(left, y, left + totalW, y, borderPaint)
    }
    for (c in 1 until t.cols) {
        val x = left + colLeft[c]
        canvas.drawLine(x, top, x, top + totalH, borderPaint)
    }

    // Cell text: padded, top-left aligned, wrapped and clipped to the cell.
    val pad = 6f * scale
    val lineHeight = t.fontSize * 1.25f * scale
    val covered = HashSet<Pair<Int, Int>>()
    for (r in 0 until t.rows) {
        for (c in 0 until t.cols) {
            if ((r to c) in covered) continue
            val cell = cellMap[r to c]
            val rowSpan = (cell?.rowSpan ?: 1).coerceAtLeast(1)
            val colSpan = (cell?.colSpan ?: 1).coerceAtLeast(1)
            val r2 = (r + rowSpan).coerceAtMost(t.rows)
            val c2 = (c + colSpan).coerceAtMost(t.cols)
            for (rr in r until r2) for (cc in c until c2) if (rr != r || cc != c) covered.add(rr to cc)
            val text = cell?.text ?: ""
            if (text.isEmpty()) continue
            val cellW = colLeft[c2] - colLeft[c] - pad * 2f
            val cellH = rowTop[r2] - rowTop[r] - pad * 2f
            if (cellW <= 1f || cellH <= 1f) continue
            val style = cell?.style
            val bold = r == 0 || style?.bold == true
            val italic = style?.italic == true
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colorFromHex(style?.color?.takeIf { it.isNotBlank() } ?: t.color, 0xFF111827)
                textSize = t.fontSize * scale
                typeface = when {
                    bold && italic -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
                    bold -> Typeface.DEFAULT_BOLD
                    italic -> Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
                    else -> Typeface.DEFAULT
                }
            }
            canvas.save()
            if (t.clip) {
                canvas.clipRect(left + colLeft[c], top + rowTop[r], left + colLeft[c2], top + rowTop[r2])
            }
            drawWrappedText(
                canvas = canvas,
                text = text,
                x = left + colLeft[c] + pad,
                y = top + rowTop[r] + pad + t.fontSize * scale,
                paint = paint,
                maxWidth = cellW,
                lineHeight = lineHeight,
            )
            canvas.restore()
        }
    }
}

/**
 * Draws a LIST payload with its top-left corner at ([left], [top]) and width [widthUnits]
 * in world units, scaled by [scale].
 */
fun drawList(canvas: Canvas, lp: ListPayload, left: Float, top: Float, widthUnits: Float, scale: Float) {
    val markerW = 26f * scale
    val textX = left + markerW
    val maxW = (widthUnits * scale - markerW).coerceAtLeast(20f * scale)
    val fontSize = lp.fontSize.coerceAtLeast(1f) * scale
    val lineHeight = (lp.fontSize * 1.35f + lp.itemSpacing) * scale
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorFromHex(lp.color, 0xFF111827)
        textSize = fontSize
    }
    val numbered = lp.listStyle.equals("numbered", ignoreCase = true)
    val checklist = isChecklist(lp)
    val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorFromHex(lp.color, 0xFF111827)
        style = Paint.Style.STROKE
        strokeWidth = (1.8f * scale).coerceAtLeast(1f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    var y = top + fontSize
    lp.items.forEachIndexed { idx, item ->
        if (checklist) {
            val box = 16f * scale
            val boxLeft = left + 1f * scale
            val centerY = y - fontSize * 0.34f
            val boxTop = centerY - box / 2f
            val radius = 3f * scale
            canvas.drawRoundRect(boxLeft, boxTop, boxLeft + box, boxTop + box, radius, radius, markerPaint)
            if (lp.checked.getOrNull(idx) == true) {
                val check = Path()
                check.moveTo(boxLeft + box * 0.22f, centerY + box * 0.02f)
                check.lineTo(boxLeft + box * 0.43f, centerY + box * 0.24f)
                check.lineTo(boxLeft + box * 0.80f, centerY - box * 0.26f)
                canvas.drawPath(check, markerPaint)
            }
        } else {
            val marker = if (numbered) "${idx + 1}." else "\u2022"
            canvas.drawText(marker, left, y, paint)
        }
        val lines = mutableListOf<String>()
        for (raw in item.split('\n')) {
            if (raw.isEmpty()) {
                lines.add("")
                continue
            }
            var line = ""
            for (ch in raw) {
                val candidate = line + ch
                if (paint.measureText(candidate) > maxW && line.isNotEmpty()) {
                    lines.add(line)
                    line = ch.toString()
                } else {
                    line = candidate
                }
            }
            if (line.isNotEmpty()) lines.add(line)
        }
        if (lines.isEmpty()) {
            y += lineHeight
        } else {
            lines.forEachIndexed { i, textLine ->
                if (i > 0) y += lineHeight
                if (textLine.isNotEmpty()) canvas.drawText(textLine, textX, y, paint)
            }
            y += lineHeight
        }
    }
}

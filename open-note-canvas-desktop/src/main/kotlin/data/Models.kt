package data

import androidx.compose.ui.graphics.Color
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.CanvasJson
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.RectI
import com.opennote.canvas.core.Revision
import com.opennote.canvas.core.fromJson
import com.opennote.canvas.core.toJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToLong
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

@Serializable
data class StrokePoint(
    val x: Double,
    val y: Double,
    val p: Double = 1.0,
    val t: Long = 0L,
    val tilt: Double = 0.0,
)

@Serializable
data class StrokePayload(
    val brush: String = "pen",
    val color: String = "#FF1F2937",
    val width: Double = 3.0,
    val points: List<StrokePoint> = emptyList(),
)

@Serializable
data class TextPayload(
    val text: String = "",
    val color: String = "#FF111827",
    val fontSize: Double = 24.0,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val highlight: String = "",
)

@Serializable
data class StickyPayload(
    val text: String = "",
    val color: String = "#FFFFF3A8",
    val textColor: String = "#FF111827",
)

@Serializable
data class ShapePayload(
    val shape: String = "rect",
    val stroke: String = "#FF2563EB",
    val fill: String? = null,
    val strokeWidth: Double = 2.5,
    val direction: String = "tlbr",
)

@Serializable
data class ImagePayload(
    val name: String = "",
    val mime: String = "",
    val assetSha256: String = "",
)

@Serializable
data class CellStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val color: String = "#FF111827",
    val fill: String = "",
)

@Serializable
data class TableCell(
    val r: Int = 0,
    val c: Int = 0,
    val rowSpan: Int = 1,
    val colSpan: Int = 1,
    val text: String = "",
    val style: CellStyle = CellStyle(),
)

@Serializable
data class TableColumn(
    val width: Double = 120.0,
)

@Serializable
data class TableBorders(
    val width: Double = 1.0,
    val color: String = "#FF9CA3AF",
    val style: String = "solid",
)

@Serializable
data class TableFills(
    val header: String = "#FFF3F4F6",
    val body: String = "#FFFFFFFF",
)

@Serializable
data class TablePayload(
    val rows: Int = 4,
    val cols: Int = 4,
    val columns: List<TableColumn> = List(4) { TableColumn() },
    val rowHeights: List<Double> = List(4) { 42.0 },
    val cells: List<TableCell> = emptyList(),
    val borders: TableBorders = TableBorders(),
    val fills: TableFills = TableFills(),
    val fontSize: Double = 16.0,
    val color: String = "#FF111827",
    val clip: Boolean = true,
)

@Serializable
data class ListPayload(
    val listStyle: String = "bullet",
    val items: List<String> = listOf("Item 1", "Item 2", "Item 3"),
    val color: String = "#FF111827",
    val fontSize: Double = 20.0,
    val itemSpacing: Double = 6.0,
    val checked: List<Boolean> = emptyList(),
)

val SHAPE_KINDS: List<String> = listOf("rect", "ellipse", "line", "arrow", "triangle", "diamond", "star")

fun normalizeChecked(checked: List<Boolean>, count: Int): List<Boolean> =
    List(count.coerceAtLeast(0)) { checked.getOrElse(it) { false } }

fun ListPayload.normalizedChecked(): List<Boolean> = normalizeChecked(checked, items.size)

fun TablePayload.normalized(): TablePayload {
    val fixedRows = rows.coerceAtLeast(1)
    val fixedCols = cols.coerceAtLeast(1)
    val normColumns = (0 until fixedCols).map { i ->
        columns.getOrNull(i)?.takeIf { it.width > 0.0 } ?: TableColumn()
    }
    val normRows = (0 until fixedRows).map { i ->
        rowHeights.getOrNull(i)?.takeIf { it > 0.0 } ?: 42.0
    }
    return copy(
        rows = fixedRows,
        cols = fixedCols,
        columns = normColumns,
        rowHeights = normRows,
        cells = cells.filter { it.r in 0 until fixedRows && it.c in 0 until fixedCols },
    )
}

fun TablePayload.widthUnits(): Double = columns.sumOf { it.width }

fun TablePayload.heightUnits(): Double = rowHeights.sumOf { it }

fun defaultTablePayload(): TablePayload = TablePayload()

fun defaultListPayload(): ListPayload = ListPayload()

fun defaultChecklistPayload(): ListPayload = ListPayload(
    listStyle = "checklist",
    items = listOf("Item 1", "Item 2", "Item 3"),
    checked = listOf(false, false, false),
)

fun tableRect(x: Double, y: Double, payload: TablePayload = defaultTablePayload()): RectI {
    val n = payload.normalized()
    return RectI(
        x = floor(x).toLong(),
        y = floor(y).toLong(),
        w = n.widthUnits().roundToLong().coerceAtLeast(1L),
        h = n.heightUnits().roundToLong().coerceAtLeast(1L),
    )
}

fun listRect(x: Double, y: Double): RectI =
    RectI(x = floor(x).toLong(), y = floor(y).toLong(), w = 320L, h = 140L)

/** Pure geometry translation used by drag-to-move preview/persist (rect Long, STROKE points translated too). */
fun movedObject(obj: CanvasObject, dxWorld: Double, dyWorld: Double): CanvasObject {
    val dx = dxWorld.roundToLong()
    val dy = dyWorld.roundToLong()
    if (dx == 0L && dy == 0L) return obj
    if (obj.kind == ObjectKind.STROKE) {
        val payload = PayloadCodec.stroke(obj.payloadJson)
        val points = payload.points.map { it.copy(x = it.x + dx.toDouble(), y = it.y + dy.toDouble()) }
        val newPayload = payload.copy(points = points)
        val newRect = obj.rect?.let { RectI(it.x + dx, it.y + dy, it.w, it.h) }
            ?: strokeBounds(points, payload.width)
        return obj.copy(rect = newRect, payloadJson = newPayload.toJson(), revision = Revision())
    }
    val newRect = obj.rect?.let { RectI(it.x + dx, it.y + dy, it.w, it.h) } ?: return obj
    return obj.copy(rect = newRect, revision = Revision())
}

object PayloadCodec {
    fun stroke(json: String): StrokePayload =
        runCatching { json.fromJson<StrokePayload>() }.getOrElse { StrokePayload() }

    fun text(json: String): TextPayload =
        runCatching { json.fromJson<TextPayload>() }.getOrElse { TextPayload() }

    fun sticky(json: String): StickyPayload =
        runCatching { json.fromJson<StickyPayload>() }.getOrElse { StickyPayload() }

    fun shape(json: String): ShapePayload =
        runCatching { json.fromJson<ShapePayload>() }.getOrElse { ShapePayload() }

    fun image(json: String): ImagePayload =
        runCatching { json.fromJson<ImagePayload>() }.getOrElse { ImagePayload() }

    fun table(json: String): TablePayload? =
        runCatching { json.fromJson<TablePayload>() }.getOrNull()?.normalized()

    /** Non-null only when the JSON looks like a list payload (contains "items" or "listStyle"). */
    fun list(json: String): ListPayload? {
        val element = runCatching { CanvasJson.parseToJsonElement(json) }.getOrNull() as? JsonObject ?: return null
        if (!element.containsKey("items") && !element.containsKey("listStyle")) return null
        return runCatching { json.fromJson<ListPayload>() }.getOrNull()
    }

    fun encode(value: Any): String = when (value) {
        is StrokePayload -> value.toJson()
        is TextPayload -> value.toJson()
        is StickyPayload -> value.toJson()
        is ShapePayload -> value.toJson()
        is ImagePayload -> value.toJson()
        is TablePayload -> value.toJson()
        is ListPayload -> value.toJson()
        else -> CanvasJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), kotlinx.serialization.json.JsonObject(emptyMap()))
    }
}

fun parseHexColor(hex: String, fallback: Color = Color(0xFF1F2937)): Color {
    val cleaned = hex.trim().removePrefix("#")
    return runCatching {
        when (cleaned.length) {
            6 -> Color(0xFF000000 or cleaned.toLong(16))
            8 -> Color(cleaned.toLong(16))
            else -> fallback
        }
    }.getOrElse { fallback }
}

fun colorToHex(color: Color, withAlpha: Boolean = true): String {
    val r = (color.red * 255f + 0.5f).toInt().coerceIn(0, 255)
    val g = (color.green * 255f + 0.5f).toInt().coerceIn(0, 255)
    val b = (color.blue * 255f + 0.5f).toInt().coerceIn(0, 255)
    val a = (color.alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
    return if (withAlpha) String.format("#%02X%02X%02X%02X", a, r, g, b)
    else String.format("#%02X%02X%02X", r, g, b)
}

data class Rgb(val r: Float, val g: Float, val b: Float)

fun hexToRgb(hex: String, fallback: Rgb = Rgb(0f, 0f, 0f)): Rgb {
    val cleaned = hex.trim().removePrefix("#")
    return runCatching {
        when (cleaned.length) {
            6 -> Rgb(
                cleaned.substring(0, 2).toInt(16) / 255f,
                cleaned.substring(2, 4).toInt(16) / 255f,
                cleaned.substring(4, 6).toInt(16) / 255f,
            )
            8 -> Rgb(
                cleaned.substring(2, 4).toInt(16) / 255f,
                cleaned.substring(4, 6).toInt(16) / 255f,
                cleaned.substring(6, 8).toInt(16) / 255f,
            )
            else -> fallback
        }
    }.getOrElse { fallback }
}

fun strokeBounds(points: List<StrokePoint>, width: Double): RectI {
    if (points.isEmpty()) return RectI(0L, 0L, 1L, 1L)
    var minX = Double.MAX_VALUE
    var minY = Double.MAX_VALUE
    var maxX = -Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE
    for (p in points) {
        minX = min(minX, p.x)
        minY = min(minY, p.y)
        maxX = max(maxX, p.x)
        maxY = max(maxY, p.y)
    }
    val pad = max(width / 2.0, 1.0)
    val x = floor(minX - pad).toLong()
    val y = floor(minY - pad).toLong()
    val w = max(1L, floor(maxX + pad).toLong() - x)
    val h = max(1L, floor(maxY + pad).toLong() - y)
    return RectI(x = x, y = y, w = w, h = h)
}

fun normalizedRect(x0: Double, y0: Double, x1: Double, y1: Double): RectI {
    val x = floor(min(x0, x1)).toLong()
    val y = floor(min(y0, y1)).toLong()
    val w = max(1L, floor(max(x0, x1)).toLong() - x)
    val h = max(1L, floor(max(y0, y1)).toLong() - y)
    return RectI(x = x, y = y, w = w, h = h)
}

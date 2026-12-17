package ui

import AppController
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.RectI
import com.opennote.canvas.core.Revision
import com.opennote.canvas.core.newId
import com.opennote.canvas.core.toJson
import data.PayloadCodec
import data.CellStyle
import data.ListPayload
import data.ShapePayload
import data.StickyPayload
import data.StrokePayload
import data.StrokePoint
import data.TableCell
import data.TablePayload
import data.TextPayload
import data.defaultListPayload
import data.defaultChecklistPayload
import data.defaultTablePayload
import data.listRect
import data.movedObject
import data.normalizedRect
import data.parseHexColor
import data.strokeBounds
import data.tableRect
import data.normalized
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class EditorTool(val label: String) {
    HAND("Hand"),
    PEN("Pen"),
    TEXT("Text"),
    STICKY("Sticky"),
    SHAPE("Shape"),
    TABLE("Table"),
    LIST("List"),
    TODO("Todo"),
    SELECT("Select"),
    ERASE("Erase"),
}

class EditorViewState {
    var tool by mutableStateOf(EditorTool.PEN)
    var penColor by mutableStateOf(UiPalette.penColors[0])
    var penWidth by mutableFloatStateOf(3f)
    var stickyColor by mutableStateOf(UiPalette.stickyColors[0])
    var shapeKind by mutableStateOf("rect")
    var shapePickerOpen by mutableStateOf(false)
    var shapeColor by mutableStateOf(UiPalette.shapeColors[0])
    var selectedId by mutableStateOf<String?>(null)
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)
    var liveStroke by mutableStateOf<List<StrokePoint>>(emptyList())
    var liveShape by mutableStateOf<Pair<Offset, Offset>?>(null)
    var cursorWorld by mutableStateOf(Offset.Zero)
    var dragId by mutableStateOf<String?>(null)
    var dragDelta by mutableStateOf(Offset.Zero)
}

private fun toWorld(screen: Offset, offset: Offset, scale: Float): Offset =
    Offset((screen.x - offset.x) / scale, (screen.y - offset.y) / scale)

private fun distanceToSegment(p: Offset, a: Offset, b: Offset): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val len2 = dx * dx + dy * dy
    if (len2 <= 0.0001f) return (p - a).getDistance()
    val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / len2).coerceIn(0f, 1f)
    val proj = Offset(a.x + t * dx, a.y + t * dy)
    return (p - proj).getDistance()
}

fun hitTest(objects: List<CanvasObject>, world: Offset, zoom: Float): CanvasObject? {
    for (obj in objects.asReversed()) {
        when (obj.kind) {
            ObjectKind.STROKE -> {
                val payload = PayloadCodec.stroke(obj.payloadJson)
                val pts = payload.points
                if (pts.isEmpty()) continue
                val threshold = max(payload.width / 2.0, 6.0 / zoom) + 2.0
                if (pts.size == 1) {
                    val p = Offset(pts[0].x.toFloat(), pts[0].y.toFloat())
                    if ((world - p).getDistance() <= threshold) return obj
                } else {
                    var prev = Offset(pts[0].x.toFloat(), pts[0].y.toFloat())
                    for (i in 1 until pts.size) {
                        val cur = Offset(pts[i].x.toFloat(), pts[i].y.toFloat())
                        if (distanceToSegment(world, prev, cur) <= threshold) return obj
                        prev = cur
                    }
                }
            }
            ObjectKind.TEXT, ObjectKind.STICKY, ObjectKind.SHAPE, ObjectKind.IMAGE, ObjectKind.TABLE -> {
                val r = obj.rect ?: continue
                if (world.x >= r.x && world.x <= r.x + r.w && world.y >= r.y && world.y <= r.y + r.h) return obj
            }
            else -> Unit
        }
    }
    return null
}

@Composable
fun EditorCanvas(
    vs: EditorViewState,
    controller: AppController,
    canvasId: String,
    pageId: String,
    objects: List<CanvasObject>,
    bgSha: String?,
    bgWorldSize: Size,
    imageCache: Map<String, ImageBitmap>,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val focusRequester = remember { FocusRequester() }
    val objectsLatest = rememberUpdatedState(objects)

    fun deleteSelected() {
        val id = vs.selectedId ?: return
        val obj = objectsLatest.value.firstOrNull { it.id == id } ?: return
        controller.deleteObject(canvasId, pageId, obj)
        vs.selectedId = null
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && (e.key == Key.Delete || e.key == Key.Backspace)) {
                    if (vs.selectedId != null) {
                        deleteSelected()
                        true
                    } else {
                        false
                    }
                } else {
                    false
                }
            }
            .pointerInput(pageId) {
                awaitPointerEventScope {
                    var mode = 0 // 0 idle, 1 pan, 2 draw, 3 shape
                    var lastPan = Offset.Zero
                    var strokePts = ArrayList<StrokePoint>()
                    var strokeStartNanos = 0L
                    var shapeStart = Offset.Zero
                    var dragStartScreen = Offset.Zero
                    var dragging = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: continue
                        when (event.type) {
                            PointerEventType.Scroll -> {
                                val delta = change.scrollDelta.y
                                if (delta != 0f) {
                                    val old = vs.scale
                                    val factor = if (delta > 0f) 0.88f else 1f / 0.88f
                                    val next = (old * factor).coerceIn(0.1f, 12f)
                                    val cursor = change.position
                                    vs.offset = cursor - (cursor - vs.offset) * (next / old)
                                    vs.scale = next
                                }
                                change.consume()
                            }

                            PointerEventType.Press -> {
                                runCatching { focusRequester.requestFocus() }
                                val pos = change.position
                                val buttons = event.buttons
                                val wantPan = buttons.isSecondaryPressed || buttons.isTertiaryPressed || vs.tool == EditorTool.HAND
                                if (wantPan) {
                                    mode = 1
                                    lastPan = pos
                                } else {
                                    val w = toWorld(pos, vs.offset, vs.scale)
                                    vs.cursorWorld = w
                                    when (vs.tool) {
                                        EditorTool.PEN -> {
                                            strokePts = ArrayList()
                                            strokeStartNanos = System.nanoTime()
                                            strokePts.add(StrokePoint(x = w.x.toDouble(), y = w.y.toDouble(), p = 1.0, t = 0L, tilt = 0.0))
                                            vs.liveStroke = strokePts.toList()
                                            mode = 2
                                        }
                                        EditorTool.SHAPE -> {
                                            shapeStart = w
                                            vs.liveShape = w to w
                                            mode = 3
                                        }
                                        EditorTool.SELECT -> {
                                            val hit = hitTest(objectsLatest.value, w, vs.scale)
                                            vs.selectedId = hit?.id
                                            if (hit != null) {
                                                dragStartScreen = pos
                                                dragging = false
                                                vs.dragId = hit.id
                                                vs.dragDelta = Offset.Zero
                                                mode = 4
                                            }
                                        }
                                        EditorTool.ERASE -> {
                                            val hit = hitTest(objectsLatest.value, w, vs.scale)
                                            if (hit != null) {
                                                controller.deleteObject(canvasId, pageId, hit)
                                                if (vs.selectedId == hit.id) vs.selectedId = null
                                            }
                                        }
                                        EditorTool.TEXT -> {
                                            val r = RectI(w.x.toLong(), w.y.toLong(), 300L, 140L)
                                            val obj = CanvasObject(
                                                id = newId(),
                                                kind = ObjectKind.TEXT,
                                                layerId = "ink",
                                                z = controller.nextZ(canvasId, pageId),
                                                rect = r,
                                                payloadJson = TextPayload(text = "", color = vs.penColor, fontSize = 24.0).toJson(),
                                                revision = Revision(),
                                            )
                                            controller.saveObject(canvasId, pageId, obj)
                                            vs.selectedId = obj.id
                                            vs.tool = EditorTool.SELECT
                                        }
                                        EditorTool.STICKY -> {
                                            val r = RectI((w.x - 110).toLong(), (w.y - 80).toLong(), 220L, 160L)
                                            val obj = CanvasObject(
                                                id = newId(),
                                                kind = ObjectKind.STICKY,
                                                layerId = "ink",
                                                z = controller.nextZ(canvasId, pageId),
                                                rect = r,
                                                payloadJson = StickyPayload(text = "Note", color = vs.stickyColor).toJson(),
                                                revision = Revision(),
                                            )
                                            controller.saveObject(canvasId, pageId, obj)
                                            vs.selectedId = obj.id
                                            vs.tool = EditorTool.SELECT
                                        }
                                        EditorTool.TABLE -> {
                                            val payload = defaultTablePayload()
                                            val r = tableRect(w.x.toDouble(), w.y.toDouble(), payload)
                                            val obj = CanvasObject(
                                                id = newId(),
                                                kind = ObjectKind.TABLE,
                                                layerId = "table",
                                                z = controller.nextZ(canvasId, pageId),
                                                rect = r,
                                                payloadJson = payload.toJson(),
                                                revision = Revision(),
                                            )
                                            controller.saveObject(canvasId, pageId, obj)
                                            vs.selectedId = obj.id
                                            vs.tool = EditorTool.SELECT
                                        }
                                        EditorTool.LIST -> {
                                            val payload = defaultListPayload()
                                            val r = listRect(w.x.toDouble(), w.y.toDouble())
                                            val obj = CanvasObject(
                                                id = newId(),
                                                kind = ObjectKind.TEXT,
                                                layerId = "ink",
                                                z = controller.nextZ(canvasId, pageId),
                                                rect = r,
                                                payloadJson = payload.toJson(),
                                                revision = Revision(),
                                            )
                                            controller.saveObject(canvasId, pageId, obj)
                                            vs.selectedId = obj.id
                                            vs.tool = EditorTool.SELECT
                                        }
                                        EditorTool.TODO -> {
                                            val payload = defaultChecklistPayload()
                                            val r = listRect(w.x.toDouble(), w.y.toDouble())
                                            val obj = CanvasObject(
                                                id = newId(),
                                                kind = ObjectKind.TEXT,
                                                layerId = "ink",
                                                z = controller.nextZ(canvasId, pageId),
                                                rect = r,
                                                payloadJson = payload.toJson(),
                                                revision = Revision(),
                                            )
                                            controller.saveObject(canvasId, pageId, obj)
                                            vs.selectedId = obj.id
                                            vs.tool = EditorTool.SELECT
                                        }
                                        EditorTool.HAND -> {
                                            mode = 1
                                            lastPan = pos
                                        }
                                    }
                                }
                                change.consume()
                            }

                            PointerEventType.Move -> {
                                val pos = change.position
                                vs.cursorWorld = toWorld(pos, vs.offset, vs.scale)
                                when (mode) {
                                    1 -> {
                                        vs.offset += (pos - lastPan)
                                        lastPan = pos
                                        change.consume()
                                    }
                                    2 -> {
                                        val w = toWorld(pos, vs.offset, vs.scale)
                                        val last = strokePts.lastOrNull()
                                        if (last == null || hypot(w.x - last.x.toFloat(), w.y - last.y.toFloat()) >= 1.0f / vs.scale) {
                                            val t = (System.nanoTime() - strokeStartNanos) / 1_000_000L
                                            strokePts.add(StrokePoint(x = w.x.toDouble(), y = w.y.toDouble(), p = 1.0, t = t, tilt = 0.0))
                                            vs.liveStroke = strokePts.toList()
                                        }
                                        change.consume()
                                    }
                                    3 -> {
                                        val w = toWorld(pos, vs.offset, vs.scale)
                                        vs.liveShape = shapeStart to w
                                        change.consume()
                                    }
                                    4 -> {
                                        val dx = pos.x - dragStartScreen.x
                                        val dy = pos.y - dragStartScreen.y
                                        if (!dragging && hypot(dx, dy) > 3f) dragging = true
                                        if (dragging) {
                                            vs.dragDelta = Offset(dx / vs.scale, dy / vs.scale)
                                            change.consume()
                                        }
                                    }
                                }
                            }

                            PointerEventType.Release -> {
                                when (mode) {
                                    2 -> {
                                        if (strokePts.size == 1) {
                                            val p0 = strokePts[0]
                                            strokePts.add(p0.copy(t = 1L))
                                        }
                                        if (strokePts.isNotEmpty()) {
                                            val width = vs.penWidth.toDouble()
                                            val payload = StrokePayload(color = vs.penColor, width = width, points = strokePts.toList())
                                            val obj = CanvasObject(
                                                id = newId(),
                                                kind = ObjectKind.STROKE,
                                                layerId = "ink",
                                                z = controller.nextZ(canvasId, pageId),
                                                rect = strokeBounds(payload.points, width),
                                                payloadJson = payload.toJson(),
                                                revision = Revision(),
                                            )
                                            controller.saveObject(canvasId, pageId, obj)
                                        }
                                        vs.liveStroke = emptyList()
                                    }
                                    3 -> {
                                        val end = vs.liveShape?.second
                                        if (end != null) {
                                            val x0 = min(shapeStart.x, end.x)
                                            val y0 = min(shapeStart.y, end.y)
                                            val x1 = max(shapeStart.x, end.x)
                                            val y1 = max(shapeStart.y, end.y)
                                            val dragDx = end.x - shapeStart.x
                                            val dragDy = end.y - shapeStart.y
                                            val isLinear = vs.shapeKind == "line" || vs.shapeKind == "arrow"
                                            val bigEnough = if (isLinear) (x1 - x0 > 4f || y1 - y0 > 4f) else (x1 - x0 > 4f && y1 - y0 > 4f)
                                            if (bigEnough) {
                                                val rect = normalizedRect(x0.toDouble(), y0.toDouble(), x1.toDouble(), y1.toDouble())
                                                val direction = if (dragDx * dragDy < 0f) "trbl" else "tlbr"
                                                val payload = ShapePayload(
                                                    shape = vs.shapeKind,
                                                    stroke = vs.shapeColor,
                                                    fill = null,
                                                    strokeWidth = 2.5,
                                                    direction = direction,
                                                )
                                                val obj = CanvasObject(
                                                    id = newId(),
                                                    kind = ObjectKind.SHAPE,
                                                    layerId = "ink",
                                                    z = controller.nextZ(canvasId, pageId),
                                                    rect = rect,
                                                    payloadJson = payload.toJson(),
                                                    revision = Revision(),
                                                )
                                                controller.saveObjectNow(canvasId, pageId, obj)
                                                vs.selectedId = obj.id
                                                vs.tool = EditorTool.SELECT
                                            }
                                        }
                                        vs.liveShape = null
                                    }
                                    4 -> {
                                        val id = vs.dragId
                                        val delta = vs.dragDelta
                                        if (id != null && dragging && (delta.x != 0f || delta.y != 0f)) {
                                            val obj = objectsLatest.value.firstOrNull { it.id == id }
                                            if (obj != null) {
                                                val moved = movedObject(obj, delta.x.toDouble(), delta.y.toDouble())
                                                if (moved.rect != obj.rect || moved.payloadJson != obj.payloadJson) {
                                                    controller.saveObject(canvasId, pageId, moved)
                                                }
                                            }
                                        }
                                        vs.dragId = null
                                        vs.dragDelta = Offset.Zero
                                        dragging = false
                                    }
                                }
                                mode = 0
                                change.consume()
                            }

                            else -> Unit
                        }
                    }
                }
            },
    ) {
        val s = vs.scale
        val o = vs.offset
        drawRect(CanvasBg, size = size)

        // dot grid
        val step = 100f * s
        if (step >= 26f) {
            val dot = Color(0xFFCBD5E1)
            var gx = ((o.x % step) + step) % step
            val startY = ((o.y % step) + step) % step
            while (gx < size.width) {
                var gy = startY
                while (gy < size.height) {
                    drawCircle(dot, radius = 1.2f, center = Offset(gx, gy))
                    gy += step
                }
                gx += step
            }
        }

        // page background (PDF/image frame)
        if (bgWorldSize.width > 0f && bgWorldSize.height > 0f) {
            val bgScreenW = bgWorldSize.width * s
            val bgScreenH = bgWorldSize.height * s
            val topLeft = o
            val frameSize = Size(bgScreenW, bgScreenH)
            drawRect(Color.White, topLeft = topLeft, size = frameSize)
            val bgBitmap = bgSha?.let { imageCache[it] }
            if (bgBitmap != null && bgBitmap.width > 0 && bgBitmap.height > 0) {
                drawImage(
                    image = bgBitmap,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(bgBitmap.width, bgBitmap.height),
                    dstOffset = IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()),
                    dstSize = IntSize(bgScreenW.roundToInt().coerceAtLeast(1), bgScreenH.roundToInt().coerceAtLeast(1)),
                    filterQuality = FilterQuality.Medium,
                )
            } else if (bgSha != null) {
                drawRect(Color(0xFFE2E8F0), topLeft = topLeft, size = frameSize)
            }
            drawRect(PanelBorder, topLeft = topLeft, size = frameSize, style = Stroke(1f))
        }

        // objects
        for (obj in objects) {
            val drag = if (obj.id == vs.dragId) vs.dragDelta else Offset.Zero
            val o2 = Offset(o.x + drag.x * s, o.y + drag.y * s)
            when (obj.kind) {
                ObjectKind.STROKE -> {
                    val p = PayloadCodec.stroke(obj.payloadJson)
                    if (p.points.isNotEmpty()) {
                        val pts = p.points.map { w -> Offset(w.x.toFloat() * s + o2.x, w.y.toFloat() * s + o2.y) }
                        drawStrokeScreen(pts, parseHexColor(p.color), (p.width * s).toFloat().coerceAtLeast(1.2f))
                    }
                }
                ObjectKind.TEXT -> obj.rect?.let { r ->
                    val list = PayloadCodec.list(obj.payloadJson)
                    if (list != null) drawListObject(textMeasurer, r, list, s, o2)
                    else drawTextObject(textMeasurer, r, obj.payloadJson, s, o2)
                }
                ObjectKind.TABLE -> obj.rect?.let { drawTableObject(textMeasurer, it, obj.payloadJson, s, o2) }
                ObjectKind.STICKY -> obj.rect?.let { drawStickyObject(textMeasurer, it, obj.payloadJson, s, o2) }
                ObjectKind.SHAPE -> obj.rect?.let { drawShapeObject(it, obj.payloadJson, s, o2) }
                ObjectKind.IMAGE -> obj.rect?.let { r ->
                    val left = r.x * s + o2.x
                    val top = r.y * s + o2.y
                    val w = r.w * s
                    val h = r.h * s
                    val bmp = obj.asset?.sha256?.let { imageCache[it] }
                    if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                        drawImage(
                            image = bmp,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(bmp.width, bmp.height),
                            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                            dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)),
                            filterQuality = FilterQuality.Medium,
                        )
                    } else {
                        drawRect(Color(0xFFE2E8F0), topLeft = Offset(left, top), size = Size(w, h))
                        drawRect(Color(0xFF94A3B8), topLeft = Offset(left, top), size = Size(w, h), style = Stroke(1f))
                    }
                }
                else -> Unit
            }
        }

        // selection highlight
        val sel = objects.firstOrNull { it.id == vs.selectedId }
        if (sel != null) {
            val r = sel.rect
            if (r != null) {
                val sd = if (sel.id == vs.dragId) vs.dragDelta else Offset.Zero
                val tl = Offset(r.x * s + o.x + sd.x * s, r.y * s + o.y + sd.y * s)
                val sz = Size((r.w * s).coerceAtLeast(2f), (r.h * s).coerceAtLeast(2f))
                drawRect(
                    color = InkBlue,
                    topLeft = Offset(tl.x - 3f, tl.y - 3f),
                    size = Size(sz.width + 6f, sz.height + 6f),
                    style = Stroke(width = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 5f), 0f)),
                )
            }
        }

        // live previews
        if (vs.liveStroke.isNotEmpty()) {
            val pts = vs.liveStroke.map { Offset(it.x.toFloat() * s + o.x, it.y.toFloat() * s + o.y) }
            drawStrokeScreen(pts, parseHexColor(vs.penColor), (vs.penWidth * s).toFloat().coerceAtLeast(1.2f))
        }
        vs.liveShape?.let { (a, b) ->
            val x0 = min(a.x, b.x) * s + o.x
            val y0 = min(a.y, b.y) * s + o.y
            val x1 = max(a.x, b.x) * s + o.x
            val y1 = max(a.y, b.y) * s + o.y
            val w = x1 - x0
            val h = y1 - y0
            val linear = vs.shapeKind == "line" || vs.shapeKind == "arrow"
            if ((linear && (w > 0.5f || h > 0.5f)) || (!linear && w > 0.5f && h > 0.5f)) {
                val color = parseHexColor(vs.shapeColor)
                val dx = b.x - a.x
                val dy = b.y - a.y
                val direction = if (dx * dy < 0f) "trbl" else "tlbr"
                drawShapeGeometry(
                    shape = vs.shapeKind,
                    direction = direction,
                    left = x0,
                    top = y0,
                    w = w,
                    h = h,
                    strokeColor = color,
                    fillColor = null,
                    strokeWidth = (2.5f * s).coerceAtLeast(1.2f),
                )
            }
        }
    }
}

private fun DrawScope.drawStrokeScreen(pts: List<Offset>, color: Color, widthPx: Float) {
    if (pts.isEmpty()) return
    if (pts.size == 1) {
        drawCircle(color, radius = widthPx / 2f, center = pts[0])
        return
    }
    var allSame = true
    for (i in 1 until pts.size) {
        if (abs(pts[i].x - pts[0].x) > 0.01f || abs(pts[i].y - pts[0].y) > 0.01f) {
            allSame = false
            break
        }
    }
    if (allSame) {
        drawCircle(color, radius = widthPx / 2f, center = pts[0])
        return
    }
    val path = Path()
    path.moveTo(pts[0].x, pts[0].y)
    if (pts.size == 2) {
        path.lineTo(pts[1].x, pts[1].y)
    } else {
        for (i in 1 until pts.size - 1) {
            val midX = (pts[i].x + pts[i + 1].x) / 2f
            val midY = (pts[i].y + pts[i + 1].y) / 2f
            path.quadraticTo(pts[i].x, pts[i].y, midX, midY)
        }
        path.lineTo(pts.last().x, pts.last().y)
    }
    drawPath(path, color, style = Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.drawTextObject(measurer: TextMeasurer, r: RectI, payloadJson: String, s: Float, o: Offset) {
    val payload = PayloadCodec.text(payloadJson)
    if (payload.text.isEmpty()) return
    val left = r.x * s + o.x
    val top = r.y * s + o.y
    val w = r.w * s
    val h = r.h * s
    if (left > size.width || top > size.height || left + w < 0f || top + h < 0f) return
    if (w < 2f || h < 2f) return
    val fontPx = (payload.fontSize * s).toFloat().coerceAtLeast(1f)
    val sp = (fontPx / (density * fontScale)).coerceAtLeast(0.5f).sp
    val style = TextStyle(
        color = parseHexColor(payload.color),
        fontSize = sp,
        fontWeight = if (payload.bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (payload.italic) FontStyle.Italic else FontStyle.Normal,
        textDecoration = if (payload.underline) TextDecoration.Underline else TextDecoration.None,
    )
    clipRect(left, top, left + w, top + h) {
        if (payload.highlight.isNotBlank()) {
            val highlightColor = parseHexColor(payload.highlight, Color.Transparent)
            if (highlightColor.alpha > 0f) {
                val layout = measurer.measure(
                    text = payload.text,
                    style = style,
                    overflow = TextOverflow.Clip,
                    softWrap = true,
                    maxLines = 200,
                    constraints = Constraints(maxWidth = w.roundToInt().coerceAtLeast(1)),
                )
                for (line in 0 until layout.lineCount) {
                    val lineLeft = layout.getLineLeft(line)
                    val lineRight = layout.getLineRight(line)
                    val lineTop = layout.getLineTop(line)
                    val lineBottom = layout.getLineBottom(line)
                    if (lineRight > lineLeft && lineBottom > lineTop) {
                        drawRect(
                            color = highlightColor,
                            topLeft = Offset(left + lineLeft, top + lineTop),
                            size = Size(lineRight - lineLeft, lineBottom - lineTop),
                        )
                    }
                }
            }
        }
        drawText(
            textMeasurer = measurer,
            text = payload.text,
            topLeft = Offset(left, top),
            style = style,
            overflow = TextOverflow.Clip,
            softWrap = true,
            maxLines = 200,
            size = Size(w, h),
        )
    }
}

private fun DrawScope.drawStickyObject(measurer: TextMeasurer, r: RectI, payloadJson: String, s: Float, o: Offset) {
    val payload = PayloadCodec.sticky(payloadJson)
    val left = r.x * s + o.x
    val top = r.y * s + o.y
    val w = r.w * s
    val h = r.h * s
    if (left > size.width || top > size.height || left + w < 0f || top + h < 0f) return
    if (w < 2f || h < 2f) return
    val radius = CornerRadius((8f * s).coerceIn(2f, 24f), (8f * s).coerceIn(2f, 24f))
    drawRoundRect(Color(0x22000000), topLeft = Offset(left + 2f, top + 3f), size = Size(w, h), cornerRadius = radius)
    drawRoundRect(parseHexColor(payload.color, Color(0xFFFFF3A8)), topLeft = Offset(left, top), size = Size(w, h), cornerRadius = radius)
    if (payload.text.isNotEmpty() && w > 8f && h > 8f) {
        val pad = (10f * s).coerceIn(2f, 40f)
        val innerW = (w - 2 * pad).coerceAtLeast(1f)
        val innerH = (h - 2 * pad).coerceAtLeast(1f)
        val fontPx = (15f * s).coerceAtLeast(1f)
        val sp = (fontPx / (density * fontScale)).coerceAtLeast(0.5f).sp
        val style = TextStyle(color = parseHexColor(payload.textColor, Color(0xFF111827)), fontSize = sp)
        clipRect(left + pad, top + pad, left + w - pad, top + h - pad) {
            drawText(
                textMeasurer = measurer,
                text = payload.text,
                topLeft = Offset(left + pad, top + pad),
                style = style,
                overflow = TextOverflow.Clip,
                softWrap = true,
                maxLines = 100,
                size = Size(innerW, innerH),
            )
        }
    }
}

private fun DrawScope.drawShapeObject(r: RectI, payloadJson: String, s: Float, o: Offset) {
    val p = PayloadCodec.shape(payloadJson)
    drawShapeGeometry(
        shape = p.shape,
        direction = p.direction,
        left = r.x * s + o.x,
        top = r.y * s + o.y,
        w = (r.w * s).coerceAtLeast(1f),
        h = (r.h * s).coerceAtLeast(1f),
        strokeColor = parseHexColor(p.stroke),
        fillColor = p.fill?.let { parseHexColor(it) },
        strokeWidth = (p.strokeWidth * s).toFloat().coerceAtLeast(1f),
    )
}

private fun DrawScope.drawShapeGeometry(
    shape: String,
    direction: String,
    left: Float,
    top: Float,
    w: Float,
    h: Float,
    strokeColor: Color,
    fillColor: Color?,
    strokeWidth: Float,
) {
    val topLeft = Offset(left, top)
    val sz = Size(w.coerceAtLeast(1f), h.coerceAtLeast(1f))
    val stroke = Stroke(strokeWidth)

    fun closedPath(build: Path.() -> Unit): Path = Path().apply(build)

    when (shape) {
        "ellipse" -> {
            if (fillColor != null) drawOval(fillColor, topLeft, sz)
            drawOval(strokeColor, topLeft, sz, style = stroke)
        }
        "line", "arrow" -> {
            val trbl = direction == "trbl"
            val start = if (trbl) Offset(left + w, top) else Offset(left, top)
            val end = if (trbl) Offset(left, top + h) else Offset(left + w, top + h)
            drawLine(strokeColor, start, end, strokeWidth = strokeWidth, cap = StrokeCap.Round)
            if (shape == "arrow") {
                val dx = end.x - start.x
                val dy = end.y - start.y
                val len = hypot(dx, dy)
                if (len > 0.001f) {
                    val ux = dx / len
                    val uy = dy / len
                    val headLen = min(12f * (strokeWidth / 2.5f).coerceAtLeast(0.6f), len * 0.55f)
                    val headHalf = headLen * 0.5f
                    val baseX = end.x - ux * headLen
                    val baseY = end.y - uy * headLen
                    val px = -uy
                    val py = ux
                    val head = closedPath {
                        moveTo(end.x, end.y)
                        lineTo(baseX + px * headHalf, baseY + py * headHalf)
                        lineTo(baseX - px * headHalf, baseY - py * headHalf)
                        close()
                    }
                    drawPath(head, strokeColor)
                }
            }
        }
        "triangle" -> {
            val path = closedPath {
                moveTo(left + w / 2f, top)
                lineTo(left + w, top + h)
                lineTo(left, top + h)
                close()
            }
            if (fillColor != null) drawPath(path, fillColor)
            drawPath(path, strokeColor, style = stroke)
        }
        "diamond" -> {
            val path = closedPath {
                moveTo(left + w / 2f, top)
                lineTo(left + w, top + h / 2f)
                lineTo(left + w / 2f, top + h)
                lineTo(left, top + h / 2f)
                close()
            }
            if (fillColor != null) drawPath(path, fillColor)
            drawPath(path, strokeColor, style = stroke)
        }
        "star" -> {
            val cx = left + w / 2f
            val cy = top + h / 2f
            val rx = w / 2f
            val ry = h / 2f
            val path = Path()
            for (i in 0 until 10) {
                val angle = -Math.PI / 2.0 + i * Math.PI / 5.0
                val radius = if (i % 2 == 0) 1.0 else 0.382
                val px = cx + (cos(angle) * radius * rx).toFloat()
                val py = cy + (sin(angle) * radius * ry).toFloat()
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            if (fillColor != null) drawPath(path, fillColor)
            drawPath(path, strokeColor, style = stroke)
        }
        else -> {
            if (fillColor != null) drawRect(fillColor, topLeft, sz)
            drawRect(strokeColor, topLeft, sz, style = stroke)
        }
    }
}

private fun DrawScope.drawTableObject(measurer: TextMeasurer, r: RectI, payloadJson: String, s: Float, o: Offset) {
    val p = (PayloadCodec.table(payloadJson) ?: defaultTablePayload()).normalized()
    val left = r.x * s + o.x
    val top = r.y * s + o.y
    val colEdges = FloatArray(p.cols + 1)
    for (i in 0 until p.cols) colEdges[i + 1] = colEdges[i] + (p.columns[i].width * s).toFloat()
    val rowEdges = FloatArray(p.rows + 1)
    for (i in 0 until p.rows) rowEdges[i + 1] = rowEdges[i] + (p.rowHeights[i] * s).toFloat()
    val totalW = colEdges[p.cols]
    val totalH = rowEdges[p.rows]
    if (totalW < 1f || totalH < 1f) return
    if (left > size.width || top > size.height || left + totalW < 0f || top + totalH < 0f) return
    val cellMap = p.cells.associateBy { it.r to it.c }
    val fontPx = (p.fontSize * s).toFloat().coerceAtLeast(1f)
    val sp = (fontPx / (density * fontScale)).coerceAtLeast(0.5f).sp
    val baseColor = parseHexColor(p.color)
    for (rr in 0 until p.rows) {
        for (cc in 0 until p.cols) {
            val cell = cellMap[rr to cc]
            val style: CellStyle = cell?.style ?: CellStyle(color = "")
            val cellLeft = left + colEdges[cc]
            val cellTop = top + rowEdges[rr]
            val cellW = colEdges[cc + 1] - colEdges[cc]
            val cellH = rowEdges[rr + 1] - rowEdges[rr]
            val fillHex = when {
                style.fill.isNotBlank() -> style.fill
                rr == 0 -> p.fills.header
                else -> p.fills.body
            }
            if (fillHex.isNotBlank()) {
                drawRect(
                    color = parseHexColor(fillHex, Color.Transparent),
                    topLeft = Offset(cellLeft, cellTop),
                    size = Size(cellW, cellH),
                )
            }
            val text = cell?.text ?: ""
            if (text.isNotEmpty()) {
                val pad = 6f * s
                val innerW = cellW - 2f * pad
                val innerH = cellH - 2f * pad
                if (innerW > 2f && innerH > 2f) {
                    val textColor = if (style.color.isNotBlank()) parseHexColor(style.color, baseColor) else baseColor
                    val bold = rr == 0 || style.bold
                    val textStyle = TextStyle(
                        color = textColor,
                        fontSize = sp,
                        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                        fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
                    )
                    val tx = cellLeft + pad
                    val ty = cellTop + pad
                    if (p.clip) {
                        clipRect(tx, ty, tx + innerW, ty + innerH) {
                            drawText(
                                textMeasurer = measurer,
                                text = text,
                                topLeft = Offset(tx, ty),
                                style = textStyle,
                                overflow = TextOverflow.Clip,
                                softWrap = true,
                                maxLines = 20,
                                size = Size(innerW, innerH),
                            )
                        }
                    } else {
                        drawText(
                            textMeasurer = measurer,
                            text = text,
                            topLeft = Offset(tx, ty),
                            style = textStyle,
                            overflow = TextOverflow.Clip,
                            softWrap = true,
                            maxLines = 20,
                            size = Size(innerW, innerH),
                        )
                    }
                }
            }
        }
    }
    val borderColor = parseHexColor(p.borders.color, Color(0xFF9CA3AF))
    val bw = (p.borders.width * s).toFloat().coerceAtLeast(0.5f)
    val dash = if (p.borders.style == "dashed") PathEffect.dashPathEffect(floatArrayOf(6f * s, 4f * s), 0f) else null
    for (cc in 0..p.cols) {
        val x = left + colEdges[cc]
        drawLine(borderColor, Offset(x, top), Offset(x, top + totalH), strokeWidth = bw, pathEffect = dash)
    }
    for (rr in 0..p.rows) {
        val y = top + rowEdges[rr]
        drawLine(borderColor, Offset(left, y), Offset(left + totalW, y), strokeWidth = bw, pathEffect = dash)
    }
}

private fun DrawScope.drawListObject(measurer: TextMeasurer, r: RectI, payload: ListPayload, s: Float, o: Offset) {
    val left = r.x * s + o.x
    val top = r.y * s + o.y
    val w = r.w * s
    val h = r.h * s
    if (left > size.width || top > size.height || left + w < 0f || top + h < 0f) return
    if (w < 2f || h < 2f) return
    val fontPx = (payload.fontSize * s).toFloat().coerceAtLeast(1f)
    val sp = (fontPx / (density * fontScale)).coerceAtLeast(0.5f).sp
    val lineHeightSp = (fontPx * 1.35f / (density * fontScale)).coerceAtLeast(0.5f).sp
    val color = parseHexColor(payload.color)
    val markerW = 26f * s
    val textW = (w - markerW).coerceAtLeast(1f)
    val spacing = (payload.itemSpacing * s).toFloat()
    val style = TextStyle(color = color, fontSize = sp, lineHeight = lineHeightSp)
    val isChecklist = payload.listStyle == "checklist"
    val checkboxSize = (16f * s).coerceAtLeast(6f)
    val checkboxStroke = (1.8f * s).coerceAtLeast(1f)
    val checkStroke = (2.2f * s).coerceAtLeast(1.2f)
    clipRect(left, top, left + w, top + h) {
        var y = top
        for ((idx, item) in payload.items.withIndex()) {
            if (y >= top + h - 0.5f) break
            if (isChecklist) {
                val bx = left + (markerW - checkboxSize) / 2f
                val by = y + ((fontPx * 1.35f - checkboxSize) / 2f).coerceAtLeast(0f)
                val radius = CornerRadius((3f * s).coerceAtLeast(1f), (3f * s).coerceAtLeast(1f))
                drawRoundRect(
                    color = color,
                    topLeft = Offset(bx, by),
                    size = Size(checkboxSize, checkboxSize),
                    cornerRadius = radius,
                    style = Stroke(checkboxStroke),
                )
                if (payload.checked.getOrNull(idx) == true) {
                    val check = Path().apply {
                        moveTo(bx + checkboxSize * 0.22f, by + checkboxSize * 0.52f)
                        lineTo(bx + checkboxSize * 0.43f, by + checkboxSize * 0.74f)
                        lineTo(bx + checkboxSize * 0.80f, by + checkboxSize * 0.28f)
                    }
                    drawPath(
                        path = check,
                        color = color,
                        style = Stroke(width = checkStroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            } else {
                val marker = if (payload.listStyle == "numbered") "${idx + 1}." else "•"
                drawText(
                    textMeasurer = measurer,
                    text = marker,
                    topLeft = Offset(left, y),
                    style = style,
                    maxLines = 1,
                )
            }
            val layout = measurer.measure(
                text = item,
                style = style,
                constraints = Constraints(maxWidth = textW.roundToInt().coerceAtLeast(1)),
            )
            if (item.isNotEmpty()) {
                drawText(textLayoutResult = layout, topLeft = Offset(left + markerW, y))
            }
            val itemH = layout.size.height.toFloat().coerceAtLeast(fontPx * 1.35f)
            y += itemH + spacing
        }
    }
}

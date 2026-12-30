package com.opennote.canvas.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.CanvasPage
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.RectI
import com.opennote.canvas.data.AssetStore
import com.opennote.canvas.data.InkCodec
import com.opennote.canvas.data.InkPoint
import com.opennote.canvas.data.ListPayload
import com.opennote.canvas.data.ShapePayload
import com.opennote.canvas.data.StickyPayload
import com.opennote.canvas.data.StrokePayload
import com.opennote.canvas.data.TablePayload
import com.opennote.canvas.data.TextPayload
import com.opennote.canvas.data.configureTextPaint
import com.opennote.canvas.data.drawList
import com.opennote.canvas.data.drawShape
import com.opennote.canvas.data.drawTable
import com.opennote.canvas.data.drawWrappedText
import com.opennote.canvas.data.highlightColorOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

const val PAGE_WORLD_W = 1190f
const val PAGE_WORLD_H = 1684f

enum class Tool(val label: String) {
    PEN("Pen"),
    TEXT("Text"),
    STICKY("Sticky"),
    TABLE("Table"),
    LIST("List"),
    TODO("Todo"),
    RECT("Rect"),
    OVAL("Ellipse"),
    LINE("Line"),
    ARROW("Arrow"),
    TRIANGLE("Triangle"),
    DIAMOND("Diamond"),
    STAR("Star"),
    ERASER("Eraser"),
    SELECT("Select"),
    PAN("Pan"),
}

private fun shapeNameFor(tool: Tool): String? = when (tool) {
    Tool.RECT -> "rect"
    Tool.OVAL -> "ellipse"
    Tool.LINE -> "line"
    Tool.ARROW -> "arrow"
    Tool.TRIANGLE -> "triangle"
    Tool.DIAMOND -> "diamond"
    Tool.STAR -> "star"
    else -> null
}

object InkPalette {
    val colors: List<Pair<String, Long>> = listOf(
        "Ink" to 0xFF111827L,
        "Red" to 0xFFDC2626L,
        "Blue" to 0xFF2563EBL,
        "Green" to 0xFF16A34AL,
        "Orange" to 0xFFEA580CL,
        "Purple" to 0xFF9333EAL,
    )

    val widths: List<Float> = listOf(2f, 4f, 8f, 14f)
}

/** Pan/zoom transform between world coordinates and screen pixels. */
@Stable
class CanvasTransform {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)
    var viewportCenter: Offset = Offset(640f, 360f)
    private var viewportWidth: Float = 0f
    private var viewportHeight: Float = 0f
    private var fitPaddingPx: Float = 0f
    private var hasViewport: Boolean = false
    private var initialFitDone: Boolean = false

    fun screenToWorld(p: Offset): Offset = Offset((p.x - offset.x) / scale, (p.y - offset.y) / scale)

    fun attachViewport(width: Float, height: Float, fitPaddingPx: Float = 0f) {
        if (width <= 0f || height <= 0f) return
        viewportWidth = width
        viewportHeight = height
        this.fitPaddingPx = fitPaddingPx.coerceAtLeast(0f)
        viewportCenter = Offset(width / 2f, height / 2f)
        hasViewport = true
        if (!initialFitDone) {
            initialFitDone = true
            fitToViewport()
        }
    }

    fun syncViewportSize(width: Float, height: Float) {
        if (width <= 0f || height <= 0f) return
        viewportWidth = width
        viewportHeight = height
        viewportCenter = Offset(width / 2f, height / 2f)
        hasViewport = true
    }

    fun fitToViewport() {
        if (!hasViewport) return
        val w = viewportWidth
        val h = viewportHeight
        if (w <= 0f || h <= 0f) return
        val p = fitPaddingPx
        val next = minOf((w - 2f * p) / PAGE_WORLD_W, (h - 2f * p) / PAGE_WORLD_H)
            .coerceIn(0.2f, 4f)
        scale = next
        offset = Offset(
            (w - PAGE_WORLD_W * next) / 2f,
            (h - PAGE_WORLD_H * next) / 2f,
        )
    }

    fun applyZoom(factor: Float, pivot: Offset) {
        val old = scale
        val next = (old * factor).coerceIn(0.25f, 8f)
        if (next == old) return
        offset = pivot - (pivot - offset) * (next / old)
        scale = next
    }

    fun zoomBy(factor: Float) = applyZoom(factor, viewportCenter)

    fun reset() {
        if (hasViewport) {
            fitToViewport()
        } else {
            scale = 1f
            offset = Offset.Zero
        }
    }
}

private data class LiveShape(val start: Offset, val end: Offset, val shape: String)

private data class DragPreview(val objId: String, val dx: Float, val dy: Float)

private sealed interface CachedDraw {
    data class Stroke(val payload: StrokePayload) : CachedDraw
    data class Shape(val payload: ShapePayload) : CachedDraw
    data class Sticky(val payload: StickyPayload) : CachedDraw
    data class Text(val payload: TextPayload?, val list: ListPayload?) : CachedDraw
    data class Table(val payload: TablePayload) : CachedDraw
}

/**
 * Decodes each object's payload JSON once per payload revision instead of on every pan/zoom/
 * live-stroke frame. A large free canvas otherwise re-parsed thousands of stroke point arrays
 * on each redraw and burned CPU/GC continuously.
 */
private class CanvasDrawCache {
    private val entries = HashMap<String, Pair<String, CachedDraw?>>()

    val size: Int get() = entries.size

    fun get(obj: CanvasObject): CachedDraw? {
        val hit = entries[obj.id]
        if (hit != null && hit.first == obj.payloadJson) return hit.second
        val decoded = when (obj.kind) {
            ObjectKind.STROKE -> InkCodec.strokeOf(obj.payloadJson)?.let { CachedDraw.Stroke(it) }
            ObjectKind.SHAPE -> CachedDraw.Shape(InkCodec.shapeOf(obj.payloadJson) ?: ShapePayload())
            ObjectKind.STICKY -> CachedDraw.Sticky(InkCodec.stickyOf(obj.payloadJson) ?: StickyPayload())
            ObjectKind.TEXT -> {
                val list = InkCodec.listOf(obj.payloadJson)
                if (list != null) CachedDraw.Text(null, list)
                else CachedDraw.Text(InkCodec.textOf(obj.payloadJson) ?: TextPayload(), null)
            }
            ObjectKind.TABLE -> CachedDraw.Table(InkCodec.tableOf(obj.payloadJson) ?: TablePayload())
            else -> null
        }
        entries[obj.id] = obj.payloadJson to decoded
        return decoded
    }

    fun trim(activeIds: Set<String>) {
        if (entries.size <= activeIds.size + 32) return
        entries.keys.retainAll(activeIds)
    }
}

/** Identity-compared snapshot input so snapshotFlow never runs deep equals over all objects. */
private class CanvasRenderInput(
    val viewport: IntSize,
    val scale: Float,
    val offset: Offset,
    val objects: List<CanvasObject>,
    val assetsVersion: Int,
) {
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}

private fun pendingSuffix(objects: List<CanvasObject>, rendered: List<CanvasObject>): List<CanvasObject>? {
    if (objects.size <= rendered.size) return emptyList()
    for (i in rendered.indices) {
        if (objects[i] !== rendered[i]) return null
    }
    return objects.subList(rendered.size, objects.size)
}

private fun DrawScope.drawScreenObject(
    obj: CanvasObject,
    ddx: Float,
    ddy: Float,
    sc: Float,
    off: Offset,
    drawCache: CanvasDrawCache,
    assets: AssetStore,
    stickyPaint: android.graphics.Paint,
    bodyPaint: android.graphics.Paint,
) {
    fun sx(wx: Float): Float = wx * sc + off.x
    fun sy(wy: Float): Float = wy * sc + off.y
    when (obj.kind) {
        ObjectKind.STROKE -> {
            val sp = (drawCache.get(obj) as? CachedDraw.Stroke)?.payload ?: return
            if (sp.points.isEmpty()) return
            val col = Color(sp.color.toInt())
            val sw = (sp.width * sc).coerceAtLeast(1f)
            if (sp.points.size == 1) {
                val p = sp.points[0]
                drawCircle(col, radius = sw / 2f, center = Offset(sx(p.x + ddx), sy(p.y + ddy)))
            } else {
                val path = Path()
                val p0 = sp.points[0]
                path.moveTo(sx(p0.x + ddx), sy(p0.y + ddy))
                for (i in 1 until sp.points.size) {
                    val p = sp.points[i]
                    path.lineTo(sx(p.x + ddx), sy(p.y + ddy))
                }
                drawPath(path, col, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        ObjectKind.SHAPE -> {
            val sp = (drawCache.get(obj) as? CachedDraw.Shape)?.payload ?: ShapePayload()
            val r = obj.rect ?: RectI()
            drawShape(
                canvas = drawContext.canvas.nativeCanvas,
                sp = sp,
                left = sx(r.x + ddx),
                top = sy(r.y + ddy),
                w = r.w * sc,
                h = r.h * sc,
                scale = sc,
            )
        }
        ObjectKind.STICKY -> {
            val sp = (drawCache.get(obj) as? CachedDraw.Sticky)?.payload ?: StickyPayload()
            val r = obj.rect ?: RectI(0, 0, 320, 200)
            val tl = Offset(sx(r.x + ddx), sy(r.y + ddy))
            val sz = Size(r.w * sc, r.h * sc)
            val corner = CornerRadius(10f * sc, 10f * sc)
            drawRoundRect(Color(sp.color.toInt()), topLeft = tl, size = sz, cornerRadius = corner)
            drawRoundRect(Color(0x33000000), topLeft = tl, size = sz, cornerRadius = corner, style = Stroke(1.5f))
            val paint = stickyPaint
            paint.color = sp.textColor.toInt()
            paint.textSize = 24f * sc
            paint.isUnderlineText = false
            paint.typeface = android.graphics.Typeface.DEFAULT
            drawWrappedText(
                canvas = drawContext.canvas.nativeCanvas,
                text = sp.text,
                x = tl.x + 16f * sc,
                y = tl.y + 16f * sc + 24f * sc,
                paint = paint,
                maxWidth = (sz.width - 32f * sc).coerceAtLeast(10f),
                lineHeight = 30f * sc,
            )
        }
        ObjectKind.TEXT -> {
            val r = obj.rect ?: RectI()
            val cached = drawCache.get(obj) as? CachedDraw.Text
            val lp = cached?.list
            if (lp != null) {
                drawList(
                    canvas = drawContext.canvas.nativeCanvas,
                    lp = lp,
                    left = sx(r.x + ddx),
                    top = sy(r.y + ddy),
                    widthUnits = r.w.toFloat(),
                    scale = sc,
                )
            } else {
                val sp = cached?.payload ?: TextPayload()
                val paint = bodyPaint
                configureTextPaint(paint, sp, sp.fontSize * sc)
                drawWrappedText(
                    canvas = drawContext.canvas.nativeCanvas,
                    text = sp.text,
                    x = sx(r.x + ddx) + 4f * sc,
                    y = sy(r.y + ddy) + sp.fontSize * sc,
                    paint = paint,
                    maxWidth = maxOf(r.w.toFloat() * sc, 300f * sc),
                    lineHeight = sp.fontSize * 1.35f * sc,
                    highlightColor = highlightColorOf(sp),
                )
            }
        }
        ObjectKind.TABLE -> {
            val r = obj.rect ?: RectI()
            val tp = (drawCache.get(obj) as? CachedDraw.Table)?.payload ?: TablePayload()
            drawTable(
                canvas = drawContext.canvas.nativeCanvas,
                raw = tp,
                left = sx(r.x + ddx),
                top = sy(r.y + ddy),
                scale = sc,
            )
        }
        ObjectKind.IMAGE -> {
            val r = obj.rect ?: RectI()
            val bmp = obj.asset?.sha256?.let { assets.peek(it) }
            val dstOffset = IntOffset(sx(r.x + ddx).roundToInt(), sy(r.y + ddy).roundToInt())
            val dstSize = IntSize((r.w * sc).roundToInt().coerceAtLeast(1), (r.h * sc).roundToInt().coerceAtLeast(1))
            if (bmp != null) {
                drawImage(image = bmp.asImageBitmap(), dstOffset = dstOffset, dstSize = dstSize)
            } else {
                drawRect(Color(0xFFD6EDE4), topLeft = Offset(dstOffset.x.toFloat(), dstOffset.y.toFloat()), size = Size(dstSize.width.toFloat(), dstSize.height.toFloat()))
                drawRect(Color(0xFF1F6A58), topLeft = Offset(dstOffset.x.toFloat(), dstOffset.y.toFloat()), size = Size(dstSize.width.toFloat(), dstSize.height.toFloat()), style = Stroke(2f))
            }
        }
        else -> {
            val r = obj.rect ?: return
            drawRect(Color(0x22000000), topLeft = Offset(sx(r.x + ddx), sy(r.y + ddy)), size = Size(r.w * sc, r.h * sc), style = Stroke(2f))
        }
    }
}

private fun DrawScope.drawObjectSelection(obj: CanvasObject, ddx: Float, ddy: Float, sc: Float, off: Offset) {
    val r = obj.rect ?: return
    val left = r.x * sc + off.x + ddx * sc
    val top = r.y * sc + off.y + ddy * sc
    drawRect(
        color = Color(0xFF1F6A58),
        topLeft = Offset(left - 4f, top - 4f),
        size = Size(r.w * sc + 8f, r.h * sc + 8f),
        style = Stroke(width = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)),
    )
}

private fun centroid(points: List<Offset>): Offset {
    var x = 0f
    var y = 0f
    for (p in points) {
        x += p.x
        y += p.y
    }
    return Offset(x / points.size, y / points.size)
}

private fun pointerPressure(change: androidx.compose.ui.input.pointer.PointerInputChange): Float {
    val p = change.pressure
    return if (p.isFinite() && p > 0f) p else 1f
}

private fun hitTest(objects: List<CanvasObject>, world: Offset, margin: Float): List<CanvasObject> =
    objects.filter { !it.deleted }.filter { o ->
        val r = o.rect ?: return@filter false
        val left = r.x - margin
        val top = r.y - margin
        val right = r.x + r.w + margin
        val bottom = r.y + r.h + margin
        world.x >= left && world.x <= right && world.y >= top && world.y <= bottom
    }.sortedBy { it.z.toDoubleOrNull() ?: 0.0 }

@Composable
fun CanvasView(
    page: CanvasPage,
    assets: AssetStore,
    tool: Tool,
    color: Long,
    strokeWidth: Float,
    selectedObjectId: String?,
    transform: CanvasTransform,
    onStroke: (List<InkPoint>, Long, Float) -> Unit,
    onShape: (Float, Float, Float, Float, String, Long, Float) -> Unit,
    onTapText: (Float, Float) -> Unit,
    onAddTable: (Float, Float) -> Unit,
    onAddList: (Float, Float) -> Unit,
    onAddChecklist: (Float, Float) -> Unit,
    onMoveObject: (CanvasObject, Float, Float) -> Unit,
    onSelect: (CanvasObject?) -> Unit,
    onErase: (CanvasObject) -> Unit,
    modifier: Modifier = Modifier,
) {
    val objectsState = rememberUpdatedState(page.objects)
    val toolState = rememberUpdatedState(tool)
    val colorState = rememberUpdatedState(color)
    val widthState = rememberUpdatedState(strokeWidth)
    val onAddTableState = rememberUpdatedState(onAddTable)
    val onAddListState = rememberUpdatedState(onAddList)
    val onAddChecklistState = rememberUpdatedState(onAddChecklist)
    val onMoveObjectState = rememberUpdatedState(onMoveObject)
    val onSelectState = rememberUpdatedState(onSelect)
    val livePoints = remember { mutableStateListOf<InkPoint>() }
    val drawCache = remember(page.id) { CanvasDrawCache() }
    val stickyPaint = remember { android.graphics.Paint().apply { isAntiAlias = true } }
    val bodyPaint = remember { android.graphics.Paint().apply { isAntiAlias = true } }
    val hintPaint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }
    var liveShape by remember { mutableStateOf<LiveShape?>(null) }
    var dragPreview by remember { mutableStateOf<DragPreview?>(null) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val bitmapLayer = remember(page.id) { CanvasBitmapLayer(assets) }
    DisposableEffect(page.id) {
        onDispose { bitmapLayer.close() }
    }
    LaunchedEffect(page.id) {
        var lastViewportSpec: Triple<IntSize, Float, Offset>? = null
        snapshotFlow {
            CanvasRenderInput(
                viewport = viewportSize,
                scale = transform.scale,
                offset = transform.offset,
                objects = objectsState.value,
                assetsVersion = assets.version,
            )
        }.collectLatest { input ->
            val sz = input.viewport
            if (sz.width <= 0 || sz.height <= 0) return@collectLatest
            val (worldRect, pxPerWorld) = CanvasBitmapLayer.viewportRenderSpec(
                scale = input.scale,
                offsetX = input.offset.x,
                offsetY = input.offset.y,
                viewportWidth = sz.width.toFloat(),
                viewportHeight = sz.height.toFloat(),
            )
            if (bitmapLayer.tryAppend(input.objects, worldRect, pxPerWorld, input.assetsVersion)) {
                return@collectLatest
            }
            val viewportSpec = Triple(input.viewport, input.scale, input.offset)
            val viewportChanged = lastViewportSpec != viewportSpec
            lastViewportSpec = viewportSpec
            // Let pan/zoom gestures settle before spending CPU on a fresh high-res bitmap; edits
            // (delete/update/image load) refresh immediately so the canvas never looks stale.
            if (bitmapLayer.frame != null && viewportChanged) delay(140)
            bitmapLayer.requestFull(input.objects, worldRect, pxPerWorld, input.assetsVersion, this)
        }
    }
    val density = LocalDensity.current
    val fitPaddingPx = remember(density) { with(density) { 12.dp.toPx() } }

    val assetShas = remember(page.id, page.backgroundAssetId, page.objects) {
        buildList {
            page.backgroundAssetId?.let { add(it) }
            page.objects.forEach { o -> o.asset?.sha256?.let { add(it) } }
        }.distinct()
    }
    LaunchedEffect(page.id, assetShas) {
        for (sha in assetShas) assets.ensureLoaded(sha)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(Color(0xFFEFE8D4))
            .onSizeChanged { size ->
                viewportSize = size
                transform.attachViewport(size.width.toFloat(), size.height.toFloat(), fitPaddingPx)
            }
            .pointerInput(page.id, tool) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val activeTool = toolState.value
                    val startPos = down.position
                    val startWorld = transform.screenToWorld(startPos)
                    var multi = false
                    var lastCentroid = startPos
                    var lastDistance = 0f
                    val pts = mutableListOf<InkPoint>()
                    val erased = HashSet<String>()
                    var moved = false
                    var dragObj: CanvasObject? = null
                    var dragMoved = false
                    val strokeColor = colorState.value
                    val strokeWidthNow = widthState.value

                    if (activeTool == Tool.SELECT) {
                        val hit = hitTest(objectsState.value, startWorld, 10f / transform.scale).lastOrNull()
                        if (hit != null) {
                            onSelectState.value(hit)
                            dragObj = hit
                        }
                    }

                    if (activeTool == Tool.PEN) {
                        val p = transform.screenToWorld(down.position)
                        val sample = InkPoint(p.x, p.y, pointerPressure(down), down.uptimeMillis, 0f)
                        pts.add(sample)
                        livePoints.clear()
                        livePoints.add(sample)
                    }

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        val now = pressed.first().uptimeMillis

                        if (pressed.size >= 2) {
                            val c = centroid(pressed.map { it.position })
                            val d = hypot(
                                (pressed[0].position.x - pressed[1].position.x).toDouble(),
                                (pressed[0].position.y - pressed[1].position.y).toDouble(),
                            ).toFloat()
                            if (!multi) {
                                multi = true
                                pts.clear()
                                livePoints.clear()
                                liveShape = null
                                dragObj = null
                                dragMoved = false
                                dragPreview = null
                                lastCentroid = c
                                lastDistance = d
                            } else {
                                if (lastDistance > 1f && d > 1f) {
                                    transform.applyZoom(d / lastDistance, c)
                                }
                                transform.offset += c - lastCentroid
                                lastCentroid = c
                                lastDistance = d
                            }
                            pressed.forEach { it.consume() }
                            continue
                        }

                        val ch = pressed.first()
                        if (multi) {
                            ch.consume()
                            continue
                        }
                        when (activeTool) {
                            Tool.PEN -> {
                                val w = transform.screenToWorld(ch.position)
                                val sample = InkPoint(w.x, w.y, pointerPressure(ch), now, 0f)
                                pts.add(sample)
                                livePoints.add(sample)
                                if ((ch.position - startPos).getDistance() > 2f) moved = true
                            }
                            Tool.RECT, Tool.OVAL, Tool.LINE, Tool.ARROW, Tool.TRIANGLE, Tool.DIAMOND, Tool.STAR -> {
                                val w = transform.screenToWorld(ch.position)
                                val shapeName = shapeNameFor(activeTool) ?: "rect"
                                liveShape = LiveShape(startWorld, w, shapeName)
                            }
                            Tool.PAN -> {
                                transform.offset += ch.position - ch.previousPosition
                                if ((ch.position - startPos).getDistance() > 2f) moved = true
                            }
                            Tool.ERASER -> {
                                val w = transform.screenToWorld(ch.position)
                                for (o in hitTest(objectsState.value, w, 18f / transform.scale)) {
                                    if (erased.add(o.id)) onErase(o)
                                }
                            }
                            Tool.SELECT -> {
                                val dist = (ch.position - startPos).getDistance()
                                if (dist > 2f) moved = true
                                val target = dragObj
                                if (target != null && dist > 4f) {
                                    dragMoved = true
                                    val w = transform.screenToWorld(ch.position)
                                    dragPreview = DragPreview(target.id, w.x - startWorld.x, w.y - startWorld.y)
                                }
                            }
                            else -> Unit
                        }
                        ch.consume()
                    }

                    if (multi) return@awaitEachGesture
                    when (activeTool) {
                        Tool.PEN -> {
                            if (pts.isNotEmpty()) onStroke(pts.toList(), strokeColor, strokeWidthNow)
                            livePoints.clear()
                        }
                        Tool.RECT, Tool.OVAL, Tool.LINE, Tool.ARROW, Tool.TRIANGLE, Tool.DIAMOND, Tool.STAR -> {
                            val shape = liveShape
                            liveShape = null
                            if (shape != null) {
                                val a = shape.start
                                val b = shape.end
                                onShape(a.x, a.y, b.x, b.y, shape.shape, strokeColor, strokeWidthNow)
                            }
                        }
                        Tool.TEXT, Tool.STICKY -> {
                            if (!moved) onTapText(startWorld.x, startWorld.y)
                        }
                        Tool.TABLE -> {
                            if (!moved) onAddTableState.value(startWorld.x, startWorld.y)
                        }
                        Tool.LIST -> {
                            if (!moved) onAddListState.value(startWorld.x, startWorld.y)
                        }
                        Tool.TODO -> {
                            if (!moved) onAddChecklistState.value(startWorld.x, startWorld.y)
                        }
                        Tool.SELECT -> {
                            val target = dragObj
                            val preview = dragPreview
                            dragObj = null
                            dragPreview = null
                            if (target != null && dragMoved && preview != null) {
                                onMoveObjectState.value(target, preview.dx, preview.dy)
                            } else if (!moved && target == null) {
                                onSelectState.value(null)
                            }
                        }
                        else -> Unit
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val assetTick = assets.version // subscribe to bitmap cache updates
            val objects = objectsState.value
            if (drawCache.size > objects.size + 32) {
                drawCache.trim(objects.mapTo(HashSet()) { it.id })
            }
            val sc = transform.scale
            val off = transform.offset
            transform.syncViewportSize(size.width, size.height)

            fun sx(wx: Float): Float = wx * sc + off.x
            fun sy(wy: Float): Float = wy * sc + off.y

            // Page sheet (PDF background or plain light page)
            val bgSha = page.backgroundAssetId
            val bgBitmap = bgSha?.takeIf { it.isNotBlank() }?.let { assets.peek(it) }
            val pageRectScreen = if (bgBitmap != null && bgBitmap.width > 0) {
                val ph = PAGE_WORLD_W * bgBitmap.height / bgBitmap.width
                Size(PAGE_WORLD_W * sc, ph * sc)
            } else {
                Size(PAGE_WORLD_W * sc, PAGE_WORLD_H * sc)
            }
            if (bgBitmap != null) {
                drawImage(
                    image = bgBitmap.asImageBitmap(),
                    dstOffset = IntOffset(off.x.roundToInt(), off.y.roundToInt()),
                    dstSize = IntSize(pageRectScreen.width.roundToInt().coerceAtLeast(1), pageRectScreen.height.roundToInt().coerceAtLeast(1)),
                )
                drawRect(
                    color = Color(0xFFB8AD98),
                    topLeft = Offset(off.x, off.y),
                    size = pageRectScreen,
                    style = Stroke(1.5f),
                )
            } else if (!bgSha.isNullOrBlank()) {
                drawRect(
                    color = Color(0xFFE5E7EB),
                    topLeft = Offset(off.x, off.y),
                    size = pageRectScreen,
                )
                drawRect(
                    color = Color(0xFFB8AD98),
                    topLeft = Offset(off.x, off.y),
                    size = pageRectScreen,
                    style = Stroke(1.5f),
                )
            } else {
                drawRect(
                    color = Color(0xFFFFFCF3),
                    topLeft = Offset(off.x, off.y),
                    size = pageRectScreen,
                )
                drawRect(
                    color = Color(0xFFD8CFBD),
                    topLeft = Offset(off.x, off.y),
                    size = pageRectScreen,
                    style = Stroke(1.5f),
                )
            }

            val drag = dragPreview
            val frame = bitmapLayer.frame
            if (frame != null && drag == null) {
                val dstLeft = frame.worldRect.left * sc + off.x
                val dstTop = frame.worldRect.top * sc + off.y
                val dstW = frame.worldRect.width * sc
                val dstH = frame.worldRect.height * sc
                drawImage(
                    image = frame.image,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(frame.bitmap.width, frame.bitmap.height),
                    dstOffset = IntOffset(dstLeft.roundToInt(), dstTop.roundToInt()),
                    dstSize = IntSize(dstW.roundToInt().coerceAtLeast(1), dstH.roundToInt().coerceAtLeast(1)),
                )
                val pending = pendingSuffix(objects, frame.objects)
                if (pending != null) {
                    for (obj in pending) {
                        drawScreenObject(obj, 0f, 0f, sc, off, drawCache, assets, stickyPaint, bodyPaint)
                    }
                }
            } else {
                for (obj in objects) {
                    val dragging = drag != null && drag.objId == obj.id
                    val ddx = if (dragging) drag!!.dx else 0f
                    val ddy = if (dragging) drag!!.dy else 0f
                    drawScreenObject(obj, ddx, ddy, sc, off, drawCache, assets, stickyPaint, bodyPaint)
                }
            }

            val selected = selectedObjectId?.let { id -> objects.firstOrNull { it.id == id } }
            if (selected != null) {
                val dragging = drag != null && drag.objId == selected.id
                val ddx = if (dragging) drag!!.dx else 0f
                val ddy = if (dragging) drag!!.dy else 0f
                drawObjectSelection(selected, ddx, ddy, sc, off)
            }

            // Live stroke preview
            if (livePoints.isNotEmpty()) {
                val col = Color(colorState.value.toInt())
                val sw = (widthState.value * sc).coerceAtLeast(1f)
                if (livePoints.size == 1) {
                    drawCircle(col, radius = sw / 2f, center = Offset(sx(livePoints[0].x), sy(livePoints[0].y)))
                } else {
                    val path = Path()
                    path.moveTo(sx(livePoints[0].x), sy(livePoints[0].y))
                    for (i in 1 until livePoints.size) {
                        path.lineTo(sx(livePoints[i].x), sy(livePoints[i].y))
                    }
                    drawPath(path, col, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }

            // Live shape preview
            liveShape?.let { shape ->
                val left = minOf(shape.start.x, shape.end.x)
                val top = minOf(shape.start.y, shape.end.y)
                val w = abs(shape.end.x - shape.start.x)
                val h = abs(shape.end.y - shape.start.y)
                val direction = if ((shape.end.x - shape.start.x) * (shape.end.y - shape.start.y) < 0f) "trbl" else "tlbr"
                drawShape(
                    canvas = drawContext.canvas.nativeCanvas,
                    sp = ShapePayload(
                        shape = shape.shape,
                        color = colorState.value,
                        width = widthState.value,
                        direction = direction,
                    ),
                    left = sx(left),
                    top = sy(top),
                    w = w * sc,
                    h = h * sc,
                    scale = sc,
                )
            }

            if (objects.isEmpty() && bgSha.isNullOrBlank() && livePoints.isEmpty() && liveShape == null) {
                val paint = hintPaint
                paint.color = 0xFF8A7F6F.toInt()
                paint.textSize = 30f
                drawContext.canvas.nativeCanvas.drawText(
                    "One finger draws - two fingers pan and zoom",
                    size.width / 2f,
                    size.height / 2f,
                    paint,
                )
            }
        }
    }
}

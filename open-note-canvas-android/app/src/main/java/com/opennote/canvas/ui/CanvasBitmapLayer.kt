package com.opennote.canvas.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.RectI
import com.opennote.canvas.data.AssetStore
import com.opennote.canvas.data.InkCodec
import com.opennote.canvas.data.ListPayload
import com.opennote.canvas.data.ShapePayload
import com.opennote.canvas.data.StickyPayload
import com.opennote.canvas.data.TablePayload
import com.opennote.canvas.data.TextPayload
import com.opennote.canvas.data.configureTextPaint
import com.opennote.canvas.data.drawList
import com.opennote.canvas.data.drawShape
import com.opennote.canvas.data.drawTable
import com.opennote.canvas.data.drawWrappedText
import com.opennote.canvas.data.highlightColorOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil
import kotlin.math.sqrt

/** World-space rectangle covered by one cached committed-content bitmap. */
internal data class WorldRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * 云记-style split between committed content and the live stroke:
 * committed objects are rendered once into a viewport-sized bitmap, while Compose only draws
 * that bitmap plus the active stroke/shape preview. New objects appended while the viewport is
 * unchanged are baked into the existing bitmap incrementally (only the new stroke/edit is drawn).
 * Pan/zoom scales the old bitmap immediately and triggers a coalesced background re-render after
 * the gesture settles so it stays sharp without replaying thousands of strokes every frame.
 */
internal class CanvasBitmapLayer(private val assets: AssetStore) {

    data class Frame(
        val bitmap: Bitmap,
        val image: ImageBitmap,
        val worldRect: WorldRect,
        val pxPerWorld: Float,
        val objects: List<CanvasObject>,
        val assetsVersion: Int,
    )

    var frame by mutableStateOf<Frame?>(null, referentialEqualityPolicy())
        private set

    private var job: Job? = null
    private val generation = AtomicInteger(0)
    @Volatile
    private var closed = false
    private var inFlightObjects: List<CanvasObject>? = null
    private var inFlightWorldRect: WorldRect? = null
    private var inFlightPxPerWorld = 0f
    private var inFlightAssetsVersion = -1
    private var latestObjects: List<CanvasObject>? = null
    private var latestWorldRect: WorldRect? = null
    private var latestPxPerWorld = 0f
    private var latestAssetsVersion = -1

    fun close() {
        closed = true
        generation.incrementAndGet()
        job?.cancel()
        job = null
        frame = null
        inFlightObjects = null
        latestObjects = null
    }

    /**
     * Bakes objects appended after the cached snapshot (same viewport, same assets, and the old
     * object references are an unchanged prefix). Returns true when the append was handled;
     * otherwise the caller must schedule a full async render.
     */
    fun tryAppend(
        objects: List<CanvasObject>,
        worldRect: WorldRect,
        pxPerWorld: Float,
        assetsVersion: Int,
    ): Boolean {
        val current = frame ?: return false
        if (closed || current.worldRect != worldRect || current.pxPerWorld != pxPerWorld) return false
        if (current.assetsVersion != assetsVersion) return false
        val old = current.objects
        if (objects.size <= old.size) return false
        for (i in old.indices) {
            if (objects[i] !== old[i]) return false
        }
        for (i in old.size until objects.size) {
            val obj = objects[i]
            if (obj.kind == ObjectKind.IMAGE && obj.asset?.sha256?.let { assets.peek(it) } == null) {
                return false
            }
        }
        try {
            val canvas = Canvas(current.bitmap)
            canvas.save()
            canvas.scale(pxPerWorld, pxPerWorld)
            canvas.translate(-worldRect.left, -worldRect.top)
            for (i in old.size until objects.size) {
                drawObject(canvas, objects[i], assets)
            }
            canvas.restore()
            current.bitmap.prepareToDraw()
        } catch (_: Throwable) {
            // Partial pixels may have been written; drop the frame so the fallback/next request
            // renders a clean bitmap.
            frame = null
            return false
        }
        generation.incrementAndGet()
        job?.cancel()
        job = null
        frame = current.copy(objects = objects.toList())
        return true
    }

    fun requestFull(
        objects: List<CanvasObject>,
        worldRect: WorldRect,
        pxPerWorld: Float,
        assetsVersion: Int,
        scope: CoroutineScope,
    ) {
        if (closed) return
        latestObjects = objects.toList()
        latestWorldRect = worldRect
        latestPxPerWorld = pxPerWorld
        latestAssetsVersion = assetsVersion
        val snapshot = objects.toList()
        // A full render is already running for this exact viewport. If it only lags behind by
        // appended objects, let it finish and bake the suffix on completion instead of
        // cancelling and restarting the whole render on every stroke.
        val active = job?.takeIf { it.isActive }
        val running = inFlightObjects
        if (active != null && running != null &&
            inFlightWorldRect == worldRect && inFlightPxPerWorld == pxPerWorld &&
            inFlightAssetsVersion == assetsVersion &&
            snapshot.size >= running.size && isPrefixSameRefs(running, snapshot)
        ) {
            return
        }
        val token = generation.incrementAndGet()
        job?.cancel()
        inFlightObjects = snapshot
        inFlightWorldRect = worldRect
        inFlightPxPerWorld = pxPerWorld
        inFlightAssetsVersion = assetsVersion
        job = scope.launch {
            val bitmap = withContext(Dispatchers.Default) {
                renderFull(snapshot, worldRect, pxPerWorld) { closed || generation.get() != token }
            } ?: return@launch
            if (closed || token != generation.get() || !isActive) {
                bitmap.recycle()
                return@launch
            }
            var renderedObjects = snapshot
            val latest = latestObjects
            if (latest != null && latest.size > snapshot.size &&
                latestWorldRect == worldRect && latestPxPerWorld == pxPerWorld &&
                latestAssetsVersion == assetsVersion && isPrefixSameRefs(snapshot, latest)
            ) {
                val canvas = Canvas(bitmap)
                canvas.save()
                canvas.scale(pxPerWorld, pxPerWorld)
                canvas.translate(-worldRect.left, -worldRect.top)
                for (i in snapshot.size until latest.size) {
                    drawObject(canvas, latest[i], assets)
                }
                canvas.restore()
                bitmap.prepareToDraw()
                renderedObjects = latest.toList()
            }
            frame = Frame(
                bitmap = bitmap,
                image = bitmap.asImageBitmap(),
                worldRect = worldRect,
                pxPerWorld = pxPerWorld,
                objects = renderedObjects,
                assetsVersion = assetsVersion,
            )
            inFlightObjects = null
        }
    }

    private fun isPrefixSameRefs(prefix: List<CanvasObject>, full: List<CanvasObject>): Boolean {
        for (i in prefix.indices) {
            if (full[i] !== prefix[i]) return false
        }
        return true
    }

    private fun renderFull(
        objects: List<CanvasObject>,
        worldRect: WorldRect,
        pxPerWorld: Float,
        cancelled: () -> Boolean,
    ): Bitmap? {
        val w = ceil(worldRect.width * pxPerWorld).toInt().coerceAtLeast(1)
        val h = ceil(worldRect.height * pxPerWorld).toInt().coerceAtLeast(1)
        val bitmap = try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            return null
        }
        try {
            val canvas = Canvas(bitmap)
            canvas.save()
            canvas.scale(pxPerWorld, pxPerWorld)
            canvas.translate(-worldRect.left, -worldRect.top)
            for ((index, obj) in objects.withIndex()) {
                if (index and 7 == 0 && cancelled()) {
                    bitmap.recycle()
                    return null
                }
                drawObject(canvas, obj, assets)
            }
            canvas.restore()
            bitmap.prepareToDraw()
        } catch (_: Throwable) {
            bitmap.recycle()
            return null
        }
        return bitmap
    }

    private fun drawObject(canvas: Canvas, obj: CanvasObject, assets: AssetStore) {
        if (obj.deleted) return
        when (obj.kind) {
            ObjectKind.STROKE -> {
                val sp = InkCodec.strokeOf(obj.payloadJson) ?: return
                if (sp.points.isEmpty()) return
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = sp.color.toInt()
                    style = Paint.Style.STROKE
                    strokeWidth = sp.width.coerceAtLeast(0.5f)
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                if (sp.points.size == 1) {
                    val p = sp.points[0]
                    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = sp.color.toInt()
                        style = Paint.Style.FILL
                    }
                    canvas.drawCircle(p.x, p.y, paint.strokeWidth / 2f, fill)
                } else {
                    val path = Path()
                    val p0 = sp.points[0]
                    path.moveTo(p0.x, p0.y)
                    for (i in 1 until sp.points.size) {
                        val p = sp.points[i]
                        path.lineTo(p.x, p.y)
                    }
                    canvas.drawPath(path, paint)
                }
            }
            ObjectKind.SHAPE -> {
                val sp = InkCodec.shapeOf(obj.payloadJson) ?: ShapePayload()
                val r = obj.rect ?: RectI()
                drawShape(canvas, sp, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 1f)
            }
            ObjectKind.STICKY -> {
                val sp = InkCodec.stickyOf(obj.payloadJson) ?: StickyPayload()
                val r = obj.rect ?: RectI(0, 0, 320, 200)
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = sp.color.toInt()
                    style = Paint.Style.FILL
                }
                val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0x33000000
                    style = Paint.Style.STROKE
                    strokeWidth = 1.5f
                }
                val radius = 10f
                canvas.drawRoundRect(RectF(r.x.toFloat(), r.y.toFloat(), (r.x + r.w).toFloat(), (r.y + r.h).toFloat()), radius, radius, fill)
                canvas.drawRoundRect(RectF(r.x.toFloat(), r.y.toFloat(), (r.x + r.w).toFloat(), (r.y + r.h).toFloat()), radius, radius, border)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = sp.textColor.toInt()
                    textSize = 24f
                    typeface = Typeface.DEFAULT
                }
                drawWrappedText(
                    canvas = canvas,
                    text = sp.text,
                    x = r.x + 16f,
                    y = r.y + 16f + 24f,
                    paint = paint,
                    maxWidth = (r.w - 32f).coerceAtLeast(10f),
                    lineHeight = 30f,
                )
            }
            ObjectKind.TEXT -> {
                val r = obj.rect ?: RectI()
                val list: ListPayload? = InkCodec.listOf(obj.payloadJson)
                if (list != null) {
                    drawList(canvas, list, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), 1f)
                } else {
                    val sp = InkCodec.textOf(obj.payloadJson) ?: TextPayload()
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                    configureTextPaint(paint, sp, sp.fontSize)
                    drawWrappedText(
                        canvas = canvas,
                        text = sp.text,
                        x = r.x + 4f,
                        y = r.y + sp.fontSize,
                        paint = paint,
                        maxWidth = maxOf(r.w.toFloat(), 300f),
                        lineHeight = sp.fontSize * 1.35f,
                        highlightColor = highlightColorOf(sp),
                    )
                }
            }
            ObjectKind.TABLE -> {
                val r = obj.rect ?: RectI()
                val tp: TablePayload = InkCodec.tableOf(obj.payloadJson) ?: TablePayload()
                drawTable(canvas, tp, r.x.toFloat(), r.y.toFloat(), 1f)
            }
            ObjectKind.IMAGE -> {
                val r = obj.rect ?: RectI()
                val bmp = obj.asset?.sha256?.let { sha -> assets.peek(sha) ?: assets.loadSync(sha) }
                if (bmp != null && !bmp.isRecycled) {
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
                    canvas.drawBitmap(
                        bmp,
                        null,
                        RectF(r.x.toFloat(), r.y.toFloat(), (r.x + r.w).toFloat(), (r.y + r.h).toFloat()),
                        paint,
                    )
                } else {
                    val fill = Paint().apply { color = 0xFFD6EDE4.toInt(); style = Paint.Style.FILL }
                    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = 0xFF1F6A58.toInt()
                        style = Paint.Style.STROKE
                        strokeWidth = 2f
                    }
                    val rect = RectF(r.x.toFloat(), r.y.toFloat(), (r.x + r.w).toFloat(), (r.y + r.h).toFloat())
                    canvas.drawRect(rect, fill)
                    canvas.drawRect(rect, stroke)
                }
            }
            else -> {
                val r = obj.rect ?: return
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0x22000000
                    style = Paint.Style.STROKE
                    strokeWidth = 2f
                }
                canvas.drawRect(r.x.toFloat(), r.y.toFloat(), (r.x + r.w).toFloat(), (r.y + r.h).toFloat(), paint)
            }
        }
    }

    companion object {
        private const val MAX_BITMAP_PIXELS = 6_000_000.0
        private const val VIEWPORT_MARGIN_FRACTION = 0.04f

        /**
         * Computes the visible world rect plus a small margin and the bitmap density (screen px per
         * world unit), capped so one cache bitmap stays bounded (~16 MB max at 4M pixels).
         */
        fun viewportRenderSpec(
            scale: Float,
            offsetX: Float,
            offsetY: Float,
            viewportWidth: Float,
            viewportHeight: Float,
        ): Pair<WorldRect, Float> {
            val s = scale.coerceAtLeast(0.05f)
            val worldLeft = (0f - offsetX) / s
            val worldTop = (0f - offsetY) / s
            val worldW = viewportWidth / s
            val worldH = viewportHeight / s
            val marginX = worldW * VIEWPORT_MARGIN_FRACTION
            val marginY = worldH * VIEWPORT_MARGIN_FRACTION
            val rect = WorldRect(worldLeft - marginX, worldTop - marginY, worldLeft + worldW + marginX, worldTop + worldH + marginY)
            val desiredPxW = ceil(rect.width * s).toDouble().coerceAtLeast(1.0)
            val desiredPxH = ceil(rect.height * s).toDouble().coerceAtLeast(1.0)
            val area = desiredPxW * desiredPxH
            val pxPerWorld = if (area > MAX_BITMAP_PIXELS) {
                (s * sqrt(MAX_BITMAP_PIXELS / area)).toFloat()
            } else {
                s
            }
            return rect to pxPerWorld.coerceAtLeast(0.01f)
        }
    }
}

package com.opennote.canvas.core

import kotlin.coroutines.cancellation.CancellationException

data class SyncResult(
    val pushed: Int = 0,
    val pulled: Int = 0,
    val applied: Int = 0,
    val cursor: Long = 0L,
    val success: Boolean = true,
    val error: String? = null,
    val errorCode: Int? = null,
    val hasMore: Boolean = false,
)

/**
 * Offline-first sync engine: pushes the local outbox in batches <= [batchSize],
 * then pulls remote ops since the persisted cursor and applies them idempotently.
 * Network/API failures are reported in [SyncResult] and never drop pending outbox ops.
 */
class SyncEngine(
    val baseUrl: String,
    val token: String,
    val deviceId: String,
    val store: LocalStore,
    val client: CanvasClient = CanvasClient(baseUrl, token),
    val batchSize: Int = SyncProtocol.MAX_OPS_PER_PUSH,
    val pullLimit: Int = SyncProtocol.MAX_OPS_PER_PULL,
) {
    private val effectiveBatchSize: Int get() = batchSize.coerceIn(1, SyncProtocol.MAX_OPS_PER_PUSH)

    suspend fun syncOnce(canvasId: String): SyncResult {
        var pushed = 0
        var pulled = 0
        var applied = 0
        var hasMore = false
        try {
            // ---- push outbox in FIFO batches ----
            var pushIterations = 0
            while (pushIterations < MAX_LOOP) {
                pushIterations++
                val batch = store.pendingOps(canvasId, effectiveBatchSize)
                if (batch.isEmpty()) break
                val response = client.pushOps(deviceId, batch)
                val acceptedIds = response.accepted.map { it.clientOpId }.toSet()
                if (acceptedIds.isEmpty()) break
                val toRemove = batch.filter { it.clientOpId in acceptedIds }.map { it.clientOpId }
                if (toRemove.isEmpty()) break
                store.removeSent(toRemove)
                pushed += toRemove.size
            }

            // ---- pull since cursor ----
            var cursor = store.getCursor(canvasId)
            var pullIterations = 0
            while (pullIterations < MAX_LOOP) {
                pullIterations++
                val response = client.pullOps(canvasId, cursor, pullLimit)
                val ops = response.ops.sortedBy { it.seq }
                if (ops.isEmpty()) {
                    hasMore = false
                    break
                }
                var newCursor = cursor
                for (op in ops) {
                    if (op.seq > 0 && op.seq <= cursor) continue
                    pulled++
                    val changed = store.applyServerOp(op)
                    if (changed) applied++
                    if (op.seq > newCursor) newCursor = op.seq
                }
                if (newCursor > cursor) {
                    store.setCursor(canvasId, newCursor)
                    cursor = newCursor
                } else {
                    // Server returned no ops beyond the cursor; stop even if hasMore was set.
                    hasMore = response.hasMore
                    break
                }
                hasMore = response.hasMore
                if (!response.hasMore) break
            }
            return SyncResult(
                pushed = pushed,
                pulled = pulled,
                applied = applied,
                cursor = cursor,
                success = true,
                hasMore = hasMore,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return SyncResult(
                pushed = pushed,
                pulled = pulled,
                applied = applied,
                cursor = runCatching { store.getCursor(canvasId) }.getOrDefault(0L),
                success = false,
                error = e.message ?: e::class.simpleName,
                errorCode = (e as? ApiException)?.code,
            )
        }
    }

    suspend fun sync(canvasId: String): SyncResult = syncOnce(canvasId)

    /** Next monotonic local clock for [canvasId] (or whole library when null). */
    fun nextClock(canvasId: String? = null): Long =
        if (canvasId.isNullOrEmpty()) store.materialize(null).maxClock() + 1L
        else store.nextClock(canvasId)

    /** Applies [op] locally and enqueues it in the FIFO outbox. */
    fun enqueueLocalOp(op: CanvasOp): CanvasOp {
        store.enqueue(op)
        store.applyCanvasOp(op, deviceId)
        return op
    }

    fun enqueueLocalOp(
        canvasId: String,
        pageId: String?,
        type: String,
        payloadJson: String = "{}",
        clientOpId: String = newId(),
        clock: Long = nextClock(canvasId),
    ): CanvasOp = enqueueLocalOp(
        CanvasOp(
            clientOpId = clientOpId,
            canvasId = canvasId,
            pageId = pageId,
            type = type,
            clock = clock,
            payloadJson = payloadJson,
        )
    )

    companion object {
        private const val MAX_LOOP = 10_000
    }
}

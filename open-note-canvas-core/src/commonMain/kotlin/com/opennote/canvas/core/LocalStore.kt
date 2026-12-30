package com.opennote.canvas.core

import app.cash.sqldelight.db.SqlDriver
import com.opennote.canvas.core.db.CanvasDatabase
import kotlinx.serialization.json.JsonObject

/**
 * SQLDelight-backed local store. Tables: canvases, sections, pages, blocks, assets,
 * ops_outbox, cursors (+ applied_ops / applied_client_ops for idempotency).
 */
class LocalStore private constructor(
    val database: CanvasDatabase,
) {
    constructor(driver: SqlDriver) : this(CanvasDatabase(driver))

    private val q get() = database.canvasQueries
    private val clockLock = Any()
    private val maxClockCache = HashMap<String, Long>()

    // ---------------------------------------------------------------- outbox

    /** Enqueues [op] at the tail of the FIFO outbox; duplicate clientOpIds are ignored. */
    fun enqueue(op: CanvasOp) {
        q.insertOutbox(op.clientOpId, op.canvasId, op.pageId, op.type, op.clock, op.payloadJson)
    }

    fun enqueueLocalOp(op: CanvasOp) = enqueue(op)

    /** Pending ops in FIFO order (insertion order), optionally restricted to [canvasId]. */
    fun pendingOps(canvasId: String? = null, limit: Int = SyncProtocol.MAX_OPS_PER_PUSH): List<CanvasOp> {
        val lim = limit.toLong()
        return if (canvasId == null) {
            q.selectAllOutbox(lim) { _, clientOpId, canvasId, pageId, type, clock, payloadJson ->
                CanvasOp(clientOpId, canvasId, pageId, type, clock, payloadJson)
            }.executeAsList()
        } else {
            q.selectOutboxByCanvas(canvasId, lim) { _, clientOpId, canvasId, pageId, type, clock, payloadJson ->
                CanvasOp(clientOpId, canvasId, pageId, type, clock, payloadJson)
            }.executeAsList()
        }
    }

    fun pending(canvasId: String? = null, limit: Int = SyncProtocol.MAX_OPS_PER_PUSH): List<CanvasOp> =
        pendingOps(canvasId, limit)

    fun pendingCount(canvasId: String? = null): Long =
        if (canvasId == null) q.countOutbox().executeAsOne()
        else q.countOutboxByCanvas(canvasId).executeAsOne()

    fun outboxSize(canvasId: String? = null): Long = pendingCount(canvasId)

    fun removeOutbox(clientOpId: String) {
        q.deleteOutboxByClientOpId(clientOpId)
    }

    fun removeSent(clientOpIds: List<String>) {
        if (clientOpIds.isEmpty()) return
        database.transaction {
            for (id in clientOpIds) q.deleteOutboxByClientOpId(id)
        }
    }

    fun removeSentOps(ops: List<CanvasOp>) = removeSent(ops.map { it.clientOpId })

    fun ackOps(accepted: List<AcceptedOp>) = removeSent(accepted.map { it.clientOpId })

    // --------------------------------------------------------------- cursors

    fun getCursor(canvasId: String): Long =
        q.selectCursorByCanvas(canvasId).executeAsOneOrNull() ?: 0L

    fun cursor(canvasId: String): Long = getCursor(canvasId)

    fun setCursor(canvasId: String, seq: Long) {
        q.upsertCursor(canvasId, seq, "")
    }

    fun listCursors(): Map<String, Long> =
        q.selectAllCursors { canvasId, lastSeq, _ -> canvasId to lastSeq }.executeAsList().toMap()

    // ------------------------------------------------- applied-op bookkeeping

    fun isSeqApplied(seq: Long): Boolean =
        seq > 0 && q.selectAppliedOpBySeq(seq) { s, _ -> s }.executeAsOneOrNull() != null

    fun isClientOpApplied(clientOpId: String): Boolean {
        if (clientOpId.isEmpty()) return false
        return q.selectAppliedClientOp(clientOpId).executeAsOneOrNull() != null
    }

    fun markApplied(seq: Long?, clientOpId: String? = null) {
        database.transaction {
            if (!clientOpId.isNullOrEmpty()) {
                q.insertAppliedClientOp(clientOpId)
                if (seq != null && seq > 0) q.insertAppliedOp(seq, clientOpId)
            } else if (seq != null && seq > 0) {
                q.insertAppliedOp(seq, "")
            }
        }
    }

    // --------------------------------------------------------------- canvases

    fun upsertCanvas(notebook: CanvasNotebook) {
        q.upsertCanvas(
            notebook.id,
            notebook.title,
            notebook.orderKey,
            notebook.revision.clock,
            notebook.revision.deviceId,
            if (notebook.deleted) 1L else 0L,
            "",
        )
    }

    fun upsertNotebook(notebook: CanvasNotebook) = upsertCanvas(notebook)

    fun upsertSection(section: CanvasSection) {
        q.upsertSection(
            section.id,
            section.canvasId,
            section.title,
            section.orderKey,
            section.revision.clock,
            section.revision.deviceId,
            if (section.deleted) 1L else 0L,
            "",
        )
    }

    fun upsertPage(page: CanvasPage, saveObjects: Boolean = true) {
        q.upsertPage(
            page.id,
            page.sectionId,
            page.title,
            page.orderKey,
            page.backgroundAssetId,
            page.width,
            page.height,
            page.revision.clock,
            page.revision.deviceId,
            if (page.deleted) 1L else 0L,
            "",
        )
        if (saveObjects) {
            for (obj in page.objects) storeBlock(page.id, obj)
        }
    }

    fun setPageBackground(pageId: String, backgroundAssetId: String?) {
        q.setPageBackground(backgroundAssetId, pageId)
    }

    fun deleteCanvasById(id: String) = q.deleteCanvasById(id)
    fun deleteSectionById(id: String) = q.deleteSectionById(id)
    fun deletePageById(id: String) = q.deletePageById(id)

    fun listCanvases(includeDeleted: Boolean = false): List<CanvasNotebook> =
        q.selectAllCanvases { id, title, orderKey, revClock, revDevice, deleted ->
            CanvasNotebook(
                id = id,
                title = title,
                revision = Revision(revClock, revDevice),
                deleted = deleted != 0L,
                orderKey = orderKey,
            )
        }.executeAsList().filter { includeDeleted || !it.deleted }

    fun getCanvas(canvasId: String): CanvasNotebook? =
        materialize(canvasId).notebook(canvasId)

    /** Lightweight existence checks used by tree merge / direct block writes. */
    fun canvasExists(canvasId: String): Boolean =
        q.selectCanvasById(canvasId) { id, _, _, _, _, _ -> id }.executeAsOneOrNull() != null

    fun sectionExists(sectionId: String): Boolean =
        q.selectSectionById(sectionId) { id, _, _, _, _, _, _ -> id }.executeAsOneOrNull() != null

    fun pageExists(pageId: String): Boolean =
        q.selectPageById(pageId) { id, _, _, _, _, _, _, _, _, _ -> id }.executeAsOneOrNull() != null

    /** Non-deleted canvas ids without loading pages/objects. */
    fun listCanvasIds(): List<String> = q.selectActiveCanvasIds().executeAsList()

    /** Highest revision clock in one canvas (direct SQL, avoids materializing the canvas). */
    fun maxClock(canvasId: String): Long = q.maxClockByCanvas(canvasId).executeAsOne()

    /**
     * Monotonic next clock for [canvasId]. The high-water mark is cached in memory and advanced
     * on each allocation, so drawing a stroke does not rescan every block row in the canvas.
     */
    fun nextClock(canvasId: String): Long = synchronized(clockLock) {
        val current = maxClockCache[canvasId] ?: maxClock(canvasId).also { maxClockCache[canvasId] = it }
        val next = current + 1L
        maxClockCache[canvasId] = next
        next
    }

    fun noteClock(canvasId: String, clock: Long) {
        if (canvasId.isEmpty() || clock <= 0L) return
        synchronized(clockLock) {
            val current = maxClockCache[canvasId] ?: return
            if (clock > current) maxClockCache[canvasId] = clock
        }
    }

    fun invalidateClock() {
        synchronized(clockLock) { maxClockCache.clear() }
    }

    fun listSections(canvasId: String): List<CanvasSection> {
        val nb = getCanvas(canvasId) ?: return emptyList()
        return nb.sections.filter { !it.deleted }
    }

    fun listPages(sectionId: String): List<CanvasPage> {
        val rows = q.selectPagesBySection(sectionId) { id, sectionId, title, orderKey, bg, width, height, revClock, revDevice, deleted ->
            CanvasPage(
                id = id,
                sectionId = sectionId,
                title = title,
                orderKey = orderKey,
                backgroundAssetId = bg,
                width = width,
                height = height,
                revision = Revision(revClock, revDevice),
                deleted = deleted != 0L,
            )
        }.executeAsList()
        return rows.filter { !it.deleted }.map { it.copy(objects = listBlocks(it.id)) }
    }

    fun getPage(pageId: String): CanvasPage? {
        val page = q.selectPageById(pageId) { id, sectionId, title, orderKey, bg, width, height, revClock, revDevice, deleted ->
            CanvasPage(
                id = id,
                sectionId = sectionId,
                title = title,
                orderKey = orderKey,
                backgroundAssetId = bg,
                width = width,
                height = height,
                revision = Revision(revClock, revDevice),
                deleted = deleted != 0L,
            )
        }.executeAsOneOrNull() ?: return null
        return page.copy(objects = listBlocks(pageId))
    }

    /** Full local notebook tree (deleted rows filtered out). */
    fun listTree(): List<CanvasNotebook> {
        val state = materialize(null)
        return state.notebooks.filter { !it.deleted }.map { nb ->
            nb.copy(sections = nb.sections.filter { !it.deleted }.map { sec ->
                sec.copy(pages = sec.pages.filter { !it.deleted }.map { page ->
                    page.copy(objects = sortObjectsByZ(page.objects.filter { !it.deleted }))
                })
            })
        }
    }

    fun listNotebooks(): List<CanvasNotebook> = listTree()

    // ----------------------------------------------------------------- blocks

    fun upsertBlock(pageId: String, obj: CanvasObject, resolveLww: Boolean = true): CanvasObject {
        val existing = getBlock(obj.id)
        if (existing != null && resolveLww && !LwwResolver.wins(obj.revision, existing.revision)) {
            return existing
        }
        storeBlock(pageId, obj)
        return obj
    }

    fun forceUpsertBlock(pageId: String, obj: CanvasObject) {
        storeBlock(pageId, obj)
    }

    fun getBlock(id: String): CanvasObject? =
        q.selectBlockById(id) { id, _pageId, kind, layerId, z, rectJson, rotation, assetJson, payloadJson, revClock, revDevice, deleted ->
            decodeBlock(id, kind, layerId, z, rectJson, rotation, assetJson, payloadJson, revClock, revDevice, deleted)
        }.executeAsOneOrNull()

    fun listBlocks(pageId: String): List<CanvasObject> =
        q.selectBlocksByPage(pageId) { id, _pageId, kind, layerId, z, rectJson, rotation, assetJson, payloadJson, revClock, revDevice, deleted ->
            decodeBlock(id, kind, layerId, z, rectJson, rotation, assetJson, payloadJson, revClock, revDevice, deleted)
        }.executeAsList()

    fun listVisibleBlocks(pageId: String): List<CanvasObject> =
        sortObjectsByZ(listBlocks(pageId).filter { !it.deleted })

    fun deleteBlock(id: String) = q.deleteBlockById(id)

    fun tombstoneBlock(pageId: String, id: String, rev: Revision, kind: ObjectKind? = null): CanvasObject {
        val existing = getBlock(id)
        val tomb = if (existing != null) {
            if (!LwwResolver.wins(rev, existing.revision)) return existing
            existing.copy(deleted = true, revision = rev)
        } else {
            CanvasObject(id = id, kind = kind ?: ObjectKind.TEXT, revision = rev, deleted = true)
        }
        storeBlock(pageId, tomb)
        return tomb
    }

    private fun storeBlock(pageId: String, obj: CanvasObject) {
        q.upsertBlock(
            obj.id,
            pageId,
            obj.kind.wireName(),
            obj.layerId,
            obj.z,
            obj.rect?.let { CanvasJson.encodeToString(RectI.serializer(), it) },
            obj.rotationMilliDegree.toLong(),
            obj.asset?.let { CanvasJson.encodeToString(AssetRef.serializer(), it) },
            obj.payloadJson,
            obj.revision.clock,
            obj.revision.deviceId,
            if (obj.deleted) 1L else 0L,
            "",
        )
    }

    private fun decodeBlock(
        id: String,
        kind: String,
        layerId: String,
        z: String,
        rectJson: String?,
        rotation: Long,
        assetJson: String?,
        payloadJson: String,
        revClock: Long,
        revDevice: String,
        deleted: Long,
    ): CanvasObject = CanvasObject(
        id = id,
        kind = ObjectKind.fromWire(kind) ?: ObjectKind.TEXT,
        layerId = layerId,
        z = z,
        rect = rectJson?.let { runCatching { CanvasJson.decodeFromString(RectI.serializer(), it) }.getOrNull() },
        rotationMilliDegree = rotation.toInt(),
        asset = assetJson?.let { runCatching { CanvasJson.decodeFromString(AssetRef.serializer(), it) }.getOrNull() },
        payloadJson = payloadJson,
        revision = Revision(revClock, revDevice),
        deleted = deleted != 0L,
    )

    // ----------------------------------------------------------------- assets

    fun upsertAsset(ref: AssetRef, localPath: String? = null) {
        val existingPath = q.selectAssetBySha(ref.sha256) { _, _, _, _, _, _, path -> path.orEmpty() }
            .executeAsOneOrNull()?.takeIf { it.isNotEmpty() }
        q.upsertAsset(
            ref.sha256,
            ref.mime,
            ref.size,
            ref.pixelWidth.toLong(),
            ref.pixelHeight.toLong(),
            ref.dpi.toLong(),
            localPath ?: existingPath,
        )
    }

    fun getAsset(sha256: String): AssetRef? =
        q.selectAssetBySha(sha256) { sha, mime, size, pw, ph, dpi, _ ->
            AssetRef(sha, mime, size, pw.toInt(), ph.toInt(), dpi.toInt())
        }.executeAsOneOrNull()

    fun getAssetLocalPath(sha256: String): String? =
        q.selectAssetBySha(sha256) { _, _, _, _, _, _, path -> path.orEmpty() }
            .executeAsOneOrNull()?.takeIf { it.isNotEmpty() }

    fun listAssets(): List<AssetRef> =
        q.selectAllAssets { sha, mime, size, pw, ph, dpi, _ ->
            AssetRef(sha, mime, size, pw.toInt(), ph.toInt(), dpi.toInt())
        }.executeAsList()

    fun deleteAsset(sha256: String) = q.deleteAssetBySha(sha256)

    // ------------------------------------------------------------ materialize

    /** Rebuilds a [MaterializedState] from the SQLite tables, optionally scoped to one canvas. */
    fun materialize(canvasId: String? = null): MaterializedState {
        val canvasRows = if (canvasId == null) {
            q.selectAllCanvases { id, title, orderKey, revClock, revDevice, deleted ->
                CanvasNotebook(
                    id = id,
                    title = title,
                    revision = Revision(revClock, revDevice),
                    deleted = deleted != 0L,
                    orderKey = orderKey,
                )
            }.executeAsList()
        } else {
            listOfNotNull(
                q.selectCanvasById(canvasId) { id, title, orderKey, revClock, revDevice, deleted ->
                    CanvasNotebook(
                        id = id,
                        title = title,
                        revision = Revision(revClock, revDevice),
                        deleted = deleted != 0L,
                        orderKey = orderKey,
                    )
                }.executeAsOneOrNull()
            )
        }

        val notebooks = canvasRows.map { nb ->
            val sections = q.selectSectionsByCanvas(nb.id) { id, canvasId, title, orderKey, revClock, revDevice, deleted ->
                SectionRow(id, canvasId, title, orderKey, Revision(revClock, revDevice), deleted != 0L)
            }.executeAsList().map { sec ->
                val pages = q.selectPagesBySection(sec.id) { id, sectionId, title, orderKey, bg, width, height, revClock, revDevice, deleted ->
                    PageRow(id, sectionId, title, orderKey, bg, width, height, Revision(revClock, revDevice), deleted != 0L)
                }.executeAsList().map { p ->
                    val objects = q.selectBlocksByPage(p.id) { id, _pageId, kind, layerId, z, rectJson, rotation, assetJson, payloadJson, revClock, revDevice, deleted ->
                        decodeBlock(id, kind, layerId, z, rectJson, rotation, assetJson, payloadJson, revClock, revDevice, deleted)
                    }.executeAsList()
                    CanvasPage(
                        id = p.id,
                        sectionId = p.sectionId,
                        title = p.title,
                        orderKey = p.orderKey,
                        backgroundAssetId = p.backgroundAssetId,
                        width = p.width,
                        height = p.height,
                        objects = objects,
                        revision = p.revision,
                        deleted = p.deleted,
                    )
                }
                CanvasSection(
                    id = sec.id,
                    canvasId = sec.canvasId,
                    title = sec.title,
                    orderKey = sec.orderKey,
                    pages = pages,
                    revision = sec.revision,
                    deleted = sec.deleted,
                )
            }
            CanvasNotebook(
                id = nb.id,
                title = nb.title,
                sections = sections,
                revision = nb.revision,
                deleted = nb.deleted,
                orderKey = nb.orderKey,
            )
        }

        val seqs = q.selectAllAppliedSeqs().executeAsList().toSet()
        val clientOps = q.selectAllAppliedClientOps().executeAsList().toSet()
        val lastSeq = q.selectMaxAppliedSeq().executeAsOne()
        return MaterializedState(
            notebooks = notebooks,
            appliedSeqs = seqs,
            appliedClientOpIds = clientOps,
            lastSeq = lastSeq,
        )
    }

    /** Persists every canvas/section/page/block in [state] (upserts only, no physical deletes). */
    fun saveState(state: MaterializedState) {
        invalidateClock()
        database.transaction {
            for (nb in state.notebooks) {
                upsertCanvas(nb)
                for (sec in nb.sections) {
                    upsertSection(sec)
                    for (page in sec.pages) {
                        upsertPage(page, saveObjects = true)
                    }
                }
            }
        }
    }

    /** Upserts a full notebook tree (convenience for tree API refresh). */
    fun upsertTree(notebook: CanvasNotebook) {
        invalidateClock()
        upsertCanvas(notebook)
        for (sec in notebook.sections) {
            upsertSection(sec)
            for (page in sec.pages) upsertPage(page, saveObjects = true)
        }
    }

    // ---------------------------------------------------------- apply ops

    /**
     * Applies a local op to the materialized store (no outbox interaction).
     * Idempotent by clientOpId. Returns true if the document tree changed.
     */
    fun applyCanvasOp(op: CanvasOp, deviceId: String = ""): Boolean {
        if (op.clientOpId.isNotEmpty() && isClientOpApplied(op.clientOpId)) return false
        val payload = OpPayloads.parse(op.payloadJson)
        val direct = applyBlockOpDirect(
            type = op.type,
            payload = payload,
            pageId = op.pageId,
            clock = op.clock,
            deviceId = deviceId,
        )
        if (direct != null) {
            if (op.canvasId.isNotEmpty()) noteClock(op.canvasId, op.clock)
            markApplied(seq = null, clientOpId = op.clientOpId)
            return direct
        }
        val state = materialize(op.canvasId.takeIf { it.isNotEmpty() })
        val after = StateReducer.apply(state, op, deviceId)
        val changed = after.notebooks != state.notebooks
        if (changed) saveState(after)
        markApplied(seq = null, clientOpId = op.clientOpId)
        return changed
    }

    /**
     * Applies a server op idempotently by seq and clientOpId, persists the resulting
     * document, marks the seq applied and removes any matching outbox entry.
     * Returns true if the document tree changed.
     */
    fun applyServerOp(op: ServerOp): Boolean {
        if (op.seq > 0 && isSeqApplied(op.seq)) return false
        val cid = op.clientOpId ?: ""
        if (cid.isNotEmpty() && isClientOpApplied(cid)) {
            markApplied(op.seq, cid)
            removeOutbox(cid)
            return false
        }
        val payload = OpPayloads.parse(op.payloadJson)
        val direct = applyBlockOpDirect(
            type = op.type,
            payload = payload,
            pageId = op.pageId,
            clock = op.clock,
            deviceId = op.deviceId,
        )
        if (direct != null) {
            (op.canvasId ?: "").takeIf { it.isNotEmpty() }?.let { invalidateClock() }
            markApplied(op.seq.takeIf { it > 0 }, cid.ifEmpty { null })
            if (cid.isNotEmpty()) removeOutbox(cid)
            return direct
        }
        val canvasId = op.canvasId?.takeIf { it.isNotEmpty() }
        val state = materialize(canvasId)
        val after = StateReducer.apply(state, op)
        val changed = after.notebooks != state.notebooks
        if (changed) saveState(after)
        markApplied(op.seq, cid.ifEmpty { null })
        if (cid.isNotEmpty()) removeOutbox(cid)
        return changed
    }

    /**
     * Fast path for the hot single-object ops (`put_block` / `delete_block`): upserts only the
     * affected block row instead of materializing the whole canvas and rewriting every object.
     * Returns null when the op cannot be applied safely in isolation (missing page, block moved
     * across pages, malformed payload), so the caller falls back to the full reducer.
     */
    private fun applyBlockOpDirect(
        type: String,
        payload: JsonObject,
        pageId: String?,
        clock: Long,
        deviceId: String,
    ): Boolean? {
        return when (type.trim().lowercase()) {
            OpType.PUT_BLOCK, OpType.UPSERT_BLOCK, OpType.PUT_OBJECT, OpType.SAVE_OBJECT -> {
                val objEl = payload["object"] as? JsonObject ?: payload
                val incoming = runCatching {
                    CanvasJson.decodeFromJsonElement(CanvasObject.serializer(), objEl)
                }.getOrNull() ?: return null
                val pid = pageId ?: payload.str("pageId") ?: return null
                val existing = getBlock(incoming.id)
                if (existing == null) {
                    if (!pageExists(pid)) return null
                    storeBlock(pid, incoming)
                    true
                } else {
                    if (blockPageId(incoming.id) != pid) return null
                    val winner = LwwResolver.resolve(existing, incoming)
                    if (winner == existing) false
                    else {
                        storeBlock(pid, winner)
                        true
                    }
                }
            }
            OpType.DELETE_BLOCK, OpType.DELETE_OBJECT -> {
                val id = payload.str("id") ?: payload.str("blockId") ?: payload.str("objectId") ?: return null
                val pid = pageId ?: payload.str("pageId") ?: return null
                val rev = directRevision(payload, clock, deviceId)
                val existing = getBlock(id)
                if (existing == null) {
                    if (!pageExists(pid)) return null
                    val kind = payload.str("kind")?.let { ObjectKind.fromWire(it) } ?: ObjectKind.TEXT
                    storeBlock(pid, CanvasObject(id = id, kind = kind, revision = rev, deleted = true))
                    true
                } else {
                    if (blockPageId(id) != pid) return null
                    if (!shouldApplyDirect(rev, existing.revision)) false
                    else {
                        storeBlock(pid, existing.copy(deleted = true, revision = rev))
                        true
                    }
                }
            }
            else -> null
        }
    }

    private fun blockPageId(id: String): String? =
        q.selectBlockById(id) { _, pageId, _, _, _, _, _, _, _, _, _, _ -> pageId }.executeAsOneOrNull()

    private fun directRevision(payload: JsonObject, clock: Long, deviceId: String): Revision {
        val rev = payload["rev"] as? JsonObject
        if (rev != null) {
            val c = rev.long("clock")?.takeIf { it > 0L } ?: clock
            val d = rev.str("deviceId")?.takeIf { it.isNotEmpty() } ?: deviceId
            return Revision(c, d)
        }
        return Revision(clock, deviceId)
    }

    private fun shouldApplyDirect(incoming: Revision, existing: Revision): Boolean =
        LwwResolver.wins(incoming, existing) ||
            existing == Revision() ||
            (existing.clock == 0L && existing.deviceId.isEmpty())

    private data class SectionRow(
        val id: String,
        val canvasId: String,
        val title: String,
        val orderKey: String,
        val revision: Revision,
        val deleted: Boolean,
    )

    private data class PageRow(
        val id: String,
        val sectionId: String,
        val title: String,
        val orderKey: String,
        val backgroundAssetId: String?,
        val width: Long,
        val height: Long,
        val revision: Revision,
        val deleted: Boolean,
    )
}

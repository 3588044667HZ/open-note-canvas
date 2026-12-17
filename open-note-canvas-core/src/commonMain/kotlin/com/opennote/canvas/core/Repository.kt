package com.opennote.canvas.core

import kotlin.coroutines.cancellation.CancellationException

/**
 * High level client facade: local reads/writes + outbox enqueue + sync.
 * Local writes succeed offline; network failures are swallowed for create helpers
 * and surfaced in [SyncResult] for [sync].
 */
class CanvasRepository(
    val store: LocalStore,
    val syncEngine: SyncEngine,
) {
    constructor(
        baseUrl: String,
        token: String,
        deviceId: String,
        store: LocalStore,
        client: CanvasClient = CanvasClient(baseUrl, token),
    ) : this(store, SyncEngine(baseUrl, token, deviceId, store, client))

    val deviceId: String get() = syncEngine.deviceId
    val client: CanvasClient get() = syncEngine.client

    fun localTree(): List<CanvasNotebook> = store.listTree()

    /** Local-first tree; best-effort refreshes from server first. */
    suspend fun listTree(): List<CanvasNotebook> {
        try {
            val remote = client.tree()
            for (nb in remote) store.upsertTree(nb)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
        return store.listTree()
    }

    suspend fun refreshTree(): List<CanvasNotebook> {
        val remote = client.tree()
        for (nb in remote) store.upsertTree(nb)
        return store.listTree()
    }

    private fun nextClock(canvasId: String? = null): Long = syncEngine.nextClock(canvasId)

    suspend fun createNotebook(
        title: String,
        id: String = newId(),
        clock: Long = nextClock(),
    ): CanvasNotebook {
        val rev = Revision(clock, deviceId)
        val op = CanvasOp(
            clientOpId = newId(),
            canvasId = id,
            pageId = null,
            type = OpType.CREATE_NOTEBOOK,
            clock = clock,
            payloadJson = OpPayloads.createNotebook(id, title, "", clock, deviceId),
        )
        syncEngine.enqueueLocalOp(op)
        try {
            val remote = client.createNotebook(title, id)
            store.upsertCanvas(remote.copy(sections = emptyList()))
            if (remote.id != id) store.upsertCanvas(CanvasNotebook(id = id, title = title, revision = rev))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
        return store.getCanvas(id) ?: CanvasNotebook(id = id, title = title, revision = rev)
    }

    suspend fun createSection(
        canvasId: String,
        title: String,
        id: String = newId(),
        orderKey: String = "",
        clock: Long = nextClock(canvasId),
    ): CanvasSection {
        val rev = Revision(clock, deviceId)
        val op = CanvasOp(
            clientOpId = newId(),
            canvasId = canvasId,
            pageId = null,
            type = OpType.CREATE_SECTION,
            clock = clock,
            payloadJson = OpPayloads.createSection(id, canvasId, title, orderKey, clock, deviceId),
        )
        syncEngine.enqueueLocalOp(op)
        try {
            val remote = client.createSection(canvasId, title, id, orderKey)
            store.upsertSection(remote.copy(canvasId = canvasId))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
        return store.listSections(canvasId).firstOrNull { it.id == id }
            ?: CanvasSection(id = id, canvasId = canvasId, title = title, orderKey = orderKey, revision = rev)
    }

    suspend fun createPage(
        sectionId: String,
        title: String,
        id: String = newId(),
        orderKey: String = "",
        canvasId: String? = null,
        width: Long = 0L,
        height: Long = 0L,
        clock: Long? = null,
    ): CanvasPage {
        val resolvedCanvasId = canvasId
            ?: store.materialize(null).canvasIdForSection(sectionId)
            ?: ""
        val c = clock ?: nextClock(resolvedCanvasId.takeIf { it.isNotEmpty() })
        val rev = Revision(c, deviceId)
        val op = CanvasOp(
            clientOpId = newId(),
            canvasId = resolvedCanvasId.ifEmpty { "default" },
            pageId = id,
            type = OpType.CREATE_PAGE,
            clock = c,
            payloadJson = OpPayloads.createPage(
                pageId = id,
                sectionId = sectionId,
                title = title,
                orderKey = orderKey,
                width = width,
                height = height,
                clock = c,
                deviceId = deviceId,
            ),
        )
        syncEngine.enqueueLocalOp(op)
        try {
            val remote = client.createPage(sectionId, title, id, orderKey)
            store.upsertPage(
                remote.copy(sectionId = sectionId, width = if (remote.width == 0L) width else remote.width, height = if (remote.height == 0L) height else remote.height),
                saveObjects = false,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
        return store.getPage(id)
            ?: CanvasPage(id = id, sectionId = sectionId, title = title, orderKey = orderKey, width = width, height = height, revision = rev)
    }

    /**
     * Saves an object locally (LWW) and enqueues a `put_block` op.
     * Uses [obj]'s revision if it has a deviceId, otherwise stamps the next local clock.
     */
    fun saveObject(pageId: String, obj: CanvasObject, canvasId: String? = null): CanvasObject {
        val resolvedCanvas = canvasId ?: store.materialize(null).canvasIdForPage(pageId) ?: ""
        val rev = if (obj.revision.deviceId.isNotEmpty() && obj.revision.clock > 0L) {
            obj.revision
        } else {
            Revision(nextClock(resolvedCanvas.takeIf { it.isNotEmpty() }), deviceId)
        }
        val saved = obj.copy(revision = rev)
        val op = CanvasOp(
            clientOpId = newId(),
            canvasId = resolvedCanvas.ifEmpty { "default" },
            pageId = pageId,
            type = OpType.PUT_BLOCK,
            clock = rev.clock,
            payloadJson = OpPayloads.putBlock(saved, pageId),
        )
        syncEngine.enqueueLocalOp(op)
        return saved
    }

    fun saveObject(
        pageId: String,
        canvasId: String,
        kind: ObjectKind,
        payloadJson: String = "{}",
        id: String = newId(),
        rect: RectI? = null,
        asset: AssetRef? = null,
        layerId: String = "ink",
        z: String = "0",
        rotationMilliDegree: Int = 0,
    ): CanvasObject {
        val clock = nextClock(canvasId.takeIf { it.isNotEmpty() })
        val obj = CanvasObject(
            id = id,
            kind = kind,
            layerId = layerId,
            z = z,
            rect = rect,
            rotationMilliDegree = rotationMilliDegree,
            asset = asset,
            payloadJson = payloadJson,
            revision = Revision(clock, deviceId),
            deleted = false,
        )
        return saveObject(pageId, obj, canvasId)
    }

    /** Deletes an object locally (tombstone) and enqueues a `delete_block` op. */
    fun deleteObject(
        pageId: String,
        objectId: String,
        canvasId: String? = null,
        kind: ObjectKind? = null,
    ): CanvasOp {
        val resolvedCanvas = canvasId ?: store.materialize(null).canvasIdForPage(pageId) ?: ""
        val clock = nextClock(resolvedCanvas.takeIf { it.isNotEmpty() })
        val existingKind = kind ?: store.getBlock(objectId)?.kind
        val op = CanvasOp(
            clientOpId = newId(),
            canvasId = resolvedCanvas.ifEmpty { "default" },
            pageId = pageId,
            type = OpType.DELETE_BLOCK,
            clock = clock,
            payloadJson = OpPayloads.deleteBlock(objectId, pageId, clock, deviceId, existingKind),
        )
        syncEngine.enqueueLocalOp(op)
        return op
    }

    fun deleteObject(pageId: String, obj: CanvasObject, canvasId: String? = null): CanvasOp =
        deleteObject(pageId, obj.id, canvasId, obj.kind)

    suspend fun renameNotebook(id: String, title: String): CanvasOp {
        val clock = nextClock(id)
        val op = CanvasOp(
            newId(), id, null, OpType.RENAME_NOTEBOOK, clock,
            OpPayloads.renameNotebook(id, title, clock, deviceId),
        )
        syncEngine.enqueueLocalOp(op)
        return op
    }

    suspend fun deleteNotebook(id: String): CanvasOp {
        val clock = nextClock(id)
        val op = CanvasOp(
            newId(), id, null, OpType.DELETE_NOTEBOOK, clock,
            OpPayloads.deleteNotebook(id, clock, deviceId),
        )
        syncEngine.enqueueLocalOp(op)
        return op
    }

    fun renameSection(canvasId: String, sectionId: String, title: String): CanvasOp {
        val clock = nextClock(canvasId)
        val op = CanvasOp(
            newId(), canvasId, null, OpType.RENAME_SECTION, clock,
            OpPayloads.renameSection(sectionId, title, clock, deviceId),
        )
        syncEngine.enqueueLocalOp(op)
        return op
    }

    fun renamePage(canvasId: String, pageId: String, title: String): CanvasOp {
        val clock = nextClock(canvasId)
        val op = CanvasOp(
            newId(), canvasId, pageId, OpType.RENAME_PAGE, clock,
            OpPayloads.renamePage(pageId, title, clock, deviceId),
        )
        syncEngine.enqueueLocalOp(op)
        return op
    }

    fun setPageBackground(canvasId: String, pageId: String, backgroundAssetId: String?): CanvasOp {
        val clock = nextClock(canvasId)
        val op = CanvasOp(
            newId(), canvasId, pageId, OpType.SET_BACKGROUND, clock,
            OpPayloads.setBackground(pageId, backgroundAssetId, clock, deviceId),
        )
        syncEngine.enqueueLocalOp(op)
        return op
    }

    suspend fun sync(canvasId: String): SyncResult = syncEngine.syncOnce(canvasId)

    suspend fun syncAll(): List<SyncResult> {
        val canvasIds = store.materialize(null).notebooks.filter { !it.deleted }.map { it.id }
        return canvasIds.map { syncEngine.syncOnce(it) }
    }
}

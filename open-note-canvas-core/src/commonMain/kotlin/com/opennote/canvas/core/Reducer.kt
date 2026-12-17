package com.opennote.canvas.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Snapshot-serializable materialized document tree plus idempotency bookkeeping.
 */
@Serializable
data class MaterializedState(
    val notebooks: List<CanvasNotebook> = emptyList(),
    val appliedSeqs: Set<Long> = emptySet(),
    val appliedClientOpIds: Set<String> = emptySet(),
    val lastSeq: Long = 0L,
) {
    fun notebook(canvasId: String): CanvasNotebook? = notebooks.firstOrNull { it.id == canvasId }

    fun section(sectionId: String): CanvasSection? =
        notebooks.asSequence().flatMap { it.sections.asSequence() }.firstOrNull { it.id == sectionId }

    fun page(pageId: String): CanvasPage? =
        notebooks.asSequence().flatMap { it.sections.asSequence() }.flatMap { it.pages.asSequence() }
            .firstOrNull { it.id == pageId }

    fun pageIn(canvasId: String, pageId: String): CanvasPage? =
        notebook(canvasId)?.sections?.asSequence()?.flatMap { it.pages.asSequence() }?.firstOrNull { it.id == pageId }

    fun objects(pageId: String): List<CanvasObject> = page(pageId)?.objects ?: emptyList()

    fun visibleObjects(pageId: String): List<CanvasObject> =
        sortObjectsByZ(objects(pageId).filter { !it.deleted })

    fun canvasIdForPage(pageId: String): String? {
        for (nb in notebooks) for (sec in nb.sections) if (sec.pages.any { it.id == pageId }) return nb.id
        return null
    }

    fun canvasIdForSection(sectionId: String): String? {
        for (nb in notebooks) if (nb.sections.any { it.id == sectionId }) return nb.id
        return null
    }

    fun sectionIdForPage(pageId: String): String? {
        for (nb in notebooks) for (sec in nb.sections) if (sec.pages.any { it.id == pageId }) return sec.id
        return null
    }

    fun maxClock(): Long {
        var m = 0L
        fun bump(rev: Revision) { if (rev.clock > m) m = rev.clock }
        for (nb in notebooks) {
            bump(nb.revision)
            for (sec in nb.sections) {
                bump(sec.revision)
                for (p in sec.pages) {
                    bump(p.revision)
                    for (o in p.objects) bump(o.revision)
                }
            }
        }
        return m
    }

    fun toJson(): String = CanvasJson.encodeToString(serializer(), this)

    companion object {
        fun empty(): MaterializedState = MaterializedState()
        fun fromJson(json: String): MaterializedState = CanvasJson.decodeFromString(serializer(), json)
    }
}

fun compareZ(a: String, b: String): Int {
    val da = a.toDoubleOrNull()
    val db = b.toDoubleOrNull()
    return if (da != null && db != null) {
        val c = da.compareTo(db)
        if (c != 0) c else a.compareTo(b)
    } else {
        a.compareTo(b)
    }
}

fun sortObjectsByZ(objects: List<CanvasObject>): List<CanvasObject> =
    objects.sortedWith(Comparator { a, b ->
        val z = compareZ(a.z, b.z)
        if (z != 0) z else a.id.compareTo(b.id)
    })

/**
 * Applies ops to a [MaterializedState]. Idempotent by `clientOpId` and by server `seq`.
 */
object StateReducer {

    fun apply(state: MaterializedState, op: CanvasOp, deviceId: String = ""): MaterializedState {
        val cid = op.clientOpId
        if (cid.isNotEmpty() && cid in state.appliedClientOpIds) return state
        val payload = OpPayloads.parse(op.payloadJson)
        val result = reduce(
            state = state,
            canvasIdIn = op.canvasId,
            pageIdIn = op.pageId,
            type = op.type,
            payload = payload,
            clock = op.clock,
            deviceId = deviceId,
            contextDeviceId = deviceId,
        )
        return result.record(clientOpId = cid, seq = null)
    }

    fun apply(state: MaterializedState, op: ServerOp): MaterializedState {
        val seq = op.seq
        if (seq > 0 && seq in state.appliedSeqs) return state
        val cid = op.clientOpId ?: ""
        if (cid.isNotEmpty() && cid in state.appliedClientOpIds) {
            return state.record(clientOpId = cid, seq = seq.takeIf { it > 0 })
        }
        val payload = OpPayloads.parse(op.payloadJson)
        val result = reduce(
            state = state,
            canvasIdIn = op.canvasId ?: "",
            pageIdIn = op.pageId,
            type = op.type,
            payload = payload,
            clock = op.clock,
            deviceId = op.deviceId,
            contextDeviceId = op.deviceId,
        )
        return result.record(clientOpId = cid, seq = seq.takeIf { it > 0 })
    }

    fun applyAll(state: MaterializedState, ops: List<ServerOp>): MaterializedState {
        var s = state
        for (op in ops.sortedBy { it.seq }) s = apply(s, op)
        return s
    }

    fun applyAll(state: MaterializedState, ops: List<CanvasOp>, deviceId: String = ""): MaterializedState {
        var s = state
        for (op in ops) s = apply(s, op, deviceId)
        return s
    }

    private fun MaterializedState.record(clientOpId: String, seq: Long?): MaterializedState {
        var s = this
        if (clientOpId.isNotEmpty() && clientOpId !in s.appliedClientOpIds) {
            s = s.copy(appliedClientOpIds = s.appliedClientOpIds + clientOpId)
        }
        if (seq != null && seq > 0) {
            if (seq !in s.appliedSeqs) s = s.copy(appliedSeqs = s.appliedSeqs + seq)
            if (seq > s.lastSeq) s = s.copy(lastSeq = seq)
        }
        return s
    }

    private fun revOf(payload: JsonObject, clock: Long, deviceId: String, contextDeviceId: String): Revision {
        val rev = payload["rev"] as? JsonObject
        if (rev != null) {
            val c = rev.long("clock")?.takeIf { it > 0L } ?: clock
            val d = rev.str("deviceId")?.takeIf { it.isNotEmpty() } ?: deviceId.ifEmpty { contextDeviceId }
            return Revision(c, d)
        }
        return Revision(clock, deviceId.ifEmpty { contextDeviceId })
    }

    private fun shouldApplyIncoming(incoming: Revision, existing: Revision): Boolean =
        LwwResolver.wins(incoming, existing) ||
            existing == Revision() ||
            (existing.clock == 0L && existing.deviceId.isEmpty())

    private fun parseObjects(payload: JsonObject): List<CanvasObject> {
        val arr = payload.arr("objects") ?: return emptyList()
        return arr.mapNotNull { el ->
            runCatching { CanvasJson.decodeFromJsonElement(CanvasObject.serializer(), el) }.getOrNull()
        }
    }

    private fun reduce(
        state: MaterializedState,
        canvasIdIn: String,
        pageIdIn: String?,
        type: String,
        payload: JsonObject,
        clock: Long,
        deviceId: String,
        contextDeviceId: String,
    ): MaterializedState {
        val opType = type.trim().lowercase()
        val rev = revOf(payload, clock, deviceId, contextDeviceId)
        return when (opType) {
            OpType.PUT_BLOCK, OpType.UPSERT_BLOCK, OpType.PUT_OBJECT, OpType.SAVE_OBJECT -> {
                val objEl = payload["object"] as? JsonObject ?: payload
                val incoming = runCatching {
                    CanvasJson.decodeFromJsonElement(CanvasObject.serializer(), objEl)
                }.getOrNull() ?: return state
                val pid = pageIdIn ?: payload.str("pageId") ?: return state
                val cidHint = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: state.canvasIdForPage(pid) ?: ""
                }
                val sidHint = payload.str("sectionId") ?: state.sectionIdForPage(pid) ?: ""
                state.modifyPage(cidHint, sidHint, pid) { existing ->
                    val page = existing ?: CanvasPage(id = pid, sectionId = sidHint.ifEmpty { "default" })
                    val current = page.objects.firstOrNull { it.id == incoming.id }
                    if (current == null) {
                        page.copy(objects = page.objects + incoming)
                    } else {
                        val winner = LwwResolver.resolve(current, incoming)
                        if (winner == current) page
                        else page.copy(objects = page.objects.map { if (it.id == winner.id) winner else it })
                    }
                }
            }

            OpType.DELETE_BLOCK, OpType.DELETE_OBJECT -> {
                val id = payload.str("id") ?: payload.str("blockId") ?: payload.str("objectId") ?: return state
                val pid = pageIdIn ?: payload.str("pageId") ?: return state
                val kind = payload.str("kind")?.let { ObjectKind.fromWire(it) }
                val cidHint = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: state.canvasIdForPage(pid) ?: ""
                }
                val sidHint = payload.str("sectionId") ?: state.sectionIdForPage(pid) ?: ""
                state.modifyPage(cidHint, sidHint, pid) { existing ->
                    val page = existing ?: CanvasPage(id = pid, sectionId = sidHint.ifEmpty { "default" })
                    val current = page.objects.firstOrNull { it.id == id }
                    if (current == null) {
                        val tomb = CanvasObject(id = id, kind = kind ?: ObjectKind.TEXT, revision = rev, deleted = true)
                        page.copy(objects = page.objects + tomb)
                    } else if (!shouldApplyIncoming(rev, current.revision)) {
                        page
                    } else {
                        page.copy(objects = page.objects.map {
                            if (it.id == id) it.copy(deleted = true, revision = rev) else it
                        })
                    }
                }
            }

            OpType.CREATE_PAGE, OpType.PUT_PAGE -> {
                val pid = pageIdIn ?: payload.str("pageId") ?: payload.str("id") ?: return state
                val sidHint = payload.str("sectionId") ?: state.sectionIdForPage(pid) ?: ""
                val cidHint = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: state.canvasIdForPage(pid)
                        ?: state.canvasIdForSection(sidHint) ?: ""
                }
                val extraObjects = parseObjects(payload)
                state.modifyPage(cidHint, sidHint, pid) { existing ->
                    if (existing == null) {
                        CanvasPage(
                            id = pid,
                            sectionId = sidHint.ifEmpty { "default" },
                            title = payload.str("title") ?: "",
                            orderKey = payload.str("orderKey") ?: payload.str("order") ?: "",
                            backgroundAssetId = payload.str("backgroundAssetId"),
                            width = payload.long("width") ?: 0L,
                            height = payload.long("height") ?: 0L,
                            objects = mergeObjectsById(emptyList(), extraObjects),
                            revision = rev,
                            deleted = payload.bool("deleted") ?: false,
                        )
                    } else {
                        val applyMeta = shouldApplyIncoming(rev, existing.revision)
                        var merged = mergeObjectsById(existing.objects, extraObjects)
                        if (!applyMeta && merged == existing.objects) {
                            existing
                        } else {
                            if (applyMeta) {
                                existing.copy(
                                    title = payload.str("title") ?: existing.title,
                                    orderKey = payload.str("orderKey") ?: payload.str("order") ?: existing.orderKey,
                                    backgroundAssetId = if (payload.containsKey("backgroundAssetId")) payload.str("backgroundAssetId") else existing.backgroundAssetId,
                                    width = payload.long("width") ?: existing.width,
                                    height = payload.long("height") ?: existing.height,
                                    objects = merged,
                                    revision = rev,
                                    deleted = payload.bool("deleted") ?: existing.deleted,
                                )
                            } else {
                                existing.copy(objects = merged)
                            }
                        }
                    }
                }
            }

            OpType.RENAME_PAGE -> {
                val pid = pageIdIn ?: payload.str("pageId") ?: payload.str("id") ?: return state
                val sidHint = payload.str("sectionId") ?: state.sectionIdForPage(pid) ?: ""
                val cidHint = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: state.canvasIdForPage(pid)
                        ?: state.canvasIdForSection(sidHint) ?: ""
                }
                val title = payload.str("title") ?: ""
                state.modifyPage(cidHint, sidHint, pid) { existing ->
                    if (existing == null) {
                        CanvasPage(id = pid, sectionId = sidHint.ifEmpty { "default" }, title = title, revision = rev)
                    } else if (shouldApplyIncoming(rev, existing.revision)) {
                        existing.copy(title = title, revision = rev)
                    } else existing
                }
            }

            OpType.ORDER_PAGE -> {
                val pid = pageIdIn ?: payload.str("pageId") ?: payload.str("id") ?: return state
                val sidHint = payload.str("sectionId") ?: state.sectionIdForPage(pid) ?: ""
                val cidHint = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: state.canvasIdForPage(pid)
                        ?: state.canvasIdForSection(sidHint) ?: ""
                }
                val orderKey = payload.str("orderKey") ?: payload.str("order") ?: payload.str("order_key") ?: ""
                state.modifyPage(cidHint, sidHint, pid) { existing ->
                    if (existing == null) {
                        CanvasPage(id = pid, sectionId = sidHint.ifEmpty { "default" }, orderKey = orderKey, revision = rev)
                    } else if (shouldApplyIncoming(rev, existing.revision)) {
                        existing.copy(orderKey = orderKey, revision = rev)
                    } else existing
                }
            }

            OpType.SET_BACKGROUND, OpType.PAGE_BACKGROUND -> {
                val pid = pageIdIn ?: payload.str("pageId") ?: payload.str("id") ?: return state
                val sidHint = payload.str("sectionId") ?: state.sectionIdForPage(pid) ?: ""
                val cidHint = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: state.canvasIdForPage(pid)
                        ?: state.canvasIdForSection(sidHint) ?: ""
                }
                state.modifyPage(cidHint, sidHint, pid) { existing ->
                    val bg: String? = when {
                        payload.containsKey("backgroundAssetId") -> payload.str("backgroundAssetId")
                        payload.containsKey("assetSha256") -> payload.str("assetSha256")
                        payload.containsKey("sha256") -> payload.str("sha256")
                        else -> existing?.backgroundAssetId
                    }
                    if (existing == null) {
                        CanvasPage(id = pid, sectionId = sidHint.ifEmpty { "default" }, backgroundAssetId = bg, revision = rev)
                    } else if (shouldApplyIncoming(rev, existing.revision)) {
                        existing.copy(backgroundAssetId = bg, revision = rev)
                    } else existing
                }
            }

            OpType.DELETE_PAGE -> {
                val pid = pageIdIn ?: payload.str("pageId") ?: payload.str("id") ?: return state
                val sidHint = payload.str("sectionId") ?: state.sectionIdForPage(pid) ?: ""
                val cidHint = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: state.canvasIdForPage(pid)
                        ?: state.canvasIdForSection(sidHint) ?: ""
                }
                state.modifyPage(cidHint, sidHint, pid) { existing ->
                    if (existing == null) {
                        CanvasPage(id = pid, sectionId = sidHint.ifEmpty { "default" }, revision = rev, deleted = true)
                    } else if (shouldApplyIncoming(rev, existing.revision)) {
                        existing.copy(deleted = true, revision = rev)
                    } else existing
                }
            }

            OpType.CREATE_SECTION, OpType.PUT_SECTION -> {
                val sid = payload.str("sectionId") ?: payload.str("id") ?: return state
                val cidHint = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: state.canvasIdForSection(sid) ?: ""
                }
                state.modifySection(cidHint, sid) { existing ->
                    if (existing == null) {
                        CanvasSection(
                            id = sid,
                            canvasId = cidHint.ifEmpty { "default" },
                            title = payload.str("title") ?: "",
                            orderKey = payload.str("orderKey") ?: payload.str("order") ?: "",
                            revision = rev,
                            deleted = payload.bool("deleted") ?: false,
                        )
                    } else if (shouldApplyIncoming(rev, existing.revision)) {
                        existing.copy(
                            title = payload.str("title") ?: existing.title,
                            orderKey = payload.str("orderKey") ?: payload.str("order") ?: existing.orderKey,
                            revision = rev,
                            deleted = payload.bool("deleted") ?: existing.deleted,
                        )
                    } else existing
                }
            }

            OpType.RENAME_SECTION -> {
                val sid = pageIdIn ?: payload.str("sectionId") ?: payload.str("id") ?: return state
                val cidHint = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: state.canvasIdForSection(sid) ?: ""
                }
                val title = payload.str("title") ?: ""
                state.modifySection(cidHint, sid) { existing ->
                    if (existing == null) {
                        CanvasSection(id = sid, canvasId = cidHint.ifEmpty { "default" }, title = title, revision = rev)
                    } else if (shouldApplyIncoming(rev, existing.revision)) {
                        existing.copy(title = title, revision = rev)
                    } else existing
                }
            }

            OpType.ORDER_SECTION -> {
                val sid = pageIdIn ?: payload.str("sectionId") ?: payload.str("id") ?: return state
                val cidHint = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: state.canvasIdForSection(sid) ?: ""
                }
                val orderKey = payload.str("orderKey") ?: payload.str("order") ?: payload.str("order_key") ?: ""
                state.modifySection(cidHint, sid) { existing ->
                    if (existing == null) {
                        CanvasSection(id = sid, canvasId = cidHint.ifEmpty { "default" }, orderKey = orderKey, revision = rev)
                    } else if (shouldApplyIncoming(rev, existing.revision)) {
                        existing.copy(orderKey = orderKey, revision = rev)
                    } else existing
                }
            }

            OpType.DELETE_SECTION -> {
                val sid = pageIdIn ?: payload.str("sectionId") ?: payload.str("id") ?: return state
                val cidHint = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: state.canvasIdForSection(sid) ?: ""
                }
                state.modifySection(cidHint, sid) { existing ->
                    if (existing == null) {
                        CanvasSection(id = sid, canvasId = cidHint.ifEmpty { "default" }, revision = rev, deleted = true)
                    } else if (shouldApplyIncoming(rev, existing.revision)) {
                        existing.copy(deleted = true, revision = rev)
                    } else existing
                }
            }

            OpType.CREATE_CANVAS, OpType.CREATE_NOTEBOOK, OpType.PUT_CANVAS -> {
                val cid = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: payload.str("notebookId") ?: payload.str("id") ?: return state
                }
                state.modifyNotebook(cid) { existing ->
                    if (existing == null) {
                        CanvasNotebook(
                            id = cid,
                            title = payload.str("title") ?: "",
                            revision = rev,
                            deleted = payload.bool("deleted") ?: false,
                            orderKey = payload.str("orderKey") ?: payload.str("order") ?: "",
                        )
                    } else if (shouldApplyIncoming(rev, existing.revision)) {
                        existing.copy(
                            title = payload.str("title") ?: existing.title,
                            orderKey = payload.str("orderKey") ?: payload.str("order") ?: existing.orderKey,
                            revision = rev,
                            deleted = payload.bool("deleted") ?: existing.deleted,
                        )
                    } else existing
                }
            }

            OpType.RENAME_CANVAS, OpType.RENAME_NOTEBOOK -> {
                val cid = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: payload.str("notebookId") ?: payload.str("id") ?: return state
                }
                val title = payload.str("title") ?: ""
                state.modifyNotebook(cid) { existing ->
                    if (existing == null) CanvasNotebook(id = cid, title = title, revision = rev)
                    else if (shouldApplyIncoming(rev, existing.revision)) existing.copy(title = title, revision = rev)
                    else existing
                }
            }

            OpType.ORDER_CANVAS, OpType.ORDER_NOTEBOOK -> {
                val cid = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: payload.str("notebookId") ?: payload.str("id") ?: return state
                }
                val orderKey = payload.str("orderKey") ?: payload.str("order") ?: payload.str("order_key") ?: ""
                state.modifyNotebook(cid) { existing ->
                    if (existing == null) CanvasNotebook(id = cid, orderKey = orderKey, revision = rev)
                    else if (shouldApplyIncoming(rev, existing.revision)) existing.copy(orderKey = orderKey, revision = rev)
                    else existing
                }
            }

            OpType.DELETE_CANVAS, OpType.DELETE_NOTEBOOK -> {
                val cid = canvasIdIn.ifEmpty {
                    payload.str("canvasId") ?: payload.str("notebookId") ?: payload.str("id") ?: return state
                }
                state.modifyNotebook(cid) { existing ->
                    if (existing == null) CanvasNotebook(id = cid, revision = rev, deleted = true)
                    else if (shouldApplyIncoming(rev, existing.revision)) existing.copy(deleted = true, revision = rev)
                    else existing
                }
            }

            else -> state
        }
    }

    private fun mergeObjectsById(existing: List<CanvasObject>, incoming: List<CanvasObject>): List<CanvasObject> {
        if (incoming.isEmpty()) return existing
        val result = existing.toMutableList()
        for (inc in incoming) {
            val idx = result.indexOfFirst { it.id == inc.id }
            if (idx < 0) result.add(inc)
            else result[idx] = LwwResolver.resolve(result[idx], inc)
        }
        return result
    }

    private fun MaterializedState.upsertNotebook(nb: CanvasNotebook): MaterializedState {
        val idx = notebooks.indexOfFirst { it.id == nb.id }
        return if (idx < 0) copy(notebooks = notebooks + nb)
        else copy(notebooks = notebooks.toMutableList().also { it[idx] = nb })
    }

    private fun MaterializedState.modifyNotebook(
        canvasId: String,
        transform: (CanvasNotebook?) -> CanvasNotebook?,
    ): MaterializedState {
        val idx = notebooks.indexOfFirst { it.id == canvasId }
        return if (idx >= 0) {
            val old = notebooks[idx]
            val updated = transform(old) ?: return this
            if (updated == old) this
            else copy(notebooks = notebooks.toMutableList().also { it[idx] = updated })
        } else {
            val created = transform(null) ?: return this
            copy(notebooks = notebooks + created)
        }
    }

    private fun MaterializedState.modifySection(
        canvasIdHint: String,
        sectionId: String,
        transform: (CanvasSection?) -> CanvasSection?,
    ): MaterializedState {
        for ((ni, nb) in notebooks.withIndex()) {
            val si = nb.sections.indexOfFirst { it.id == sectionId }
            if (si >= 0) {
                val old = nb.sections[si]
                val updated = transform(old) ?: return this
                if (updated == old) return this
                val secs = nb.sections.toMutableList().also { it[si] = updated }
                val nbs = notebooks.toMutableList().also { it[ni] = nb.copy(sections = secs) }
                return copy(notebooks = nbs)
            }
        }
        val created = transform(null) ?: return this
        val nbId = canvasIdHint.ifEmpty { "default" }
        var s = this
        val nb = s.notebook(nbId) ?: CanvasNotebook(id = nbId).also { s = s.upsertNotebook(it) }
        val createdSec = if (created.canvasId.isEmpty()) created.copy(canvasId = nbId) else created
        return s.upsertNotebook(nb.copy(sections = nb.sections + createdSec))
    }

    private fun MaterializedState.modifyPage(
        canvasIdHint: String,
        sectionIdHint: String,
        pageId: String,
        transform: (CanvasPage?) -> CanvasPage?,
    ): MaterializedState {
        for ((ni, nb) in notebooks.withIndex()) {
            for ((si, sec) in nb.sections.withIndex()) {
                val pi = sec.pages.indexOfFirst { it.id == pageId }
                if (pi >= 0) {
                    val old = sec.pages[pi]
                    val updated = transform(old) ?: return this
                    if (updated == old) return this
                    val pages = sec.pages.toMutableList().also { it[pi] = updated }
                    val secs = nb.sections.toMutableList().also { it[si] = sec.copy(pages = pages) }
                    val nbs = notebooks.toMutableList().also { it[ni] = nb.copy(sections = secs) }
                    return copy(notebooks = nbs)
                }
            }
        }
        val created = transform(null) ?: return this
        val nbId = canvasIdHint.ifEmpty { "default" }
        val secId = sectionIdHint.ifEmpty { created.sectionId.ifEmpty { "default" } }
        var s = this
        val nb = s.notebook(nbId) ?: CanvasNotebook(id = nbId).also { s = s.upsertNotebook(it) }
        val sec = nb.sections.firstOrNull { it.id == secId }
        val createdPage = if (created.sectionId.isEmpty()) created.copy(sectionId = secId) else created
        val newSec = if (sec == null) {
            CanvasSection(id = secId, canvasId = nbId, pages = listOf(createdPage))
        } else {
            sec.copy(pages = sec.pages + createdPage)
        }
        val newSecs = if (sec == null) nb.sections + newSec
        else nb.sections.map { if (it.id == secId) newSec else it }
        return s.upsertNotebook(nb.copy(sections = newSecs))
    }
}

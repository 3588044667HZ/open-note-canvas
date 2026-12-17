package com.opennote.canvas.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LwwAndReducerTest {

    private fun obj(id: String, clock: Long, device: String, deleted: Boolean = false) = CanvasObject(
        id = id,
        kind = ObjectKind.STROKE,
        z = "1",
        revision = Revision(clock, device),
        deleted = deleted,
    )

    private fun apply(
        state: MaterializedState,
        type: String,
        payload: String,
        canvasId: String = "nb-1",
        pageId: String? = null,
        clock: Long = 1L,
        deviceId: String = "android-1",
        clientOpId: String = newId(),
    ): MaterializedState = StateReducer.apply(
        state,
        CanvasOp(clientOpId, canvasId, pageId, type, clock, payload),
        deviceId,
    )

    @Test
    fun lwwHigherClockWins() {
        val local = obj("o1", 5, "zzz")
        val remote = obj("o1", 6, "aaa")
        assertEquals(remote, LwwResolver.resolve(local, remote))
        assertEquals(remote, LwwResolver.resolve(remote, local))
        val older = obj("o1", 4, "zzz")
        assertEquals(remote, LwwResolver.resolve(remote, older))
        assertEquals(remote, LwwResolver.resolve(older, remote))
        assertTrue(LwwResolver.wins(remote.revision, local.revision))
        assertFalse(LwwResolver.wins(local.revision, remote.revision))
    }

    @Test
    fun lwwTieBreaksByLargerDeviceId() {
        val a = obj("o1", 5, "android-1")
        val b = obj("o1", 5, "android-2")
        assertEquals(b, LwwResolver.resolve(a, b))
        assertEquals(b, LwwResolver.resolve(b, a))
        assertTrue(LwwResolver.compare(b.revision, a.revision) > 0)
        assertEquals(0, LwwResolver.compare(a.revision, a.revision))
    }

    @Test
    fun lwwEqualRevisionKeepsLocal() {
        val local = obj("o1", 5, "android-1").copy(z = "1")
        val remote = obj("o1", 5, "android-1").copy(z = "9")
        assertEquals(local, LwwResolver.resolve(local, remote))
        assertEquals(remote, LwwResolver.resolveNullable(null, remote))
    }

    @Test
    fun createRenameOrderBackgroundDeleteOps() {
        var s = MaterializedState()
        s = apply(s, OpType.CREATE_NOTEBOOK, OpPayloads.createNotebook("nb-1", "My Notebook", "a0", 1, "android-1"), clock = 1)
        s = apply(s, OpType.CREATE_SECTION, OpPayloads.createSection("sec-1", "nb-1", "Sec", "a0", 2, "android-1"), clock = 2)
        s = apply(
            s, OpType.CREATE_PAGE,
            OpPayloads.createPage("p1", "sec-1", "Page 1", "a0", width = 210000, height = 297000, clock = 3, deviceId = "android-1"),
            pageId = "p1", clock = 3,
        )
        assertEquals("My Notebook", s.notebook("nb-1")?.title)
        assertEquals("sec-1", s.notebook("nb-1")?.sections?.single()?.id)
        assertEquals("p1", s.page("p1")?.id)
        assertEquals("sec-1", s.page("p1")?.sectionId)
        assertEquals(210000L, s.page("p1")?.width)

        s = apply(s, OpType.PUT_BLOCK, OpPayloads.putBlock(obj("o1", 4, "android-1")), pageId = "p1", clock = 4, clientOpId = "op-put")
        assertEquals(listOf("o1"), s.page("p1")!!.objects.map { it.id })

        s = apply(s, OpType.RENAME_PAGE, OpPayloads.renamePage("p1", "Renamed", 5, "android-1"), pageId = "p1", clock = 5)
        assertEquals("Renamed", s.page("p1")?.title)

        s = apply(s, OpType.ORDER_PAGE, OpPayloads.orderPage("p1", "a5", 6, "android-1"), pageId = "p1", clock = 6)
        assertEquals("a5", s.page("p1")?.orderKey)

        s = apply(s, OpType.SET_BACKGROUND, OpPayloads.setBackground("p1", "sha-bg", 7, "android-1"), pageId = "p1", clock = 7)
        assertEquals("sha-bg", s.page("p1")?.backgroundAssetId)
        s = apply(s, OpType.SET_BACKGROUND, OpPayloads.setBackground("p1", null, 8, "android-1"), pageId = "p1", clock = 8)
        assertNull(s.page("p1")?.backgroundAssetId)

        s = apply(s, OpType.RENAME_SECTION, OpPayloads.renameSection("sec-1", "Sec 2", 9, "android-1"), clock = 9)
        assertEquals("Sec 2", s.section("sec-1")?.title)
        s = apply(s, OpType.ORDER_SECTION, OpPayloads.orderSection("sec-1", "a9", 10, "android-1"), clock = 10)
        assertEquals("a9", s.section("sec-1")?.orderKey)

        s = apply(s, OpType.RENAME_NOTEBOOK, OpPayloads.renameNotebook("nb-1", "NB 2", 11, "android-1"), clock = 11)
        assertEquals("NB 2", s.notebook("nb-1")?.title)
        s = apply(s, OpType.ORDER_NOTEBOOK, OpPayloads.orderNotebook("nb-1", "z9", 12, "android-1"), clock = 12)
        assertEquals("z9", s.notebook("nb-1")?.orderKey)

        s = apply(s, OpType.DELETE_BLOCK, OpPayloads.deleteBlock("o1", "p1", 13, "android-1", ObjectKind.STROKE), pageId = "p1", clock = 13)
        assertTrue(s.page("p1")!!.objects.single().deleted)
        assertTrue(s.visibleObjects("p1").isEmpty())

        s = apply(s, OpType.DELETE_PAGE, OpPayloads.deletePage("p1", 14, "android-1"), pageId = "p1", clock = 14)
        assertTrue(s.page("p1")!!.deleted)

        s = apply(s, OpType.DELETE_SECTION, OpPayloads.deleteSection("sec-1", 15, "android-1"), clock = 15)
        assertTrue(s.section("sec-1")!!.deleted)

        s = apply(s, OpType.DELETE_NOTEBOOK, OpPayloads.deleteNotebook("nb-1", 16, "android-1"), clock = 16)
        assertTrue(s.notebook("nb-1")!!.deleted)
    }

    @Test
    fun putBlockAutoVivifiesTreeAndAppliesLww() {
        var s = MaterializedState()
        s = apply(
            s, OpType.PUT_BLOCK, OpPayloads.putBlock(obj("o1", 5, "android-2")),
            canvasId = "nb-x", pageId = "p-x", clock = 5, deviceId = "android-2",
        )
        assertNotNull(s.notebook("nb-x"))
        assertEquals("o1", s.page("p-x")?.objects?.single()?.id)

        // Older remote put loses.
        s = apply(
            s, OpType.PUT_BLOCK, OpPayloads.putBlock(obj("o1", 3, "zzz-9")),
            canvasId = "nb-x", pageId = "p-x", clock = 3, deviceId = "zzz-9",
        )
        assertEquals(Revision(5, "android-2"), s.page("p-x")!!.objects.single().revision)

        // Same clock, larger deviceId wins.
        s = apply(
            s, OpType.PUT_BLOCK, OpPayloads.putBlock(obj("o1", 5, "android-3")),
            canvasId = "nb-x", pageId = "p-x", clock = 5, deviceId = "android-3",
        )
        assertEquals("android-3", s.page("p-x")!!.objects.single().revision.deviceId)

        // Newer delete wins.
        s = apply(
            s, OpType.DELETE_BLOCK, OpPayloads.deleteBlock("o1", "p-x", 6, "android-1"),
            canvasId = "nb-x", pageId = "p-x", clock = 6, deviceId = "android-1",
        )
        assertTrue(s.page("p-x")!!.objects.single().deleted)

        // Stale put does not resurrect tombstone.
        s = apply(
            s, OpType.PUT_BLOCK, OpPayloads.putBlock(obj("o1", 4, "android-9")),
            canvasId = "nb-x", pageId = "p-x", clock = 4, deviceId = "android-9",
        )
        assertTrue(s.page("p-x")!!.objects.single().deleted)
    }

    @Test
    fun reducerIdempotentByClientOpId() {
        var s = MaterializedState()
        val op = CanvasOp("cid-1", "nb-1", "p1", OpType.PUT_BLOCK, 1, OpPayloads.putBlock(obj("o1", 1, "android-1")))
        s = StateReducer.apply(s, op, "android-1")
        val snapshot = s.toJson()

        // Replaying the same clientOpId (even with different payload) is a no-op.
        val replay = op.copy(payloadJson = OpPayloads.putBlock(obj("o2", 2, "android-1")))
        val afterReplay = StateReducer.apply(s, replay, "android-1")
        assertEquals(s, afterReplay)
        assertEquals(listOf("o1"), afterReplay.page("p1")!!.objects.map { it.id })
        assertTrue(afterReplay.appliedClientOpIds.contains("cid-1"))
        assertEquals(snapshot, s.toJson())
    }

    @Test
    fun reducerIdempotentBySeqAndClientOpIdForServerOps() {
        var s = MaterializedState()
        val remote = ServerOp(
            seq = 10,
            deviceId = "desktop-1",
            type = OpType.PUT_BLOCK,
            payloadJson = OpPayloads.putBlock(obj("o1", 10, "desktop-1")),
            canvasId = "nb-1",
            pageId = "p1",
            clientOpId = "remote-cid",
            clock = 10,
        )
        val once = StateReducer.apply(s, remote)
        val twice = StateReducer.apply(once, remote)
        assertEquals(once, twice)
        assertTrue(once.appliedSeqs.contains(10L))
        assertEquals(10L, once.lastSeq)

        // Same clientOpId with a new seq: document unchanged, seq still tracked.
        val dup = StateReducer.apply(once, remote.copy(seq = 11, payloadJson = OpPayloads.putBlock(obj("o2", 11, "desktop-1"))))
        assertEquals(once.page("p1")!!.objects.map { it.id }, dup.page("p1")!!.objects.map { it.id })
        assertTrue(dup.appliedSeqs.contains(11L))

        // Bulk apply sorts by seq.
        val ops = listOf(
            ServerOp(13, "d", OpType.PUT_BLOCK, OpPayloads.putBlock(obj("o13", 13, "d")), canvasId = "nb-1", pageId = "p1"),
            ServerOp(12, "d", OpType.PUT_BLOCK, OpPayloads.putBlock(obj("o12", 12, "d")), canvasId = "nb-1", pageId = "p1"),
        )
        val bulk = StateReducer.applyAll(MaterializedState(), ops)
        assertEquals(13L, bulk.lastSeq)
        assertEquals(setOf("o12", "o13"), bulk.page("p1")!!.objects.map { it.id }.toSet())
    }

    @Test
    fun stateSnapshotRoundtrip() {
        var s = MaterializedState()
        s = apply(s, OpType.CREATE_NOTEBOOK, OpPayloads.createNotebook("nb-1", "NB", clock = 1), clock = 1, clientOpId = "c1")
        s = apply(s, OpType.CREATE_PAGE, OpPayloads.createPage("p1", "sec-1", "P", clock = 2), pageId = "p1", clock = 2, clientOpId = "c2")
        s = apply(s, OpType.PUT_BLOCK, OpPayloads.putBlock(obj("o1", 3, "android-1")), pageId = "p1", clock = 3, clientOpId = "c3")
        s = s.copy(appliedSeqs = s.appliedSeqs + 7L, lastSeq = 7L)
        val json = s.toJson()
        val restored = MaterializedState.fromJson(json)
        assertEquals(s, restored)
        assertEquals(setOf("c1", "c2", "c3"), restored.appliedClientOpIds)
    }

    @Test
    fun payloadParsers() {
        val parsed = OpPayloads.parse("""{"pageId":"p1","title":"T"}""")
        assertEquals("p1", parsed.str("pageId"))
        assertEquals("T", parsed.str("title"))
        assertEquals(emptySet<String>(), OpPayloads.parse("not json").keys)
        assertEquals(null, OpPayloads.parse(null).str("x"))
        val opJson = """{"clientOpId":"c","canvasId":"nb","pageId":"p","type":"x","clock":1,"payload":{"title":"T"}}"""
        val decoded = CanvasJson.decodeFromString(CanvasOp.serializer(), opJson)
        assertEquals(OpPayloads.parse("""{"title":"T"}"""), OpPayloads.parse(decoded.payloadJson))
    }
}

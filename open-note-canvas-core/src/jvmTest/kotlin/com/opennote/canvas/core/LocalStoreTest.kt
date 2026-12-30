package com.opennote.canvas.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LocalStoreTest {

    @Test
    fun outboxIsFifoAndDeduplicatesClientOpIds() {
        val store = newTestStore()
        val ops = (1..4).map { i ->
            CanvasOp("c-$i", "nb-1", null, OpType.PUT_BLOCK, i.toLong(), """{"i":$i}""")
        }
        ops.forEach { store.enqueue(it) }
        assertEquals(4L, store.pendingCount("nb-1"))
        assertEquals(listOf("c-1", "c-2", "c-3", "c-4"), store.pendingOps("nb-1").map { it.clientOpId })
        assertEquals(listOf("c-1", "c-2"), store.pendingOps("nb-1", limit = 2).map { it.clientOpId })
        assertEquals(listOf("c-1", "c-2", "c-3", "c-4"), store.pending().map { it.clientOpId })

        // Duplicate clientOpId is ignored and keeps its original position.
        store.enqueue(CanvasOp("c-2", "nb-1", null, OpType.PUT_BLOCK, 99, "{}"))
        assertEquals(4L, store.pendingCount())
        assertEquals(listOf("c-1", "c-2", "c-3", "c-4"), store.pendingOps("nb-1").map { it.clientOpId })

        store.removeSent(listOf("c-1", "c-2"))
        assertEquals(listOf("c-3", "c-4"), store.pendingOps("nb-1").map { it.clientOpId })
        store.ackOps(listOf(AcceptedOp("c-3", 10)))
        assertEquals(listOf("c-4"), store.pendingOps("nb-1").map { it.clientOpId })

        // Outbox is scoped per canvas.
        store.enqueue(CanvasOp("other-1", "nb-2", null, OpType.PUT_BLOCK, 1, "{}"))
        assertEquals(listOf("c-4"), store.pendingOps("nb-1").map { it.clientOpId })
        assertEquals(listOf("other-1"), store.pendingOps("nb-2").map { it.clientOpId })
    }

    @Test
    fun cursorGetSet() {
        val store = newTestStore()
        assertEquals(0L, store.getCursor("nb-1"))
        store.setCursor("nb-1", 42L)
        assertEquals(42L, store.getCursor("nb-1"))
        store.setCursor("nb-1", 43L)
        assertEquals(43L, store.getCursor("nb-1"))
        store.setCursor("nb-2", 7L)
        assertEquals(mapOf("nb-1" to 43L, "nb-2" to 7L), store.listCursors())
    }

    @Test
    fun blocksUpsertWithLwwAndTombstones() {
        val store = newTestStore()
        val v1 = CanvasObject("o1", ObjectKind.TEXT, z = "1", payloadJson = """{"text":"v1"}""", revision = Revision(5, "android-2"))
        assertEquals(v1, store.upsertBlock("p1", v1))
        assertEquals(v1, store.getBlock("o1"))

        // Older revision loses.
        val older = v1.copy(payloadJson = """{"text":"old"}""", revision = Revision(4, "zzz"))
        assertEquals(v1, store.upsertBlock("p1", older))
        assertEquals(v1, store.getBlock("o1"))

        // Same clock, larger deviceId wins.
        val tieWinner = v1.copy(payloadJson = """{"text":"tie"}""", revision = Revision(5, "android-3"))
        assertEquals(tieWinner, store.upsertBlock("p1", tieWinner))
        assertEquals(tieWinner, store.getBlock("o1"))

        // Tombstone.
        val tomb = store.tombstoneBlock("p1", "o1", Revision(6, "desktop-1"))
        assertTrue(tomb.deleted)
        assertTrue(store.listVisibleBlocks("p1").isEmpty())
        assertEquals(1, store.listBlocks("p1").size)

        // Stale tombstone cannot overwrite newer live object.
        val live = CanvasObject("o2", ObjectKind.STROKE, revision = Revision(10, "android-1"))
        store.upsertBlock("p1", live)
        val stale = store.tombstoneBlock("p1", "o2", Revision(9, "android-9"))
        assertFalse(stale.deleted)
    }

    @Test
    fun applyLocalOpPersistsAndIsIdempotent() {
        val store = newTestStore()
        val engine = SyncEngine("http://x", "t", "android-1", store)
        engine.enqueueLocalOp("nb-1", null, OpType.CREATE_NOTEBOOK, OpPayloads.createNotebook("nb-1", "NB", clock = 1, deviceId = "android-1"), clientOpId = "c-nb", clock = 1)
        val put = CanvasOp(
            "c-put", "nb-1", "p1", OpType.PUT_BLOCK, 2,
            OpPayloads.putBlock(CanvasObject("o1", ObjectKind.STROKE, revision = Revision(2, "android-1")), "p1"),
        )
        engine.enqueueLocalOp(put)
        assertEquals("NB", store.getCanvas("nb-1")?.title)
        assertEquals("o1", store.getPage("p1")?.objects?.single()?.id)
        assertEquals(2L, store.pendingCount("nb-1"))

        // Re-applying same clientOpId is a no-op.
        val before = store.materialize("nb-1")
        assertFalse(store.applyCanvasOp(put, "android-1"))
        assertEquals(before.notebooks, store.materialize("nb-1").notebooks)
        assertEquals(2L, store.pendingCount("nb-1"))
    }

    @Test
    fun applyServerOpIsIdempotentAndConfirmsOwnOutbox() {
        val store = newTestStore()
        val engine = SyncEngine("http://x", "t", "android-1", store)
        val localOp = CanvasOp(
            "local-c1", "nb-1", "p1", OpType.PUT_BLOCK, 1,
            OpPayloads.putBlock(CanvasObject("local-o1", ObjectKind.TEXT, revision = Revision(1, "android-1")), "p1"),
        )
        engine.enqueueLocalOp(localOp)
        assertEquals(1L, store.pendingCount("nb-1"))

        val remoteOp = ServerOp(
            seq = 20,
            deviceId = "desktop-1",
            type = OpType.PUT_BLOCK,
            payloadJson = OpPayloads.putBlock(CanvasObject("remote-o1", ObjectKind.STROKE, revision = Revision(20, "desktop-1")), "p1"),
            canvasId = "nb-1",
            pageId = "p1",
            clientOpId = "remote-c1",
            clock = 20,
        )
        assertTrue(store.applyServerOp(remoteOp))
        assertTrue(store.isSeqApplied(20))
        assertTrue(store.isClientOpApplied("remote-c1"))
        assertEquals(listOf("local-o1", "remote-o1"), store.listBlocks("p1").map { it.id })
        assertFalse(store.applyServerOp(remoteOp))
        assertEquals(2, store.listBlocks("p1").size)

        // Own op echoed by server: clientOpId already applied -> only seq recorded + outbox removed.
        val echo = ServerOp(
            seq = 21,
            deviceId = "android-1",
            type = OpType.PUT_BLOCK,
            payloadJson = localOp.payloadJson,
            canvasId = "nb-1",
            pageId = "p1",
            clientOpId = "local-c1",
            clock = 1,
        )
        assertFalse(store.applyServerOp(echo))
        assertTrue(store.isSeqApplied(21))
        assertEquals(0L, store.pendingCount("nb-1"))
        assertEquals(2, store.listBlocks("p1").size)
    }

    @Test
    fun listTreeFiltersDeletedAndSorts() {
        val store = newTestStore()
        var state = MaterializedState()
        var clock = 0L
        fun local(type: String, payload: String, canvasId: String = "nb-1", pageId: String? = null, cid: String = newId()) {
            clock++
            val op = CanvasOp(cid, canvasId, pageId, type, clock, payload)
            state = StateReducer.apply(state, op, "android-1")
            store.applyCanvasOp(op, "android-1")
        }
        local(OpType.CREATE_NOTEBOOK, OpPayloads.createNotebook("nb-1", "NB"), cid = "c1")
        local(OpType.CREATE_SECTION, OpPayloads.createSection("sec-1", "nb-1", "S", "a0"), cid = "c2")
        local(OpType.CREATE_PAGE, OpPayloads.createPage("p-b", "sec-1", "B", "b0"), pageId = "p-b", cid = "c3")
        local(OpType.CREATE_PAGE, OpPayloads.createPage("p-a", "sec-1", "A", "a0"), pageId = "p-a", cid = "c4")
        local(OpType.PUT_BLOCK, OpPayloads.putBlock(CanvasObject("o1", ObjectKind.STROKE, z = "2")), pageId = "p-a", cid = "c5")
        local(OpType.PUT_BLOCK, OpPayloads.putBlock(CanvasObject("o2", ObjectKind.STROKE, z = "1")), pageId = "p-a", cid = "c6")
        local(OpType.DELETE_BLOCK, OpPayloads.deleteBlock("o1", "p-a"), pageId = "p-a", cid = "c7")
        local(OpType.DELETE_PAGE, OpPayloads.deletePage("p-b"), pageId = "p-b", cid = "c8")

        val tree = store.listTree()
        val pages = tree.single().sections.single().pages
        assertEquals(listOf("p-a"), pages.map { it.id })
        assertEquals(listOf("o2"), pages.single().objects.map { it.id })

        // Materialized state still carries tombstones for LWW.
        val full = store.materialize("nb-1")
        assertEquals(2, full.page("p-a")!!.objects.size)
        assertNotNull(full.page("p-b"))
        assertTrue(full.page("p-b")!!.deleted)
        assertEquals(tree, store.listNotebooks())
    }

    @Test
    fun assetsUpsertAndLookup() {
        val store = newTestStore()
        val ref = AssetRef("sha-1", "image/png", 1234, 100, 200, 300)
        store.upsertAsset(ref, "/tmp/sha-1")
        assertEquals(ref, store.getAsset("sha-1"))
        assertEquals("/tmp/sha-1", store.getAssetLocalPath("sha-1"))
        // Updating metadata without a path preserves the stored path.
        store.upsertAsset(ref.copy(mime = "image/webp"))
        assertEquals("/tmp/sha-1", store.getAssetLocalPath("sha-1"))
        assertEquals("image/webp", store.getAsset("sha-1")?.mime)
        assertEquals(listOf("sha-1"), store.listAssets().map { it.sha256 })
    }

    @Test
    fun fileDatabasePersistsAcrossReopen() {
        val dir = "build/tmp/db-reopen-${newId()}"
        val dbPath = "$dir/canvas.db"
        File(dir).mkdirs()
        try {
            val driver1 = createJvmDriver(dbPath)
            val store1 = LocalStore(driver1)
            store1.upsertTree(
                CanvasNotebook(
                    id = "nb-file",
                    title = "Persisted",
                    sections = listOf(
                        CanvasSection(
                            id = "sec-file",
                            canvasId = "nb-file",
                            title = "S",
                            pages = listOf(
                                CanvasPage(
                                    id = "p-file",
                                    sectionId = "sec-file",
                                    title = "P",
                                    objects = listOf(CanvasObject("o-file", ObjectKind.STICKY, revision = Revision(1, "jvm"))),
                                )
                            ),
                        )
                    ),
                )
            )
            store1.setCursor("nb-file", 9L)
            driver1.close()

            val store2 = LocalStore(createJvmDriver(dbPath))
            val nb = store2.getCanvas("nb-file")
            assertNotNull(nb)
            assertEquals("Persisted", nb.title)
            assertEquals("o-file", nb.sections.single().pages.single().objects.single().id)
            assertEquals(9L, store2.getCursor("nb-file"))
        } finally {
            File(dir).deleteRecursively()
        }
    }
    @Test
    fun directBlockOpsAndClockCacheMaintainLww() {
        val store = newTestStore()
        val kept = CanvasObject("keep", ObjectKind.TEXT, payloadJson = """{"text":"keep"}""", revision = Revision(5, "android-1"))
        store.upsertTree(
            CanvasNotebook(
                id = "nb-d",
                title = "Direct",
                sections = listOf(
                    CanvasSection(
                        id = "sec-d",
                        canvasId = "nb-d",
                        title = "S",
                        pages = listOf(CanvasPage(id = "p-d", sectionId = "sec-d", title = "P", objects = listOf(kept))),
                    )
                ),
            )
        )
        store.invalidateClock()
        assertEquals(6L, store.nextClock("nb-d"))
        assertEquals(7L, store.nextClock("nb-d"))

        val stroke = CanvasObject(
            "o-new",
            ObjectKind.STROKE,
            z = "2",
            payloadJson = """{"points":[[1,2],[3,4]],"color":1,"width":2}""",
            revision = Revision(8, "android-1"),
        )
        val put = CanvasOp(
            "c-new", "nb-d", "p-d", OpType.PUT_BLOCK, 8,
            OpPayloads.putBlock(stroke, "p-d"),
        )
        store.enqueue(put)
        assertTrue(store.applyCanvasOp(put, "android-1"))
        assertTrue(store.isClientOpApplied("c-new"))
        assertEquals(setOf("keep", "o-new"), store.listBlocks("p-d").map { it.id }.toSet())

        // Direct path still enforces LWW: an older update for the same id is ignored.
        val stale = stroke.copy(payloadJson = """{"stale":true}""", revision = Revision(7, "android-9"))
        val staleOp = CanvasOp(
            "c-stale", "nb-d", "p-d", OpType.PUT_BLOCK, 7,
            OpPayloads.putBlock(stale, "p-d"),
        )
        store.enqueue(staleOp)
        assertFalse(store.applyCanvasOp(staleOp, "android-9"))
        assertEquals(stroke.payloadJson, store.getBlock("o-new")?.payloadJson)

        // Delete op via the direct path: stale delete ignored, newer delete tombstones.
        val staleDelete = CanvasOp(
            "c-del-stale", "nb-d", "p-d", OpType.DELETE_BLOCK, 6,
            OpPayloads.deleteBlock("o-new", "p-d", clock = 6, deviceId = "android-9"),
        )
        store.enqueue(staleDelete)
        assertFalse(store.applyCanvasOp(staleDelete, "android-9"))
        assertFalse(store.getBlock("o-new")!!.deleted)

        val delete = CanvasOp(
            "c-del", "nb-d", "p-d", OpType.DELETE_BLOCK, 9,
            OpPayloads.deleteBlock("o-new", "p-d", clock = 9, deviceId = "android-1"),
        )
        store.enqueue(delete)
        assertTrue(store.applyCanvasOp(delete, "android-1"))
        assertTrue(store.getBlock("o-new")!!.deleted)

        // Server direct apply advances/refreshes the clock cache; the next local clock must win.
        val remote = CanvasObject(
            "remote-new",
            ObjectKind.STROKE,
            revision = Revision(100, "desktop-1"),
            payloadJson = """{"points":[[0,0],[1,1]],"color":1,"width":2}""",
        )
        val serverOp = ServerOp(
            seq = 1,
            deviceId = "desktop-1",
            type = OpType.PUT_BLOCK,
            payloadJson = OpPayloads.putBlock(remote, "p-d"),
            canvasId = "nb-d",
            pageId = "p-d",
            clientOpId = "remote-c1",
            clock = 100,
        )
        assertTrue(store.applyServerOp(serverOp))
        assertTrue(store.nextClock("nb-d") > 100L)
        assertEquals(setOf("keep", "o-new", "remote-new"), store.listBlocks("p-d").map { it.id }.toSet())
    }

}

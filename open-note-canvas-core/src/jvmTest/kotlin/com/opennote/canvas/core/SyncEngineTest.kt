package com.opennote.canvas.core

import io.ktor.client.HttpClient
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SyncEngineTest {

    private fun engineFor(store: LocalStore, server: FakeOpsServer, deviceId: String = "android-1"): SyncEngine {
        val http = HttpClient(server.engine())
        return SyncEngine("http://test.local", "test-token", deviceId, store, server.client(http))
    }

    @Test
    fun pushThenPullAppliesRemoteOpsAndPersistsCursor() = runTest {
        val store = newTestStore()
        val server = FakeOpsServer()
        // Remote op created by another device before our first sync.
        server.addRemoteOp(
            ServerOp(
                seq = 1,
                deviceId = "desktop-1",
                type = OpType.PUT_BLOCK,
                payloadJson = OpPayloads.putBlock(
                    CanvasObject("remote-o1", ObjectKind.IMAGE, z = "2", revision = Revision(50, "desktop-1")),
                    "p1",
                ),
                canvasId = "nb-1",
                pageId = "p1",
                clientOpId = "remote-c1",
                clock = 50,
            )
        )
        val engine = engineFor(store, server)

        val localObj = CanvasObject("local-o1", ObjectKind.STROKE, z = "1", revision = Revision(1, "android-1"))
        engine.enqueueLocalOp("nb-1", null, OpType.CREATE_NOTEBOOK, OpPayloads.createNotebook("nb-1", "NB", clock = 1, deviceId = "android-1"), clientOpId = "c-nb", clock = 1)
        engine.enqueueLocalOp(
            CanvasOp(
                "c-local-put", "nb-1", "p1", OpType.PUT_BLOCK, 2,
                OpPayloads.putBlock(localObj, "p1"),
            )
        )
        assertEquals(2L, store.pendingCount("nb-1"))

        val result = engine.syncOnce("nb-1")
        assertTrue(result.success, "sync should succeed: ${result.error}")
        assertEquals(2, result.pushed)
        assertEquals(0L, store.pendingCount("nb-1"))
        assertTrue(result.pulled >= 3) // two own echoed ops + remote op
        assertEquals(1, result.applied) // only the remote op mutates local state; own clientOpIds are already applied
        assertEquals(3L, result.cursor)
        assertEquals(3L, store.getCursor("nb-1"))

        // Server got the push with deviceId + bearer token.
        assertTrue(server.pushBatches.flatten().any { it.clientOpId == "c-nb" })
        assertTrue(server.pushBatches.flatten().any { it.clientOpId == "c-local-put" })
        assertEquals(listOf("android-1"), server.pushDeviceIds)
        assertTrue(server.authHeaders.isNotEmpty())
        assertTrue(server.authHeaders.all { it == "Bearer test-token" })

        // Remote op applied, own ops not duplicated.
        val page = store.getPage("p1")
        assertNotNull(page)
        val ids = page.objects.map { it.id }
        assertTrue(ids.contains("local-o1"))
        assertTrue(ids.contains("remote-o1"))
        assertEquals(ids.size, ids.toSet().size)

        // Second sync uses the persisted cursor and pulls nothing new.
        val second = engine.syncOnce("nb-1")
        assertTrue(second.success)
        assertEquals(0, second.pushed)
        assertEquals(0, second.pulled)
        assertEquals(3L, second.cursor)
        assertEquals(3L, server.pullRequests.last().second)
        assertEquals("nb-1", server.pullRequests.last().first)
    }

    @Test
    fun offlineFailurePreservesOutboxAndRetrySucceeds() = runTest {
        val store = newTestStore()
        val server = FakeOpsServer()
        val engine = engineFor(store, server)
        engine.enqueueLocalOp(
            "nb-1", "p1", OpType.PUT_BLOCK,
            OpPayloads.putBlock(CanvasObject("o1", ObjectKind.TEXT, revision = Revision(1, "android-1")), "p1"),
            clientOpId = "retry-c1", clock = 1,
        )
        assertEquals(1L, store.pendingCount("nb-1"))

        server.failPushRemaining = 1
        val failed = engine.syncOnce("nb-1")
        assertFalse(failed.success)
        assertEquals(10507, failed.errorCode)
        assertEquals(0, failed.pushed)
        // Outbox preserved after offline failure.
        assertEquals(1L, store.pendingCount("nb-1"))
        assertEquals(listOf("retry-c1"), store.pendingOps("nb-1").map { it.clientOpId })
        assertEquals("o1", store.getPage("p1")?.objects?.single()?.id) // local state intact

        // Retry pushes the same clientOpId; server dedupes idempotently.
        val retried = engine.syncOnce("nb-1")
        assertTrue(retried.success, "retry failed: ${retried.error}")
        assertEquals(1, retried.pushed)
        assertEquals(0L, store.pendingCount("nb-1"))
        assertEquals(1, server.ops.size)
        assertEquals(1, store.getPage("p1")!!.objects.size)
        assertTrue(store.isSeqApplied(1L))

        // Another retry with the server's duplicate clientOpId returns the same seq without duplicating.
        val again = engine.syncOnce("nb-1")
        assertTrue(again.success)
        assertEquals(0, again.pushed)
        assertEquals(1, server.ops.size)
        assertEquals(1, store.getPage("p1")!!.objects.size)
    }

    @Test
    fun pullFailureDoesNotAdvanceCursorOrLoseData() = runTest {
        val store = newTestStore()
        val server = FakeOpsServer()
        val engine = engineFor(store, server)
        server.addRemoteOp(
            ServerOp(
                seq = 5, deviceId = "desktop-1", type = OpType.PUT_BLOCK,
                payloadJson = OpPayloads.putBlock(CanvasObject("r1", ObjectKind.STROKE, revision = Revision(5, "desktop-1")), "p1"),
                canvasId = "nb-1", pageId = "p1", clientOpId = "r-c1", clock = 5,
            )
        )
        server.failPullRemaining = 1
        val failed = engine.syncOnce("nb-1")
        assertFalse(failed.success)
        assertEquals(0L, store.getCursor("nb-1"))
        assertEquals(null, store.getPage("p1"))

        val ok = engine.syncOnce("nb-1")
        assertTrue(ok.success)
        assertEquals(1, ok.pulled)
        assertEquals(1, ok.applied)
        assertEquals(5L, ok.cursor)
        assertEquals(5L, store.getCursor("nb-1"))
        assertEquals("r1", store.getPage("p1")!!.objects.single().id)
    }

    @Test
    fun redeliveredOpsAreIdempotentBySeq() = runTest {
        val store = newTestStore()
        val server = FakeOpsServer()
        val engine = engineFor(store, server)
        server.addRemoteOp(
            ServerOp(
                seq = 1, deviceId = "desktop-1", type = OpType.PUT_BLOCK,
                payloadJson = OpPayloads.putBlock(CanvasObject("r1", ObjectKind.STROKE, revision = Revision(1, "desktop-1")), "p1"),
                canvasId = "nb-1", pageId = "p1", clientOpId = "r-c1", clock = 1,
            )
        )
        val first = engine.syncOnce("nb-1")
        assertTrue(first.success)
        assertEquals(1, first.applied)
        val stateAfterFirst = store.materialize("nb-1")

        // Simulate a fresh cursor (e.g. cursor reset) so the server redelivers seq 1.
        store.setCursor("nb-1", 0L)
        val second = engine.syncOnce("nb-1")
        assertTrue(second.success)
        assertEquals(1, second.pulled)
        assertEquals(0, second.applied)
        assertEquals(1L, second.cursor)
        assertEquals(stateAfterFirst.notebooks, store.materialize("nb-1").notebooks)
        assertEquals(1, store.getPage("p1")!!.objects.size)
    }

    @Test
    fun pushBatchesAreLimitedTo200Ops() = runTest {
        val store = newTestStore()
        val server = FakeOpsServer()
        val engine = engineFor(store, server)
        for (i in 1..205) {
            store.enqueue(CanvasOp("batch-$i", "nb-batch", null, "noop", i.toLong(), "{}"))
        }
        val result = engine.syncOnce("nb-batch")
        assertTrue(result.success, "sync failed: ${result.error}")
        assertEquals(205, result.pushed)
        assertEquals(listOf(200, 5), server.pushBatches.map { it.size })
        assertEquals(0L, store.pendingCount("nb-batch"))
        assertEquals(205L, store.getCursor("nb-batch"))
        assertEquals((1..205).map { "batch-$it" }, server.pushBatches.flatten().map { it.clientOpId })
    }

    @Test
    fun pushPaginationAndPullPaginationWithHasMore() = runTest {
        val store = newTestStore()
        val server = FakeOpsServer()
        val engine = SyncEngine(
            "http://test.local", "test-token", "android-1", store,
            server.client(HttpClient(server.engine())),
            batchSize = 2,
            pullLimit = 3,
        )
        for (i in 1..5) {
            store.enqueue(CanvasOp("p-$i", "nb-1", null, "noop", i.toLong(), "{}"))
        }
        val result = engine.syncOnce("nb-1")
        assertTrue(result.success, "sync failed: ${result.error}")
        assertEquals(5, result.pushed)
        // Push batches respect custom batchSize <= 200.
        assertEquals(listOf(2, 2, 1), server.pushBatches.map { it.size })
        assertEquals(5, result.pulled)
        assertEquals(5L, result.cursor)
        assertEquals(5L, store.getCursor("nb-1"))
        // Pull paginated with limit 3 (3 + 2).
        assertTrue(server.pullRequests.size >= 2)
        assertEquals(listOf(0L, 3L), server.pullRequests.take(2).map { it.second })
    }

    @Test
    fun repositoryLocalFirstFlowAndSync() = runTest {
        val store = newTestStore()
        val server = FakeOpsServer()
        val repo = CanvasRepository(
            baseUrl = "http://test.local",
            token = "test-token",
            deviceId = "android-1",
            store = store,
            client = server.client(HttpClient(server.engine())),
        )
        // Fake server has no tree endpoints -> repository falls back to local/op queue.
        val nb = repo.createNotebook("My Notebook")
        val section = repo.createSection(nb.id, "Section A")
        val page = repo.createPage(section.id, "Page 1")
        val obj = repo.saveObject(page.id, CanvasObject("o1", ObjectKind.STROKE, z = "1", payloadJson = """{"brush":"pen"}"""))
        assertNotNull(obj.revision.deviceId)
        val stored = repo.store.getPage(page.id)
        assertNotNull(stored)
        assertEquals(listOf("o1"), stored.objects.map { it.id })
        assertEquals("My Notebook", nb.title)
        // create* also enqueued ops in outbox (tree POST failed with 404 -> caught).
        assertTrue(store.pendingCount(nb.id) >= 4)

        val result = repo.sync(nb.id)
        assertTrue(result.success, "repository sync failed: ${result.error}")
        assertEquals(0L, store.pendingCount(nb.id))
        val syncedTree = store.listTree()
        assertEquals("My Notebook", syncedTree.single().title)
        assertEquals("o1", syncedTree.single().sections.single().pages.single().objects.single().id)
    }
}

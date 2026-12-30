package com.opennote.canvas

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.opennote.canvas.core.AssetsApi
import com.opennote.canvas.core.AssetRef
import com.opennote.canvas.core.CanvasClient
import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.CanvasOp
import com.opennote.canvas.core.CanvasPage
import com.opennote.canvas.core.CanvasRepository
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.OpPayloads
import com.opennote.canvas.core.OpType
import com.opennote.canvas.core.RectI
import com.opennote.canvas.core.Revision
import com.opennote.canvas.core.SyncProtocol
import com.opennote.canvas.core.effectivePreviewKind
import com.opennote.canvas.core.newId
import com.opennote.canvas.core.openAndroidStore
import com.opennote.canvas.core.sha256Hex
import com.opennote.canvas.core.sortObjectsByZ
import com.opennote.canvas.data.AssetStore
import com.opennote.canvas.data.ExportManager
import com.opennote.canvas.data.ExportOutcome
import com.opennote.canvas.data.InkCodec
import com.opennote.canvas.data.InkPoint
import com.opennote.canvas.data.ListPayload
import com.opennote.canvas.data.SessionStore
import com.opennote.canvas.data.ShapePayload
import com.opennote.canvas.data.StickyPayload
import com.opennote.canvas.data.StrokePayload
import com.opennote.canvas.data.TablePayload
import com.opennote.canvas.data.TextPayload
import com.opennote.canvas.data.defaultChecklist
import com.opennote.canvas.data.defaultList
import com.opennote.canvas.data.defaultTable
import com.opennote.canvas.data.guessMime
import com.opennote.canvas.data.normalized
import com.opennote.canvas.data.tableHeightOf
import com.opennote.canvas.data.tableWidthOf
import com.opennote.canvas.library.CloudLibraryState
import com.opennote.canvas.library.PdfNotebookImport
import com.opennote.canvas.library.RecentStore
import com.opennote.canvas.library.SharedPreferencesRecentPersistence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong

data class TextRequest(val x: Float, val y: Float, val kind: ObjectKind)

data class PdfImport(val file: File, val bytes: ByteArray, val mime: String, val pageCount: Int)

private const val EDITOR_POLL_MS = 30_000L
private const val ACTIVE_EDIT_QUIET_MS = 8_000L

private data class RenderedPdfPageFile(val file: File, val width: Int, val height: Int)

private data class RenderedPdfSet(val totalPages: Int, val pages: List<RenderedPdfPageFile>)

private data class SyncSummary(
    val ok: Boolean,
    val pushed: Int,
    val pulled: Int,
    val applied: Int,
    val cursor: Long,
    val error: String?,
)

/** Process-wide state holder: session, local store, repository facade and UI state. */
class AppState(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val io = Dispatchers.IO
    private val orderCounter = AtomicLong(0L)
    private val downloading: MutableSet<String> = Collections.synchronizedSet(HashSet())

    val session = SessionStore(appContext)
    val store = openAndroidStore(appContext, "canvas.db")
    val assets = AssetStore(appContext)
    val exporter = ExportManager(appContext, store, assets)
    var recentVersion by mutableStateOf(0L)
        private set
    val recentStore = RecentStore(
        persistence = SharedPreferencesRecentPersistence(appContext),
        onChanged = { recentVersion += 1L },
    )
    val cloudLibrary = CloudLibraryState(
        context = appContext,
        session = session,
        scope = scope,
        io = io,
        onUnauthorized = { handleLibraryUnauthorized() },
        recentStore = recentStore,
    )

    var repo: CanvasRepository? = null
        private set

    var paired by mutableStateOf(false)
        private set
    var baseUrl by mutableStateOf(SessionStore.DEFAULT_BASE_URL)
        private set
    var deviceId by mutableStateOf("")
        private set
    var deviceName by mutableStateOf("")
        private set
    var pairing by mutableStateOf(false)
        private set
    var pairError by mutableStateOf<String?>(null)
        private set

    var tree by mutableStateOf<List<CanvasNotebook>>(emptyList())
        private set
    var pendingCount by mutableStateOf(0L)
        private set
    var lastSyncAt by mutableStateOf(0L)
        private set
    var syncing by mutableStateOf(false)
        private set
    var syncStatus by mutableStateOf("Not synced yet")
        private set

    var message by mutableStateOf<String?>(null)
    var alertTitle by mutableStateOf<String?>(null)
    var alertBody by mutableStateOf<String?>(null)

    var openNotebookId by mutableStateOf<String?>(null)
        private set
    var openSectionId by mutableStateOf<String?>(null)
        private set
    var openPageId by mutableStateOf<String?>(null)
        private set
    var currentPage by mutableStateOf<CanvasPage?>(null)
        private set
    var selectedObjectId by mutableStateOf<String?>(null)
    var pendingText by mutableStateOf<TextRequest?>(null)
    var pendingPdf by mutableStateOf<PdfImport?>(null)
    var exporting by mutableStateOf(false)
        private set
    var pdfImporting by mutableStateOf(false)
        private set
    var pdfImportFileId by mutableStateOf<String?>(null)
        private set
    var pdfImportProgress by mutableStateOf<String?>(null)
        private set

    private var pollJob: Job? = null
    private var disposed = false
    private var foreground = true
    private var lastLocalEditAt = 0L

    init {
        loadSessionState()
        refreshLocal()
        if (paired) {
            setupRepo()
            startPolling()
            scope.launch {
                delay(150)
                syncNow()
            }
        }
    }

    private fun loadSessionState() {
        baseUrl = session.baseUrl
        deviceName = session.deviceName.ifBlank { "Android-${Build.MODEL}" }
        paired = session.paired
        deviceId = if (paired) session.deviceId else session.localDeviceId
        lastSyncAt = session.lastSyncAt
    }

    private fun setupRepo() {
        val token = session.token
        val serverDeviceId = session.deviceId
        repo = if (token.isNotBlank() && serverDeviceId.isNotBlank()) {
            CanvasRepository(
                baseUrl = session.baseUrl,
                token = token,
                deviceId = serverDeviceId,
                store = store,
                client = CanvasClient(session.baseUrl, token),
            )
        } else {
            null
        }
    }

    fun applyLaunchIntent(intent: Intent?) {
        intent ?: return
        val base = intent.getStringExtra("pair_base_url")
        val code = intent.getStringExtra("pair_code")
        if (!base.isNullOrBlank() && !code.isNullOrBlank() && !paired && !pairing) {
            val name = intent.getStringExtra("device_name") ?: "Android-${Build.MODEL}"
            pair(base, code, name)
        }
    }

    // ------------------------------------------------------------------ pairing

    fun pair(url: String, code: String, name: String) {
        if (pairing) return
        val normalizedUrl = url.trim().trimEnd('/').ifBlank { SessionStore.DEFAULT_BASE_URL }
        val normalizedCode = code.trim().uppercase()
        val finalName = name.trim().ifBlank { "Android-${Build.MODEL}" }
        if (normalizedCode.isBlank()) {
            pairError = "Pair code is required"
            return
        }
        pairing = true
        pairError = null
        scope.launch {
            val result = withContext(io) {
                runCatching {
                    val localId = session.localDeviceId
                    val anonClient = CanvasClient(normalizedUrl, "")
                    val pairResult = anonClient.pair(normalizedCode, localId, finalName)
                    if (pairResult.token.isBlank()) error("Server returned an empty token")
                    val resolvedDeviceId = pairResult.deviceId.ifBlank { localId }
                    val authed = CanvasClient(normalizedUrl, pairResult.token)
                    val remoteTree = authed.tree() // verifies bearer token / connectivity
                    Triple(pairResult, resolvedDeviceId, remoteTree)
                }
            }
            result.onSuccess { (pairResult, resolvedDeviceId, remoteTree) ->
                session.savePair(normalizedUrl, pairResult.token, resolvedDeviceId, finalName)
                cloudLibrary.reset()
                loadSessionState()
                setupRepo()
                mergeRemoteTree(remoteTree)
                startPolling()
                refreshLocal()
                pairing = false
                message = "Paired with $normalizedUrl (device ${resolvedDeviceId.take(8)})"
                syncNow()
            }.onFailure { t ->
                pairing = false
                pairError = t.message ?: t::class.simpleName ?: "Pairing failed"
            }
        }
    }

    fun unpair() {
        pollJob?.cancel()
        pollJob = null
        session.clearPair()
        repo = null
        paired = false
        cloudLibrary.reset()
        openPageId = null
        openNotebookId = null
        openSectionId = null
        currentPage = null
        selectedObjectId = null
        pendingText = null
        pendingPdf = null
        loadSessionState()
        syncStatus = "Not synced yet"
        refreshLocal()
        message = "Unpaired. Local data stays on this device."
    }

    private fun handleLibraryUnauthorized() {
        unpair()
        message = "Session expired (401). Please pair again. Local notes stay on this device."
    }

    fun refreshDeviceName() {
        deviceId = if (paired) session.deviceId else session.localDeviceId
    }

    // -------------------------------------------------------------------- sync

    private fun startPolling() {
        pollJob?.cancel()
        if (!foreground) {
            pollJob = null
            return
        }
        pollJob = scope.launch {
            while (isActive && !disposed) {
                val editing = openPageId != null
                delay(if (editing) EDITOR_POLL_MS else SyncProtocol.DEFAULT_POLL_MS)
                if (!foreground || !paired || repo == null || syncing) continue
                // Defer the network sync tick while the user is actively drawing/writing.
                if (editing && System.currentTimeMillis() - lastLocalEditAt < ACTIVE_EDIT_QUIET_MS) continue
                syncNow()
            }
        }
    }

    fun onResume() {
        foreground = true
        if (!paired) return
        refreshLocal()
        startPolling()
        if (!syncing) syncNow()
    }

    fun onPause() {
        foreground = false
        pollJob?.cancel()
        pollJob = null
    }

    fun syncNow(showMessage: Boolean = false) {
        val r = repo ?: return
        if (syncing) return
        syncing = true
        scope.launch {
            val summary = withContext(io) {
                runCatching {
                    val remote = r.client.tree()
                    mergeRemoteTree(remote)
                    uploadPendingAssets(r)
                    val results = r.syncAll()
                    SyncSummary(
                        ok = results.all { it.success },
                        pushed = results.sumOf { it.pushed },
                        pulled = results.sumOf { it.pulled },
                        applied = results.sumOf { it.applied },
                        cursor = results.maxOfOrNull { it.cursor } ?: 0L,
                        error = results.firstOrNull { !it.success }?.error,
                    )
                }.getOrElse {
                    SyncSummary(false, 0, 0, 0, 0, it.message ?: it::class.simpleName)
                }
            }
            if (summary.ok) {
                val now = System.currentTimeMillis()
                session.lastSyncAt = now
                lastSyncAt = now
                syncStatus = "Synced: pushed ${summary.pushed}, pulled ${summary.pulled}, seq ${summary.cursor}"
            } else {
                syncStatus = "Offline / sync failed: ${summary.error ?: "unknown"}"
            }
            if (openPageId != null && summary.applied == 0) {
                refreshEditorPage(localEdit = false)
            } else {
                refreshLocal()
            }
            if (showMessage) {
                message = if (summary.ok) {
                    "Sync OK: pushed ${summary.pushed}, pulled ${summary.pulled} (seq ${summary.cursor})"
                } else {
                    "Sync failed: ${summary.error ?: "unknown"}"
                }
            }
            syncing = false
        }
    }

    /** Adds server tree items that are not yet known locally; never clobbers local state. */
    private fun mergeRemoteTree(remote: List<CanvasNotebook>) {
        var added = false
        for (nb in remote) {
            if (!store.canvasExists(nb.id)) {
                store.upsertCanvas(nb.copy(sections = emptyList()))
                added = true
            }
            for (sec in nb.sections) {
                if (!store.sectionExists(sec.id)) {
                    store.upsertSection(sec.copy(pages = emptyList()))
                    added = true
                }
                for (page in sec.pages) {
                    if (!store.pageExists(page.id)) {
                        store.upsertPage(page.copy(objects = emptyList()), saveObjects = false)
                        added = true
                    }
                }
            }
        }
        if (added) store.invalidateClock()
    }

    private suspend fun uploadPendingAssets(r: CanvasRepository) {
        val already = session.uploadedAssets().toMutableSet()
        for (ref in store.listAssets()) {
            val sha = ref.sha256
            if (sha.isBlank() || sha in already) continue
            val f = assets.file(sha)
            if (!f.isFile || f.length() == 0L) continue
            runCatching {
                val bytes = f.readBytes()
                val mime = ref.mime.takeIf { it.isNotBlank() } ?: guessMime(bytes)
                AssetsApi.upload(r.client.baseUrl, r.client.token, bytes, mime)
            }.onSuccess {
                session.markAssetUploaded(sha)
                already.add(sha)
            }
        }
    }

    // -------------------------------------------------------------- local state

    fun refreshLocal() {
        val nextTree = runCatching { store.listTree() }.getOrDefault(emptyList())
        if (nextTree != tree) tree = nextTree
        val nextPending = runCatching { store.pendingCount() }.getOrDefault(0L)
        if (nextPending != pendingCount) pendingCount = nextPending
        lastSyncAt = session.lastSyncAt
        val pid = openPageId
        if (pid != null) {
            val page = runCatching { store.getPage(pid) }.getOrNull()
            if (page == null || page.deleted) {
                openPageId = null
                openNotebookId = null
                openSectionId = null
                currentPage = null
                selectedObjectId = null
            } else {
                val visible = page.copy(objects = sortObjectsByZ(page.objects.filter { !it.deleted }))
                if (visible != currentPage) currentPage = visible
                if (selectedObjectId != null && visible.objects.none { it.id == selectedObjectId }) {
                    selectedObjectId = null
                }
                val shas = buildList {
                    visible.backgroundAssetId?.let { add(it) }
                    visible.objects.forEach { o -> o.asset?.sha256?.let { add(it) } }
                }.distinct()
                for (sha in shas) ensureAsset(sha)
            }
        }
        if (paired) deviceId = session.deviceId
    }

    /**
     * Lightweight refresh after a local editor mutation: reloads only the open page and pending
     * count instead of materializing the entire notebook tree (critical for large free-canvas
     * pages where every stroke used to trigger a full DB scan + JSON decode).
     */
    private fun refreshEditorPage(localEdit: Boolean = true) {
        if (localEdit) lastLocalEditAt = System.currentTimeMillis()
        val nextPending = runCatching { store.pendingCount() }.getOrDefault(0L)
        if (nextPending != pendingCount) pendingCount = nextPending
        val pid = openPageId
        if (pid == null) {
            refreshLocal()
            return
        }
        val page = runCatching { store.getPage(pid) }.getOrNull()
        if (page == null || page.deleted) {
            openPageId = null
            openNotebookId = null
            openSectionId = null
            currentPage = null
            selectedObjectId = null
            return
        }
        val visible = page.copy(objects = sortObjectsByZ(page.objects.filter { !it.deleted }))
        if (visible != currentPage) currentPage = visible
        if (selectedObjectId != null && visible.objects.none { it.id == selectedObjectId }) {
            selectedObjectId = null
        }
        val shas = buildList {
            visible.backgroundAssetId?.let { add(it) }
            visible.objects.forEach { o -> o.asset?.sha256?.let { add(it) } }
        }.distinct()
        for (sha in shas) ensureAsset(sha)
        if (paired) deviceId = session.deviceId
    }

    private fun syncPendingCount() {
        val next = runCatching { store.pendingCount() }.getOrDefault(pendingCount)
        if (next != pendingCount) pendingCount = next
    }

    /**
     * In-memory editor update for a saved object: keeps the canvas responsive on large pages
     * without re-reading every block row from SQLite after each stroke/edit.
     */
    private fun applyLocalUpsert(saved: CanvasObject) {
        val page = currentPage ?: return
        val index = page.objects.indexOfFirst { it.id == saved.id }
        val next = if (index >= 0) {
            ArrayList(page.objects).also { it[index] = saved }
        } else {
            page.objects + saved
        }
        currentPage = page.copy(objects = next.filter { !it.deleted })
        lastLocalEditAt = System.currentTimeMillis()
        syncPendingCount()
        saved.asset?.sha256?.let { ensureAsset(it) }
        if (selectedObjectId != null && currentPage?.objects?.none { it.id == selectedObjectId } == true) {
            selectedObjectId = null
        }
    }

    private fun applyLocalDelete(objectId: String) {
        val page = currentPage ?: return
        currentPage = page.copy(objects = page.objects.filterNot { it.id == objectId })
        if (selectedObjectId == objectId) selectedObjectId = null
        lastLocalEditAt = System.currentTimeMillis()
        syncPendingCount()
    }

    private fun nextOrderKey(): String =
        System.currentTimeMillis().toString().padStart(13, '0') + "-" +
            orderCounter.incrementAndGet().toString().padStart(4, '0')

    private fun nextZ(page: CanvasPage): String {
        val max = page.objects.filter { !it.deleted }.mapNotNull { it.z.toDoubleOrNull() }.maxOrNull() ?: 0.0
        val next = max + 1.0
        return if (next == next.toLong().toDouble()) next.toLong().toString() else next.toString()
    }

    // ------------------------------------------------------------ library CRUD

    fun createNotebook(title: String) {
        val r = repo ?: return
        val t = title.trim().ifBlank { "Notebook ${tree.size + 1}" }
        scope.launch {
            val job = async(io) { runCatching { r.createNotebook(t) } }
            delay(80)
            refreshLocal()
            job.await()
            refreshLocal()
            message = "Notebook created"
        }
    }

    fun createSection(notebookId: String, title: String) {
        val r = repo ?: return
        val count = tree.firstOrNull { it.id == notebookId }?.sections?.size ?: 0
        val t = title.trim().ifBlank { "Section ${count + 1}" }
        scope.launch {
            val job = async(io) { runCatching { r.createSection(notebookId, t, orderKey = nextOrderKey()) } }
            delay(80)
            refreshLocal()
            job.await()
            refreshLocal()
            message = "Section created"
        }
    }

    fun createPage(notebookId: String, sectionId: String, title: String, open: Boolean = false) {
        val r = repo ?: return
        val nb = tree.firstOrNull { it.id == notebookId }
        val count = nb?.sections?.firstOrNull { it.id == sectionId }?.pages?.size ?: 0
        val t = title.trim().ifBlank { "Page ${count + 1}" }
        scope.launch {
            val job = async(io) { runCatching { r.createPage(sectionId = sectionId, title = t, orderKey = nextOrderKey(), canvasId = notebookId) } }
            delay(80)
            refreshLocal()
            val created = job.await().getOrNull()
            refreshLocal()
            if (open && created != null) openPage(notebookId, sectionId, created.id)
            message = "Page created"
        }
    }

    fun renameNotebook(id: String, title: String) {
        val r = repo ?: return
        val t = title.trim()
        if (t.isEmpty()) return
        scope.launch {
            withContext(io) { runCatching { r.renameNotebook(id, t) } }
            refreshLocal()
            message = "Notebook renamed"
        }
    }

    fun renameSection(notebookId: String, sectionId: String, title: String) {
        val r = repo ?: return
        val t = title.trim()
        if (t.isEmpty()) return
        runCatching { r.renameSection(notebookId, sectionId, t) }
        refreshLocal()
        scope.launch(io) { runCatching { r.client.updateSection(sectionId, title = t) } }
        message = "Section renamed"
    }

    fun renamePage(notebookId: String, pageId: String, title: String) {
        val r = repo ?: return
        val t = title.trim()
        if (t.isEmpty()) return
        runCatching { r.renamePage(notebookId, pageId, t) }
        refreshLocal()
        scope.launch(io) { runCatching { r.client.updatePage(pageId, title = t) } }
        message = "Page renamed"
    }

    fun deleteNotebook(id: String) {
        val r = repo ?: return
        scope.launch {
            withContext(io) { runCatching { r.deleteNotebook(id) } }
            if (openNotebookId == id) {
                openPageId = null
                openNotebookId = null
                openSectionId = null
                currentPage = null
            }
            refreshLocal()
            message = "Notebook deleted"
        }
    }

    fun deleteSection(notebookId: String, sectionId: String) {
        val r = repo ?: return
        val clock = r.syncEngine.nextClock(notebookId)
        r.syncEngine.enqueueLocalOp(
            CanvasOp(
                clientOpId = newId(),
                canvasId = notebookId,
                pageId = null,
                type = OpType.DELETE_SECTION,
                clock = clock,
                payloadJson = OpPayloads.deleteSection(sectionId, clock, r.deviceId),
            )
        )
        if (openSectionId == sectionId) {
            openPageId = null
            openSectionId = null
            openNotebookId = null
            currentPage = null
        }
        refreshLocal()
        scope.launch(io) { runCatching { r.client.deleteSection(sectionId) } }
        message = "Section deleted"
    }

    fun deletePage(notebookId: String, sectionId: String, pageId: String) {
        val r = repo ?: return
        val clock = r.syncEngine.nextClock(notebookId)
        r.syncEngine.enqueueLocalOp(
            CanvasOp(
                clientOpId = newId(),
                canvasId = notebookId,
                pageId = pageId,
                type = OpType.DELETE_PAGE,
                clock = clock,
                payloadJson = OpPayloads.deletePage(pageId, clock, r.deviceId),
            )
        )
        if (openPageId == pageId) {
            openPageId = null
            openNotebookId = null
            openSectionId = null
            currentPage = null
            selectedObjectId = null
        }
        refreshLocal()
        scope.launch(io) { runCatching { r.client.deletePage(pageId) } }
        message = "Page deleted"
    }

    // ------------------------------------------------------------------ editor

    fun openPage(notebookId: String, sectionId: String, pageId: String) {
        openNotebookId = notebookId
        openSectionId = sectionId
        openPageId = pageId
        selectedObjectId = null
        refreshLocal()
        val page = currentPage ?: return
        if (page.id != pageId) return
        val notebook = tree.firstOrNull { it.id == notebookId }
        val section = notebook?.sections?.firstOrNull { it.id == sectionId }
        val treePage = section?.pages?.firstOrNull { it.id == pageId }
        runCatching {
            recentStore.recordNoteOpen(
                notebookId = notebookId,
                sectionId = sectionId,
                pageId = pageId,
                notebookTitle = notebook?.title.orEmpty(),
                sectionTitle = section?.title.orEmpty(),
                pageTitle = treePage?.title ?: page.title,
            )
        }
    }

    fun closeEditor() {
        openPageId = null
        openNotebookId = null
        openSectionId = null
        currentPage = null
        selectedObjectId = null
        pendingText = null
        refreshLocal()
    }

    fun selectObject(id: String?) {
        selectedObjectId = id
    }

    fun addStroke(points: List<InkPoint>, color: Long, width: Float) {
        val page = currentPage ?: return
        val canvasId = openNotebookId ?: return
        val r = repo ?: return
        if (points.isEmpty()) return
        val xs = points.map { it.x }
        val ys = points.map { it.y }
        val minX = xs.min()
        val minY = ys.min()
        val maxX = xs.max()
        val maxY = ys.max()
        val pad = width + 2f
        val rect = RectI(
            x = (minX - pad).toLong(),
            y = (minY - pad).toLong(),
            w = ((maxX - minX) + pad * 2f).toLong().coerceAtLeast(1L),
            h = ((maxY - minY) + pad * 2f).toLong().coerceAtLeast(1L),
        )
        val payload = InkCodec.strokeToJson(StrokePayload(points = points, color = color, width = width))
        val obj = CanvasObject(
            id = newId(),
            kind = ObjectKind.STROKE,
            layerId = "ink",
            z = nextZ(page),
            rect = rect,
            payloadJson = payload,
            revision = Revision(),
        )
        applyLocalUpsert(r.saveObject(page.id, obj, canvasId))
    }

    fun addShape(x1: Float, y1: Float, x2: Float, y2: Float, shape: String, color: Long, width: Float) {
        val page = currentPage ?: return
        val canvasId = openNotebookId ?: return
        val r = repo ?: return
        val left = minOf(x1, x2)
        val top = minOf(y1, y2)
        val w = kotlin.math.abs(x2 - x1)
        val h = kotlin.math.abs(y2 - y1)
        if (w < 4f || h < 4f) return
        val direction = if ((x2 - x1) * (y2 - y1) < 0f) "trbl" else "tlbr"
        val payload = InkCodec.shapeToJson(
            ShapePayload(shape = shape, color = color, width = width, direction = direction),
        )
        val obj = CanvasObject(
            id = newId(),
            kind = ObjectKind.SHAPE,
            layerId = "shape",
            z = nextZ(page),
            rect = RectI(left.toLong(), top.toLong(), w.toLong().coerceAtLeast(1L), h.toLong().coerceAtLeast(1L)),
            payloadJson = payload,
            revision = Revision(),
        )
        applyLocalUpsert(r.saveObject(page.id, obj, canvasId))
    }

    fun confirmText(req: TextRequest, text: String, style: TextPayload = TextPayload()) {
        val page = currentPage ?: return
        val canvasId = openNotebookId ?: return
        val r = repo ?: return
        val content = text.trim()
        if (content.isEmpty()) return
        val obj = if (req.kind == ObjectKind.STICKY) {
            CanvasObject(
                id = newId(),
                kind = ObjectKind.STICKY,
                layerId = "sticky",
                z = nextZ(page),
                rect = RectI(req.x.toLong(), req.y.toLong(), 320L, 200L),
                payloadJson = InkCodec.stickyToJson(StickyPayload(text = content)),
                revision = Revision(),
            )
        } else {
            val lines = content.split('\n')
            val fontSize = style.fontSize.coerceIn(8f, 96f)
            val longest = lines.maxOf { it.length }.coerceAtLeast(4)
            val w = (longest * fontSize * 0.62f + 24f).coerceAtMost(900f)
            val h = lines.size * fontSize * 1.35f + 16f
            CanvasObject(
                id = newId(),
                kind = ObjectKind.TEXT,
                layerId = "text",
                z = nextZ(page),
                rect = RectI(req.x.toLong(), req.y.toLong(), w.toLong(), h.toLong()),
                payloadJson = InkCodec.textToJson(style.copy(text = content, fontSize = fontSize)),
                revision = Revision(),
            )
        }
        applyLocalUpsert(r.saveObject(page.id, obj, canvasId))
    }

    fun addTable(x: Float, y: Float) {
        val page = currentPage ?: return
        val canvasId = openNotebookId ?: return
        val r = repo ?: return
        val obj = defaultTable(x, y).copy(z = nextZ(page))
        val saved = r.saveObject(page.id, obj, canvasId)
        applyLocalUpsert(saved)
        selectObject(saved.id)
    }

    fun addList(x: Float, y: Float) {
        val page = currentPage ?: return
        val canvasId = openNotebookId ?: return
        val r = repo ?: return
        val obj = defaultList(x, y).copy(z = nextZ(page))
        val saved = r.saveObject(page.id, obj, canvasId)
        applyLocalUpsert(saved)
        selectObject(saved.id)
    }

    fun addChecklist(x: Float, y: Float) {
        val page = currentPage ?: return
        val canvasId = openNotebookId ?: return
        val r = repo ?: return
        val obj = defaultChecklist(x, y).copy(z = nextZ(page))
        val saved = r.saveObject(page.id, obj, canvasId)
        applyLocalUpsert(saved)
        selectObject(saved.id)
    }

    /** Moves an object by (dx, dy) world units with one new revision/clock and one put_block op. */
    fun moveObject(pageId: String, obj: CanvasObject, dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        val canvasId = openNotebookId ?: return
        val r = repo ?: return
        val clock = r.syncEngine.nextClock(canvasId)
        val rev = Revision(clock, r.deviceId)
        val movedRect = obj.rect?.let { it.copy(x = it.x + dx.roundToLong(), y = it.y + dy.roundToLong()) }
        val newObj = if (obj.kind == ObjectKind.STROKE) {
            val sp = InkCodec.strokeOf(obj.payloadJson)
            if (sp != null) {
                val points = sp.points.map { it.copy(x = it.x + dx, y = it.y + dy) }
                obj.copy(payloadJson = InkCodec.strokeToJson(sp.copy(points = points)), rect = movedRect, revision = rev)
            } else {
                obj.copy(rect = movedRect, revision = rev)
            }
        } else {
            obj.copy(rect = movedRect, revision = rev)
        }
        applyLocalUpsert(r.saveObject(pageId, newObj, canvasId))
    }

    fun updateTable(obj: CanvasObject, table: TablePayload) {
        val page = currentPage ?: return
        val canvasId = openNotebookId ?: return
        val r = repo ?: return
        val clock = r.syncEngine.nextClock(canvasId)
        val norm = table.normalized()
        val rect = (obj.rect ?: RectI()).copy(w = tableWidthOf(norm), h = tableHeightOf(norm))
        val newObj = obj.copy(
            payloadJson = InkCodec.tableToJson(norm),
            rect = rect,
            revision = Revision(clock, r.deviceId),
        )
        applyLocalUpsert(r.saveObject(page.id, newObj, canvasId))
    }

    fun updateList(obj: CanvasObject, list: ListPayload) {
        val page = currentPage ?: return
        val canvasId = openNotebookId ?: return
        val r = repo ?: return
        val clock = r.syncEngine.nextClock(canvasId)
        val norm = list.normalized()
        val newObj = obj.copy(
            payloadJson = InkCodec.listToJson(norm),
            revision = Revision(clock, r.deviceId),
        )
        applyLocalUpsert(r.saveObject(page.id, newObj, canvasId))
    }

    fun updateText(obj: CanvasObject, payload: TextPayload) {
        val page = currentPage ?: return
        val canvasId = openNotebookId ?: return
        val r = repo ?: return
        val clock = r.syncEngine.nextClock(canvasId)
        val newObj = obj.copy(
            payloadJson = InkCodec.textToJson(payload),
            revision = Revision(clock, r.deviceId),
        )
        applyLocalUpsert(r.saveObject(page.id, newObj, canvasId))
    }

    fun deleteObject(objectId: String) {
        val page = currentPage ?: return
        val canvasId = openNotebookId ?: return
        val r = repo ?: return
        val obj = page.objects.firstOrNull { it.id == objectId } ?: return
        r.deleteObject(page.id, obj, canvasId)
        applyLocalDelete(objectId)
    }

    // ------------------------------------------------------------------ assets

    fun ensureAsset(sha: String) {
        if (sha.isBlank()) return
        if (assets.exists(sha)) {
            if (assets.peek(sha) == null) {
                scope.launch { assets.ensureLoaded(sha) }
            }
            return
        }
        val r = repo ?: return
        if (!downloading.add(sha)) return
        scope.launch {
            val ok = withContext(io) {
                runCatching {
                    val bytes = r.client.assetDownload(sha)
                    assets.saveBytes(sha, bytes)
                    val existing = store.getAsset(sha)
                    val mime = existing?.mime?.takeIf { it.isNotBlank() } ?: guessMime(bytes)
                    val ref = (existing ?: AssetRef(sha256 = sha)).copy(sha256 = sha, mime = mime, size = bytes.size.toLong())
                    store.upsertAsset(ref, assets.file(sha).absolutePath)
                    true
                }.getOrDefault(false)
            }
            if (ok) {
                assets.ensureLoaded(sha)
            }
            downloading.remove(sha)
        }
    }

    private fun uploadAssetAsync(sha: String) {
        val r = repo ?: return
        scope.launch(io) {
            val uploaded = runCatching {
                if (sha in session.uploadedAssets()) return@runCatching true
                val f = assets.file(sha)
                if (!f.isFile) return@runCatching false
                val bytes = f.readBytes()
                val mime = store.getAsset(sha)?.mime?.takeIf { it.isNotBlank() } ?: guessMime(bytes)
                AssetsApi.upload(r.client.baseUrl, r.client.token, bytes, mime)
                session.markAssetUploaded(sha)
                true
            }.getOrDefault(false)
            if (uploaded) {
                withContext(Dispatchers.Main) { message = message ?: "Asset uploaded (${sha.take(8)})" }
            }
        }
    }

    fun insertImage(uri: Uri) {
        val page = currentPage ?: return
        val canvasId = openNotebookId ?: return
        scope.launch {
            val result = withContext(io) {
                runCatching {
                    val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Cannot read selected image")
                    val mime = appContext.contentResolver.getType(uri)?.takeIf { it.startsWith("image/") }
                        ?: guessMime(bytes, "image/*")
                    val sha = sha256Hex(bytes)
                    assets.saveBytes(sha, bytes)
                    val bmp = assets.loadSync(sha) ?: error("Unsupported image format")
                    val ref = AssetRef(
                        sha256 = sha,
                        mime = mime,
                        size = bytes.size.toLong(),
                        pixelWidth = bmp.width,
                        pixelHeight = bmp.height,
                    )
                    store.upsertAsset(ref, assets.file(sha).absolutePath)
                    Triple(ref, bmp, Pair(bmp.width.toFloat(), bmp.height.toFloat()))
                }
            }
            result.onSuccess { (ref, bmp, dims) ->
                val r = repo ?: return@onSuccess
                val cur = currentPage ?: page
                val maxW = 560f
                val k = minOf(1f, maxW / dims.first.coerceAtLeast(1f))
                val w = (dims.first * k).coerceAtLeast(40f)
                val h = (dims.second * k).coerceAtLeast(40f)
                val offset = 40L * (cur.objects.count { it.kind == ObjectKind.IMAGE } % 6)
                val obj = CanvasObject(
                    id = newId(),
                    kind = ObjectKind.IMAGE,
                    layerId = "media",
                    z = nextZ(cur),
                    rect = RectI(80L + offset, 80L + offset, w.toLong(), h.toLong()),
                    asset = ref,
                    payloadJson = """{"fit":"contain"}""",
                    revision = Revision(),
                )
                r.saveObject(cur.id, obj, canvasId)
                assets.putBitmap(ref.sha256, bmp)
                refreshLocal()
                uploadAssetAsync(ref.sha256)
                message = "Image inserted (${ref.pixelWidth}x${ref.pixelHeight})"
            }.onFailure { message = "Image insert failed: ${it.message}" }
        }
    }

    fun loadPdf(uri: Uri) {
        scope.launch {
            val result = withContext(io) {
                runCatching {
                    val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Cannot read selected PDF")
                    val tmp = File(appContext.cacheDir, "pdf-import-${System.currentTimeMillis()}.pdf")
                    tmp.writeBytes(bytes)
                    val pfd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
                    val renderer = PdfRenderer(pfd)
                    val count = try {
                        renderer.pageCount
                    } finally {
                        renderer.close()
                        pfd.close()
                    }
                    if (count <= 0) error("PDF has no pages")
                    PdfImport(file = tmp, bytes = bytes, mime = "application/pdf", pageCount = count)
                }
            }
            result.onSuccess { pendingPdf = it }.onFailure { message = "PDF open failed: ${it.message}" }
        }
    }

    fun confirmPdfImport(pageIndex: Int) {
        val pending = pendingPdf ?: return
        pendingPdf = null
        val page = currentPage ?: return
        val canvasId = openNotebookId ?: return
        scope.launch {
            val result = withContext(io) {
                runCatching {
                    val idx = pageIndex.coerceIn(0, pending.pageCount - 1)
                    val pfd = ParcelFileDescriptor.open(pending.file, ParcelFileDescriptor.MODE_READ_ONLY)
                    val renderer = PdfRenderer(pfd)
                    val rendered = try {
                        val p = renderer.openPage(idx)
                        try {
                            val targetW = 1190
                            val targetH = (targetW.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(android.graphics.Color.WHITE)
                            p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            bmp
                        } finally {
                            p.close()
                        }
                    } finally {
                        renderer.close()
                        pfd.close()
                    }
                    val baos = ByteArrayOutputStream()
                    rendered.compress(Bitmap.CompressFormat.PNG, 100, baos)
                    val png = baos.toByteArray()
                    val pngSha = sha256Hex(png)
                    assets.saveBytes(pngSha, png)
                    val pngRef = AssetRef(
                        sha256 = pngSha,
                        mime = "image/png",
                        size = png.size.toLong(),
                        pixelWidth = rendered.width,
                        pixelHeight = rendered.height,
                    )
                    store.upsertAsset(pngRef, assets.file(pngSha).absolutePath)

                    val pdfSha = sha256Hex(pending.bytes)
                    val pdfFile = assets.file(pdfSha)
                    if (!pdfFile.isFile || pdfFile.length() == 0L) pdfFile.writeBytes(pending.bytes)
                    store.upsertAsset(
                        AssetRef(sha256 = pdfSha, mime = "application/pdf", size = pending.bytes.size.toLong()),
                        pdfFile.absolutePath,
                    )
                    Triple(pngRef, rendered, pdfSha)
                }
            }
            result.onSuccess { (pngRef, bmp, pdfSha) ->
                val r = repo ?: return@onSuccess
                r.setPageBackground(canvasId, page.id, pngRef.sha256)
                assets.putBitmap(pngRef.sha256, bmp)
                refreshLocal()
                scope.launch(io) { runCatching { r.client.updatePage(page.id, backgroundAssetId = pngRef.sha256) } }
                uploadAssetAsync(pngRef.sha256)
                uploadAssetAsync(pdfSha)
                message = "PDF page ${pageIndex + 1}/${pending.pageCount} set as background"
            }.onFailure { message = "PDF import failed: ${it.message}" }
        }
    }

    // -------------------------------------------------- library PDF -> notebook

    /**
     * Downloads a Cloud Library PDF with the session token and imports it as an independent Canvas
     * notebook: one section "PDF" + one page per PDF page (up to [PdfNotebookImport.MAX_IMPORT_PAGES]),
     * each page rendered at 1190px wide as a PNG background asset. The PdfRenderer is opened once for
     * all pages; assets go into AssetStore/LocalStore and are uploaded via the existing asset queue.
     * The new notebook's first page is opened in the editor on success; failures clean up the
     * partially created notebook and never create an empty notebook for unreadable/0-page PDFs.
     */
    fun importLibraryPdfAsNotebook(file: LibraryFile) {
        if (pdfImporting) {
            message = "A PDF import is already in progress"
            return
        }
        if (!PdfNotebookImport.isPdfFile(file.name, file.ext, file.effectivePreviewKind)) {
            message = "Only PDF files can be opened as canvas notes"
            return
        }
        val r = repo
        if (r == null) {
            message = "Pair with a server before importing library PDFs"
            return
        }
        val displayName = file.name.ifBlank { file.originalName }
        pdfImporting = true
        pdfImportFileId = file.id
        pdfImportProgress = "Downloading PDF..."
        scope.launch {
            var tempDir: File? = null
            var createdNotebookId: String? = null
            val lastPct = AtomicInteger(-1)
            try {
                val pdf = withContext(io) {
                    cloudLibrary.preparePdfPreview(file) { written, total ->
                        if (total > 0L) {
                            val pct = ((written * 100L) / total).toInt().coerceIn(0, 100)
                            if (lastPct.getAndSet(pct) != pct) {
                                scope.launch { if (pdfImporting) pdfImportProgress = "Downloading PDF... $pct%" }
                            }
                        }
                    }
                }

                pdfImportProgress = "Rendering pages..."
                val baseMillis = System.currentTimeMillis()
                val orderSeq = orderCounter.incrementAndGet()
                val renderDir = File(appContext.cacheDir, "pdf-import-$baseMillis-$orderSeq")
                tempDir = renderDir
                val rendered = withContext(io) { renderPdfPagesToFiles(pdf, renderDir) }
                val totalPages = rendered.totalPages
                val pages = rendered.pages
                if (pages.isEmpty()) error("PDF has no pages")

                pdfImportProgress = "Creating notebook..."
                val existingTitles = tree.map { it.title.trim() }.toSet()
                val title = PdfNotebookImport.notebookTitle(displayName, existingTitles)
                val notebookId = newId()
                createdNotebookId = notebookId
                val nb = withContext(io) { r.createNotebook(title, id = notebookId) }
                refreshLocal()
                val sec = withContext(io) {
                    r.createSection(nb.id, PdfNotebookImport.SECTION_TITLE, orderKey = nextOrderKey())
                }
                refreshLocal()

                var firstPageId: String? = null
                var created = 0
                for ((index, pageFile) in pages.withIndex()) {
                    pdfImportProgress = "Importing page ${index + 1}/${pages.size}..."
                    val pngRef = withContext(io) {
                        val bytes = pageFile.file.readBytes()
                        val sha = sha256Hex(bytes)
                        assets.saveBytes(sha, bytes)
                        val ref = AssetRef(
                            sha256 = sha,
                            mime = "image/png",
                            size = bytes.size.toLong(),
                            pixelWidth = pageFile.width,
                            pixelHeight = pageFile.height,
                        )
                        store.upsertAsset(ref, assets.file(sha).absolutePath)
                        ref
                    }
                    runCatching { pageFile.file.delete() }
                    val createdPage = withContext(io) {
                        r.createPage(
                            sectionId = sec.id,
                            title = PdfNotebookImport.pageTitle(index + 1),
                            orderKey = PdfNotebookImport.orderKeyFor(baseMillis, orderSeq, index),
                            canvasId = nb.id,
                            width = pngRef.pixelWidth.toLong(),
                            height = pngRef.pixelHeight.toLong(),
                        )
                    }
                    r.setPageBackground(nb.id, createdPage.id, pngRef.sha256)
                    if (firstPageId == null) firstPageId = createdPage.id
                    created++
                }

                val first = firstPageId ?: error("No pages were imported")
                refreshLocal()
                openPage(nb.id, sec.id, first)
                message = PdfNotebookImport.resultMessage(created, totalPages)
                // Existing sync path uploads pending assets sequentially (uploadPendingAssets) and
                // pushes the create/set_background outbox ops; polling retries if a sync is running.
                if (paired && !syncing) syncNow()
            } catch (e: CancellationException) {
                cleanupFailedImport(createdNotebookId)
                throw e
            } catch (t: Throwable) {
                cleanupFailedImport(createdNotebookId)
                runCatching { refreshLocal() }
                if (paired) {
                    message = "PDF import failed: ${t.message ?: t::class.simpleName ?: "unknown error"}"
                }
            } finally {
                pdfImporting = false
                pdfImportFileId = null
                pdfImportProgress = null
                tempDir?.let { d ->
                    runCatching { d.listFiles()?.forEach { it.delete() } }
                    runCatching { d.delete() }
                }
            }
        }
    }

    private suspend fun cleanupFailedImport(notebookId: String?) {
        val id = notebookId ?: return
        withContext(NonCancellable + io) {
            runCatching { repo?.deleteNotebook(id) }
        }
    }

    /** Opens the PDF once with PdfRenderer and writes each page as a PNG file (bounded memory). */
    private fun renderPdfPagesToFiles(pdf: File, outDir: File): RenderedPdfSet {
        val pfd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(pfd)
        } catch (t: Throwable) {
            runCatching { pfd.close() }
            throw t
        }
        try {
            val total = renderer.pageCount
            if (total <= 0) error("PDF has no pages")
            val count = PdfNotebookImport.importPageCount(total)
            if (count <= 0) error("PDF has no pages")
            if (!outDir.exists() && !outDir.mkdirs()) error("Cannot prepare PDF import cache")
            val pages = ArrayList<RenderedPdfPageFile>(count)
            for (i in 0 until count) {
                val page = renderer.openPage(i)
                try {
                    val (w, h) = PdfNotebookImport.renderDimensions(page.width, page.height)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    try {
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val dest = File(outDir, "page-${i + 1}.png")
                        FileOutputStream(dest).use { out ->
                            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                                error("Failed to encode page ${i + 1}")
                            }
                        }
                        pages.add(RenderedPdfPageFile(dest, w, h))
                    } finally {
                        bmp.recycle()
                    }
                } finally {
                    runCatching { page.close() }
                }
            }
            return RenderedPdfSet(total, pages)
        } finally {
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }

    // ------------------------------------------------------------ export/import

    fun exportZip() {
        if (exporting) return
        exporting = true
        scope.launch {
            val res = runCatching { exporter.exportZip() }
            exporting = false
            res.onSuccess { out ->
                alertTitle = "Export ZIP (SPEC-001)"
                alertBody = describeOutcome(out)
                message = "Exported ZIP: ${out.primaryPath}"
            }.onFailure {
                alertTitle = "Export ZIP failed"
                alertBody = it.message ?: "Unknown error"
                message = "Export failed: ${it.message}"
            }
        }
    }

    fun exportPdf() {
        if (exporting) return
        exporting = true
        scope.launch {
            val res = runCatching { exporter.exportPdf() }
            exporting = false
            res.onSuccess { out ->
                alertTitle = "Export PDF"
                alertBody = describeOutcome(out)
                message = "Exported PDF: ${out.primaryPath}"
            }.onFailure {
                alertTitle = "Export PDF failed"
                alertBody = it.message ?: "Unknown error"
                message = "Export failed: ${it.message}"
            }
        }
    }

    private fun describeOutcome(out: ExportOutcome): String = buildString {
        appendLine("Saved: ${out.primaryPath}")
        appendLine("Downloads: ${out.downloadPath ?: "(not permitted; file kept in app storage)"}")
        appendLine()
        append(out.detail)
    }

    fun importZip(uri: Uri) {
        if (exporting) return
        exporting = true
        scope.launch {
            val res = runCatching { exporter.importZip(uri) }
            exporting = false
            res.onSuccess { detail ->
                refreshLocal()
                alertTitle = "Import complete"
                alertBody = detail
                message = "Import complete"
            }.onFailure {
                alertTitle = "Import failed"
                alertBody = it.message ?: "Unknown error"
                message = "Import failed: ${it.message}"
            }
        }
    }

    fun consumeMessage() {
        message = null
    }

    fun dismissAlert() {
        alertTitle = null
        alertBody = null
    }

    fun dispose() {
        disposed = true
        pollJob?.cancel()
        scope.cancel()
    }
}

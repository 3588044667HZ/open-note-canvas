import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.opennote.canvas.core.AssetRef
import com.opennote.canvas.core.AuthApi
import com.opennote.canvas.core.CanvasClient
import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.CanvasPage
import com.opennote.canvas.core.CanvasRepository
import com.opennote.canvas.core.createJvmDriver
import com.opennote.canvas.core.CanvasSection
import com.opennote.canvas.core.LocalStore
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.OpPayloads
import com.opennote.canvas.core.OpType
import com.opennote.canvas.core.RectI
import com.opennote.canvas.core.Revision
import com.opennote.canvas.core.SyncEngine
import com.opennote.canvas.core.SyncProtocol
import com.opennote.canvas.core.TreeApi
import com.opennote.canvas.core.newId
import com.opennote.canvas.core.toJson
import app.cash.sqldelight.db.SqlDriver
import data.ActivityStore
import data.AssetManager
import data.CloudLibraryController
import data.ExportZipResult
import data.ImportZipResult
import data.ImagePayload
import data.LibraryTransfer
import data.MAX_PDF_IMPORT_PAGES
import data.PDF_IMPORT_SECTION_TITLE
import data.PdfExport
import data.PdfImportProgress
import data.PdfNotebookImportResult
import data.PdfPageLink
import data.PdfUtil
import data.pdfImportPlan
import data.pdfImportSuccessMessage
import data.pdfNotebookTitle
import data.pdfPageOrderKey
import data.pdfPageTitle
import data.pdfPageWorldSize
import data.pdfSectionOrderKey
import data.ServerExtras
import data.TreeMerger
import data.TreeReconciler
import data.guessMime
import data.mimeFromExtension
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

data class SyncStatus(
    val syncing: Boolean = false,
    val lastSyncAt: Long? = null,
    val summary: String = "Not synced yet",
    val error: String? = null,
    val pushed: Int = 0,
    val pulled: Int = 0,
    val applied: Int = 0,
    val cursor: Long = 0L,
    val online: Boolean? = null,
)

private data class SyncOutcome(
    val tree: List<CanvasNotebook>,
    val pending: Long,
    val pushed: Int,
    val pulled: Int,
    val applied: Int,
    val cursor: Long,
    val error: String?,
)

class AppController(val paths: AppPaths) {
    val configStore = ConfigStore(paths.configFile)

    var config by mutableStateOf(configStore.load())
        private set
    var tree by mutableStateOf<List<CanvasNotebook>>(emptyList())
        private set
    var status by mutableStateOf(SyncStatus())
        private set
    var outboxPending by mutableStateOf(0L)
        private set
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set

    val paired: Boolean get() = config.token.isNotBlank()

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val driver: SqlDriver
    val store: LocalStore
    val assets: AssetManager
    val activityStore: ActivityStore
    private val cloudLibraryDelegate = lazy { CloudLibraryController(this) }
    val cloudLibrary: CloudLibraryController by cloudLibraryDelegate

    private var repo: CanvasRepository? = null
    private var pollJob: Job? = null
    private val syncMutex = Mutex()

    init {
        paths.ensure()
        activityStore = ActivityStore(paths.activityFile)
        driver = createJvmDriver(paths.dbFile.absolutePath)
        store = LocalStore(driver)
        assets = AssetManager(paths, store) { config }
        rebind()
        tree = store.listTree()
        outboxPending = store.pendingCount()
        startPolling()
    }

    private fun rebind() {
        val token = config.token
        repo = if (token.isNotBlank()) {
            val base = normalizeUrl(config.serverUrl)
            val client = CanvasClient(base, token)
            val engine = SyncEngine(base, token, config.deviceId, store, client)
            CanvasRepository(store, engine)
        } else {
            null
        }
    }

    private fun normalizeUrl(url: String): String = url.trim().trimEnd('/')

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                delay(SyncProtocol.DEFAULT_POLL_MS)
                if (paired && !status.syncing && !busy) {
                    runCatching { syncNow() }
                }
            }
        }
    }

    // ------------------------------------------------------------------ pairing

    /** Pairs with the server, persists config and validates via ping. Returns an error message or null. */
    suspend fun pair(serverUrl: String, code: String, deviceName: String): String? {
        val base = normalizeUrl(serverUrl)
        if (base.isEmpty()) return "Server URL is required"
        if (code.isBlank()) return "Pair code is required"
        busy = true
        try {
            val deviceId = config.deviceId.ifBlank { "desktop-${newId().take(13)}" }
            val name = deviceName.trim().ifBlank { ConfigStore.defaultDeviceName() }
            val result = withContext(Dispatchers.IO) {
                runCatching { AuthApi.pair(base, code.trim(), deviceId, name) }
            }.getOrElse { return "Pairing failed: ${it.message ?: it.javaClass.simpleName}" }
            if (result.token.isBlank()) return "Pairing failed: server returned no token"
            val newCfg = DesktopConfig(
                serverUrl = base,
                token = result.token,
                deviceId = result.deviceId.ifBlank { deviceId },
                deviceName = name,
            )
            config = newCfg
            configStore.save(newCfg)
            rebind()
            val pingError = withContext(Dispatchers.IO) {
                runCatching { ServerExtras.ping(base, result.token) }
                    .exceptionOrNull()
                    ?.let { "Ping failed: ${it.message ?: it.javaClass.simpleName}" }
            }
            reloadFromStore()
            if (pingError != null) {
                status = status.copy(error = pingError, online = false)
                message = pingError
                return pingError
            }
            status = status.copy(error = null, online = true, summary = "Paired with server")
            syncNow()
            return null
        } finally {
            busy = false
        }
    }

    suspend fun validateConnection(): Boolean {
        val cfg = config
        if (cfg.token.isBlank()) return false
        val error = withContext(Dispatchers.IO) {
            runCatching { ServerExtras.ping(normalizeUrl(cfg.serverUrl), cfg.token) }
                .exceptionOrNull()
                ?.let { it.message ?: it.javaClass.simpleName }
        }
        return if (error == null) {
            status = status.copy(online = true, error = null)
            message = "Server connection OK"
            true
        } else {
            status = status.copy(online = false, error = "Ping failed: $error")
            message = "Ping failed: $error"
            false
        }
    }

    suspend fun unpair() {
        val cfg = config
        if (cfg.token.isNotBlank() && cfg.deviceId.isNotBlank()) {
            withContext(Dispatchers.IO) {
                runCatching { ServerExtras.revokeDevice(normalizeUrl(cfg.serverUrl), cfg.token, cfg.deviceId) }
            }
        }
        val next = cfg.copy(token = "")
        config = next
        configStore.save(next)
        rebind()
        status = SyncStatus(summary = if (next.token.isBlank()) "Unpaired (local library kept)" else "")
        message = "Unpaired. Local library is kept on this device."
    }

    // --------------------------------------------------------------------- sync

    suspend fun syncNow() {
        if (!paired) return
        val r = repo ?: return
        val base = normalizeUrl(config.serverUrl)
        val token = config.token
        syncMutex.withLock {
            status = status.copy(syncing = true)
            val outcome = try {
                withContext(Dispatchers.IO) {
                    var pushed = 0
                    var pulled = 0
                    var applied = 0
                    var cursor = 0L
                    var err: String? = null
                    val remote = try {
                        r.client.tree()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        err = e.message ?: e.javaClass.simpleName
                        null
                    }
                    if (remote != null) {
                        runCatching { TreeMerger.mergeMissing(store, remote) }
                        runCatching { TreeReconciler.reconcile(store, base, token, remote) }
                    }
                    val notebooks = r.localTree()
                    for (nb in notebooks) {
                        val one = r.sync(nb.id)
                        pushed += one.pushed
                        pulled += one.pulled
                        applied += one.applied
                        if (one.cursor > cursor) cursor = one.cursor
                        if (!one.success) err = one.error ?: "sync failed"
                    }
                    SyncOutcome(r.localTree(), store.pendingCount(), pushed, pulled, applied, cursor, err)
                }
            } catch (e: CancellationException) {
                status = status.copy(syncing = false)
                throw e
            }
            tree = outcome.tree
            outboxPending = outcome.pending
            status = SyncStatus(
                syncing = false,
                lastSyncAt = System.currentTimeMillis(),
                summary = if (outcome.error == null) {
                    "pushed ${outcome.pushed}, pulled ${outcome.pulled}, applied ${outcome.applied}, cursor ${outcome.cursor}"
                } else {
                    "offline / error (cursor ${outcome.cursor})"
                },
                error = outcome.error,
                pushed = outcome.pushed,
                pulled = outcome.pulled,
                applied = outcome.applied,
                cursor = outcome.cursor,
                online = outcome.error == null,
            )
        }
    }

    suspend fun reloadFromStore() {
        val (t, p) = withContext(Dispatchers.IO) { store.listTree() to store.pendingCount() }
        tree = t
        outboxPending = p
    }

    private fun reloadSync() {
        tree = store.listTree()
        outboxPending = store.pendingCount()
    }

    // ------------------------------------------------------------------ library

    /**
     * Next strictly-monotonic clock: considers both materialized revisions and pending outbox ops.
     * Needed because core's create* helpers overwrite the local row revision with the server's
     * (clock-less) response, which could otherwise make a follow-up rename/delete op tie with the
     * create op clock and lose LWW on other devices.
     */
    private fun nextSafeClock(r: CanvasRepository, canvasId: String? = null): Long {
        val scoped = canvasId?.takeIf { it.isNotBlank() }
        val stateClock = r.store.materialize(scoped).maxClock()
        val pendingClock = r.store.pendingOps(scoped, 1_000_000).maxOfOrNull { it.clock } ?: 0L
        return maxOf(stateClock, pendingClock) + 1L
    }

    private fun repairNotebookRevision(r: CanvasRepository, id: String) {
        val cur = r.store.getCanvas(id) ?: return
        if (cur.revision.clock <= 0L) {
            r.store.upsertCanvas(cur.copy(revision = Revision(nextSafeClock(r), config.deviceId)))
        }
    }

    private fun repairSectionRevision(r: CanvasRepository, canvasId: String, id: String) {
        val cur = r.store.materialize(canvasId).section(id) ?: return
        if (cur.revision.clock <= 0L) {
            r.store.upsertSection(cur.copy(revision = Revision(nextSafeClock(r, canvasId), config.deviceId)))
        }
    }

    private fun repairPageRevision(r: CanvasRepository, canvasId: String, id: String) {
        val cur = r.store.getPage(id) ?: return
        if (cur.revision.clock <= 0L) {
            r.store.upsertPage(cur.copy(revision = Revision(nextSafeClock(r, canvasId), config.deviceId)), saveObjects = false)
        }
    }

    suspend fun createNotebook(title: String) {
        val r = repo ?: return
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val created = r.createNotebook(title.trim().ifBlank { "Notebook" })
                repairNotebookRevision(r, created.id)
            }
        }
        res.exceptionOrNull()?.let { message = "Create notebook failed: ${it.message}" }
        reloadFromStore()
    }

    suspend fun renameNotebook(id: String, title: String) {
        val r = repo ?: return
        val clean = title.trim().ifBlank { "Notebook" }
        val cfg = config
        val res = withContext(Dispatchers.IO) {
            runCatching {
                r.renameNotebook(id, clean)
                runCatching { ServerExtras.updateCanvas(normalizeUrl(cfg.serverUrl), cfg.token, id, clean) }
            }
        }
        res.exceptionOrNull()?.let { message = "Rename failed: ${it.message}" }
        reloadFromStore()
    }

    suspend fun deleteNotebook(id: String) {
        val r = repo ?: return
        val cfg = config
        val res = withContext(Dispatchers.IO) {
            runCatching {
                r.deleteNotebook(id)
                runCatching { ServerExtras.deleteCanvas(normalizeUrl(cfg.serverUrl), cfg.token, id) }
            }
        }
        res.exceptionOrNull()?.let { message = "Delete failed: ${it.message}" }
        reloadFromStore()
    }

    suspend fun createSection(canvasId: String, title: String) {
        val r = repo ?: return
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val created = r.createSection(canvasId, title.trim().ifBlank { "Section" })
                repairSectionRevision(r, canvasId, created.id)
            }
        }
        res.exceptionOrNull()?.let { message = "Create section failed: ${it.message}" }
        reloadFromStore()
    }

    suspend fun renameSection(canvasId: String, sectionId: String, title: String) {
        val r = repo ?: return
        val clean = title.trim().ifBlank { "Section" }
        val cfg = config
        val res = withContext(Dispatchers.IO) {
            runCatching {
                r.renameSection(canvasId, sectionId, clean)
                runCatching { TreeApi.updateSection(normalizeUrl(cfg.serverUrl), cfg.token, sectionId, clean) }
            }
        }
        res.exceptionOrNull()?.let { message = "Rename failed: ${it.message}" }
        reloadFromStore()
    }

    suspend fun deleteSection(canvasId: String, sectionId: String) {
        val r = repo ?: return
        val cfg = config
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val clock = r.syncEngine.nextClock(canvasId)
                r.syncEngine.enqueueLocalOp(
                    canvasId = canvasId,
                    pageId = null,
                    type = OpType.DELETE_SECTION,
                    payloadJson = OpPayloads.deleteSection(sectionId, clock, cfg.deviceId),
                )
                runCatching { TreeApi.deleteSection(normalizeUrl(cfg.serverUrl), cfg.token, sectionId) }
            }
        }
        res.exceptionOrNull()?.let { message = "Delete failed: ${it.message}" }
        reloadFromStore()
    }

    suspend fun createPage(canvasId: String, sectionId: String, title: String): CanvasPage? {
        val r = repo ?: return null
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val created = r.createPage(sectionId = sectionId, title = title.trim().ifBlank { "Page" }, canvasId = canvasId)
                repairPageRevision(r, canvasId, created.id)
                r.store.getPage(created.id) ?: created
            }
        }
        res.exceptionOrNull()?.let { message = "Create page failed: ${it.message}" }
        reloadFromStore()
        return res.getOrNull()
    }

    suspend fun renamePage(canvasId: String, pageId: String, title: String) {
        val r = repo ?: return
        val clean = title.trim().ifBlank { "Page" }
        val cfg = config
        val res = withContext(Dispatchers.IO) {
            runCatching {
                r.renamePage(canvasId, pageId, clean)
                runCatching { TreeApi.updatePage(normalizeUrl(cfg.serverUrl), cfg.token, pageId, title = clean) }
            }
        }
        res.exceptionOrNull()?.let { message = "Rename failed: ${it.message}" }
        reloadFromStore()
    }

    suspend fun deletePage(canvasId: String, pageId: String) {
        val r = repo ?: return
        val cfg = config
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val clock = r.syncEngine.nextClock(canvasId)
                r.syncEngine.enqueueLocalOp(
                    canvasId = canvasId,
                    pageId = pageId,
                    type = OpType.DELETE_PAGE,
                    payloadJson = OpPayloads.deletePage(pageId, clock, cfg.deviceId),
                )
                runCatching { TreeApi.deletePage(normalizeUrl(cfg.serverUrl), cfg.token, pageId) }
            }
        }
        res.exceptionOrNull()?.let { message = "Delete failed: ${it.message}" }
        assets.removeLink(pageId)
        reloadFromStore()
    }

    // ------------------------------------------------------------------ objects

    fun saveObject(canvasId: String, pageId: String, obj: CanvasObject) {
        val r = repo ?: return
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { r.saveObject(pageId, obj, canvasId) } }
            res.exceptionOrNull()?.let { message = "Save failed: ${it.message}" }
            reloadFromStore()
        }
    }

    fun saveObjectNow(canvasId: String, pageId: String, obj: CanvasObject): CanvasObject? {
        val r = repo ?: return null
        val res = runCatching { r.saveObject(pageId, obj, canvasId) }
        res.exceptionOrNull()?.let { message = "Save failed: ${it.message}" }
        reloadSync()
        return res.getOrNull()
    }

    fun deleteObject(canvasId: String, pageId: String, obj: CanvasObject) {
        val r = repo ?: return
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { r.deleteObject(pageId, obj, canvasId) } }
            res.exceptionOrNull()?.let { message = "Delete failed: ${it.message}" }
            reloadFromStore()
        }
    }

    // ------------------------------------------------------------------- assets

    suspend fun importImageAsset(file: File): AssetRef? {
        val bytes = withContext(Dispatchers.IO) { runCatching { file.readBytes() } }.getOrNull()
        if (bytes == null) {
            message = "Cannot read image: ${file.name}"
            return null
        }
        val mime = guessMime(file.name, bytes).let { if (it == "application/octet-stream") mimeFromExtension(file.name) else it }
        val ref = withContext(Dispatchers.IO) { runCatching { assets.importImage(bytes, mime, file.name) } }
            .onFailure { message = "Image import failed: ${it.message}" }
            .getOrNull() ?: return null
        return ref
    }

    suspend fun insertImageObject(canvasId: String, pageId: String, file: File, centerWorld: Pair<Double, Double>? = null): CanvasObject? {
        val r = repo ?: return null
        val ref = importImageAsset(file) ?: return null
        val pxW = ref.pixelWidth.takeIf { it > 0 } ?: 400
        val pxH = ref.pixelHeight.takeIf { it > 0 } ?: 300
        val w = pxW.toDouble().coerceIn(80.0, 560.0)
        val h = w * pxH / pxW
        val cx = centerWorld?.first ?: 140.0
        val cy = centerWorld?.second ?: 140.0
        val rect = RectI(
            x = (cx - w / 2).toLong(),
            y = (cy - h / 2).toLong(),
            w = w.toLong().coerceAtLeast(1L),
            h = h.toLong().coerceAtLeast(1L),
        )
        val payload = ImagePayload(name = file.name, mime = ref.mime, assetSha256 = ref.sha256).toJson()
        val obj = CanvasObject(
            id = newId(),
            kind = ObjectKind.IMAGE,
            layerId = "assets",
            z = nextZ(canvasId, pageId),
            rect = rect,
            asset = ref,
            payloadJson = payload,
            revision = Revision(),
        )
        val res = withContext(Dispatchers.IO) { runCatching { r.saveObject(pageId, obj, canvasId) } }
        res.exceptionOrNull()?.let { message = "Insert image failed: ${it.message}" }
        reloadFromStore()
        return res.getOrNull()
    }

    suspend fun importPdfBackground(canvasId: String, pageId: String, file: File): Boolean {
        val r = repo ?: return false
        val cfg = config
        val bytes = withContext(Dispatchers.IO) { runCatching { file.readBytes() } }.getOrNull()
        if (bytes == null) {
            message = "Cannot read PDF: ${file.name}"
            return false
        }
        val result = withContext(Dispatchers.IO) { runCatching { assets.importPdf(bytes, file.name) } }
            .onFailure { message = "PDF import failed: ${it.message}" }
            .getOrNull() ?: return false
        withContext(Dispatchers.IO) {
            runCatching {
                r.setPageBackground(canvasId, pageId, result.pngRef.sha256)
                runCatching { ServerExtras.updatePageBackground(normalizeUrl(cfg.serverUrl), cfg.token, pageId, result.pngRef.sha256) }
            }
        }
        assets.setLink(
            pageId,
            PdfPageLink(
                pdfSha = result.pdfSha,
                pageIndex = result.pageIndex,
                pageCount = result.pageCount,
                pngSha = result.pngRef.sha256,
                name = file.name,
            ),
        )
        reloadFromStore()
        message = "PDF imported as page background (${result.pageCount} page(s), ${result.pngRef.pixelWidth}x${result.pngRef.pixelHeight})"
        return true
    }

    suspend fun changePdfPage(canvasId: String, pageId: String, newIndex: Int): Boolean {
        val r = repo ?: return false
        val cfg = config
        val link = assets.linkFor(pageId) ?: return false
        val idx = newIndex.coerceIn(0, (link.pageCount - 1).coerceAtLeast(0))
        if (idx == link.pageIndex) return true
        val pngRef = withContext(Dispatchers.IO) { runCatching { assets.renderPdfPage(link.pdfSha, idx) }.getOrNull() } ?: run {
            message = "Could not render PDF page ${idx + 1}"
            return false
        }
        withContext(Dispatchers.IO) {
            runCatching {
                r.setPageBackground(canvasId, pageId, pngRef.sha256)
                runCatching { ServerExtras.updatePageBackground(normalizeUrl(cfg.serverUrl), cfg.token, pageId, pngRef.sha256) }
            }
        }
        assets.setLink(pageId, link.copy(pageIndex = idx, pngSha = pngRef.sha256))
        reloadFromStore()
        return true
    }

    suspend fun clearPageBackground(canvasId: String, pageId: String) {
        val r = repo ?: return
        val cfg = config
        withContext(Dispatchers.IO) {
            runCatching {
                r.setPageBackground(canvasId, pageId, null)
                runCatching { ServerExtras.updatePageBackground(normalizeUrl(cfg.serverUrl), cfg.token, pageId, null) }
            }
        }
        assets.removeLink(pageId)
        reloadFromStore()
    }

    /**
     * Imports PDF bytes as a new local Canvas notebook: one section "PDF" and one page per PDF page
     * (first [maxPages] pages at most), each with the rendered page PNG as background asset.
     * Returns a failure result (and creates nothing) for empty/corrupt/zero-page PDFs.
     */
    suspend fun importPdfAsNotebook(
        pdfBytes: ByteArray,
        fileName: String,
        maxPages: Int = MAX_PDF_IMPORT_PAGES,
        onProgress: (PdfImportProgress) -> Unit = {},
    ): PdfNotebookImportResult {
        val displayName = fileName.trim().ifBlank { "document.pdf" }
        fun failed(msg: String, total: Int = 0) = PdfNotebookImportResult(
            ok = false,
            title = pdfNotebookTitle(displayName),
            totalPages = total,
            message = msg,
            error = msg,
        )
        if (pdfBytes.isEmpty()) return failed("PDF is empty: $displayName")
        val r = repo ?: return failed("Pair this device before importing Cloud Library PDFs as canvas notes.")
        val cfg = config
        val outcome = withContext(Dispatchers.IO) {
            val total = runCatching { PdfUtil.pageCount(pdfBytes) }.getOrElse { e ->
                return@withContext failed("Could not read PDF \"$displayName\": ${e.message ?: e.javaClass.simpleName}")
            }
            val plan = pdfImportPlan(total, maxPages)
            if (plan.importPages <= 0) {
                return@withContext failed(
                    if (total <= 0) "PDF \"$displayName\" has no pages" else "PDF import limit is 0 pages",
                    total,
                )
            }
            val title = pdfNotebookTitle(displayName)
            onProgress(PdfImportProgress("Importing PDF…", 0, plan.importPages))
            val imported = runCatching { assets.importPdf(pdfBytes, displayName) }.getOrElse { e ->
                return@withContext failed(
                    "Could not import PDF \"$displayName\": ${e.message ?: e.javaClass.simpleName}",
                    total,
                )
            }
            val pngRefs = ArrayList<AssetRef>(plan.importPages)
            pngRefs.add(imported.pngRef)
            onProgress(PdfImportProgress("Rendering PDF pages…", 1, plan.importPages))
            for (i in 1 until plan.importPages) {
                val ref = assets.renderPdfPage(imported.pdfSha, i)
                    ?: return@withContext failed("Could not render PDF page ${i + 1} of \"$displayName\"", total)
                pngRefs.add(ref)
                onProgress(PdfImportProgress("Rendering PDF pages…", i + 1, plan.importPages))
            }
            var notebookId: String? = null
            try {
                val nb = r.createNotebook(title)
                notebookId = nb.id
                repairNotebookRevision(r, nb.id)
                val sec = r.createSection(nb.id, PDF_IMPORT_SECTION_TITLE, orderKey = pdfSectionOrderKey())
                repairSectionRevision(r, nb.id, sec.id)
                val pageIds = ArrayList<String>(pngRefs.size)
                val backgroundShas = ArrayList<String>(pngRefs.size)
                for ((i, ref) in pngRefs.withIndex()) {
                    val (w, h) = pdfPageWorldSize(ref.pixelWidth, ref.pixelHeight)
                    val pg = r.createPage(
                        sectionId = sec.id,
                        title = pdfPageTitle(i),
                        orderKey = pdfPageOrderKey(i),
                        canvasId = nb.id,
                        width = w,
                        height = h,
                    )
                    repairPageRevision(r, nb.id, pg.id)
                    r.setPageBackground(nb.id, pg.id, ref.sha256)
                    runCatching { ServerExtras.updatePageBackground(normalizeUrl(cfg.serverUrl), cfg.token, pg.id, ref.sha256) }
                    pageIds.add(pg.id)
                    backgroundShas.add(ref.sha256)
                }
                onProgress(PdfImportProgress("Finalizing notebook…", plan.importPages, plan.importPages))
                PdfNotebookImportResult(
                    ok = true,
                    notebookId = nb.id,
                    sectionId = sec.id,
                    firstPageId = pageIds.firstOrNull(),
                    pageIds = pageIds,
                    backgroundShas = backgroundShas,
                    pdfAssetSha = imported.pdfSha,
                    title = title,
                    importedPages = pageIds.size,
                    totalPages = total,
                    truncated = plan.truncated,
                    message = pdfImportSuccessMessage(title, pageIds.size, total),
                )
            } catch (e: CancellationException) {
                if (notebookId != null) runCatching { r.deleteNotebook(notebookId) }
                throw e
            } catch (e: Throwable) {
                if (notebookId != null) runCatching { r.deleteNotebook(notebookId) }
                failed("Could not create notebook \"$title\": ${e.message ?: e.javaClass.simpleName}", total)
            }
        }
        reloadFromStore()
        message = if (outcome.ok) outcome.message else outcome.error
        return outcome
    }

    // ------------------------------------------------------------ export/import

    suspend fun exportLibraryZip(dest: File, notebookId: String? = null): ExportZipResult? {
        val res = withContext(Dispatchers.IO) {
            runCatching { LibraryTransfer.exportZip(store, paths.assetsDir, dest, notebookId, extraAssetShas = assets.linkedPdfShas()) }
        }
        res.onSuccess { message = "Exported ZIP: ${it.zipFile.absolutePath} (${it.entryCount} entries, ${it.assetCount} assets)" }
            .onFailure { message = "Export ZIP failed: ${it.message}" }
        return res.getOrNull()
    }

    suspend fun exportNotebookPdf(notebookId: String, dest: File): File? {
        val nb = withContext(Dispatchers.IO) { store.getCanvas(notebookId) }
        if (nb == null) {
            message = "Notebook not found"
            return null
        }
        val res = withContext(Dispatchers.IO) { runCatching { PdfExport.exportNotebookPdf(nb, assets, store, dest) } }
        res.onSuccess { message = "Exported PDF: ${dest.absolutePath}" }
            .onFailure { message = "Export PDF failed: ${it.message}" }
        return dest.takeIf { res.isSuccess }
    }

    suspend fun importLibraryZip(zip: File): ImportZipResult? {
        val res = withContext(Dispatchers.IO) {
            runCatching { LibraryTransfer.importZip(store, paths.assetsDir, zip) }
        }
        res.onSuccess {
            message = "Imported ${it.notebookCount} notebook(s), ${it.sectionCount} section(s), ${it.pageCount} page(s), ${it.objectCount} object(s), ${it.assetCount} asset(s)"
            reloadFromStore()
        }.onFailure { message = "Import ZIP failed: ${it.message}" }
        return res.getOrNull()
    }

    // ------------------------------------------------------------------ lookups

    /**
     * Records that the user entered the Editor for [pageId] (local "Recent Notes" history).
     * Titles are resolved from the current tree; returns false when the page does not exist.
     */
    fun recordNoteOpened(notebookId: String, pageId: String): Boolean {
        val nb = findNotebook(notebookId) ?: return false
        if (nb.deleted) return false
        val sec = nb.sections.firstOrNull { s ->
            !s.deleted && s.pages.any { !it.deleted && it.id == pageId }
        } ?: return false
        val pg = sec.pages.firstOrNull { !it.deleted && it.id == pageId } ?: return false
        activityStore.recordNoteOpen(nb.id, sec.id, pg.id, nb.title, sec.title, pg.title)
        return true
    }

    fun findNotebook(id: String?): CanvasNotebook? = tree.firstOrNull { it.id == id }

    fun findSection(canvasId: String, sectionId: String): CanvasSection? =
        findNotebook(canvasId)?.sections?.firstOrNull { it.id == sectionId }

    fun sectionOfPage(canvasId: String, pageId: String): CanvasSection? =
        findNotebook(canvasId)?.sections?.firstOrNull { sec -> sec.pages.any { it.id == pageId } }

    fun findPage(canvasId: String, pageId: String): CanvasPage? =
        sectionOfPage(canvasId, pageId)?.pages?.firstOrNull { it.id == pageId }

    fun nextZ(canvasId: String, pageId: String): String {
        val objects = findPage(canvasId, pageId)?.objects ?: emptyList()
        val max = objects.maxOfOrNull { it.z.toDoubleOrNull() ?: 0.0 } ?: 0.0
        return ((max + 1.0).toLong()).toString()
    }

    fun dismissMessage() {
        message = null
    }

    fun close() {
        pollJob?.cancel()
        scope.cancel()
        if (cloudLibraryDelegate.isInitialized()) runCatching { cloudLibrary.close() }
        assets.close()
        runCatching { driver.close() }
    }
}

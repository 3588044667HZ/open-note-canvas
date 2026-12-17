# open-note-canvas-core

KMP 共享核心（JVM/Desktop + Android）：自由笔记的数据模型、SPEC-001 导出格式、op-log 归约与 LWW、SQLDelight 本地库、Ktor 同步协议、SyncEngine 与客户端仓库门面。

- group: `com.opennote.canvas`
- version: `0.1.0`
- artifact/project name: `open-note-canvas-core`
- package: `com.opennote.canvas.core`（SQLDelight 生成库在 `com.opennote.canvas.core.db`）
- Kotlin 2.2.10 / AGP 8.10.1 / Gradle 8.13 / Ktor 3.0.0 / kotlinx.serialization 1.9.0 / SQLDelight 2.1.0
- Android: namespace `com.opennote.canvas.core`, compileSdk 36, minSdk 26（`android.useAndroidX=true`）

## 构建与测试

```powershell
$env:JAVA_HOME = "E:\jdk17\jdk-17"
$env:ANDROID_HOME = "C:\Users\Administrator.CHINAMI-3NE749V\AppData\Local\Android\Sdk"
cd F:\open-note-workspace\projects\open-note-canvas-core
.\gradlew.bat jvmTest --no-daemon        # 43 tests / 6 suites (commonTest + jvmTest)
.\gradlew.bat assembleDebug --no-daemon  # Android 变体，产出 build\outputs\aar\open-note-canvas-core-debug.aar
```

`local.properties` 已写入本机 `sdk.dir`。`settings.gradle.kts` 的 `pluginManagement` 与 `dependencyResolutionManagement` 均按 Aliyun google/public/gradle-plugin 优先，再 google()/mavenCentral()/gradlePluginPortal()。

## 客户端接入（Gradle composite build）

在客户端 `settings.gradle.kts`：

```kotlin
includeBuild("../open-note-canvas-core")   // 或绝对路径
```

在 Android app 或 Desktop JVM 模块 `build.gradle.kts`：

```kotlin
dependencies {
    implementation("com.opennote.canvas:open-note-canvas-core:0.1.0")
}
```

已用临时复合构建消费方验证：Android app `:androidApp:assembleDebug`（debug AAR 变体）和 JVM/Desktop `:desktopApp:compileKotlin`（jvm 变体）均编译通过。
客户端仍需配置 Aliyun/google 仓库解析核心的传递依赖；核心通过 `api` 暴露 `kotlinx-serialization-json`、`kotlinx-coroutines-core`、`ktor-client-core`、`sqldelight:runtime`，平台引擎与驱动（CIO/sqlite-jdbc、OkHttp/android-driver）为 `implementation` 并随对应变体传递到运行时。

## 公共 API 速查

### 模型 / JSON（`Model.kt`, `Json.kt`）

```kotlin
object Units { const val PER_MILLIMETRE = 1000L; const val DEGREE = 1000 }
@Serializable data class Revision(val clock: Long = 0L, val deviceId: String = "")
@Serializable data class AssetRef(sha256 = "", mime = "", size = 0L, pixelWidth = 0, pixelHeight = 0, dpi = 0)
@Serializable data class RectI(x = 0L, y = 0L, w = 0L, h = 0L)
@Serializable enum class ObjectKind { STROKE, TEXT, IMAGE, SHAPE, TABLE, STICKY, PDF_ANNOTATION, AUDIO, LINK, GROUP }
@Serializable data class CanvasObject(
    val id: String,
    @SerialName("type") val kind: ObjectKind,
    val layerId: String = "ink", val z: String = "0", val rect: RectI? = null,
    @SerialName("rotation") val rotationMilliDegree: Int = 0, val asset: AssetRef? = null,
    val payloadJson: String = "{}", @SerialName("rev") val revision: Revision = Revision(),
    val deleted: Boolean = false,
) { fun toJson(): String; companion object { fun fromJson(json: String): CanvasObject } }
@Serializable data class CanvasPage(id, sectionId = "", title = "", orderKey = "", backgroundAssetId = null,
    width = 0L, height = 0L, objects = emptyList(), revision = Revision(), deleted = false)
@Serializable data class CanvasSection(id, canvasId = "", title = "", orderKey = "", pages = emptyList(), revision, deleted)
@Serializable data class CanvasNotebook(id, title = "", sections = emptyList(), revision, deleted = false, orderKey = "")

val CanvasJson: Json
inline fun <reified T> T.toJson(): String
inline fun <reified T> T.toJsonString(): String
inline fun <reified T> String.fromJson(): T
@Serializable data class ApiEnvelope<T>(code: Int = 0, msg: String = "", data: T? = null)
class ApiException(val code: Int, message: String, val httpStatus: Int = 0) : Exception(message)
object ApiCode { OK, CONFLICT, UNAUTHORIZED=10401, FORBIDDEN=10403, NOT_FOUND=10404, CONFLICT_OP, DISK_FULL=10507 }
fun newId(): String
```

`ObjectKind` 以 SPEC 小写形式序列化（`stroke`/`pdf_annotation` 等），`wireName()` / `ObjectKind.fromWire(name)` 可互转。

### 同步协议（`Sync.kt`, `Payloads.kt`）

```kotlin
object OpType { PUT_BLOCK="put_block", DELETE_BLOCK="delete_block", CREATE_PAGE, RENAME_PAGE, ORDER_PAGE,
    DELETE_PAGE, SET_BACKGROUND, CREATE_SECTION, RENAME_SECTION, ORDER_SECTION, DELETE_SECTION,
    CREATE_CANVAS, CREATE_NOTEBOOK, RENAME_CANVAS, RENAME_NOTEBOOK, ORDER_CANVAS, ORDER_NOTEBOOK,
    DELETE_CANVAS, DELETE_NOTEBOOK, ... }

@Serializable(with = CanvasOpSerializer::class)
data class CanvasOp(clientOpId: String, canvasId: String, pageId: String? = null, type: String,
    clock: Long = 0L, payloadJson: String = "{}") { fun toWire(): JsonObject }

@Serializable data class AcceptedOp(val clientOpId: String, val seq: Long)
@Serializable data class OpsPushRequest(val deviceId: String, val ops: List<CanvasOp>)
@Serializable data class OpsPushResponse(val accepted: List<AcceptedOp> = emptyList(), val serverSeq: Long = 0L)

@Serializable(with = ServerOpSerializer::class)
data class ServerOp(val seq: Long, val deviceId: String = "", val type: String = "", val payloadJson: String = "{}",
    val canvasId: String? = null, val pageId: String? = null, val clientOpId: String? = null, val clock: Long = 0L)
@Serializable data class OpsPullResponse(val ops: List<ServerOp> = emptyList(), val nextSeq: Long = 0L, val hasMore: Boolean = false)
data class WireOp(clientOpId, canvasId, pageId?, type, clock, payload: JsonObject)
object SyncProtocol { API_PREFIX, PING, TREE, OPS, SNAPSHOTS, ASSETS, TRASH, PAIR, MAX_OPS_PER_PUSH=200, MAX_OPS_PER_PULL=1000, DEFAULT_POLL_MS }
object OpPayloads { putBlock, deleteBlock, createPage, renamePage, orderPage, setBackground, deletePage,
    createSection, renameSection, orderSection, deleteSection, createCanvas/createNotebook,
    renameCanvas/renameNotebook, orderCanvas/orderNotebook, deleteCanvas/deleteNotebook, parse, parseObject }
```

线格式与 SPEC-002 完全一致：
- push body `{deviceId, ops:[{clientOpId, canvasId, pageId, type, clock, payload}]}`（`payload` 为 JSON 对象）
- push response `data:{accepted:[{clientOpId, seq}], serverSeq}`
- pull `GET /api/canvas/ops?canvasId=&sinceSeq=&limit=` → `data:{ops:[{seq, deviceId, type, payload, canvasId?, pageId?, clientOpId?, clock?}], nextSeq, hasMore}`

op payload 约定（服务端不解释 payload）：
- `put_block` → `{"object": CanvasObject}`（可带 `pageId`）
- `delete_block` → `{"id", "pageId"?, "kind"?, "rev":{clock, deviceId}}`
- page ops → `{"pageId", "sectionId"?, "title"?, "orderKey"?, "backgroundAssetId"?, "rev"}`
- section ops → `{"sectionId", "canvasId"?, "title"?, "orderKey"?, "rev"}`
- canvas ops → `{"canvasId" / "notebookId"?, "title"?, "orderKey"?, "rev"}`

### 冲突与归约（`Lww.kt`, `Reducer.kt`）

```kotlin
object LwwResolver {
    fun resolve(local: CanvasObject, remote: CanvasObject): CanvasObject // clock 大者胜；同 clock 取 deviceId 字典序大者；相等保留 local
    fun resolveNullable(local: CanvasObject?, remote: CanvasObject): CanvasObject
    fun resolveRevision(local: Revision, remote: Revision): Revision
    fun compare(a: Revision, b: Revision): Int
    fun wins(candidate: Revision, current: Revision): Boolean
}

@Serializable data class MaterializedState(
    val notebooks: List<CanvasNotebook> = emptyList(),
    val appliedSeqs: Set<Long> = emptySet(),
    val appliedClientOpIds: Set<String> = emptySet(),
    val lastSeq: Long = 0L,
) { fun notebook(id); fun section(id); fun page(pageId); fun objects(pageId); fun visibleObjects(pageId);
    fun maxClock(); fun toJson(); companion object { fun fromJson(json); fun empty() } }

object StateReducer {
    fun apply(state: MaterializedState, op: CanvasOp, deviceId: String = ""): MaterializedState
    fun apply(state: MaterializedState, op: ServerOp): MaterializedState
    fun applyAll(state: MaterializedState, ops: List<ServerOp>): MaterializedState
    fun applyAll(state: MaterializedState, ops: List<CanvasOp>, deviceId: String = ""): MaterializedState
}
fun compareZ(a: String, b: String): Int
fun sortObjectsByZ(objects: List<CanvasObject>): List<CanvasObject>
```

归约器按 `clientOpId` 与 server `seq` 幂等；支持 put_block/delete_block、page/section/canvas(notebook) 的 create/rename/delete/order/background；缺失容器自动补建；删除保留 tombstone 并遵循 LWW。

### SPEC-001 导出格式（`ExportFormat.kt`, `Platform.kt`）

```kotlin
expect fun sha256Hex(bytes: ByteArray): String
expect object PlatformFs { exists, isDirectory, mkdirs, writeBytes, readBytes, list, deleteRecursively }
expect fun joinPath(base: String, vararg parts: String): String
expect fun createPlatformHttpClient(): HttpClient

object ExportFormat {
    const val SCHEMA_VERSION = 1
    fun sha256(bytes: ByteArray): String
    fun export(state: MaterializedState, targetDir: String, libraryId: String = "library",
        assets: Map<String, ByteArray> = emptyMap(),   // sha256 -> raw bytes -> assets/<sha256>
        ink: Map<String, ByteArray> = emptyMap(),      // "<pageId>/<sha256>" -> pages/<pageId>/ink/<sha256>.pb.zst
        thumbs: Map<String, ByteArray> = emptyMap(),   // pageId -> thumbs/<pageId>.webp
        rendererVersion: String = "1", createdAt: String = ""): ExportManifest
    fun export(notebooks: List<CanvasNotebook>, targetDir: String, ...): ExportManifest
    fun import(targetDir: String): ImportedLibrary
}
```

目录结构：`manifest.json`、`notebooks/<id>/notebook.json`、`pages/<id>/page.json`、`pages/<id>/ink/<sha256>.pb.zst`、`assets/<sha256>`、`thumbs/<pageId>.webp`。`ImportedLibrary(manifest, notebooks, assets, ink, thumbs)` 带 `state` 属性。

### 本地持久化（`LocalStore.kt`, `Canvas.sq`）

SQLDelight schema（`src/commonMain/sqldelight/com/opennote/canvas/core/db/Canvas.sq`）：
`canvases`, `sections`, `pages`, `blocks`, `assets`, `ops_outbox`, `cursors`，外加 `applied_ops`, `applied_client_ops` 用于跨重启幂等。`CanvasDatabase` 生成在 `com.opennote.canvas.core.db`。

```kotlin
class LocalStore(driver: SqlDriver) {   // 也持有 val database: CanvasDatabase
    // outbox FIFO
    fun enqueue(op: CanvasOp); fun pendingOps(canvasId: String? = null, limit: Int = 200): List<CanvasOp>
    fun pending(...); fun pendingCount(canvasId: String? = null): Long; fun removeOutbox(clientOpId: String)
    fun removeSent(clientOpIds: List<String>); fun removeSentOps(ops: List<CanvasOp>); fun ackOps(accepted: List<AcceptedOp>)
    // cursor
    fun getCursor(canvasId: String): Long; fun setCursor(canvasId: String, seq: Long); fun listCursors(): Map<String, Long>
    // idempotency
    fun isSeqApplied(seq: Long): Boolean; fun isClientOpApplied(clientOpId: String): Boolean
    fun markApplied(seq: Long?, clientOpId: String? = null)
    // tree
    fun upsertCanvas/upsertNotebook, upsertSection, upsertPage(page, saveObjects = true), setPageBackground
    fun listCanvases(includeDeleted = false), getCanvas(id), listSections(canvasId), listPages(sectionId), getPage(pageId)
    fun listTree(): List<CanvasNotebook>; fun listNotebooks(); fun upsertTree(notebook)
    // blocks (LWW)
    fun upsertBlock(pageId: String, obj: CanvasObject, resolveLww: Boolean = true): CanvasObject
    fun forceUpsertBlock(pageId, obj); fun getBlock(id); fun listBlocks(pageId); fun listVisibleBlocks(pageId)
    fun tombstoneBlock(pageId, id, rev, kind?); fun deleteBlock(id)
    // assets
    fun upsertAsset(ref: AssetRef, localPath: String? = null); fun getAsset(sha256); fun getAssetLocalPath(sha256)
    fun listAssets(); fun deleteAsset(sha256)
    // materialize / apply
    fun materialize(canvasId: String? = null): MaterializedState
    fun saveState(state: MaterializedState)
    fun applyCanvasOp(op: CanvasOp, deviceId: String = ""): Boolean      // 本地应用（不写 outbox）
    fun applyServerOp(op: ServerOp): Boolean                             // 按 seq/clientOpId 幂等，确认并移除 outbox 中相同 clientOpId
}
```

平台驱动工厂：
- JVM/Desktop (`jvmMain`): `createJvmDriver(dbPath = JdbcSqliteDriver.IN_MEMORY, createSchema = true): SqlDriver`、`openJvmStore(dbPath = JdbcSqliteDriver.IN_MEMORY): LocalStore`
- Android (`androidMain`): `createAndroidDriver(context: Context, dbName: String = "canvas.db"): SqlDriver`、`openAndroidStore(context: Context, dbName: String = "canvas.db"): LocalStore`

### Ktor 网络 API（`Network.kt`）

全部走 `Authorization: Bearer <token>`，解析 `{code,msg,data}` 信封，非 0 code 或非 2xx 抛 `ApiException`；`httpClient` 为空时用平台默认客户端（JVM CIO / Android OkHttp，30s request / 10s connect 超时）。

```kotlin
fun crc32Hex(bytes: ByteArray): String   // 8 位小写十六进制，匹配服务端 crc32_hex

object AuthApi { suspend fun pair(baseUrl, code, deviceId, name = "", httpClient: HttpClient? = null): PairResult }
data class PairResult(token, deviceId = "", name = "", pairedAt = "")
object TreeApi {
    suspend fun tree(baseUrl, token, httpClient = null): List<CanvasNotebook>
    suspend fun getTree(...); suspend fun createCanvas(baseUrl, token, title, id = null, httpClient = null): CanvasNotebook
    suspend fun createNotebook(...); suspend fun createSection(baseUrl, token, canvasId, title, id = null, orderKey = "", httpClient = null): CanvasSection
    suspend fun createPage(baseUrl, token, sectionId, title, id = null, orderKey = "", canvasId = null, httpClient = null): CanvasPage
    suspend fun updateSection/renameSection/deleteSection/updatePage/renamePage/deletePage(...)
}
object OpsApi {
    suspend fun push(baseUrl, token, deviceId, ops: List<CanvasOp>, httpClient: HttpClient? = null): OpsPushResponse
    suspend fun pull(baseUrl, token, canvasId, sinceSeq: Long = 0L, limit: Int = 1000, httpClient: HttpClient? = null): OpsPullResponse
}
object AssetsApi {
    suspend fun init(baseUrl, token, sha256, size, mime = "", httpClient = null): AssetInitResponse
    suspend fun uploadChunk(baseUrl, token, sha256, chunkIndex: Int, bytes: ByteArray, crc32: String = crc32Hex(bytes), httpClient = null) // PUT + X-Chunk-CRC32
    suspend fun complete(baseUrl, token, sha256, size, httpClient = null): AssetCompleteResponse
    suspend fun download(baseUrl, token, sha256, range: String? = null, httpClient = null): ByteArray
    suspend fun downloadRange(baseUrl, token, sha256, start: Long, endInclusive: Long, httpClient = null): ByteArray
    suspend fun upload(baseUrl, token, bytes, mime = "application/octet-stream", httpClient = null): String // init -> chunks -> complete
}
object SnapshotApi { suspend fun upload(baseUrl, token, canvasId, snapshotSeq, state: MaterializedState, rendererVersion = "1", httpClient = null): SnapshotDto
    suspend fun getLatest(baseUrl, token, canvasId, sinceSeq = 0L, httpClient = null): SnapshotDto? }

class CanvasClient(val baseUrl: String = "", val token: String = "", httpClient: HttpClient? = null) {
    fun withToken(token): CanvasClient; fun copy(baseUrl, token, httpClient): CanvasClient
    // 代理：pair, tree/getTree, createCanvas/createNotebook/createSection/createPage, update/delete,
    // pushOps/opsPush, pullOps/opsPull, assetInit/assetUploadChunk/assetComplete/assetDownload/uploadAsset,
    // snapshotUpload/snapshotLatest
}
```

### 同步引擎与仓库（`SyncEngine.kt`, `Repository.kt`）

```kotlin
data class SyncResult(pushed: Int = 0, pulled: Int = 0, applied: Int = 0, cursor: Long = 0L,
    success: Boolean = true, error: String? = null, errorCode: Int? = null, hasMore: Boolean = false)

class SyncEngine(val baseUrl: String, val token: String, val deviceId: String, val store: LocalStore,
    val client: CanvasClient = CanvasClient(baseUrl, token), val batchSize: Int = 200, val pullLimit: Int = 1000) {
    suspend fun syncOnce(canvasId: String): SyncResult   // 网络/API 错误返回 success=false，不丢 outbox
    suspend fun sync(canvasId: String): SyncResult
    fun nextClock(canvasId: String? = null): Long
    fun enqueueLocalOp(op: CanvasOp): CanvasOp            // 入 outbox + 本地归约
    fun enqueueLocalOp(canvasId, pageId, type, payloadJson = "{}", clientOpId = newId(), clock = nextClock(canvasId)): CanvasOp
}

class CanvasRepository(val store: LocalStore, val syncEngine: SyncEngine) {
    constructor(baseUrl, token, deviceId, store, client = CanvasClient(baseUrl, token))
    fun localTree(): List<CanvasNotebook>
    suspend fun listTree(): List<CanvasNotebook>          // 本地优先，先尽力刷新 GET tree
    suspend fun refreshTree(): List<CanvasNotebook>
    suspend fun createNotebook(title, id = newId(), clock = nextClock()): CanvasNotebook
    suspend fun createSection(canvasId, title, id = newId(), orderKey = "", clock = nextClock(canvasId)): CanvasSection
    suspend fun createPage(sectionId, title, id = newId(), orderKey = "", canvasId? = null, width = 0L, height = 0L, clock? = null): CanvasPage
    fun saveObject(pageId, obj: CanvasObject, canvasId: String? = null): CanvasObject  // 本地 LWW + 入队 put_block
    fun saveObject(pageId, canvasId, kind, payloadJson = "{}", id = newId(), rect? = null, asset? = null,
        layerId = "ink", z = "0", rotationMilliDegree = 0): CanvasObject
    fun deleteObject(pageId, objectId, canvasId? = null, kind? = null): CanvasOp
    fun deleteObject(pageId, obj: CanvasObject, canvasId? = null): CanvasOp
    suspend fun renameNotebook/deleteNotebook/renameSection/renamePage/setPageBackground(...)
    suspend fun sync(canvasId: String): SyncResult; suspend fun syncAll(): List<SyncResult>
}
```

同步流程：outbox 按 FIFO 每批最多 200 条 `POST /api/canvas/ops`，移除服务端 accepted 的 op；随后从持久化 cursor 拉取 `GET /api/canvas/ops?canvasId=&sinceSeq=&limit=`，按 seq 升序应用（自己设备回显的 op 通过 clientOpId 幂等跳过并确认移除 outbox），cursor 推进到已见最大 `seq`，`hasMore` 时循环分页。失败（含离线）保留未确认 outbox 与 cursor，`SyncResult.success=false` 并带 `errorCode`；`CancellationException` 原样抛出。

## 测试覆盖

- `SerializationTest`（commonTest）：模型 roundtrip、SPEC-001 字段名、CanvasOp/OpsPush/OpsPull/ServerOp 线格式、信封
- `LwwAndReducerTest`（commonTest）：LWW clock / deviceId 破平局、全部 op 类型、seq/clientOpId 幂等、快照序列化
- `ExportFormatTest`（commonTest）：SHA-256 向量、导出目录结构、导出/导入 roundtrip
- `LocalStoreTest`（jvmTest，内存 SQLite）：outbox FIFO/去重、cursor、LWW block/tombstone、apply 幂等、tree 过滤、资产、文件库重开持久化
- `NetworkApiTest`（jvmTest，Ktor MockEngine）：pair、push/pull 线格式与参数、Bearer、错误信封、资产分块 CRC/complete/Range 下载、tree CRUD
- `SyncEngineTest`（jvmTest，Ktor MockEngine + 有状态假服务端）：push/pull/cursor、离线重试、pull 失败、seq 重投幂等、200/批与分页 hasMore、CanvasRepository 流程

## 注意事项 / 已知边界

- 仅 JVM + Android 目标；未接入 iOS/native。`jvmMain` 使用 sqlite-jdbc，`androidMain` 使用 AndroidSqliteDriver。
- Android 消费方需 `android.useAndroidX=true`（SQLDelight android-driver 依赖 androidx.sqlite）。
- `CanvasRepository.createNotebook/createSection/createPage` 本地立即生效并写入 outbox，同时尽力调用 TreeApi POST（离线/404 被吞掉，由后续 op push 兜底）；`SyncEngine.syncOnce` 不抛网络异常而是返回 `SyncResult`。
- `ExportFormat` 的 ink map 以 `"<pageId>/<sha256>"` 为 key；`assets` key 为 64 位 sha256 时原样使用，否则按内容计算 sha256。导出 page.json 写入最小 `layers`（单个 ink 层）并内嵌 `objects`。
- 额外 SQLDelight 表 `applied_ops`/`applied_client_ops`、`blocks` 额外列用于幂等与完整对象持久化；快照上传发送裁剪后的 `MaterializedState`（不含 applied 集合）。
- op payload 结构由 core 约定（服务端视为不透明）；树创建/重命名等也可通过 TreeApi 完成。

## 参考规范

- `../open-note-canvas-spec/SPEC-001-storage-format.md`
- `../open-note-canvas-spec/SPEC-002-sync-api.md`
- `../open-note-canvas-spec/SPEC-003-clients.md`

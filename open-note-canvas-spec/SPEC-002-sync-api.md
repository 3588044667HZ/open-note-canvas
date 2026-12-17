# SPEC-002 同步 API

## 原则

- 服务端权威：设备配对、op 排序、资产去重、快照、回收站
- 客户端本地优先：SQLite 缓存 + 离线队列
- 不用时间戳做同步游标；用单调递增 `seq`
- 服务端不理解画笔语义，只存 op / 索引 / 资产

## 认证

复用 `my-cloud-server` 现有设备 token：

```http
Authorization: Bearer <device-token>
```

配对流程：

1. 管理后台生成一次性配对码 `ABCD-EFGH`
2. `POST /api/devices/pair {code, deviceId, name}` 返回 token
3. 客户端安全存储 token/deviceId
4. 所有 API 走 Bearer；401 `10401` 重新配对

## 数据表（plugins/canvas，独立 `data/canvas.db`）

```sql
canvases(id TEXT PK, user_id INTEGER, title TEXT, created_at TEXT, updated_at TEXT, deleted_at TEXT)
canvas_sections(id TEXT PK, canvas_id TEXT, title TEXT, order_key TEXT, created_at TEXT, updated_at TEXT, deleted_at TEXT)
canvas_pages(id TEXT PK, section_id TEXT, title TEXT, order_key TEXT, background_asset_id TEXT, width INTEGER, height INTEGER, created_at TEXT, updated_at TEXT, deleted_at TEXT)
canvas_blocks(id TEXT PK, page_id TEXT, kind TEXT, z TEXT, payload TEXT, rev_clock INTEGER, rev_device TEXT, updated_at TEXT, deleted_at TEXT)
canvas_assets(id TEXT PK, sha256 TEXT UNIQUE, mime TEXT, size INTEGER, width INTEGER, height INTEGER, created_at TEXT)
canvas_ops(seq INTEGER PRIMARY KEY AUTOINCREMENT, canvas_id TEXT, page_id TEXT, device_id TEXT, client_op_id TEXT UNIQUE, op_type TEXT, payload TEXT, created_at TEXT)
device_cursors(device_id TEXT, canvas_id TEXT, last_seq INTEGER, PRIMARY KEY(device_id, canvas_id))
```

- `canvas_ops.seq` 是唯一同步游标，`AUTOINCREMENT`
- `client_op_id` 幂等：重复上传返回已存在 seq
- `canvas_blocks.payload` 存 JSON/CBOR；笔迹可引用 `pointsRef` 或资产
- 资产大小/配额/回收由插件和 `core.file_store` 统一管

## API

### 1. 树

- `GET /api/canvas/tree` → `{canvases:[{id,title,sections:[{id,title,pages:[...]}]}]}`
- `POST /api/canvas/canvases` 创建 Notebook
- `POST /api/canvas/sections` / `PUT/DELETE /api/canvas/sections/<id>`
- `POST /api/canvas/pages` / `PUT/DELETE /api/canvas/pages/<id>`

### 2. 增量 ops

`POST /api/canvas/ops`

```json
{
  "deviceId": "android-1",
  "ops": [
    {
      "clientOpId": "uuid",
      "canvasId": "nb-1",
      "pageId": "page-1",
      "type": "put_block",
      "clock": 42,
      "payload": {}
    }
  ]
}
```

响应：

```json
{
  "code": 0,
  "data": { "accepted": [{ "clientOpId": "uuid", "seq": 101 }], "serverSeq": 101 }
}
```

`GET /api/canvas/ops?canvasId=nb-1&sinceSeq=100&limit=500`

```json
{
  "code": 0,
  "data": {
    "ops": [{ "seq": 101, "deviceId": "android-1", "type": "put_block", "payload": {} }],
    "nextSeq": 101,
    "hasMore": false
  }
}
```

- 客户端按 `seq` 升序应用
- 自己设备产生的 op 也返回，便于幂等确认
- `limit` 最大 1000；大结果用 `hasMore` 分页

### 3. 快照

- `POST /api/canvas/snapshots` 上传当前 materialized state（可选，客户端/后台生成）
- `GET /api/canvas/snapshots?canvasId=&sinceSeq=`
- 新设备：先拉最新快照，再拉 `seq > snapshotSeq` 的 ops

### 4. 资产

- `POST /api/canvas/assets/init`：`{sha256, size, mime}`，返回已存在/需上传/chunkSize
- `PUT /api/canvas/assets/<sha256>/chunks/<seq>`：分块，`X-Chunk-CRC32`
- `POST /api/canvas/assets/<sha256>/complete`：`{size, sha256}` 校验
- `GET /api/canvas/assets/<sha256>`：鉴权下载，支持 Range
- 资产存本地 blob 目录或后续 S3/MinIO；不塞 SQLite

### 5. 回收站/历史

- `GET /api/canvas/trash`
- `POST /api/canvas/trash/restore`
- `DELETE /api/canvas/trash/<id>`
- 保留期至少 90 天；tombstone 不能提前清掉

## 冲突

- 服务端只保证 op 有序和幂等
- 客户端按对象 `rev.clock` + `rev.deviceId` 做 LWW
- 文本块未来可切换 CRDT（payload 不透明，服务端不需要改）
- 同一 `clientOpId` 重复提交幂等
- 同一对象并发移动：LWW，保留冲突副本/提示由客户端实现

## 轮询与性能

- 默认 5–15 秒轮询 `GET /api/canvas/ops?sinceSeq=...`
- 没有变更时返回空 ops，成本很低
- 后续可加 SSE/WebSocket；MVP 不做
- 服务端不渲染墨迹/PDF；只存 op、资产、快照和索引

## 错误码

沿用 `core.protocol`：

- `0` 成功
- `10401` 未认证
- `10403` 禁止
- `10404` 不存在
- `10507` 磁盘满
- `409` op/对象冲突（或 `code:409`）

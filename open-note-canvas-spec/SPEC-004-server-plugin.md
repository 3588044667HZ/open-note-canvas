# SPEC-004 私有云服务端插件

## 目标

在现有 `F:\open-note-workspace\projects\my-cloud-server` 上新增 `plugins/canvas`，不重写现有认证/云盘/便签服务。

## 插件契约

参考 `core/plugin_registry.py` 与 `plugins/notes/plugin.py`：

```python
class CanvasPlugin(Plugin):
    name = 'canvas'
    version = '0.1.0'
    stage = 'greenfield'
    db_file = os.path.join(DATA_DIR, 'canvas.db')
    migrations = 'migrations'
    tables = (...)
    routes = canvas_bp
```

## 集成步骤（已完成并入）

1. [x] canvas 插件已直接维护在 `my-cloud-server/plugins/canvas`（原模板项目仅保留说明）
2. [x] 在 `config.py` 的 `ENABLED_PLUGINS` 加入 `'canvas'`
3. [x] 更新 `scripts/backup_db.py` 的 DB 列表加入 `canvas.db`
4. [x] 更新 `tests/test_architecture.py` 的 DB 检查（core/notes/photos/drive/canvas）
5. [x] 更新 `admin/admin_api.py` 统计（canvasCount/canvasTrashCount）
6. [x] 在 `web/portal_apps.json` 加 canvas 入口
7. [x] 启动 `my-cloud-server`，确认迁移生成 `data/canvas.db`
8. [x] 用设备配对码登录新客户端

## 复用现有能力

- 设备 token 全局 guard（`core/auth/devices.py`）
- `core.protocol` 响应包
- `core.file_store` 思路（改造为 SHA-256、可配置根目录）
- `core.task_queue` 做 GC/快照压缩
- `core.trash` 的 90 天 tombstone 策略

## 不要做

- 不要复用 `notes.content` 存自由画布
- 不要同步 `canvas.db` 文件本身
- 不要服务端渲染墨迹/PDF
- 不要用 `updated_at` 做同步游标
- 不要把附件塞进 SQLite

## 验收（已通过）

- [x] `GET /api/canvas/ping` 返回 `code:0`
- [x] 生成/查询 canvas/section/page
- [x] 上传 op，`seq` 单调递增
- [x] 重复 `clientOpId` 不重复插入
- [x] 资产 SHA-256 秒传/校验
- [x] 设备 token 鉴权生效
- [x] 现有 notes/photos/drive 测试不回归（`pytest -q`：219 passed, 2 skipped）

# Open Note Canvas — 项目总览

本目录是“多端私有云自由笔记（OneNote-like）”的规范与项目地图。

## 目标

- 端：Android 手机/平板、Windows、macOS
- 形态：自由画布 + 分区/页面 + 手写墨迹 + 文本/表格/图片/PDF 批注
- 同步：私有云 `my-cloud-server`，本地优先，op-log 增量同步
- 自用：单用户多设备，无账号/广告/VIP/遥测
- 导出：PDF / PNG / Markdown / zip 备份，不作为主同步方式

## 技术决定

| 层 | 选择 |
|---|---|
| 共享核心 | Kotlin Multiplatform (`open-note-canvas-core`) |
| Android | Kotlin + Jetpack Compose + Jetpack Ink + PdfiumAndroid |
| Windows/macOS | Compose Multiplatform Desktop + Skiko + PDFBox 3 |
| 本地存储 | SQLDelight / SQLite |
| 网络 | Ktor Client |
| 序列化 | kotlinx.serialization JSON + CBOR/Protobuf 笔迹 |
| 服务端 | 现有 `my-cloud-server` 新增 `plugins/canvas` |
| 同步 | 单调 seq 的 op-log + snapshot + SHA-256 资产 |
| 认证 | 现有设备配对 + Bearer token |
| 部署 | 现有 `my-cloud-server` / TAE；桌面 jpackage |

## 新项目

| 项目 | 作用 | 状态 |
|---|---|---|
| `open-note-canvas-spec` | 总规范、协议、启动指南 | 已完成 |
| `open-note-canvas-core` | KMP 共享模型/协议/同步核心 | 已实现（jvmTest 通过） |
| `open-note-canvas-android` | Android 客户端 | 已实现（模拟器 E2E 通过） |
| `open-note-canvas-desktop` | Windows/macOS 客户端 | 已实现（自检 + UI smoke + MSI） |
| `open-note-canvas-server` | canvas 插件（已并入 `my-cloud-server/plugins/canvas`） | 已并入主服务并启用 |

## 现有项目关系

- `my-cloud-server`：服务端基座；canvas 插件已并入 `plugins/canvas` 并在 `config.py` 启用
- `open-note-android`：旧 TipTap HTML 便签，不替换；`open-note-canvas-android` 是新的自由画笔路线
- `open-note-frontend` / `open-note-mobile`：旧 Web 便签前端，保留
- `my-cloud-android`：云服务客户端，保留

## 阅读顺序

1. `GUIDE-启动.md`
2. `SPEC-001-storage-format.md`
3. `SPEC-002-sync-api.md`
4. `SPEC-003-clients.md`
5. `SPEC-004-server-plugin.md`

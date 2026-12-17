# SPEC-003 客户端

## 总体

```text
open-note-canvas-core   KMP 共享：模型、格式、op-log、同步、SQLDelight
open-note-canvas-android  Android：Compose + Jetpack Ink + PdfiumAndroid
open-note-canvas-desktop  Windows/macOS：Compose Desktop + Skiko + PDFBox
```

所有客户端本地优先：

- 本地 SQLite 存文档和 op 队列
- 启动先读本地，再后台同步
- 离线可编辑；联网批量 push/pull
- 服务端只是同步中心，不是唯一副本

## open-note-canvas-core

- Kotlin Multiplatform：`commonMain` / `androidMain` / `desktopMain`
- 模型：`Notebook`、`Section`、`Page`、`CanvasObject`、`AssetRef`、`Op`
- 协议：`OpsApi`、`AssetsApi`、`AuthApi`（Ktor Client）
- 序列化：kotlinx.serialization JSON + CBOR/Protobuf 墨迹
- 本地库：SQLDelight schema：
  - `canvases/sections/pages/blocks/assets/ops_outbox/cursors`
- 同步引擎：
  - 本地写 op → `outbox`
  - 定时 push 批量 op
  - pull `sinceSeq`
  - 应用远程 op + LWW
  - 生成/上传快照（阈值触发）
- 单元测试：格式 roundtrip、op 幂等、LWW、seq 应用

启动开发：

```powershell
cd F:\open-note-workspace\projects\open-note-canvas-core
# 后续加入 Gradle wrapper 后：
.\gradlew.bat jvmTest
```

## open-note-canvas-android

技术：

- Kotlin + Jetpack Compose（Material 3）
- Android minSdk 26 / targetSdk 当前 SDK
- 手写：`androidx.ink` + `MotionEvent` 历史点 + 前端缓冲
- PDF：`io.legere:pdfiumandroid`（渲染/文本/目录）
- 本地：SQLDelight（或 Room，和 core 统一用 SQLDelight）
- 网络：Ktor Client OkHttp
- 后台同步：WorkManager
- 权限：存储/相机/麦克风按需；不申请遥测

界面：

- 库：Notebook 网格、Section 侧栏、Page 列表
- 自由笔记编辑器：无限画布、图层、套索、形状、文字、表格、便签、图片、PDF 背景、尺子
- 电容笔模式：固定压力 + 速度线宽 + 软件掌拒 + 屏幕工具栏
- 页面侧栏：Add page / 切换 / 复制 / 删除 / 排序

启动开发：

```powershell
cd F:\open-note-workspace\projects\open-note-canvas-android
# 接入 core 后：
.\gradlew.bat :app:assembleDebug --no-daemon
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

配对：

1. 服务端管理员生成配对码
2. 应用设置服务器地址 `http://<host>:5000`
3. 输入设备名 + 配对码
4. token 存 EncryptedSharedPreferences

## open-note-canvas-desktop

技术：

- Compose Multiplatform Desktop（Windows/macOS JVM）
- Skiko/Compose Canvas 渲染墨迹/图形/表格/图片
- PDF：PDFBox 3（v1）；需要与 Android 像素一致再换 PDFium JNI
- 本地：SQLDelight JVM
- 网络：Ktor Client CIO/Java
- 打包：`packageMsi`/`packageExe`（Windows），`packageDmg`/`packagePkg`（macOS）
- 手写：鼠标/触控板先可用；Windows Ink/WinTab、macOS NSEvent 压感后续加

启动开发：

```powershell
cd F:\open-note-workspace\projects\open-note-canvas-desktop
# 后续加入 Compose Desktop 工程后：
.\gradlew.bat run
.\gradlew.bat packageMsi
```

macOS：

```bash
cd open-note-canvas-desktop
./gradlew packageDmg
```

## 同步格式

- 客户端本地 `ops_outbox` 保存未上传 op
- 批量 push `POST /api/canvas/ops`，最多 200 op/批
- pull `GET /api/canvas/ops?canvasId=...&sinceSeq=...`
- 资产上传前先 `assets/init`，服务端有就跳过
- 冲突：LWW per object；文本 CRDT 后续

## 资源控制

- PDF 页面按需渲染 + LRU
- 图片按显示尺寸解码，不整图常驻
- 墨迹/撤销栈有上限；页面快照异步生成
- 目标空闲内存：Android 100–250MB，桌面 150–300MB

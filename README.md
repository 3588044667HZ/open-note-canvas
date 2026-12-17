# Open Note Canvas

多端私有云自由笔记（OneNote-like）：自由画布 + 分区/页面 + 手写墨迹 + 文本/表格/列表/图片/PDF，本地优先，op-log 增量同步。

本仓库为 canvas 套件的单仓多目录结构；服务端插件已并入独立的 `my-cloud-server` 仓库的 `plugins/canvas`。

| 目录 | 说明 |
|---|---|
| [`open-note-canvas-spec/`](open-note-canvas-spec/README.md) | 存储格式、同步 API、客户端与服务端插件规范、启动指南 |
| [`open-note-canvas-core/`](open-note-canvas-core/README.md) | Kotlin Multiplatform 共享核心：模型、协议、SQLDelight 本地库、同步引擎、导出格式 |
| [`open-note-canvas-android/`](open-note-canvas-android/README.md) | Android 客户端（Jetpack Compose） |
| [`open-note-canvas-desktop/`](open-note-canvas-desktop/README.md) | Windows/macOS 桌面客户端（Compose Desktop） |

## 快速验证

```powershell
$env:JAVA_HOME = 'E:\jdk17\jdk-17'
$env:ANDROID_HOME = 'C:\Users\Administrator.CHINAMI-3NE749V\AppData\Local\Android\Sdk'

cd open-note-canvas-core;      .\gradlew.bat jvmTest --no-daemon
cd ..\open-note-canvas-desktop; .\gradlew.bat run --args="--selftest" --no-daemon
cd ..\open-note-canvas-android; .\gradlew.bat :app:assembleDebug --no-daemon
```

四个目录保持兄弟层级，客户端通过 Gradle composite build `includeBuild("../open-note-canvas-core")` 引用 core，无需额外发布步骤。

## 备忘与路线图

未来 AI 能力规划（MCP Server、AI 整理内容、公式由 AI 生成/渲染）与近期待做见 [`MEMO.md`](MEMO.md)。

## 阅读顺序

1. `open-note-canvas-spec/GUIDE-启动.md`
2. `open-note-canvas-spec/SPEC-001-storage-format.md`
3. `open-note-canvas-spec/SPEC-002-sync-api.md`
4. `open-note-canvas-spec/SPEC-003-clients.md`
5. `open-note-canvas-spec/SPEC-004-server-plugin.md`

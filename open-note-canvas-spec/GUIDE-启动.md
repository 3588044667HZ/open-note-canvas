# 启动指南

## 0. 目录

```text
F:\open-note-workspace\projects\
  my-cloud-server\            # 现有服务端
  open-note-canvas-spec\      # 本规范
  open-note-canvas-core\      # KMP 共享核心
  open-note-canvas-android\   # Android 自由笔记
  open-note-canvas-desktop\   # Windows/macOS 自由笔记
  open-note-canvas-server\    # 已并入 my-cloud-server/plugins/canvas（仅保留说明）
```

## 1. 启动服务端

```powershell
cd F:\open-note-workspace\projects\my-cloud-server
# canvas 插件已并入 plugins\canvas，config.py 已启用（ENABLED_PLUGINS 含 'canvas'）
# 备份脚本 / 架构测试 / admin 统计 / portal 入口均已接入，直接启动即可
.\.venv\Scripts\python.exe app.py
```

默认监听 `0.0.0.0:5000`。验证：

```powershell
Invoke-WebRequest http://127.0.0.1:5000/api/health
```

设备配对：

1. 打开 `http://127.0.0.1:5000/admin`
2. 登录（默认 `admin123`，生产必须改 `.env`）
3. 设备管理 → 生成配对码（10 分钟有效）
4. 客户端输入服务器地址 + 配对码

## 2. Android

```powershell
cd F:\open-note-workspace\projects\open-note-canvas-android
$env:JAVA_HOME = "E:\jdk17\jdk-17"
$env:ANDROID_HOME = "C:\Users\Administrator.CHINAMI-3NE749V\AppData\Local\Android\Sdk"
.\gradlew.bat :app:assembleDebug --no-daemon
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

手机/平板同一 APK；服务器地址填 `http://<PC-IP>:5000`（同一局域网）。

## 3. Windows

```powershell
cd F:\open-note-workspace\projects\open-note-canvas-desktop
.\gradlew.bat run
# 打包
.\gradlew.bat packageMsi
```

## 4. macOS

```bash
cd open-note-canvas-desktop
./gradlew packageDmg
# 签名/公证按 Apple Developer ID 流程
```

## 5. 验证顺序

1. 服务端 `/api/health` + admin 登录
2. 生成配对码
3. Android 配对成功，能拉 `tree`
4. 新建 canvas/section/page，写一笔，离线重开
5. 桌面端配对，拉同一份数据
6. 两端轮流编辑，检查 op seq 与 LWW
7. 上传一张图片/PDF，确认 SHA-256 秒传
8. 导出 PDF/zip 备份，恢复

## 6. 当前脚手架状态

- `open-note-canvas-spec`：完整规范（本次交付）
- `my-cloud-server/plugins/canvas`：canvas 插件已并入主服务并启用（tree/CRUD、op-log、快照、资产、回收站；`data/canvas.db`）
- `open-note-canvas-server`：仅保留并入说明，不再单独维护插件代码
- `open-note-canvas-core`：KMP 共享核心已实现并通过 `jvmTest`
- `open-note-canvas-android` / `open-note-canvas-desktop`：Compose 客户端工程已实现，可构建/配对/同步/导出
- `open-note-android` 等旧项目未被修改

## 7. 关键约束

- 不要同步 SQLite 文件
- 不要用 `updated_at` 做同步游标
- 不要用 OneNote `.one` 私有格式
- 服务端不渲染墨迹/PDF
- 自用单用户；多用户 ACL 后续再做

# open-note-canvas-android

自由笔记 Android 客户端（手机/平板）。**新路线，不替换** `../open-note-android`（旧 TipTap HTML 便签）。

单一 `app` 模块，Kotlin + Jetpack Compose（Material 3），通过 composite build（`includeBuild("../open-note-canvas-core")`）复用 `com.opennote.canvas:open-note-canvas-core:0.1.0` 的模型、SQLDelight 本地库、op-log 同步、资产上传与导出格式。

## 技术栈

- Kotlin 2.2.10，AGP 8.10.1，Gradle 8.13 wrapper（`gradle-8.13-bin.zip`）
- Compose BOM 2025.05.01 + Material 3 + activity-compose + lifecycle-runtime-compose
- 本地：SQLDelight 2.1.0（`openAndroidStore(context, "canvas.db")`，与 core 共用 schema）
- 网络：Ktor Client OkHttp 3.0.0（core `CanvasClient` / `SyncEngine` / `CanvasRepository` / `AssetsApi`）
- 持久化会话：`EncryptedSharedPreferences`（`androidx.security:security-crypto`），失败时回退到私有 `SharedPreferences`
- minSdk 26，compileSdk/targetSdk 36，x86_64 模拟器 API 28+ 可运行
- `AndroidManifest.xml`：`INTERNET`、`usesCleartextTraffic="true"`、`WRITE_EXTERNAL_STORAGE`（仅 API ≤ 28，用于导出到 Download）

## 功能

1. **配对（Pair）**：服务器地址（默认 `http://10.0.2.2:5000`）、设备名、配对码 → `CanvasClient.pair`（`POST /api/devices/pair`），保存 token / deviceId / baseUrl / name，随后用带 Bearer 的 `tree()` 校验并拉取树；库页面可 Unpair（保留本地数据）。
2. **本地优先数据**：启动先读 SQLite 本地树再后台刷新；编辑立即写入 SQLite 并入 outbox（`put_block` / `delete_block` / `rename_*` / `create_*` / `set_background`）；每 ~10 秒自动 `syncAll()` + 前台恢复/手动 Sync；状态栏显示设备 ID、outbox 待上传数、上次同步时间与最后同步结果（含 seq）。离线可创建/编辑，重启不丢。
3. **库页面**：Notebook / Section / Page 三栏（窄屏可滚动），新建、重命名、删除（notebook/section/page）、点击页面进入编辑器；顶部 Sync、Export ZIP、Export PDF、Import ZIP、Unpair。
4. **编辑器**：
   - 无限画布：双指缩放/平移（two-finger transform），也可切换 Pan 工具单指平移；缩放按钮 −/+/Reset（25%–800%）。
   - 手写：`pointerInput` + `awaitEachGesture`，记录 `x,y,pressure,time,tilt`（无压感设备 `pressure=1.0`，tilt 暂存 0）；第二根手指落下时取消当前笔迹并进入双指变换（软件掌拒）。
   - 工具：Pen（6 色 × 4 档线宽）、Text、Sticky、**Table**、**List**、**Todo（Checklist）**、Rect、Ellipse、**Line、Arrow、Triangle、Diamond、Star**、Eraser（划过即删）、Select（点选/拖动 + Edit/Delete 按钮）、Pan。工具栏整行可横向滚动，1280×720 下所有按钮可达。
   - **表格 / 列表**：Table 工具点击画布创建 4×4 默认表格（列宽 120、行高 42、rect 480×168）；List 工具点击创建 bullet 列表（3 项、rect 320×140）。创建后自动选中；SELECT 工具下选中 Table/List 后点浮层 **Edit** 打开编辑对话框（表格：逐格编辑文本、± Row/± Col 并重算 rect；列表：多行 items 每行一项、Bullet/Numbered 切换、字号 ±）。保存时通过 `AppState.updateTable/updateList` 以新 clock 调用一次 `repository.saveObject`。
    - **拖动移动（SELECT 工具）**：单指按在对象上即选中并开始拖动（超过 ~4px 阈值后显示实时预览，选中虚线框跟随）；松手时调用一次 `onMoveObject` → `AppState.moveObject(pageId, obj, dx, dy)`，更新 `rect.x/y`（STROKE 同时平移所有 points），分配新 revision/clock 并只入队一条 `put_block`；轻点不移动只选中/取消选中。双指仍取消当前笔迹/拖动并进入平移缩放。
   - **Checklist / 更多形状 / 文本样式**：
     - Todo 工具点击创建 checklist（`listStyle="checklist"`，3 项未勾选，rect 320×140）；渲染在标记列绘制 ~16×16 世界单位圆角方框，选中项画对勾，文本保持悬挂缩进。List 编辑对话框提供 Bullet / Numbered / Checklist 切换与逐项 Checkbox；items 增删时 checked 自动补齐 false / 截断。PDF 导出同 `drawList`。
     - Line / Arrow / Triangle / Diamond / Star 工具在画布上拖拽创建（含实时形状预览）；Line/Arrow 方向按拖拽 `dx*dy<0 ? "trbl" : "tlbr"`，Arrow 在终点绘制填充三角箭头。所有形状可 SELECT 拖动/删除，屏幕与 PDF 共用 `drawShape`。
     - 文本创建/编辑对话框含 Bold / Italic / Underline 开关、字号 ± 与高亮色板（None / Yellow `#FFFFF59D` / Green `#FFC8E6C9` / Blue `#FFBBDEFB` / Pink `#FFF8BBD0`）；选中文本对象后浮层 **Edit** 打开编辑，`AppState.updateText` 以新 clock 单次保存。屏幕与 PDF 共用 `configureTextPaint` + `drawWrappedText`（高亮背景矩形、粗斜体、下划线）。
   - 页面侧栏：Add、切换、重命名（E）、删除（X）、对象数/背景标记。
   - 每次编辑通过 `CanvasRepository.saveObject` / `deleteObject` 持久化并入 outbox。
5. **资产**：
   - Image：`ActivityResultContracts.OpenDocument`（`image/*`）→ 读取字节 → `sha256Hex` → 保存到 `filesDir/assets/<sha256>` → `store.upsertAsset` → `AssetsApi.upload`（init/chunks ≤1MiB + CRC32/complete，服务端已有则跳过）→ 创建 `image` 对象并以 Bitmap 渲染；离线时在后续同步中补传。
   - PDF：`OpenDocument`（`application/pdf`）→ 缓存文件 + `PdfRenderer`（API 26+）统计页数 → 对话框选页（Prev/Next）→ 以 1190px 宽渲染为 Bitmap → PNG 保存并上传 → `repository.setPageBackground(pngSha)` + REST 更新 → 画布以图片为页面背景（同时保留并上传原始 PDF 资产）。对端设备拉取到引用后会按 sha256 从服务端下载资产再渲染。
6. **导出/导入**：
   - `Export ZIP`：`core ExportFormat.export` 生成 SPEC-001 目录（`manifest.json`、`notebooks/<id>/notebook.json`、`pages/<id>/page.json`、`assets/<sha256>`）→ 打包为 `filesDir/exports/canvas-export.zip`；有存储权限时同时复制到 `/sdcard/Download/canvas-export.zip`。结果路径在对话框与 Snackbar 中显示。
    - `Export PDF`：`android.graphics.pdf.PdfDocument` 将每页（背景图、笔迹、形状、文本、便签、图片、**表格网格与单元格文本**、**列表标记与条目**）绘制为 A4 PDF → `filesDir/exports/canvas-export.pdf`（并尝试复制到 Download）。
   - `Import ZIP`：选择 zip → 解压到 `filesDir/import_work/library` → `core ExportFormat.import` → 恢复资产到 `filesDir/assets/<sha256>` 并写入 assets 表 → `store.upsertTree` → 刷新 UI。

### 对象载荷（`CanvasObject.payloadJson`，由客户端定义，服务端不透明）

| kind | JSON |
| --- | --- |
| `stroke` | `{"points":[{"x":Float,"y":Float,"p":Float,"t":Long,"tilt":Float}],"color":ARGB-Long,"width":Float,"tool":"pen"}` |
| `shape` | `{"shape":"rect"\|"ellipse"\|"line"\|"arrow"\|"triangle"\|"diamond"\|"star","color":Long,"width":Float,"fill":false,"direction":"tlbr"\|"trbl"}`（`direction` 默认 `"tlbr"`，旧 JSON 兼容） |
| `text` | `{"text":String,"color":Long,"fontSize":28.0,"bold":false,"italic":false,"underline":false,"highlight":""}`（`highlight` 为 `#AARRGGBB` 或空；旧 JSON 兼容） |
| `sticky` | `{"text":String,"color":Long,"textColor":Long}` |
| `image` | `{"fit":"contain"}` + `asset: AssetRef(sha256,mime,size,pixelWidth,pixelHeight)` |
| `table` | `{"rows":4,"cols":4,"columns":[{"width":120.0},…],"rowHeights":[42.0,…],"cells":[{"r":0,"c":0,"rowSpan":1,"colSpan":1,"text":"","style":{"bold":false,"italic":false,"color":"#FF111827","fill":""}}],"borders":{"width":1.0,"color":"#FF9CA3AF","style":"solid"},"fills":{"header":"#FFF3F4F6","body":"#FFFFFFFF"},"fontSize":16.0,"color":"#FF111827","clip":true}`（`ObjectKind.TABLE`，`layerId="table"`；颜色为 `#AARRGGBB` 字符串；空单元格可省略） |
| `text`（列表） | `{"listStyle":"bullet"\|"numbered"\|"checklist","items":["Item 1","Item 2","Item 3"],"checked":[false,false,true],"color":"#FF111827","fontSize":20.0,"itemSpacing":6.0}`（`ObjectKind.TEXT`，`layerId="ink"`；`checked` 与 `items` 平行，缺省为 false；`InkCodec.listOf` 仅在 JSON 含 `listStyle`/`items` 时识别为列表，`textOf` 对列表 JSON 返回 null） |

表格渲染：表头行 `r==0` 用 `fills.header`、其余用 `fills.body`，`cell.style.fill` 非空覆盖；边框网格按 `borders.width/color/style`；单元格文本内边距约 6 单位、左上对齐、自动换行并按 `clip` 裁切到单元格，表头加粗（`cell.style.bold/italic/color` 生效）。列表渲染：标记列宽约 26 单位（`•` / `1.`/`2.` / checklist 圆角复选框+对勾），文本悬挂缩进换行，行高 ≈ `fontSize*1.35 + itemSpacing`。屏幕渲染与 PDF 导出共用 `Ink.kt` 中的 `drawTable` / `drawList` / `drawShape` / `drawWrappedText`。

坐标：1 世界单位 = 100% 缩放下的 1 像素；页面默认区域 1190×1684（A4 @ 144dpi）。

## 目录

```text
app/src/main/
  AndroidManifest.xml
  res/values/{strings,themes}.xml
  java/com/opennote/canvas/
    MainActivity.kt          # 入口（可选测试 intent extra: pair_base_url / pair_code / device_name）
    AppState.kt              # 会话、同步轮询、库/编辑器/资产/导出状态
    data/SessionStore.kt     # EncryptedSharedPreferences（回退 SharedPreferences）
    data/AssetStore.kt       # filesDir/assets + Bitmap LRU
    data/Ink.kt              # 笔迹/文本/便签/形状 payload 编解码
    data/ExportManager.kt    # SPEC-001 zip 导出/导入 + PdfDocument 导出
    ui/CanvasView.kt         # 手势（单指绘制/双指变换/掌拒）+ Canvas 渲染
    ui/LibraryScreen.kt      # Notebook/Section/Page 库
    ui/EditorScreen.kt       # 画布工具栏 + 页面侧栏
    ui/AppRoot.kt            # 根导航、配对页、对话框
    ui/Theme.kt
```

## 构建与运行（Windows PowerShell）

前置：JDK 17（`E:\jdk17\jdk-17`）、Android SDK（platforms android-36、build-tools）、依赖仓库走阿里云镜像（`settings.gradle.kts` 已配置，`FAIL_ON_PROJECT_REPOS`）。

```powershell
cd F:\open-note-workspace\projects\open-note-canvas-android
$env:JAVA_HOME = 'E:\jdk17\jdk-17'
$env:ANDROID_HOME = 'C:\Users\Administrator.CHINAMI-3NE749V\AppData\Local\Android\Sdk'
# 首次构建会编译 ../open-note-canvas-core（composite build）并下载依赖
.\gradlew.bat :app:assembleDebug --no-daemon
# APK: app\build\outputs\apk\debug\app-debug.apk

$adb = "$env:ANDROID_HOME\platform-tools\adb.exe"
& $adb -s emulator-5576 install -r app\build\outputs\apk\debug\app-debug.apk
& $adb -s emulator-5576 shell pm grant com.opennote.canvas android.permission.WRITE_EXTERNAL_STORAGE   # 可选：导出到 /sdcard/Download
& $adb -s emulator-5576 shell am start -n com.opennote.canvas/.MainActivity
```

## 配对与同步（E2E 流程）

1. 启动服务端（真实端口 5000，或测试用私有实例）：
   ```powershell
   # 私有测试实例示例（DATA_DIR 指向临时目录，端口 5055）
   cd F:\open-note-workspace\projects\my-cloud-server
   $env:DATA_DIR = 'C:\Users\Administrator.CHINAMI-3NE749V\AppData\Local\Temp\opencode\canvas-e2e-5055'
   & .\.venv\Scripts\python.exe -c "from app import create_app; from waitress import serve; serve(create_app(), host='127.0.0.1', port=5055, threads=8)"
   ```
2. 管理员登录拿 token，再生成配对码：
   ```powershell
   $login = Invoke-RestMethod -Uri 'http://127.0.0.1:5055/api/admin/login' -Method Post -ContentType 'application/json' -Body '{"password":"admin123"}'
   $code = (Invoke-RestMethod -Uri 'http://127.0.0.1:5055/api/admin/devices/pair-code' -Method Post -ContentType 'application/json' -Headers @{Authorization="Bearer $($login.data.token)"} -Body '{}').data.code
   ```
3. 标准 AVD 模拟器内访问宿主机回环地址是 `http://10.0.2.2:5055`（真实服务用 5000）。在配对页填入 URL、设备名、配对码，点 **Pair device**。
   - 若使用 LDPlayer 等 VirtualBox 系模拟器，`10.0.2.2` 不可达：先 `adb -s emulator-5576 reverse tcp:5055 tcp:5055`（真实服务用 5000），配对 URL 填 `http://127.0.0.1:5055`（服务端只需监听 127.0.0.1）。
4. 库页面创建 Notebook → Section → Page，点页面进入编辑器，用单指在页面上画一笔；状态栏 pending 减少、last sync 更新。服务端可用 `GET /api/canvas/ops?canvasId=...&sinceSeq=0`（Bearer token）验证 `put_block` op 及 `seq`。
5. 第二台设备（或 `POST /api/devices/pair` 拿第二个 token）同步后可看到相同 Notebook/Section/Page 与对象。

测试辅助：`adb shell am start -n com.opennote.canvas/.MainActivity --es pair_base_url http://10.0.2.2:5055 --es pair_code XXXX-YYYY` 可跳过手工输入完成真实配对调用（使用同一 `pair()` 逻辑）。

## 验证记录（2026-12-16）

环境：Windows + JDK 17 + Android SDK（compileSdk 36 / build-tools 36）；模拟器 `emulator-5576` 为 LDPlayer Android 9（API 28，x86_64，1280×720 @240dpi，即 853×480dp）。私有测试服务端：`my-cloud-server` 的 waitress 实例监听 `127.0.0.1:5055`，临时 `DATA_DIR`；模拟器通过 `adb reverse tcp:5055 tcp:5055` 访问 `http://127.0.0.1:5055`。

- **构建**：`.\gradlew.bat :app:assembleDebug --no-daemon` → `BUILD SUCCESSFUL`；APK `app/build/outputs/apk/debug/app-debug.apk`（约 12.0 MiB）。通过 `includeBuild("../open-note-canvas-core")` 编译并打包 core 0.1.0（Kotlin 2.2.10 / AGP 8.10.1 对齐）。
- **配对（真实 UI 输入）**：Pair 页依次输入 URL、配对码（设备名默认 `Android-<MODEL>`），点击 Pair device → 配对成功，库页状态 `Device f163724c · Pending outbox 0 · Synced: pushed 0, pulled 0, seq 0`。
- **创建与同步**：UI 依次创建 Notebook `PhysicsNotes`、Section `Mechanics`、Page `1`；每步本地立即生效并入 outbox，约 10 秒轮询/手动 Sync 推送。服务端 `GET /api/canvas/ops?canvasId=…&sinceSeq=0` 返回 seq 1..16 单调递增：seq 1 `create_notebook`、2 `create_section`、3 `create_page`、4..6 `put_block(stroke)`、7 `put_block(text)`、8 `put_block(sticky)`、9..10 `put_block(shape)`、11 `put_block(stroke)`、12 `put_block(image)`、13 `set_background`、14 `rename_notebook`（设备 f163724c）；15 `rename_notebook`、16 `put_block(stroke)`（第二设备 864d9d6e）。
- **编辑器**：单指 `swipe` 生成笔迹并渲染；Text/Sticky/矩形/椭圆/取消选择等工具可用；工具栏含 6 色 × 4 线宽、缩放 −/+/Reset（51% 截图）；页面侧栏显示 `10 obj · bg`。
- **资产**：`+ Image` 选择 `sample-image.png`（480×300）→ 插入对象并显示；`+ PDF` 选择 2 页 `sample.pdf` → 对话框显示 `Pages in document: 2`、Prev/Next → 选第 1 页 → 渲染为 1190px 宽 PNG 并设为页面背景，侧栏标记 `bg`。`files/assets/` 出现 3 个 blob（PNG 图 5351B、渲染 PNG 33269B、原 PDF 1070B）；服务端 `assets/init` 对三个 sha256 均返回 `exists=true`。
- **导出**：`Export ZIP` → `files/exports/canvas-export.zip`（29203B，6 项：`manifest.json`、`notebooks/<id>/notebook.json`、`pages/<id>/page.json` 含 9 个对象 + background、`assets/`×3）；`Export PDF` → `files/exports/canvas-export.pdf`（47095B，`%PDF-1.4`，1 页 595×842pt）。结果对话框与 Snackbar 均显示完整路径。
- **导入**：把导出 zip 放回 `/sdcard/Download/`，在库页把 Notebook 改名为 `TempRename` 后点击 `Import ZIP` 选择该 zip → 提示 `Import complete: Notebooks: 1, pages: 1, objects: 9, Assets restored: 3`，标题恢复为 `PhysicsNotes`，对象/资产恢复。
- **离线与持久化**：停止私有服务端后绘制一笔 → `pending 1 · Offline / sync failed: Connection reset`；`am force-stop` 后重启 → 本地仍为 10 个对象、pending 1，离线笔迹存在；重启服务端并点 Sync → `Sync OK: pushed 1, pulled 1 (seq 16)`，pending 0。
- **第二设备**：`pm clear` 后以新配对码重新配对（新 deviceId `864d9d6e`）→ `pulled 14, seq 14`，库页自动出现 `TempRename / Mechanics / Page 1 · 9 object(s) · PDF/image`；打开页面后从服务端下载图片与 PDF 背景资产（`files/assets/` 出现对应两个 blob）并完整渲染。
- **截图**：`screenshots/library.png`（库页，已同步）、`screenshots/editor.png`（编辑器 51% 视图，含 PDF 背景/图片/便签/笔迹/形状）、`screenshots/editor-offline.png`（离线绘制，pending 1 / sync failed）。
- **注意**：本机 LDPlayer ROM 上即使已 `pm grant WRITE_EXTERNAL_STORAGE`，应用进程写 `/sdcard/Download/` 仍被内核拒绝（`FileNotFoundException: Permission denied`，logcat 标签 `CanvasExport`；`run-as` shell 却能写），因此导出时 Download 副本回落为“not permitted”，`filesDir/exports/` 主路径正常；真实 AVD 上应可复制成功。

## 表格 / 列表与拖动（2026-12-16 增量）

**用法**

1. 编辑器工具栏横向滚动到 **Table** / **List**，点选后在画布点击放置（对象左上角位于点击的世界坐标，创建后自动选中；工具行为与 Text/Sticky 一致）。
2. 切到 **Select**，点选对象后右上浮层显示 `Selected: Table` 或 `Selected: List`，点 **Edit** 打开编辑对话框：
   - 表格：逐格编辑单元格文本（顶部行加粗），`+ Row` / `- Row` / `+ Col` / `- Col` 调整行列并自动重算 `rect.w = sum(columns.width)`、`rect.h = sum(rowHeights)`；保存调用 `AppState.updateTable` → 新 clock 一次 `repository.saveObject`。
   - 列表：多行文本框每行一个 item，`Bullet` / `Numbered` 切换，字号 `-` / `+`；保存调用 `AppState.updateList` → 新 clock 一次 `repository.saveObject`。
3. 在 **Select** 下按住对象拖动：按下即选中并开始拖动，超过 ~4px 显示实时预览（选中虚线框跟随），松手调用一次 `onMoveObject` → `AppState.moveObject(pageId, obj, dx, dy)`：`rect.x/y` 加上取整后的 delta（STROKE 同时平移全部 points），分配新 revision/clock 并入队一条 `put_block`；轻点不移动只选中/取消选中。双指手势随时取消拖动/笔迹并平移缩放，Pan 工具不受影响。
4. 导出：PDF 通过 `Ink.kt` 共享的 `drawTable`/`drawList` 绘制网格、填充、边框、单元格文本与列表标记/条目；ZIP 导出/导入原样保留 `payloadJson`（表格/列表对象可随导入恢复）。

**构建验证（2026-12-16）**

- `$env:JAVA_HOME='E:\jdk17\jdk-17'; $env:ANDROID_HOME='...\Android\Sdk'; .\gradlew.bat :app:assembleDebug --no-daemon` → `BUILD SUCCESSFUL`；APK `app/build/outputs/apk/debug/app-debug.apk`（12,663,044 字节，2026-12-16 23:27 构建，包含全部表格/列表/拖动/导出改动）。
- 已与 `open-note-canvas-desktop` 的 `TablePayload` / `ListPayload` 字段名、默认值、`listOf` 检测逻辑（含 `items` 或 `listStyle` 即识别）逐项对照一致。

**模拟器 E2E 状态（未完成）**

- 私有 5057 waitress 服务端（临时 `DATA_DIR`）启动正常，已生成配对码并通过 `am start` 测试 extra 完成真实配对（服务端 `/api/admin/devices` 出现设备 `TablePad`），APK 安装成功。
- 随后 LDPlayer `emulator-5576` 出现系统级故障：`surfaceflinger` 处于 D 状态，`input tap` / `screencap` / `uiautomator dump` 全部挂起，`system_server` 出现 `crash_dump helper failed to exec`。`adb reboot` 无响应；与 lead 协同 `ldconsole quit/launch --index 11` 失败后尝试了干净实例 10 与 0，所有实例均停在 loading（`state=2`）、adb offline，无法再次进入系统。
- 因此表格/列表创建、Select 拖动、`GET /api/canvas/ops` 校验、单元格编辑/列表切换、force-stop 重启持久化与截图（`screenshots/table-list-*.png`）均未能在模拟器上执行；私有服务端已停止、临时配对数据已清理。模拟器恢复后可按上述用法与 `contract/table-list` 的验证步骤补测。

## 内容增强包（Checklist / 更多形状 / 文本样式，2026-12-17）

**新增/变更**

- `data/Ink.kt`：`ListPayload.checked`（并行数组，缺省 false；`normalized()` 补齐/截断）、`ShapePayload.direction`（默认 `tlbr`）、`TextPayload.bold/italic/underline/highlight`；`drawList` 绘制 checklist ~16×16 圆角复选框与对勾；新增共享 `drawShape`（rect/ellipse/line/arrow/triangle/diamond/star，箭头填充、方向支持、fill 选项）、`configureTextPaint`（粗/斜/下划线）与 `drawWrappedText` 高亮矩形；`defaultChecklist`。
- `ui/CanvasView.kt`：`Tool.TODO/ LINE / ARROW / TRIANGLE / DIAMOND / STAR`，所有形状拖拽实时预览（含方向），处理 Todo 点击创建；屏幕渲染使用共享 `drawShape` 与样式化文本；SELECT 拖动预览对 checklist/形状/文本统一按 rect 偏移。
- `AppState.kt`：`addChecklist`（3 项未勾选，rect 320×140）；`addShape` 按 `dx*dy<0` 设置 `trbl`/`tlbr`；`updateList` 归一化 checked；新增 `updateText`（新 clock 单次 `saveObject`）；`confirmText` 支持文本样式参数。
- `ui/EditorScreen.kt` / `ui/AppRoot.kt`：List 编辑对话框增加 Checklist 切换与逐项 Checkbox；新增选中文本对象的 **Edit** 对话框；新建/编辑文本均提供 Bold/Italic/Underline、字号 ±、Highlight 色板。
- `data/ExportManager.kt`：PDF 导出复用共享 `drawShape`、`drawList`、`configureTextPaint` + `drawWrappedText`，输出 checklist 复选框、新形状与样式化文本（粗斜体、下划线、高亮背景）。

**构建验证（2026-12-17）**

- `$env:JAVA_HOME='E:\jdk17\jdk-17'; $env:ANDROID_HOME='...\Android\Sdk'; .\gradlew.bat :app:assembleDebug --no-daemon` → `BUILD SUCCESSFUL`（45s）；APK `app/build/outputs/apk/debug/app-debug.apk`（12,746,902 字节 / 12.16 MiB）。

## 已知限制 / 说明

- 手写使用 Compose `pointerInput` + `Canvas`（未引入 `androidx.ink` / pdfiumandroid）；PDF 用平台 `PdfRenderer` 渲染为位图作为页面背景，未做按需分页缓存/文本目录。
- 文本/便签/形状为简化实现（单行字号近似、无富文本编辑；对象删除为 tombstone op）。
- 无撤销栈；后台同步使用应用内 10 秒轮询 + 前台恢复 + 手动按钮（未接 WorkManager）。
- 同一对象并发编辑依赖 core LWW（clock, deviceId）；改名/删除同时尽力调用 REST 更新，树刷新仅插入本地缺失项，不覆盖本地较新状态。
- 导出 PDF 仅渲染页面默认区域 1190×1684 世界坐标内的内容（超出部分会裁切）。
- 第三方依赖仅业务所需；无遥测、无广告、无账号体系（仅设备配对码）。

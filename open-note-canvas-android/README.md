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

## 云端图书馆（Cloud Library，2026-12-20 增量）

首页顶层增加 **Notes | Cloud Library** 切换（`ui/LibraryScreen.kt`），原 Notes 三栏/同步/导入导出/Unpair 保持不变。Cloud Library 复用配对会话的 `baseUrl`/`token`（不新增配对界面），所有网络调用直接使用 core 共享 `com.opennote.canvas.core.LibraryApi`（无 Retrofit/Gson/Hilt）；遇到 401（`ApiException.code == 10401`）调用 `app.unpair()` 回到配对页并保留本地 Canvas 数据，同时清空图书馆状态；Unpair 也会清空图书馆状态。

- **状态**：`library/CloudLibraryState.kt`（普通类 + Compose `mutableStateOf` + 协程；被 `AppState.cloudLibrary` 持有），含视图（全部/收藏/最近/回收站/搜索）、面包屑、folders/files/favorites/recent/trash、loading/error、搜索防抖 350ms/回车/清空、移动目标列表、上传队列（进度/取消/重试）、下载进度、预览请求与消息；`library/DownloadHelper.kt` 负责保存到 `Downloads/MyCloudLibrary`（API 29+ MediaStore；API 26-28 公共 Download，失败回退应用外部 Download 目录）。
- **UI**：`ui/CloudLibraryScreen.kt`（顶栏搜索/刷新、All Files/Favorites/Recent/Trash 标签、面包屑、文件夹/文件行、回收站、下载进度条、上传队列）、`ui/CloudLibraryDialogs.kt`（新建/重命名/移动/确认对话框）、`ui/CloudLibraryPreview.kt`（全屏预览：PDF `PdfRenderer` 翻页、TXT 解码可滚动复制、Markdown、Word；保留下载按钮）、`ui/CloudLibraryMarkdown.kt`（只读安全渲染）、`ui/CloudLibraryWordPreview.kt` + `assets/word-preview/`（离线 WebView + docx-preview，appassets 白名单、禁止跳转、50MB 上限）。
- **功能**：文件夹新建/重命名/移动/删除；文件点击名称预览（PDF/TXT/MD/docx）、`.doc/.ppt/.pptx` 仅下载并显示 `Download only` 徽标；下载、收藏/取消、重命名（保留/自动补扩展名）、移动、替换上传（确认覆盖 + 同扩展名校验 + rev；409 展示服务端 msg）、删除；回收站恢复/彻底删除（文件夹文案说明内部文件保留为未归档回到根目录）/清空；点击/预览/下载前调用 `/open`（失败忽略）。
- **上传**：SAF `OpenMultipleDocuments`（`*/*` 后校验 `.doc/.docx/.ppt/.pptx/.pdf/.txt/.md/.markdown`、非空、≤500MB，无需存储权限）；查询 `DISPLAY_NAME`/`SIZE`；从 `ContentResolver` 按分片（默认 4MB）流式读取，每片有界载入后调用 `LibraryApi.uploadChunk`（顺序分片；不整文件入内存）；处理 `exists:true` 秒传与 `haveBlocks` 跳过已传分片；`complete` 后刷新。替换上传用 `OpenDocument` → `uploadInitReplace(fileId, totalSize, rev)` → 分片 → `complete`。
- **预览**：PDF 带 token 流式下载到 `cacheDir/library-preview/` 后 `PdfRenderer` 渲染当前页（限制像素/最大边），上/下一页/页码，关闭释放并删除临时文件；TXT 读取前 4MB 按 UTF-8(BOM)→GB18030→容错回退解码并提示截断；Markdown 不执行原始 HTML、不联网渲染（仅 http/https 链接）；`.docx` 超 50MB 拒绝预览，离线 WebView 渲染（`AndroidWordPreview` 最小 JS bridge，关闭销毁 WebView 并删临时文件，支持错误/重试）。
- **说明**：core `LibraryApi.uploadChunk` 参数为 `ByteArray`，因此上传每片为“按偏移从 ContentResolver 流式读取到不超过分片大小的内存缓冲再交给 core”，不整文件读入；本阶段不含 PDF 标注。

## PDF 标注 Reader（阶段 2，2026-12-20 增量）

Cloud Library 中点击/预览 PDF 现在进入带标注的 **PDF Reader**（全屏覆盖层），替代阶段 1 的只读 PDF 预览；TXT/MD/docx 预览与 `.doc/.ppt/.pptx` 仅下载行为不变，Reader 顶栏保留 **Download** 下载原文件入口。

- **依赖**：`app/build.gradle.kts` 新增 `com.tom-roush:pdfbox-android:2.0.27.0`（仅用于文本层坐标提取；页面显示继续用 `android.graphics.pdf.PdfRenderer`）。`PdfBoxResources.ensureInitialized(context)` 在首次打开文档前调用 `PDFBoxResourceLoader.init(appContext)`。
- **`library/PdfAnnotations.kt`**（纯函数/常量）：`PdfReaderTool`（highlight/underline/strikeout/ink/note）；调色板（黄 `#FFD85A`、绿 `#A8E6A3`、蓝 `#9CCBFF`、粉 `#FFB3C7`、红 `#FF8A80`）；默认 opacity（highlight 0.4 / 其它 1.0）与 width 2.5；id 生成 `"an"+UUID`（匹配 `^[A-Za-z0-9_-]{4,80}$`）；归一化 rect/point；框选→按行聚类 rects + quote（中心点落入选框、y 中心聚类、按 x 排序、行间 `\n`、CJK 不插空格）；ink 点过滤/最短笔画；anchor JSON 编解码（`rects`/`strokes`/`x,y`/`{}`）；`PdfPageGeometry` 旋转/cropbox 归一化换算；标注摘要/排序。
- **`library/PdfTextLayer.kt`**：`PDFTextStripper` 子类在 `writeString(text, textPositions)` 收集每个词/行片段的 `TextPosition`（`getXDirAdj/getYDirAdj` 为 cropbox 局部、左上原点坐标；用 `heightDir/fontSizeInPt` 还原基线上下字形框），再按页面 `/Rotate` 映射到显示页面归一化 0..1（与 `PdfRenderer` 位图布局一致）；每页懒加载并缓存于 `PDDocument` 会话。PdfBox-Android 打不开/提取失败的 PDF 自动降级：仍可阅读/墨迹/便签/书签，文本工具给出 “Text selection unavailable” 提示且不崩溃。
- **`library/PdfSession.kt`**：`PdfRenderer` 渲染会话（拥有 `PdfRenderer` + `ParcelFileDescriptor` + 缓存临时 PDF），整页 fit 到可用区域并限制像素（≤4M px、最长边 2400）防 OOM；关闭时释放并删除临时文件。原 `CloudLibraryPreview.kt` 中的只读 PDF 分支已移除。
- **`library/PdfReaderState.kt`**：Reader 状态（Compose `mutableStateOf` + 自有协程 scope）：下载 PDF（进度/错误重试，调 `/open`）→ 打开 `PdfSession` → 并行初始化 `PdfTextLayer` 与拉取 `LibraryApi.annotations`；`sha256` 与当前 `LibraryFile.sha256` 不一致时显示 “File content has changed. Go back and refresh.”、隐藏并禁止保存标注；一致则载入列表。`saveAnnotation`/`deleteAnnotation`/`clearAnnotations` 均走 `CloudLibraryState` 的 core `LibraryApi` 包装（复用 401 → `AppState.unpair()` 与 Toast 消息通道），成功后更新本地列表，409 内容变更提示并切到冲突态；不做离线 outbox。退出/重试/关闭时取消协程、释放 `PdfRenderer`/PFD/临时文件与 `PDDocument`。
- **`ui/PdfAnnotationReader.kt`**：全屏 Reader 覆盖层。顶栏：Close、文件名、页码 `n / pageCount`、Prev/Next、☆/★ Bookmark、Annotations(n) 面板开关、Download；工具行 Highlighter/Underline/Strikeout/Pen/Note；5 色圆点调色板与 Saving 状态；底部提示行按当前工具/文本层状态给出操作说明。
  - 页面：`BoxWithConstraints` 内整页 fit 显示 `PdfRenderer` 位图，`Canvas` 按归一化坐标叠加绘制标注（highlight 半透明填充、underline 底边线、strikeout 中线、ink polyline 线宽 = DTO width(PDF pt) × 显示页宽 px / 页面宽 pt、note 圆点标记），并绘制框选临时矩形与实时笔迹。
  - 文本选择：Highlighter/Underline/Strikeout 模式下触摸 down/move/up 拖拽框选（`detectDragGestures`），归一化矩形交给 `PdfTextSelection.select`；为空提示不创建，非空以当前颜色/模式对应 kind 立即保存（`anchor={"rects":[...]}`、quote、opacity 0.4/1.0、width 2.5）；文本层加载中自动等待结果。文本层不可用时提示改用 Pen/Note。
  - Pen：单指拖动收集归一化点（最小点距 0.004、最短路径 0.012，过滤过密/过短笔画）→ 一条 `ink` 标注（`anchor={"strokes":[[[x,y],...]]}`），松手立即保存；Note：点击页面弹多行输入框，非空保存 `kind=note, anchor={x,y}`；Bookmark：按当前页已有 bookmark 切换添加/删除（删除最早一个），失败保持原列表并提示。
  - Annotations 面板：底部展开面板，按页排序列出 kind/页码/quote 或 note/ink 摘要；点击跳转对应页并收起；每项 Delete、Clear all（确认后清空）、Refresh、空/错误/加载状态。
- **单测**：新增 `app/src/test/java/com/opennote/canvas/library/PdfAnnotationsTest.kt`（JUnit 4，9 项）覆盖调色板/默认值/id、归一化、文本选择（多行聚类/英文空格/CJK/中心点包含）、ink 过滤、anchor 往返、页面旋转 0/90/180/270 映射、摘要/排序。
- **校对**：用 `Fancy_Word_MCP_Demo.pdf` 与 PyMuPDF 逐行比对：Apache PDFBox 2.0.27（与 pdfbox-android 2.0.27.0 同 API/算法）按上述公式提取的文本片段与 PyMuPDF 行 bbox 归一化 IoU 多数 0.94–0.99（第 0 页均值 0.983、最小 0.968），全部坐标在 0..1；另用带 cropbox 偏移的合成 PDF 验证 rotation 0/90/180/270 下的归一化坐标与 PyMuPDF `rotation_matrix` 显示坐标一致（误差 <1pt）。
- **验证**：`:app:assembleDebug --no-daemon` BUILD SUCCESSFUL；`:app:testDebugUnitTest --no-daemon` BUILD SUCCESSFUL（9 tests, 0 failed）。模拟器 EGL/adb 不稳定，未做真机/模拟器交互测试。
- **已知限制**：阶段 2 当时不导出带标注 PDF（阶段 2.1 已补充，见下节）；文本层依赖 PDF 内嵌文本（扫描件/无 ToUnicode 字体的 PDF 无法框选高亮，仍可墨迹/便签/书签）；仅支持单指框选/绘墨（固定整页 fit + 翻页按钮，不做缩放/滚动）；页内旋转 90° 的非水平文本坐标可能不精确；同一页最多一个 bookmark 由 UI 保证（切换时删除第一个）。

## 导出带标注 PDF（阶段 2.1，2026-12-21 增量）

PDF Reader 顶栏新增 **Export PDF**（在文件名与 Download 之间，导出中显示 `Exporting…` 并禁用），按 `原名去掉 .pdf + " (annotated).pdf"` 保存到 `Downloads/MyCloudLibrary/`；原 **Download** 仍下载无标注原文件，原文件/临时缓存 PDF 只读不修改。

**新增/修改文件**

- `library/PdfExport.kt`（新增）：`PdfAnnotatedExporter`，采用 **PdfBox-Android 2.0.27.0 向量方案**（PDFBox 2.x API，无需回退 `PdfDocument` 栅格化）：`PDDocument.load(临时 PDF)` → 逐页 `PDPageContentStream(doc, page, AppendMode.APPEND, true, true)` 追加 overlay → `PDDocument.save(output)`；无标注时仍输出合法副本。`exportDocument` 为内部入口（不初始化 Android 资源，供 JVM 单测）；`export(context, ...)` 先调用 `PdfBoxResources.ensureInitialized`。
  - highlight：`PDExtendedGraphicsState` 的 `strokingAlphaConstant/nonStrokingAlphaConstant = opacity`（默认 0.4）+ `addRect/fill`，原文字仍可提取。
  - underline：每个 rect 显示底边（`y1`）画线；strikeout：垂直中线（`(y0+y1)/2`）画线；线宽 = `max(width, 1.2)pt`（默认 2.5）、round cap。
  - ink：每 stroke 折线，线宽 = `annotation.width`（默认 2.5pt），round cap/join，颜色 `#RRGGBB`（无效颜色回退调色板默认黄）。
  - note：内容流绘制可见标记（外圈 30% 透明光晕 + 实心圆 + 白色描边 + 两条白色短线，半径 `min(displayW, displayH) * 0.02` 限制 4–12pt），并追加标准 **`PDAnnotationText`**（`/Contents` = note 文本、`/T = Note`、`/Subtype /Text`、`/Rect` 覆盖标记、颜色、`Print` 标志、`/Name /Note`）；单条注释对象创建失败不影响已绘制的可见标记与整体导出。
  - bookmark：`PDDocumentOutline` + `PDOutlineItem`，标题 `Bookmark p.N`，同页多个依次 `Bookmark p.N (2)`、`(3)`，目标为对应页（保留原文档已有大纲并追加）；超页码标注忽略。
- `library/PdfAnnotations.kt`（修改）：新增 `exportAnnotatedName(name)`（`.pdf` 后缀大小写不敏感，无后缀直接追加 ` (annotated).pdf`）、`PdfUserRect`、`PdfExportGeometry`（`rgb01`、`opacity01`、`strokeWidthPt`、`bookmarkTitle`、`displayPointToPdfUserSpace`、`displayRectToPdfUserSpace`）。
- 坐标/旋转换算：`PdfExportGeometry` 为 `PdfPageGeometry` 的逆变换——把显示页（已应用 `/Rotate`）左上原点归一化坐标还原为 crop 局部点（0/90/180/270），再转为 PDF 用户空间 `x = cropLLx + cx`、`y = cropURy - cy`；完整处理 CropBox 偏移与尺寸（`page.cropBox` 的 lowerLeft/upperRight），MediaBox 作为缺省 crop。下划线/删除线端点与墨迹点逐点映射（90°/270° 页自动变为竖线），note 注释 `/Rect` 用显示方框逆映射得到。
- `library/PdfSession.kt`（修改）：暴露只读 `sourceFile` 供导出读取。
- `library/PdfReaderState.kt`（修改）：`PdfReaderUiState` 新增 `exporting` / `exportNotice` / `exportError`；`exportAnnotatedPdf()` 校验 PDF 已加载、`annotationsLoaded && !annotationsLoading`、`annotationsError == null`、`!shaMismatch`（否则提示并中止，不导出缺标注 PDF）；在 `io` 上后台导出，通过 `DownloadHelper.openDownloadStream(context, name, "application/pdf", "MyCloudLibrary")` 写入 `Downloads/MyCloudLibrary`，成功后 `finishMediaStore` 并提示 `已导出到 Downloads/MyCloudLibrary/<name>`；失败 `abortMediaStore`、API 26–28 删除半成品文件并提示 `导出失败：...`；导出中拒绝重复点击；`start()`/`close()` 取消导出任务。
- `library/DownloadHelper.kt`（修改）：新增 `legacyDownloadFile`、`uniqueLegacyName`（仅 API 26–28：`name (1).ext` 避免覆盖已有文件；API 29+ 由 MediaStore 处理重名）。
- `ui/PdfAnnotationReader.kt`（修改）：顶栏第一行新增 `Export PDF` 按钮（`11.sp` 紧凑样式，文件名 `weight(1f)` 收缩，窄屏不挤掉按钮），导出中禁用；顶栏下方显示导出进度条、成功/失败横幅，调色板行显示 `Exporting PDF...`。
- `app/build.gradle.kts`（修改）：新增 `testOptions { unitTests.isReturnDefaultValues = true }` 以便 pdfbox-android 在本地 JVM 单测中运行。
- 测试：`app/src/test/.../PdfExportTest.kt`（新增 5 项纯函数：导出命名、旋转 0/90/180/270 + CropBox 偏移的 rect/point 正逆映射与精确值、颜色/透明度/线宽/书签标题）；`PdfExportJvmTest.kt`（新增 3 项 JVM PDFBox 测试：无标注导出页数/原内容流文本操作符不变/输入字节不变；含 highlight/underline/strikeout/ink/note/bookmark 导出后重新加载校验原内容流、追加 overlay 操作符、`PDAnnotationText` contents/标题/矩形位置、大纲标题；`/Rotate 90` 页 ink 操作符坐标 `(150,200)->(300,400)` 与 note 注释矩形中心 `(60,80)`）。原 `PdfAnnotationsTest.kt` 9 项保持全过。

**验证（2026-12-21）**

- `JAVA_HOME=E:/jdk17/jdk-17; ANDROID_HOME=...\Android\Sdk; .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --no-daemon` → `BUILD SUCCESSFUL`（30s）；APK `app/build/outputs/apk/debug/app-debug.apk` 22,731,484 字节（21.68 MiB），2026-12-21 08:20:28。
- 单测 17 项全部通过（`PdfAnnotationsTest` 9 + `PdfExportTest` 5 + `PdfExportJvmTest` 3，0 failed）。
- **未做设备实测/像素渲染验证**：本地 JVM 无 Android 资源（`PDFBoxResourceLoader`），`PDFTextStripper` 无法在 JVM 初始化，故文本保留通过解码内容流验证原始 `Tj` 操作符未变；页面渲染像素采样未在 JVM 执行。模拟器 EGL/adb 不稳定，Android 端导出未做真机/模拟器交互测试（首次真机使用时建议核对 highlight 透明度、note 标记与旋转页位置）。
- 备注：PDFBox 2.x 在 `APPEND + resetContext=true` 时会把原内容流包在 `q`/`Q` 之间（输出为 `q`、原内容、`Q + overlay` 三个内容流），原内容与文字不受影响；note 标准注释在部分阅读器中可能不显示图标，但页面内容流中的可见标记始终存在。

## 标注体验补全 1（Undo/Redo + Eraser + Note 编辑）（2026-12-21 增量）

复用服务端既有 `PUT /api/library/annotations/<id>`（同 id `rev=null` 可复活/恢复）与幂等 `DELETE`，服务端/core 无改动。

**新增/修改文件**

- `library/PdfAnnotations.kt`（修改）：
  - `PdfReaderTool` 新增 `ERASER("eraser", "Eraser")`（`isTextSelection=false`，不参与 Highlighter/Underline/Strikeout 框选）。
  - 新增纯函数 `PdfEraser`：`hitTest(point, annotations, pageWidthPt, pageHeightPt, ...)` 与 `inkThreshold(widthPt, pageWidthPt)`。highlight/underline/strikeout 命中任一 rect（含边界，容差 `0.004`）；ink 命中任一线段距离 ≤ `max(0.015, (width / pageWidthPt) * 1.5)`；note 命中 note 点距离 ≤ `0.035`；bookmark 不参与；多命中按“到图形距离 → 到中心距离 → 列表顺序”选最近。输入点先 clamp 归一化。
  - 新增纯 Kotlin 历史模型：`AnnotationHistoryAction`（`Create(snapshot)` / `Delete(snapshot)` / `EditNote(id, beforeNote, afterNote)`）与 `AnnotationHistory`（undo/redo 双栈，默认上限 50，新 push 清空 redo，`peekUndo/peekRedo`、`completeUndo/completeRedo` 仅在远端成功后移动栈、`clear`）。
- `library/CloudLibraryState.kt`（修改）：`readerSaveAnnotation` 新增可选 `rev: Int? = null` 并透传 `LibraryApi.saveAnnotation`（供便签编辑带当前本地 rev；创建/复活仍为 null）。
- `library/PdfReaderState.kt`（修改）：
  - `PdfReaderUiState` 新增 `annotationOpBusy`、`canUndo`、`canRedo`；`saveAnnotationRemote` 增加 `rev: Int?` 参数。
  - 所有修改类操作（框选/墨迹/便签新建/书签切换/删除/Clear all/Undo/Redo/编辑便签/橡皮擦）在 `isBusy`（`annotationOpBusy || savingCount>0 || bookmarkBusy || deletingIds 非空 || clearing`）时拒绝；期间本地列表只在服务端成功后更新，失败保持列表与历史栈不变并提示 msg/409（409 提示刷新，内容变更 409 切冲突态并清历史），401 沿用 unpair。
  - 创建成功 push `Create(返回 DTO)`；删除（面板/Eraser/书签关闭）成功 push `Delete(快照)`；`editNote(annotation, newText)` trim 非空、同 id/字段仅改 `note`、`rev=当前本地 rev`、成功用返回 DTO 更新列表并 push `EditNote(id, before, after)`（文本未变不发请求）。
  - `undo()/redo()`：`Create` Undo→`deleteAnnotation` / Redo→`saveAnnotation(同 id, rev=null)`；`Delete` Undo→`saveAnnotation(同 id, rev=null)` 复活 / Redo→`deleteAnnotation`；`EditNote` Undo/Redo→`saveAnnotation(同 id, 仅改 before/after note, rev=当前本地 rev)` 并用返回 DTO 更新列表；成功后移动栈指针，不再入栈；失败保留栈。
  - `eraseAt(x, y)`：仅在标注已加载、sha 一致时对当前页标注调 `PdfEraser.hitTest`，未命中轻提示不删，命中走统一删除流程（可 Undo）。
  - 历史清空：`start()`/`refreshAnnotations()`/`clearAllAnnotations()` 成功/`close()`；Clear all 不入历史；导出阻塞条件与读取当前列表逻辑不变（导出自然使用编辑后的 note）。
- `ui/PdfAnnotationReader.kt`（修改）：可横向滚动的工具行最前新增 **Undo / Redo** 按钮（空栈/加载中/忙/冲突/错误时禁用），工具行自动包含 **Eraser**；Eraser 模式点击页面走 `eraseAt`（不触发框选/墨迹/便签），底部提示与颜色行 `Saving...` 适配；Annotations 面板 `note` 条目新增 **Edit** 按钮，复用 `NoteInputDialog`（新增 `initialText`/`title` 参数，预填当前 note，空文本禁用 Save）→ `editNote`；其余导出/下载/翻页/框选/墨迹/新建便签/书签不变。
- `app/src/test/.../PdfAnnotationsTest.kt`（最小适配）：工具 kind 断言排除新增的 `ERASER`，并断言其 label 与 `isTextSelection=false`；原 9 项其余断言不变。
- `app/src/test/.../PdfAnnotationUxTest.kt`（新增 9 项）：Eraser 命中测试（rect 内/边界/容差/外、underline/strikeout、ink 近/远及宽度阈值、note 近/远、bookmark 不参与、多命中择近、ink 优先于非零距离 note）；历史栈（push/peek/undo/redo、新操作清 redo、50 条上限丢弃最旧、Create/Delete/EditNote 序列、clear）。

**验证（2026-12-21）**

- `JAVA_HOME=E:/jdk17/jdk-17; ANDROID_HOME=...\Android\Sdk; .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --no-daemon` → `BUILD SUCCESSFUL`；APK `app/build/outputs/apk/debug/app-debug.apk` 22,736,952 字节（21.68 MiB），2026-12-21 08:58:25。
- 单测 26 项全部通过（原 17 项：`PdfAnnotationsTest` 9 + `PdfExportTest` 5 + `PdfExportJvmTest` 3；新增 `PdfAnnotationUxTest` 9；0 failed）。
- 未做模拟器/真机交互验证（模拟器仍不稳定）；Undo/Redo/Eraser/EditNote 的远端调用链通过代码路径与纯逻辑/编译验证，未做真实服务端 E2E。

## Reader 导航与缩放增强（缩略图 / 内置大纲 / 缩放平移，2026-12-21 增量）

**新增/修改文件**

- `library/PdfViewport.kt`（新增，纯函数）：`PdfZoom`（`MIN=1.0`、`MAX=4.0`、`STEP=1.25`、`clamp/zoomIn/zoomOut/percent`）与 `PdfViewport`（`fitScale`、`displayRect`、`clampPan`、`viewportToNorm`、`normToViewport`）。显示页矩形 = fitSize × zoom，居中于视口并偏移 pan；`clampPan` 在 zoom≤1 时强制 (0,0)，否则每轴限制为缩放页溢出视口的一半；`viewportToNorm` 输出 0..1 归一化坐标（clamp），与现有标注坐标系一致。
- `library/PdfOutline.kt`（新增）：`PdfOutlineEntry(title, pageIndex, children)`、`PdfOutlineRow`；`PdfOutline.load(context, file)` 在 IO 上用 PdfBox-Android `PDDocument.load` → `documentCatalog.documentOutline` 遍历 `PDOutlineItem`（`firstChild/nextSibling`），经 `findDestinationPage` + `pages.indexOf`（回退 `retrievePageNumber`）解析页索引，跳过无效/缺失目标，限制总数 500 / 深度 8，解析后关闭文档；打不开/无大纲/异常均静默降级为空列表。`PdfOutline.flatten(entries, collapsed)` 为纯函数（缩进 depth、可折叠 key、无大纲空列表），供 JVM 单测。
- `library/PdfSession.kt`（修改）：抽出内部 `renderLocked`（串行锁不变）；保留 `renderPageFit`（4MP / 2400 上限）行为；新增 `renderPageForZoom(index, availW, availH, zoom)`（按 fit 视口 × zoom 渲染当前页，上限 8MP / 最长边 3200，zoom clamp 1..4）与 `renderThumbnail(index, 132, 180)`（上限 0.3MP / 512）；`THUMB_WIDTH_PX=132`、`THUMB_HEIGHT_PX=180`。`close()` 仍释放 PdfRenderer/PFD 并删除临时文件。
- `library/PdfAnnotations.kt`（修改）：`PdfReaderTool` 新增 `PAN("pan", "Pan")`（`isTextSelection=false`，不触发框选/墨迹/Note/Eraser）。
- `library/PdfReaderState.kt`（修改）：`PdfReaderUiState` 新增 `zoom/panX/panY`、`outline/outlineLoading`、`thumbnails/thumbnailFailed`、`panelTab`（`PdfPanelTab`：Annotations/Pages/Outline）；新增 `zoomIn/zoomOut/resetZoom`（Fit：zoom=1、pan=0）、`panBy`（调用 `PdfViewport.clampPan`）、`setPanelTab`、`requestThumbnail`（惰性按需渲染、上限缓存 48 项、失败记录占位、`start()/close()` 取消任务并清理）；`setViewport` 重新 clamp pan 并按当前 zoom 重渲染；`renderCurrent` 在 zoom>1 时调用 `renderPageForZoom`，取消旧 renderJob + `renderSeq` 丢弃旧结果（渲染中保留旧位图）；`goToPage` 切页重置 zoom=1/pan=0；`start()` 下载打开后后台 `startOutlineLoad` 解析大纲（不阻塞页面显示，`loadSeq` 防止旧会话结果覆盖）；Undo/Redo/Eraser/Edit Note/导出逻辑与读取标注列表不变。
- `ui/PdfAnnotationReader.kt`（修改）：顶栏第二行（横向滚动）新增 `−` / 百分比 / `+` / `Fit`，工具行自动包含 **Pan**；底部面板改为带 Tabs 的 `ReaderPanel`（`Annotations (n) | Pages | Outline`，保留 Refresh/Clear all/条目点击跳页/Delete/Edit/Clear all 确认；`Pages` 为 2 列 `LazyVerticalGrid` 缩略图，组合时 `LaunchedEffect` 触发懒加载，占位 “Loading...”/“No preview”，当前页高亮边框 + 页码，点击 `goToPage`；`Outline` 按层级缩进/▸▾ 折叠、当前页高亮、点击跳页、空状态 “No outline in this PDF”、加载中占位）。`PdfPageArea`：外层 `BoxWithConstraints` + `clipToBounds` 记录视口，页面图像与 `PageAnnotationCanvas` 放在 `displayRect` 定位/缩放后的白底 Box 中（`offset` + `size`，归一化绘制随显示页矩形缩放）；全视口手势层用 `viewportToNorm`（读取当前 zoom/pan）换算触摸点；Pan 模式 `detectDragGestures` 调 `reader.panBy`，Highlighter/Underline/Strikeout/Pen/Note/Eraser 手势逻辑保持并适配缩放平移；底部提示新增 Pan 文案。未实现双指 pinch（采用按钮缩放 + Pan 工具方案）。
- 测试：`app/src/test/.../PdfNavigationTest.kt`（新增 12 项）：fit/displayRect 居中与 zoom=2 pan 矩形；zoom=1 归一化映射与 clamp；zoom=2 + pan 映射与反算；zoom=1/1.25/2/3/4 + 多 pan 的 norm↔viewport round-trip；`clampPan`（zoom 1/2/4、宽页竖向无溢出）；`PdfZoom` 上下限/步进/百分比；缩略图尺寸常量范围；`PdfOutline.flatten` 缩进/折叠/空；JVM 用 PdfBox-Android 生成含 2 层大纲的测试 PDF → `PdfOutline.parse` 校验标题/页索引/children；无大纲/垃圾/缺失/空文件返回空；无目标条目跳过。`PdfAnnotationsTest` 最小适配（工具 kind 断言排除新增的 PAN 并断言其 label 与非文本选择）。

**验证（2026-12-21）**

- `JAVA_HOME=E:/jdk17/jdk-17; ANDROID_HOME=...\Android\Sdk; .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --no-daemon` → `BUILD SUCCESSFUL`；APK `app/build/outputs/apk/debug/app-debug.apk` 22,760,018 字节（约 21.71 MiB），2026-12-21 11:27:11。
- 单测 38 项全部通过（原 26 项：`PdfAnnotationsTest` 9 + `PdfAnnotationUxTest` 9 + `PdfExportJvmTest` 3 + `PdfExportTest` 5；新增 `PdfNavigationTest` 12；0 failed）。
- 未做模拟器/真机交互验证（模拟器仍不稳定）；缩略图/PdfRenderer 高分辨率渲染为 Android 运行时路径，未在 JVM/设备上做像素验证；未实现双指 pinch 手势。

## 统一搜索 + 图书馆 PDF 作为画布笔记打开（阶段 3，2026-12-21 增量）

**统一搜索（Search all）**

- 入口：Notes 顶栏（`ui/LibraryScreen.kt` 的 `NotesLibraryScreen`）与 Cloud Library 顶栏（`ui/CloudLibraryScreen.kt` 的 `CloudHeader`）均新增 **Search all** 按钮，打开全屏搜索覆层 `ui/UnifiedSearchScreen.kt`（自动聚焦输入框，返回键/Close 关闭；关闭后恢复原首页状态）。
- `library/UnifiedNoteSearch.kt`（新增，纯函数 + 单测）：
  - `searchNotes(notebooks, query, limit=50)`：`query.trim()`、大小写不敏感 substring（中文可直接匹配）；先搜 notebook 标题与 page 标题（`matchIn="title"`，可排在内容匹配前），再搜对象文本（`matchIn="content"`）；最多 50 条。
  - 对象文本仅按已知 payload 结构提取：`TEXT` 的 `text` 与列表 `items`（含 LIST/CHECKLIST）、`STICKY.text`、`TABLE.cells[].text`、`LINK.text/title`；`STROKE/IMAGE/SHAPE` 及非法/未知 JSON 安全跳过（不把无关 key/id 当文本）。使用 core `CanvasJson` 解析，正确解码转义与 `\uXXXX`。
  - 结果 `NoteSearchResult`：`kind="notebook"|"page"`、`notebookId/sectionId/pageId`、`notebookTitle/sectionTitle/pageTitle`、`title`、`path="Notebook / Section"`、`snippet`（命中位置前 ~40 + 后 ~60 字符，空白折叠为单空格、首尾省略号 `…`；标题命中为空）、`matchIn="title"|"content"`。notebook 结果 `path=""`。
  - `snippetFor(text, query, before=40, after=60)` 与 `firstPageOf(notebooks, notebookId)`（notebook 无页面时返回 null）。section 标题不单独出结果，仅作为 page 结果 `path` 的一部分。
- `library/UnifiedSearchState.kt`（新增，Compose `mutableStateOf` + 协程，无 Hilt/Retrofit）：
  - `UnifiedSearchUiState(query, notesLoading/notesSearched/notesError/notesResults, libraryLoading/librarySearched/libraryError/libraryFolders/libraryFiles)`，派生 `libraryResultCount`、`bothSettledEmpty`。
  - `onQueryChange` 防抖 300ms 后搜索；`submitSearch`（回车/搜索按钮）立即搜索；空查询不请求并清空结果；每次查询递增 generation 并取消旧 Job（防抖/Notes/Library 各自 Job），过期结果丢弃。
  - Notes 本地搜索在 IO 上执行纯函数（快照 `app.tree`）；Cloud Library 用当前 `session.baseUrl/token` 调 core `LibraryApi.search(base, token, q, 50)`；未配对时只在 Library 区块提示；Library 失败只在 Library 区块显示错误与 **Retry**（`retryLibrary()` 仅重试 Library、保留 Notes 结果）；`ApiException` code 10401 / HTTP 401 时调用 `onUnauthorized`（`app.unpair()`）并提示，沿用现有 401 逻辑。
- `ui/UnifiedSearchScreen.kt`（新增）：Notes / Cloud Library 两个区块分别显示标题+数量、loading、空态、错误+重试；两区块都结束且无结果显示整体空态 `No results for "..."`。点击行为：
  - Notes page → 关闭搜索并 `app.openPage(notebookId, sectionId, pageId)` 进入编辑器；
  - Notes notebook → 打开其第一页（`UnifiedNoteSearch.firstPageOf`），无页面时提示 `Notebook "..." has no pages yet`；
  - Library 文件夹 → 关闭搜索、切到 Cloud Library 顶层 tab、`ensureLoaded()` 后 `enterFolder(folderId)`；
  - Library 文件 → 关闭搜索、切到 Cloud Library tab 并走现有 `onFileClick(file)`（PDF→Reader、TXT/MD→文本/Markdown 预览、docx→Word 预览、其余→下载）。
- `ui/LibraryScreen.kt`（修改）：首页 `topTab` 与 `showSearch` 状态保留在 `LibraryScreen`，搜索覆层叠放其上；Notes 顶栏新增 **Search all**；`NotesLibraryScreen` 增加 `onSearchAll` 回调。

**图书馆 PDF → 画布笔记（Open as canvas note）**

- `library/PdfNotebookImport.kt`（新增，纯规则 + 单测）：`MAX_IMPORT_PAGES=100`、`SECTION_TITLE="PDF"`、`FALLBACK_TITLE="Imported PDF"`、`RENDER_TARGET_WIDTH=1190`；`isPdfFile(name, ext, previewKind)`（`effectivePreviewKind=="pdf"` / ext=`pdf` / `.pdf` 后缀）；`baseTitleFromPdfName`（去 `.pdf` 大小写不敏感、trim、空→`Imported PDF`）；`notebookTitle(fileName, existingTitles)`（同名去重追加 ` (2)`、` (3)`…）；`importPageCount`（0 页→0，>100 截为 100）、`isTruncated`；`pageTitle(n)="Page n"`；`orderKeyFor(nowMillis, sequence, pageIndex)`（`13位时间戳-4位批次-4位页序号`，批内严格递增）；`renderDimensions(srcW, srcH)`（按 1190 宽等比，长边 ≤6000、总像素 ≤8,000,000，非法尺寸回退 1190×1684）；`resultMessage`（`Imported N pages as notebook` / 截断时 `Imported first 100 of N pages as notebook`）。
- `AppState.kt`（修改）：
  - 新增 `pdfImporting/pdfImportFileId/pdfImportProgress` 状态；`importLibraryPdfAsNotebook(file: LibraryFile)`：仅 PDF；已导入中拒绝重复触发；未配对/repo 为空时提示。
  - 下载：复用 `cloudLibrary.preparePdfPreview(file)`（core `LibraryApi.content` 带 token 流式下载到 `cacheDir/library-preview/`，带进度回调，401 走既有 unpair；**不调用** `/open`、不修改 library 文件/标注）。完成后删除临时 PDF。
  - 渲染：IO 上 `PdfRenderer` **只打开一次**，逐页渲染为 1190px 宽（受 `renderDimensions` 像素/长边限制）白底 PNG，写入临时目录文件（一次只持有一页 Bitmap，逐页 `recycle`，避免 100 页同时占内存）；0 页/损坏/加密/打开失败直接报错，不创建 notebook。
  - 创建：全部页渲染成功后 `repo.createNotebook(title)`（去 `.pdf`，空则 `Imported PDF`，同名 ` (2)` 去重）→ `repo.createSection(nb, "PDF", orderKey=nextOrderKey())` → 逐页读取临时 PNG → `sha256Hex` + `assets.saveBytes` + `store.upsertAsset(AssetRef(png))` → `repo.createPage(sectionId, "Page N", orderKey=orderKeyFor(...), canvasId=nb, width/height=PNG 尺寸)` → `repo.setPageBackground(nb, pageId, sha)`；页面宽高与背景一致，均通过 `CanvasRepository` 本地先写入并入 outbox。超过 100 页只导入前 100 页并提示。
  - 同步/打开：`refreshLocal()` 后 `openPage(nb.id, sec.id, 第一页)` 自动进入 Editor；`message` 显示成功提示；若未在同步中则调用 `syncNow()`（复用 `uploadPendingAssets` 按序上传背景 PNG 并推送 outbox，失败由现有 10 秒轮询重试）。失败时通过 `deleteNotebook` 尽量清理已创建 notebook（`NonCancellable`）并清除临时文件；内容寻址 PNG 资产可能保留供复用。
  - 未保存原 PDF 为 Canvas 资产（契约可选项）：避免大 PDF 再读入内存/重复上传；导入后的笔记是独立副本，可继续用笔/文本/标注编辑并走 Canvas 同步。
- `ui/CloudLibraryScreen.kt`（修改）：签名增加 `onSearchAll`、`onOpenAsCanvasNote`、`pdfImporting/pdfImportFileId/pdfImportProgress`（均有默认值）；PDF 文件行操作新增 **Open as canvas note**（仅 `isPdfFile` 为真时显示；导入中全部禁用，当前文件显示 `Importing…`）；顶栏新增 **Search all**；Cloud Library 页面顶部显示导入进度条（`pdfImportProgress`）。
- `ui/CloudLibraryPreview.kt` / `ui/PdfAnnotationReader.kt`（修改）：Reader 顶栏可选新增 **Open as note**（`pdfImporting` 时禁用并显示 `Importing…`），复用同一个导入回调；原有 Close/Export PDF/Download、标注/Undo/缩放/大纲/缩略图/预览/下载行为不变。
- 测试（新增 32 项）：`app/src/test/.../UnifiedNoteSearchTest.kt`（20 项：空查询/limit、notebook 标题大小写、page 标题与 path、TEXT/STICKY/LIST/CHECKLIST/TABLE、中文与大小写、`\uXXXX`/换行转义、未知/非法 payload 跳过、标题优先排序、snippet 窗口/空白折叠/省略号、limit 5/默认 50、无命中、已删除忽略、`firstPageOf`、payload 字段提取）；`PdfNotebookImportTest.kt`（12 项：标题去 `.pdf`/trim/回退、同名去重、页数上限 0/1/100/101/5000、截断、页面标题、orderKey 递增/补零、1190 宽 A4 尺寸、长页/多像素限制、非法尺寸回退、结果文案、PDF 判定）。原有 38 项（`PdfAnnotationsTest` 9 + `PdfAnnotationUxTest` 9 + `PdfExportTest` 5 + `PdfExportJvmTest` 3 + `PdfNavigationTest` 12）保持全过。

**验证（2026-12-21）**

- `JAVA_HOME=E:/jdk17/jdk-17; ANDROID_HOME=...\Android\Sdk; .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --no-daemon` → `BUILD SUCCESSFUL`（38s）；APK `app/build/outputs/apk/debug/app-debug.apk` 22,809,351 字节（21.75 MiB），2026-12-21 12:48:33。
- 单测 70 项全部通过（原 38 项 + 新增 `UnifiedNoteSearchTest` 20 + `PdfNotebookImportTest` 12；0 failed / 0 skipped）。
- 未做模拟器/真机交互验证（模拟器仍不稳定）：统一搜索 UI 跳转、PDF 下载/`PdfRenderer` 渲染/资产上传与新建 notebook 打开编辑器的运行时链路由编译与纯逻辑单测覆盖，首次真机使用建议核对多页导入进度、101+ 页截断提示与 401 时搜索覆层自动退出到配对页。

## PPTX 预览（阶段 4，2026-12-21 增量）

Cloud Library 的 `.pptx` 现在可点击名称 / **Preview** 进入离线 PPTX 预览（不再显示 `Download only`，改为 `PPTX` 徽标）；旧 `.ppt` 与 `.doc` 仍“仅下载”；TXT/MD/docx/PDF Reader、`assets/word-preview` 均保持不变。仅改 Android 客户端，不改服务端/core/Desktop。

**新增/修改文件**

- `app/src/main/assets/office/`（新增，57 文件 / 16,062,550 字节 ≈ 15.32 MiB）：整体复制自 Folio 已构建 office renderer 资源（`H:/yunji-rev/_analysis/folio/apps/mobile/androidApp/src/main/assets/office/` 的 56 个文件：`assets/index-BFU27dVK.js`、`editor-*.js`、`browser-*.js`、`dist-*.js`、`docx-preview-*.js`、`harfbuzz-*.wasm`、Caladea/Carlito/Liberation/Noto/Selawik/Twemoji/TeXGyre 字体与 `sources-*.json`、`licenses/` 16 份许可文本），另加/替换宿主页 `index.html` 与 `pptx_host.js`。不引用 `H:/` 运行时路径、不改 Folio 原目录。
  - **来源与许可**：office renderer 基于 Folio 的 `@pptx-editor.dev/core`（Apache-2.0，见 `licenses/pptx-editor-core-LICENSE.txt`、`THIRD_PARTY_NOTICES.md`）与 `docx-preview`（`licenses/docx-preview-LICENSE.txt`）、`jszip`、字体（Liberation/GUST LPPL、Caladea/Carlito/Selawik/Noto OFL、Twemoji、NotoSansMath 等，分别见 `licenses/fonts-*`、`licenses/docx-editor-fonts-LICENSE.txt`、`licenses/TwemojiMozilla-LICENSE.md`）。所有许可文件随 APK 打包保留。
  - `index.html`：CSP 保持 `default-src 'self' blob: data:; style-src 'self' 'unsafe-inline' blob: data:; script-src 'self' 'wasm-unsafe-eval'; connect-src 'self' blob: data:`；viewport 允许双指缩放；先加载 `./pptx_host.js`，再以 module 加载 `./assets/index-BFU27dVK.js`（页面 URL 带 `?kind=pptx`，renderer 据此走 PPTX 分支并相对请求 `./input/document`）。不联网；`./fonts/index.json` 不存在时 renderer 已 `catch` 忽略。
  - `pptx_host.js`：同步定义 `window.FolioOffice = { done(json), face(){} }`；`done` 解析 `{ok, sections/error}`：`ok` 且 `sections>0` 时对所有 `#pages > .page` 加 `pptx-page` 类、按可用宽度（`clientWidth - 12`）计算 `zoom = min(1, avail / pageWidth)` 逐页 fit 缩放并居中，插入 `Slide i / N` 页码标签，写 `body.dataset.fit`/`dataset.result`，回调 `window.AndroidPptxPreview.onReady(JSON)`；失败/空页/资源加载失败/`error`/`unhandledrejection` 显示可读错误并回调 `onError`（`open:zip` → `Could not read presentation (zip)`、`empty` → `Presentation has no slides`、加密/密码保护、`input:HTTP` 等映射）；禁止 `<a>` 点击/表单提交；窗口尺寸变化 120ms 防抖重算 fit；页面加载中显示 `Loading presentation…`。
- `ui/CloudPptxPreview.kt`（新增）：`CloudPptxPreviewContent(file, state, modifier)` + `PptxWebView` + `AndroidPptxPreview`（public JS Bridge，仅 `onReady(json)`/`onError(message)`，解析 `sections` 或纯整数，经 `Handler(Looper.getMainLooper())` post 回主线程）+ `PptxAssetWebViewClient`。
  - 流程：`Downloading`（`state.preparePptxPreview(file)`）→ `Rendering`（WebView 加载 `https://appassets.androidplatform.net/office/index.html?kind=pptx`）→ `Ready` / `Error(message)+Retry`；120s 未就绪超时 → 删除临时文件并显示 `Rendering timed out...`；离开/切换/重试/超时销毁 WebView（`stopLoading`、`removeJavascriptInterface`、`loadUrl("about:blank")`、`destroy`）并删除临时 `.pptx`（`PptxTempFile` + `DisposableEffect`）。
  - WebView 设置：`javaScriptEnabled=true`、`domStorageEnabled=false`、`allowFileAccess/allowContentAccess=false`、`builtInZoomControls=true/displayZoomControls=false/supportZoom=true`、`useWideViewPort/loadWithOverviewMode=true`、`mixedContentMode=NEVER_ALLOW`、`LOAD_NO_CACHE`、禁止新窗口；`shouldOverrideUrlLoading` 恒 `true`；`onRenderProcessGone` 处理为错误提示不崩溃。
  - 白名单 `shouldInterceptRequest`（纯函数 `pptxAssetSpec(rel)`）：仅 `https://appassets.androidplatform.net/office/` 下 GET/HEAD 的 `index.html`、`pptx_host.js`、`input/document`、`assets/<文件名>`、`licenses/<文件名>`、`fonts/<文件名>`（拒绝 `..`、子目录、未知文件）；MIME 按扩展名（html/js/css/json/svg/txt 为 UTF-8，wasm=`application/wasm`、ttf/otf 字体、其它二进制 encoding=null）；`/office/input/document` 从已下载临时 `.pptx` 文件流返回（`application/vnd.openxmlformats-officedocument.presentationml.presentation`，encoding=null）；其余 URL 一律 404（阻止外部网络/外部图片）。
- `library/CloudLibraryState.kt`（修改）：新增 `preparePptxPreview(file): File` —— 预检 `file.size > 50MB` 直接报 `Presentation is larger than 50MB; download it to view.`；清理旧缓存与同 `safeId` 的旧 `.pptx`；用 `pptxPreviewTargetFile(dir, fileId, ts)` 生成 `cacheDir/library-preview/<safeId>_<ts>.pptx`；复用 `downloadToFile`/`downloadToStream`（新增可选 `maxBytes`/`tooLargeMessage` 流式上限，超限即中止并删除，空文件报 `Presentation is empty`，取消/异常删除半成品）；不在该方法内调用 `/open`（外层 `openPreview` 已记录，避免重复）。新增纯函数 `safePreviewFileId`、`pptxPreviewTargetFile`。
- `ui/CloudLibraryPreview.kt`（修改）：`effectivePreviewKind` 增加 `"pptx" -> CloudPptxPreviewContent(...)` 分支；外层顶栏 Close/文件名/Download 原文件入口不变；TXT/MD/word/PDF 分支不变。
- `ui/CloudLibraryScreen.kt`（修改）：文件行徽标新增 `isPptx` 分支显示 `PPTX` 徽标（`.ppt` 仍由 `canPreview=false` 显示 `Download only` 且无 Preview 按钮）；列表/搜索/收藏/最近共用 `canPreview`/`onFileClick`/`openPreview`，`.pptx` 自动可预览。
- `app/src/test/.../ui/CloudPptxPreviewTest.kt`（新增 8 项）：白名单/MIME/编码（host/document/assets 的 js/wasm/ttf/otf/json/css、licenses/fonts）、拒绝越界/遍历/嵌套/隐藏文件、`parsePptxSections`（JSON/纯数字/空/非法）、临时文件命名与 id 清洗、core `.pptx` 可预览 & `.ppt` 仍仅下载 & `.docx` 不回归、打包的 `assets/office` 与白名单/许可一致性（含 index/editor/browser/wasm 与 licenses 数量）。

**JS 独立验证（2026-12-21，Edge headless + CDP + 本地静态服务）**

- 用 python-pptx 生成 2 页 `test.pptx`（第 1 页：中英标题、bold/italic/彩色 runs、圆角矩形、PNG 图片、2×2 表格；第 2 页：标题+多行正文+中文），`server.py` 仅在本机 `127.0.0.1` 提供 `/office/` 静态资源与 `/office/input/document`，Edge headless（`390×844`，mobile 2x）经 CDP 注入 `window.AndroidPptxPreview` 桩并记录请求/异常/截图。
- 结果：`result.ok=true, kind=pptx, sections=2, widthPt=960, heightPt=540`；`#pages > .page` 2 个（SVG 内 text/image/rect/path 均渲染，内嵌图片成功）；页码标签 `Slide 1 / 2`、`Slide 2 / 2`；`fit={"scale":0.2953125,"pages":2,"avail":378}`，两页实际宽度 378px 居中（left=6、right=384，视口 390），`scrollWidth=390` 无横向溢出；bridge 仅 1 次 `onReady({"ok":true,"sections":2,"pages":2,"scale":0.2953125})`；无 JS 异常/console 错误/加载失败；所有网络请求均为 `http://127.0.0.1:<port>/office/*`（含 `/office/fonts/index.json` 404 被 renderer 忽略），另有 `data:` 内嵌图片/字体，无任何外部请求；截图确认 2 页幻灯片（含中文、样式、表格、图片、形状）清晰可读。
- 错误态：同一页面改用损坏的 `corrupt.pptx` → renderer 返回 `{ok:false, error:"open:zip"}`，页面显示 `Could not read presentation (zip)`（`pptx-status error`），bridge 仅 1 次 `onError("Could not read presentation (zip)")`，无未捕获异常、无外部请求。（验证脚本/测试文件在系统临时目录，不随仓库提交。）

**验证（2026-12-21）**

- `JAVA_HOME=E:/jdk17/jdk-17; ANDROID_HOME=...\Android\Sdk; .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --no-daemon` → `BUILD SUCCESSFUL`（38s）。
- APK `app/build/outputs/apk/debug/app-debug.apk`：31,370,048 字节（29.92 MiB），2026-12-21 13:18:56（原 22,809,351 字节 / 21.75 MiB；+8,560,697 字节，压缩后增量主要来自 15.32 MiB 的 `assets/office/`）；APK 内确认含 `assets/office/` 57 项（含 `index.html`、`pptx_host.js`、licenses 16 份）与旧 `assets/word-preview/` 7 项。
- 单测 78 项全部通过（原 70 项：`PdfAnnotationsTest` 9 + `PdfAnnotationUxTest` 9 + `PdfExportJvmTest` 3 + `PdfExportTest` 5 + `PdfNavigationTest` 12 + `PdfNotebookImportTest` 12 + `UnifiedNoteSearchTest` 20，无需改动断言；新增 `CloudPptxPreviewTest` 8；0 failed / 0 skipped）。
- 未做模拟器/真机交互验证（模拟器仍不稳定）：Android WebView 的 `shouldInterceptRequest` 拦截、JS Bridge、双指缩放（由 `supportZoom`/viewport 提供）、超时与 WebView/临时文件清理由编译与代码路径覆盖；首次真机建议核对 Android WebView 加载 15MB 资源耗时、pinch 缩放体验与 50MB 文件渲染耗时（超时阈值 120s）。

## 已知限制 / 说明

- 手写使用 Compose `pointerInput` + `Canvas`（未引入 `androidx.ink` / pdfiumandroid）；PDF 用平台 `PdfRenderer` 渲染为位图作为页面背景，未做按需分页缓存/文本目录。
- 文本/便签/形状为简化实现（单行字号近似、无富文本编辑；对象删除为 tombstone op）。
- 无撤销栈；后台同步使用应用内 10 秒轮询 + 前台恢复 + 手动按钮（未接 WorkManager）。
- 同一对象并发编辑依赖 core LWW（clock, deviceId）；改名/删除同时尽力调用 REST 更新，树刷新仅插入本地缺失项，不覆盖本地较新状态。
- 导出 PDF 仅渲染页面默认区域 1190×1684 世界坐标内的内容（超出部分会裁切）。
- 第三方依赖仅业务所需；无遥测、无广告、无账号体系（仅设备配对码）。

## 最近 / 继续首页 + PDF 阅读进度（阶段 5，2026-12-21 增量，仅 Android）

配合 `docs/features/library/RECENT_HOME_CONTRACT.md` 的阶段 5 Android 实现；仅改 Android 客户端，服务端/core/Desktop 未改，无新依赖，本地历史只保存在本设备（SharedPreferences + JSON）。原 Notes / Cloud Library / Reader / 标注 / 导出 / Unified Search / PPTX 预览行为保持不变。

**新增/修改文件**

- `library/RecentStore.kt`（新增）：
  - `ReadingEntry`（`fileId/name/ext/folderPath/sha256/previewKind/mime/size/pageIndex/pageCount/lastReadAt` + `folderId/fileRef/originalName/favorite/rev/createdAt/updatedAt` 快照，`toLibraryFile()` 还原 `LibraryFile` 供现有预览/Reader 打开；`typeLabel` / `progressLabel` / `isPdf`）与 `NoteEntry`（`notebookId/sectionId/pageId` + `notebookTitle/sectionTitle/pageTitle` 快照 + `lastOpenedAt`）；`RecentSnapshot` 使用严格 JSON（拒绝类型错误/损坏数据）。
  - `RecentLogic` 纯逻辑：`clampPage`、`shaChanged`、`initialPdfPage`（同 `fileId+sha256` 取保存页，sha 变化/无记录回 0）、`entryFromFile`、`upsertReading`（按 `fileId` 去重移前、`lastReadAt` 倒序、上限 30、sha 变化重置 `pageIndex=0`）、`applyPdfProgress`、`upsertNote`（按 `pageId` 去重移前、上限 30）、`resolveRecentNotes`（用当前 tree 最新标题解析 `Notebook / Section`，过滤已删除/缺失的 notebook/section/page，空标题回退快照）与 JSON 编解码。
  - `PdfProgressRules` 纯函数：`resolveInitialPage`（`0..pageCount-1` clamp）、`targetPage`（未知页数/未变化返回 null）、`progressForPage`（无效页数不写回）。
  - `SharedPreferencesRecentPersistence`（`open_note_recent` / `recent_json_v1`，同步 `commit`）+ `RecentStore`（加锁、每次变更持久化、读损坏/写失败均不崩溃且不影响内存状态）：`recordReadingOpen`（非 PDF 强制 `pageIndex=0/pageCount=0`；同 sha 保留进度并刷新名称/路径快照；sha 变化重置为 0）、`updatePdfProgress`（仅更新已有条目、clamp `pageIndex`、忽略未知 fileId/非正 `pageCount`、sha 变化重置并更新 sha、更新 `lastReadAt` 并移前）、`recordNoteOpen` 等。
- `AppState.kt`（修改）：新增 `recentVersion`（Compose 状态，供 Home 重组）与 `recentStore`，并传入 `CloudLibraryState`；`openPage()` 在页面成功加载后调用 `recordNoteOpen`（标题取自当前 tree 与页面），覆盖 Notes / Home / 统一搜索 / 创建页 / PDF 转笔记等全部页面打开入口；`closeEditor()` 不变（返回后显示 Home）。
- `library/CloudLibraryState.kt`（修改）：`CloudPreviewRequest` 增加 `initialPage`；`openPreview(file)`（`onFileClick` 的预览路径）记录 Reading：PDF 读取 `RecentLogic.initialPdfPage`（同 `fileId+sha256` 的保存页）作为 `initialPage`，TXT/MD/Word/PPTX 记录 `pageIndex=0/pageCount=0`；新增 `onReaderPageChanged(file, pageIndex, pageCount)` 写回 `updatePdfProgress`。
- `library/PdfReaderState.kt`（修改）：构造参数新增 `initialPage` 与 `onPageChanged`；PDF 成功加载页数后按 `PdfProgressRules.resolveInitialPage` clamp 并跳到保存页（`pageSize`/渲染/标注/导出均针对该页），并回调一次 `(pageIndex, pageCount)`；`goToPage`（上一页/下一页/缩略图/大纲/标注跳页均经此）按 `targetPage` clamp，切换时更新 `resumePage` 并回调新进度；失败/重试/关闭不写错误进度；缩放、标注、Undo/Redo、导出、历史栈逻辑不变。
- `ui/HomeScreen.kt`（新增）：Home 顶栏（Open Note Canvas 标题、设备/同步状态、Search all、Sync）、快捷按钮（打开图书馆 / Cloud Library、打开笔记 / Notes、新建笔记复用现有创建流程）、Continue Reading（最多 10 条：类型徽标、文件名、`folderPath`、最近阅读时间、PDF `Page n / N` 或页码、Resume/Open）、Recent Notes（最多 10 条：最新标题、`Notebook / Section`、时间，点击 `app.openPage`）与各自空状态。
- `ui/LibraryScreen.kt`（修改）：顶层切换改为 `Home | Notes | Cloud Library`，默认 Home（从 Editor 返回重新进入即 Home）；Home 打开图书馆文件走 `cloudLibrary.onFileClick(entry.toLibraryFile())`；Cloud Library 全屏预览/Reader 覆盖层上移到 `LibraryScreen`，从 Home 打开关闭后回 Home、从 Cloud Library 打开关闭后回 Cloud Library；Search all 行为保留（文件结果切到 Cloud Library tab 再打开）；`statusLine` 改为 internal 供 Home 复用。
- `ui/CloudLibraryPreview.kt` / `ui/PdfAnnotationReader.kt`（修改）：透传 `initialPage`，并在创建 `PdfReaderState` 时接上 `onPageChanged -> state.onReaderPageChanged`。
- `ui/CloudLibraryScreen.kt`（修改）：移除内部预览覆盖层块（统一由 `LibraryScreen` 承载，避免 Home 打开时无法显示），其余功能不变；PDF 转笔记回调先 `closePreview()` 再导入，编辑返回后不残留预览。
- `app/src/test/.../RecentStoreTest.kt`（新增 18 项）：clamp、`PdfProgressRules`（初始页/target/写回 guard）、`initialPdfPage`（同 sha/clamp/换 sha/空 sha）、阅读记录去重移前与时间倒序、30 条上限 + 首页 10 条、同 sha 保留进度并更新名称/路径、sha 变化重置（含进度更新时换 sha）、`updatePdfProgress` clamp/`lastReadAt`/忽略无效写入/移前、非 PDF 0 进度与类型标签（PDF/TXT/MD/DOCX/PPTX）、笔记去重/标题快照/上限、`resolveRecentNotes` 最新标题与过滤删除/缺失及标题回退、JSON 往返（含 `LibraryFile` 快照字段）、损坏/空/类型错误/读取失败容错与恢复、写失败不阻断、读写历史独立与移除、模拟重启后恢复保存页码。

**验证（2026-12-21）**

- `JAVA_HOME=E:/jdk17/jdk-17; ANDROID_HOME=C:/Users/Administrator.CHINAMI-3NE749V/AppData/Local/Android/Sdk; .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --no-daemon` → `BUILD SUCCESSFUL`（41s）。
- APK `app/build/outputs/apk/debug/app-debug.apk`：31,399,849 字节（29.95 MiB），2026-12-21 13:43:04（阶段 4 为 31,370,048 字节，增量约 29.8 KB）。
- 单测 96 项全部通过（0 failed / 0 skipped）：原 78 项（`PdfAnnotationsTest` 9 + `PdfAnnotationUxTest` 9 + `PdfExportJvmTest` 3 + `PdfExportTest` 5 + `PdfNavigationTest` 12 + `PdfNotebookImportTest` 12 + `UnifiedNoteSearchTest` 20 + `CloudPptxPreviewTest` 8）+ 新增 `RecentStoreTest` 18。
- 未做模拟器/真机交互验证（模拟器仍不稳定）：Home 布局、覆盖层返回路径、SharedPreferences 实际持久化与 Reader 翻页写回由编译、纯逻辑单测与代码路径覆盖。

## PDF Reader 全屏模式（阶段 6，2026-12-21 增量）

按 `docs/features/library/PDF_FULLSCREEN_CONTRACT.md` §1/§3/§4 实现 Android 端 PDF Annotation Reader 全屏；仅改 `open-note-canvas-android`，未改服务端/core/Desktop/旧客户端，未 git commit，保留既有 Notes / Cloud Library / Reader / 导出 / Undo / 导航 / 首页 / 历史功能。

**新增/修改文件**

- `library/PdfFullscreen.kt`（新增，纯函数/模型）：`PdfFullscreen`（`topBarVisible` / `hintVisible` / `panelVisible` / `floatingControlsVisible` / `systemBarsHidden` / `gestureTool` / `allowsAnnotationGestures` / `viewportSize` / `reflowViewport`）与 `PdfViewportState(widthPx, heightPx, zoom, panX, panY)`；`reflowViewport` 镜像 `PdfReaderState.setViewport`（更新视口尺寸、按 `PdfViewport.clampPan` 重新 clamp pan、zoom 不变）。
- `ui/PdfAnnotationReader.kt`（修改）：
  - 顶栏第一行新增紧凑 **Fullscreen** 按钮（文件名与 Export PDF 之间，`11.sp`）；新增会话内 `fullscreen` 状态（`rememberSaveable(file.id)`，默认 false，不持久化，关闭 Reader 即丢弃）。
  - 全屏时隐藏 Reader 顶栏（标题/Export PDF/Open as note/Download/翻页缩放/Bookmark/Panels/Undo/Redo/工具行/调色板）、导出/错误/冲突/文本层提示横幅与进度条、底部工具提示、底部 `Annotations | Pages | Outline` 面板（面板 open/tab 状态保留不重置）；页面区移除 `statusBarsPadding`/`navigationBarsPadding` 并铺满整个屏幕，背景改为深色 `#121518`；非全屏保持原 `#ECEFF1` 背景、全部 Chrome 与原布局。
  - 全屏仅保留两个紧凑深色悬浮条（圆角半透明 Surface，仅条内按钮消费触摸，条外触摸透传给页面）：左上 **Exit fullscreen**；底部居中 **Prev / `n / N` / Next**（页面就绪且可翻页时启用）。未实现可选 "Show tools" 开关。
  - 全屏手势只读：`PdfFullscreen.gestureTool(tool, true) == PAN` 且 `allowsAnnotationGestures(true) == false`，页面拖拽仅平移已缩放页面（`reader.panBy`），不会因隐藏工具而误触创建框选/墨迹/便签/Eraser 标注；退出全屏恢复进入前的工具/颜色/面板/布局。
  - 系统栏沉浸式：Dialog 改为 `DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)` 使 Reader Dialog 窗口 edge-to-edge；`DisposableEffect(fullscreen, dialogView, dialogActivity)` 通过 `DialogWindowProvider` 取 Compose Dialog 自身 window 并同时收集 Activity window（`WindowCompat.getInsetsController(window, window.decorView)`，`ViewCompat.getWindowInsetsController(view)` 兜底）：fullscreen 时 `systemBarsBehavior = BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE` + `hide(WindowInsetsCompat.Type.systemBars())`；`fullscreen=false`、effect `onDispose`（切换/关闭 Reader/组合销毁）以及 Reader `DisposableEffect(reader)` 的 `onDispose` 均 `show(systemBars())` 恢复（Dialog 与 Activity 双窗口）。
  - 返回键：Dialog 内容内 `BackHandler(enabled = fullscreen) { fullscreen = false }`，全屏时系统返回仅退出全屏；非全屏沿用 Dialog `onDismissRequest -> onClose`。
  - 视口/状态保持：`PdfPageArea` 新增 `fullscreen` 参数，`BoxWithConstraints` 可用尺寸变化继续 `LaunchedEffect(availWpx, availHpx, reader, ui.pageIndex) { reader.setViewport(w, h) }`，进出全屏自动按新尺寸重渲染（fit 或 `renderPageForZoom`，`setViewport` 内重新 clamp pan）；`reader` 仍按 `(file.id, initialPage)` remember，不重建、不重复下载 PDF；pageIndex/zoom/pan/工具/颜色/annotations/Undo/Redo/缩略图/大纲/阅读进度不变；页面绘制与 `viewportToNorm` 仍基于 `displayRect` 显示页矩形，标注归一化坐标不漂移。
- `app/src/test/.../PdfFullscreenTest.kt`（新增 9 项）：Chrome 显隐策略与面板 open 状态保留；全屏手势仅 Pan 且禁止标注手势（遍历全部工具）；进入全屏 zoom 保持 + pan 按新视口 clamp；zoom=1 重置 pan；`viewportSize` 最小 1x1；全屏重排后归一化坐标 `normToViewport ↔ viewportToNorm` 往返不漂移；退出全屏恢复原视口与 Chrome 状态；退出全屏缩小视口时按轴 clamp + zoom 保持；多 zoom 下 `reflowViewport` 与 `PdfViewport.clampPan` 一致。

**验证（2026-12-21）**

- `JAVA_HOME=E:/jdk17/jdk-17; ANDROID_HOME=C:/Users/Administrator.CHINAMI-3NE749V/AppData/Local/Android/Sdk; .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --no-daemon` → `BUILD SUCCESSFUL`（39s）。
- APK `app/build/outputs/apk/debug/app-debug.apk`：31,413,009 字节（29.96 MiB），2026-12-21 14:14:34（阶段 5 为 31,399,849 字节，增量 +13,160 字节）。
- 单测 105 项全部通过（0 failed / 0 skipped）：原 96 项（`PdfAnnotationsTest` 9 + `PdfAnnotationUxTest` 9 + `PdfExportJvmTest` 3 + `PdfExportTest` 5 + `PdfNavigationTest` 12 + `PdfNotebookImportTest` 12 + `UnifiedNoteSearchTest` 20 + `CloudPptxPreviewTest` 8 + `RecentStoreTest` 18）全过 + 新增 `PdfFullscreenTest` 9。
- 未做模拟器/真机交互验证（模拟器仍不稳定）：系统栏沉浸式/恢复、Dialog 窗口与 Activity 窗口行为、悬浮控件点击与手势透传、全屏页面重渲染仅由编译、纯逻辑单测与代码路径覆盖；若个别 ROM/机型限制 Dialog 窗口隐藏系统栏，Chrome 全屏、悬浮退出/翻页与返回键退出仍生效，系统栏恢复由 Dialog window + Activity window 双重 `show(systemBars())` 兜底。
- 说明/偏差：未实现可选 "Show tools" 开关（全屏隐藏工具时禁止标注手势，需退出全屏继续标注）；`fullscreen` 使用 `rememberSaveable` 仅保存在会话内，关闭 Reader 后不保留。

## 所有非 PDF 预览全屏（阶段 6.1，2026-12-21 增量，仅 Android）

按 `docs/features/library/ALL_PREVIEW_FULLSCREEN_CONTRACT.md` §1/§3/§5 为 Cloud Library 的 TXT / Markdown / Word `.docx` / PPTX 预览补齐全屏；PDF Reader 全屏保持现状。仅改 `open-note-canvas-android`，未改服务端/core/Desktop/旧客户端，未 git commit，保留既有未提交修改。

**新增/修改文件**

- `library/PreviewFullscreen.kt`（新增，纯函数/状态规则）：`PreviewFullscreen`（`topBarVisible` / `fullscreenToggleVisible` / `floatingControlsVisible` / `exitControlVisible` / `systemBarsHidden` / `contentHasSystemBarPadding` / `backAction`（`EXIT_FULLSCREEN` / `CLOSE_PREVIEW`）/ `backHandlerEnabled`），全屏为会话内 UI 状态。
- `ui/PreviewSystemBars.kt`（新增，通用 helper，从 `PdfAnnotationReader.kt` 原样抽取）：`findActivity`、`findDialogWindow`（`DialogWindowProvider`）、`collectSystemBarControllers`（Dialog window 优先 + Activity window，`ViewCompat.getWindowInsetsController` 兜底）、`applySystemBars`（全屏 `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE` + `hide(systemBars())`，否则 `show`）、`restoreSystemBars`、`restoreActivitySystemBars`。`ui/PdfAnnotationReader.kt` 仅改为调用这些共享函数，PDF Reader 全屏行为与界面不变。
- `ui/CloudLibraryPreview.kt`（修改）：
  - 非 PDF 分支拆出 `CloudDocumentPreviewDialog`，新增 `fullscreen` 状态（`rememberSaveable(file.id)`，默认 false）；Dialog 改为 `DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)`（与 PDF Reader 一致）。
  - 常规顶栏新增紧凑 **Fullscreen** 按钮（Close / 文件名 / Fullscreen / Download）；全屏时隐藏常规顶栏、去掉 `statusBarsPadding()/navigationBarsPadding()`（内容 edge-to-edge 铺满），TXT/MD 保持浅色阅读背景，Word/PPTX 外框切换深色 `#121518`。
  - 全屏仅保留最小悬浮控件：左上角深色半透明圆角 **Exit fullscreen** 胶囊（始终可见可点，加载/错误/不支持态同样显示）；外层 `Box` 仅布局不消费触摸，只有按钮消费点击，其余区域透传给内容滚动/缩放/选择/重试。
  - 返回键：Dialog 内 `BackHandler(enabled = PreviewFullscreen.backHandlerEnabled(fullscreen)) { fullscreen = false }`，全屏时返回仅退出全屏；非全屏沿用 `onDismissRequest -> onClose`。关闭路径 `closePreview` 先 `restoreActivitySystemBars(activity)` 再 `onClose()`；`DisposableEffect(activity)` 在覆层销毁时兜底恢复 Activity 系统栏；`DisposableEffect(fullscreen, dialogView, dialogActivity)` 在 `fullscreen=false`、切换与 `onDispose` 时 `show(systemBars())`。
  - 状态保持：`CloudPreviewTopBarSlot` 与 `CloudPreviewBody` 在 Column 中固定槽位调用，全屏只改外层 chrome/尺寸/背景/padding（`CloudPreviewBody` 调用位置与 `modifier` 不变），TXT/MD 的 `loadState`/`retry` 与 `LazyListState`（提升到 `TextDocumentPreview`）保留，滚动位置不丢；Word `CloudWordPreviewContent` 与 PPTX `CloudPptxPreviewContent` 的 `docxFile/pptxFile`、临时文件、WebView、`phase`、错误/重试状态保持同一实例，不重复发 `/open` 或下载。`assets/word-preview/app.js` 与 `assets/office/pptx_host.js` 已自带 `resize` 防抖 `fitToWidth`，全屏尺寸变化后自动重算 fit，无需改 JS。
- `ui/CloudLibraryMarkdown.kt`（修改）：`CloudMarkdownView` 新增可选 `state: LazyListState = rememberLazyListState()` 并传给 `LazyColumn`，供 `TextDocumentPreview` 在全屏切换时保持 Markdown 滚动位置。
- `app/src/test/.../PreviewFullscreenTest.kt`（新增 4 项）：顶栏/Fullscreen 按钮/悬浮 Exit 显隐、系统栏隐藏与内容 padding 策略、返回键全屏仅退全屏否则关预览、退出全屏恢复常规 Chrome。

**验证（2026-12-21）**

- `JAVA_HOME=E:/jdk17/jdk-17; ANDROID_HOME=C:/Users/Administrator.CHINAMI-3NE749V/AppData/Local/Android/Sdk; .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --no-daemon` → `BUILD SUCCESSFUL`（48s）。
- APK `app/build/outputs/apk/debug/app-debug.apk`：31,422,026 字节（29.97 MiB），2026-12-21 14:22:34（阶段 6 为 31,413,009 字节，增量 +9,017 字节）。
- 单测 109 项全部通过（0 failed / 0 skipped）：原 105 项（`PdfAnnotationsTest` 9 + `PdfAnnotationUxTest` 9 + `PdfExportJvmTest` 3 + `PdfExportTest` 5 + `PdfFullscreenTest` 9 + `PdfNavigationTest` 12 + `PdfNotebookImportTest` 12 + `UnifiedNoteSearchTest` 20 + `CloudPptxPreviewTest` 8 + `RecentStoreTest` 18）全过 + 新增 `PreviewFullscreenTest` 4。
- 未做模拟器/真机交互验证（模拟器仍不稳定）：系统栏隐藏/恢复、Dialog 与 Activity 双窗口、悬浮 Exit 点击与内容手势透传、WebView 不重建不重载仅由编译、纯逻辑单测与代码路径覆盖；退出/关闭/onDispose 均调用 `show(systemBars())` 恢复。
- 说明/偏差：非 PDF 预览的 PPTX 渲染为全部幻灯片纵向滚动（无单页翻页），故全屏仅保留 Exit fullscreen（无 Prev/页码/Next）；TXT/MD 全屏保留浅色阅读背景以保证文字可读性，悬浮控件与 Word/PPTX 外框使用深色协调；若个别 ROM 限制 Dialog 窗口隐藏系统栏，顶栏隐藏、悬浮退出与返回键退出仍生效，系统栏恢复由 Dialog window + Activity window 双重兜底。

## Word .docx 预览 OMML 公式线性化（阶段 7 Android，2026-12-21 完成）

按 `docs/features/library/DOCX_MATH_RENDER_CONTRACT.md` §1/§2/§4/§5 在 Android Word 预览前对含 OMML 公式的 `.docx` 做线性化预处理，使 `docx-preview` 以普通文字显示公式；仅改 `open-note-canvas-android`，未改服务端/core/Desktop/旧客户端，未 git commit，保留既有未提交修改。

**新增/修改文件**

- `library/DocxMath.kt`（新增，`object DocxMath` + 顶层 `ommlToText`/`preprocessDocx` 包装）：
  - `ommlToText(Element)`：W3C DOM（`org.w3c.dom`，Android/JVM 通用）按 §2 线性化。`m:r` 内 `m:t` 原样输出（`m:nor` 文本保留），所有 `*Pr` 属性跳过；`sSup`/`sSub`/`sSubSup`/`sPre` 在脚本字符可逐字映射为 Unicode 上下标时输出 `x²`/`Cₙᵏ`/`A₁`/`∑ₖ₌₀ⁿ`，否则用 `_{...}`/`^{...}`；`f` 对简单 token（字母数字/希腊/小数/已转换上下标/组合重音）直接 `num/den`，其余按部分加括号（`(p∧q)/(r∨s)`、`1/(n+1)`，已包围部分不重复加括号）；`d` 读取 `dPr/begChr@m:val`（缺省 `(`）、`endChr`（缺省 `)`）、`sepChr`（缺省 `|`），支持空值省略定界符并按 sep 连接多个 `m:e`；`rad` 输出 `√(base)`，`degHide` 非 on/1/true 且 `deg` 非空时 `√[deg](base)`；`nary` 读 `chr`（缺省 `∫`）与 `subHide`/`supHide`，输出 `${op}${下标}${上标} ${e}`；`limLow`/`limUpp` 为 base + 下标/上标(lim)；`acc` 映射 `‾/¯/—→U+0305`、`^/ˆ→U+0302`、`~`/`˜→U+0303`、`→/⃗→U+20D7`、`˙→U+0307`、`¨→U+0308`、`´→U+0301`、`` ` ``→U+0300、`˘→U+0306`，逐字符叠加组合重音，其它重音附在 base 后；`bar` 按 `pos=top/bot` 逐字符叠加 U+0305/U+0332；`m` 矩阵输出 `[a, b; c, d]`；`eqArr` 各行用 `; ` 连接；`func` 直接拼接 `fName`+`e`；`groupChr` 输出 `e`+chr（缺省 `⏟`）；`box`/`borderBox`/`phant`/`oMath`/`oMathPara` 转换内部子元素（跳过 `oMathParaPr` 等）；未知元素递归拼接子元素转换结果，不丢文字。
  - `preprocessDocx(input: File, output: File): Boolean`：`ZipFile` 读取全部 entries；先扫描 `word/document.xml` 字节是否含 `oMath`，无则直接返回 `false` 不生成新文件（零 DOM 开销）；有则用 `DocumentBuilderFactory`（namespace-aware、secure-processing、禁用 DOCTYPE/外部通用与参数实体/外部 DTD、空 EntityResolver、`ACCESS_EXTERNAL_DTD/SCHEMA=""`、`expandEntityReferences=false`）解析，预序遍历按文档顺序收集顶层 OMML 根节点（`m:oMathPara`，或父节点非 math 命名空间的 `m:oMath`），原位替换为 `<w:r><w:t xml:space="preserve">线性化文本</w:t></w:r>`（保留外层 `w:p` 等，`oMathPara` 内多个 `oMath` 一次处理不重复）；`Transformer` UTF-8/XML/`INDENT=no` 输出无多余缩进；其他 entries 按原顺序逐字节拷贝到新 zip；解析/转换失败（坏 zip/坏 XML/DOCTYPE/异常/OOM 等 `Throwable`）删除半成品并返回 `false`，由调用方回退原文件；未压缩 `document.xml` 限 64MB（超出回退），输入仍受 50MB 预览上限约束。
- `library/CloudLibraryState.kt`（修改）：`prepareWordPreview` 下载校验后在 `withContext(io)`（IO 线程）调用 `DocxMath.preprocessDocx(dest, converted)`；成功且输出非空时删除原下载文件、返回转换副本 `cacheDir/library-preview/<safeId>_<ts>_math.docx`；失败/无 OMML 时删除转换副本并返回原文件；预处理后若协程已取消则同时删除两文件并抛出 `CancellationException`；原有同 id 清理前缀 `<safeId>_*.docx` 与 24h 过期清理同时覆盖原文件与 `_math.docx`；`/open`、下载上限与错误信息不变。新增内部辅助 `wordPreviewTargetFile` / `wordMathPreviewTargetFile`。
- `ui/CloudLibraryWordPreview.kt`（修改，仅注释）：最终文件仍作为 `/word-preview/document.docx` 交给 WebView/docx-preview，白名单/CSP/JS bridge 不变；`WordTempFile` 在关闭/切换/重试/失败/超时时删除最终文件（成功转换时原文件已在 `prepareWordPreview` 删除；失败时转换副本已删除，仅剩原文件由 UI 清理）。
- `app/src/test/.../library/DocxMathTest.kt`（新增 19 项）：纯 OMML 线性化（`m:r/m:t` 与 `*Pr` 跳过、上下标 Unicode 与 `_{...}`/`^{...}` 回退、分数、定界符缺省/自定义/空值、根号次数与 `degHide`、求和/积分 `chr`/上下标隐藏、limLow/limUpp、重音映射与 `A̅₁`、上/下划线、矩阵、eqArr、func/groupChr/box/borderBox/phant、未知元素递归兜底、oMathPara 跳过属性并拼接）；`preprocessDocx` 合成小 docx（含 OMML + `[Content_Types].xml`/styles/二进制图片）验证替换为 `w:r/w:t xml:space="preserve"`、无 `oMath`、顺序与文字完整、其他条目字节/顺序不变、无多余缩进；无 OMML（含正文仅出现 "oMath" 字样）不生成输出且输入不变；坏 zip/坏 XML/缺 document.xml/DOCTYPE XXE 均返回 false 且不留输出；临时文件名清洗；真实样本软测试（按 `TEMP/opencode/math_sample.docx` 等候选路径，不存在则直接跳过，样本不提交）。

**验证（2026-12-21）**

- `JAVA_HOME=E:/jdk17/jdk-17; ANDROID_HOME=C:/Users/Administrator.CHINAMI-3NE749V/AppData/Local/Android/Sdk; .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --no-daemon` → `BUILD SUCCESSFUL in 50s`（墙钟约 50.8s）。
- APK `app/build/outputs/apk/debug/app-debug.apk`：31,421,985 字节（29.97 MiB），2026-12-21 18:08:47；`DocxMath` 已打入 `classes11.dex`（较上次本地构建 31,421,998 字节 -13 字节，dex 压缩/对齐波动）。
- 单测 128 项全部通过（0 failed / 0 skipped）：原 109 项（`PdfAnnotationsTest` 9 + `PdfAnnotationUxTest` 9 + `PdfExportJvmTest` 3 + `PdfExportTest` 5 + `PdfFullscreenTest` 9 + `PdfNavigationTest` 12 + `PdfNotebookImportTest` 12 + `PreviewFullscreenTest` 4 + `RecentStoreTest` 18 + `UnifiedNoteSearchTest` 20 + `CloudPptxPreviewTest` 8）全过 + 新增 `DocxMathTest` 19 项。
- 真实样本 `math_sample.docx`（1,788,935 字节；`word/document.xml` 6,573,051 字符 / 约 6.8MB；10,406 个 `m:oMath`、545 个 `m:oMathPara`）：预处理成功，JVM 测试内约 1.2s（独立运行 `-Xmx256m` 约 1.37s、`-Xmx160m` 约 1.57s 均成功），输出 1,718,341 字节，`document.xml` 3,957,350 字符，输出 XML 无 `oMath`/`oMathPara`；DOM 文本含 `p∨(q∧r)`、`(p↔r)∧(¬q∨s)`、`¬(p∨(q→(r∧¬p)))→(r∨¬s)`、`A̅₁`、`∑ᵢ₌₁ᵐ`、`√(x²)`、`[1, 1, 1; 1, 1, 1; 1, 1, 1]`、eqArr `(蕴含等值式); ` 等，styles/numbering/media 等 entries 字节与顺序一致。
- 可选 docx-preview 渲染验证：用 Edge headless 加载 `assets/word-preview/index.html` + 转换后样本副本（本地临时 HTTP 服务），`docx-preview` 生成 1 个 `section.docx` 且 `status` 隐藏，DOM 中找到上述 7 个代表性公式文本（含 `A̅₁`/`∑ᵢ₌₁ᵐ`/`√(x²)`/矩阵/逻辑公式）。
- 未做模拟器/真机交互验证（模拟器仍不稳定）：Android 设备上的实际耗时/峰值内存未测，仅由 JVM 160MB 堆成功与纯逻辑单测覆盖；转换前后 WebView 流、白名单、CSP、JS bridge 未改。
- 说明/偏差：`eqArr` 行间统一用 `; `；`groupChr` 缺省字符按 OMML 默认 `⏟`；`func` 为 `fName`+`e` 直接拼接不加空格；`preprocessDocx` 对 `document.xml` 大量 OMML 采用整树 DOM（契约方案），在样本上内存/耗时可控，极大文档超 64MB 或异常/OOM 时自动回退原文件照常预览。

## 图书馆 Markdown 编辑器（阶段 7 Android，2026-12-21 增量）

按 `docs/features/library/MD_EDITOR_CONTRACT.md` §1/§2.2/§3 实现 Android 端 Cloud Library Markdown 编辑（新建/编辑/保存/冲突/未保存保护/Edit-Preview/工具栏/全屏）；仅改 `open-note-canvas-android`，未改服务端/core/Desktop/旧客户端，未 git commit，保留既有未提交修改；原 Notes / Cloud Library / Reader / 标注 / 导出 / 搜索 / 首页 / 历史 / TXT / Word / PPTX 行为不变。

**新增/修改文件**

- `library/MarkdownEdit.kt`（新增，纯逻辑）：`MarkdownTool`（Heading / Bold / Italic / Inline code / Code block / Quote / Bullet / Numbered / Task / Link / Table / Divider）与 `apply(tool, text, selectionStart, selectionEnd)`：行内包裹/切换（Bold `**`、Italic `*`、Inline code `` ` ``；空选插入成对标记并移动光标居中；选区已包裹或含标记时取消包裹；多行选区整体包裹）；Heading 循环 `# `→`## `→`### `→无`；Quote `> `、Bullet `- `、Task `- [ ] `（Bullet 转 Task）、Numbered `1. ` 起始递增值并支持取消；多行前缀作用于当前行/选中行（选区止于换行后不额外包含下一行），空选区光标随前缀移动；Code block ```` ```\n…\n``` ````；Link `[选区](https://)`（选中 URL）或空选 `[链接文字](https://)`（选中标签）；Table 3×3 模板（选中 `Column 1`）；Divider `---\n`；块级插入自动换行不破坏既有文字。文件名规范化 `normalizeFileName`：trim、拒绝空/`.`/`..`、`/ \\` 与控制字符、≤255；无扩展名/尾点自动补 `.md`；已有扩展名仅接受 `.md`/`.markdown`（大小写不敏感），否则提示 `仅支持 .md/.markdown`；`markdownTemplate` 为 `# <去扩展名>\n\n`（非空 UTF-8）。`isDirty(current, baseline)` 精确比较（不 trim）；`MAX_MD_EDIT_BYTES = 4 * 1024 * 1024` 与字节上限判断；`decodeBytes`：UTF-8（去 BOM）→ GB18030 → UTF-8 容错回退（`CloudLibraryState.decodeLibraryText` 复用同一实现，TXT 行为不变）；`encodeUtf8` 无 BOM；`isConflictError`（HTTP/信封 409）；`mergeSavedFile`（服务端 replace 响应缺失时本地 rev+1/sha/size 兜底）。
- `library/MarkdownEditorState.kt`（新增，Compose state + 协程，无 Hilt/ViewModel）：`MarkdownEditorUiState`（file/phase/baseline/mode/saving/reloading/error/conflict/message/fullscreen）、`TextFieldValue` 草稿 + 选区、`dirty` 计算；`load()`（预检 `file.size` + 带 token 流式 ≤4MB，超限/截断进入 `TOO_LARGE` 不载入编辑器，解码后重置 baseline 与光标）；`save()`（空文本/0 字节拒绝并提示 `文档不能为空，至少输入一个字符`；超 4MB 拒绝；replace 走 `uploadInitReplace(rev)` + 单分片 `uploadChunk` + `uploadComplete` 且不传 name；成功更新 rev/sha/size/updatedAt/name、baseline=保存时文本、dirty 按当前文本重新计算、提示 `已保存`、回调 `onSaved`；409 置 `conflict` 保留草稿/选区/旧 rev 不覆盖，可重试；其它失败保留草稿可重试；401 `CloudUnauthorizedException` 静默由 `app.unpair` 处理；`saving` 防重复保存）；`reloadLatest()`（`LibraryApi.list(folderId)` 取最新 file/rev，文件不存在提示重新打开并保留草稿；重拉 content、解码并重置草稿/baseline/rev/conflict，超限降级 TOO_LARGE）；`dispose()` 取消任务。
- `ui/MarkdownEditorOverlay.kt`（新增，全屏覆层）：Dialog（`usePlatformDefaultWidth=false, decorFitsSystemWindows=false`）；顶栏 Back / 文件名 + `● 未保存` 标记 / Save / Fullscreen，第二行 Edit-Preview 分段切换 + 状态（加载/保存中/重新加载/未保存/字符数）；编辑模式为横向滚动格式工具栏 + `BasicTextField` 多行等宽（垂直滚动、选择/复制/粘贴）；Preview 模式用 `CloudMarkdownView` 实时渲染当前草稿（共享 `LazyListState`，编辑滚动用 `ScrollState`，模式/全屏切换不丢草稿、选区、滚动）；冲突横幅 + 冲突对话框（保留草稿 / 重新加载最新内容 → 二次确认放弃修改）；未保存对话框（保存 → 成功后关闭，失败留在编辑器 / 不保存 / 取消）；全屏复用 `PreviewFullscreen`/`PreviewSystemBars` 隐藏系统栏与顶栏，仅保留悬浮 `Exit fullscreen` 与 `Edit / Preview / Save` 胶囊（`●` dirty 提示）；`BackHandler`：已开对话框先关对话框，全屏先退全屏，否则 dirty 弹确认、非 dirty 直接关闭；`TOO_LARGE` 显示 `文件过大，暂不支持在线编辑，请下载后修改` + Download + 只读预览降级（仅流式前 4MB 渲染 `CloudMarkdownView`，带截断提示）。
- `library/CloudLibraryState.kt`（修改）：新增 `markdownBackend()`（`readBytes` 复用带 token `fetchPreviewBytes`；`replaceFile` 用 `uploadInitReplace(fileId,totalSize,rev)` 不传 name，支持秒传响应与按服务端 chunkSize 分片（≤4MB 实际为单分片 seq 0），`uploadComplete`；`latestFile` 用 `LibraryApi.list(folderId)` 查找 fileId；`onSaved/onReloaded` 更新阅读历史（已有条目）与 `preview.file` 快照）；`createMarkdown(input)`（`normalizeFileName` 校验 → 非空模板 UTF-8 → `uploadInitCreate(folderId,name,totalSize)` + `uploadChunk(seq 0)` + `uploadComplete`，采用服务端重名返回的实际文件，刷新当前列表并 `openPreview` 打开编辑器；失败仅 Toast 提示不打开）；`onMarkdownFileChanged` 成功后刷新当前视图/搜索；`decodeLibraryText` 委托 `MarkdownEdit.decodeBytes`。
- `ui/CloudLibraryPreview.kt`（修改）：`CloudLibraryPreviewOverlay` 的 `effectivePreviewKind == "markdown"` 改为 `MarkdownEditorOverlay`（PDF Reader、TXT/Word/PPTX 预览与全屏不变）；`TextDocumentPreview` 移除 markdown 只读分支（`CloudMarkdownView` 仅用于编辑器 Preview/超大只读降级）；从 Cloud Library 列表/搜索/收藏/最近/Home Continue Reading 打开 `.md`/`.markdown` 均经 `onFileClick`/`openPreview` 进入编辑器，打开时仍记录阅读历史并调用 `/open`（失败忽略）。
- `ui/CloudLibraryScreen.kt`（修改）：`FolderActionsRow`（仅 All Files 且非搜索视图显示）新增 **New Markdown** 按钮 → `CloudTextInputDialog` 输入文件名 → `state.createMarkdown(...)` → create + 刷新 + 打开编辑器；空文件夹提示文案更新；Favorites/Recent/Trash/Search 不显示新建。
- `app/src/test/.../MarkdownEditTest.kt`（新增，41 项）：工具栏全部动作的选区/空选/多行/光标位置/切换（Bold/Italic/Inline code/Heading/Code block/Quote/Bullet/Numbered/Task/Link/Table/Divider、反选偏移、行尾换行选区）、文件名补 `.md`/非法扩展名/非法字符/空名/长度 255、模板、dirty、4MB 限制（含多字节 UTF-8）、UTF-8 BOM/GB18030/容错回退/无 BOM 编码往返、`mergeSavedFile`、409 冲突判定。
- `app/src/test/.../MarkdownEditorStateTest.kt`（新增，24 项，Fake `MarkdownEditorBackend` + `Dispatchers.Unconfined`）：加载解码/baseline/光标、GB18030、按 size 与截断超限不下载、加载错误重试、401、草稿/选区/模式/全屏切换保持、工具栏计入 dirty、非 READY 忽略编辑、保存成功更新 file/baseline/dirty/回调、保存中重复保存被忽略且继续编辑仍 dirty、空内容与删空拒绝保存、超 4MB 拒绝、409 保留草稿可重试（含仅 HTTP 409）、网络失败保留草稿重试、401 静默、冲突后 reloadLatest 重置草稿与 rev、reload 后按最新 rev 保存、文件不存在/网络失败/超限、服务端改名合并。
- `README.md`（增量）：本节。

**验证（2026-12-21）**

- `JAVA_HOME=E:/jdk17/jdk-17; ANDROID_HOME=C:/Users/Administrator.CHINAMI-3NE749V/AppData/Local/Android/Sdk; .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --no-daemon` → `BUILD SUCCESSFUL`。
- APK `app/build/outputs/apk/debug/app-debug.apk`：31,482,218 字节（约 30.02 MiB），2026-12-21 18:49:48。
- 单测 193 项全部通过（0 failed / 0 skipped）：原 128 项（`DocxMathTest` 19 + `PdfAnnotationsTest` 9 + `PdfAnnotationUxTest` 9 + `PdfExportJvmTest` 3 + `PdfExportTest` 5 + `PdfFullscreenTest` 9 + `PdfNavigationTest` 12 + `PdfNotebookImportTest` 12 + `PreviewFullscreenTest` 4 + `RecentStoreTest` 18 + `UnifiedNoteSearchTest` 20 + `CloudPptxPreviewTest` 8）全过 + 新增 `MarkdownEditTest` 41 + `MarkdownEditorStateTest` 24。
- 未做模拟器/真机交互验证（模拟器仍不稳定）：编辑器 UI、全屏系统栏隐藏/恢复、BasicTextField 选区/滚动、对话框与真实服务端 create/replace/409 流程由编译、纯逻辑与状态机单测覆盖；首次真机使用建议核对工具栏光标、未保存确认与冲突重载提示。

## PDF Reader 界面交互优化（参考云记布局，2026-12-28）

**改动**

- `ui/PdfReaderChrome.kt`（新增）：PDF Reader 新 chrome。`ReaderTopBar` 改为主题色紧凑图标顶栏（返回 / 缩略图 / 书签 / 编辑页面；宽屏显示文件名；右侧阅读模式眼睛、标注模式笔、全屏、更多菜单），导出 PDF、打开为笔记、下载原文件、缩放/Fit 收纳到溢出菜单；`ReaderToolBar` 改为单行横向滚动工具栏（撤销/重做 / 6 个标注工具图标 / 5 个颜色圆点 / 4 个笔宽示意）；新增页内浮层：右上角 `< 当前页 / 总页数 >` 翻页胶囊（点数字打开缩略图）、右侧可折叠笔宽面板（1.5/2.5/4/6 pt，彩色笔图标 + 数值）、右下缩放胶囊、左下 `n of N` 页数、底部居中短暂操作提示 chip。
- `ui/PdfAnnotationReader.kt`（修改）：装配上述顶栏、工具栏与页内浮层，移除原 4 行文字按钮栏与固定底部提示行；通知/加载条保留；全屏浮层改为图标胶囊（退出全屏 + 阅读模式；底部翻页/大纲）。
- `library/PdfAnnotations.kt`（修改）：新增 `PdfStrokeWidths`（预设 1.5/2.5/4/6 pt、MIN 1 / MAX 8 / DEFAULT 2.5、clamp/label）。
- `library/PdfReaderState.kt`（修改）：`PdfReaderUiState` 新增 `lastTool`、`strokeWidth`；`setTool` 记录最后的标注工具；新增 `toggleReadingMode()`（Pan ↔ 最近标注工具）、`setStrokeWidth()`；Pen 墨迹与文本标注保存使用当前 `strokeWidth`，实时墨迹预览同步。
- `ui/BootstrapIcons.kt`（修改）：补充 `TYPE_STRIKETHROUGH`、`BOOKMARK_FILL`、`GRID`、`THREE_DOTS_VERTICAL`、`EYE`、`CIRCLE_FILL` 图标码点。
- `app/src/test/.../PdfAnnotationsTest.kt`（修改）：新增 `strokeWidthPresetsClampAndFormatLabels`。

**验证（2026-12-28）**

- `:app:testDebugUnitTest :app:assembleDebug --no-daemon`：BUILD SUCCESSFUL；单测 **355 项，0 failed / 0 errors / 0 skipped**。
- APK：`app/build/outputs/apk/debug/app-debug.apk`，52,269,268 字节，2026-12-28 20:45（最新构建以实际输出为准）。
- 未在真机/模拟器截图验收（当前无连接设备）；布局、触控热区、状态栏着色与浮层遮挡需在设备上确认。

## 自由画布长时间运行 CPU 发热优化（2026-12-30）

**问题定位**

- 每次落笔/图形提交在 core 热路径做 O(全部对象) 重活：`Repository.saveObject` → `nextClock` 调 `store.materialize(canvasId)`（加载并解码整个画布所有页面/对象）；`LocalStore.applyCanvasOp` 对 `put_block` 仍再次 `materialize` + `StateReducer` + `saveState`（重写画布全部对象）；随后 Android `AppState.refreshLocal()` 又 `listTree()`（materialize 整个数据库）+ `getPage()`。长画布下每笔都接近全库扫描/重写，越画越热。
- `CanvasView` 每帧对每个对象调用 `InkCodec.strokeOf/shapeOf/...` 重新解析 payload JSON，平移/缩放/实时笔迹时对数千条笔迹每帧重复解析并分配 `Path`/`Paint`；每 10 秒轮询还会触发一次整页重绘。
- 同步轮询未区分前后台/编辑态：后台仍每 10s 唤醒；每次 `syncNow` 还通过 `store.materialize(null)` + 逐 notebook `getCanvas()`（内部再次 materialize）合并远端树并全量刷新 tree。

**修复**

- core `LocalStore`：新增 `maxClockByCanvas` / `selectActiveCanvasIds` SQL；`LocalStore.maxClock/nextClock` 内存高水位缓存（远端直写/全量保存时失效），`SyncEngine.nextClock` 改用之；`applyCanvasOp/applyServerOp` 对 `put_block/upsert_block/put_object/save_object/delete_block/delete_object` 增加按行直写快路径（保持 LWW/idempotency/outbox 语义，缺失页面或跨页等回退完整 reducer）；`Repository.syncAll` 改用 `listCanvasIds()`；新增 `canvasExists/sectionExists/pageExists`。
- Android `AppState`：新增 `refreshEditorPage()` 仅重载当前页 + pending 数；落笔/图形/文字/表格/列表/移动/编辑/删除改为 `applyLocalUpsert/applyLocalDelete` 直接内存更新 `currentPage`（不再每次 stroke 扫描整库）；`mergeRemoteTree` 用存在性查询替代多次 materialize；同步成功后编辑态且无远端应用变更时只做轻量刷新；`refreshLocal` 仅在数据实际变化时写 Compose state。
- Android 轮询/生命周期：`MainActivity.onPause` → `AppState.onPause()` 取消轮询；`onResume` 恢复轮询；编辑态轮询降到 30s，且最近 8s 有本地编辑时延后一拍，避免边写边同步抢 CPU。
- `CanvasView`：新增 `CanvasDrawCache` 按 object id + payloadJson 缓存解码结果（笔迹/形状/便签/文本/列表/表格），仅 payload 变化时重新解析；复用绘制 `Paint`；`EditorScreen` 侧栏当前页对象数读取 `currentPage`。
- 测试：core `LocalStoreTest` 新增 `directBlockOpsAndClockCacheMaintainLww`（直写 LWW、删除墓碑、clock 缓存与远端时钟推进）；core `jvmTest` **156 项通过**。

**验证（2026-12-30）**

- `open-note-canvas-core` `jvmTest`：BUILD SUCCESSFUL，156 tests / 0 failed。
- `:app:testDebugUnitTest :app:assembleDebug --no-daemon`：BUILD SUCCESSFUL，Android 单测 **355 项通过**（0 failed / 0 skipped）。
- APK：`app/build/outputs/apk/debug/app-debug.apk`（以最新构建为准）。
- 未做真机长时间画布压测；建议在设备上用大页面连续书写/静置观察 CPU 与温度确认。

## 对照云记画布架构的位图缓存（2026-12-30 补充）

**云记反编译代码结论（`H:/yunji-rev/_analysis/jadx/sources/com/jideos/drawpanel`）**

- `DrawPanelV2` 是 `PaperViewGroup`（`FrameLayout` 多层 View），`onFinishInflate` 绑定 `DrawPanelL1V2`、`DrawBgLayer`、`DrawShowLayer`、`DrawTemporaryShowLayer`、`HandWritingShowLayer` 等层；父容器 `PaperViewGroup.onDraw` 为空，不做整体重放（`view/DrawPanelV2.java:1011-1042`、`draw/paper/PaperViewGroup.java:286-287`）。
- **底图缓存层**：`DrawBgLayer` 持有 buffer / HD / strokes 多组位图结果（`draw/paper/DrawBgLayer.java:69,111-165`）；`onDraw` 只把缓存位图画到 Canvas（`:1011-1050`）。可见区域由 `getWillShowBitmapBlockInfo()` 按 view 可见矩形和 scale 计算（`:792-827`）；刷新按 `ViewStatus` 判断是否需要/能否复用，再启动协程任务 `refreshHD` / `refreshStrokes` / `refreshBuffer`（`:1117-1140,1265-1273`），同一时刻只保留一个在途任务，按 `AddCount/RefreshCount` 合并请求（`:959-967,1085-1100`）。
- **已完成笔迹增量写入底图**：提交笔迹走 `drawBottomLayer(list, isIncrement, ...)`，`isIncrement=true` 时不清空位图，只用同步 Canvas 把新增对象画到 strokes 位图并 `invalidate`（`:894-917,1566-1600`）；`DrawPaperSubWithStrokeLayer` 用 `drawStrokesToBitmap` 按矩阵把世界坐标映射进位图（`draw/paper/DrawPaperSubWithStrokeLayer.java`）。
- **实时笔迹独立层**：`DrawPanelL1V2.onDraw` 只画当前正在写的 `Pen` 路径/补充路径以及播放记录，不遍历已完成笔迹（`view/DrawPanelL1V2.java:653-733`）。抬笔后当前路径清空、底图增量更新；`DrawShowLayer` 也只在 `onDraw` 绘制合并后的 `BitmapLoadResult.penBitmap`（`draw/paper/DrawShowLayer.java:439-470`），`HandWritingShowLayer` 作为独立临时层只持有当前动画路径并自行 `invalidate`（`draw/paper/HandWritingShowLayer.java:39,258,364`）。
- **平移/缩放**：缓存的位图带 `ViewStatus` / `matrixToViewCanvas`，绘制阶段按矩阵缩放平移已有位图；手势中不逐笔重放，稳定后再按新可见块异步刷新清晰结果；`DrawBgLayer.getWillShowBitmapBlockInfo` 在父容器滚动中直接放弃刷新（`:799-801`），避免滚动/手势中抢 CPU。
- **资源释放**：`DrawBgLayer.onDetachedFromWindow` 取消 `mJobHD/mJobBuffer/mJobStrokes` 并 `recycle` 位图（`:977-1006`）；位图展示/替换/复用都有锁和 status 校验，避免重复分配。

**落到 open-note-canvas Android 的实现**

- 新增 `ui/CanvasBitmapLayer.kt`：把**已完成对象**离屏渲染进视口大小的 ARGB 位图（按当前 scale 映射世界坐标，面积上限 6M 像素，含 4% 视口边距）；Compose `Canvas` 每帧只画这张位图 + 当前 live stroke/live shape + 选中框，不再重放全部对象。
- 同视口、同资源版本且旧对象引用未变的纯追加修改，走 `tryAppend()` 增量把新增对象直接画进已有位图（对应云记 `isIncrement=true`），不为每笔重新分配/重画整页。
- 平移/缩放时先按新矩阵拉伸现有位图（立即可见），手势停止 140ms 后后台协程按新视口重渲染；编辑（删除/修改/图片加载）立即后台重渲染，不延迟反馈。
- 后台渲染使用 `Dispatchers.Default` + generation token；取消时在对象循环里检查并回收未发布位图；`close()` 在 `DisposableEffect(page.id)` 释放。渲染进行中若只追加了新对象，不重启整页渲染，完成后把追加后缀补画进位图。
- 新增 `CanvasBitmapLayerTest` 覆盖视口覆盖范围、像素密度与面积上限；Android 单测 **357 项通过**，APK 构建成功。

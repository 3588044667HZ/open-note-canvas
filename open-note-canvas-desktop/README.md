# open-note-canvas-desktop

Windows / macOS 桌面客户端（Compose Multiplatform Desktop，JVM 17）。与 Android 共用 `open-note-canvas-core`
（通过 Gradle composite build `includeBuild("../open-note-canvas-core")`，依赖
`com.opennote.canvas:open-note-canvas-core:0.1.0`）和私有云同步协议（SPEC-001 / SPEC-002 / SPEC-003）。

## 技术栈

- Kotlin 2.4.21 + Compose Multiplatform 1.13.0（Material 3）+ `org.jetbrains.kotlin.plugin.compose`
- 渲染：Compose `Canvas` / Skiko（`Image.makeFromEncoded(...).toComposeImageBitmap()`）
- PDF：Apache PDFBox 3.0.3（渲染 PDF 页为 PNG 背景；导出 PDF 时绘制笔迹/图形/文本/截图）
- 本地：SQLDelight JVM（`openJvmStore` / `createJvmDriver`，SQLite 文件）
- 网络：Ktor Client CIO 3.0.0 + kotlinx-serialization-json 1.9.0 + kotlinx-coroutines 1.10.2
- 打包：Compose nativeDistributions（Windows `packageMsi`，macOS `packageDmg`）

## 环境要求（Windows）

```powershell
$env:JAVA_HOME = 'E:\jdk17\jdk-17'                                   # JDK 17（jpackage 也在其中）
$env:ANDROID_HOME = 'C:\Users\...\AppData\Local\Android\Sdk'          # core includeBuild 的 Android target 需要
```

Gradle wrapper 使用缓存的 `gradle-8.13-bin.zip`；仓库顺序为阿里云镜像（google / public / gradle-plugin）
再 google() / mavenCentral() / gradlePluginPortal()。`local.properties` 不需要（无 Android target）。

## 构建 / 运行

```powershell
cd F:\open-note-workspace\projects\open-note-canvas-desktop

# 编译
.\gradlew.bat compileKotlin --no-daemon

# 启动桌面应用
.\gradlew.bat run --no-daemon
# 启动时会打印: Open Note Canvas desktop started
```

首次启动进入配对页：填写服务器地址（默认 `http://127.0.0.1:5000`）、设备名、配对码
（服务端管理员生成：`POST /api/admin/login {password:'admin123'}` → `POST /api/admin/devices/pair-code`），
点击 **Pair device**。配对调用 `POST /api/devices/pair` 保存 token，并调用 `GET /api/canvas/ping` 校验。
可在 Library 顶栏 **Unpair** 解绑（删除本地 token + 尽力吊销服务端设备）；本地库保留。
也可用环境变量 `OPEN_NOTE_CANVAS_HOME` 覆盖数据目录（默认 `~/.open-note-canvas`）。

## 自检（`--selftest`，非 UI 端到端）

```powershell
.\gradlew.bat run --args="--selftest" --no-daemon
```

- 自动使用 `../my-cloud-server/.venv/Scripts/python.exe` 在 `127.0.0.1:5056` 启动一个**私有临时服务器**
  （`DATA_DIR` 指向临时目录），测试结束后强制停止并清理临时目录；不触碰真实数据目录和 5000 端口。
- 覆盖并逐项打印 `PASS ...`（全部通过时退出码 0）：
  1. `server.started` / `pair.device1` / `config.persisted`：配对、token 落盘、ping 校验
  2. `tree.create`：创建 Notebook → Section → Page
  3. `objects.saved` / `outbox.enqueued`：保存 stroke、text、sticky、shape（core payload helpers）并入 outbox
  4. `sync.device1` / `server.ops.visible` / `server.tree.visible`：批量 push（≤200/批）、pull sinceSeq、游标
  5. `device2.sees.same.page`：第二台“设备”（独立 LocalStore + 独立 token）经树合并 + 同步看到同一页与全部对象
  6. `lww.*`：两台设备交替编辑（更高 clock 获胜）、过期写入被本地与服务端同时拒绝
  7. `asset.*`：导入 PNG 与 PDF（原始 PDF + PDFBox 渲染页 1 为 PNG 背景）、服务端下载校验 sha256、
     第二次 `assets/init` 返回 `exists=true`（SHA-256 秒传去重）、PDF 第 2 页切换、第二台设备看到图片对象与背景
  8. `table.list.created` / `drag.move.single.save` / `device2.table.list.moved` / `table.list.edited`：
     创建默认 4×4 表格与 3 项列表、模拟拖拽平移（预览不落库、释放只保存一次）、同步到第二台设备校验移动后 rect 与 payload 保留、
     编辑单元格文本/加行/编号列表并重算 rect
  9. 内容增强包（Content Pack）：`checklist.created` / `checklist.toggled`（checklist 3 项含 checked、旧 bullet JSON 仍可解码为 checked=empty、
     勾选切换生成更高 clock）/ `checklist.synced`（第二台设备看到 listStyle=checklist 与 checked）、
     `shapes.new.created` / `shapes.new.moved` / `shapes.new.synced`（line/arrow/triangle/diamond/star + direction trbl/tlbr，
     拖拽平移保留 payload 并同步）、`text.style.saved` / `text.style.synced`（bold/italic/underline/highlight 保存与同步）、
     `content.export.zip` / `content.export.pdf`（ZIP page.json 含 checked/新图形/bold/highlight 字段，PDF 提取 checklist 条目与样式文本且含 Bold 字体）
  10. `export.zip.*`：SPEC-001 目录布局打包 zip（manifest.json / notebooks/ / pages/ / assets/ / ink/），
     校验 zip 条目与 page.json 内容；`export.zip.tablelist` 校验 table/list payloadJson 进入导出；
     `export.pdf` / `export.pdf.tablelist`：PDFBox 导出 PDF，校验 `%PDF-` 文件头、页数以及表格单元格与列表条目文本可提取
  11. `import.zip.roundtrip` / `import.zip.tablelist`：zip 解压 → `ExportFormat.import` → 全新 LocalStore + 资源目录，
     校验页/对象/资源完整还原（含移动后的表格/列表 payload 与 rect）
  12. `rename.synced` / `softdelete.page.synced` / `softdelete.section.synced`：重命名与软删除（op + 服务端 API）同步到第二台设备
  13. `localstore.reopen`：关闭后重新打开 `desktop.db`，数据仍在

## UI 离屏冒烟（`--smoke-ui`，可选）

```powershell
.\gradlew.bat run --args="--smoke-ui" --no-daemon
```

用 Compose `ImageComposeScene` 在无窗口/无显示器的情况下把三个界面真实渲染成 PNG
（`build/ui-smoke/01-pair.png`、`02-library.png`、`03-editor.png`），并向编辑器画布发送合成鼠标拖拽事件：
验证 Pen 工具产生笔迹对象，再用 Select 工具拖拽预置的表格，确认 rect 平移且 payload 保留；
预置对象包含带勾选项的 checklist、三角形、箭头与粗体/高亮文本，`editor.content.render` 校验这些内容进入最终画面；
最终 `03-editor.png` 重新渲染为拖拽后的画面（含表格、列表、checklist、新图形、样式文本与 Inspector）。
输出 `PASS ui.*` 并以 0 退出；同样使用临时 home 和 5056 私有服务器，结束后停服清理。

## 打包

```powershell
# EXE 安装包（推荐 Windows）
.\gradlew.bat packageExe --no-daemon
# 产物: build\compose\binaries\main\exe\OpenNoteCanvas-0.1.0.exe

# MSI 安装包
.\gradlew.bat packageMsi --no-daemon
# 产物: build\compose\binaries\main\msi\OpenNoteCanvas-0.1.0.msi

# 免安装目录版（app image，内含可直接运行的 OpenNoteCanvas.exe）
.\gradlew.bat createDistributable --no-daemon
# 产物目录: build\compose\binaries\main\app\OpenNoteCanvas\
```

已验证在无预装 WiX 的机器上 `packageExe` / `packageMsi` 会自动下载 WiX 3.11 并成功产出安装包（EXE / MSI 约 80 MB；app image 约 125 MB）。
macOS 上可用 `./gradlew packageDmg`（`nativeDistributions` 已配置 `Exe`、`Msi` 与 `Deb` 目标格式）。

## 功能

### 1. 配置与配对
- 配置持久化：`~/.open-note-canvas/desktop-config.json`（`serverUrl`, `token`, `deviceId`, `deviceName`）
- 配对页 + 校验（ping）+ Unpair；配对后自动同步。

### 2. 本地优先数据层（core）
- `~/.open-note-canvas/desktop.db`（SQLDelight/SQLite 文件，`createJvmDriver` + `LocalStore`）
- `CanvasClient(baseUrl, token)` + `SyncEngine` + `CanvasRepository`
- 启动即读本地树；后台每 10 秒轮询同步；顶栏 **Sync** 手动同步
- push outbox 按 core 批量（≤200 op/批）；pull `sinceSeq`；对象冲突 LWW（core reducer / `LwwResolver`）
- 同步时 `TreeMerger` 只合并本地未知的远端 notebook/section/page（不覆盖本地编辑/墓碑）；
  `TreeReconciler` 把本地新建/重命名/软删除通过 Tree API 对齐服务端树，使新设备能发现离线创建的实体
- 状态栏展示：设备名/deviceId、服务器地址、outbox 待发数量、上次同步时间与
  `pushed / pulled / applied / cursor`、在线/离线状态与错误信息
- 说明：core 的 `createNotebook/createSection/createPage` 在服务端 POST 成功后会用服务端返回的无时钟 revision
  覆盖本地行；桌面端在创建后调用 `repair*Revision` 把本地 revision 提升为 `max(状态时钟, outbox 时钟)+1`，
  避免紧随其后的 rename/delete op 与 create op 时钟相同而在对端 LWW 平局失败（未修改 core）。

### 3. Library UI
- Notebook 列表（卡片选中）+ Notebook 详情：Sections 卡片、Pages 列表
- 新建 / 重命名 / 删除 Notebook、Section、Page（删除为软删除：本地 op 入队 + 服务端 DELETE，随后同步）
- 打开 Page 进入编辑器；支持整库或单个 Notebook 导出 ZIP、导出 PDF、导入 ZIP

### 4. Editor UI（Compose Canvas / Skiko）
- 无限画布：滚轮缩放（以光标为锚点，10%–1200%）；右键/中键拖动或 Hand 工具平移；左下角快捷键提示；右下角缩放控件
- 工具：**Hand / Pen / Text / Sticky / Shape(Rect|Ellipse|Line|Arrow|Triangle|Diamond|Star) / Table / List / Todo / Select / Erase**
  - Pen：鼠标拖动绘制笔迹（颜色 6 色、线宽 Thin 2 / Medium 3 / Thick 8），采样点包含 `x,y,p(=1.0),t(ms),tilt(=0.0)`，
    payload 为 `{"brush":"pen","color":"#AARRGGBB","width":..,"points":[...]}`；`rect` 为包围盒；`z` 递增
  - Text：点击创建文本对象并自动切到 Select，右侧 Inspector 输入文本（450ms 防抖保存新 revision）
  - Sticky：点击创建便签（5 色可选），文本在 Inspector 中编辑
  - Shape：拖动绘制矩形/椭圆/直线/箭头/三角形/菱形/五角星（颜色可选；工具栏下拉选择 7 种形状，
    拖动时实时预览所选形状；line/arrow 按拖动方向 dx*dy<0 记为 `trbl`，否则 `tlbr`）
  - Table：点击创建默认 4×4 表格（layerId `table`，`ObjectKind.TABLE`，列宽 120 / 行高 42，
    rect `{x,y,w=480,h=168}`，payload 见下）；创建后自动切到 Select 并选中
  - List：点击创建默认项目符号列表（`ObjectKind.TEXT`，layerId `ink`，rect `{x,y,w=320,h=140}`，
    items `["Item 1","Item 2","Item 3"]`，payload 含 `listStyle`+`items` 以区别于普通文本）；创建后自动切到 Select 并选中
  - Todo：点击创建 checklist（`ObjectKind.TEXT`，layerId `ink`，rect `{x,y,w=320,h=140}`，
    `listStyle="checklist"`，items `["Item 1","Item 2","Item 3"]`，checked `[false,false,false]`）；创建后自动切到 Select 并选中
  - Select：点击命中测试选中对象（虚线框高亮，含 TABLE 与列表型 TEXT）；按住对象拖动实时预览平移，
    释放时只调用一次 `saveObject` 持久化新 revision 与 rect（TEXT/STICKY/SHAPE/IMAGE/TABLE 平移 rect x/y，
    STROKE 同时平移 payload 全部点与 rect）；仅点击不移动只选中、不保存；`Delete`/`Backspace` 或 Erase 工具删除
  - 所有编辑调用 `repository.saveObject` / `deleteObject` → 本地立即生效并入 outbox，离线可用、重启后仍在
- 页面侧栏：按 Section 列出页面，点击切换；`+ Add` / 顶栏 `+ Add page` 新建并打开；`Rename page` / `Delete page`
- Inspector：选中对象的属性与删除；未选中时显示页面信息、背景资源与 PDF 页码导航（`< Prev` / `Next >` / Clear background）
  - 表格：标题显示 `Table`，点击单元格网格选中后编辑文本（450ms 防抖保存），`+ Row` / `- Row` / `+ Column` / `- Column`
    修改维度并重算 rect（`w=sum(columns.width)`、`h=sum(rowHeights)`），均经 `saveObject` 产生新 clock 并同步
  - 列表：标题显示 `List` / `Checklist`（checklist 样式时），多行文本框编辑 items（每行一项）、`Bullet` / `Numbered` / `Checklist` 切换、
    字号 `−` / `+`；checklist 时显示每项复选框控件可逐项勾选（立即保存），items 行增删时 checked 自动补 false / 截断，同样防抖/即时保存
  - 普通文本：`TextObjectEditor` 增加 Bold / Italic / Underline 切换、字号 `−` / `+`，以及 Highlight 色块
    None / Yellow `#FFFFF59D` / Green `#FFC8E6C9` / Blue `#FFBBDEFB` / Pink `#FFF8BBD0`，保存均产生新 clock；便签不变
- 渲染：笔迹（二次贝塞尔平滑、圆头圆角）；文本（`TextMeasurer` + `drawText`）；便签（圆角矩形 + 阴影 + 文本）；
  矩形/椭圆/line/arrow/triangle/diamond/star（line/arrow 支持 direction，箭头带实心三角箭头，其余形状沿用 fill/stroke 规则）；
  图片（缓存解码 `ImageBitmap`，按 rect 绘制，缺失时占位）；表格（表头/表体填充、单元格 style.fill 覆盖、
  网格线、单元格文本 padding 6 且自动换行裁剪、表头/粗体/斜体/颜色）；列表（`•` 或 `1.` 标记列 26 单位、
  剩余宽度悬挂缩进换行、字号/颜色/itemSpacing、行高约 `fontSize*1.35`；checklist 在标记列绘制 16×16 圆角方框，
  已勾选项绘制对勾）；文本样式（粗体/斜体/下划线，highlight 非空时逐行绘制高亮背景矩形）；PDF/图片页面背景（按背景资源像素尺寸 × 0.75 世界单位成帧）

#### Table / List payload（与 Android 共用，世界单位）

```json
{"rows":4,"cols":4,"columns":[{"width":120.0}],"rowHeights":[42.0],"cells":[{"r":0,"c":0,"rowSpan":1,"colSpan":1,"text":"","style":{"bold":false,"italic":false,"color":"#FF111827","fill":""}}],"borders":{"width":1.0,"color":"#FF9CA3AF","style":"solid"},"fills":{"header":"#FFF3F4F6","body":"#FFFFFFFF"},"fontSize":16.0,"color":"#FF111827","clip":true}
```

```json
{"listStyle":"bullet","items":["Item 1","Item 2","Item 3"],"color":"#FF111827","fontSize":20.0,"itemSpacing":6.0,"checked":[]}
```

```json
{"listStyle":"checklist","items":["Item 1","Item 2","Item 3"],"checked":[false,false,true],"color":"#FF111827","fontSize":20.0,"itemSpacing":6.0}
```

```json
{"text":"Styled text","color":"#FF111827","fontSize":24.0,"bold":true,"italic":false,"underline":true,"highlight":"#FFFFF59D"}
```

```json
{"shape":"arrow","stroke":"#FF2563EB","fill":null,"strokeWidth":2.5,"direction":"tlbr"}
```

- `PayloadCodec.table(json)` / `PayloadCodec.list(json)`：`list` 仅在 JSON 含 `items` 或 `listStyle` 时返回非空；
  `PayloadCodec.text(json)` 忽略未知键，不影响普通文本 payload；`PayloadCodec.encode` 支持 `TablePayload` / `ListPayload`。
- 向后兼容：缺省 `checked` 解码为 `emptyList()`（按 false 处理），`direction` 缺省为 `"tlbr"`，
  `bold`/`italic`/`underline` 缺省 `false`，`highlight` 缺省 `""`；`listStyle` 为 `"bullet" | "numbered" | "checklist"`。
- 空单元格可省略；渲染/PDF 将缺失单元格视为空字符串。颜色为 `#AARRGGBB`。

### 5. 资源（Assets）
- 本地副本：`~/.open-note-canvas/assets/<sha256>`；SQLite `assets` 表记录 mime / 尺寸 / 本地路径
- 插入图片（文件选择）：读字节 → sha256 → 存本地 → `AssetsApi.upload`（init 去重 / 分块 + hex CRC32 头 / complete）→
  创建 `image` 对象（`asset` = AssetRef，payload 含 name/mime/sha256）→ 画布渲染
- 插入 PDF：原始 PDF 与渲染页都上传（去重）；PDFBox 以约 96 DPI（超大页面自动降采样）渲染为 PNG →
  `repository.setPageBackground` + 服务端 `PUT /pages/<id>` 设置 `backgroundAssetId` → 画布渲染为页面背景；
  原始 PDF 页码映射保存在 `~/.open-note-canvas/pdf-pages.json`，支持前后翻页（按需渲染并上传新页 PNG）
- 导出 ZIP 时包含被引用的图片/背景资源以及原始 PDF 资源（`assets/<sha256>`）；远端对象引用本地缺失资源时按需 `AssetsApi.download`

### 6. 导出 / 导入
- 导出 ZIP：`ExportFormat.export` 生成 SPEC-001 目录（`manifest.json`、`notebooks/<id>/notebook.json`、
  `pages/<id>/page.json`、`pages/<id>/ink/<sha>.pb.zst`（每页笔迹 payload 聚合块）、`assets/<sha256>`），
  再用 `java.util.zip` 打包到所选位置（默认 Downloads，文件名带时间戳）
- 导入 ZIP：安全解压（拒绝路径穿越）→ `ExportFormat.import` → `LocalStore.saveState` + 资源复制到本地 `assets/`
- 导出 PDF：PDFBox 按页绘制背景图、笔迹、文本（粗体/斜体/下划线变体字体、下划线、逐行高亮背景矩形）、便签、
  矩形/椭圆/line/arrow/triangle/diamond/star、图片、表格（填充/网格线/单元格文本）与列表/checklist（标记/圆角复选框+对勾 + 换行条目）到 `.pdf`（A4 横向 842×595 pt，有背景时用背景帧尺寸）

## 数据位置

| 路径 | 说明 |
| --- | --- |
| `~/.open-note-canvas/desktop-config.json` | 配对配置（serverUrl/token/deviceId/deviceName） |
| `~/.open-note-canvas/desktop.db` | 本地 SQLDelight 库（文档树 + outbox + 游标） |
| `~/.open-note-canvas/assets/<sha256>` | 本地资源副本（图片 / PDF / PDF 渲染页 PNG） |
| `~/.open-note-canvas/pdf-pages.json` | 页面 ↔ 原始 PDF 的页码映射（翻页用） |

## 源码结构

```text
src/main/kotlin/
  Main.kt            入口（--selftest 或 Compose Window）
  Config.kt          DesktopConfig / ConfigStore / AppPaths
  Controller.kt      AppController：配对、同步循环、库操作、对象、资源、导入导出、状态
  Selftest.kt        --selftest 端到端自检（自动起停 5056 私有服务器）
  data/
    Models.kt        Stroke/Text/Sticky/Shape/Image/Table/List payload 模型、颜色与包围盒工具、movedObject 拖拽平移
    Assets.kt        AssetManager：本地资源、上传/下载、PDF 导入与翻页渲染、PDF 页码映射
    PdfUtil.kt       PDFBox 渲染与 PDF 导出
    Transfer.kt      服务器附加 API、TreeMerger、TreeReconciler、ZIP 导出导入、PDF 导出封装
  ui/
    App.kt           路由（Pair / Library / Editor）
    PairScreen.kt    配对页
    LibraryScreen.kt 库（Notebook / Section / Page 管理）
    EditorScreen.kt  编辑器（工具栏、页面侧栏、Inspector、文件对话框）
    CanvasView.kt    画布绘制、指针交互、命中测试
    Dialogs.kt       文本输入/确认对话框、按钮/色块/状态条、JFileChooser 封装
    Theme.kt         Material 3 主题与调色板
```

## 已知说明 / 限制

- 页面尺寸为 0（无限画布）；PDF 导出使用 842×595 pt 默认帧（有背景时用背景像素 × 0.75）。
- 文本对象创建时 rect 固定 300×140 世界单位，超出部分裁剪显示；后续可在核心层加入自动高度。
- 压感为固定 1.0（鼠标输入），`points` 已预留 `p/t/tilt` 字段。
- 表笔迹压缩文件 `ink/<sha>.pb.zst` 当前为笔迹 payload 的 JSON 聚合（非 zstd），用于保持 SPEC-001 目录结构完整。
- PDF 导出字体使用 PDFBox Standard14（Helvetica），非 Latin-1 字符替换为 `?`；正式排版可换嵌入字体。
- 页面 PDF 翻页映射（`pdf-pages.json`）为本机文件，不随 ZIP 导出；恢复后的页面仍显示当前背景 PNG。
- 同步策略为 LWW per object + 元数据（标题/删除）增量对齐；不做服务端逻辑。
- 本机无交互桌面截图能力：UI 通过 `gradlew run` 启动日志（`Open Note Canvas desktop started`）与 `--selftest` 覆盖验证。

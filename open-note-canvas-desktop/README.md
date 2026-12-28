# open-note-canvas-desktop

Windows / macOS 桌面客户端（Compose Multiplatform Desktop，JVM 17）。与 Android 共用 `open-note-canvas-core`
（通过 Gradle composite build `includeBuild("../open-note-canvas-core")`，依赖
`com.opennote.canvas:open-note-canvas-core:0.1.0`）和私有云同步协议（SPEC-001 / SPEC-002 / SPEC-003）。

## 技术栈

- Kotlin 2.4.21 + Compose Multiplatform 1.13.0（Material 3）+ `org.jetbrains.kotlin.plugin.compose`
- 渲染：Compose `Canvas` / Skiko（`Image.makeFromEncoded(...).toComposeImageBitmap()`）
- PDF：Apache PDFBox 3.0.3（渲染 PDF 页为 PNG 背景；导出 PDF 时绘制笔迹/图形/文本/截图）
- Word / PPTX 预览：Apache POI `poi-ooxml:5.3.0`（客户端离线解析 `.docx` 与 `.pptx`/XSLF，不联网）
- Markdown 数学公式：JLaTeXMath `org.scilab.forge:jlatexmath:1.0.7`（传递字体 `jlatexmath-font-greek` / `jlatexmath-font-cyrillic`，离线排版；GPLv2 with Classpath Exception，许可文本见 `src/main/resources/licenses/jlatexmath-*.txt`）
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
  14. Cloud Library（core `LibraryApi` 真实 API 自测，复用同一私有临时服务/数据）：`cloud.folder.create` /
      `cloud.folder.rename.move`（建/重命名/移动文件夹）、`cloud.upload.multichunk`（>4MB 多分片 + `uploadResume`
      `haveBlocks` 续传 + complete）、`cloud.upload.instant`（`exists=true` 秒传）、`cloud.search.index`（等待后台索引后
      按正文/文件夹名搜索命中 + excerpt/folderPath）、`cloud.file.open.recent.favorite.rename.move`、
      `cloud.download.verify`、`cloud.replace.upload` / `cloud.replace.reindex`（替换上传 rev+1、过期 rev 409、
      旧索引失效、新索引命中）、`cloud.trash.file.restore` / `cloud.trash.file.purge`、
       `cloud.trash.folder.restore` / `cloud.trash.folder.purge.release`（彻底删除文件夹时内部文件保留为未归档回到根目录）/
      `cloud.trash.empty`、`cloud.unauthorized.401`（无效 token → `ApiException(code=10401)`）
  15. PDF 标注（阶段 2）：
      - `annotation.select.*` / `annotation.geometry.clamp` / `annotation.ink.filter` / `annotation.anchor.roundtrip` /
        `annotation.id.palette.constants`：纯函数文本选择（多行、中文、部分选择、空选/中心点语义）、ink 点过滤与短笔画拒绝、
        anchor JSON 往返、id 正则与 5 色调色板/透明度/线宽常量
      - `pdf.textlayer.extract` / `pdf.textlayer.aligned.render` / `pdf.textlayer.fancy`：PDFBox 生成中英文两行测试 PDF，
        校验文本片段非空且 rect 在 0..1、行序正确、与 PDFRenderer 渲染页像素对齐；本机存在 `Fancy_Word_MCP_Demo.pdf` 时额外校验首页
      - `cloud.annotation.*`：core `LibraryApi` 真实联调（保存 highlight/ink/note/bookmark → 列表排序与 anchor JsonObject →
        更新 rev 1→2 与过期 rev/错误 sha 409 → 删除幂等与 404 → clear → 替换上传后旧 sha 隐藏/旧 sha 保存 409/新 sha 可标注 → 401）
  16. 导出带标注 PDF（阶段 2.1）：
      - `pdf.export.name`：`exportAnnotatedName` 去 `.pdf`（大小写不敏感）+ ` (annotated).pdf`，无后缀直接追加
      - `pdf.export.geometry`：纯函数 `normPointToPdfUser` / `normRectToPdfUserSpace`（crop box 偏移 + `/Rotate` 0/90/180/270 反变换）
      - `pdf.export.basic` / `pdf.export.pixels` / `pdf.export.note` / `pdf.export.outline`：合成含中英文文本的两页 PDF +
        highlight/underline/strikeout/ink/note/bookmark（每页多个书签加序号）导出后用 PDFBox 重新加载：页数/原文本保留、
        输入字节未变、渲染像素采样校验各标注颜色落在预期归一化区域（含高亮下文字仍可读）、note 标准 `PDAnnotationText`
        的 `/Contents` 与 `/T=Note`、大纲条目与目标页索引
      - `pdf.export.empty` / `pdf.export.failure.cleanup`：无标注导出合法副本；非法输入失败时不残留半成品/临时文件
      - `pdf.export.rotation.90` / `.180` / `.270`：`/Rotate` 页面在显示坐标放置 ink/highlight，导出渲染校验正确旋转位置像素
        且未旋转的错误位置保持空白
      - `pdf.export.annotations.api`：用真实 `LibraryApi` 保存的标注（highlight/ink/note/bookmark）联调导出并校验 note 内容/大纲/原文字
  17. 标注体验补全 1（阶段 2.2，Undo/Redo + Eraser + Edit Note，当时共 127 项检查）：
      - `annotation.erase.rect` / `.ink` / `.note` / `.bookmark.excluded` / `.nearest`：橡皮擦命中纯函数测试
        （highlight/underline/strikeout 在 rect 内/容差内/外，ink 近/端点/远及线宽阈值 `max(0.015,(width/pageWidthPt)*1.5)`，
        note 距离阈值 0.035 与页面纵横比换算，bookmark 永不命中，多命中时选距离最近者）
      - `annotation.history.stack`：历史栈纯逻辑（Create/Delete/EditNote 动作；push 清空 redo；连续 undo/redo 指针移动；
        max 3 与默认上限 50；clear/空栈边界）
      - `annotation.ux.*`：`PdfReaderController` + 真实私有服务联调：加载后创建 ink → Undo（服务端消失）→ Redo（同 id 复活 rev=3）
        → 删除 → Undo（同 id 复活）→ 新建 note 清空 redo → EditNote（仅改 note，rev+1，其余字段不变）→ Undo/Redo 文本与 rev 正确
        → Eraser 未命中不发请求/命中删除 note → Undo 复活（保留编辑后文本）→ 外部修改导致编辑/Undo 409 时本地列表与历史栈不变并提示
        → Refresh 加载外部状态并清空历史 → 书签创建/关闭删除与连续 Undo → Clear all 清空历史且不入栈 → sha 不一致时禁止所有修改
  18. Reader 导航与缩放增强（阶段 2.3：缩略图 / 内置大纲 / 缩放平移，当前共 142 项检查，新增 15 项）：
      - `reader.viewport.fit` / `.zoom.pan` / `.clamp` / `.zoom.limits`：`PageViewport` 纯函数测试——fit 居中与显示页矩形、
        zoom=1/2/3 + pan 偏移下 `toNorm`/`toViewport`/`viewportToNorm`/`normToViewport` 往返误差 < 1e-3、
        `clampPan` 边界（zoom=1 强制 0；zoom=2/3 按每轴最大偏移 clamp；NaN/Inf 归零；页面某轴仍小于视口时该轴锁定 0）、
        zoom 1..4 步进 1.25 与越界 clamp、`readerRenderSpec`（fit 1600/2200/4MP，zoom>1 目标 1600×zoom 上限 3200/8MP）
      - `pdf.outline.parse` / `.empty` / `.limits.flatten`：PDFBox 生成含 3 层嵌套（Chapter 1 → Section 1.1/1.2 → Sub 1.2.1、Chapter 2）
        及无目标条目的测试 PDF → `parsePdfOutline` 返回标题/页索引/children 并跳过无效目标；无大纲 PDF 返回空；
        `parsePdfOutline(doc, maxEntries=3, maxDepth=1)` 数量/深度上限；`flattenPdfOutline` 深度与折叠；
        无效/缺失/命名目标不存在的大纲条目被跳过、其有效子条目提升到上层且不抛异常
      - `pdf.thumbnail.render`：`PdfDocument.renderThumbnail` 生成第 1/2 页缩略图（144×96，纵横比 1.500 与原页 300:200 一致），
        以及 zoom=4 高分辨率渲染尺寸/像素上限（`<= 3200` 边长、`<= 8MP`）且大于 fit 渲染宽度
      - `reader.nav.initial` / `.zoom.pan` / `.pan.ignores.annotate` / `.page.reset` / `.thumbnail` / `.zoom.rerender` / `.reset.fit`：
        `PdfReaderController` + 真实私有服务联调：初始 zoom=1/pan=0/空大纲；连续 zoomIn 到 1.5625 与 4.0 上限；
        `panBy` 在 1000×800 视口按页面 420×297pt clamp 到 `(±1500, ±1014.29)`；zoom=4 重渲染位图宽 3200；
        `zoomOut` 到底归 1 且 pan 清零；工具 PAN 下调用文本标注创建不产生/不发请求；带 pan 切页后 zoom/pan 重置且新页渲染；
        `requestThumbnail(0/1)` 惰性生成 144px 宽缩略图（重复请求去重）；zoom=1.5625 重渲染位图宽 2500（> fit 1600）；
        `resetZoom` 回到 fit 并重渲染为 fit 分辨率
  19. 统一搜索 + 图书馆 PDF 作为画布笔记打开（阶段 3）：
      - `search.notes.*`（`UnifiedNoteSearch.kt` 纯函数）：notebook 标题匹配（大小写不敏感/trim/跳过已删除 notebook 与 page）、
        page 标题匹配与 `path="Notebook / Section"`、中文 notebook/page/TEXT/STICKY 文本、LIST/CHECKLIST 条目、TABLE 单元格文本、
        未知 payload/坏 JSON/STROKE 安全跳过、snippet（命中前 40 + 后 60 字符，空白折叠，首尾 `…`）、
        `limit=50` 与自定义 limit/0、page 标题命中排在内容命中前、无命中/空查询返回空
      - `search.library.indexed` / `search.unified.notes_and_library` / `.folder_and_notes` / `.page_title_clear`：
        私有服务上传 txt+pdf 到 `Unified Search Docs` 文件夹并等待索引 → `UnifiedSearchController` 同时返回 Notes 命中
        （本地页面内容/标题与 notebook）和 Cloud Library 命中（`LibraryApi.search` 文件夹 `path`、文件 `excerpt`/`folderPath`）；
        清空查询重置两个区块
      - `search.unified.stale.discarded` / `.library_error_isolated` / `.unpaired_hint` / `.retry`：
        慢的旧 Library 请求在第二次搜索后被丢弃；Library 抛错时 Notes 仍返回且 Library 区块单独显示错误；
        未配对不请求 Library 并提示配对；失败后非强制重复搜索被跳过，`force=true` 重试成功
      - `import.pdf.only_pdf` / `.naming` / `.limit_plan` / `.pages_meta`：仅 PDF 判定（previewKind/ext/name）；标题去 `.pdf`
        （大小写不敏感、trim，空则 `Imported PDF`）；`MAX_PDF_IMPORT_PAGES=100` 计划（101 → 导入前 100 + truncated）；
        `Page N` 标题、严格递增 `orderKey`、`pixel×0.75` 页面世界尺寸、超限提示文案
      - `import.pdf.notebook` / `.backgrounds_assets` / `.open_first_page` / `.outbox_sync` / `.library_untouched`：
        上传 2 页测试 PDF 到 library → `CloudLibraryController.openPdfAsCanvasNote` 下载并导入（重复触发被忽略）→
        新 notebook “Unified Import Test” + 1 个 “PDF” section + 2 页（`orderKey` 递增、尺寸 420×297、背景非空）；
        两个不同 PNG 背景资产本地存在且 sha256/尺寸注册一致、原 PDF 资产保留；`onOpenPage(notebookId, firstPageId)` 回调正确且
        `LocalStore.getPage` 可读；导入后 outbox 有该 notebook 操作，`syncNow()` 后服务端树含 1 section/2 pages 且背景非空；
        library 文件 sha/name/rev 与 annotations 未改动
      - `import.pdf.bad_no_notebook`：坏 PDF / 空字节 / 仅 `%PDF-1.4` 头的文件返回失败且不创建 notebook
  20. PPTX 预览（阶段 4，当前共 177 项检查，新增 9 项）：
      - `pptx.file.preview_kind`：`.pptx`（按 ext / name / previewKind）`effectivePreviewKind="pptx"` 且 `canPreview=true`，
        `previewKindLabel` 为 `PPTX preview (.pptx)`；`.ppt` 仍 `download` 且不可预览（`Download only`）；不算 PDF 导入文件
      - `pptx.parse.slides.dimensions` / `pptx.parse.text.runs` / `pptx.parse.shapes` / `pptx.parse.table` / `pptx.parse.picture` /
        `pptx.parse.slide2.limits`：POI 内存生成 2 页 960×540pt `.pptx`（标题+正文 run 含粗体/斜体/下划线/字号/颜色/字体/中文、
        椭圆自选图形含填充/线色/线宽、带文字圆角矩形、连接线、2×3 表格含表头填充与字号、内嵌 PNG 图片、第二页中文文本）→
        `PptxPreview.parse` 断言页数/尺寸/run 样式/表格单元格/图片字节与 mime/320×200 像素/所有 anchor 在 0..1 且 z 顺序保留；
        `maxSlides=1` 上限截断；幻灯片上限 200、每页形状 500、预览 50MB 常量
      - `pptx.parse.empty_presentation` / `pptx.parse.errors`：0 页演示文稿解析为 0 slides 不抛异常（视图显示空提示）；
        空字节、非 pptx 文本、截断 ZIP、OLE2 魔数（加密/旧 .ppt）、>50MB 字节均抛 `PptxParseException` 且消息可读
  21. 最近/继续首页 + PDF 阅读进度（阶段 5，当前共 196 项检查，新增 19 项）：
      - `activity.clamp`：`clampPageIndex` 负数/越界/单页/`pageCount<=0` 归 0
      - `activity.reading.record.order.dedupe.cap`：打开记录时间倒序、重复打开移到最前并去重、更新名称/路径/页码、保留已存页码、
        上限 30 丢弃最旧、自定义 cap
      - `activity.reading.nonpdf.page0`：TXT/MD 等非 PDF 记录 `pageIndex=0/pageCount=0` 与预览类型；`readingProgressLabel`
        （`Page 3 / 12`、无页数 `Page 5`、越界 clamp、非 PDF 为 null）与 `readingTypeLabel`
      - `activity.reading.sha.reset`：同 sha 更新页码、重命名保留页码、sha 变化重置 0 并采用新 sha、更新 clamp、
        `recordReading` sha 变化即使传显式页码也重置、`savedPageIndex`（同 sha/变化/initialPage 优先/clamp）、未知 fileId 不变
      - `activity.notes.record.dedupe.cap`：笔记时间倒序、重复打开移到最前、标题快照、null 标题保留旧快照、上限 30、空 id 忽略
      - `activity.notes.tree.filter`：已删除 notebook/section/page 与缺失页面过滤、最新标题解析、移动页面按实际 section 解析、
        limit 截断
      - `activity.home.data.compose`：`buildHomeData` 阅读与笔记各自倒序取前 10、过滤 ghost 页面、自定义 limit
      - `activity.json.roundtrip` / `activity.json.corrupt.tolerance`：`encodeActivity`/`decodeActivity` 往返相等与字段完整；
        垃圾/数组/null/空白 → 空；坏条目跳过、合法条目 clamp；`normalizeReading`/`normalizeNotes` 去重最新 + clamp
      - `activity.store.persist.reload` / `activity.store.corrupt.recover` / `activity.store.write_failure_tolerant`：
        临时 `recent.json` 原子写入（无 `.tmp` 残留）、重新实例化恢复阅读进度与笔记、损坏文件加载为空且下次记录恢复、
        嵌套目录创建、写入失败（目标为目录）不抛异常且内存历史仍更新
      - `activity.notes.open.integration`：`AppController.recordNoteOpened` 从树解析标题、缺失页面/notebook 拒绝、
        重复打开去重移前、页面重命名后 Home 显示最新标题、删除页面后 Home 过滤但历史保留、落盘 `recent.json`
      - `progress.open.initial.clamp`：上传 2 页测试 PDF 到私有服务；`PdfReaderController(initialPage=1)` 加载后停在第 1 页
        且记录 `ReadingEntry`（sha/name/ext/previewKind/folderPath/pageCount）；`initialPage=99` clamp 到 1；`-5` clamp 到 0
      - `progress.goto.persist`：`goToPage(1)` 更新内存与磁盘 `recent.json` 页码及 `lastReadAt`；`previousPage`/`nextPage` 同样更新
      - `progress.reopen.restore`：关闭后新 Reader（无 `initialPage`）重新打开恢复上次第 1 页并渲染
      - `progress.sha.replace.reset`：真实替换上传（`uploadInitReplace` → 新 sha）后打开从第 0 页开始并采用新 sha；
        旧 sha 快照打开时因 `annotations` sha 不一致重置为第 0 页并切换到服务端 sha，随后翻页保持新 sha 不循环重置
      - `progress.outline.jump`：4 页带大纲测试 PDF 点击大纲目标页（第 2 页）更新进度为 `2/4`
      - `progress.failure.no.record`：不存在的文件加载失败为 ERROR、不写入历史、不影响已有进度
  22. 图书馆 Markdown 编辑器（阶段 7，当前共 230 项检查 = 原 207 + 新增 23 项）：
      - 纯函数 `md.edit.*` / `md.filename.rules` / `md.dirty.baseline.stats` / `md.limits.empty` /
        `md.encode.decode.template` / `md.conflict.detect`：工具栏全部动作（空选/选区/多行/切换取消/光标与选区映射）、
        文件名补 `.md`/非法扩展名/非法字符/超长、dirty/baseline 不 trim、4MB 精确边界与空内容保护、
        UTF-8 去 BOM→GB18030→容错回退、UTF-8 无 BOM 保存与 CRLF 保留、新建模板、409 判定
      - 真实私有服务集成：`md.integration.create`（All Files 当前文件夹新建 `notes` → 自动 `.md` + 模板 + 列表刷新）、
        `.create.duplicate`（重名返回 `notes (1).md`）、`.create.invalid`（`.txt` 拒绝不发请求）、`.load`（加载/`/open`/阅读历史）、
        `md.state.mode.keeps.draft`（工具栏 BOLD + Edit/Split/Preview 切换保持文本/选区/dirty）、
        `.save.replace`（replace 上传 rev+1/sha/size/baseline/列表/历史）、`.save.search`（FTS 命中新词）、
        `.conflict.keep`（旧 rev 409 保留草稿与选区、服务端不被覆盖）、`.conflict.reload`（重新加载最新 rev/sha/内容并重置 dirty）、
        `.conflict.save.after.reload`（重新加载后可再次保存）、`.empty.block`（0 字节禁止保存且不发上传）、
        `.save.error.keep`（文件已删除 404 等其它错误保留草稿可重试）、`.toolarge`（>4MB 不读取内容、禁止编辑/保存）、
        `.reload.missing`（文件夹被删除后重载提示重新打开且保留草稿）
  23. Markdown 数学公式 / 表格（Desktop，当前共 245 项检查 = 原 235 + 新增 10 项）：
      - `md.math.scan.delimiters` / `md.math.scan.code.skip` / `md.math.scan.escapes.currency` /
        `md.math.scan.placeholder.unique` / `md.math.scan.restore.display`：`$...$`/`$$...$$`/`\(...\)`/跨行 `\[...\]` 扫描、
        fenced ```/~~~ 与行内代码跳过、`\$`/`\\` 转义、货币/空白/空内容/后随数字/未闭合拒绝、前缀避碰唯一 token、
        display token 独占段落、原始源文本精确恢复（`raw` + `restoreRaw`）
      - `md.math.parser.blocks.inline` / `md.table.parse`：`MdParser.parse` 的标题/段落/显示公式段落/列表/引用块与
        `MdParser.parseInline` 行内占位符（inlineContent 注解）+ 粗体 span + http(s) 链接保留；基础 GFM 表格列对齐解析
      - `md.math.render.basic`：JLaTeXMath 渲染 `y=\theta_0+\theta_1 x`、`\sum_{i=1}^n i=\frac{n(n+1)}2`、
        `\begin{bmatrix}1&x_1\\1&x_2\end{bmatrix}`、`X\oplus Y` 均非 error 且宽高合理（136×30 / 182×80 / 92×66 / 79×27 @24px）
      - `md.math.render.bad.fallback` / `md.math.render.cache`：`\frac{1`、`\unknowncommand`、`\href`/`\includegraphics`
        不抛异常并返回 error=true 的可读降级图；缓存同键命中同一结果、尺寸/颜色变体独立、上限 256
  24. Markdown 图片解析/渲染 + Split 视图双向自动滚动（Desktop，当前共 257 项检查 = 原 245 + 新增 12 项）：
      - `md.image.parse.basic.attrs` / `md.image.units.convert` / `md.image.alt.clean`：独立成段 `![alt](dest "title"){width=... height=...}`
        解析（`<dest>`、目标嵌套括号、alt 内 `\(...\)` 占位符清洗为可读 TeX、无 `MDMATHXPLACEHOLDER`/`END`）、
        属性宽高单位 px/pt/cm/mm/in/%/纯数字换算（400pt = 533.33dp、1in = 2.54cm = 25.4mm = 96dp、% 为容器相对）
      - `md.image.safety.reject` / `md.image.parse.malformed.inline`：拒绝 `javascript:`/`vbscript:`/`file:`/非图片 `data:`/SVG/
        协议相对与 UNC/Windows 盘符路径（降级为清洗后的 alt 文本）；未闭合/非独立 `![` 保留文本，段落内行内图片降级为 alt 文本；
        支持 `<dest>`/标题/属性忽略 `#id .class`
      - `md.image.data.decode` / `md.image.path.normalize` / `md.image.cache.lru`：`data:image/*;base64` 解码（20MB 上限、
        MIME/base64/解码失败返回 null）；相对/绝对 Cloud 路径 `.`/`..` 规范化为 `/111/...`、越根夹紧、空/控制字符拒绝；
        图片内存缓存 LRU 256（失败 null 也缓存）
      - `md.image.size.layout` / `md.split.scroll.mapping` / `md.split.scroll.sync`：图片展示尺寸按宽高属性约束且夹取到容器宽
        （无属性保持宽高比；400pt = 533dp 在 300dp 容器内夹取为 300dp）；Split 比例映射 `round(fraction * targetMax)` 夹取/
        负值/max=0 安全忽略；状态机双向同步/回显抑制/max 出现后补同步/驱动侧 max 增长重对齐，无回环
      - `md.image.resolver.data.cache`：`MarkdownEditorState.resolveMarkdownImage` 委托 controller 解码 `data:` 图片并缓存
        （重复请求同一 bitmap 实例；非法 data/危险 scheme/缺失 Cloud 图片返回 null 且失败结果缓存）

## UI 离屏冒烟（`--smoke-ui`，可选）

```powershell
.\gradlew.bat run --args="--smoke-ui" --no-daemon
```

用 Compose `ImageComposeScene` 在无窗口/无显示器的情况下把界面真实渲染成 PNG
（`build/ui-smoke/01-pair.png`、`02-home-empty.png`、`02-library.png`、`03-editor.png`、`04-pptx.png`、`05-pptx-empty.png`：
其中 `02-home-empty.png` 校验配对后默认 Home 的空状态（`ui.home.empty.screen`），记录一条阅读历史与一条笔记历史后
`02-library.png` 渲染带 Continue Reading `Page 2 / 3` 与 Recent Notes 的 Home（`ui.home.screen`，校验 Home 数据组合）；
04/05 用离屏 `PptxView` 渲染含中文/粗斜体下划线/圆角矩形/椭圆/星形/三角形/直线/表格/PNG 图片的幻灯片与空演示文稿，
校验 `ui.pptx.render`），并向编辑器画布发送合成鼠标拖拽事件：
验证 Pen 工具产生笔迹对象，再用 Select 工具拖拽预置的表格，确认 rect 平移且 payload 保留；
预置对象包含带勾选项的 checklist、三角形、箭头与粗体/高亮文本，`editor.content.render` 校验这些内容进入最终画面；
最终 `03-editor.png` 重新渲染为拖拽后的画面（含表格、列表、checklist、新图形、样式文本与 Inspector）。
阶段 6/6.1 追加 `06-reader-fullscreen.png`（PDF Reader 全屏）与 `07-preview-fullscreen-txt.png` /
`08-preview-fullscreen-pptx.png`（TXT/PPTX 全屏预览，校验 CloudPreviewState 提升状态保持）。
阶段 7 追加 `09-markdown-editor-split.png`（Markdown 编辑器 Split 分栏 + 格式工具栏 + 未保存标记）与
`10-markdown-editor-fullscreen.png`（全屏编辑器，校验切换模式/全屏后草稿/选区/dirty 保持）。
Markdown 数学/样式追加 `11-markdown-math.png`（第 12 章最小二乘法：标题/引用/列表/行内公式/`\[...\]`/`$$` + `bmatrix` + `\sum`/`\frac`/代码块原样）、
`12-style-compare-top.png`（`H:\my-typora\samples\style-compare.md` 第 1–7 节：标题/引用/列表/代码/表格）、
`13-style-compare-math.png`（第 8 节数学：`$...$`、`$$...$$`、`bmatrix`、`aligned`）、
`14-style-compare-table.png`（第 7 节表格：单元格内联样式/链接/代码与列对齐）。
阶段 3n 追加 `15-markdown-image-loaded.png`（注入读取本机 `H:\最优化课本\figures\lesson12\ls_projection.png`（候选含
`H:\新优化课本\...`）的 resolver，真实显示投影图而非原文/占位符）、`16-markdown-image-placeholder.png`（resolver 返回 null，
显示清洗 alt + 路径 + “Image not found” 占位卡片，无数学占位符/原始 `![...]`）、`17-markdown-split-scrolled.png`（长 Markdown
Split 视图编辑器/预览双向按比例同步滚动后停在同一 Section 段落附近）。
输出 `PASS ui.*`（当前 16 项 = 原 14 + 新增 2）并以 0 退出；同样使用临时 home 和 5056 私有服务器，结束后停服清理。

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
- 顶栏 `Home | Notes | Cloud Library` 顶层切换（配对后默认 Home，见 3h）；Notes 页原有功能全部保留

### 3b. Cloud Library（云端图书馆，阶段 1 基础阅读器）
- 共用现有配对配置（`serverUrl` / `token` / `deviceId`），不新增第二套配对；所有请求经 core `LibraryApi`
  （不另写网络层）；401（`ApiException.code == 10401`）自动 `unpair()` 清配对并回配对页提示，本机 Canvas 数据库保留
- 视图：**All Files**（文件夹进入/面包屑，含根目录）、**Favorites**、**Recent**、**Trash**、**Search**
  （450ms 防抖 + 回车/按钮；清空回全部文件；结果含文件夹 + 文件、`folderPath` / `excerpt`）
- 文件夹：新建（当前目录）、重命名、移动（对话框选择根目录或 active 文件夹，排除自身及子孙，防环由后端兜底）、删除（移入回收站）
- 文件：多选上传（`JFileChooser` 多选，4MB 分片、进度条、取消/重试/移除，`exists:true` 秒传，`haveBlocks` 续传，
  完成后刷新队列与列表）、替换上传（确认覆盖 + 同扩展名校验 + `rev` + 服务端 409 msg 展示）、
  下载（带 token 流式写盘，另存为确认覆盖，不把大文件读入 Compose 状态）、收藏/取消、重命名（保留扩展名）、移动、删除
- 回收站：恢复、彻底删除（文件夹确认文案：内部文件会保留为未归档文件并放回根目录）、清空
- 打开/预览/下载前调用 `POST /api/library/files/<id>/open`（失败忽略）记录最近
- 前端校验：允许扩展名 `.doc .docx .ppt .pptx .pdf .txt .md .markdown`，单文件 ≤500MB，空文件/不支持类型提示
- 预览（独立基础 Reader）：
  - **PDF**：点击/预览进入带标注的 PDF Reader（见 3c；原只读 PDFBox 翻页分支保留为后备）；TXT/MD/Word 预览分支不变
  - **TXT**：UTF-8(BOM 去除) → GB18030 → 容错解码，可滚动/可复制
  - **Markdown**：只读安全渲染（标题/粗体/斜体/行内代码/代码块/列表/引用/分隔线/段落；链接仅 http/https，不执行原始 HTML、不联网）
  - **Word `.docx`**：Apache POI 解析（标题/段落格式/表格/图片，50MB 上限，不联网）；`.doc/.ppt` 仅下载
  - **PowerPoint `.pptx`**：Apache POI XSLF 原生 Compose 预览（见 3g；`.ppt` 仍仅下载）
  - 预览弹窗均保留下载入口、加载/错误/重试/空状态

### 3c. PDF 标注 Reader（阶段 2，Desktop）
- 打开 Cloud Library 的 PDF 进入 `PdfAnnotationReaderDialog`（大对话框，全屏式布局；关闭/返回、文件名、下载原文件保留）；
  预览/下载前仍调用 `/open`，关闭时释放 `PdfDocument` 并删除临时文件
- 顶栏：**Undo / Redo**、下载、Export PDF；工具行：页码 `n / pageCount`、上一页/下一页、工具（**Highlighter / Underline / Strikeout / Pen / Note / Eraser**）、
  5 色调色板（黄 `#FFD85A`、绿 `#A8E6A3`、蓝 `#9CCBFF`、粉 `#FFB3C7`、红 `#FF8A80`）、**Bookmark** 当前页开关、
  **Annotations 面板**开关、**Refresh annotations**
- 页面：整页 fit 渲染（PDFBox 3.0.3，按 crop box 与 `/Rotate` 处理显示尺寸），标注以归一化坐标 × 当前显示页矩形叠加绘制：
  highlight 半透明填充（≤0.4）、underline 底边线、strikeout 中线、ink 圆头折线（线宽 = DTO `width` PDF 点 × 显示页宽px / 页宽pt）、
  note 圆点标记；临时选框与临时墨迹实时绘制
- 文本层（`data/PdfTextLayer.kt`）：PDFBox `PDFTextStripper` 子类按页收集 `TextPosition`，换算为左上原点 0..1 归一化坐标
  （PDFBox 3 的 `xDirAdj/yDirAdj` 未应用页面旋转，代码显式按 90/180/270 变换），按行/词间隙聚合为文本片段并惰性缓存；
  提取失败时降级提示“文本选择不可用”，仍可阅读/墨迹/便签/书签
- 文本选择高亮：Highlighter/Underline/Strikeout 模式拖拽选框 → 纯函数 `selectTextFragments`（片段中心落入选框、按行聚类、
  行内按 x 排序合并外接 rect、行间 `\n`、trim）→ 有文本立即 `LibraryApi.saveAnnotation`（kind、`anchor={"rects":[...]}`、quote、
  当前颜色、highlight opacity=0.4 其它 1.0、width=2.5）；空选择提示不创建；409 提示文件已更新并禁用当前过期视图
- Pen：按下-拖动-抬起收集归一化点（过滤过密点/过短笔画）保存为单条 `ink` 标注（`anchor={"strokes":[[[x,y],...]]}`）；
  Note：点击页面 → 多行便签对话框 → 非空保存 `kind=note`（`anchor={"x":..,"y":..}`）；Bookmark：当前页已有则删除第一个，
  否则创建 `kind=bookmark`（`anchor={}`）；失败不改变本地列表并提示
- Annotations 面板：按页/created/id 排序列出（kind、页码、quote/note/ink 摘要），点击跳页、单条 note **Edit**（预填编辑）、单项删除、**Clear all**（确认后
  `clearAnnotations`）、空状态；加载中/失败重试状态
- 同步：打开 PDF 后调用 `LibraryApi.annotations(fileId)`；返回 `sha256` 与当前 `file.sha256` 不一致时提示内容已更新、不叠加/不允许保存；
  支持 Refresh annotations；网络/404/409/401 走现有 Cloud Library 错误提示与 401 解除配对逻辑；不做离线 outbox
- 导出带标注 PDF（阶段 2.1，`data/PdfExport.kt` + 顶栏 **Export PDF**）：
  - 前置检查 PDF 已加载、`annotationsLoaded` 且无 `annotationsError`、`contentChanged=false`（否则提示并阻止，不静默导出缺标注文件）；
    点击后经 `FilePick.saveFile("Export annotated PDF", exportAnnotatedName(file.name), listOf("pdf"))` 选择保存位置（默认 Downloads）
  - 后台 IO 导出（`exporting` 状态置忙、禁用重复点击、顶部进度提示），成功显示保存路径、失败显示错误；原 **Download** 仍只下载原文件，
    输入 PDF 文件/字节永不修改，失败清理临时文件、原子替换目标文件
  - PDFBox 3 追加内容流（`AppendMode.APPEND`，保留原页数/内容/文本层）：highlight 用 `PDExtendedGraphicsState` 非/描边 alpha
    （≤0.4）填充 rect、underline 画 rect 显示底边线、strikeout 画显示垂直中线、ink 按 strokes 折线（线宽=`width` 点、圆头圆角）、
    note 画可见圆形标记并写入标准 `PDAnnotationText`（`/Contents`=便签、`/T=Note`、颜色/矩形）、bookmark 生成文档大纲
    `PDDocumentOutline`/`PDOutlineItem`（标题 `Bookmark p.N`，同页多个加 ` (序号)`，目标指向对应页）
  - 坐标：显示页左上原点 0..1 归一化 → 撤销 `/Rotate` 0/90/180/270 旋转 → 乘 crop box 宽高并加 crop box 左下偏移 → PDF 默认用户空间
    （左下原点 y 向上）；纯函数 `normPointToPdfUser` / `normRectToPdfUserSpace`，旋转页渲染像素测试覆盖 90/180/270

### 3d. 标注体验补全 1（阶段 2.2，Desktop：Undo/Redo + Eraser + Edit Note）
- **Undo/Redo**（顶栏 **Undo** / **Redo** 按钮，快捷键 `Ctrl+Z` / `Ctrl+Y` / `Ctrl+Shift+Z`）：
  - 作用域为当前 Reader 会话/当前文件/当前 sha，历史栈最多 50 条；动作模型 `AnnotationAction.Create(snapshot)` /
    `Delete(snapshot)` / `EditNote(id, beforeNote, afterNote)`，纯逻辑 `AnnotationHistory`（`data/PdfAnnotations.kt`）；
    新操作入栈清空 Redo，Undo/Redo 本身不入栈，仅在服务端成功后移动指针（`peek` → 请求 → `commit`）。
  - 所有创建（highlight/underline/strikeout/ink/note/bookmark）在服务端成功后入栈 `Create`；面板删除 / Eraser 擦除 /
    书签关闭删除成功后入栈 `Delete`；便签编辑成功后入栈 `EditNote`。
  - Undo Create → `deleteAnnotation(id)`；Redo Create → 相同 id/字段 `saveAnnotation(rev=null)` 复活；
    Undo Delete → 相同 id/字段 `saveAnnotation(rev=null)` 复活；Redo Delete → `deleteAnnotation(id)`（已删幂等）；
    Undo/Redo EditNote → 相同 id/字段仅改 note，`rev` 使用该标注当前本地 rev。
  - 操作串行：任意请求进行中（`saving`）禁用工具/书签/删除/编辑/Undo/Redo/Clear all 并在控制器内拒绝新请求；
    失败不修改本地列表与历史栈，409 提示 `Conflict (409): <服务端 msg>. Refresh annotations and try again.`（不静默清空列表，
    刷新后重新加载服务端状态）；401 沿用既有解绑逻辑；关闭/刷新/重新加载（含切换文件新建 controller）/Clear all 清空历史，
    Clear all 不入历史；sha 未加载或不一致（`contentChanged`）时禁止所有操作。
- **Eraser 橡皮擦**：工具枚举新增 `PdfReaderTool.ERASER`（按钮 **Eraser**）；Eraser 模式下点击当前页标注 →
  `eraseHitTest(point, pageAnnotations, pageWidthPt, pageHeightPt)` 命中测试：
  highlight/underline/strikeout 点在 rect 内（含边界，容差 0.004）；ink 点到任一线段距离
  ≤ `max(0.015, (width / pageWidthPt) * 1.5)`（按页面宽高比换算为物理等比距离）；note 到便签点距离 ≤ 0.035（同样按比例换算）；
  bookmark 不参与；多个命中选距离最近（并列保持列表顺序）。命中即走统一删除流程（可 Undo），未命中不发请求并轻提示
  “No annotation at this position.”；不触发框选/墨迹/便签。
- **便签编辑（Edit Note）**：Annotations 面板 `kind=note` 条目新增 **Edit** 按钮 → 打开预填当前 note 的对话框（标题
  “Edit note”，非空 trim 校验）→ `updateNoteText(note, newText)`：`saveAnnotation` 相同 id/fileId/sha256/kind/pageIndex/
  anchor/quote/color/opacity/width，仅 note 改为新文本，`rev = 当前本地 rev` → 成功用返回 DTO 更新本地列表
  （rev/updatedAt/note）并入栈 `EditNote`；失败保留本地与历史并提示（409 提示刷新）。导出 PDF 逻辑不变，读取当前列表，
  因此导出使用编辑后的便签文本。

### 3e. Reader 导航与缩放增强（阶段 2.3，Desktop：缩略图 / 内置大纲 / 缩放平移）
- **PDF 内置大纲（Outline）**：`data/PdfOutline.kt` 的 `parsePdfOutline(doc)` 用 PDFBox 3
  `document.documentCatalog.documentOutline` 遍历 `PDOutlineItem`（标题 + 用 `findDestinationPage` / `PDPageDestination`
  解析目标页索引，支持嵌套 children）；无效/缺失/外部目标跳过（其有效子条目提升到上层），带环检测、
  数量上限 `PDF_OUTLINE_MAX_ENTRIES=500`、深度上限 `PDF_OUTLINE_MAX_DEPTH=12`、标题截断 300 字符；
  解析失败或无大纲静默降级为空列表。`PdfReaderController` 在文档加载完成后于后台解析一次（`outline` / `outlineLoading`）。
  `flattenPdfOutline(entries, collapsedKeys)` 将树摊平为带 `depth`/`key`/`hasChildren`/`collapsed` 的行。
- **页面缩略图（Pages）**：`PdfDocument.renderThumbnail(index)` 用 PDFBox 渲染约 144px 宽的小图
  （`THUMBNAIL_WIDTH_PX=144`、长边 ≤ 256px、≤ 7 万像素，保持纵横比）。`PdfReaderController.requestThumbnail(index)`
  按需/惰性生成：LazyColumn 仅对可见行请求（`LaunchedEffect`），去重、最多 3 个并发、经文档 Mutex 串行；
  成功后缓存到 Compose 状态 Map（最多 160 项，超出时淘汰离当前页最远的旧项），失败页记录占位标记；
  释放/关闭文档时取消任务并清空缓存/队列。点击缩略图 `goToPage`，当前页高亮边框与底色。
- **右侧面板 Tabs**：`Annotations | Pages | Outline`（面板宽 300dp，工具行提供同名开关 Chip）；
  Annotations 保留列表/跳转/删除/Edit Note/Clear all/空状态等全部行为；Pages 为缩略图 + 页码 + 当前页标记；
  Outline 为嵌套缩进列表（可展开/折叠 ▾/▸，点击跳页，当前页高亮，空状态 “No outline”）。
- **缩放 / 平移**：`data/PdfViewport.kt` 纯函数：`PageViewport`（视口 w/h、页 w/h pt、zoom、pan → `fitScale`/
  `displayWidth/Height`/`pageLeft/pageTop`/显示页矩形、`toNorm`/`toViewport`/`contains`）、`clampPan`、`clampReaderZoom`、
  `zoomInReader`/`zoomOutReader`（步进 1.25×，范围 1.0–4.0）、`viewportToNorm`/`normToViewport`、`readerRenderSpec`。
  工具行新增 `−` / 百分比 / `+` / `Fit` 与 **Pan** 工具；工具行可横向滚动；`Pan` 工具在 `canAnnotate` 不可用时仍可用，
  仅 zoom>1 时可拖拽平移（`panBy` 以视口像素增量 + `clampPan` 限制；zoom=1 时 pan 恒为 0），Pan 模式不创建标注/不选文本；
  舞台支持 `Ctrl+滚轮` 缩放。切页（`goToPage`）与重新加载重置 zoom=1、pan=(0,0)；`Fit`/`resetZoom` 重置并重渲染。
- **清晰度**：`renderCurrent()` 按 `readerRenderSpec(zoom)` 渲染（fit: 1600px 目标宽 / 长边 2200 / 4MP；
  zoom>1: 目标宽 1600×zoom、长边 ≤ 3200、≤ 8MP，PDFBox 原生缩放渲染）；缩放改变后 110ms 防抖异步重渲染，
  期间保留旧位图 + 进度条，沿用渲染序号 `renderGen` 丢弃过期结果；切页先清空位图再渲染。
- **坐标一致性**：`PdfPageStage` 用 `BoxWithConstraints` 记录视口像素尺寸，页面容器按
  `fitSize × zoom` 尺寸 + `pan` 偏移（居中于视口，外层 `clipToBounds`）布局，image 与标注 Canvas 均基于该显示页矩形
  （归一化 × 显示页宽高，所以已有标注绘制逻辑不变）；覆盖整个视口的透明手势层用 `PageViewport.toNorm(ViewportPoint)`
  将指针位置映射为归一化坐标（`viewportToNorm` 同源），仅当按下点位于显示页矩形内才启动框选/墨迹/Note/Eraser；
  临时选框与临时墨迹改存归一化坐标并按显示页宽高绘制，缩放/平移后仍对齐；Pan 模式拖拽直接调用 `panBy`。
  标注几何仍为归一化坐标，导出 PDF 逻辑不变。

### 3f. 统一搜索 + 图书馆 PDF 作为画布笔记打开（阶段 3，Desktop）
- **统一搜索入口**：Notes 顶栏（`Notes | Cloud Library | Search all`）与 Cloud Library 顶栏均有 **Search all** 按钮，打开独立
  `UnifiedSearchDialog`（`DialogWindow`，自动聚焦输入框，Esc/Close 关闭后保持首页当前 tab 与状态）。
  输入 300ms 防抖或回车/Search 按钮触发；空查询不请求并显示提示；`UnifiedSearchController` 用序号 + Job 取消丢弃过期 Library 响应；
  非强制重复触发（相同 query 已搜索/搜索中）自动跳过，Retry 用 `force=true`。
- **Notes 区块（纯本地，`data/UnifiedNoteSearch.kt`）**：`searchNotes(notebooks, query, limit=50)` 大小写不敏感、中文可直接匹配：
  notebook 标题（`kind=notebook`，notebookId/title/path/snippet/matchIn）、page 标题与 path=`Notebook / Section`（`kind=page`）、
  对象可读文本——TEXT 文本、LIST/CHECKLIST（TEXT kind + `items`，含 checklist）、STICKY `text`、TABLE `cells[].text`、
  LINK 的 title/label/text（可选）；STROKE/IMAGE/未知 kind/坏 JSON/未知字段安全跳过（不把 JSON key 当文本）。
  排序：notebook 标题命中 → page 标题命中 → page 内容命中（每页最多一条，不重复）；`snippetForSearchMatch` 折叠空白后取命中前 40 +
  后 60 字符并加 `…`；已删除 notebook/section/page/object 跳过。点击 page → 关闭搜索进入 `Route.Editor(canvasId, pageId)`；
  点击 notebook → 打开其第一页（无页面时切回 Notes tab 并在消息条提示）。
- **Cloud Library 区块**：调用 core `LibraryApi.search(base, token, q, limit=50)`（`CloudLibraryController.searchLibrary`，
  经 `withApi` 共享 401 → `unpair()` 与错误处理）；未配对不请求并提示。两个区块独立 loading/error/空态，Library 失败只在
  Library 区块显示错误与 **Retry**，不影响 Notes 结果。结果展示文件夹（名称/路径/数量）与文件（名称/所在文件夹/excerpt/预览类型）：
  点击文件夹 → 关闭搜索、切到 Cloud Library tab 并进入该文件夹（`openFolder`）；点击文件 → 关闭搜索、切到 Cloud Library tab
  并按现有逻辑打开（`requestOpenFile` → `CloudLibraryView` 消费后 `previewFile = file`：PDF→Reader、TXT/MD→预览、
  docx→Word 预览、其它→下载）；当前 tab 由 `LibraryScreen` 的 `homeTab` 协调。
- **PDF → 画布笔记（仅 PDF）**：Cloud Library 文件行（仅 PDF 显示预览种类判定 `isPdfLibraryFile` 为真）新增 **Open as note**
  按钮及 More 菜单 **Open as canvas note**（导入中禁用并显示 `Importing…`）；PDF Reader 顶栏也可 **Open as canvas note**。
  触发 `CloudLibraryController.openPdfAsCanvasNote(file, onOpenPage)`：单飞防重复（`pdfImport != null` 时忽略），顶部
  `PdfImportBanner` 显示下载/渲染/建页进度；用 `LibraryApi.content`（带 token，流式下载到临时文件，`download=false`，**不**记录打开、
  不修改 library 文件/标注）→ `AppController.importPdfAsNotebook(bytes, fileName)`（`data/LibraryPdfImport.kt` 纯函数 +
  `Ctrl importPdfAsNotebook`）：
  - 标题 = 文件名去 `.pdf`（大小写不敏感、trim，空则 `Imported PDF`；保留同名，不去重）；section 标题 `PDF`；
    每页标题 `Page N`、`orderKey="p-000001"` 递增；页面 `width/height = 背景像素 × 0.75`（与编辑器背景帧一致）。
  - 先校验 PDF 可读且页数 > 0（坏/空 PDF 直接失败，不创建 notebook）；`MAX_PDF_IMPORT_PAGES = 100`，超出时只导入前 100 页并提示
    `Imported first 100 pages of N as notebook ...`。
  - 资产：`assets.importPdf` 存原 PDF 资产 + 首页 PNG，其余页逐页 `assets.renderPdfPage(imported.pdfSha, i)`（PDFBox 96 DPI PNG），
    每个 PNG 走 `store.upsertAsset` + `uploadIfPaired` 上传；全部页渲染成功后才创建 notebook/section/pages，逐页
    `repository.setPageBackground`（本地 store + outbox `set_background` op）并 best-effort `PUT /api/canvas/pages/<id>`
    设置服务端背景（与既有 Insert PDF 一致），创建过程异常时用 `deleteNotebook` 清理半成品；不注册 `pdf-pages.json` 翻页链接。
  - 完成后 `reloadFromStore()` 刷新树、设置 `app.message` 成功文案（`Imported N pages as notebook "..."`）、Cloud 设置 `notice`，
    并回调 `onOpenPage(notebookId, firstPageId)` → `Route.Editor(newNotebookId, firstPageId)`；失败显示错误提示。

### 3g. PPTX 预览（阶段 4，Desktop）
- **判定与入口**：core 的 `LibraryFile.isPptx` / `effectivePreviewKind`（`.pptx` 按 previewKind/ext/name 归一为 `"pptx"`）/
  `canPreview` 包含 `"pptx"`；`.ppt` 仍是 `download`/不可预览。Cloud Library 列表、搜索、收藏、最近与统一搜索中 `.pptx`
  文件名可点击/有 **Preview** 按钮进入 PPTX 预览，行内显示 `PPTX` 徽标（橙色）与 `PPTX preview (.pptx)` 说明；
  `.ppt` 仍显示 `Download only` 并直接下载。
- **解析（`data/PptxPreview.kt`，纯模型）**：Apache POI 5.3.0 XSLF `XMLSlideShow(InputStream)` → `PptxDocument(slideWidth,
  slideHeight, slides)`；`slideWidth/Height` 为 POI 页尺寸（点，默认 720×540），每个形状 `PptxAnchor` 为相对幻灯片的 0..1 比例
  （x/y/width/height，越界形状渲染时裁剪）。每页 `backgroundColor`（solid fill RGB，否则 null→白底）与按 z 顺序的 `shapes`：
  - `PptxShape.Text`：`XSLFTextShape`（文本框/占位符/带文字的自选图形）→ 段落（对齐 LEFT/CENTER/RIGHT/JUSTIFY、缩进 level
    0..8、项目符号近似 `• ` / `1. `）→ run（text、bold、italic、underline、fontSizePt、ARGB color、fontFamily、超链接 URL
    仅记录不打开）；空文本形状跳过，带文字的自选图形保留填充/线色/线型近似；
  - `PptxShape.Picture`：`XSLFPictureShape.pictureData.data` 字节、mime、像素宽高（ImageIO 仅读头校验，解码失败/SVG/EMF 跳过）、
    `srcRect` 裁剪比例近似；
  - `PptxShape.Table`：`XSLFTable` → 行列 `PptxTableCell`（paragraphs/runs 文本与样式、填充色）、归一化列宽/行高权重；
  - `PptxShape.Simple`：`XSLFAutoShape`/`XSLFConnectorShape` 等的填充色、线色、线宽与类型近似（RECT/ROUND_RECT/ELLIPSE/LINE/
    TRIANGLE/DIAMOND/STAR/ARROW，其余按 RECT）；
  - `XSLFGroupShape`：按组外框/内部坐标做缩放+平移变换递归展开子形状；旋转/翻转忽略；图表/SmartArt/OLE 等其它
    `XSLFGraphicFrame` 安全忽略；每个形状独立 try/catch，主题色解析失败回退默认（黑字/无填充）。
  - 保护与错误：空字节、非 zip/损坏、截断 ZIP、OLE2 魔数（加密/密码保护或旧 `.ppt` 二进制）、>50MB → `PptxParseException`
    可读消息；上限 200 页（`parse(bytes, maxSlides=...)`）、每页 500 形状、整个演示 5000 形状、组合深度 8、表格 100×50、
    段落 200、每段 run 200、单图 20MB；解析只读本地字节，不联网/不执行宏脚本/不修改文件。
- **渲染（`ui/PptxView.kt` + `ui/CloudLibraryPreview.kt`）**：`CloudPreviewContent` 的 `kind=="pptx"` 分支——`file.size > 50MB`
  先提示 TOO_LARGE；记录 `/open` 后 `controller.fetchPreviewBytes(maxBytes=50MB)` 带下载进度 → `Dispatchers.IO` 解析 →
  Compose 幻灯片舞台。顶栏显示文件名/`PPTX preview (.pptx)`/大小/版本、**Previous** / `Slide n / N` / **Next**、**Download**、
  **Close**；加载/解析中 loading、错误页（损坏/加密/空/过大可读消息）+ **Retry**/Close；空演示文稿显示 `(Empty presentation)`，
  全空白页显示 `This slide has no visible content`。
- **视觉近似**：幻灯片按可用区域 fit 宽高比并居中，浅灰舞台 + 幻灯片背景色（默认白），`clipToBounds` 裁剪超出内容；
  文本用 `AnnotatedString` 逐 run 设置粗体/斜体/下划线/颜色/字号（按舞台缩放 `ptsToDp`）/字体族（等宽/衬线映射，其余默认
  `FontFamily.Default` 依赖系统字体回退中文），自动换行、对齐、项目符号缩进；图片 Skia `Image.makeFromEncoded` 解码并
  `remember` 缓存，按裁剪比例绘制到形状框，解码失败显示占位（不崩溃）；表格按权重绘制行列网格、单元格填充/边框/文本；
  简单形状绘制矩形/圆角矩形/椭圆/直线/三角形/菱形/星形/箭头；按 z 顺序叠放。
- **限制**：复杂自选图形按基础形状近似；旋转/翻转/阴影/渐变/纹理填充/动画/切换/备注/图表/SmartArt 不渲染；母版/版式中的
  非占位符装饰形状不展开；主题色依赖 POI 解析，失败回退默认；超链接只显示样式不可点击；无编辑能力。

### 3h. 最近/继续首页 + PDF 阅读进度（阶段 5，Desktop）
- **本地历史存储（`data/ActivityStore.kt`）**：JSON 文件 `~/.open-note-canvas/recent.json`（`AppPaths.activityFile`，可用
  `OPEN_NOTE_CANVAS_HOME` 覆盖目录），只保存本设备历史，不新增服务端 API/不改 core。模型：
  `ReadingEntry(fileId, name, ext, folderPath, sha256, previewKind, mime, size, pageIndex, pageCount, lastReadAt, folderId, rev)`
  与 `NoteEntry(notebookId, sectionId, pageId, notebookTitle?, sectionTitle?, pageTitle?, lastOpenedAt)`；
  `ReadingEntry.toLibraryFile()` 可还原 `LibraryFile` 快照用于 Home 继续打开。
  - 纯逻辑（可单测）：`clampPageIndex`（0..pageCount-1，无页数归 0）、`savedPageIndex`（同 `fileId+sha256` 恢复上次页，
    `initialPage` 优先于保存页，sha 变化重置 0）、`recordReading` / `updatePdfProgress`（按 fileId 去重移到最前、时间倒序、
    上限 30；sha 变化时 `pageIndex=0` 并更新 sha；重命名/移动仅更新名称/path 快照保留页码；非 PDF `pageIndex=0/pageCount=0`）、
    `recordNote`（按 pageId 去重、时间倒序、上限 30、可选标题快照）、`resolveRecentNotes`（用当前树解析最新标题，
    过滤已删除/不存在的 notebook/section/page，页面移动后按实际 section 解析）、`buildHomeData`（阅读/笔记各自倒序取前 10）。
  - 持久化：`encodeActivity` / `decodeActivity` 容错 JSON（缺失/损坏/数组/条目类型错误 → 空或跳过坏条目，不崩溃）；
    写入为同步小文件 + 临时文件原子替换（`ATOMIC_MOVE` 失败回退普通替换/直写），写入失败静默不影响主功能；
    `readingEntries` / `noteEntries` 为 Compose 状态，`ActivityStore` 在 `AppController` 持有并暴露。
- **接线**：
  - 笔记历史：`ui/App.kt` 统一 `openEditor(canvasId, pageId)` 在进入 `Route.Editor` 前调用
    `controller.recordNoteOpened(canvasId, pageId)`（从当前 `tree` 解析 notebook/section/page 标题并落盘；不存在的页面不记录），
    覆盖 Notes 页、Home、统一搜索、PDF 转画布笔记、Editor 内页面切换等所有路径；Editor 返回 `Route.Library` 重新进入首页默认 Home。
  - 阅读历史：`PdfReaderController` 在 PDF 成功加载后 `store.recordReadingOpen(file, pageIndex = startIndex, pageCount = total)`
    （起始页 = `store.savedPageFor(file, initialPage, total)`：传入 `initialPage` > 同 sha 保存页 > 0，按页数 clamp；sha 变化重置 0）。
    `PdfReaderController(cloud, file, initialPage = ...)` / `PdfAnnotationReaderDialog` / `CloudPreviewDialog` 支持可选
    `initialPage`。`goToPage`（上一页/下一页、缩略图、大纲、Annotations 点击均经此）同步 `updatePdfProgress` 并更新
    `lastReadAt` 立即持久化；缩放/平移/标注/导出/历史栈逻辑不受影响。若保存的 sha 与当前服务端不符（例如从 Home 旧快照打开后
    `annotations` 返回新 sha），沿用既有 `contentChanged` 提示/禁用标注，同时把进度重置为第 0 页并以服务端 sha 为新键（不沿用旧页码）。
    `/open` 仍沿用；下载/解析失败不写历史/错误进度。
  - 非 PDF：TXT/MD/Word/PPTX 预览成功加载后记录 `ReadingEntry(pageIndex=0, pageCount=0)`；`CloudLibraryController` 列表/搜索/预览
    打开时尽量附带当前 `folderPath`（列表接口本身不返回时由面包屑补齐）。
- **Home UI（`ui/HomeScreen.kt` + `ui/LibraryScreen.kt`）**：顶层切换 `Home | Notes | Cloud Library`，配对后默认 `Home`；
  顶栏保留 App 标题、`Search all`、同步/设备状态、Sync/Export/Import/Connection test/Unpair；Home 内提供快捷按钮
  `Open Cloud Library` / `Open Notes` / `New note`（在首个 notebook/section 新建页面并进入 Editor，标题 `Page N`）。
  - **Continue Reading**：最多 10 条（`ACTIVITY_HOME_LIMIT`），每条显示类型徽标/文件名、类型、`folderPath`（如有）、最近阅读时间，
    PDF 显示 `Page n / N`（无页数时 `Page n`）；点击切到 Cloud Library 页走既有 `requestOpenFile` → 预览/Reader 流程
    （PDF 恢复保存页码；非 PDF 正常预览；仅下载类型走既有另存；失败显示可读错误且不清空历史）。空状态提示去图书馆打开文件。
  - **Recent Notes**：最多 10 条，显示最新页面标题与 `Notebook / Section`、最近打开时间；点击直接进入该页 Editor。
    已删除/缺失页面自动过滤（仍保留在本地历史中）；空状态提示新建/打开笔记。页面重命名后显示最新标题。
  - 原有 Notes 三栏、Cloud Library 全部功能、统一搜索（Search all）、Reader/导出/标注/PDF 转笔记/PPTX/Word 预览入口保持可用。

### 3i. PDF Reader 全屏模式（阶段 6，Desktop）
- **入口与退出**：Reader 顶栏新增 **Fullscreen** 按钮进入全屏；全屏使用独立的 undecorated Compose `Window`
  （`WindowPlacement.Fullscreen` 占满整个屏幕）并隐藏原 `DialogWindow`（保留原窗口尺寸/位置不动）；全屏顶部悬浮层提供
  **Exit fullscreen** 按钮，`Esc` 或 `F11` 也可退出全屏（不关闭 Reader）；普通模式下 `F11` 同样可进入全屏；全屏窗口
  关闭请求仍走 Reader 关闭逻辑。`isFullscreen` 仅会话内 UI 状态，不持久化。
- **全屏 UI**：全屏时隐藏 Reader 顶栏/工具行/调色板/横幅/Annotations|Pages|Outline 面板及下载导出等 Chrome，
  仅保留顶部居中的紧凑悬浮控件：**Exit fullscreen**、**‹ Prev**、`Page n / N`、**Next ›**（只有按钮区域接收点击，
  不拦截页面拖动/滚轮/标注手势）；页面舞台去掉 16dp 外边距铺满屏幕；加载/错误状态仍显示原加载/错误视图与 Retry/Close。
  全屏下不提供工具行（需要标注时退出全屏继续，工具/颜色/面板状态不变）。
- **状态保持**：`PdfReaderController` 提升到窗口切换之外（只创建并 `load()` 一次，切换全屏不重复下载/解析 PDF），
  面板状态提升到 `ReaderChromeState`（进入全屏不改动，退出恢复进入前的 `panelOpen/panelTab`）。进入/退出全屏时舞台
  尺寸变化通过 `onSizeChanged → PdfReaderController.updateViewport` 调用纯函数
  `resizeReaderViewport`（`data/PdfViewport.kt`：保持 zoom，按新视口重新 `clampPan`）更新视口，页面由现有
  `PageViewport` 以全屏尺寸重新 fit/居中；`pageIndex/zoom/pan/tool/color/annotations/Undo-Redo 历史/大纲/缩略图缓存/
  进度` 均保持不变，标注/框选/墨迹/便签/Eraser 归一化坐标映射不漂移；缩放重渲染仍由 `readerRenderSpec` 限制在
  长边 3200px / 8MP 上限内；全屏悬浮层的 Prev/Next 复用 `previousPage/nextPage` 并继续更新阅读进度。
- **测试**：`--selftest` 新增纯函数 `reader.fullscreen.viewport.pure`（进入/退出全屏视口 remap/clamp/坐标往返/
  渲染上限）与真实服务器控制器集成 `reader.fullscreen.controller.state`（全屏视口保持 page/zoom/tool/color/annotations/
  Undo-Redo/bitmap/thumbnail/outline 且不重载，pan clamp 与退出恢复、坐标映射、全屏翻页）；`--smoke-ui` 新增
  `reader.fullscreen.screen`（离屏渲染 `build/ui-smoke/06-reader-fullscreen.png`，1600×900）且原 10 项保持通过。

### 3j. 所有非 PDF 预览全屏（阶段 6.1，Desktop：TXT / Markdown / Word / PPTX）
- **入口与退出**：非 PDF 预览（TXT / Markdown / Word `.docx` / PPTX）顶栏新增 **Fullscreen** 按钮（PDF 仍由
  `PdfAnnotationReaderDialog` 处理，全屏行为不变）；全屏使用独立的 undecorated Compose `Window`
  （`WindowPlacement.Fullscreen` 占满屏幕）并隐藏原 `DialogWindow`（原 1040×820 窗口的 `rememberDialogState`
  提升到切换之外，保留尺寸/位置）；顶部居中轻量悬浮条 **Exit fullscreen** 始终可见，`Esc` / `F11` 也可退出全屏
  （不关闭预览，普通模式 `F11` 可进入全屏），全屏窗口关闭请求沿用关闭预览逻辑并清理
  `GraphicsDevice.fullScreenWindow` 引用。`isFullscreen` 为会话内 UI 状态，不持久化。
- **全屏 UI**：隐藏常规顶栏/下载/关闭等控件；TXT/Markdown/Word 仅保留 **Exit fullscreen** 悬浮按钮，PPTX 额外保留
  `‹ Prev` / `Slide n / N` / `Next ›`（复用 `state.slideIndex`，loading/空演示禁用并显示 Loading slides…/No slides）；
  悬浮条只有按钮区域消费点击，其余区域透传给内容。内容区铺满屏幕：TXT/Markdown 保留滚动与文本选择（顶部预留
  悬浮条内边距）、Word `WordDocxView` 填满并滚动、PPTX `PptxView(doc, slideIndex)` fit 宽高比铺满（8dp 边距）；
  加载中/错误/Retry/Close 在全屏下同样可见可操作。
- **状态保持**：新增 `CloudPreviewState`（`ui/CloudLibraryPreview.kt`）把 `textContent/markdownContent/docxDoc/pptxDoc/
  loading/error/loadProgress/slideIndex/reloadKey/downloading/downloadStatus` 与滚动状态（`textScroll/mdScroll/
  textListState/wordListState`）提升到窗口切换与 `LaunchedEffect(state.reloadKey)` 之外，只创建并 `load()` 一次；
  进入/退出全屏不重复下载、不重新解析文档、不丢当前幻灯片/滚动位置/已解析对象；关闭预览时 `state.close()` 取消协程并
  清理临时文件/文档。`WordDocxView` 增加可选 `state/topExtraPadding`，`PptxView` 增加可选 `edgePadding`（默认值保持原行为）。
- **测试**：`--selftest` 新增纯函数 `preview.fullscreen.chrome.pure`（TXT/MD/Word 仅 Exit；PPTX Prev/页码/Next 边界、
  loading/空/越界 clamp，当前共 199 项全过）；`--smoke-ui` 新增 `preview.fullscreen.screen`（离屏渲染
  `07-preview-fullscreen-txt.png`、`08-preview-fullscreen-pptx.png`，校验提升状态保持，当前共 12 项全过）。

### 3k. Word `.docx` 预览补全：OMML 公式 + 列表编号（阶段 7，Desktop）
- **OMML 线性化（`data/DocxOmml.kt`）**：按 `m:oMath`/`m:oMathPara` 的 XML 文档顺序递归转换为可读文本，
  与普通 `w:r` 文本合并（不再只依赖 POI `getIRuns()`）；支持 `m:r/m:t`（含 `m:nor`）、`sSup/sSub/sSubSup/sPre`
  （逐字符可映射时输出 Unicode 上下标如 `x²`、`Cₙᵏ`，否则 `_{...}`/`^{...}`）、`f`（简单 token 直接 `n/k`，
  复合分子分母加括号如 `(p∧q)/(r∨s)`、`1/(n+1)`）、`d`（`begChr/endChr/sepChr`，默认 `()`/`|`，空定界符省略）、
  `rad`（`√(x)`、可见次数 `√[3](x)`）、`nary`（默认 `∫`、`subHide/supHide`，如 `∑ₖ₌₀ⁿ ...`）、
  `limLow/limUpp`、`acc`（重音映射，`‾/¯/—`→U+0305 上划线）、`bar`（上划线 U+0305 / 下划线 U+0332）、
  `m` 矩阵 `[a, b; c, d]`、`eqArr`、`func`、`groupChr`、`box/borderBox/phant`；`*Pr` 属性一律跳过，
  未知元素递归拼接不丢内容。
- **段落 DOM 解析（`data/DocxPreview.kt`）**：遍历 `XWPFParagraph.getCTP().getDomNode()`，按顺序处理
  `w:r`（`w:t/w:tab/w:br/w:cr`，跳过 `instrText/delText/w:del`）与 `m:oMath/m:oMathPara`，递归
  `hyperlink/sdt/ins/smartTag` 等容器并保留超链接文本；从 `w:rPr` 解析 bold/italic/underline/strike/color/
  sz(半磅)/highlight/rFonts；图片仍由现有 `p.getIRuns()/embeddedPictures` 收集（样本文档 11 张图、140 个表格、
  94 个标题不回归）；DOM 不可用时回退旧 run 文本 + 递归 `m:t` 兜底。`DocxRun` 新增可选 `math: Boolean = false`，
  `WordDocxView` 对公式 run 使用衬线字体显示。
- **列表编号（`data/DocxNumbering.kt` + `DocxPreview`）**：解析 `word/numbering.xml` 的
  `numId → abstractNum → lvl(numFmt/lvlText/start/indent)` 与 `lvlOverride/startOverride`；按 `numId/ilvl`
  维护计数（当前级递增、重置更深级、不同 `numId` 独立、`start/startOverride` 生效）；支持
  `decimal/decimalZero/lowerLetter/upperLetter/lowerRoman/upperRoman/chineseCounting`、bullet（`\uF0B7`→`•`、
  `o`→`◦`、`\uF0A7`→`▪`，空 lvlText 按级默认符号）及 `%1..%9` 模板替换（如 `(%1)`、`%1.`、`%1.%2.%3`）并追加空格；
  编号层级缩进退避段落已有缩进；numbering.xml 无法解析时保留 bullet/ListParagraph 兜底且有序计数递增。
- **测试**：`--selftest` 新增 8 项（`docx.omml.scripts`、`docx.omml.frac.delim`、`docx.omml.rad.nary.lim`、
  `docx.omml.acc.bar.matrix`、`docx.numbering.formats.multilevel`、`docx.numbering.start.bullet.fallback`、
  `docx.omml.synthetic.docx`、`docx.sample.real` 软跳过样本）；真实样本验证含 `p∨(q∧r)`、
  `(p↔r)∧(¬q∨s)`、`¬(p∨(q→(r∧¬p)))→(r∨¬s)`、列表前缀递增且含 `1. 2. 3.`/`(1)`/`(a)`/`• ◦ ▪`，
  当前共 207 项全过；`--smoke-ui` 原 12 项全过。

### 3l. 图书馆 Markdown 编辑器（阶段 7，Desktop：新建 / 编辑 / 保存 / 冲突 / 未保存保护 / 全屏）
- **入口与布局**：`.md` / `.markdown` 文件在 Cloud Library 列表/搜索/收藏/最近、Home Continue Reading 与统一搜索中
  打开时，`CloudPreviewDialog` 自动路由到 `MarkdownEditorDialog`（`ui/MarkdownEditor.kt`），不再直接进入旧只读预览；
  打开仍调用 `/open`（失败忽略）并写入 `ActivityStore` 阅读历史（page 0）。TXT 仍走只读预览，PDF/Word/PPTX 不变。
  独立 `DialogWindow`（1080×840）顶栏：文件徽章/文件名/未保存 **● Unsaved**（保存后 **Saved**、保存中 **Saving…**）、
  **Edit / Split / Preview** 分段切换、**Save**、**Fullscreen**、**Close**、副标题（类型/大小/version）、底部状态栏
  （字符/词/行数、保存状态、UTF-8 · max 4 MB）。`Split` 左侧等宽多行 `BasicTextField` + 右侧实时 `MarkdownView`
  （独立滚动，基于当前草稿无需先保存）；`Edit` 仅编辑器；`Preview` 复用只读安全 Markdown 渲染器。
- **格式工具栏（`data/MarkdownEdit.kt` 纯函数 `applyMdToolbarAction`）**：Heading（H1→H2→H3→取消循环，多行按首行级别统一）、
  Bold / Italic / Inline code（选区包裹、再次点击取消、空选插入 `****`/`**`/`` `` `` 并把光标放中间，不破坏已有文字）、
  Code block（空选插入围栏块且光标落在中间空行；选区按整行包裹/去围栏）、Quote、Bullet、Numbered（`1.` 起逐行递增）、
  Task（`- [ ] `）、Link（`[选中文本](https://)` / `[链接文字](https://)`）、Table（2 列 2 行数据 Markdown 表格模板）、
  Divider（`---` 独占行，不覆盖选区文字）；多行前缀作用于选中行并跳过空行，行映射保持光标/选区合理位置；
  工具栏变更计入 dirty（不接管编辑器自身撤销栈）；`Ctrl+B` / `Ctrl+I` 快捷键。
- **新建 Markdown**：`normalizeMarkdownFileName` 校验（非空、不含 `/ \` 控制字符、≤255；无扩展名/尾点补 `.md`；
  非 `.md`/`.markdown` 扩展拒绝并提示“仅支持 .md/.markdown”）。Cloud Library **All Files** 当前文件夹顶栏
  **New Markdown** 按钮（Favorites / Recent / Trash / 搜索结果中不显示）→ 文件名校验对话框 → 模板
  `# <文件名去扩展名>\n\n`（非空 UTF-8）→ `LibraryApi.uploadInitCreate` + 单分片 `uploadChunk(seq 0)` + `uploadComplete`
  在当前文件夹创建；服务端重名自动去重返回实际文件名（如 `notes (1).md`）；成功后刷新列表并直接打开返回文件的编辑器；
  失败在 Cloud Library 顶部错误横幅提示且不打开编辑器。
- **加载 / 限制 / 编码**：`MarkdownEditorState` 通过 controller `fetchPreviewBytes(fileId, maxBytes=MAX_MD_EDIT_BYTES=4MB)`
  带 token 读取 content；文件元数据或流超过 4 MB 不进入编辑器（不把大文件读入内存），列出提示
  “文件过大，暂不支持在线编辑，请下载后修改”并提供 **Download** 与 **Read-only preview**（只读 `MarkdownView` 预览，仍可全屏/下载）。
  解码复用 `decodeTextBytes`（UTF-8 去 BOM → GB18030 → UTF-8 容错回退）；保存统一 UTF-8 无 BOM，原样保存不 trim、
  不强制转换 CRLF/LF。内容为空（0 字节）时禁止保存并提示“文档不能为空，至少输入一个字符”，
  不发送空上传（controller 与状态层双重校验）。
- **保存 / 冲突**：`CloudLibraryController.replaceMarkdownContent` 走替换上传：`uploadInitReplace(fileId, totalSize, rev=当前 rev, sha256)`
  （不传 name，保持文件名/扩展名/文件夹）→ `uploadChunk(seq 0)`（≤4 MB 单分片，兼容服务端多分片）→ `uploadComplete`；
  成功后编辑器更新 `file`（rev+1 / sha256 / size / updatedAt 等）、`baseline=当前文本`、`dirty=false`、提示
  `Saved "<name>" (version N)`；`onMarkdownSaved` 刷新 controller `files` / `searchResult` 条目、递增 `reloadKey`
  并更新 `ActivityStore` 阅读历史（sha/rev/size/name，page 0）。**409**（init 或 complete，rev 冲突）不覆盖服务器内容：
  保留草稿/选区/dirty，显示冲突横幅“文件已在其他设备修改…”，**Reload latest** 经确认后重新 `LibraryApi.list(folderId)`
  取最新 file 元数据并重新拉 content，替换编辑器文本、重置 `baseline`/`dirty`、清冲突并刷新列表/历史；
  若文件或所在文件夹已删除/不存在则保留草稿并提示关闭后重新打开。网络/其它错误保留草稿与 dirty 并提示可重试；
  `saving` 状态禁止重复保存（`Ctrl+S` 同样受限）。
- **未保存保护 / 快捷键 / 全屏**：关闭窗口、Close 按钮或 `Esc` 时若 `dirty` 弹确认框 **Save / Don't Save / Cancel**
  （保存失败留在编辑器并显示错误；不保存才丢弃；取消返回继续编辑）；模式/全屏切换不提示、不丢内容。
  `Ctrl+S` 保存、`Ctrl+B/I` 格式化、`F11` 进出全屏。全屏复用 `CloudPreviewDialog` 的 undecorated
  `Window(WindowPlacement.Fullscreen)` + 隐藏原 `DialogWindow`，共享同一个 `MarkdownEditorState`
  （`textFieldValue` 草稿+选区、`baseline`/dirty、`mode`、`file`、`editorScroll`/`previewScroll` 等）不重新下载/解析；
  全屏保留紧凑顶栏（模式切换 / Save / Exit fullscreen / Close / 工具栏），`Esc`/`F11` 优先退出全屏不关闭编辑器，
  退出恢复原窗口并清理 `GraphicsDevice.fullScreenWindow`。
- **测试**：`--selftest` 新增 23 项纯函数 + 真实私有服务集成（见上），原 207 项全部保持通过，**当前共 230 项全过**；
  `--smoke-ui` 新增 `markdown.editor.screen`（离屏渲染 `09-markdown-editor-split.png` / `10-markdown-editor-fullscreen.png`，
  校验 Split/全屏渲染与草稿/选区/dirty/模式保持），原 12 项保持通过，**当前共 13 项全过**。

### 3m. Markdown 数学公式（Desktop：JLaTeXMath 离线排版）+ 基础 GFM 表格
- **依赖 / 许可**：`build.gradle.kts` 增加 `implementation("org.scilab.forge:jlatexmath:1.0.7")`（Maven Central，
  jar 669,575 B；传递依赖 `jlatexmath-font-greek` / `jlatexmath-font-cyrillic` 提供希腊/西里尔字体，均随 app image 打包）。
  许可文本从 jar 内置 `META-INF/LICENSE` / `META-INF/COPYING` 提取到 `src/main/resources/licenses/`：
  `jlatexmath-LICENSE.txt`、`jlatexmath-COPYING.txt`、`jlatexmath-font-greek-LICENSE.txt`、`jlatexmath-font-cyrillic-LICENSE.txt`
  （GPLv2 with Classpath Exception；随附字体按其内附字体许可）。运行时不联网、不下载字体、不执行脚本。
- **扫描与占位符（`ui/MarkdownMath.kt` 纯函数）**：支持行内 `$...$`、显示 `$$...$$`、行内 `\(...\)`、显示 `\[...\]`；
  `$$` / `\[...\]` 可跨多行，单 `$` 不跨行并拒绝开头/闭合空白、空内容、闭合后紧跟数字与明显货币误判；跳过 fenced code
  （``` / ~~~）与反引号行内代码；识别 `\$`、`\\` 转义。`MarkdownMath.extract(markdown)` 在 `MdParser.parse` **之前**
  把公式抽为仅字母数字的唯一 token（前缀基于 `MDMATHX` 递增以避开原文冲突），显示公式 token 放在独占段落（必要时补空行），
  保留 `raw` 原文与 `tex` 内容；`restoreRaw` 可还原原始文本。`MdParser.parse` / `parseInline` 原公开签名不变
  （无公式/无 token 时走原逻辑）。
- **渲染器（`MarkdownMathRenderer`）**：`TeXFormula(tex)` → `createTeXIcon(display ? STYLE_DISPLAY : STYLE_TEXT, fontSizePx)`
  → `setForeground(当前文字颜色：正文/标题 InkSlate、引用 MutedText)` → 透明抗锯齿 `BufferedImage` → Compose `ImageBitmap`
  （`toComposeImageBitmap()`）。线程安全 LRU 缓存键为 `tex + fontSizePx + color + display`，上限 256 项 / 8M 像素；
  单图上限 12000 边长 / 2M 像素 / 16k 字符。预检并拒绝危险/不支持宏（`\href`、`\url`、`\includegraphics`、`\html*`、`\input`、
  `\write`、`\def`、`\newcommand` 等）与不平衡花括号；坏 TeX（如 `\frac{1`、`\unknowncommand`）、超限或异常统一 catch
  `Throwable`，降级为等宽字体绘制原始 `\(...\)` / `\[...\]` 的可读图片（`error=true`，限宽/限行/限像素），其它正文/公式继续显示。
  JLaTeXMath 本身无网络/shell 能力，原始 HTML 仍按既有方式显示为文本。
- **`MarkdownView` 集成**：显示公式渲染为块级视图（左对齐、`fillMaxWidth + horizontalScroll` 超宽可横向滚动不裁剪、18sp、
  上下 6dp 间距、背景透明）；行内公式通过 `InlineTextContent` + `Placeholder(..., PlaceholderVerticalAlign.TextCenter)`
  嵌入段落、标题、列表项、引用与表格单元格（按所在块字号：标题层级字号、正文 16sp/行高 25sp、列表 16sp/24sp、引用 16sp/24sp；
  颜色正文/标题 `InkSlate`、引用 `MutedText`），图片像素按 `LocalDensity`（density / fontScale）换算 sp 尺寸；
  粗斜体、行内代码、`LinkAnnotation.Url`（仅 http/https）与 `headingRequesters` 大纲序号保持可用。
  顺带补全基础 GFM 表格块（`MdBlock.Table` + `MdAlign`，支持 `:---` / `:---:` / `---:` 列对齐、表头底色、单元格内联公式与样式），
  用于样式对照样张第 7 节表格显示；其余既有 Markdown 行为/视觉不变。
- **测试与样式样张**：`--selftest` 新增 10 项（数学扫描 5 + 解析/表格 2 + 渲染基本/降级/缓存 3），**当前 245 项全过**
  （原 235 项全过）；`--smoke-ui` 新增 `markdown.math.screen`（离屏场景 1100px 宽渲染 `11-markdown-math.png`、
  `12-style-compare-top.png`、`13-style-compare-math.png`、`14-style-compare-table.png`，使用
  `H:\my-typora\samples\style-compare.md` 第 7/8 节，校验 7+5 个公式全部 `error=false`、代码块内 `$x^2$` 未提取），
  **当前 14 项全过**（原 13 项全过）；人工核对截图中文公式/矩阵/求和/分数/`aligned` 均为排版图像，
  标题/引用竖条/列表/代码块/表格正常。

### 3n. Markdown 图片解析/渲染 + Split 视图自动滚动（Desktop）
- **Split 双向自动滚动（`ui/MarkdownEditor.kt`）**：仅 `MarkdownEditorMode.SPLIT` 生效。`SplitScrollSyncEffect` 在 SPLIT 分支内用
  `snapshotFlow` 同时观察 `state.editorScroll` / `state.previewScroll` 的 `value` 与 `maxValue`；`SplitScrollSync` 状态机按
  `splitScrollTarget(sourceValue, sourceMax, targetMax) = round(clamp(value,0,sourceMax)/sourceMax * targetMax)` 映射，`maxValue == 0`
  时返回 null 安全忽略，任一侧 max 从 0 变为可用/内容变化后按当前驱动侧（最后滚动/输入的一侧，默认 EDITOR）补同步。`scrollTo`
  直接定位（不使用动画），程序化滚动通过 `onApplied` 记录回显值并在下一快照消费，避免 A↔B 回环；输入/编辑触发编辑器自动滚动时
  编辑器先变化成为驱动侧，预览跟随；预览侧滚动/大纲 `bringIntoView` 同理反向带动编辑器。EDIT/PREVIEW 模式不安装该 effect，
  `previewJumpIndex`/`jumpSerial`、`jumpEditorTo`、模式/全屏切换时 `ScrollState` 保留行为不变。
- **图片解析（`MdBlock.Image` + `ui/MarkdownImages.kt`）**：`MdParser.parse(markdown, mathTokens)` 识别独立成段的
  `![alt](dest "title"){attrs}`（新增可选 `mathTokens` 默认空，原调用兼容）：alt 支持嵌套 `[]`/转义；dest 支持 `<...>` 与
  嵌套括号；title 支持 `"..."`/`'...'`/`(...)`；尾部 Pandoc `{...}` 解析 `width`/`height`（单位 `px/pt/cm/mm/in/%` 或纯数字，
  `#id`/`.class` 等忽略）。alt 用 `cleanImageAlt(alt, formulaByTokens)` 把 `MarkdownMath.extract` 产生的占位符替换回可读 TeX
  （去掉 `\(`/`\)`/`\[`/`\]`/`$` 定界符、反转义、折叠空白，并兜底移除 `MDMATHX+PLACEHOLDER\d+END`），卡片与
  `contentDescription` 都用清洗后的 alt。安全策略 `isSafeImageTarget`：只接受相对/绝对库路径、`http(s)`、
  `data:image/<subtype>;base64`（拒绝 SVG/XML data）；`javascript:`/`vbscript:`/`file:`/其它 scheme、`//`/UNC、Windows 盘符路径
  均拒绝并降级为清洗后的 alt 段落；未闭合/畸形 `![` 保留原文，段落内行内图片在 `appendInline` 中降级为清洗后的 alt 文本。
  单位换算 `mdLengthToDpValue`：`1pt = 96/72 dp`（400pt = 533.33dp）、`1in = 2.54cm = 25.4mm = 96dp`，`%` 为容器相对。
- **图片渲染（`MarkdownView(..., imageResolver = null)` 向后兼容）**：新增可选
  `imageResolver: (suspend (String) -> ImageBitmap?)?`；`MarkdownImageBlock` 用 `produceState` + `Dispatchers.IO` 异步调用
  resolver（加载不阻塞 UI）。成功时用 `Image` + `ContentScale.Fit` 绘制，圆角 8dp/1dp 边框；尺寸由
  `computeMarkdownImageSize` 计算：`width`/`height` 绝对单位或 `%` 转 dp 后始终夹取到预览容器宽度（不横向溢出；高度上限
  1600dp，仅高度属性时按宽高比反推宽度并夹取，无属性保持宽高比且不超过容器宽）。加载中显示 “Loading image…” 占位；
  resolver 为 null 显示 “Image not loaded”，返回 null/异常显示 “Image not found” 占位卡片：浅底圆角边框、状态、清洗后的 alt、
  等宽小字路径/标题——绝不显示原始 `![...](...)` 或数学占位符。`MarkdownPreviewPane`（Split/Preview）与只读预览传入
  `MarkdownEditorState.resolveMarkdownImage`；旧 `CloudLibraryPreview` 调用不传 resolver 时显示未加载占位卡片（保持编译兼容）。
- **Cloud Library resolver（`CloudLibraryController.resolveMarkdownImage(file, src)` + `MarkdownEditorState` 缓存）**：
  支持 `data:image/<subtype>;base64`（`MARKDOWN_IMAGE_MAX_BYTES = 20MB`，MIME/base64/Skia 解码失败返回 null）与库路径：
  以 `file.folderPath`（或按 `LibraryApi.folders` 的 `parentId` 树由 `file.folderId` 反推）为基准，
  `normalizeLibraryImagePath` 折叠 `.`/`..`（`/111/新优化课本` + `../figures/lesson12/ls_projection.png` →
  `/111/figures/lesson12/ls_projection.png`；`..` 不越根，空/控制字符拒绝；绝对路径从 `/` 开始），再用 `LibraryApi.folders`
  路径树定位父目录 → `LibraryApi.list` 找同名文件 → `fetchPreviewBytes(fileId, maxBytes=20MB)` → Skia
  `Image.makeFromEncoded(...).toComposeImageBitmap()`。不访问本地任意文件、不请求 http(s) 远端图片（当前返回 null 占位，
  见限制）。`MarkdownEditorState.resolveMarkdownImage` 按 `file.id + src` 维护 LRU 256 内存缓存（命中直接返回；
  null 失败结果也缓存避免重复请求）。设置/保存/冲突/全屏/大纲/公式/表格保持原行为。
- **测试与视觉验证**：`--selftest` 新增 12 项（图片解析/单位/alt 清洗/安全/畸形语法/data 解码/路径规范化/尺寸/缓存 +
  Split 映射与状态机 + resolver data/缓存），**当前 257 项全过**（原 245 项全过）；`--smoke-ui` 新增
  `markdown.image.screen`（`15-markdown-image-loaded.png`：注入读取本机 `H:\最优化课本\figures\lesson12\ls_projection.png`
  （候选含 `H:\新优化课本\...`）的 resolver 渲染真实投影图；`16-markdown-image-placeholder.png`：resolver 返回 null
  显示清洗 alt + 路径的占位卡片）与 `markdown.split.scroll`（1280×820 长 Markdown Split：编辑器滚到 50% → 预览按比例
  3921/7842 跟随，预览滚到 25% → 编辑器 2060/8241 反向跟随，回显稳定无循环，模式切换保持滚动；`17-markdown-split-scrolled.png`），
  **当前 16 项全过**（原 14 项全过）；人工核对 15 显示真实投影图、16 无原文/占位符、17 左右两栏停留在同一 Section 段落附近。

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
- Inspector：选中对象的属性与删除；未选中时显示页面信息、背景资源与 PDF 页码导航（`< Prev` / `Next >` / Clear background）。顶栏 `Hide Inspector` / `Show Inspector` 按钮或 Inspector 标题栏的 `Hide` 按钮可隐藏/显示右侧面板，隐藏后画布自动铺满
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
| `~/.open-note-canvas/recent.json` | 本机最近活动：Continue Reading 历史（含 PDF 页码/sha/页数）与 Recent Notes（`ActivityStore`，原子写入） |

## 源码结构

```text
src/main/kotlin/
  Main.kt            入口（--selftest 或 Compose Window）
  Config.kt          DesktopConfig / ConfigStore / AppPaths
  Controller.kt      AppController：配对、同步循环、库操作、对象、资源、导入导出、状态
  Selftest.kt        --selftest 端到端自检（自动起停 5056 私有服务器）
  data/
    ActivityStore.kt           本机最近活动（recent.json）：ReadingEntry/NoteEntry、PDF 进度 clamp/sha 重置、去重排序/上限、树过滤/Home 数据、容错 JSON 与原子写
    CloudLibraryController.kt  Cloud Library 状态/控制器（视图/搜索/操作/下载/预览数据/401 处理，调用 core LibraryApi；统一搜索入口、PDF→画布笔记导入编排、Markdown 保存/新建上传与保存后列表/历史刷新、Markdown 图片 resolver：data URI/Cloud 路径规范化/20MB 上限/Skia 解码）
    CloudLibraryUpload.kt      上传队列（4MB 分片、CRC32、秒传、续传、取消/重试/替换校验）
    UnifiedNoteSearch.kt       本地笔记统一搜索纯函数（notebook/page 标题 + TEXT/STICKY/LIST/CHECKLIST/TABLE 文本、snippet、limit）
    UnifiedSearchController.kt 统一搜索状态（Notes 本地同步 + Cloud Library 异步独立 loading/error、过期请求丢弃）
    LibraryPdfImport.kt        PDF→画布笔记纯函数（仅 PDF 判定、标题去 .pdf、100 页计划、Page N/orderKey/世界尺寸、提示文案、搜索结果模型）
    TextDecode.kt              文本解码（UTF-8→GB18030→容错）
    MarkdownEdit.kt            Markdown 编辑器纯函数：工具栏变换（Heading/Bold/Italic/InlineCode/CodeBlock/Quote/Bullet/Numbered/Task/Link/Table/Divider 与选区/光标映射）、文件名规范化（.md）、dirty/baseline、4MB 上限与空内容保护、UTF-8 编码/解码、新建模板、字数统计、409 判定
    PdfPreview.kt              PDFBox 按页渲染 PdfDocument（像素限制、临时文件清理、renderThumbnail 缩略图）
    PdfAnnotations.kt          PDF 标注纯函数：归一化/文本选择/ink 处理/anchor JSON/调色板与常量/id 生成/橡皮擦命中测试/Undo-Redo 历史栈
    PdfViewport.kt             Reader 视口/缩放/平移纯函数：PageViewport、viewportToNorm/normToViewport、clampPan、zoom 限制与步进、readerRenderSpec、全屏视口重映射 resizeReaderViewport/ReaderViewportState
    PdfOutline.kt              PDF 内置大纲解析（PDFBox 3、页索引/嵌套/无效目标跳过/深度数量上限/环保护）、flattenPdfOutline
    PdfTextLayer.kt            PDFBox 3 文本层提取（crop box + rotation 归一化、按页缓存、与渲染页对齐）
    PdfExport.kt               导出带标注 PDF（PDFBox 3 追加 highlight/underline/strikeout/ink/note/大纲、crop+旋转坐标换算、原子写入）
    PdfReaderController.kt     PDF Reader 状态与协程（下载/渲染/文本层/标注同步 CRUD/书签/Undo-Redo/Eraser/便签编辑/下载/导出/错误处理/zoom-pan/大纲/缩略图）
    DocxPreview.kt             POI .docx 解析模型（段落 DOM 顺序/格式/表格/图片/OMML 合并/编号前缀）
    DocxOmml.kt                OMML 公式线性化（上下标/分数/根号/求和/定界符/重音/矩阵/方程组等）
    DocxNumbering.kt           numbering.xml 解析、列表计数状态与编号格式模板渲染
    PptxPreview.kt             POI XSLF .pptx 解析模型（幻灯片尺寸/背景色/文本 runs 样式/图片/表格/自选图形/组合变换/上限与错误保护）
    Models.kt        Stroke/Text/Sticky/Shape/Image/Table/List payload 模型、颜色与包围盒工具、movedObject 拖拽平移
    Assets.kt        AssetManager：本地资源、上传/下载、PDF 导入与翻页渲染、PDF 页码映射
    PdfUtil.kt       PDFBox 渲染与 PDF 导出
    Transfer.kt      服务器附加 API、TreeMerger、TreeReconciler、ZIP 导出导入、PDF 导出封装
  ui/
    App.kt           路由（Pair / Library / Editor；进入 Editor 统一记录笔记历史）
    PairScreen.kt    配对页
    HomeScreen.kt    最近/继续首页（快捷入口、Continue Reading 列表含 PDF 进度/路径/时间、Recent Notes 列表、空状态、时间格式化）
    LibraryScreen.kt 库（Home | Notes | Cloud Library 顶层切换默认 Home、Notebook / Section / Page 管理、Search all 接线、New note）
    UnifiedSearchDialog.kt     统一搜索独立对话框（Notes / Cloud Library 两区块、防抖/回车、点击打开笔记或图书馆文件夹/文件）
    CloudLibraryScreen.kt      Cloud Library 首页（Notes 顶栏切换嵌入、Search all、PDF Open as canvas note 按钮/菜单/导入进度）
    CloudLibraryDialogs.kt     图书馆输入/确认/移动对话框、校验、文件选择器（多选/另存确认覆盖）
    CloudLibraryPreview.kt     PDF/TXT/Word/PPTX 独立基础预览弹窗 + 下载入口（PPTX：50MB 上限/后台下载进度/IO 解析/翻页/错误重试；CloudPreviewState 提升内容/滚动/slideIndex + 全屏独立 Window/Exit 悬浮条/Esc/F11；Markdown 文件路由到 MarkdownEditorDialog）
    PdfAnnotationReader.kt     PDF 标注 Reader（顶栏 Fullscreen/Undo/Redo/下载/Export PDF、工具含 Eraser/Pan、−/%/+/Fit 缩放、调色板/书签、缩放平移舞台与手势、便签新建/编辑弹窗、Annotations|Pages|Outline 面板；全屏独立 Window + Exit fullscreen/Prev/Page/Next 最小悬浮层，Esc/F11 退出）
    Markdown.kt                只读安全 Markdown 渲染（MdBlock.Image/表格/公式占位符）
    MarkdownMath.kt            Markdown 数学公式扫描/占位符提取 + JLaTeXMath 离线渲染缓存与降级（+ 基础 GFM 表格在 Markdown.kt）
    MarkdownImages.kt          Markdown 图片语法解析/alt 清洗/属性单位换算/安全策略/展示尺寸计算 + MarkdownImageBlock（produceState 加载、Image、加载/缺失占位卡片）
    MarkdownEditor.kt          Markdown 编辑器（MarkdownEditorState + DialogWindow/全屏独立 Window、Edit/Split/Preview、格式工具栏、实时预览、Split 双向比例自动滚动与回显抑制、图片 resolver 缓存、保存/冲突重载/未保存确认、4MB 过大下载/只读预览、Ctrl+S/B/I、Esc/F11）
    WordDocxView.kt            Word 预览视图（标题/段落/表格/图片）
    PptxView.kt                PPTX 幻灯片舞台渲染视图（fit 宽高比/背景色/按 anchor 叠层绘制文本/图片/表格/简单形状/裁剪/中文回退）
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
- PDF 标注绑定 `file_id + sha256`（替换上传后旧标注不再显示/保存到新内容，旧行保留在服务端）；带标注 PDF 导出为桌面端本地副本
  （不写回服务器，输入原 PDF 不变；大纲标题固定为 `Bookmark p.N` 形式，不包含便签正文）；
  Desktop 文本选择仅依赖 PDFBox 文本层，扫描版 PDF（无文本层）只能使用墨迹/便签/书签。
- Reader 缩放范围 1.0–4.0（fit 为 1.0）；zoom>1 重渲染受 `renderPage` 的 8× 比例、长边 3200px 与 8MP 上限约束，
  超大页面在 4× 时可能以略低于 4 倍显示分辨率的位图放大显示；缩略图缓存最多 160 项（约 144px 宽），关闭 Reader 释放。
- 阶段 3：PDF→画布笔记使用同名 notebook（不自动追加 ` (2)` 去重）；导入页 `width/height = 背景 PNG 像素 × 0.75`，且导入不写入
  `pdf-pages.json` 翻页映射（每页是独立背景资产，原 PDF 资产仍保存在 assets 中）；超过 100 页只导入前 100 页并提示。
  服务端树对 `set_background` op 不做物化，导入时沿用既有 `PUT /api/canvas/pages/<id>` 更新服务端页面背景（失败忽略，本地/outbox 不受影响）。
- 阶段 4 PPTX 预览：仅支持 `.pptx`（`.ppt` 仍仅下载）；原生 Compose 渲染为近似还原——支持文本 run 样式/对齐/项目符号、图片
  （含 srcRect 裁剪）、表格网格、常见自选图形/连接线、组合形状缩放+平移展开；旋转/翻转/阴影/渐变/动画/图表/SmartArt/
  母版装饰形状不渲染或按基础图形近似，超链接只显示不可点击；图片解码依赖 ImageIO（SVG/EMF 等跳过）与 Skia；单页逐页浏览
  （Previous/Next + `Slide n / N`），最大 200 页/每页 500 形状/50MB 预览上限；本机无交互桌面截图能力，PPTX 解析与分类由
  `--selftest` 覆盖，`PptxView` 渲染路径由编译与逻辑校验覆盖。
- 阶段 5 最近/继续首页与 PDF 进度：历史仅保存在本机 `recent.json`，不跨设备同步、不改变服务端 `/open` 最近记录；首页各展示前 10 条
  （存储上限各 30 条）；PDF 备份仅页码（不含缩放/滚动位置）。仅下载类型（`.doc/.ppt` 等）不进入 Continue Reading，点击历史中的
  仅下载/不可预览条目走既有另存流程。删除/移动的笔记与文件仍保留在本地历史中（Home 过滤已删除笔记；文件 404 时点开提示错误并保留历史）。
  从 Home 打开 PDF 使用历史快照（旧 sha），若服务端内容已被替换，Reader 下载后由 `annotations` 返回的新 sha 触发 `contentChanged`
  提示并重置进度到第 0 页/新 sha（短暂先按旧页启动）；若点击时服务端已不可达，则沿用 Reader 既有错误提示，无法校验 sha。
  文件在 Cloud Library 当前文件夹打开时若列表接口未返回 `folderPath`，用面包屑补全用于 Home 显示。
- 阶段 6.1 非 PDF 预览全屏（Desktop）：TXT/Markdown/Word/PPTX 全屏同样使用独立 undecorated `Window`，原预览弹窗隐藏保留
  尺寸/位置，退出回到原窗口；`CloudPreviewState` 提升已解析内容/加载错误/幻灯片页码/滚动状态，切换全屏不重新下载或解析；
  全屏下 PPTX 悬浮条保留 Prev/页码/Next，TXT/MD/Word 仅 Exit；真实 OS 全屏窗口（覆盖任务栏）需在有桌面环境的机器上目视验证。
- 阶段 6 PDF Reader 全屏（Desktop）：全屏使用独立 undecorated `Window`（`WindowPlacement.Fullscreen`）承载，原
  `DialogWindow` 隐藏保留原尺寸/位置，退出回到原窗口并恢复面板状态；全屏隐藏工具行（需要标注请退出全屏）；
  全屏视口变化保持 zoom 并按新视口 clamp pan，不重载 PDF/标注。`--selftest` 覆盖视口/状态保持纯函数与控制器集成，
  `--smoke-ui` 覆盖全屏离屏渲染；真实 OS 全屏窗口（覆盖任务栏）需在有桌面环境的机器上目视验证。
- 本机无交互桌面截图能力：UI 通过 `gradlew run` 启动日志（`Open Note Canvas desktop started`）与 `--selftest` 覆盖验证。
- Markdown 数学（Desktop）：只支持常见 LaTeX 子集（由 JLaTeXMath 提供，如 `\theta`/`\frac`/`\sum`/`\int`/`\sqrt`/`\left`/`\right`/
  `\mathbf`/`\text`/`\begin{bmatrix}`/`\begin{aligned}`/`\quad`/`\dots`/`\oplus` 等）；该库不支持的宏、含中文字符的 `\text{...}` 或
  不平衡花括号会显示等宽字体原始公式降级图而不崩溃。`\href`/`\url`/`\includegraphics`/`\input`/`\write` 等危险宏被预检拒绝，
  不联网/不执行外部命令；单 `$` 按规则不跨行且可能与 `$5 ... $x$` 类歧义文本误配（建议货币写 `\$`）。渲染缓存上限
  256 项/8M 像素，单公式超 12000px 边长、2M 像素或 16k 字符会降级。测试环境未做真实桌面窗口点击链接/滚动交互验证
  （由离屏截图与纯逻辑测试覆盖）。
- 阶段 3n Markdown 图片/Split 自动滚动（Desktop）：Split 同步为滚动比例映射（非语义段落对齐），左右栏因字号/折行高度不同，
  同一比例处可见段落可能略有差异；`maxValue == 0`（布局未完成/内容不足一屏）时忽略同步，布局完成后按驱动侧补同步；
  内容高度变化导致两侧同时被 clamp 时仅保留驱动侧相对位置。图片 resolver 当前支持 `data:image/<subtype>;base64` 与
  Cloud Library 内相对/绝对路径；`http(s)` 远端图片未抓取（返回 null 占位），`file:`/本地任意路径被拒绝；当前服务端
  `ALLOWED_EXTS` 不含图片类型，因此真实 Cloud 笔记中的 `../figures/...png` 在库内无对应图片文件时会显示 “Image not found”
  占位卡片（清洗后的 alt + 路径）；若服务端后续允许图片上传且库内存在同名路径文件，resolver 可直接加载显示。
  真实桌面窗口人工滚动/滚轮交互未做自动化验证（由状态机 selftest + 离屏场景合成滚动与截图覆盖）。
- Markdown 文档上传自动附件（Desktop，`data/MarkdownUploadAttachments.kt`）：通过 Cloud Library 的
  Upload files / Replace 上传 `.md`/`.markdown` 时，上传队列任务先进入 `Preparing images…` 预处理：扫描
  inline 图片 `![alt](dest "title"){attrs}`（跳过 fenced code block 与行内代码；引用式 `![alt][ref]` 不支持、
  不扫描），把本地相对路径图片（`./`/`../`、`%20` URL 解码、相对所选 Markdown 文件父目录解析，排除
  http/https/data/javascript/file/`/api/...`/绝对 `/` 路径）作为附件上传（png/jpg/jpeg/gif/webp、魔数校验、
  ≤10MB；`noteId` 为 Replace 目标文件 id，新文件为 `""`），并把 dest 改写为
  `/api/attachments/<id>/download` 绝对 URL；用 `app.paths.tmpDir/md-upload-*` 临时副本上传（不改原文件，
  UTF-8 重编码，CRLF/alt/title/attrs 保留）。同一本地图片只上传一次、多处替换；缺失/不支持/超限图片跳过并保留
  原路径且不使文档失败，任务状态与 `controller.notice` 提示 attached/skipped 数。附件上传失败/取消会中止文档并
  best-effort 删除本次已传附件；文档上传失败/取消/重试也会清理已传附件与临时目录（Retry 重新完整预处理，不沿用
  旧 uploadId）。工具栏 Image 手动上传与解析器行为不变。

# Open Note Canvas — 备忘与路线图

> 记录用户明确提出的未来能力诉求；当前版本（0.1.0）未实现 MCP/AI/公式能力，先在内容对象上继续丰富。

## 1. MCP 功能备忘（规划中，未实现）

目标：把 Open Note Canvas 的笔记库以 **MCP（Model Context Protocol）** 形式暴露给 AI 客户端（CrewStation / Claude / 其他支持 MCP 的工具），让 AI 能读写、整理画布内容。

### 1.1 形态

- 独立 MCP Server（建议 `open-note-canvas-mcp`，Node 或 Kotlin/JVM 均可），通过 **stdio** 或 **HTTP + Bearer** 提供工具。
- 复用现有数据与协议，不另建存储：
  - 本地优先：直接操作桌面端 SQLite（`~/.open-note-canvas/desktop.db`）与 `~/.open-note-canvas/assets/`；
  - 或通过 `my-cloud-server` 的 `/api/canvas/*`（设备 token）远程访问；
  - 写操作走 op-log/outbox + `CanvasRepository`，保持与客户端同步。
- 鉴权：本地 socket/stdio 或设备 token；不暴露公网。

### 1.2 建议工具（Tools）

只读：
- `list_notebooks` / `list_sections` / `list_pages`
- `get_page(pageId)`：返回页面对象列表（文本、列表、表格、清单、形状、图片、PDF 背景等）
- `search_notes(query)`：文本/列表/表格单元格全文搜索（后续可加 OCR）
- `export_page(pageId, format)`：JSON / Markdown / PDF / PNG

写入（全部支持 `dryRun` 预览与返回新 revision）：
- `create_notebook` / `create_section` / `create_page`
- `add_text` / `add_list` / `add_checklist` / `add_table` / `add_shape` / `add_image`
- `update_object`（改文本、勾选清单、改单元格、移动/缩放 rect）
- `delete_object`
- `organize_page(pageId, instruction)`：AI 整理页面的高层入口

资源（Resources）：
- `canvas://notebooks`、`canvas://pages/<pageId>`，供 AI 作为上下文读取。

### 1.3 与 CrewStation 的衔接

- 参考 `H:\xcode-crossplatform\docs\macos-vm-guide.md` 中的 MCP 配置方式（`macos-bridge`、`desksnap`），在本机 `opencode.jsonc` / `crewstation.json` 中注册 canvas MCP。
- 任何写操作保留 revision/op，客户端同步后可见；冲突遵循现有 LWW。

## 2. AI 整理内容（规划中）

用户希望未来由 AI 整理笔记内容，而不是手工搬砖。候选能力：

- 一键整理当前页面/整本笔记：生成提纲、拆分 Section/Page、提取要点为清单、把段落转成表格/列表。
- 对话式编辑：「把第 2 页整理成复习清单」「把这段内容改成表格」「总结本笔记本」。
- 所有 AI 修改先生成预览/待确认 diff，再落为 op；可一键撤销。
- 通过 MCP 暴露能力，使任意 AI 客户端都能调用；不绑定单一模型。

## 3. 公式（规划中；用户不喜欢手敲公式）

- **不把手敲 LaTeX 当主要输入方式**；公式主要由 AI/MCP 生成后插入。
- 数据模型建议：新对象类型 `formula`（或 `text` 的 `formula` 子类型），字段：
  `{ "latex": "...", "display": "block"|"inline", "rect": {...}, "rendererVersion": 1, "assetSha256": "可选预渲染 SVG/PNG" }`。
- 渲染候选：Android/Desktop 用 JLaTeXMath 渲染位图，或 WebView/Compose 嵌 KaTeX/MathJax 输出，或服务端/客户端预渲染 SVG/PNG 存内容寻址资产（命中现有 SHA-256 资产同步）。
- 交互：AI 插入公式对象；用户选中后可用自然语言让 AI 修改（「分母改成 2x」「改成矩阵形式」），无需手动输入源码。
- 导出 PDF/ZIP 时保留公式渲染图或 LaTeX 源。

## 4. 本轮及近期已做/待做（内容优先）

### 已实现（2026-12-17 内容增强）
- 待办清单（Checklist）：列表对象支持 `listStyle: "checklist"` + 每项 `checked` 状态，工具栏 Todo/Checklist，可勾选、可拖动、同步、导出。
- 更多图形：直线、箭头、三角形、菱形、五角星（含拖动预览、PDF 导出）。
- 文本样式：粗体 / 斜体 / 下划线 / 高亮背景（桌面 Inspector、Android 编辑对话框、画布与 PDF 渲染）。

### 待做（优先级从高到低）
- P0：撤销/重做、套索多选与批量拖动、富文本逐段样式/字号拖动、页面缩略图。
- P0：全文搜索 + 标签；表格列宽拖拽/合并单元格。
- P1：公式对象 + JLaTeXMath/KaTeX 渲染（先支持 AI 插入，后加手动修改）。
- P1：MCP Server（只读工具先行 → 写入工具 → organize_page）。
- P1：图片裁剪/旋转、形状填充色、更多贴纸/标注。
- P2：实时协作、OCR、音频、Web 端、`.one` 迁移工具。

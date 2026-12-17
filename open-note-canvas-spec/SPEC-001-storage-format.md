# SPEC-001 存储格式

## 单位与坐标

- 文档单位：`1 unit = 1/1000 mm`（微米），整数 `int64`
- 原点：画布左上角，x 向右，y 向下
- 旋转：`millidegree`（千分之一度），`int32`
- 缩放/矩阵：定点数，倍率 `1e-6`；不要用浮点累计
- 视口缩放/平移：设备本地状态，不进文档
- z 顺序：`layerId` + `z`（分数索引，字符串/定点），同 z 用对象 `id` 稳定排序

A4 参考：`210000 x 297000`。无限画布也使用同一世界坐标，只有 bounds 可无穷。

## 数据层级

```text
Library
 └─ Notebook (canvas)
     └─ Section
         └─ Page
             ├─ layers[]
             ├─ background
             └─ objects[]
```

对象类型：`stroke`、`text`、`image`、`shape`、`table`、`sticky`、`pdf_annotation`、`audio`、`link`、`group`。

每个对象必须有：

```json
{
  "id": "uuid",
  "type": "image",
  "layerId": "ink",
  "z": "12.5",
  "rev": { "clock": 42, "deviceId": "android-1" },
  "deleted": false
}
```

## 目录格式（导出/快照）

```text
library/
  manifest.json
  notebooks/<notebookId>/notebook.json
  pages/<pageId>/page.json
  pages/<pageId>/ink/<sha256>.pb.zst
  assets/<sha256>
  thumbs/<pageId>.webp
```

- `manifest.json`：schemaVersion、libraryId、Notebook/Section/Page 树
- `notebook.json`：标题、section 列表、页面顺序、标签、时间
- `page.json`：图层、背景、对象索引、z、transform、资产引用
- `ink/<sha256>.pb.zst`：不可变笔迹块，CBOR/Protobuf + zstd
- `assets/<sha256>`：原始图片/PDF/音频/字体，不重编码
- `thumbs/`：派生缓存，可重建

同步源不是这些文件，而是服务器 op-log；这个目录用于导出、备份、迁移和客户端快照。

## 原语字段

### image

```json
{
  "type": "image",
  "rect": { "x": 0, "y": 0, "w": 600000, "h": 400000 },
  "rotation": 0,
  "flipX": false,
  "flipY": false,
  "asset": { "sha256": "...", "mime": "image/png", "pixelWidth": 2400, "pixelHeight": 1600, "dpi": 300 },
  "crop": { "x": 0, "y": 0, "w": 2400, "h": 1600 },
  "opacity": 1000,
  "blendMode": "normal"
}
```

### table

```json
{
  "type": "table",
  "rect": { "x": 0, "y": 0, "w": 800000, "h": 300000 },
  "columns": [{ "width": 200000 }, { "width": 300000 }],
  "rows": [{ "height": 60000 }, { "height": 120000 }],
  "cells": [{ "r": 0, "c": 0, "rowSpan": 1, "colSpan": 1, "text": "", "style": {} }],
  "borders": { "width": 1000, "color": "#8E8E93", "style": "solid" },
  "fills": { "header": "#C0C0C3", "body": "none" },
  "clip": true
}
```

列宽/行高用文档单位，绝不用百分比；表格自身是独立对象，不推动其他对象位置。

### text

```json
{
  "type": "text",
  "rect": { "x": 0, "y": 0, "w": 400000, "h": 120000 },
  "text": "",
  "runs": [{ "text": "", "bold": false, "italic": false, "color": "#111111" }],
  "font": { "assetSha256": "...", "family": "Noto Sans SC", "size": 24000 },
  "lineHeight": 1400,
  "align": "start",
  "rotation": 0
}
```

### stroke

```json
{
  "type": "stroke",
  "engine": "ink-v1",
  "brush": "ballpoint",
  "color": "#111111",
  "width": 2500,
  "pointsRef": "sha256:...",
  "z": "3"
}
```

点数据：`x,y,pressure,time,tilt`；二进制存储，不用 JSON 存大批点。

### shape / sticky / group

- `shape`：`shapeType`、points/rect、fill、stroke、lineCap、lineJoin、dash、closed
- `sticky`：rect、color、text、font、z
- `group`：transform 矩阵 + children id 列表；子对象可用局部坐标

## 资产规则

- SHA-256 内容寻址，不可变；同一文件只传一次
- 图片/PDF/音频/字体保存原始字节
- 字体许可证不允许嵌入时，保存字体名 + 可选 glyph 轮廓/布局缓存
- `page.json` 只引用 `sha256`，不内嵌 base64

## 操作与冲突

- 笔迹 stroke 不可变；新增/删除/变换是 op，不做部分合并
- 文本块：MVP 用对象级 LWW；多人同时编辑再上 CRDT
- 图片/PDF/音频：内容寻址，只增删引用
- 图层/页面顺序：分数索引 + LWW
- 删除：tombstone，至少保留 90 天（覆盖设备离线周期）
- 每个对象带 `rev.clock/deviceId`，同时间用 deviceId 破平局

## 版本与兼容

- `schemaVersion` 从 1 开始，只加字段不改语义
- 渲染器版本写进文档：`rendererVersion`
- 笔迹/PDF 渲染器升级时保留旧版本或生成新快照
- 黄金图测试：同一文档在 Android/Desktop 渲染误差在阈值内

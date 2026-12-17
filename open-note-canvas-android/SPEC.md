# open-note-canvas-android SPEC

## 模块

```text
app/
  ui/library/        Notebook/Section/Page 树
  ui/editor/         自由画布、工具栏、页面侧栏、图层面板
  ui/reader/         PDF 阅读与批注
  data/local/        SQLDelight、op outbox、cursor
  data/sync/         Ktor client、push/pull、资产上传
  ink/               Jetpack Ink + 电容笔掌拒
```

## 关键约束

- 不把整页内容放一个 TEXT；对象按 `CanvasObject` 存
- 本地写 op 先入 outbox，再批上传（≤200 op/批）
- 同步游标用 `seq`，不用时间戳
- 图片/PDF 资产上传前先 `assets/init`，SHA-256 已存在则跳过
- PDF 页面按需渲染 + LRU；不整本常驻
- 电容笔无压感：`pressure=1.0`，可用速度映射线宽
- 掌拒：单指画，第二指/大面积接触不落笔；双指缩放可按开关控制

## 验收

- 手机和平板同一 APK，布局响应式
- 离线写 10 页，重启不丢
- 两端轮流编辑，op seq 单调，无整页覆盖
- 中文 PDF 目录显示/跳页正常
- 无 INTERNET 遥测（业务 API 除外）、无广告/VIP

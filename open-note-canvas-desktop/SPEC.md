# open-note-canvas-desktop SPEC

## 模块

```text
desktopApp/
  ui/library/      Notebook/Section/Page 树
  ui/editor/       自由画布、图层、页面侧栏
  ui/reader/       PDF/EPUB 阅读器
  data/local/      SQLDelight JVM、op outbox
  data/sync/       Ktor client、资产上传
  render/          Skiko 墨迹/图形/表格渲染
```

## 关键约束

- 和 Android 共用格式/同步 core，不单独发明协议
- PDFBox 渲染到 Skiko ImageBitmap；大页面按需/分块
- 笔迹渲染器版本写入文档；黄金图测试
- 桌面端不做服务端逻辑；只连私有云
- 打包带 JRE 裁剪，控制安装包（70–150MB）与空闲内存（150–300MB）
- 文件关联：`.folio`/PDF/图片
- 签名：Windows 代码签名；macOS Developer ID + notarization

## 验收

- Windows/macOS 都能配对同一账号（设备 token）
- 和 Android 看到同一份 Notebook/Section/Page
- 图片/表格/文本位置与 Android 一致
- 大 PDF 不卡死、内存可控
- 离线编辑后恢复网络能增量同步

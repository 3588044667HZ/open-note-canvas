# open-note-canvas-core SPEC

## 职责

- 文档模型：Notebook/Section/Page/Object/Asset/Revision
- 存储格式：与 `SPEC-001` 一致，坐标用 `Long` 微米（1/1000 mm）
- 同步：与 `SPEC-002` 一致，Ktor Client + kotlinx.serialization
- 本地：SQLDelight（Android/Desktop 共用）
- 冲突：对象级 LWW（`revClock` + `revDevice`）；文本 CRDT 留接口

## 目标模块

```text
commonMain  Model, Op, SyncProtocol, LwwResolver, Serialization
androidMain Ktor OkHttp / SQLDelight Android driver
desktopMain Ktor CIO/Java / SQLDelight JVM driver
commonTest  格式 roundtrip、op 幂等、LWW、seq 应用
```

## 依赖版本（建议）

- Kotlin 2.4.x（与 Folio 对齐）
- kotlinx.serialization 1.8+
- Ktor Client 3.x
- SQLDelight 2.x
- 不使用 Compose（UI 在客户端项目）

## 不放进 core 的东西

- Compose UI
- Android View / Jetpack Ink
- 具体文件系统路径
- 服务器实现

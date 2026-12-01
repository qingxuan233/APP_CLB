# ADR 0002：流媒体的两种存储模式（MEMORY / DISK）

- 状态：已接受（v2.18.0 引入，v2.29.0 补齐首页入口）
- 相关代码：`data/TaskController.kt`、`engine/PureEngine.kt`、`p2p/PureTorrent.kt`、`data/AppDatabase.kt`

## 背景

本项目同时存在「下载到磁盘」与「边下边播」两种诉求。手机闪存有写入寿命（TLC/QLC 的 TBW 有限），
而边下边播若把每个分片都落盘，观看一部 5GB 影片就等于写入 5GB，属于不必要的损耗。

## 决策

引入 `storageMode` 概念，作为任务的一等属性：

| 模式 | 取值 | 行为 |
|---|---|---|
| 落盘 | `DISK` | 分片校验后写盘；写 `.fastresume`；启动时 `verifyFromDisk`；可断点续传 |
| 纯内存 | `MEMORY` | 分片只进有界内存窗口（`maxHeap/4`，48–256MB），LRU 淘汰；不写盘、不写断点、不做磁盘校验；退出播放即释放 |

**实现约束（重要）**：`MEMORY` 只能由**内置 BT 内核**实现。迅雷 SDK 内部必然落盘，无法通过参数关闭。
因此 `TaskController.createTorrentTask(streamingOnly = true)` 会**显式路由到 `PureEngine`**，
若设备不支持内置内核则直接失败并提示用户改用「加入下载」，避免出现「UI 标内存流、实际在写盘」的欺骗性状态。

## 后果

- 正面：显著降低闪存写入；起播更快（无磁盘校验）；退出即释放内存。
- 负面：内存任务永远不会"下载完成"；超出窗口的历史区间需重新下载；进程被杀后缓存丢失。
- 数据层：`TaskEntity.storageMode` 默认 `DISK`，迁移 3→4 使用 `ALTER TABLE`，兼容旧数据。

## 备选方案（未采用）

1. 全部落盘 + 播放后删除：写入量未减少，只是延后。
2. 内存窗口无上限：易触发 OOM，与低端机不兼容。
3. 只做流式不做落盘：丢失断点续传与收藏能力。

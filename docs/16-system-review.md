# 16 系统评审：架构 / 代码 / 交互 / UI（v2.17.0）

> 覆盖范围：`magnet-player/app/src/main/java` 全部 35 个 Kotlin/Java 源文件（约 210KB）。
> 证据均为 `文件:行号` 或模块体积实测，未做推测。

## 1. 体积热点（复杂度优先治理对象）

| 文件 | 体积 | 判断 |
|---|---|---|
| `ui/PlayerActivity.kt` | 41KB | 手势 + 控制层 + HUD + 诊断 + 生命周期混在一处，应拆 |
| `p2p/PureTorrent.kt` | 33KB | 解析计划 + 调度 + 校验 + 落盘 + 内存缓存 + 流读取，应拆 |
| `data/TaskController.kt` | 29KB | 编排 + 播放准备 + 任务恢复 + 遥测导出，职责过多 |
| `engine/XunleiEngine.kt` | 28KB | 反射桥接 + 探针 + 磁力解析 + 自检，可接受但可拆 |
| `ui/screens/HomeScreen.kt` | 22KB | 单文件含输入、进度、样例、历史入口 |
| `ui/MainViewModel.kt` | 20KB | 30+ 个 StateFlow 的状态中枢 |

## 2. 架构评估

**已具备的良好分层**：`ui/ → MainViewModel → TaskController → TorrentEngine/Repository`，内核以 `TorrentEngine` 抽象隔离（迅雷 / 内置 BT / 演示三实现），持久化用 Room + DataStore，DI 集中在 `AppContainer`。

**问题与处理**：

| # | 问题 | 证据 | 本轮处理 |
|---|---|---|---|
| A1 | 「持久化字符串 → 内核实例」映射散落在控制器多处 | `TaskController.kt:463` 及 `engineHolder.pureEngine`/`mockEngine` 直取 | **已修**：新增 `EngineHolder.byId()` / `alternativeTo()`，控制器统一走它 |
| A2 | Controller 承担播放准备、恢复、遥测导出 | `TaskController.kt:434-630` | 列为 P0 重构（拆 `PlaybackResolver`、`TelemetryReporter`） |
| A3 | ViewModel 单文件承载首页/任务/记录/设置/搜索全部状态 | `MainViewModel.kt` 20KB | 列 P1（按 feature 拆分，保留共享容器） |
| A4 | 纯内存流任务与落盘任务在 DB 中无法区分 | `TaskEntity` 无 storageMode 字段 | 列 P1（加列 + 迁移；当前靠运行期状态推断） |
| A5 | `PlayerActivity` 单文件 41KB | 见体积表 | 列 P1（拆手势/控制层/HUD/诊断四块） |
| A6 | 大量 `runCatching{}` 静默吞异常 | 引擎与下载器普遍 | 列 P2（统一错误出口 + 观测台汇聚） |

## 3. 代码逻辑风险

1. **纯内存流的就绪判定**：`rangeCached()` 已替代 `rangeVerified()`，避免"分片被淘汰但位图仍标记完成"导致的空洞数据（`PureTorrent.kt`）。
2. **自适应内存窗口**：`streamCapBytes() = clamp(maxHeap/4, 48MB, 256MB)`；播放结束 `releaseStreaming()` 主动清空（用户要求"播放完清理"）。
3. **落盘写放大**：首次写入时 `setLength()` 预分配稀疏文件；`.fastresume` 由每 16 片改为每 64 片落一次。
4. **线程模型**：下载器 3 个 worker + 分片内 2 peer 并发；共享状态统一在 `lock` 下；`awaitReady` 使用条件等待，未发现死锁路径。
5. **反射层**：迅雷 SDK 调用全部走 `timedInvoke` 并记耗时；Android 14 的"只读 dex"限制通过 chmod 只读 + `DexClassLoader(nativeLibraryDir)` 解决（`PIT-001` P7/P9）。

## 4. 交互评估

| 流程 | 现状 | 评价 |
|---|---|---|
| 磁力 → 解析 → 选片 → 播 | 进度条分阶段文案 + 失败可复制对话框 | 良好 |
| 搜索 → 一键起播 | 两跳完成，自动选最大文件、播放头预热 | 良好 |
| 播放中 | 缓冲 HUD（"缓冲 xs"）、手势、PiP、诊断 | 良好 |
| 任务删除 | 区分"仅任务 / 任务和文件" | 对齐 qBittorrent |
| 失败反馈 | 长错误走对话框、短错误走 Toast | 良好，但缺"重试"按钮 |

待补：空状态（任务/记录无数据时的引导）、解析失败的"一键重试"、播放器控制层在窄屏的点击热区。

## 5. UI 评估与本轮修正

| 项 | 问题 | 本轮 |
|---|---|---|
| 首页快捷区 | `LazyRow` 导致第三个 chip 被裁切 | **改为 `FlowRow` 自动换行** |
| 任务卡片 | 只显示速度/剩余，看不出用的是哪个内核 | **增加「迅雷 / 内置 / 演示」前缀** |
| 底部导航 | 5 个 Tab 后文案与图标密度偏紧 | 列为 P2（图标 22dp、label 12sp 统一） |
| 图标 | 已统一为自适应图标 + 单色层 | 完成 |

## 6. 后续路线（按收益排序）

**P0（正确性 / 可维护性）**
1. 拆分 `TaskController`：`PlaybackResolver`（选文件 + 取流地址 + 历史）、`TelemetryReporter`（CSV）。
2. `TaskEntity` 增加 `storageMode` 字段 + 迁移，UI 显示"内存流"徽标。

**P1（体验）**
3. `PlayerActivity` 拆分为手势层 / 控制层 / HUD / 诊断四个文件。
4. 空状态 + 解析失败"重试"。
5. 任务详情页（单文件进度、peer 数、分享率）。

**P2（打磨）**
6. 统一错误出口，观测台汇聚所有失败原因。
7. 底部导航密度与字号统一。
8. 上传/做种与 DHT announce_peer。

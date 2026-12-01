# 18 质量审计与缺陷修复（v2.30.0）

> 本轮目标：整体分析 → 修 BUG / 逻辑缺陷 → 提升内聚性与可迭代性 → 文档同步维护。
> 所有结论均标注证据位置；未验证项明确列出。

## 1. 审计方法

| 手段 | 命令 / 位置 | 结果 |
|---|---|---|
| 文档链接检查 | `scripts/check-docs.py` | `all relative links OK` |
| 单元测试 | `gradle :app:testDebugUnitTest` | 24 项全部通过 |
| 关键链路检索 | `ops_grep`：`streamingOnly` / `storageMode` / `magnetOf` / `engineById` | 见下 |
| 构建 | `assembleRelease`（R8 + lintVital） | BUILD SUCCESSFUL |

## 2. 发现的问题与修复

| # | 类型 | 问题 | 证据 | 修复 |
|---|---|---|---|---|
| Q1 | **逻辑缺陷** | 选择"内存流播放"时若当前内核是迅雷，任务仍会**落盘**，但数据库写入 `storageMode=MEMORY`，UI 显示"内存流"——状态与实际不符 | `TaskController.kt:226`（旧代码统一用 `engine()`） | `createTorrentTask` 在 `streamingOnly=true` 时显式路由到 `PureEngine`；不可用时直接失败并提示 |
| Q2 | 代码重复 | 磁力链接拼接有两套实现：顶层 `magnetLinkOf` 与 `MagnetSearchRepository.magnetOf` | `MagnetSearch.kt:23` / `:429` | `magnetOf` 改为委托 `magnetLinkOf`，消除漂移风险 |
| Q3 | 文档陈旧 | `AGENTS.md` 写"单元测试 14 项"，实际 24 项；`docs/README.md` 未收录 `17-execution-plan.md` | `AGENTS.md:30`、`docs/README.md` | 同步更新 |
| Q4 | 文档缺口 | 存储模式（内存/落盘）是核心设计决策，却无 ADR | — | 新增 `docs/adr/0002-storage-modes.md` |

## 3. 已确认无问题的项

| 项 | 检查方式 | 结论 |
|---|---|---|
| 内核路由一致性 | 全部 `engineById` 走 `EngineHolder.byId`（v2.17.0 起） | 无残留分支 |
| 纯内存缓存释放 | `PlayerActivity.onDestroy → releasePlaybackTask → releaseStreaming → releaseCache` | 链路完整 |
| 校验失败隔离 | `quarantinedPieces` + `readPartial` 守卫 | 不会供坏块 |
| 文档链接 | `check-docs.py` | 无断链 |

## 4. 未验证项（需真机）

| 项 | 原因 | 验证步骤 |
|---|---|---|
| 内存流任务是否真的不写盘 | 需要真机文件系统观察 | 记录 `Android/data/com.teaching.magnetplayer` 体积，播放 5–10 分钟后对比 |
| Q1 修复后的路由行为 | 需真机切换内核验证 | 设置切「迅雷」→ 首页点「不占存储播放」→ 应报错提示而非落盘 |
| PEX/DHT 实际 peer 增益 | 依赖公网与做种情况 | 观测台看 `peer refill` 数值变化 |

## 5. 可迭代性改进（本轮）

1. 存储模式写入 ADR，后续改动有据可依；
2. 内存/落盘的路由规则收敛在 `TaskController` 单点，避免散落到 UI；
3. 磁力链接构造收敛到单一函数（`magnetLinkOf`），后续加参数（如 `tr=` 注入）只改一处。

# 17 执行方案与可行性验证（P0–P2）

> 目标：在不破坏现有可用链路（磁力解析 → 选片 → 边下边播）的前提下，完成 `docs/16-system-review.md` 里列出的 P0–P2。
> 每个阶段都以「编译 + 24 项单测 + 真机可安装」为通过门槛；任何一步失败即回滚到上一个可发布版本。

## 1. 可行性验证结论

| 计划项 | 可行性证据 | 结论 |
|---|---|---|
| P0-1 拆分 `TaskController` | 方法边界清晰：`preparePlayback`(535-624)、`buildTelemetryCsv`(638-657)、`restoreRuntimeTasks`(391-416)；依赖仅 repo/engineHolder/context，无 UI 反向依赖 | ✅ 可拆 |
| P0-2 加 `storageMode` | `TaskEntity` 已为 data class 且带默认值；DB 版本 3 + 已有 1→2、2→3 迁移；新增 3→4 仅一条 `ALTER TABLE`；且已开 `fallbackToDestructiveMigration()` 兜底 | ✅ 可做（**本轮已完成**） |
| P1-1 拆 `PlayerActivity` | 已有独立 `PlayerScreen`/`PlayerHudOverlay`/`TrackPickerDialog`；但 `PlayerScreen` 内部有 10+ 个 remember 状态互相耦合，拆分需先把状态收敛为 `PlayerUiState` | ⚠️ 可做但需先收状态，风险最高，放最后 |
| P1-2 空状态 + 重试 | Home 已有 `errorText` 对话框；VM 加 `lastFailedLink` 即可支持重试 | ✅ 可做（**本轮部分完成**） |
| P2-1 统一错误出口 | 现有 `CrashReporter` + 观测台 traces 已具备基础设施 | ✅ 低成本 |
| P2-2 导航密度 | `NavigationBar` 5 项，图标/文案可统一 | ✅ 低成本 |
| P2-3 上传/做种 | 需 BEP-3 上传通道 + 端口映射，本机无法验证；属新功能不属于重构 | ⏸ 暂缓（需真机联调） |

## 2. 执行顺序（依赖驱动）

```
[本轮] P0-2 storageMode 迁移 ──┐
[本轮] P1-2 解析失败重试     ──┼─→ 编译/单测门禁 → v2.18.0
[本轮] P2-1 错误出口收敛     ──┘

下一步 P0-1 拆 TaskController：
  1. 抽 TelemetryReporter（bandwidth samples + CSV 导出）
  2. 抽 PlaybackResolver（preparePlayback / prepareLocalPlayback）
  3. 控制器仅保留编排（预览、建任务、控制、恢复）

最后 P1-1 拆 PlayerScreen：
  1. 先把散落状态收敛为 PlayerUiState（data class + MutableState）
  2. 再拆 GestureLayer / ControlLayer / HudOverlay
```

## 3. 风险与回滚

| 风险 | 触发信号 | 回滚方式 |
|---|---|---|
| DB 迁移导致旧任务丢失 | 升级后任务列表为空 | 已有 `fallbackToDestructiveMigration`；版本号回退不生效，需发新版修复迁移 |
| 抽类后行为漂移 | 单测红 / 起播失败 | 保留原方法作为委托，逐步替换调用方 |
| PlayerScreen 拆分回归 | 手势/亮度/PiP 失效 | 拆分层以 "纯 UI + 状态外置" 为界，先加新文件再删旧代码 |

## 4. 进度更新（v2.20.0）

- ✅ P0-2 `storageMode` 迁移 + 任务卡「内存流」标识
- ✅ P0-1 第一批：`TelemetryRecorder`（带宽采样 + CSV）抽离
- ✅ P0-1 第二批：`PlaybackResolver`（本地播放 + 文件列表补拉 + 取流地址解析）抽离，删除两段死代码
- ✅ P2-2 导航图标 22dp、任务/搜索条目单行省略；空状态文案已在 TasksScreen/HistoryScreen 中存在
- ✅ P0-1 第三批（v2.21.0）：`preparePlayback` 主体（选文件/播放头/取流/观看记录）搬入 `PlaybackResolver`，控制器只剩一行委托；P0 全部完成
- ✅ 搜索源新增 BTDig（HTML magnet 解析，尽力而为，失败不阻塞其它源）
- ⏳ P1-1 `PlayerScreen` 状态收敛与分层
- ⏳ P2-3 上传/做种（需真机联调）

## 5. 历史记录（v2.18.0 首次落地）

1. `TaskEntity.storageMode`（DISK/MEMORY）+ `MIGRATION_3_4` + 任务卡「内存流」标识；
2. 解析失败对话框新增「重试」（复用最近一次链接）；
3. 版本 v2.18.0。

# 19 PlayerScreen 拆分方案（P1-1）

> 目标：把 `ui/PlayerActivity.kt`（41KB，单文件含宿主 Activity + 播放页 UI + HUD + 对话框 + 诊断）拆成职责单一的组件，
> 降低后续改动风险。本文档记录可行性结论、拆分顺序、验证门槛与回滚方式。

## 1. 现状盘点（证据：`ui/PlayerActivity.kt`）

| 区块 | 行范围 | 体积估计 | 本地状态 | 拆分难度 |
|---|---|---|---|---|
| `PlayerActivity`（生命周期/ExoPlayer/存储） | 1-303 | ~300 行 | 有（player、pip、lifecycle） | 高（涉及 Android 生命周期，不动） |
| `PlayerScreen`（编排 + 手势 + 控制层 + 对话框触发） | 304-752 | ~450 行 | **20 个 remember 状态** | 中（必须先收状态） |
| `PlayerHudOverlay`（顶部标题栏 + 底部进度条/按钮组） | 755-871 | ~117 行 | **0 个本地状态（纯参数）** | **低（最安全）** |
| `TrackPickerDialog`（音轨/字幕选择） | 873-末 | ~45 行 | **0 个本地状态（纯参数）** | **低** |

`PlayerScreen` 的 20 个状态（证据见 grep 结果）：

```
showControls / locked / isPlaying / isBuffering / errorMsg / retryAttempt / retryingStream / showDiag
currentPos / duration / isDraggingSeek / dragSeekPos / playbackSpeed / isLongPressBoost / resizeIndex
tracks / gestureBadge / showSpeedDialog / showTrackDialog / viewportSize
```

## 2. 可行性结论

| 拆分项 | 可行性 | 依据 |
|---|---|---|
| ① 搬 `PlayerHudOverlay` → `ui/player/PlayerHud.kt` | ✅ 高 | 纯参数组件，输入输出已完整（title/liveTask/isPlaying/currentPos/duration/playbackSpeed/resizeLabel + 9 个回调），无状态依赖 |
| ② 搬 `TrackPickerDialog` → `ui/player/TrackPickerDialog.kt` | ✅ 高 | 纯参数（tracks/3 回调），仅依赖 `C.TRACK_TYPE_*` |
| ③ 搬控制层（底部进度条+按钮） | ⚠️ 中 | 目前已包含在 HUD 内，独立后需解耦 `isDraggingSeek` 等状态 |
| ④ 搬手势层 | ⚠️ 较高 | `pointerInput` 与 `viewportSize`/`locked`/`playbackSpeed` 强耦合 |
| ⑤ 抽 `PlayerUiState` | ⚠️ 较高 | 20 个状态需整体迁移，且需处理 `remember` 与 Listener 回写 |

**结论**：先做 ①②（零状态风险），再做 ③，然后 ⑤（状态容器），最后 ④b（手势输入层）。**全部完成（v2.38.0）**。

> 踩坑记录（工具层）：仓库内 Kotlin 源码为 **CRLF 行尾**，多行 `oldText` 必须用 `\r\n` 拼接，否则 `ops_edit_file` 报 `oldText was not found`。此前两次失败均源于此，与代码边界无关。
调整原因（v2.34.0 实测）：手势输入层直接读写 20 个 `remember` 状态（亮度/音量/拖拽/倍速/控制栏显隐），
不先收敛状态就无法在不引入大量回调参数的前提下搬运，强行搬运会显著提高回归风险。

## 3. 执行计划

| 步骤 | 内容 | 验证门槛 | 状态 |
|---|---|---|---|
| 1 | `PlayerHudOverlay` 搬到 `ui/player/PlayerHud.kt`（改为 `internal`） | 编译 + 24 项单测 + 出包 | ✅ 完成（v2.32.0） |
| 2 | `TrackPickerDialog` 搬到 `ui/player/TrackPickerDialog.kt` | 同上 | ✅ 完成（v2.32.0） |
| 3 | 控制层从 HUD 中独立成 `PlayerControlLayer.kt`，HUD 只保留顶栏 | 同上 + 真机验证播放控件 | ✅ 完成（v2.33.0） |
| 4a | 手势**反馈层**（倍速提示 + 亮度/音量徽标）独立成 `PlayerGestureBadge.kt` | 同上 | ✅ 完成（v2.34.0） |
| 4b | 手势**输入层**（tap/双击/长按/拖拽）独立为 `Modifier.playerGestures` | 同上 + 真机验证亮度/音量/长按倍速 | ✅ 完成（v2.38.0） |
| 5a | 抽 `PlayerUiState` 第一批（进度类：currentPos/duration/isDraggingSeek/dragSeekPos） | 同上 | ✅ 完成（v2.35.0） |
| 5b | 第二批：播放状态类（isPlaying/isBuffering/playbackSpeed/isLongPressBoost） | 同上 | ✅ 完成（v2.36.0） |
| 5c | 第三批：UI 类（tracks/resizeIndex/viewportSize/gestureBadge + 8 个开关/错误态） | 同上 | ✅ 完成（v2.37.0） |
| 5 | 完成状态收敛后，`PlayerScreen` 只做编排 | 同上 + 真机全流程回归 | ✅ 20 个状态已全部收敛（v2.35.0/2.36.0/2.37.0） |

## 4. 风险与回滚

| 风险 | 信号 | 处理 |
|---|---|---|
| 搬运后引用未解析（同包 private 不可见） | 编译报 unresolved | 把被搬组件改为 `internal` |
| 漏搬 import 导致语义变化 | 编译通过但运行异常 | 只搬函数体、import 由编译器提示补齐 |
| 行为回归（手势/控件失效） | 真机试用异常 | 单步提交，`git revert` 该步即可 |

## 5. 本轮不做的事

- 不重写 `PlayerActivity` 的生命周期与 ExoPlayer 初始化（风险最高、收益最低）；
- 不引入新的状态管理框架（保持 Compose 原生 `remember`）。

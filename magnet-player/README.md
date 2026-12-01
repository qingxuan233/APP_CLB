# 磁力播 · 现代化教学科研版（v2.1.0）

对原版 `base.apk`（`com.laisi.magent.player` 1.7.0）的完整工程级重构：**彻底移除 Google Play 引流、AdMob 广告、第三方远程 HTML/更新抓取与隐式安全漏洞**；保留并增强迅雷 P2P 下载/边下边播内核，在架构、UI/交互、播放器、可观测性与测试体系上对齐现代优秀开源 Android 项目（参考 LibreTorrent / Seal / Next Player / Now in Android）。

## 核心特性

### 1. 纯净去冗余
- **零广告 / 零 Google 服务**：无 AdMob、无 GMS、无 Play Store 跳转、无 `REQUEST_INSTALL_PACKAGES`。
- **零第三方外部依赖**：不再请求 `raw.githubusercontent.com/a348163124/commodity` 或运行时下载 `.so`。
- **最小权限模型**：仅保留网络、前台服务（`dataSync`）、唤醒锁与通知权限，不再申请整盘存储权限（全面改用 SAF）。

### 2. 现代化工程架构（UDF + StateFlow + Room v2 + DataStore）
- **UI 层**：Jetpack Compose + Material 3 + **Edge-to-Edge** + **Material You 动态取色（Android 12+）** + 自适应矢量桌面图标（含 Monochrome 主题图标）。
- **状态管理**：`MainViewModel` 统一通过 `StateFlow` 驱动界面，单向数据流（UDF）。
- **持久化**：
  - **Room v2**（带显式 `MIGRATION_1_2`）：`tasks`（含 P2P/P2S/Origin/DCDN 分流速度字段）、`task_files`（多文件子任务级联外键）、`history`（支持断点位置 `positionMs` / `durationMs`）。
  - **DataStore Preferences**：主题模式、动态取色、内核模式（自动/强制迅雷/强制模拟）、全局下载限速、默认倍速、断点续播、移动网络提醒、剪贴板监听开关。
- **后台服务**：`DownloadService` 实时汇总多任务总速与数量更新通知栏，提供“全部暂停”通知动作，并在所有任务停止后自动 `stopSelf()` 避免空转耗电。

### 3. 下载与流媒体内核
- **协议抽象**：`TorrentEngine` 接口隔离 UI 与底层实现，支持 `XunleiEngine` 与 `MockEngine` 运行时热切换。
- **迅雷 SDK 桥接**：`assets/xunlei-sdk.dex` + `DexClassLoader` + 反射调用 `XLTaskHelper` 与 `XLDownloadManager`，完整支持：
  - `magnet:?`、`thunder://`（纯 Kotlin 解码与传递）、`.torrent` 文件解析；
  - 种子导入前 **子文件预览与勾选 BottomSheet**（支持按媒体类型过滤“仅选视频”）；
  - 任务详情页 **子文件进度列表 + `setSubTaskPrior` 高优边下边播调度**；
  - 全局下载限速（`XLDownloadManager.setSpeedLimit`）与实时带宽构成读取（`mP2PSpeed` / `mP2SSpeed` / `mOriginSpeed` / `mAdditionalResDCDNSpeed`）。
- **教学演示内核 (`MockEngine`)**：x86 模拟器或纯 64 位设备自动启用（亦可手动切换），仿真多文件种子、分流带宽波动、限速响应与手动失败注入。

### 4. 手势与功能完备的 Media3 播放器 (`PlayerActivity`)
- **边下边播缓冲优化**：定制 `DefaultLoadControl` 快速起播（1.5s 起播缓冲 / 15s~60s 动态缓冲），顶部实时显示当前任务边下边播网速与进度百分比。
- **全手势控制**：
  - 单击显隐 Material 3 HUD（播放 3.5 秒自动隐藏）；
  - 双击左侧快退 10 秒、双击右侧快进 10 秒、双击中央播放/暂停；
  - 长按屏幕任意处 **2.0x 倍速快进**，松手自动恢复；
  - 左右滑动实时进度预览松手跳转；
  - 左侧上下滑动调节屏幕亮度，右侧上下滑动调节媒体音量。
- **进阶播放能力**：锁屏防误触、横竖屏切换、画面比例循环（适应/填充/裁剪/铺宽）、倍速选择（0.5x–3.0x）、**音轨与字幕轨切换（Media3 Tracks）**、**画中画 PiP（Android 8.0+）** 与 **自动断点续播**。

### 5. 科研观测台（Lab Inspector）
- **实时带宽折线图**：Compose `Canvas` 绘制总速 / P2P / DCDN 60 秒时间序列。
- **SDK 反射性能探针**：实时统计每个 `XLTaskHelper` / `XLDownloadManager` 反射方法的调用次数、平均耗时与近期事件追踪。
- **数据导出**：支持通过 SAF 导出 CSV 实验报告或系统 Sharesheet 分享。
- **AppKey 伪装机理实验**：内嵌 `SdkSpoof.isSdkOnStack()` 栈检测实时验证与说明。

## 构建与测试

> 注：若工作目录路径包含非 ASCII 字符（如中文目录），Windows 下 Gradle 测试执行器建议使用虚拟盘符映射（如 `subst M: <path>`）以避免 `BuiltinClassLoader` 路径编码异常。

```powershell
# 单元测试（7/7 通过：MagnetParserTest / FormatTest / MockEngineTest）
gradle -p magnet-player testDebugUnitTest

# 构建 Debug / Release APK
gradle -p magnet-player assembleDebug
gradle -p magnet-player assembleRelease
```

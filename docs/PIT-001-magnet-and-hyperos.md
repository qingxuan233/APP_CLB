# PIT-001：磁力解析与 HyperOS 4 播放链路踩坑

> 状态：已修复并验证（单测 + 构建）；真机端到端待小米 HyperOS 4.0.8.0 设备复测。

## P1. `registerReceiver` 在 Android 13+/HyperOS 4 抛 SecurityException

- 现象：SDK 初始化静默失败，任务无法创建、无法播放。
- 根因：`XLDownloadManager.doMonitorNetworkChange()` 调用无 flag 的 `registerReceiver`。
- 修复：`App.kt` 覆写 2 参/4 参 `registerReceiver`，栈上含 `com.xunlei.downloadlib` 时补 `Context.RECEIVER_EXPORTED`。

## P2. 磁力必须两段式解析

- 现象：粘贴磁力后直接建任务，任务无文件列表、`getLoclUrl` 返回空。
- 根因：`addMagentTask` 仅下载 `.torrent` 元数据，不是视频任务。
- 修复：`resolveMagnet()`：`addMagentTask` → 轮询 `getTaskInfo` → 解析 `.torrent` → 返回文件列表 → 用户勾选 → `addTorrentTask`。

## P3. 保存目录必须带尾斜杠，且注意 `mSubPath`

- 现象：多文件种子取流失败。
- 修复：所有传给 SDK 的 saveDir 统一补 `/`；起播时按 `subPath` 与平铺路径依次探测。

## P4. 演示流不得依赖境外地址

- 现象：x86/64 位设备播放一直转圈。
- 修复：`LocalStreamServer` + `assets/demo.mp4`（H.264 Baseline + AAC + faststart）。

## P5. Windows 中文路径导致 Gradle 单测 `ClassNotFoundException`

- 现象：`testDebugUnitTest` 报测试类找不到。
- 修复：`subst M: <仓库根>` 后从 `M:\` 执行 Gradle；`gradle.properties` 已开启 `android.overridePathCheck=true`。

## P6. 首包未就绪时播放器过早失败

- 修复：`DefaultLoadErrorHandlingPolicy(10)` + 起播自动重试 4 次 + 诊断面板（URL/错误码）。

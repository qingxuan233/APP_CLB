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

## P8. 内置开源 BT 内核：磁力必须“先拿到 info 字典”

- 现象：只带 `xt=urn:btih:`、没有 `tr=` 的磁力（例如
  `magnet:?xt=urn:btih:7306cee4e4145438a5523fbdea309b241ad1a3df`）无法从任何 HTTP tracker 拿到 peer，
  闭源 SDK 之外的实现若无 DHT 就永远解析不出文件列表。
- 结论：元数据解析是三件事的组合——**tracker 公告 → DHT get_peers → ut_metadata(BEP-9) 拉取 info 字典**，
  最后必须用 `SHA-1(info字节) == infohash` 校验，否则拿到的就是错的种子。
- 实现：`p2p/BtCore.kt`（HTTP/UDP tracker、极简 DHT、peer 握手 + 扩展协议、ut_metadata 组装与校验）。
- 局限：本机网络下多数公共 tracker 超时/403，无法在此验证真实网络的可用性；需真机 + 有做种的种子复测。

## P7. 内置 bencode 解析：infoHash 区间与“字符串长度前缀”陷阱

- 现象 A：单元测试解析出的种子名为 `MyShowe`，比期望多一个尾字符。
- 根因 A：**测试夹具写错**，不是解析器 bug。`7:MyShow` 表示“7 字节字符串”，而 `MyShow` 只有 6 字节，
  解析器按 bencode 语义把随后的 `e` 也算进字符串。改为 `6:MyShow` 后精确匹配。
  教训：bencode 的写法是 `<字节长度>:<内容>`，长度必须按**字节**数而不是字符观感填写。
- 现象 B：`infoHash` 与磁力链接里的 btih 对不上。
- 根因 B：原实现取 `"4:info"` 之后到**文件末尾**的全部字节做 SHA-1，把根字典收尾的 `e`
  以及 info 之后的兄弟键也算进去。真实种子中 info 常是最后一个键，仍会多算一个 `e`。
- 修复：`findInfoValueRange()` 按 bencode 语法扫描（跳过整型、按长度跳过字节串、`d/l` 深度计数），
  返回 info 字典的精确首尾区间，只对该区间做 SHA-1；单测断言固定哈希值
  `3AF49649C0E43ACE9680040637716A3ECD79A32F`。

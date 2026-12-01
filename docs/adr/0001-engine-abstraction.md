# ADR-0001：内核抽象与迅雷 SDK 复用策略

- 状态：已接受
- 日期：2026-12-01
- 决策者：项目维护者

## 背景

原包核心能力（磁力解析、边下边播）来自闭源迅雷 P2P SDK（`libxl_thunder_sdk.so` + dex，仅 `armeabi-v7a`），
无源码、无 64 位版本，且必须在 Android 14+ 上处理广播注册与宿主包伪装。

## 决策

1. 定义 `TorrentEngine` 接口（resolveMagnet / addTorrent / snapshot / subFiles / localUrl / prioritizeSubTask / setSpeedLimit / pause|resume|remove）。
2. **保留** 迅雷 SDK：以 `assets/xunlei-sdk.dex` + `DexClassLoader` + 反射实现 `XunleiEngine`，JNI 走 `nativeLibraryDir`。
3. **提供** `MockEngine`：本地 `LocalStreamServer`（127.0.0.1 HTTP 206 Range）+ `assets/demo.mp4`，覆盖 x86/纯 64 位/离线场景。
4. `EngineHolder` 支持运行时切换（自动 / 强制迅雷 / 演示）。
5. 反射调用统一走 `timedInvoke()`，产出调用频次与耗时，供科研观测台与 CSV 导出。

## 后果

- 优点：UI 与内核解耦，内核可替换；无 64 位库的设备仍能完整演示；SDK 行为可观测。
- 代价：反射层需跟随 SDK 字段名维护；无 64 位真机无法验证真实 P2P 下载。
- 约束：`TorrentEngine` 之外的代码不得直接引用 `com.xunlei.downloadlib.*`。

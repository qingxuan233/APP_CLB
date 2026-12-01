# 磁力播 APP_CLB — 教学科研版现代化重构

> 项目用途：**非商用教学与科研**。对已停止维护的原版 `com.laisi.magent.player`（1.7.0）进行完整解构与现代化重构，保留核心 P2P 边下边播能力，在工程规范、交互体验、产品视觉与科研可观测性上对齐优秀开源项目，作为教学示范与科研实验平台。

[![Build](https://img.shields.io/badge/build-Gradle%208.9%20+%20AGP%208.7.3-success)]()
[![Kotlin](https://img.shields.io/badge/Kotlin-2.1.0-blue)]()
[![Compose](https://img.shields.io/badge/UI-Jetpack%20Compose%20Material3-4285F4)]()
[![Media3](https://img.shields.io/badge/Player-Media3%20ExoPlayer-success)]()
[![Room](https://img.shields.io/badge/Storage-Room%20v3%20+%20DataStore-orange)]()

---

## 1. 项目定位

| 维度 | 说明 |
|---|---|
| 面向用户 | **一般用户**：与成熟下载/播放器一致的操作流（粘贴链接即播、任务管理、进度记录、手势播放器） |
| 面向研究 | **科研观测台**：实时带宽构成、迅雷 SDK 反射调用探针、防混淆机理实验、CSV 实验数据导出 |
| 修复目标 | **小米 HyperOS 4.0.8.0 / Android 15+** 边下边播无法播放问题（详见第 4 节） |

---

## 2. 功能矩阵

### 2.1 一般用户功能
- **链接即播**：自动识别剪贴板中的 `magnet:?` 与 `thunder://` 链接，一键「立即播放」或「加入下载」。
- **种子导入**：SAF 选择 `.torrent` → 解析元数据 → BottomSheet 勾选子文件（支持「仅选视频」）→ 加入或立即播放。
- **任务管理**：搜索、状态筛选（全部 / 下载中 / 已完成 / 已暂停）、批量开始/暂停/清理、ETA 与分流速度、任务详情。
- **播放记录**：观看进度条、断点续播、「继续观看」首页卡片。
- **设置**：Material You 动态取色、深浅色主题、默认倍速、全局限速、流量提醒、自动续播、剪贴板识别。

### 2.2 播放器（Media3 ExoPlayer）
- 全屏沉浸手势：双击左右 ±10s、双击中央播放/暂停、长按 **2.0x 倍速**、左右滑进度预览、左侧亮度、右侧音量。
- 锁屏防误触、音轨/字幕轨切换、倍速 0.5x–3.0x、画面比例循环、画中画 PiP、自动断点记忆。
- 边下边播容错：`DefaultLoadErrorHandlingPolicy` 自动重试 + 起播缓冲等待 + 可展开诊断详情。

### 2.3 科研观测台（设置页独立入口 / 顶栏实验室图标）
- 60 秒实时 P2P / DCDN / 源站带宽折线图（Compose Canvas）。
- SDK 反射方法调用频次、平均耗时、最近事件追踪。
- `AppKey` 宿主包伪装机理栈检测实验。
- 内核热切换（自动 / 强制迅雷 / 演示本地流）。
- CSV 实验报告导出（SAF）与系统分享。

---

## 3. 技术架构

```
com.teaching.magnetplayer
├── App.kt / AppContainer.kt        # 宿主入口（SDK 伪装 + Android 14+ 广播兼容）、手工 DI
├── engine/
│   ├── TorrentEngine.kt            # 内核抽象接口
│   ├── XunleiEngine.kt             # 迅雷 P2P SDK 反射桥接 + 调用探针（两段式磁力解析）
│   ├── MockEngine.kt               # 演示内核（本地 HTTP Range 流）
│   ├── LocalStreamServer.kt        # 127.0.0.1 轻量 HTTP/1.1 Range 服务器
│   ├── SdkSpoof.kt                 # AppKey 包名伪装（教学复刻）
│   └── DelegatingPackageManager.java # javap 生成 94 抽象方法委托
├── data/                           # Room v3（tasks/task_files/history）+ DataStore + TaskController 编排
├── service/DownloadService.kt      # 智能前台服务（通知栏实时总速、一键全部暂停、空闲自停）
├── ui/                             # Compose 界面（首页/任务/记录/设置/观测台）+ PlayerActivity
└── util/                           # 磁力/迅雷链接解析、格式化、媒体分类
```

---

## 4. 关键修复记录

### HyperOS 4.0.8.0 边下边播无法播放（5 个根因）
1. **Android 14+ `registerReceiver` 无 flag → `SecurityException`**：`XLDownloadManager` 注册网络广播时缺 `RECEIVER_EXPORTED`，导致 SDK 初始化静默失败。→ `App.registerReceiver` 栈检测补全。
2. **迅雷磁力两段式解析缺失**：`addMagentTask` 只下载 `.torrent`，必须等 `TASK_SUCCESS` 后 `getTorrentInfo` + `addTorrentTask`。→ `TaskController` 实现 `MAGNET_META → BT` 状态机。
3. **保存目录尾 `/` 与 `mSubPath` 子目录缺失**：→ 强制补全尾斜杠 + 多候选项路径探测 + `setSubTaskPrior`/`startDcdn` 调度。
4. **演示流依赖境外域名**：→ 内置 `assets/demo.mp4`（H.264 Baseline + AAC faststart）+ 本地 Range 服务器，离线可播。
5. **P2P 首包未就绪时播放器过早失败**：→ 加载重试策略、起播等待与诊断面板。

> **ABI 说明**：迅雷原生库仅提供 `armeabi-v7a`。纯 64 位设备会通过「自动 → 演示内核」兜底；可在科研观测台查看 `SUPPORTED_ABIS` 与初始化异常。

---

## 5. 构建与自测

### 环境
- JDK 17+（推荐 21）
- Android SDK：compileSdk 35、build-tools 35.0.0
- Gradle 8.9（`gradle/wrapper` 或本机安装）

### 命令
```powershell
./gradlew :app:testDebugUnitTest     # 单元测试 8/8
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

> Windows 下若项目路径含中文，请先 `subst M: <项目目录>` 并在 `M:` 下执行 Gradle，避免测试 Worker 类名加载异常。

### 单元测试覆盖
`MagnetParserTest`（磁力/迅雷解析、噪声提取、媒体分类）、`FormatTest`（体积/速度/ETA/时长）、`MockEngineTest`（任务生命周期与限速）、`LocalStreamServerTest`（200/206 Range 协议）。

---

## 6. 发布产物

| 产物 | 说明 |
|---|---|
| `app-release-aligned-signed.apk` | 已签名（v1+v2+v3）Release 包，见 Release 页面 Assets |
| 最小权限 | 仅网络、前台服务 `dataSync`、唤醒锁、通知；**无存储权限、无安装包权限** |
| 广告与第三方 | **零广告 SDK、零 GMS、零境外远程配置** |

---

## 7. 目录说明

```
docs/                        # 解构报告、风险清单、路线图、实现说明
magnet-player/               # 现代化重构 Android 工程（主交付）
_rebuild/dist/               # 原包教学改写产物（逆向对照实验用）
_analysis/scripts/           # androguard / apktool 复现脚本
artifacts/release/           # 发布 APK
```

---

## 8. 工程规范与架构资产

本项目按 [Agent-Harness v1.3](https://github.com/qingxuan233/Agent-Harness) 规范体系的裁剪版治理。

| 资产 | 位置 |
|---|---|
| Agent 工作协议（权威顺序/边界/不变量） | [AGENTS.md](AGENTS.md) |
| 文档索引与命名规范 | [docs/README.md](docs/README.md) |
| 架构决策记录 | [docs/adr/0001-engine-abstraction.md](docs/adr/0001-engine-abstraction.md) |
| 踩坑沉淀（磁力两段式 / HyperOS 4） | [docs/PIT-001-magnet-and-hyperos.md](docs/PIT-001-magnet-and-hyperos.md) |
| 项目体系架构图（HTML） | [.archify/architecture-app-clb-20260718/app-clb-architecture.html](.archify/architecture-app-clb-20260718/app-clb-architecture.html) |
| 代码分析工作台（HTML） | [.archify/code-analysis-app-clb-20261201-1755/analysis/repo.analysis.html](.archify/code-analysis-app-clb-20261201-1755/analysis/repo.analysis.html) |
| 文档链接检查 | `python scripts/check-docs.py` |

## 9. 免责声明

本项目仅用于**教学演示与科研实验**，不用于任何商业分发。请遵守所在地区法律法规与软件许可协议，勿用于侵犯版权或未经授权的内容传播。

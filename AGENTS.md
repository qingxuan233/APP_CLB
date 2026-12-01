# AGENTS.md

> 本项目遵循 [Agent-Harness v1.3](https://github.com/qingxuan233/Agent-Harness) 项目规范体系的裁剪版。
> 规范版本：v1.0 ｜ 最近更新：2026-12-01 ｜ 维护：任何 Agent 或人类均可修订；改规则须同步更新本文件头部版本行与 `docs/README.md`。

## 0. 优先级与阅读顺序

权威顺序：用户当前指令 > 本文件 > `docs/00-summary.md` > `docs/adr/` > 其他文档 > 历史快照。
阅读预算：单任务最多读 3 份主题文档；单文件 > 300 行禁止整读，先 grep 标题再分段。

| 任务 | 阅读 |
|---|---|
| 第一次接手 | 本文件 → `docs/00-summary.md` |
| 改构建 / 依赖 | `magnet-player/app/build.gradle.kts` + `gradle/libs.versions.toml` |
| 改内核 / 播放链路 | `docs/adr/0001-engine-abstraction.md` + `docs/adr/0002-storage-modes.md` + `docs/PIT-001-magnet-and-hyperos.md` |
| 改界面 / 交互 | `docs/15-implementation-notes.md` §3 |
| 查历史结论与证据 | `docs/10-apk-deconstruction.md`、`_analysis/report/` |
| 需要架构全图 | `.archify/architecture-app-clb-20260718/app-clb-architecture.html` |

## 1. 项目一句话

对已停维的 `com.laisi.magent.player`（磁力播 1.7.0）做**解构 + 现代化重构**：Kotlin/Compose/Media3/Room，
复用迅雷 P2P 内核实现磁力「先解析→选文件→边下边播」，并保留科研观测台。非商用，教学与科研用途。

## 2. 常用命令

| 命令 | 作用 | 期望结果 |
|---|---|---|
| `subst M: <仓库根>` | Windows 中文路径映射（Gradle 测试前置） | `M:\` 可访问 |
| `gradle -p magnet-player :app:testDebugUnitTest` | 单元测试 | 24 项全部通过 |
| `gradle -p magnet-player :app:assembleDebug` | 调试构建 | BUILD SUCCESSFUL |
| `gradle -p magnet-player :app:assembleRelease` | 发布构建（R8 + lintVital） | BUILD SUCCESSFUL |
| `python scripts/check-docs.py` | 文档相对链接检查 | 无断链 |
| `java -jar _analysis/tools/uber-apk-signer.jar ...` | 签名产物 | v1+v2+v3 校验通过 |

## 3. 操作边界

| 可直接执行 | 须授权 | 始终禁止 |
|---|---|---|
| 读文件、改源码/文档、跑构建与单测、检查链接 | 删除已发布产物、`git push`、改远程、改签名密钥 | 泄露凭据/密钥、提交 `local.properties`、为了让检查通过而改检查器、删除 git 历史 |

## 4. 硬性规则

1. 任何结论给出证据位置（`文件:行号` 或 `_analysis/report/<file>`）。
2. 未运行的检查不得写「已验证」；未验证项须列出验证步骤。
3. 重命名文件必须同步全部引用并通过 `scripts/check-docs.py`。
4. 文件名遵守规范：小写 ASCII kebab-case + 序号前缀（`00-`/`10-`/`90-`）；约定入口 `README.md`/`AGENTS.md` 例外。
5. 一次性产物（图、报告草稿）放 `.archify/<type>-<slug>-<时间戳>/` 或 `temp/`，不污染正式文档。
6. 构建产物（`build/`、`.gradle/`、`*.apk` 除 `artifacts/release/`）不得入库。

## 5. 禁止清单

- 编造未读过的文件内容、命令输出或测试结果。
- 用「可能 / 大概 / 应该」收尾掩盖未验证。
- 提交 `.env`、keystore、私钥或本机绝对路径（`local.properties` 已被 ignore）。
- 引入广告 SDK、GMS、境外远程配置或隐式导出组件（见 §6 不变量）。

## 6. 架构不变量（改动前必读）

1. **内核可替换**：UI 只依赖 `TorrentEngine` 接口；禁止在 Compose/ViewModel 直接调用迅雷 SDK。
2. **磁力两段式**：`addMagentTask` 只下载 `.torrent`；必须等元数据落盘后再 `addTorrentTask`。详见 `docs/PIT-001`。
3. **HI 兼容**：Android 13+ 上迅雷 SDK 的 `registerReceiver` 须补 `RECEIVER_EXPORTED`（`App.kt` 兼容层）。
4. **ABI 现实**：原生库仅 `armeabi-v7a`；纯 64 位设备走 `MockEngine` 兜底，不得假装可用。
5. **零广告/零 Google 服务/零境外远程配置**。
6. **本地优先**：演示与兜底播放使用 `LocalStreamServer` + `assets/demo.mp4`，禁止依赖境外 CDN。
7. **存储模式显式化**：`MEMORY`（纯内存边下边播）只能由内置内核承担，必须经 `TaskController` 单点路由；禁止在 UI 层直接假定模式（详见 `docs/adr/0002-storage-modes.md`）。

## 7. 层级结构（模块地图）

```
magnet-player/app/src/main/java/com/teaching/magnetplayer/
├── App.kt / AppContainer.kt     宿主入口（SDK 伪装 + 广播兼容）、手工 DI
├── engine/                      内核抽象、迅雷桥接、演示内核、本地流、伪装
├── data/                        Room v4（迁移 1→2→3→4）+ DataStore + Repository + TaskController
├── service/DownloadService.kt   前台 dataService（进度回写、空闲自停）
├── ui/                          Compose 界面 + MainViewModel + PlayerActivity
└── util/                        TorrentParser（bencode/磁力）、格式化
```

## 8. 停止条件

冲突 / 越权 / 证据不足 / 阅读预算用尽 / 同类失败连续 2 次 → 停下并报告，给出 2~3 个选项。

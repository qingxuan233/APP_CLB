# 重构与优化路线图（从"成品包"到"可维护产品"）

> **用途说明（2026-12 更新）**：本项目定位为**非商用、教学与科研**。下文的“合规/上架”条目仅作背景，技术演进部分仍然适用。

> 前提判断：当前交接物是**没有源码的混淆二进制包**，且核心能力（磁力解析/边下边播）绑定闭源迅雷 SDK（无 64 位、需鉴权、靠绕过后门运行）。
> 因此"优化"不是改旧包，而是**保留产品定义（界面/交互/数据模型），重建技术底座**。

---

## 1. 目标与不变量

**保留（产品资产）**
- 产品定位：磁力/种子 → 边下边播 → 本地播放器；下载管理、播放记录、目录选择、通知栏控制。
- 信息架构：首页（远程推荐 + 输入框）/ 下载管理 / 播放记录 / 种子详情 / 设置 / 关于。
- 数据语义：任务 = (torrentPath, infoHash, taskId, 状态, 进度) + 子文件；记录 = (magnetUrl, filePath, playTime)。

**改变（技术底座）**
| 维度 | 旧 | 新 |
|---|---|---|
| 语言/架构 | Java + 混淆 + Activity 直调 | Kotlin + MVVM + Repository + Hilt + Flow |
| 下载/串流内核 | 迅雷闭源 SDK（32 位、绕鉴权） | 见 §2 决策矩阵 |
| 播放器 | ijkplayer（停维） | Media3 ExoPlayer + FFmpeg/AV1 扩展 |
| 数据库 | greenDAO（升级即清库） | Room + 显式 Migration |
| WebView | AgentWeb 4.0.2 + jsoup 抓取 | 自研 Web 容器 / TWA + 官方内容 API |
| 更新 | GitHub raw update.xml + 安装 APK | Play In-App Update（或自有签名清单，禁安装） |
| 广告 | AdMob 硬编码 + 71 处调用 | UMP 同意 + 广告位服务端下发 + 频次上限 |
| 工程 | 无 | Gradle KTS + 版本目录 + CI + 单测 + Lint |

---

## 2. 内核决策矩阵（必须先拍板，决定后续 80% 工作量）

| 方案 | 说明 | 优点 | 风险/成本 | 适用判断 |
|---|---|---|---|---|
| **A. 自建服务端 + Range 流式** | App 只把 magnet 提交给自有后端（qBittorrent/transmission/libtorrent + HTTP Range），播放器拉 `http://backend/stream` | 客户端极简、64 位无关、可控可观测、可做版权/风控、弱机型也能播 | 需要服务器与带宽成本；需做 BT 元数据获取与转封装；并发/限流设计 | **推荐**：产品可控、长期可维护 |
| **B. 客户端内嵌 libtorrent (jlibtorrent)** | 纯客户端 P2P，本地 HTTP 服务 + ExoPlayer 拉流 | 无服务器成本、隐私好 | P2P 在移动网络下的 NAT/耗电/流量问题；版权与舆论风险；包体 + 15 MB | 私有化/自用场景 |
| **C. 取得迅雷 SDK 正式授权** | 按官方方式集成（含 64 位 issue 需厂商解决） | 行为与旧版一致、迁移最快 | 授权费/商务周期不确定；无 64 位仍可能卡死 | 仅当商务能拿到授权且提供 arm64 |

> 建议：**A 为主线**，B 作为离线/降级路径；C 仅在授权与 64 位可确认时作为过渡。

---

## 3. 分阶段计划（含验收标准）

### Phase 0（1 周）——冻结与取证
- 归档证据（已完成，见 `_analysis/`），冻结旧包不再发包。
- 产出：内核方案决策记录（ADR-001）、隐私与合规清单、旧用户数据迁移方案草案。
- 验收：三方评审签字确认内核方向；旧包风险项（allowBackup/REQUEST_INSTALL_PACKAGES/GetDataActivity 校验）处理完毕或明确弃用。

### Phase 1（2–3 周）——新工程骨架可跑通
- 单模块起步（`app`）+ Kotlin/Compose 或 ViewBinding（沿用现有 XML 主题可降低设计返工）。
- 打通三条最小链路：
  1. 输入 magnet → 后端解析元数据（文件列表/大小）→ 展示；
  2. 选择文件 → 后端流式 → ExoPlayer 播放（含本地缓存离线播放）；
  3. 任务落库（Room）、通知前台服务（`FOREGROUND_SERVICE_DATA_SYNC`）、下载管理/记录列表。
- 工程门禁：CI（assembleDebug + detekt/ktlint + 单测 + Lint）、Baseline Profile 初版、R8 开启 + mapping 归档。
- 验收：`./gradlew :app:assembleRelease` 产出 arm64+armv7 双 ABI APK；targetSdk 35；`lint` 0 error；核心链路手工回归通过。

### Phase 2（2 周）——数据迁移与体验对齐
- 旧 `magent.db` 迁移器（greenDAO 三表 → Room 两表 + 历史表），带幂等与失败回滚；
- 目录选择迁移 SAF（`ACTION_OPEN_DOCUMENT_TREE`）+ 下载落盘 MediaStore；
- UI 对齐旧版信息架构（首页/下载/记录/详情/设置），补齐空态/错误态文案（沿用 `app_strings_clean.txt` 的语义）。
- 验收：安装旧版 → 迁移 → 记录/任务数量一致；卸载重装数据不丢（导出/导入）。

### Phase 3（2 周）——商业化与合规
- AdMob UMP 同意流程（EEA/UK/CH），广告位服务端下发，频次上限（播放前 1 次 + 记录页 1 个原生）；
- 隐私政策/数据安全表单/SDK 清单；设备标识不再采集（移除 IMEI/MAC 依赖）；
- 更新改 Play In-App Update；移除 `REQUEST_INSTALL_PACKAGES`。
- 验收：Play 预审清单逐项通过；UMP 在 EEA 模拟环境弹窗正确。

### Phase 4（持续）——性能与体验优化
| 方向 | 具体措施 | 目标指标 |
|---|---|---|
| 启动 | Baseline Profile、延迟初始化（广告/SDK 延后）、启动广告异步不阻塞 | 冷启动 P50 < 1.5s |
| 播放 | ExoPlayer 预加载、缓冲阈值调优、软解/硬解策略、字幕/音轨切换、手势 | 首帧 < 800ms（本地） |
| 下载 | 断点续传、限速策略（`pref_key_max_download_speed` 语义保留）、队列并发上限、Wi-Fi-only | 失败率 < 1% |
| 体积 | R8 全量、资源收缩、ABI 拆分、动态特性 | 安装包 < 12 MB |
| 稳定性 | 崩溃/ANR 上报、关键路径埋点、弱网重试与超时 | 崩溃率 < 0.2%，ANR < 0.1% |

---

## 4. 旧→新映射表（迁移时照此逐项核对）

| 旧实现 | 证据 | 新实现 |
|---|---|---|
| `ui.SplashActivity` + 开屏广告 | manifest、广告位 `/1707885189` | `SplashScreen API` + 广告异步加载（带超时降级） |
| `ui.MainActivity` 拉 `magnet.html` + jsoup | 字符串常量 | 自有内容 API（JSON）+ Retrofit/Ktor；无 HTML 抓取 |
| `ui.GetDataActivity`（magnet scheme） | manifest intent-filter | `Activity` + 严格校验（scheme/host/xt 格式/长度）+ 用户确认 |
| `f.f` MHDManager + `XLTaskHelper` | SDK 调用边 22 次 | `DownloadRepository` + 后端 API 或 libtorrent 封装 |
| `MHTaskService`（无 type 前台服务） | manifest | `dataSync` 类型前台服务 + 通知权限 |
| `greendao` 三表 | 表结构字符串 | Room 两表（Task/File）+ History 表，带 Migration |
| `g.*` Presenter 列表态 | 中文文案 | ViewModel + UiState（Loading/Empty/Error/Content） |
| GiraffePlayer2 + IJK + soundtouch | 类/so | Media3 ExoPlayer（变速用 `PlaybackParameters`） |
| `MHVideoAdActivity` 插屏 | 广告位 `/6039025168` | 播放前单次插屏（频控）+ 可跳过 |
| AppUpdater + `update.xml` | 字符串常量 | Play In-App Update；自有渠道则签名校验清单（不自动安装） |
| `FileManagerDialogActivity` | 目录选择字符串 | SAF 目录选择器 |

---

## 5. 质量门禁（新工程硬性要求）

1. **构建**：`assembleRelease` 必须成功，ABI arm64+armv7，targetSdk 35，`minSdk 23`（或 21，视依赖）。
2. **静态检查**：detekt + Android Lint（`abortOnError`），禁止 `allowBackup=true`、禁止明文 HTTP。
3. **测试**：核心纯逻辑单测覆盖 ≥ 60%（磁力解析、迁移、限速、状态机）；关键 UI 冒烟（Paparazzi/Robolectric）。
4. **依赖治理**：Gradle 版本目录 + `dependencyUpdates` 定时扫描 + 许可证白名单。
5. **签名**：v2+v3，密钥托管（CI secret/HSM），证书指纹归档；**禁止**把 keystore 提交仓库。
6. **可观测**：Crashlytics/Sentry + mapping 自动上传 + 关键埋点。

---

## 6. 里程碑与工作量估算（1 人 + 兼职评审）

| 里程碑 | 内容 | 估算 |
|---|---|---|
| M0 | 方案决策 + 合规清单 + 证据归档 | 1 周（已完成 80%） |
| M1 | 新骨架 + 后端 PoC（解析 + Range 流） | 2 周 |
| M2 | 三条主链路端到端（输入→下载/流→播放→落库） | 3 周 |
| M3 | 数据迁移 + UI 对齐 + 通知/前台服务 | 2 周 |
| M4 | 广告/合规/更新/上架材料 | 2 周 |
| M5 | 性能与稳定性打磨 + 灰度 | 2 周 |
| 合计 | | **约 12 周**（并行度提高可压到 9 周） |

---

## 7. 立即要做的 5 件事（本周）

1. 拍板内核（A/B/C）+ 记录 ADR，避免"边做边变"。
2. 建空工程 + CI（先跑通 assembleDebug/Lint），把所有新代码放进去。
3. 后端 PoC：magnet → 元数据 → HTTP Range 流，用 ExoPlayer 播一个样例。
4. 起草隐私政策 + 数据安全表单 + SDK 清单（含移除 IMEI/MAC 的说明）。
5. 与迅雷方面确认授权与 arm64 支持；拿不到就按方案 A 推进，不再回头。

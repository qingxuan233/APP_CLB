# 风险、合规与技术债清单

> **用途说明（2026-12 更新）**：本项目定位为**非商用、教学与科研**。下文中“合规/上架”相关条目仅作背景知识保留；“技术脆弱性/可复现性/可观测性”相关条目仍然完全适用。


> 分级：**P0 = 阻断（不改就不能继续发布/维护）**，P1 = 高（影响稳定性或政策合规），P2 = 中（体验/工程效率），P3 = 低（清理项）。
> 每条均对应可复核的证据文件（`_analysis/report/*`）。

---

## A. 发布与平台阻断项（P0）

| # | 风险 | 证据 | 后果 | 处置 |
|---|---|---|---|---|
| A1 | **targetSdk = 28** | manifest `android:targetSdkVersion="28"` | Google Play 2025+ 要求 targetSdk ≥ 35（每年递增），该包**无法再上架/更新**；Android 14+ 的部分隐式 Intent、前台服务、精确闹钟行为受限 | 抬到 targetSdk 35，逐条适配（前台服务 type、通知权限、Photo Picker/SAF、`exported` 显式化） |
| A2 | **仅 armeabi-v7a（32 位）** | `lib/` 仅一个 ABI | Google Play 自 2019 起要求 64 位；**仅 64 位设备/部分 Android 14 机型无法安装或直接拒绝安装**；低端 32 位设备的性能/内存上限也被锁死 | 增加 `arm64-v8a`（迅雷 SDK 无 64 位版本 → 见 B1，等于必须换内核） |
| A3 | **迅雷 P2P SDK 授权与可用性** | `com.xunlei.downloadlib`、`XLAppKeyChecker`、硬编码 APP_KEY `bpIzNjAxNTs…^a2cec7^…` | 该 SDK 为闭源商业组件：① 无授权即使用存在法律风险；② 服务端/AppKey 一旦失效，磁力解析与边下边播**整体瘫痪**；③ 无 64 位版本 | 决策点：**取得正式授权** 或 **替换为开源/自建内核**（见路线图 §2） |
| A4 | **伪造 PackageManager 规避迅雷鉴权** | `com.laisi.magent.player.a`（= `android.content.pm.PackageManager` 子类，95 方法，字符串 `DelegateApplicationPack`、`getApplicationInfo()` 里拼 `com.xunlei.downloadprovider` + `com.xunlei.download.APP_KEY`） | 通过 hook 系统返回，让 SDK 认为宿主是"迅雷下载器"，绕过官方 AppKey 绑定校验。**违反 SDK 协议**，且极度脆弱：系统行为一变即崩溃 | 立即从技术方案中移除；如继续用该 SDK 必须走官方授权与正规初始化 |
| A5 | 隐私合规缺失（无隐私政策、无同意流程、采集设备标识） | SDK 符号 `setImei`/`setMac`/`setNotifyWifiBSSID`/`setUserId`；无 UMP/Consent 调用痕迹；AdMob 直连 | 违反《个人信息保护法》/Google Play 数据安全表单/EEA UMP 要求，**上架即被拒或下架** | 引入同意前置、隐私政策、数据安全表单、UMP SDK（EEA/UK/CH 场景）、SDK 清单披露 |

---

## B. 安全与隐私（P1）

| # | 风险 | 证据 | 影响 | 处置 |
|---|---|---|---|---|
| B1 | **GetDataActivity 隐式导出** | manifest：`<activity android:name="…GetDataActivity">` + `VIEW/magnet` intent-filter，**无 `android:exported`**（targetSdk<31 默认导出） | 任意应用可投递构造的 magnet/URL，触发生效下载、写入数据库、消耗流量；可被用于钓鱼/滥用 | 显式 `exported=true` 但**严格校验**：scheme 白名单、磁力语法校验、长度/字符限制、用户确认后落地 |
| B2 | `allowBackup=true` 且无备份规则 | manifest `android:allowBackup="true"` | `adb backup` 可导出 `magent.db`（下载/播放历史、磁力链接、目录路径） | `allowBackup=false` 或 `fullBackupContent` 白名单排除 DB |
| B3 | **运行时下载并加载第三方 `.so`** | GiraffePlayer2 `LazyLoadManager` + 字符串 `https://github.com/tcking/GiraffePlayerLazyLoadFiles/master/%s/%s/so.zip` | 供应链攻击面：远端被投毒即任意代码执行（当前仓库属第三方个人） | 改为 build 期打包原生库；禁止运行期 `.so` 加载 |
| B4 | **远程配置来自他人 GitHub raw 仓库** | `raw.githubusercontent.com/a348163124/commodity/master/magnet.html` / `update.xml` | ① 仓库所有者可改变 App 首页内容（含跳转链接）；② 账号丢失/删除 → 首页空白；③ 更新清单可诱导安装外部 APK（`REQUEST_INSTALL_PACKAGES` 权限在手） | ① 立即迁移到**自有可控域名**；② 响应加签名校验（Ed25519 + 内置公钥）；③ 移除 `REQUEST_INSTALL_PACKAGES`，更新跳 Play |
| B5 | 存储权限与整盘读写 | `READ/WRITE_EXTERNAL_STORAGE` + `FileManagerDialogActivity` 直接列 `/sdcard`、`..` 穿越 | Android 10+ 失效或受限；`..` 目录遍历在自研文件选择器里易出越界问题；Android 13+ 申请不到权限 → 下载不可用 | 迁移 SAF/MediaStore；目录选择用 `ACTION_OPEN_DOCUMENT_TREE` |
| B6 | 明文/低版本 TLS 策略 | 未声明 `android:usesCleartextTraffic`（targetSdk 28 默认允许明文） | 任意 http 链接可被中间人；AgentWeb 加载任意网页 | `usesCleartextTraffic=false` + networkSecurityConfig 白名单 |
| B7 | 广告位/AppKey 硬编码 | AdMob ID、迅雷 APP_KEY 均在 DEX 常量中 | 逆向即可盗用广告收益（点击欺诈归因风险）、盗用 SDK 凭据 | 迁移到服务端下发 + 客户端混淆不落盘；申请新的广告位 |
| B8 | 崩溃处理仅本地兜底，无上报 | `com.seven.common.crash`（"重启应用/关闭应用/错误详情"） | 线上问题不可观测；结合无 mapping → 等于**盲飞** | 接入 Crashlytics/Sentry，并保留 mapping 上传 |
| B9 | greenDAO 升级"drop all tables" | `DaoMaster$DevOpenHelper::onUpgrade` 字符串 `by dropping all tables` | 任何 schema 变更 = 用户下载任务与播放记录**全清空** | 迁移 Room + 显式 Migration 脚本 + 数据导出/导入 |

---

## C. 技术债（P2/P3）

| # | 债务 | 证据 | 影响 | 建议 |
|---|---|---|---|---|
| C1 | **无源码工程** | 交接物只有一个 `base.apk` | 任何改动只能 smali 补丁，不可持续 | 见路线图：直接重建 |
| C2 | **混淆且无 mapping** | 类名 `็็็็…`、三方包压成 `a.b.h`；无 `mapping.txt` | 崩溃栈不可读，无法定位；无法做代码审计 | 新工程启用 R8 + 保留 mapping + 上传符号 |
| C3 | 单 dex 40k 方法、依赖未收敛 | 40526 方法；AndroidX 与 support 库**并存** | 启动期类加载开销、体积膨胀、冲突隐患 | 全面 AndroidX 化、R8 全量 shrink、Baseline Profile |
| C4 | 无架构分层 | Activity 直接调 SDK/DB；仅 `g.*` 有 Presenter | 可测试性≈0，改动回归成本高 | MVVM + Repository + Hilt + 单向数据流 |
| C5 | 资源异常（无 `res/values`、死配置 `root-path`、残留扫码文案） | `zip_inventory.json`、`file_paths.xml`、`res_strings.json` | 资源维护困难；死配置是审计噪声 | 新工程重写资源 |
| C6 | 本地化质量差 | zh/zh-rCN/zh-rHK/zh-rTW + 中英混排 | 品牌感与上架审核体验 | 统一文案规范与翻译流程 |
| C7 | 无测试、无 CI、无版本策略 | 交接物无任何工程文件 | 每次发布靠手工 | 建 CI（构建/静态检查/单测/Lint/Dependency-Review） |
| C8 | 旧版本引用的过时库 | ijkplayer（已停维）、AgentWeb 4.0.2、support 库、旧 AdMob | 安全公告、兼容性、政策风险 | 换代：Media3/ExoPlayer、WebView + Trusted Web Activity、最新 Ads SDK |
| C9 | 广告密度过高（播放页 71 处调用） | `app_sdk_edges.txt`：`NewMagentPlayerActivity -> gms/ads(71)` | 体验与留存受损，易触"干扰性广告"政策 | 广告策略重排：仅开屏 + 播放前一次 + 记录页原生 |
| C10 | 死代码/残留 | GiraffePlayer PlayerActivity 与自有播放页并存；Amazon/F-Droid 更新源残留 | 维护困惑 | 重建时明确唯一播放路径 |

---

## D. 法律与商业风险（需法务/商务确认，非技术可解）

1. **迅雷 SDK 授权**：闭源商业组件 + 逆向绕鉴权，属于典型的"不可持续依赖"。继续使用需签授权、按官方集成方式接入；否则替换内核。
2. **内容合规**：磁力/BT 类应用在部分分发渠道（含国内应用商店）属敏感品类，需评估分发策略；Google Play 对"未经授权的内容分发"有政策风险。
3. **广告归因**：若沿用旧 AdMob 账号与广告位，收益主体与账号所有权需重新确认（旧账号可能不在你控制下）。
4. **数据迁移**：旧用户数据（`magent.db`）归属与迁移同意，需要在隐私政策中说明。

---

## E. 处置优先级（建议立即执行）

1. 冻结"继续改 smali"的方案，确认重建路线与内核方向（见 A2/A3/A4 与路线图 §2）。
2. 关掉 `allowBackup`、移除 `REQUEST_INSTALL_PACKAGES`、对 GetDataActivity 加输入校验（若旧包仍在流通）。
3. 把远程配置从 GitHub raw 迁到自有域名（或先做双源兜底 + 签名校验）。
4. 获取/确认迅雷 SDK 授权状态；同步启动替代内核技术验证（PoC 2 周）。
5. 建立新工程 + CI + 签名密钥托管，作为唯一下一步交付载体。

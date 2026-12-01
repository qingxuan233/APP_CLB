# 磁力播 Magnet Player v1.7.0 —— APK 静态解构报告

> 对象：`base.apk`（11.15 MB，2021 年代签名，应用已停维后交接）
> 方法：ZIP 清单 + 二进制 AXML 解码 + resources.arsc 解析 + DEX 结构/字符串/调用边分析 + 原生库符号扫描 + 签名/完整性校验
> 证据目录：`_analysis/report/`（原始 JSON/TXT 均保留，可复核）

---

## 1. 基本信息

| 项 | 值 | 证据 |
|---|---|---|
| 包名 | `com.laisi.magent.player` | AndroidManifest.xml |
| 应用名 | 磁力播（Magnet Player） | `res_strings.json` 资源 2131755068；Google Play 页面 sites.google.com/view/magnet-player |
| 版本 | 1.7.0 / versionCode 26 | manifest |
| minSdk / targetSdk / compileSdk | 21 / **28** / 28（platformBuildVersion 28, Android 9） | manifest |
| ABI | **仅 armeabi-v7a（32 位）**，无 arm64-v8a/x86 | `zip_inventory.json`、`lib/` |
| 入口 | `ui.SplashActivity` | manifest |
| 签名 | v1(FLOWER.RSA) + v2；**无 v3** | androguard 签名校验 |
| 证书 | 自签 CN=Flower，serial 103723672，SHA-256 `52e8f5b4b4352d02e4c95975923c58343c27e32176436436f47c26c188af6b92`，有效期 2021-12-18 ~ 2046-12-12 | `probe_signature.py` 输出 |
| DEX 完整性 | header checksum 与 SHA-1 均与内容一致 → 编译后未被改包 | `probe_dex.py`：stored/calc 均 `0xdf72c74d`、SHA1 均 `9931bbcb…` |
| 保护 | 应用自有类被**字符集混淆**（类名由 U+0E00–0E7F 泰文字符、U+07xx 等组合而成），无 mapping.txt 残留 | `classes_all.txt`、`app_tree.txt` |

**关键结论**：这是一份"能跑但不可维护"的成品包——代码只剩二进制 DEX + 混淆名，没有源码工程、没有 mapping、没有 CI。交接后要"解构并推进"，本质是**重建**，而不是继续在 smali 上打补丁。

---

## 2. 体积构成（解压后 26.0 MB）

| 分类 | 条目 | 压缩字节 | 说明 |
|---|---|---|---|
| `classes.dex` | 1 | 2.48 MB | 解压 10.29 MB，dex035，单 dex |
| `lib/armeabi-v7a` | 6 | 7.33 MB | 迅雷 SDK + IJK |
| `res/*.png` | 381 | 0.25 MB | 多密度位图 |
| `res/*.xml` | 389 | 0.15 MB | 布局/动画/颜色 |
| `resources.arsc` | 1 | 0.33 MB | 27631 字符串池 |
| `assets` | 8 | 0.36 MB | 字体、拼音/中文映射表（`pinyin.properties`/`chinese.properties`，搜索用） |
| `META-INF` | 42 | 0.07 MB | 签名 + jsoup/AndroidX 版本元数据 |

原生库明细：

| 库 | 解压尺寸 | 归属 |
|---|---|---|
| `libijkffmpeg.so` | 8.05 MB | Bilibili ijkplayer FFmpeg 内核 |
| `libxl_thunder_sdk.so` | 4.11 MB | 迅雷 P2P 下载 SDK 主体 |
| `libxluagc.so` | 0.72 MB | 迅雷配套（AppKey/统计/网络辅助） |
| `libxl_stat.so` | 0.48 MB | 迅雷统计上报 |
| `libijkplayer.so` | 0.25 MB | IJK 播放器 JNI |
| `libijksdl.so` | 0.21 MB | IJK SDL 音视频输出 |

---

## 3. Manifest 全解（`_analysis/report/AndroidManifest.xml`）

### 3.1 权限（8 个）
`INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE`、`FOREGROUND_SERVICE`、
`READ_EXTERNAL_STORAGE`、`WRITE_EXTERNAL_STORAGE`、`REQUEST_INSTALL_PACKAGES`、`WAKE_LOCK`

要点：
- 存储权限是老式"整盘读写"模型，Android 10+ 分区存储、Android 13+ 该权限基本失效；
- `REQUEST_INSTALL_PACKAGES` 只为内置 AppUpdater 安装更新用，**Play 政策灰区**；
- 缺 `FOREGROUND_SERVICE_DATA_SYNC` 类型（Android 14 起前台服务必须声明 type）；
- 无 `POST_NOTIFICATIONS`（Android 13+ 通知需运行时申请）。

### 3.2 组件（19 Activity / 2 Service / 2 Receiver / 2 Provider）

| 组件 | 类型 | 关键属性 | 说明 |
|---|---|---|---|
| `ui.SplashActivity` | Activity | LAUNCHER | 启动、权限申请、开屏广告 |
| `ui.MainActivity` | Activity | portrait | 首页：磁力输入 + 远程推荐页 + 更新检查 |
| `ui.GetDataActivity` | Activity | **magnet scheme 的 VIEW 入口（隐式 exported）** | 外部磁力链接落地页 |
| `ui.NewMagentPlayerActivity` | Activity | configChanges | 播放页（广告最多） |
| `ui.MHDHomeActivity` / `MHDCreateActivity` / `MHDListActivity` / `MHDFileDetailsActivity` | Activity | | 下载中心 / 新建任务 / 列表 / 文件详情 |
| `ui.MHActivity` / `MagentFileActivity` | Activity | | 播放记录 / 种子详情 |
| `ui.MHVideoAdActivity` | Activity | | 插屏广告页（"正在加载广告…"） |
| `ui.MHWebActivity` | Activity | | AgentWeb 内嵌页（默认 miku.tools） |
| `ui.SettingActivity` / `ui.AboutActivity` | Activity | | 设置 / 关于+升级入口 |
| `dialogs.filemanager.FileManagerDialogActivity` | Activity | | 目录选择器（"选择文件夹/新建文件夹"） |
| `tcking.github.com.giraffeplayer2.PlayerActivity` | Activity | landscape | GiraffePlayer2 自带播放页 |
| `com.seven.common.crash.DefaultErrorActivity` | Activity | process `:error_activity` | 崩溃兜底页 |
| `pub.devrel.easypermissions.AppSettingsDialogHolderActivity` | Activity | exported=false | 权限设置引导 |
| `com.just.agentweb.ActionActivity` | Activity | exported=false | AgentWeb 文件选择器 |
| `service.MHTaskService` | Service | 无 type | 下载任务前台服务（通知通道 `FOREGROUND_NOTIFY_CHAN`） |
| `tcking...LazyLoadManager` | Service | | GiraffePlayer 运行时下载 `.so` |
| `receivers.NotificationReceiver` | Receiver | exported=false | 通知栏暂停/继续 |
| `com.download.library.NotificationCancelReceiver` | Receiver | exported=false | AgentWeb 下载取消 |
| `AgentWebFileProvider` / `DownloadFileProvider` | Provider | 均 exported=false | 路径分别指向 `external-cache/agentweb-cache`、`cache/download/public` |

风险点（详见风险清单）：
- **GetDataActivity 通过 intent-filter 隐式导出**（未写 `android:exported`，targetSdk<31 时默认 true），任何应用可向其投递任意 magnet/URL；
- `allowBackup="true"`，且无 `fullBackupContent` 限制 → `adb backup` 可拖走 greenDAO 数据库（下载/播放记录）；
- `supportsRtl` 与 `appComponentFactory=CoreComponentFactory`（support 库残留，未完全 AndroidX 化）。

### 3.3 残留/异常资源
- `res/xml/file_paths.xml` 定义了 `<root-path path="">`（整盘暴露），但**未被任何 Provider 引用**（0x7f130001 无引用方）→ 死配置，建议删除；
- 资源里存在扫码文案（"将条码放入框内，即可自动扫描"），但类清单中**未发现扫码实现** → 已移除功能的残留资源；
- APK 内**没有任何 `res/values/` 条目**（字符串/样式全在 `resources.arsc`），与常规 AAPT2 产物不同，属打包/裁剪工具处理后的形态，会显著增加资源维护难度。

---

## 4. DEX 与代码构成

| 指标 | 数值 |
|---|---|
| dex 数量 | 1（未 dex 拆分、未 multiDex） |
| 类总数 | 7079 |
| 方法总数 | 40526 |
| 指令总数 | 1,178,574 |
| 字符串常量 | 27631 |
| URL 常量 | 33 条 / 16 个域名（`dex_summary.json`） |

主要包分布（前 12）：

| 包 | 类数 | 归属 |
|---|---|---|
| `com.google.android` | 3481 | GMS + AdMob + Play Services |
| `android.support.v7` / `v4` / `design` | 491 / 344 / 265 | 老 support 库（与 AndroidX 并存，jetifier 混合） |
| `com.laisi.magent` | **174** | **应用自有代码** |
| `com.just.agentweb` | 147 | AgentWeb 4.0.2 |
| `a.b.h`、`e.b.d`、`c.a.e`、`b.c.b` 等单字母包 | 136/120/104/93… | 被 ProGuard 折叠的三方库（GiraffePlayer、greendao、okhttp 内部等） |
| `com.chanven.lib` | 81 | CommonPullToRefresh |
| `tv.danmaku.ijk` | 78 | ijkplayer |
| `com.seven.common` | 75 | 作者自定义通用库（behavior/recycler/crash） |
| `com.xunlei.downloadlib` | 73 | 迅雷 P2P SDK |
| `tcking.github.com` | 66 | GiraffePlayer2 |

**混淆特征**：三方库被压成 `a.b.h` 形态，应用自有类名主干（`com.laisi.magent.player.ui.*`）保留，但大量内部类被替换为"魔鬼字符"（U+0E00 区段的泰文附着符 + U+07xx 无字符组合），属于**商业混淆器**手法而非标准 ProGuard。后果：
1. 崩溃堆栈可读性≈0，且**无 mapping.txt** → 线上问题基本无法定位；
2. 任何二进制补丁（改 targetSdk/改域名）都可能触发校验或运行期异常；
3. 第三方依赖的版本、行为无法从源码树确认，只能靠字符串/符号反推。

---

## 5. 应用自有代码结构（18 个包 / 174 类，见 `app_tree.txt`）

```
com.laisi.magent.player
├── MPApp                      Application：初始化广告(ca-app-pub-…~2949896239)、迅雷 SDK
├── a                         伪装 PackageManager（95 方法，见 6.1，关键风险点）
├── a.*                       列表/适配器（RecyclerView Adapter、下拉选择器 BaseAdapter）
├── b.*                       通用 Material 对话框封装（title/message/3 按钮）
├── bean.*                    MHDEntity / MHDFileEntity / MHEntity / TorrentFileInfoWrapper
├── c.*                       若干轻量工具
├── d.*                       下载配置/进度格式化（"KiB/s"、"config"）
├── dialogs.filemanager.*     文件管理器对话框（含 BroadcastReceiver 监听 MEDIA_MOUNTED）
├── f.*                       MHDManager（下载管理）、DAO 封装（magent.db）
├── g.*                       列表页 Presenter/Controller（加载态："加载失败/暂无下载/暂无播放记录"）
├── greendao.*                DaoMaster/DaoSession/三套 DAO（schema version 3）
├── h.* / i.*                 Activity 基类与播放控制
├── j.*                       媒体工具（时长格式化、扩展名白名单、外部存储路径）
├── receivers.*               通知栏动作
├── service.MHTaskService     前台下载服务
├── ui.*                      19 个 Activity + 若干 WebView 回调（WebViewClient/DownloadListener/AbsAgentWebSettings）
└── view.*                    自定义视图（广告容器等）
```

分层状况：**无统一架构**。Activity 直接持有 Manager/SDK 调用，Presenter 仅存在于 `g.*` 的列表页；无依赖注入、无协程/Rx 调度统一入口、无 Repository 抽象。

---

## 6. 三方 SDK 清单（含版本证据）

| 领域 | 组件 | 版本/证据 | 用途 |
|---|---|---|---|
| P2P 下载内核 | 迅雷下载 SDK：`com.xunlei.downloadlib` + `libxl_thunder_sdk.so`/`libxluagc.so`/`libxl_stat.so` | 73 类；JNI 符号 `createBtMagnetTask`/`createBtTask`/`getBtSubTaskStatus`/`selectBtSubTask`/`getLocalUrl`/`setImei`/`setMac` | 磁力/BT 边下边播（`getLocalUrl` 提供本地流地址） |
| 播放器内核 | ijkplayer（`tv.danmaku.ijk.media.player` + `libijkffmpeg`） | 78 类 + 8 MB FFmpeg 库 | 视频解码播放 |
| 播放器封装 | GiraffePlayer2（`tcking.github.com.giraffeplayer2`） | 66 类；含 `PlayerActivity`、`LazyLoadManager`；运行时从 `github.com/tcking/GiraffePlayerLazyLoadFiles` 下载 `so.zip` | 播放 UI + **运行时下载原生库** |
| WebView 容器 | AgentWeb | 字符串 `agentweb/4.0.2` | 首页远程内容、内嵌网页 |
| 下载库 | AgentWeb-Download（`com.download.library`） | 33 类 | 网页内文件下载 |
| ORM | greenDAO | `DaoMaster/DaoSession`、schema 3、表 `MHDENTITY`/`MHDFILE_ENTITY`/`MHENTITY` | 本地数据库 `magent.db` |
| 更新 | AppUpdater（javiersantos） | 字符串 `AppUpdater`、`update.xml`、`market://`、Amazon/F-Droid 地址残留 | 从 GitHub raw 的 `update.xml` 检查更新 |
| 广告 | Google AdMob（Mobile Ads SDK） | App ID `ca-app-pub-5574747497700539~2949896239`；广告位 `/8767354181`、`/6039025168`、`/8812416756`、`/1707885189` | 开屏/原生/插屏，播放页 71 处广告调用 |
| 权限 | EasyPermissions | `pub.devrel.easypermissions` | 运行时权限 |
| 崩溃 | CustomActivityOnCrash（`com.seven.common.crash`） | "重启应用/关闭应用/错误详情" | 本地兜底，无上报后端 |
| 其他 | OkHttp3、RxJava、jsoup、ButterKnife、MaterialDialogs、SwipeBackLayout、CommonPullToRefresh、WeaveyLoadingDialog、MaterialProgressBar、takisoft PreferenceFix、BubbleView | `classes_all.txt` + `META-INF/*.version` + 各库特性字符串 | 网络/HTML 解析/UI 辅助 |

---

## 7. 数据模型（greenDAO，数据库 `magent.db`，schema v3）

**MHDENTITY（下载任务）**
`id`、`torrentPath`、`infoHash`、`fileName`、`saveFolder`、`taskId`、`status`、`downloadSize`、`fileSize`、`downloadSpeed`、`lastDownloadSpeed`、`speed`、`finishTime`
索引：`IDX_MHDENTITY_TASK_ID`

**MHDFILE_ENTITY（任务内子文件）**
`id`、`fileName`、`fileIndex`、`mId`、`status`、`downloadSize`、`fileSize`、`speed`、`finishTime`

**MHENTITY（播放记录）**
`id`、`name`、`magentUrl`、`torrentPath`、`filePath`、`size`、`index`、`time`、`playTime`、`totalTime`
唯一索引：`IDX_MHENTITY_TORRENT_PATH_INDEX (TORRENT_PATH, INDEX)`

> 升级策略是 `DevOpenHelper` 默认的"**drop all tables**"（`Upgrading schema from version X to Y by dropping all tables`）——任何 schema 变更都会清空用户下载与播放记录。迁移到新架构时必须实现真正的迁移脚本。

---

## 8. 关键业务流程（由调用边 + 字符串常量还原，见 `app_sdk_edges.txt`、`app_strings_clean.txt`）

### 8.1 冷启动
`SplashActivity`（权限 `WRITE_EXTERNAL_STORAGE` → EasyPermissions 拒绝提示"您拒绝了「%s」所需要的相关权限!"）
→ 开屏广告（`ca-app-pub-…/1707885189`）
→ `MainActivity`

### 8.2 首页与远程内容
`MainActivity` → OkHttp 拉取 **`https://raw.githubusercontent.com/a348163124/commodity/master/magnet.html?time=<ts>`** → jsoup 解析 → RecyclerView 呈现；
同时拉取 **`…/update.xml?time=<ts>`** 走 AppUpdater 检查版本（"发现新版本"）；
右上角菜单：`torrent`（选种子）、`config`（设置）、"你可以复制磁力链接，回到此页面会自动解析"。

### 8.3 磁力链接进入（两条路径）
1. 外部 `magnet:?xt=…` → `GetDataActivity`（隐式导出）→ `extra_url` → 首页/播放页；
2. 剪贴板轮询 → 复制磁力后回到首页自动解析。

### 8.4 新建下载
`MHDCreateActivity`（"新建下载"）：选择 `.torrent`（`extra_torrent_path`）或粘贴链接 → 校验"已选文件大小 %1$s，torrent 文件总大小 %2$s"
→ `MHDManager`（`f.f`）→ 迅雷 SDK：`createBtMagnetTask`/`createBtTask` + `XLTaskHelper`
→ 表 `MHDENTITY` 落库 → 前台服务 `MHTaskService` 轮询进度（通知通道、暂停/继续广播）
→ `MHDListActivity`（"下载管理"：正在连接/下载中/已完成/下载失败/已暂停）、`MHDFileDetailsActivity`（文件详情）
→ 落盘目录由 `FileManagerDialogActivity`（"选择文件夹/新建文件夹/内部存储"）选择。

### 8.5 播放（核心链路）
`NewMagentPlayerActivity`（36 方法）：
- 入参 `extra_url`/`extra_mhid`/`extra_file_path`/`extra_file_index`/`extra_mhdownload_id`/`extra_stop_and_delete`
- 优先 `file://` 本地文件；否则 `XLLoader.getLocalUrl`（迅雷边下边播本地 HTTP 地址）
- 网络/流量确认："网络连接不可用，无法播放"、"你正在使用移动数据，继续播放会消耗流量"
- 播放器 GiraffePlayer2 + IJK，含 `soundtouch`（音频变速/变调）
- 广告：原生广告（`AdLoader`，"AdLoader native load failed"）+ 插屏 `MHVideoAdActivity`（`/6039025168`），播放页广告调用 **71 处**
- 返回拦截："是否保留下载任务及文件？ 保留 / 删除"
- 外部播放器兜底：`video/*` 的 `ACTION_VIEW`

### 8.6 记录与设置
`MHActivity`（"播放记录"，按天分组，可"清空"，确认"是否删除全部播放记录？"）
`SettingActivity`（key：`pref_key_download_show_notification`、`pref_key_filemanager_last_dir`、`pref_key_max_download_speed`、`pref_key_save_torrents_in`、`pref_key_theme`）

### 8.7 商业化
Pro 版引流：`market://details?id=com.laisi.magent.player.pro`、Play 页面链接、"您没安装应用市场，连浏览器也没有"；
官网入口 `https://sites.google.com/view/magnet-player`；
内置网页 `https://miku.tools/`。

---

## 9. 硬编码网络地址（全部证据见 `app_strings_clean.txt`）

| 地址 | 用途 | 风险 |
|---|---|---|
| `https://raw.githubusercontent.com/a348163124/commodity/master/magnet.html?time=` | 首页推荐内容（HTTP 内容即 UI 数据源） | 由**他人 GitHub 账号**内容决定；仓库改名/删除即首页空窗；无签名校验 |
| `https://raw.githubusercontent.com/a348163124/commodity/master/update.xml?time=` | 版本更新清单 | 同上，可被诱导跳转外部安装包（`REQUEST_INSTALL_PACKAGES`） |
| `https://github.com/tcking/GiraffePlayerLazyLoadFiles/master/%s/%s/so.zip` | 运行时下载原生库 | **运行期加载第三方 `.so`**，完整性未校验 |
| `https://sites.google.com/view/magnet-player` | 官网 | — |
| `https://miku.tools/` | 内嵌网页默认页 | 第三方站点 |
| `https://play.google.com/store/apps/details?id=…pro` / `market://` | Pro 引流 | — |
| Google AdMob 端点 | 广告 | — |

> 迅雷 SDK 自身还会连接其 P2P tracker/云端（域名未在 DEX 明文出现，位于 `libxl_thunder_sdk.so` 内部），**离线可用性完全依赖迅雷服务端**。

---

## 10. 资源与本地化

- 字符串配置：`DEFAULT`、`zh`、`zh-rCN`、`zh-rHK`、`zh-rTW`；
- 应用自有字符串约 156 条（资源 ID 段 `0x7F10xxxx`），其余为三方库文案；
- 中文文案口语化、中英混杂（如 "Wi-Fi disconnected. Continue the download via mobile data network?" 与中文并列）；
- 字体资产：`robotoregular.ttf`、`fontawesome.ttf`；
- 搜索用 `pinyin/chinese/mutil_pinyin.properties`（拼音检索磁力名称）。

---

## 11. 原生库能力面（`native_strings.txt`）

`libxl_thunder_sdk.so` 导出（节选）：`XLLoader_init/unInit`、`createP2spTask`、`createBtTask`、`createBtMagnetTask`、`getBtSubTaskStatus`、`selectBtSubTask`/`deselectBtSubTask`、`addServerResource`/`addPeerResource`、`requeryIndex`、`getLocalUrl`、`getDownloadLibVersion`、`setImei`/`setMac`/`setUserId`/`setNotifyWifiBSSID`/`setMiUiVersion`、`setStatReportSwitch`、`enterPrefetchMode`。

含义：
1. 下载/串流能力来自迅雷私有实现，**不可替换为公开库**而不改产品形态；
2. SDK 具备**设备标识采集**能力（IMEI/MAC/BSSID），实际是否上报需动态验证，但**必须按隐私合规假设它会上报**；
3. `requeryIndex`/`addPeerResource` 表明存在**云端索引/资源注入**通道，离线/服务端停服即功能失效。

---

## 12. 取证与复现

```powershell
# 1) 包结构与资源
python _analysis/scripts/stage1_zip.py          # ZIP 清单 + 解包
python _analysis/scripts/stage2_manifest.py     # androguard manifest 汇总
python _analysis/scripts/stage4_axml.py         # 二进制 AXML 解码
python _analysis/scripts/stage8_resxml.py       # res/xml + layout 解码
python _analysis/scripts/stage10_resstrings.py  # resources.arsc 字符串表
# 2) 代码面
python _analysis/scripts/stage3_dex.py          # DEX 统计/字符串/URL
python _analysis/scripts/stage5_classes.py      # 全类清单 + 应用包明细
python _analysis/scripts/stage6_outline.py      # 可读类轮廓
python _analysis/scripts/stage11b_refs.py       # 应用包字符串常量 + SDK 调用边
python _analysis/scripts/clean_refs.py          # 过滤混淆噪声
# 3) 完整性/原生库
python _analysis/scripts/probe_signature.py
python _analysis/scripts/probe_dex.py
python _analysis/scripts/probe_native.py
```

> 备注：jadx 1.5.7 对这份混淆 DEX 反编译**在 `--deobf` 与普通模式下均长时间不收敛**（CPU 持续低位、无输出产物），故本报告采用 DEX 级证据链（指令字符串 + 调用边 + 资源 + 符号）而非 Java 源码。这也侧面印证了该包的不可维护性：连反编译器都难以还原。

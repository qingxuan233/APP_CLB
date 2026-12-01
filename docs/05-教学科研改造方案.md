# 教学科研改造方案（可复现实验手册）

> 定位：**非商用**，仅用于教学与科研。合规项不在本轮范围，但"可复现、可解释、可测量"是本轮的硬要求。
> 两份基线：**A. 原包改写线**（保留全部原始行为，用于逆向教学）；**B. 新工程线**（现代化重构，用于工程教学与后续研究）。

---

## 1. 环境准备（本机已验证可用）

| 组件 | 版本 | 位置 | 用途 |
|---|---|---|---|
| JDK | 21.0.12 (Microsoft) | `D:\Program Files\Microsoft\jdk-21.0.12.8-hotspot` | Gradle / apktool / javap |
| Android SDK | platform 35 + build-tools 35.0.0 + platform-tools 37 | `_build/sdk` | 编译与签名 |
| Gradle | 8.9 | `_build/gradle/gradle-8.9` | 构建新工程 |
| apktool | 3.0.3 | `_analysis/tools/apktool.jar` | 反编译/重建 |
| uber-apk-signer | 1.3.0 | `_analysis/tools/uber-apk-signer.jar` | 重签名 |
| androguard | 4.1.4 | 随附 Python 环境 | 静态解析 |
| jadx | 1.5.7 | `_analysis/tools/jadx`（反编译对本包不收敛，仅备查） | Java 源码（失败） |

> 网络受限时可走代理镜像：GitHub 资源用 `https://ghfast.top/<原始URL>`；Maven 与 Google SDK 直连可用。

---

## 2. 基线 A：原包改写线（保留原始行为）

**产物**：`_rebuild/app_src/`（apktool 解码后的完整 smali + 资源工程）与 `_rebuild/dist/teaching-patched-aligned-signed.apk`（已签名的教学补丁包）。

```powershell
# 解码
java -jar _analysis/tools/apktool.jar d base.apk -o _rebuild/app_src -f
# 修改：见下节"教学补丁集"
# 重建
java -jar _analysis/tools/apktool.jar b _rebuild/app_src -o _rebuild/dist/teaching-patched.apk
# 签名（自建教学密钥，避免污染原签名）
java -jar _analysis/tools/uber-apk-signer.jar --apks _rebuild/dist/teaching-patched.apk \
  --ks _build/teaching.keystore --ksAlias teaching --ksPass teaching123 --ksKeyPass teaching123 --allowResign
```

### 2.1 教学补丁集（已落地）

| 补丁 | 目的 | 位置 |
|---|---|---|
| `android:debuggable="true"` | 允许 `run-as`、方法追踪、`adb exec-out run-as` 读取私有数据 | AndroidManifest |
| `android:usesCleartextTraffic="true"` | 显式声明明文（原 targetSdk28 默认允许，显式化便于讲解） | AndroidManifest |
| `android:networkSecurityConfig="@xml/network_security_config"` | 信任 user CA：mitmproxy/Charles 可解密 SDK 流量 | `res/xml/network_security_config.xml` |
| `GetDataActivity` 显式 `android:exported="true"` | 明确导出语义（同时便于用 `am start` 注入磁力链接做实验） | AndroidManifest |

> 重建结果：`teaching-patched-aligned-signed.apk`（10.68 MiB），zipalign 通过，签名 v1+v2+v3 均校验通过（CN=Teaching Lab，SHA-256 `718475dd…`）。
> 注意：与原包签名不同，**安装前需卸载原版**（同包名 `com.laisi.magent.player`）。

### 2.2 可直接演示的实验

1. **AXML/ARSC 解析**：用 `_rebuild/app_src/res/values/strings.xml`（apktool 由 arsc 重建）对照 `_analysis/report/res_strings.json` 讲解"资源表 → XML"的还原。
2. **混淆还原**：对比 `_analysis/report/app_tree.txt`（Unicode 类名）与 `_rebuild/app_src/smali/com/laisi/magent/player/**`（apktool 以 `#` 转义文件名），讲解混淆器手法。
3. **AppKey 伪装链路**：阅读 `smali/com/laisi/magent/player/a.smali::getApplicationInfo` 与 `MPApp.smali::getPackageManager/getPackageName`，再用 `B. 新工程` 中的 Kotlin 等价实现对照（`SdkSpoof` + `DelegatingPackageManager`）。
4. **Intent 注入**：`adb shell am start -a android.intent.action.VIEW -d 'magnet:?xt=urn:btih:<hash>'` 观察 GetDataActivity 行为。
5. **存储数据观察**：`adb shell run-as com.laisi.magent.player ls databases` 查看 greenDAO `magent.db`。

---

## 3. 基线 B：新工程线（现代化重构）

**产物**：`magnet-player/`（Kotlin + Compose + Media3 + Room，Gradle KTS + 版本目录）。

### 3.1 结构

```
magnet-player/
├── settings.gradle.kts / build.gradle.kts / gradle.properties
├── gradle/libs.versions.toml
└── app/
    ├── build.gradle.kts
    ├── src/main/AndroidManifest.xml
    ├── src/main/assets/xunlei-sdk.dex        # 原 classes.dex（SDK 以预编译 dex 复用）
    ├── src/main/jniLibs/armeabi-v7a/*.so     # 3 个迅雷原生库
    └── src/main/java/com/teaching/magnetplayer/
        ├── App.kt                            # 复刻 MPApp 的 PackageManager/包名伪装
        ├── AppContainer.kt
        ├── engine/
        │   ├── TorrentEngine.kt              # 内核抽象（可替换）
        │   ├── XunleiEngine.kt               # 反射桥接 XLTaskHelper
        │   ├── MockEngine.kt                 # x86/无库环境的演示内核
        │   ├── SdkSpoof.kt                   # AppKey 伪装（教学复刻）
        │   └── DelegatingPackageManager.java # 由 javap 自动生成的 94 方法委托骨架
        ├── data/                             # Room：tasks / history + TaskRepository + TaskController
        ├── service/DownloadService.kt        # 前台服务（dataSync），1s 轮询进度
        ├── ui/                               # Compose 首页/任务/记录/设置 + PlayerActivity(ExoPlayer)
        └── util/                             # 磁力解析、单位格式化
```

### 3.2 设计要点（对应旧版问题）

| 旧版问题 | 新工程做法 |
|---|---|
| Activity 直调 SDK | `TorrentEngine` 抽象，UI→Controller→Engine 单向依赖 |
| greenDAO 升级清库 | Room + `fallbackToDestructiveMigration`（教学版可接受，正式版应写 Migration） |
| ijkplayer 停维 | Media3 ExoPlayer，支持 SDK 返回的本地 HTTP 流（`XLLoader.getLocalUrl`） |
| 无前台服务类型 | `foregroundServiceType="dataSync"` + `FOREGROUND_SERVICE_DATA_SYNC` 权限 |
| 32 位库导致装不上 | 提供 `MockEngine` 演示模式：任何设备都能跑通 UI/状态机/播放链路 |
| SDK 无法编译引用 | 预编译 dex + 反射，SDK 与宿主零编译耦合；接口集中在 `XunleiEngine` |

### 3.3 实验增强（建议后续加）

1. **进度指标导出**：`XLTaskInfo` 里已有 `mP2PSpeed/mP2SSpeed/mOriginSpeed/mAdditionalResDCDNSpeed` 等字段——把它们读出来落库/导出 CSV，即可做"P2P 与源站带宽占比"的量化研究。
2. **调用计数**：在 `XunleiEngine.invoke()` 加计数器与耗时，统计 SDK 各方法调用频率与时延。
3. **流量抓取**：配合第 2 节的 user CA 信任，在 mitmproxy 上观察 SDK 的 tracker/DCDN 交互。
4. **状态机验证**：用 MockEngine 注入"成功/失败/暂停"场景，对 UI 状态做自动化测试。

---

## 4. 硬约束（必须写进实验说明）

1. **只有 armeabi-v7a**：x86/x86_64 模拟器无法运行迅雷内核（会退回 MockEngine）；Android 14+ 纯 64 位设备同样装不上。
2. **班级环境**：建议统一用支持 32 位的真机，或 arm64 镜像（32 位兼容）+ 关闭 "64 位 only" 的设备。
3. **网络实验边界**：只抓取实验室自有流量；不要把 SDK 的鉴权/资源接口用于对外服务。
4. **可复现**：所有补丁与生成脚本在 `_analysis/scripts/`，硬件/版本记录在本文第 1 节。

---

## 5. 一键复现脚本（建议仓库化）

```powershell
# 重建教学补丁包
java -jar _analysis/tools/apktool.jar d base.apk -o _rebuild/app_src -f
java -jar _analysis/tools/apktool.jar b _rebuild/app_src -o _rebuild/dist/teaching-patched.apk
java -jar _analysis/tools/uber-apk-signer.jar --apks _rebuild/dist/teaching-patched.apk \
  --ks _build/teaching.keystore --ksAlias teaching --ksPass teaching123 --ksKeyPass teaching123 --allowResign

# 构建现代化重构版
_build/gradle/gradle-8.9/bin/gradle.bat -p magnet-player assembleDebug
_build/gradle/gradle-8.9/bin/gradle.bat -p magnet-player assembleRelease
```

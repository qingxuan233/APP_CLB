# 重建工程基线（模板蓝图）

> 状态：**蓝图，未在本机编译验证**（本机无 Android SDK/AGP 环境，未执行 Gradle 构建）。
> 用途：直接作为新仓库起点，落地时按当前 Maven 最新版本锁版本号。
> 原则：单模块起步、Kotlin 优先、可增量拆分为 feature 模块。

---

## 1. 工程结构

```
magnet-player/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle/libs.versions.toml            # 版本目录（统一依赖）
├── app/                                  # 应用壳：导航、DI、启动
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       └── java/.../magnetplayer/
│           ├── App.kt                    # Application + Hilt
│           ├── MainActivity.kt
│           └── di/AppModule.kt
├── core/
│   ├── model/                            # 领域模型（纯 Kotlin，无 Android 依赖）
│   ├── database/                         # Room：实体/DAO/Migration
│   ├── datastore/                        # 设置项（替代 SharedPreferences）
│   └── common/                           # 结果类型、日期/体积格式化、日志
├── feature/
│   ├── home/                             # 首页：输入框 + 内容列表
│   ├── download/                         # 新建任务 / 下载管理 / 详情
│   ├── player/                           # 播放页（Media3）
│   ├── history/                          # 播放记录
│   └── settings/                         # 设置 / 关于
└── engine/                               # 下载/串流内核抽象（可替换实现）
    ├── api/                              # TorrentEngine 接口
    └── remote/                           # 方案A：后端 API 实现
```

**关键边界**：`feature` 不直接依赖 `engine/*` 实现，只依赖 `engine/api`；这样内核换 A/B 方案时 UI 零改动。

---

## 2. 版本目录（示例，落地时替换为当期最新稳定版）

```toml
# gradle/libs.versions.toml
[versions]
agp = "8.x"            # 以当前稳定版为准
kotlin = "2.x"
ksp = "2.x-1.0.x"
hilt = "2.5x"
room = "2.6.x"
media3 = "1.4.x"
composeBom = "2024.x"
coroutines = "1.9.x"
retrofit = "2.11.x"
okhttp = "4.12.x"
datastore = "1.1.x"
saf = "1.1.x"

[libraries]
kotlinx-coroutines = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-android", version.ref = "coroutines" }
androidx-room-runtime = { module = "androidx.room:room-runtime", version.ref = "room" }
androidx-room-ktx = { module = "androidx.room:room-ktx", version.ref = "room" }
androidx-room-compiler = { module = "androidx.room:room-compiler", version.ref = "room" }
androidx-datastore-preferences = { module = "androidx.datastore:datastore-preferences", version.ref = "datastore" }
androidx-documentfile = { module = "androidx.documentfile:documentfile", version.ref = "saf" }
androidx-media3-exoplayer = { module = "androidx.media3:media3-exoplayer", version.ref = "media3" }
androidx-media3-ui = { module = "androidx.media3:media3-ui", version.ref = "media3" }
androidx-media3-datasource-okhttp = { module = "androidx.media3:media3-datasource-okhttp", version.ref = "media3" }
hilt-android = { module = "com.google.dagger:hilt-android", version.ref = "hilt" }
hilt-compiler = { module = "com.google.dagger:hilt-android-compiler", version.ref = "hilt" }
retrofit = { module = "com.squareup.retrofit2:retrofit", version.ref = "retrofit" }
okhttp = { module = "com.squareup.okhttp3:okhttp", version.ref = "okhttp" }

[plugins]
android-application = { id = "com.android.application", version.ref = "agp" }
kotlin-android = { id = "org.jetbrains.kotlin.android", version.ref = "kotlin" }
ksp = { id = "com.google.devtools.ksp", version.ref = "ksp" }
hilt = { id = "com.google.dagger.hilt.android", version.ref = "hilt" }
```

---

## 3. `app/build.gradle.kts` 关键配置（必须项已标注）

```kotlin
android {
    namespace = "com.example.magnetplayer"
    compileSdk = 35                                   // 必须 ≥ Play 要求
    defaultConfig {
        applicationId = "com.example.magnetplayer"
        minSdk = 23
        targetSdk = 35                                // 【必须】抬到 35
        versionCode = 1
        versionName = "2.0.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }  // 【必须】含 64 位
    }
    buildTypes {
        release {
            isMinifyEnabled = true                     // 【必须】R8
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { viewBinding = true; compose = true }
    kotlinOptions { jvmTarget = "17" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:database"))
    implementation(project(":engine:api"))
    implementation(project(":engine:remote"))
    // feature 模块按需
}
```

**AndroidManifest 必须项**

```xml
<application android:allowBackup="false" android:dataExtractionRules="@xml/data_extraction_rules"
             android:fullBackupContent="false" android:usesCleartextTraffic="false">
    <service android:name=".service.DownloadService"
             android:foregroundServiceType="dataSync"
             android:exported="false"/>
    <activity android:name=".ui.MagnetEntryActivity" android:exported="true">
        <intent-filter>
            <action android:name="android.intent.action.VIEW"/>
            <category android:name="android.intent.category.DEFAULT"/>
            <category android:name="android.intent.category.BROWSABLE"/>
            <data android:scheme="magnet"/>
        </intent-filter>
    </activity>
</application>
```
- **不要**再声明 `REQUEST_INSTALL_PACKAGES`；
- `POST_NOTIFICATIONS` 运行时申请；
- 每个带 intent-filter 的组件都显式写 `android:exported`。

---

## 4. 核心抽象（写代码的起点）

```kotlin
// engine/api/TorrentEngine.kt —— 内核可替换的关键
interface TorrentEngine {
    suspend fun resolve(magnet: String): TorrentMeta                 // 元数据 + 文件列表
    suspend fun start(meta: TorrentMeta, files: List<Int>): TaskId   // 建任务
    fun observe(taskId: TaskId): Flow<TaskProgress>                  // 进度/状态
    suspend fun pause(taskId: TaskId); suspend fun resume(taskId: TaskId)
    suspend fun cancel(taskId: TaskId, deleteFiles: Boolean)
    fun streamUrl(taskId: TaskId, fileIndex: Int): String            // 交给 ExoPlayer
}

// core/model/Models.kt
data class TorrentMeta(val infoHash: String, val name: String, val totalSize: Long, val files: List<TorrentFile>)
data class TorrentFile(val index: Int, val name: String, val size: Long, val playable: Boolean)
data class TaskProgress(val downloaded: Long, val total: Long, val bytesPerSec: Long, val state: TaskState)
enum class TaskState { CONNECTING, DOWNLOADING, COMPLETED, FAILED, PAUSED }
```

```kotlin
// core/database：Room schema（对齐旧三表语义）
@Entity(tableName = "task", indices = [Index("taskId", unique = true)])
data class TaskEntity(
    @PrimaryKey val id: Long = 0,
    val infoHash: String, val torrentPath: String?, val name: String,
    val saveFolder: String, val taskId: String, val state: String,
    val downloaded: Long, val total: Long, val finishedAt: Long?
)

@Entity(tableName = "task_file", foreignKeys = [
    ForeignKey(entity = TaskEntity::class, parentColumns = ["id"], childColumns = ["taskRefId"], onDelete = CASCADE)
])
data class TaskFileEntity(@PrimaryKey val id: Long = 0, val taskRefId: Long, val fileIndex: Int,
                          val name: String, val downloaded: Long, val size: Long, val state: String)

@Entity(tableName = "history", indices = [Index(value = ["torrentPath", "fileIndex"], unique = true)])
data class HistoryEntity(@PrimaryKey val id: Long = 0, val name: String, val magnetUrl: String?,
                         val torrentPath: String?, val filePath: String?, val size: Long,
                         val fileIndex: Int, val playedAt: Long, val playPosition: Long, val duration: Long)
```

```kotlin
// player：Media3 + OkHttp 数据源（Range 流）
val player = ExoPlayer.Builder(context)
    .setMediaSourceFactory(
        DefaultMediaSourceFactory(
            OkHttpDataSource.Factory(okHttpClient).setDefaultRequestProperties(mapOf("Range" to "bytes=0-"))
        )
    )
    .build()
player.setMediaItem(MediaItem.fromUri(engine.streamUrl(taskId, fileIndex)))
```

---

## 5. 旧数据迁移（`magent.db` → Room）

1. 一次性迁移入口：首次启动检测 `/data/data/<old pkg>/databases/magent.db`（仅同包名升级时存在；跨包名需用户导出/导入）。
2. 只读打开旧库（`SQLiteDatabase.OPEN_READONLY`），按表读取：
   - `MHDENTITY` → `task`（`torrentPath/infoHash/fileName/saveFolder/taskId/status/downloadSize/fileSize`）
   - `MHDFILE_ENTITY` → `task_file`（`mId` → `taskRefId` 映射）
   - `MHENTITY` → `history`（`magentUrl/torrentPath/filePath/size/index/time/playTime/totalTime`）
3. 幂等：以 `(torrentPath, fileIndex)` 唯一索引去重；失败回滚并保留旧库文件。
4. 完成后提示用户"历史记录已迁移 X 条"，并提供导出/导入（JSON）作为跨包名迁移通道。

**注意**：旧库 schema version 3；迁移器不要假设列顺序，按 `PRAGMA table_info` 读取。

---

## 6. 建议的后续拆分（等体量上来再做）

- `core:ui`（设计系统）、`feature:web`（内容页）、`feature:ads`（频控与 UMP 封装）；
- `engine:local`（方案 B：libtorrent 内嵌实现）与 `engine:remote` 二选一，通过 Hilt 绑定切换。

---

## 7. 落地检查清单

- [ ] `./gradlew assembleRelease` 通过，产物含 arm64 + armv7
- [ ] `lint` 0 error；`detekt` 通过
- [ ] targetSdk 35；`allowBackup=false`；无 `REQUEST_INSTALL_PACKAGES`
- [ ] R8 开启，mapping 归档并在崩溃平台上传
- [ ] Room Migration 单测覆盖
- [ ] 磁力解析单测（合法/非法/超长/变形链接各 ≥ 5 例）
- [ ] UMP 同意流程 + 隐私政策链接
- [ ] 签名 v2+v3，keystore 仅在 CI Secret

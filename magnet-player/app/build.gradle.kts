plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.teaching.magnetplayer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.teaching.magnetplayer"
        minSdk = 23
        targetSdk = 35
        versionCode = 16
        versionName = "2.10.0"
        // 迅雷 P2P SDK 仅有 armeabi-v7a 原生库，此处如实声明
        ndk { abiFilters += listOf("armeabi-v7a") }
    }

    buildTypes {
        release {
            // -PnoMinify 用于产出「可读堆栈」的诊断包，功能等同正式包但类名不混淆
            val noMinify = (project.findProperty("noMinify") as String?)?.toBoolean() ?: false
            isMinifyEnabled = !noMinify
            isShrinkResources = !noMinify
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.version") }
        // 迅雷 SDK 依赖 nativeLibraryDir 下真实存在的 .so：强制解压，避免 AGP 默认的
        // extractNativeLibs=false 让 "原生库是否存在" 检测与 SDK 自身加载都失效
        jniLibs { useLegacyPackaging = true }
    }
    lint { abortOnError = false }
    testOptions {
        unitTests.all { it.jvmArgs("-Dfile.encoding=UTF-8") }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.datasource)

    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

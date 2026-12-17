import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    // 热修复编译期插桩：在 update/、data/（白名单见 build-logic 的
    // HotfixInstrumentationPlugin）的非合成方法入口插入补丁分发判断。
    // androidApp 只声明插件并沿用默认白名单；:hotupdate 模块在自己构建脚本里
    // 应用同一个插件（AGP 9 的 InstrumentationScope.PROJECT 只覆盖本模块类）。
    id("com.taotao.hotfix")
}

val apiBaseUrl = providers.gradleProperty("tideApiBaseUrl").get()
// 独立热更新服务器地址；未配置时构建为空串，客户端跳过更新检查。
val updateBaseUrl = providers.gradleProperty("tideUpdateBaseUrl").orElse("").get()

// 发布签名只从环境变量读取，密钥与密码不进仓库。
val releaseStorePath = System.getenv("ANDROID_KEYSTORE_PATH")
val releaseStorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("ANDROID_KEY_ALIAS")
val releaseKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseStorePath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { !it.isNullOrBlank() }

android {
    namespace = "com.tideengine.mobile"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.tideengine.mobile"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "0.1.0"

        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
        buildConfigField("String", "UPDATE_BASE_URL", "\"$updateBaseUrl\"")
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":nativeBridge"))
    implementation(project(":hotupdate"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    // Cactus 1.1.3-beta13 发布于 2020 年，传递依赖 WorkManager 2.4.0 与 Gson 2.8.6；
    // 前者在 Android 12+ 缺少 PendingIntent mutability、且与新版 core 冲突，
    // 显式升级到当前版本（Cactus 只调用 Worker/PeriodicWorkRequest 稳定 API）。
    implementation(libs.cactus)
    implementation(libs.androidx.work.runtime)
    implementation(libs.gson)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    // ui/update/UpdateGate 直接使用 COUI 组件与主题；shared 把 COUI 作为
    // implementation 依赖（非 api），宿主用到时需自行声明。
    implementation(libs.coui.blur)
    implementation(libs.coui.preference)
    implementation(libs.coui.ui)
    implementation(libs.coui.icons)
}

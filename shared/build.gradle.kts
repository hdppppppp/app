import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose)
}

android {
    namespace = "com.tideengine.mobile.shared"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        minSdk = libs.versions.minSdk.get().toInt()
        buildConfigField("boolean", "API_ANTI_DEBUG_ENABLED", providers.gradleProperty("tideAntiDebugEnabled")
            .map { it.toBooleanStrict() }.getOrElse(true).toString())
        buildConfigField("boolean", "API_ENCRYPTION_REQUIRED", providers.gradleProperty("tideApiEncryptionRequired")
            .map { it.toBooleanStrict() }.getOrElse(false).toString())
    }

    buildFeatures {
        compose = true
        buildConfig = true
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
    implementation(libs.nimbus.jose)
    api(compose.runtime)
    api(compose.foundation)
    api(compose.ui)

    implementation(libs.coui.preference)
    implementation(libs.coui.nav)
    implementation(libs.coui.ui)
    implementation(libs.coui.icons)
    implementation(libs.coui.blur)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.webkit)

    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.ktor.client.mock)
}

// 互通地址只属于本次 CI 回环服务，变化时必须重新执行测试，不能复用未联网的测试缓存。
tasks.withType<Test>().configureEach {
    providers.environmentVariable("TIDE_NOISE_JNI").orNull?.let {
        systemProperty("tide.noise.jni", it)
        inputs.file(it)
    }
    providers.environmentVariable("TIDE_NOISE_INTEROP_URL").orNull?.let {
        environment("TIDE_NOISE_INTEROP_URL", it)
        inputs.property("tideNoiseInteropUrl", it)
    }
    providers.environmentVariable("TIDE_INTEROP_URL").orNull?.let {
        environment("TIDE_INTEROP_URL", it)
        inputs.property("tideJweInteropUrl", it)
    }
}

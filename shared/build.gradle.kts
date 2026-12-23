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
        minSdk = libs.versions.minSdk.get().toInt()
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

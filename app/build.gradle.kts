import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val versionProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}
val buildNo = versionProps.getProperty("BUILD_NUMBER", "1").trim().toInt()
val commit = (System.getenv("GITHUB_SHA") ?: "local").take(7)

fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

android {
    namespace = "com.tnl.snapnote"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tnl.snapnote"
        minSdk = 26
        targetSdk = 34
        versionCode = buildNo
        versionName = "b$buildNo-$commit"
    }

    signingConfigs {
        create("rel") {
            storeFile = file(env("KS_PATH") ?: "../keystore/dev.jks")
            storePassword = env("KS_PASS") ?: "tnlsnap123"
            keyAlias = env("KS_ALIAS") ?: "tnl"
            keyPassword = env("KS_KEY_PASS") ?: "tnlsnap123"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("rel")
        }
        debug {
            signingConfig = signingConfigs.getByName("rel")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}

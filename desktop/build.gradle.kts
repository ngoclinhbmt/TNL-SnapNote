import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.Properties

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

val versionProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}
val buildNo = versionProps.getProperty("BUILD_NUMBER", "1").trim().toInt()
val commit = (System.getenv("GITHUB_SHA") ?: "local").take(7)

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.json:json:20240303")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.apache.pdfbox:pdfbox:3.0.3")
    implementation("net.java.dev.jna:jna-platform:5.15.0")
}

// Ghi số phiên bản vào resource để app hiển thị.
val genVersion by tasks.registering {
    val out = layout.buildDirectory.dir("generated/version")
    outputs.dir(out)
    doLast {
        val f = out.get().file("tnl-version.properties").asFile
        f.parentFile.mkdirs()
        f.writeText("version=b$buildNo-$commit\n")
    }
}
sourceSets["main"].resources.srcDir(genVersion)

compose.desktop {
    application {
        mainClass = "com.tnl.snapnote.desktop.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8")
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "TNL SnapNote"
            packageVersion = "1.0.$buildNo"
            description = "TNL SnapNote – sổ tay ảnh chụp màn hình"
            vendor = "TNL"
            includeAllModules = true
            windows {
                menu = true
                menuGroup = "TNL"
                shortcut = true
                perUserInstall = true
                dirChooser = true
                upgradeUuid = "6f0c2a9e-3b1d-4c55-9a1e-7d2b6c8e4f10"
            }
        }
    }
}

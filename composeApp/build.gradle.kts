import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

val desktopOs = System.getProperty("os.name").lowercase()
val desktopArch = System.getProperty("os.arch").lowercase()
val javafxPlatform = when {
    "windows" in desktopOs -> "win"
    "mac" in desktopOs && desktopArch in setOf("aarch64", "arm64") -> "mac-aarch64"
    "mac" in desktopOs -> "mac"
    desktopArch in setOf("aarch64", "arm64") -> "linux-aarch64"
    else -> "linux"
}
val javafxVersion = libs.versions.javafx.get()
val awtTouchJvmArg = "--add-opens=java.desktop/java.awt.event=ALL-UNNAMED"


kotlin {
    jvmToolchain(21)
    jvm("desktop")

    android {
        namespace = "studio.kherry.shared"
        compileSdk {
            version = release(37) { minorApiLevel = 0 }
        }
        buildToolsVersion = "37.0.0"
        minSdk = 26
        androidResources.enable = true
        compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
    }

    macosArm64 {
        binaries.executable {
            baseName = "KherryStudio"
            entryPoint = "studio.kherry.main"
        }
    }

    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "KherryKit"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.multiplatform.ui)
            implementation(libs.compose.multiplatform.foundation)
            implementation(libs.compose.multiplatform.material3)
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.server.cio)
            implementation(libs.markdown.m3)
            implementation(libs.room.runtime)
            implementation(libs.sqlite.bundled)
            implementation(libs.filekit.dialogs.compose)
            implementation(libs.ksoup)
            implementation(libs.okio)
            implementation(libs.markdown.code)
            implementation(libs.latex.core)
            implementation(libs.latex.layout)
        }
        androidMain.dependencies {
            implementation(libs.mermaid.renderer)
            implementation(libs.android.activity.compose)
            implementation(libs.android.pdfbox)
            implementation(libs.ktor.client.okhttp)
        }
        appleMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        macosMain.dependencies {
            implementation("rj.compose:cmp-win-native:0.1.5")
        }
        iosMain.dependencies {
            implementation(libs.mermaid.renderer)
        }
        named("desktopTest") {
            resources.srcDir("schemas")
            dependencies { implementation(kotlin("test")) }
        }
        named("desktopMain") {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.mermaid.renderer)
                implementation(libs.jna.platform)
                implementation(libs.coroutines.swing)
                implementation(libs.ktor.client.java)
                implementation(libs.pdfbox)
                listOf("base", "graphics", "controls", "media", "swing", "web").forEach { module ->
                    implementation("org.openjfx:javafx-$module:$javafxVersion:$javafxPlatform") {
                        isTransitive = false
                    }
                }
            }
        }
    }
}

dependencies {
    add("kspAndroid", libs.room.compiler)
    add("kspDesktop", libs.room.compiler)
    add("kspMacosArm64", libs.room.compiler)
    add("kspIosArm64", libs.room.compiler)
    add("kspIosSimulatorArm64", libs.room.compiler)
}

room {
    schemaDirectory("$projectDir/schemas")
}

tasks.named<Test>("desktopTest") {
    jvmArgs(awtTouchJvmArg)
}

compose.desktop {
    application {
        mainClass = "studio.kherry.MainKt"
        if ("windows" in desktopOs) {
            jvmArgs += awtTouchJvmArg
        }
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Deb)
            packageName = "KherryStudio"
            packageVersion = "0.1.5"
            modules("java.net.http", "jdk.crypto.ec", "java.scripting", "jdk.jsobject", "jdk.xml.dom", "jdk.unsupported", "jdk.localedata")
            if ("linux" in desktopOs) {
                // FileKit's XDG portal uses D-Bus over a local Unix socket.
                modules("jdk.security.auth", "jdk.net")
            }
        }
    }
}

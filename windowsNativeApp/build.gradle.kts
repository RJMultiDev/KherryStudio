import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.RELEASE

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val skikoLibrary = providers.gradleProperty("windowsSkikoImportLibrary")
val sqliteLibrary = providers.gradleProperty("windowsSqliteImportLibrary")

kotlin {
    mingwX64 {
        if (skikoLibrary.isPresent && sqliteLibrary.isPresent) {
            binaries.executable {
                baseName = "KherryStudio"
                entryPoint = "studio.kherry.main"
                linkerOpts(skikoLibrary.get(), sqliteLibrary.get(), "-lwinmm", "-lole32", "-lcomdlg32", "-limm32")
                if (buildType == RELEASE) linkerOpts("-mwindows")
            }
        }
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(rootProject.file("composeApp/src/commonMain/kotlin"))
            dependencies {
                implementation("io.github.rjmultidev.windowscompose:windowsComposeMaterial3:0.1.5")
                implementation("io.github.rjmultidev.windowscompose:windowsPersistence:0.1.5")
                implementation("io.github.rjmultidev.windowscompose:windowsFileKit:0.1.5")
                implementation("io.github.rjmultidev.windowscompose:windowsMarkdownRenderer:0.1.5")
                implementation(libs.coroutines.core)
                implementation("org.jetbrains.kotlinx:atomicfu:0.28.0")
                implementation(libs.serialization.json)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.server.cio)
                implementation(libs.ksoup)
                implementation(libs.okio)
                implementation(libs.latex.core)
                implementation(libs.latex.layout)
            }
        }
        mingwX64Main {
            dependencies {
                implementation("io.ktor:ktor-client-winhttp:${libs.versions.ktor.get()}")
            }
            languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
        }
    }
}

dependencies {
    add("kspMingwX64", libs.room.compiler)
}

ksp {
    arg("room.schemaLocation", rootProject.file("composeApp/schemas").absolutePath)
}

val desktopBuild = rootProject.layout.projectDirectory.file("composeApp/build.gradle.kts")
val packageVersion = providers.fileContents(desktopBuild).asText.map { build ->
    val property = Regex("""packageVersion\s*=\s*"(\d+\.\d+\.\d+)"\s*""")
    val version = build.lineSequence().mapNotNull { property.matchEntire(it.trim())?.groupValues?.get(1) }.singleOrNull()
    requireNotNull(version) {
        "Set the desktop packageVersion to three numeric version fields"
    }
}
val nativePayload = layout.dir(providers.gradleProperty("windowsNativePackageDir").map(::file))
    .orElse(layout.buildDirectory.dir("nativePackage"))
val installerScript = layout.projectDirectory.file("installer/Build-Msi.ps1")
val installerSource = layout.projectDirectory.file("installer/KherryStudio.wxs")
val installerOutput = layout.buildDirectory.dir("installer")

tasks.register<Exec>("packageMsi") {
    description = "Packages the staged Windows Native application as a 64-bit MSI"
    group = "distribution"
    inputs.dir(nativePayload)
    inputs.files(installerScript, installerSource)
    inputs.property("packageVersion", packageVersion)
    outputs.dir(installerOutput)
    executable = "powershell.exe"
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(
            "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", installerScript.asFile.absolutePath,
            "-Payload", nativePayload.get().asFile.absolutePath,
            "-Version", packageVersion.get(),
            "-Output", installerOutput.get().asFile.absolutePath,
            "-WorkDirectory", temporaryDir.absolutePath,
        )
    })
}

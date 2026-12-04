plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val importLibrary = providers.gradleProperty("windowsSkikoImportLibrary")
val upstream = rootProject.layout.projectDirectory.dir("vendor/skiko/skiko/src")

kotlin {
    mingwX64 {
        if (importLibrary.isPresent) {
            binaries.executable {
                baseName = "KherrySkikoApiSmoke"
                entryPoint = "org.jetbrains.skiko.mingwSmokeMain"
                linkerOpts(importLibrary.get())
            }
        }
    }

    sourceSets.all {
        languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
        languageSettings.optIn("org.jetbrains.skiko.InternalSkikoApi")
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(upstream.dir("commonMain/kotlin"))
            dependencies {
                implementation(libs.coroutines.core)
            }
        }
        mingwX64Main {
            kotlin.srcDirs(upstream.dir("nativeMain/kotlin"), upstream.dir("nativeJsMain/kotlin"))
            kotlin.exclude("**/Library.native.kt")
            languageSettings.optIn("kotlin.native.SymbolNameIsInternal")
            if (importLibrary.isPresent) kotlin.srcDir("src/linkSmoke/kotlin")
        }
    }
}

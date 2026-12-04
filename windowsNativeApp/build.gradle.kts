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
            }
        }
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(rootProject.file("composeApp/src/commonMain/kotlin"))
            dependencies {
                implementation(project(":windowsComposeMaterial3"))
                implementation(project(":windowsPersistence"))
                implementation(project(":windowsFileKit"))
                implementation(project(":windowsMarkdownRenderer"))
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

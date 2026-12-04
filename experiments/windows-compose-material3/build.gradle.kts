plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

val importLibrary = providers.gradleProperty("windowsSkikoImportLibrary")
val upstream = rootProject.layout.projectDirectory.dir("vendor/compose-material3")
val modulePaths = listOf(
    "compose/material3/material3",
    "compose/material3/material3-ripple",
    "compose/material/material-ripple",
    "graphics/graphics-shapes",
)

kotlin {
    mingwX64 {
        if (importLibrary.isPresent) {
            binaries.executable {
                baseName = "KherryMaterial3Smoke"
                entryPoint = "studio.kherry.experiment.material3SmokeMain"
                linkerOpts(importLibrary.get(), "-limm32")
            }
        }
    }

    sourceSets.all {
        languageSettings.optIn("androidx.compose.ui.ExperimentalComposeUiApi")
        languageSettings.optIn("androidx.compose.ui.InternalComposeUiApi")
        languageSettings.optIn("androidx.compose.foundation.ExperimentalFoundationApi")
        languageSettings.optIn("androidx.compose.foundation.InternalFoundationApi")
        languageSettings.optIn("androidx.compose.material3.ExperimentalMaterial3Api")
        languageSettings.optIn("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
    }

    sourceSets {
        commonMain {
            modulePaths.forEach { kotlin.srcDir(upstream.dir("$it/src/commonMain/kotlin")) }
            dependencies {
                api(project(":windowsComposeFoundation"))
                implementation(libs.coroutines.core)
                implementation("org.jetbrains.kotlinx:atomicfu:0.28.0")
                implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1")
                implementation("org.jetbrains.compose.collection-internal:collection:1.10.0")
                implementation("org.jetbrains.compose.annotation-internal:annotation:1.10.0")
            }
        }
        val skikoMain by creating {
            dependsOn(commonMain.get())
            kotlin.srcDir(upstream.dir("compose/material3/material3/src/skikoMain/kotlin"))
            modulePaths.forEach { kotlin.srcDir(upstream.dir("$it/src/nonAndroidMain/kotlin")) }
        }
        val nonJvmMain by creating {
            dependsOn(skikoMain)
            modulePaths.forEach { kotlin.srcDir(upstream.dir("$it/src/nonJvmMain/kotlin")) }
        }
        mingwX64Main {
            dependsOn(nonJvmMain)
            modulePaths.forEach { kotlin.srcDir(upstream.dir("$it/src/nativeMain/kotlin")) }
            languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
            languageSettings.optIn("kotlin.native.SymbolNameIsInternal")
            if (importLibrary.isPresent) kotlin.srcDir("src/linkSmoke/kotlin")
        }
    }
}

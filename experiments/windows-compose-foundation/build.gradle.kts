plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

val upstream = rootProject.layout.projectDirectory.dir("vendor/compose-multiplatform-core/compose")
val sources = mapOf(
    "animation/animation-core" to "jbMain",
    "animation/animation" to "nonAndroidMain",
    "foundation/foundation-layout" to "skikoMain",
    "foundation/foundation" to "skikoMain",
)

kotlin {
    mingwX64()

    sourceSets.all {
        languageSettings.optIn("androidx.compose.ui.ExperimentalComposeUiApi")
        languageSettings.optIn("androidx.compose.ui.InternalComposeUiApi")
        languageSettings.optIn("androidx.compose.foundation.ExperimentalFoundationApi")
        languageSettings.optIn("androidx.compose.foundation.InternalFoundationApi")
        languageSettings.optIn("androidx.compose.animation.core.InternalAnimationApi")
    }

    sourceSets {
        commonMain {
            sources.keys.forEach { kotlin.srcDir(upstream.dir("$it/src/commonMain/kotlin")) }
            dependencies {
                api(project(":windowsComposeGraphics"))
                api("org.jetbrains.compose.runtime:runtime:${libs.versions.composeMultiplatform.get()}")
                api("org.jetbrains.compose.runtime:runtime-saveable:${libs.versions.composeMultiplatform.get()}")
                implementation(libs.coroutines.core)
                implementation("org.jetbrains.kotlinx:atomicfu:0.28.0")
                implementation("org.jetbrains.compose.collection-internal:collection:1.10.0")
                implementation("org.jetbrains.compose.annotation-internal:annotation:1.10.0")
            }
        }
        val multiplatformMain by creating {
            dependsOn(commonMain.get())
            sources.forEach { (module, sourceSet) ->
                kotlin.srcDir(upstream.dir("$module/src/$sourceSet/kotlin"))
            }
        }
        val nativeCommonMain by creating {
            dependsOn(multiplatformMain)
            sources.keys.forEach { kotlin.srcDir(upstream.dir("$it/src/nonJvmMain/kotlin")) }
        }
        mingwX64Main {
            dependsOn(nativeCommonMain)
            sources.keys.forEach { kotlin.srcDir(upstream.dir("$it/src/nativeMain/kotlin")) }
            // The Native desktop implementations that have no Apple API dependencies
            // also serve the Windows target. Windows supplies its own wheel, key and clipboard glue.
            kotlin.srcDir(upstream.dir("foundation/foundation/src/macosMain/kotlin"))
            kotlin.exclude("**/MacosScrollable.macos.kt", "**/KeyMapping.macos.kt", "**/ClipboardUtils.macos.kt", "**/TextFieldSelectionState.macos.kt")
            languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
        }
    }
}

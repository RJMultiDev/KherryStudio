plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

val importLibrary = providers.gradleProperty("windowsSkikoImportLibrary")
val upstream = rootProject.layout.projectDirectory.dir("vendor/compose-multiplatform-core/compose/ui")
val sources = mapOf(
    "ui-util" to listOf("nonJvmMain"),
    "ui-geometry" to emptyList(),
    "ui-unit" to listOf("nonAndroidMain", "nonJvmMain"),
    "ui-graphics" to listOf("skikoExcludingWebMain", "nonJvmMain", "nativeMain"),
    "ui" to listOf("nonJvmMain", "nativeMain"),
    "ui-backhandler" to listOf("jbMain"),
    "ui-text" to listOf("nonJvmMain", "nativeMain"),
)

kotlin {
    mingwX64 {
        if (importLibrary.isPresent) {
            compilations.getByName("main").cinterops.create("touchSmoke") {
                definitionFile.set(project.file("src/nativeInterop/cinterop/touchSmoke.def"))
                includeDirs(project.file("src/nativeInterop/cinterop"))
            }
            binaries.executable {
                baseName = "KherryComposeGraphicsSmoke"
                entryPoint = "studio.kherry.experiment.graphicsSmokeMain"
                linkerOpts(importLibrary.get(), "-limm32")
            }
        }
    }

    sourceSets.all {
        languageSettings.optIn("androidx.compose.ui.ExperimentalComposeUiApi")
        languageSettings.optIn("androidx.compose.ui.InternalComposeUiApi")
    }

    sourceSets {
        commonMain {
            sources.keys.forEach { kotlin.srcDir(upstream.dir("$it/src/commonMain/kotlin")) }
            dependencies {
                api(project(":windowsSkiko"))
                api(project(":windowsComposePrerequisites"))
                implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
                implementation("org.jetbrains.androidx.savedstate:savedstate-compose:1.4.0")
                implementation("org.jetbrains.compose.runtime:runtime:${libs.versions.composeMultiplatform.get()}")
                implementation("org.jetbrains.compose.runtime:runtime-saveable:${libs.versions.composeMultiplatform.get()}")
                implementation(libs.coroutines.core)
                implementation("org.jetbrains.kotlinx:atomicfu:0.28.0")
                implementation("org.jetbrains.compose.collection-internal:collection:1.10.0")
                implementation("org.jetbrains.compose.annotation-internal:annotation:1.10.0")
            }
        }
        val skikoMain by creating {
            dependsOn(commonMain.get())
            kotlin.srcDirs(
                upstream.dir("ui-graphics/src/skikoMain/kotlin"),
                upstream.dir("ui-text/src/skikoMain/kotlin"),
                upstream.dir("ui/src/skikoMain/kotlin"),
            )
        }
        mingwX64Main {
            dependsOn(skikoMain)
            sources.forEach { (module, sourceSets) ->
                sourceSets.forEach { kotlin.srcDir(upstream.dir("$module/src/$it/kotlin")) }
            }
            languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
            if (importLibrary.isPresent) kotlin.srcDir("src/linkSmoke/kotlin")
        }
    }
}

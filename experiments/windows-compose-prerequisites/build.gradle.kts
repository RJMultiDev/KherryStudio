plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

val upstream = rootProject.layout.projectDirectory.dir("vendor/compose-multiplatform-core")
val sources = mapOf(
    "compose/runtime/runtime-retain" to "nonJvmMain",
    "lifecycle/lifecycle-viewmodel-compose" to "nonJvmMain",
    "navigationevent/navigationevent-compose" to "nonAndroidMain",
    "navigationevent/navigationevent" to "nativeMain",
)

kotlin {
    mingwX64()

    sourceSets.all { languageSettings.optIn("kotlin.contracts.ExperimentalContracts") }

    sourceSets {
        commonMain {
            sources.keys.forEach { kotlin.srcDir(upstream.dir("$it/src/commonMain/kotlin")) }
            dependencies {
                api("org.jetbrains.compose.runtime:runtime:${libs.versions.composeMultiplatform.get()}")
                api("org.jetbrains.compose.runtime:runtime-saveable:${libs.versions.composeMultiplatform.get()}")
                api("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-savedstate:2.11.0")
                implementation(libs.coroutines.core)
                implementation("org.jetbrains.kotlinx:atomicfu:0.28.0")
                implementation("org.jetbrains.compose.collection-internal:collection:1.10.0")
                implementation("org.jetbrains.compose.annotation-internal:annotation:1.10.0")
            }
        }
        mingwX64Main {
            sources.forEach { (module, sourceSet) ->
                kotlin.srcDir(upstream.dir("$module/src/$sourceSet/kotlin"))
            }
        }
    }
}

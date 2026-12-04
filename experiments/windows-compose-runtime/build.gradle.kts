plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    mingwX64 {
        binaries.executable {
            baseName = "KherryComposeRuntime"
            entryPoint = "studio.kherry.experiment.main"
        }
    }

    sourceSets.mingwX64Main.dependencies {
        implementation("org.jetbrains.compose.runtime:runtime:${libs.versions.composeMultiplatform.get()}")
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:${libs.versions.coroutines.get()}")
    }
}

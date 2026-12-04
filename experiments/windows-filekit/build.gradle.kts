plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val upstream = rootProject.layout.projectDirectory.dir("vendor/filekit")
val modules = listOf("filekit-core", "filekit-dialogs", "filekit-dialogs-compose")

kotlin {
    mingwX64()

    sourceSets {
        commonMain {
            modules.forEach { kotlin.srcDir(upstream.dir("$it/commonMain")) }
            dependencies {
                api(project(":windowsComposeGraphics"))
                api(libs.coroutines.core)
                api("org.jetbrains.kotlinx:kotlinx-io-core:0.9.3")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.13.0")
                implementation("androidx.annotation:annotation:1.11.0")
            }
        }
        val nonWebMain by creating {
            dependsOn(commonMain.get())
            modules.forEach { kotlin.srcDir(upstream.dir("$it/nonWebMain")) }
        }
        val jvmAndNativeMain by creating {
            dependsOn(nonWebMain)
            listOf(
                "filekit-core/jvmAndNativeMain",
                "filekit-dialogs-compose/jvmAndNativeMain",
                "filekit-dialogs-compose/nonAndroidMain",
            ).forEach { kotlin.srcDir(upstream.dir(it)) }
        }
        mingwX64Main {
            dependsOn(jvmAndNativeMain)
            languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
        }
    }
}

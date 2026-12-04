plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

val upstream = rootProject.layout.projectDirectory.dir("vendor/markdown-renderer")
val renderer = "multiplatform-markdown-renderer"

kotlin {
    mingwX64()

    sourceSets {
        commonMain {
            listOf(renderer, "$renderer-m3", "$renderer-code").forEach {
                kotlin.srcDir(upstream.dir("$it/commonMain"))
            }
            dependencies {
                api(project(":windowsComposeMaterial3"))
                api("org.jetbrains:markdown:0.7.17")
                implementation("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.5.2")
                implementation("dev.snipme:highlights:1.1.0")
                implementation(libs.coroutines.core)
            }
        }
        mingwX64Main {
            kotlin.srcDir(upstream.dir("$renderer/nativeMain"))
        }
    }
}

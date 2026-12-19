plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

kotlin {
    linuxX64 {
        binaries.executable {
            baseName = "KherryStudio"
            entryPoint = "studio.kherry.main"
            linkerOpts("-L${rootProject.file("native-compose/build/linux")}", "-lCmpLinux", "-L/usr/lib/x86_64-linux-gnu", "-L/usr/lib", "-Wl,--allow-shlib-undefined")
        }
    }
    sourceSets.commonMain {
        kotlin.srcDir(rootProject.file("composeApp/src/commonMain/kotlin"))
        dependencies {
            implementation("rj.compose:cmp-pc-native:0.1.5")
            implementation("rj.compose:windowsMarkdownRenderer:0.1.5")
            implementation(libs.room.runtime)
            implementation(libs.sqlite.bundled)
            implementation("io.github.vinceglb:filekit-dialogs:${libs.versions.filekit.get()}")
            implementation("io.ktor:ktor-client-curl:${libs.versions.ktor.get()}")
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.server.cio)
            implementation(libs.ksoup)
            implementation(libs.okio)
            implementation(libs.latex.core)
            implementation(libs.latex.layout)
        }
    }
}
dependencies { add("kspLinuxX64", libs.room.compiler) }
ksp { arg("room.schemaLocation", rootProject.file("composeApp/schemas").absolutePath) }

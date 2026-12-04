plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.ksp)
}

val importLibrary = providers.gradleProperty("windowsSqliteImportLibrary")
val upstream = rootProject.layout.projectDirectory.dir("vendor/androidx-persistence")
val sqliteHeaders = rootProject.layout.projectDirectory.dir("vendor/sqlite")
val sqliteSources = listOf("sqlite", "sqlite-framework")

kotlin {
    mingwX64 {
        if (importLibrary.isPresent) {
            binaries.executable {
                baseName = "KherryRoomSmoke"
                entryPoint = "studio.kherry.experiment.roomSmokeMain"
                linkerOpts(importLibrary.get())
            }
        }
        compilations.getByName("main").cinterops.create("sqlite3") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/sqlite3.def"))
            includeDirs(sqliteHeaders.asFile)
        }
    }

    sourceSets.all {
        languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
        languageSettings.optIn("kotlin.experimental.ExperimentalNativeApi")
    }

    sourceSets {
        commonMain {
            sqliteSources.forEach { kotlin.srcDir(upstream.dir("$it/commonMain")) }
            dependencies {
                api(libs.coroutines.core)
                api("androidx.annotation:annotation:1.9.1")
                implementation("org.jetbrains.kotlinx:atomicfu:0.28.0")
                implementation("org.jetbrains.compose.collection-internal:collection:1.10.0")
            }
        }
        val sqliteNonWebMain by creating {
            dependsOn(commonMain.get())
            kotlin.srcDir(upstream.dir("sqlite/nonWebMain"))
        }
        val sqliteNativeMain by creating {
            dependsOn(sqliteNonWebMain)
            sqliteSources.forEach { kotlin.srcDir(upstream.dir("$it/nativeMain")) }
        }
        val roomCommonMain by creating {
            dependsOn(sqliteNativeMain)
            kotlin.srcDirs(upstream.dir("room-common/commonMain"), upstream.dir("room-runtime/commonMain"))
            kotlin.srcDir(upstream.dir("sqlite-bundled/commonMain"))
            if (importLibrary.isPresent) kotlin.srcDir("src/linkSmokeSchema/kotlin")
        }
        val roomJvmNativeMain by creating {
            dependsOn(roomCommonMain)
            kotlin.srcDir(upstream.dir("room-runtime/jvmNativeMain"))
        }
        mingwX64Main {
            dependsOn(roomJvmNativeMain)
            kotlin.srcDirs(upstream.dir("room-common/nativeMain"), upstream.dir("room-runtime/nativeMain"))
            kotlin.srcDir(upstream.dir("sqlite-bundled/nativeMain"))
            kotlin.exclude("**/FileLock.native.kt")
            if (importLibrary.isPresent) kotlin.srcDir("src/linkSmoke/kotlin")
        }
    }
}


if (importLibrary.isPresent) {
    dependencies {
        add("kspMingwX64", libs.room.compiler)
        // The compiler discovers the common annotations from our vendored source,
        // with the generated implementation emitted into the Windows source set.
    }
    ksp {
        arg("room.exportSchema", "false")
    }
}

pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        google()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "KherryStudio"
include(":composeApp", ":androidApp")

val nativeCompose = file("native-compose")
check(nativeCompose.resolve("settings.gradle.kts").isFile) {
    "Native desktop Compose is missing. Run git submodule update --init --recursive."
}
includeBuild(nativeCompose) { name = "cmp-pc-native" }
include(":windowsNativeApp")
include(":linuxNativeApp")

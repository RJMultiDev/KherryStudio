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

include(":windowsComposeRuntime")
project(":windowsComposeRuntime").projectDir = file("experiments/windows-compose-runtime")

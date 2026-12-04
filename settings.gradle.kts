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

include(":windowsSkiko")
project(":windowsSkiko").projectDir = file("experiments/windows-skiko")

include(":windowsComposeGraphics")
project(":windowsComposeGraphics").projectDir = file("experiments/windows-compose-graphics")

include(":windowsComposePrerequisites")
project(":windowsComposePrerequisites").projectDir = file("experiments/windows-compose-prerequisites")

include(":windowsComposeFoundation")
project(":windowsComposeFoundation").projectDir = file("experiments/windows-compose-foundation")

include(":windowsComposeMaterial3")
project(":windowsComposeMaterial3").projectDir = file("experiments/windows-compose-material3")

include(":windowsPersistence")
project(":windowsPersistence").projectDir = file("experiments/windows-persistence")

include(":windowsMarkdownRenderer")
project(":windowsMarkdownRenderer").projectDir = file("experiments/windows-markdown-renderer")

include(":windowsFileKit")
project(":windowsFileKit").projectDir = file("experiments/windows-filekit")

include(":windowsNativeApp")

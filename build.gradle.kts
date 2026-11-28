plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
}

val androidMaterial3Version = libs.versions.androidMaterial3.get()

subprojects {
    configurations.configureEach {
        if (project.name == "androidApp" || name.startsWith("android", ignoreCase = true)) {
            resolutionStrategy.dependencySubstitution {
                substitute(module("org.jetbrains.compose.material3:material3"))
                    .using(module("androidx.compose.material3:material3:$androidMaterial3Version"))
                    .because("Use the matching AndroidX implementation without the wrapper's SDK 37.1 dependencies")
            }
        }
    }
}

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "dev.rjmultidev.kherrystudio"

    compileSdk {
        version = release(37) { minorApiLevel = 0 }
    }

    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "dev.rjmultidev.kherrystudio"
        minSdk = 26
        targetSdk = 37
        versionCode = 2
        versionName = "0.1.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/AL2.0",
            "META-INF/LGPL2.1",
            "META-INF/DEPENDENCIES",
            "META-INF/LICENSE*",
            "META-INF/NOTICE*",
            "META-INF/versions/**/OSGI-INF/MANIFEST.MF",
        )
    }
}

dependencies {
    implementation(project(":composeApp"))
}

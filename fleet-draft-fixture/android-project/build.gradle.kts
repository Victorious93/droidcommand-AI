plugins {
    id("com.android.application") version "8.13.2"
}

android {
    namespace = "ai.droidcommand.communications"
    compileSdk = 36

    defaultConfig {
        // VictorBots discovers the existing package; this is not an app update.
        applicationId = "ai.droidcommand.app"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.0.0-fleet-draft-fixture"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    buildTypes {
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = false
        }
    }
}

androidComponents {
    // Do not generate a debug-signed APK or use any test/device tasks.
    beforeVariants(selector().withBuildType("debug")) { it.enable = false }
}

dependencies {
    // Only the documented Java API backport for collection factories, not app code.
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.1")
}

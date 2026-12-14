plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

repositories {
    google()
    mavenCentral()
}

android {
    namespace = "ai.droidcommand.llm.litert.android"
    compileSdk = 35

    defaultConfig {
        minSdk = 28
        ndk {
            // Native LiteRT-LM libraries are large. Phone APKs only need arm64; an x86 emulator
            // then cannot load this engine and falls back with a plain message instead of crashing.
            abiFilters += "arm64-v8a"
        }
    }

    packaging {
        jniLibs {
            excludes += listOf(
                "lib/x86/**",
                "lib/x86_64/**",
                "lib/armeabi-v7a/**",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    api(project(":core-llm-litert"))
    api(project(":core-agent"))
    // Official Google Maven artifact (Apache-2.0). Coordinates and version verified against
    // maven.google.com, not invented. See third_party/litert-lm/NOTICE.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.20.1")
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}

kotlin {
    jvmToolchain(21)
}

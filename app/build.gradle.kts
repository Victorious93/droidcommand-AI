// Phase 0 (Consumer Product Roadmap) — the Android UI shell module.
//
// NOT INCLUDED in settings.gradle.kts's active `include(...)` list, matching
// this repository's existing, already-documented convention for `:app`:
// this environment has no Android SDK/AGP, so including it would make the
// root build unbuildable for every other module. Gradle never evaluates a
// module that isn't included, so build-verifying this file requires opting
// in via `includeAndroid=true` (see settings.gradle.kts) with a real SDK.
//
// 2026-10-08: build-verified for real (`./gradlew :app:assembleDebug`,
// `:app:testDebugUnitTest`, `:app:lintDebug`, all BUILD SUCCESSFUL — AGP
// 8.13.2, SDK platforms 35/36 installed) in a session that had a real
// Android SDK available. Dependency versions below are now real, resolved,
// build-verified coordinates — not best-effort guesses — current as of
// that date, bumped as far as AGP 8.13.2 / compileSdk 36 allow (see the
// per-dependency comments below for the exact ceiling each one hit).
plugins {
    id("com.android.application")
    // Kotlin 2.x requires the Compose compiler Gradle plugin (matched to the Kotlin version).
    id("org.jetbrains.kotlin.plugin.compose")
    // KSP versions are independent of the Kotlin version since 2.3.x (2.3.12 was the latest on
    // Maven Central when checked, 2026-10-07). Compatibility with Kotlin 2.4.10 is UNVERIFIED.
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

// Optional; only "arm64-v8a" changes packaging. Any other value (including unset)
// is the existing 4-ABI debug APK.
val abiFilter: String? = providers.gradleProperty("abiFilter").orNull
val fleetHostedTest = providers.gradleProperty("fleetHostedTest").map { it.toBooleanStrict() }.getOrElse(false)
if (fleetHostedTest) {
    // Keep debug QA intermediates and artifacts away from production packaging and local builds.
    layout.buildDirectory.set(layout.projectDirectory.dir("build/fleet-hosted-test"))
}

repositories {
    google()
    mavenCentral()
    // The prebuilt sherpa-onnx AAR is a local file (fetched + SHA-256-verified by
    // core-voice-neural-android/scripts/fetch-sherpa-onnx.sh); a module's own repositories{} block is not
    // inherited by its consumers, so this app has to be able to resolve it too.
    flatDir { dirs("../core-voice-neural-android/libs") }
}

android {
    namespace = "ai.droidcommand.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "ai.droidcommand.app"
        minSdk = 28
        targetSdk = 36
        // versionCode = major * 10000 + minor * 100 + patch, so it rises with every release tag. Every release up to
        // v0.1.6 shipped versionCode 1 / "0.1.0-phase0" (docs/CRASH_REPAIR_REPORT.md); the package installer and
        // `adb install -r` cannot tell those builds apart or order them. scripts/ci/verify-apk-identity.sh enforces
        // that a published tag, versionName and versionCode agree.
        versionCode = 111
        versionName = "0.1.11"
        // Instrumented (on-device/emulator) tests. The default runner launches the real
        // @HiltAndroidApp application, so MainActivityLaunchTest exercises the production
        // DI graph — no HiltTestApplication needed.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Optional phone-sized debug APK: -PabiFilter=arm64-v8a. Unset keeps the
        // current 4-ABI package (llama.cpp arm64+x86_64 plus sherpa-onnx's 4 ABIs).
        if (abiFilter == "arm64-v8a") {
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
    }

    // Dedicated DroidCommand debug identity — not a fleet/shared keystore.
    // Every CI and local debug APK gets the same signing fingerprint so updates
    // install over previous debug builds. Release signing is unset here; release
    // keys stay in CI secrets. See docs/SIGNING.md.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("signing/droidcommand-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    if (fleetHostedTest) {
        buildTypes.getByName("debug") {
            versionNameSuffix = "-fleet-hosted-test"
        }
    }

    if (abiFilter == "arm64-v8a") {
        packaging {
            jniLibs {
                // ndk.abiFilters does not always strip prebuilt AAR .so files
                // (sherpa-onnx ships all 4 ABIs). Drop the unused ones at pack time.
                excludes += listOf(
                    "lib/x86/**",
                    "lib/x86_64/**",
                    "lib/armeabi-v7a/**",
                )
            }
        }
    }

    buildFeatures {
        compose = true
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

// The hosted QA option can only produce debug APKs. Regular builds still bundle the same payload.
androidComponents.beforeVariants(androidComponents.selector().withBuildType("release")) {
    if (fleetHostedTest) it.enable = false
}

dependencies {
    // The device-free core modules this app is a UI shell around — no
    // Android-only reimplementation of any of these, per the Consumer
    // Roadmap's "preserve all existing modules" rule.
    implementation(project(":core-agent"))
    implementation(project(":core-security"))
    implementation(project(":core-config"))
    implementation(project(":core-generated-ui"))
    implementation(project(":core-assistants"))
    implementation(project(":core-checkins"))
    implementation(project(":core-quick-commands"))
    implementation(project(":core-local-api"))
    implementation(project(":core-conversations"))
    implementation(project(":core-rag-android"))
    implementation(project(":core-llm-local-android"))
    implementation(project(":core-llm-litert-android"))
    implementation(project(":core-knowledge-android"))
    implementation(project(":core-llm"))
    implementation(project(":core-remote"))
    implementation(project(":core-remotecontrol"))
    implementation(project(":core-device-connect"))
    implementation(project(":core-remote-pc"))
    implementation(project(":core-phone-mic"))
    implementation(project(":core-coding-session"))
    implementation(project(":core-llm-factory"))
    implementation(project(":core-templates"))
    implementation(project(":core-templates-android"))
    implementation(project(":core-websearch"))
    implementation(project(":core-n8n"))
    implementation(project(":core-notes"))
    implementation(project(":core-bots"))
    implementation(project(":core-communications"))
    implementation(project(":core-activity"))
    implementation(project(":core-skills"))
    implementation(project(":core-voice-android"))
    implementation(project(":core-voice-neural-android"))
    implementation(project(":core-shell"))
    implementation(project(":core-root"))
    implementation(project(":core-termux"))
    implementation(project(":core-shizuku"))
    implementation(project(":core-screen-adapter"))
    implementation(project(":core-system-settings"))
    // Current stable Shizuku/Sui API (same artifacts for both). MIT.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // X.509 helper used by the vendored Shizuku AdbKey (Apache-2.0).
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.78.1")
    implementation(project(":core-tools-metasploit"))
    implementation(project(":core-tools-setoolkit"))
    implementation(project(":core-security-backend"))

    // Phase 3/4 — companion capability modules.
    // core-hackerai and core-pentest-swarm provide the JVM-side Tool stubs and
    // catalog types; core-companion (Android library, also excluded from
    // settings.gradle.kts) provides the AIDL contracts and registry that wire
    // those stubs to the live companion APKs at runtime.
    implementation(project(":core-hackerai"))
    implementation(project(":core-pentest-swarm"))
    implementation(project(":core-companion"))
    implementation(project(":core-rootforge"))
    // core-rootforge's RootForgeResult<JsonObject> is part of its public API, so the compiler needs this on :app's classpath.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // EXTERNAL_NODE Messenger transport: pure envelope/validation/trust logic (api-exposes core-rootforge's
    // BridgeRequest/FailureKind). The Android Messenger plumbing is app/.../fleet/AndroidMessengerChannel.kt.
    implementation(project(":core-fleet-messenger"))
    implementation(project(":core-fleet-worker")) // protocol 1.1 live features (terminal/draft) adapters: fleet/LiveBridges.kt
    implementation(project(":core-victoriousos")) // optional Binder contract / read-only AI resource reports
    implementation(project(":core-fleet-tools"))
    implementation(project(":core-fleet-update"))

    // compose-bom, navigation-compose, lifecycle-viewmodel-compose, core-ktx and
    // hilt-navigation-compose are each pinned one or two minors below Maven Central's latest
    // stable release (confirmed 2026-10-08): the next release of every one of them ships an
    // `-android` artifact whose AAR metadata demands compileSdk 37 + AGP 9.1.0, and this project
    // is on AGP 8.13.2 (compileSdk 36 is that AGP's own documented max). Bumping any of these
    // past the versions below fails `:app:checkDebugAarMetadata` in this environment — verified
    // directly, not assumed. Re-check after an AGP 9 upgrade.
    implementation(platform("androidx.compose:compose-bom:2026.01.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // Chat tab icon (Icons.Filled.Chat) is not in the core icon set; version managed by the Compose BOM.
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.navigation:navigation-compose:2.9.8")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.core:core-ktx:1.18.0")

    // Hilt 2.60.1 is NOT blocked by AGP 9 (an earlier comment on the kotlin-metadata-jvm force
    // below claimed it was — confirmed stale/incorrect 2026-10-08: 2.60.1 builds clean against
    // AGP 8.13.2 here). hilt-navigation-compose stays at 1.3.0 for the same compileSdk-37 reason
    // as the block above: 1.4.0 pulls in androidx.hilt:hilt-lifecycle-viewmodel-compose, which
    // needs AGP 9. That one version gap is also why `hiltViewModel()` still resolves to the
    // androidx.hilt.navigation.compose (not androidx.hilt.lifecycle.viewmodel.compose) overload,
    // producing a harmless deprecation warning at every call site until the AGP 9 upgrade.
    // 2026-12-16: runtime and compiler on 2.61 (its compiler is built against KSP API 2.3.12, the
    // KSP version this project uses). The Hilt Gradle plugin (settings.gradle.kts) is on 2.61 too
    // since the AGP 9.1.1 upgrade; before it, plugin releases from 2.59.1 on refused AGP 8.
    implementation("com.google.dagger:hilt-android:2.61")
    ksp("com.google.dagger:hilt-android-compiler:2.61")
    implementation("androidx.hilt:hilt-navigation-compose:1.3.0")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // Background, resumable model downloads (localmodels/download). 2.10.5 is the newest 2.10.x; it builds against
    // compileSdk 35, within this project's compileSdk 36. 2.11.x was not tried.
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    // LiteRT-LM's litert-api 2.4.1 pulls Guava 33.5.0-android at runtime. That artifact uses
    // listenablefuture:9999.0-empty-to-avoid-conflict-with-guava, so WorkManager's
    // ListenableWorker cannot see ListenableFuture unless Guava is also on this module's
    // compile classpath. Same version LiteRT already brings; this does not add a second copy.
    implementation("com.google.guava:guava:33.5.0-android")
    // Theme picker persistence. 1.1.7 is the current stable line and builds against compileSdk 36.
    implementation("androidx.datastore:datastore-preferences:1.1.7")

    // kotlin-test-junit, not kotlin("test"): with AGP 9's built-in Kotlin, kotlin("test") no longer
    // picks its JUnit variant by itself, so kotlin.test.Test / BeforeTest / AfterTest went unresolved.
    testImplementation(kotlin("test-junit"))

    // Instrumented launch smoke test (app/src/androidTest). These androidx.test
    // versions are the current stable line and build against compileSdk 36 / AGP
    // 8.13.2 — they do NOT pull the compileSdk-37/AGP-9 AAR metadata the main-source
    // androidx pins above are held back to avoid. Re-check after an AGP 9 upgrade.
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    // Compose UI test + UiAutomator: PrimaryScreensScreenshotTest clicks the real
    // bottom bar / mode switcher and dumps PNGs via UiDevice.takeScreenshot.
    // ui-test-junit4 version is managed by the same Compose BOM as the app.
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.01.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    // Screen-control benchmark harness (it presses Approve for each step), kept out of the APK: test APK only.
    androidTestImplementation(project(":core-benchmark"))
    androidTestImplementation(project(":core-llm-openai"))
}

kotlin {
    jvmToolchain(21)
}

// :app:compileDebugAidl resolves debugCompileClasspath (flatDir sherpa-onnx AAR)
// without going through :core-voice-neural-android:preBuild. Shizuku's
// IPrivilegedShell.aidl created this task; CI then failed with
// "Could not find :sherpa-onnx-1.13.8:" before fetchSherpaOnnx ran
// (Actions 39336466435). Tie fetch to the tasks that resolve that classpath.
val fetchShizukuPayload = tasks.register("fetchShizukuPayload", Exec::class) {
    commandLine("bash", rootProject.file("app/scripts/fetch-shizuku-payload.sh").absolutePath)
    inputs.files(
        rootProject.file("app/scripts/fetch-shizuku-payload.sh"),
        rootProject.file("third_party/shizuku/LICENSE"),
        rootProject.file("third_party/shizuku/NOTICE"),
    )
    outputs.dir(layout.buildDirectory.dir("generated/shizuku/assets"))
    outputs.dir(layout.buildDirectory.dir("generated/shizuku/jniLibs"))
}

// AGP 9 rejects a Provider passed to AndroidSourceSet.srcDir (android.sourceset.disallowProvider),
// so the fetched Shizuku payload is added through the variant Sources API instead. preBuild still
// runs fetchShizukuPayload first (below), so the directories exist before the merge tasks read them.
if (!fleetHostedTest) {
    val shizukuAssets = layout.buildDirectory.dir("generated/shizuku/assets").get().asFile.absolutePath
    val shizukuJniLibs = layout.buildDirectory.dir("generated/shizuku/jniLibs").get().asFile.absolutePath
    androidComponents.onVariants { variant ->
        variant.sources.assets?.addStaticSourceDirectory(shizukuAssets)
        variant.sources.jniLibs?.addStaticSourceDirectory(shizukuJniLibs)
    }
}

tasks.named("preBuild") {
    dependsOn(":core-voice-neural-android:fetchSherpaOnnx")
    if (!fleetHostedTest) dependsOn(fetchShizukuPayload)
}
tasks.matching { it.name.startsWith("compile") && it.name.endsWith("Aidl") }.configureEach {
    dependsOn(":core-voice-neural-android:fetchSherpaOnnx")
}
tasks.matching { it.name.contains("AarMetadata") }.configureEach {
    dependsOn(":core-voice-neural-android:fetchSherpaOnnx")
}

// Hilt bundles a kotlin-metadata-jvm that reads metadata only up to Kotlin 2.3; this module is
// compiled with Kotlin 2.4. Forcing a newer metadata reader is the workaround Hilt's own error
// message names. Still required with Hilt 2.60.1 (verified 2026-10-08); kept for 2.61 (its
// dagger-compiler still bundles kotlin-metadata-jvm 2.3.21).
configurations.all {
    resolutionStrategy.force("org.jetbrains.kotlin:kotlin-metadata-jvm:2.4.10")
}

// Official Shizuku Adb sources keep upstream 8-space continuation indent so
// libadb.so JNI symbols stay in package moe.shizuku.manager.adb. Do not
// restyle them to this repo's 4-space ktlint indent.
ktlint {
    filter {
        exclude("**/moe/shizuku/manager/adb/**")
    }
}

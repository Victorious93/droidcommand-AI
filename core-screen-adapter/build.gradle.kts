// EXPERIMENTAL Android-to-Android screen-control adapter: POLICY, LIMITS and SESSION LIFECYCLE (pure JVM),
// plus supervised phone-control planner/detector (still JVM; Shizuku/ADB I/O lives in :app).
// The ADB client, scrcpy-style server launch and video decoder are NOT implemented here (no device was available and
// the reference app is GPL-3.0; see docs/SCREEN_CONTROL_RESEARCH.md). Disabled by default; physical validation UNVERIFIED.
plugins {
    kotlin("jvm") version "2.4.10"
}

repositories {
    mavenCentral()
}

dependencies {
    // JSON-RPC for the coding-agent MCP endpoint (agentbridge). Runtime library only; no serialization plugin.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
}

tasks.test {
    useJUnitPlatform()
}

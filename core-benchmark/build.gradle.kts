// Screen-control benchmark: a fixed task set run through the real SupervisedRun gate, scored by checking the phone's
// end state. Only :app's instrumented tests depend on this module (androidTestImplementation), so its harness, which
// presses Approve on the owner's behalf, never ships in the APK. See docs/SCREEN_BENCHMARK.md.
plugins {
    kotlin("jvm") version "2.4.21"
}

repositories {
    mavenCentral()
}

dependencies {
    api(project(":core-screen-adapter"))
    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
}

tasks.test {
    useJUnitPlatform()
}

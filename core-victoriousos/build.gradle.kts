// DroidCommand-AI ↔ VictoriousOS adapter. Pure JVM: the Android Binder transport lives in
// ../android and is copied into droidcommand-AI's :app (needs the Android SDK). Tests here
// prove admission, fallback on a missing service, explicit execution-target selection, and
// Fleet hello/heartbeat extensions — none of this is pushed to droidcommand-AI.
plugins {
    kotlin("jvm")
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
}

tasks.test {
    useJUnitPlatform()
}

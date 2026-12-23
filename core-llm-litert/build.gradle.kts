plugins {
    kotlin("jvm") version "2.5.0"
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(project(":core-agent"))
    implementation(project(":core-llm"))
    // LocalToolProtocol: the same <tool_call> text format and strict parser the GGUF engine uses (plan R1 step 2).
    implementation(project(":core-llm-local"))
    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
}

tasks.test {
    useJUnitPlatform()
}

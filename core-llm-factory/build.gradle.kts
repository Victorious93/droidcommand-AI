plugins {
    kotlin("jvm") version "2.5.0"
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(project(":core-agent"))
    implementation(project(":core-llm"))
    implementation(project(":core-activity"))
    implementation(project(":core-config"))
    implementation(project(":core-remote"))
    implementation(project(":core-llm-anthropic"))
    implementation(project(":core-llm-openai"))
    implementation(project(":core-llm-google"))
    implementation(project(":core-llm-groq"))
    implementation(project(":core-llm-local"))
    implementation(project(":core-llm-litert"))
    api(project(":core-websearch"))
    api(project(":core-rag"))
    // JSON tree parsing only (PC-host model lists and error bodies); no @Serializable types, so no compiler plugin.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    // Cold private PC voice adapter; no application wiring in this draft.
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    // Exercise the real foreground token gate with a fake PC transport, without a production dependency.
    testImplementation(project(":core-voice"))
    testImplementation(testFixtures(project(":core-llm-openai")))
    testImplementation(kotlin("test"))
    // The routed-chat and PC tool tests go through the real allow-list, secure executor, approval and audit path.
    testImplementation(project(":core-security"))
    testImplementation(project(":core-bots"))
}

kotlin {
    jvmToolchain(21)
}

tasks.test {
    useJUnitPlatform()
}

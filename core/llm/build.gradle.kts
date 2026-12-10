import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/*
 * On-device text generation for the Insights summary: a byte-level BPE tokenizer and a greedy decode loop
 * over ONNX Runtime. Pure Kotlin, like core:embedding, so the same code runs in JVM tests, the eval and the app.
 */
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    api(project(":core:model"))
    implementation(libs.serialization.json)
    // Same Java API in both runtimes: the JVM jar (eval, tests) and onnxruntime-android (app) supply it.
    compileOnly(libs.onnxruntime.jvm)

    testImplementation(libs.onnxruntime.jvm)
    testImplementation(platform(libs.junit5.bom))
    testImplementation(libs.junit5.jupiter)
    testRuntimeOnly(libs.junit5.launcher)
    testImplementation(libs.truth)
}

tasks.test {
    useJUnitPlatform()
    systemProperty("llm.dir", rootProject.file("models/llm/qwen0.5b").absolutePath)
    systemProperty("golden.dir", file("golden").absolutePath)
    // The generator test decodes ~40 tokens on CPU: give it room, and show its timing line.
    maxHeapSize = "3g"
    testLogging { showStandardStreams = true }
}

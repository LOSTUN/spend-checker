import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    api(project(":core:categorize"))
    // Same Java API in both runtimes: the JVM jar (eval, tests) and onnxruntime-android (app) supply it.
    compileOnly(libs.onnxruntime.jvm)

    testImplementation(libs.onnxruntime.jvm)
    testImplementation(platform(libs.junit5.bom))
    testImplementation(libs.junit5.jupiter)
    testRuntimeOnly(libs.junit5.launcher)
    testImplementation(libs.truth)
}

sourceSets["test"].resources.srcDir("golden")

tasks.test {
    useJUnitPlatform()
    systemProperty("minilm.dir", rootProject.file("models/minilm").absolutePath)
    systemProperty("golden.file", file("golden/minilm_golden.tsv").absolutePath)
    systemProperty("update.golden", System.getProperty("update.golden") ?: "false")
    inputs.dir(rootProject.file("models/minilm")).optional()
}

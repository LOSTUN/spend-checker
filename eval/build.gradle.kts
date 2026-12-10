import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

application { mainClass.set("com.spendchecker.eval.EvalMainKt") }

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
    // ./gradlew :eval:run --args="--relock" to deliberately re-lock the test set
}

dependencies {
    implementation(project(":core:parsing"))
    implementation(project(":core:categorize"))
    implementation(project(":core:embedding"))
    implementation(project(":core:llm"))
    implementation(libs.serialization.json)
    implementation(libs.onnxruntime.jvm)
    testImplementation(platform(libs.junit5.bom))
    testImplementation(libs.junit5.jupiter)
    testRuntimeOnly(libs.junit5.launcher)
    testImplementation(libs.truth)
}

tasks.test { useJUnitPlatform() }

import com.android.build.api.artifact.SingleArtifact
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.spendchecker.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.spendchecker"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        abortOnError = true
        checkDependencies = true
        // Security-relevant checks are hard errors.
        error += setOf("HardcodedDebugMode", "AllowBackup", "ExportedReceiver")
        // Versions are pinned on purpose: Compose BOM > 2026.09.00 needs SDK platform 37.1 (not installed);
        // Kotlin stays on 2.4.x until KSP/Hilt confirm 2.5 support. Revisit in gradle/libs.versions.toml.
        disable += setOf("GradleDependency", "NewerVersionAvailable")
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core:data"))
    implementation(project(":core:parsing"))
    implementation(project(":core:categorize"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.work)
    implementation(libs.hilt.viewmodel.compose)
    ksp(libs.hilt.androidx.compiler)
    implementation(libs.work.runtime.ktx)
    implementation(libs.coroutines.android)

    testImplementation(platform(libs.junit5.bom))
    testImplementation(libs.junit4)
    testImplementation(libs.truth)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.espresso.core) // >= 3.7 needed on Android 17 (InputManager.getInstance removed)
    androidTestImplementation(libs.truth)
}

// ---- Hard rule: the app must never be able to reach the network. ----
abstract class VerifyNoInternetPermission : DefaultTask() {
    @get:InputFile abstract val mergedManifest: RegularFileProperty

    @TaskAction
    fun verify() {
        val text = mergedManifest.get().asFile.readText()
        val banned = listOf("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE")
        val found = banned.filter { Regex("""<uses-permission[^>]*android:name="$it"""").containsMatchIn(text) }
        if (found.isNotEmpty()) throw GradleException("Merged manifest requests forbidden permissions: $found")
        logger.lifecycle("verifyNoInternetPermission: OK (${mergedManifest.get().asFile.name})")
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val verify = tasks.register<VerifyNoInternetPermission>("verifyNoInternetPermission$name") {
            mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
        }
        afterEvaluate { tasks.findByName("assemble$name")?.dependsOn(verify) }
    }
}
tasks.register("verifyNoInternetPermission") {
    dependsOn("verifyNoInternetPermissionDebug", "verifyNoInternetPermissionRelease")
}
tasks.named("check") { dependsOn("verifyNoInternetPermission") }

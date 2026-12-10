import com.android.build.api.artifact.SingleArtifact
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Release signing: keystore.properties (git-ignored, links to ~/.spendchecker/) holds the key path and password.
val keystoreProps = rootProject.file("keystore.properties")
    .takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    namespace = "com.spendchecker.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.spendchecker"
        minSdk = 31
        targetSdk = 37
        versionCode = 4
        versionName = "0.3.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // One APK per CPU type (ONNX Runtime is 26–45 MB per ABI): testers install only the arm64 one.
    // x86_64 is for Intel-Mac emulators; Apple-silicon emulators use arm64-v8a.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }
    androidResources { noCompress += "onnx" }
    sourceSets["androidTest"].assets.directories += project(":core:embedding").file("golden").path
    signingConfigs {
        if (keystoreProps != null) create("release") {
            storeFile = file(keystoreProps.getProperty("storeFile"))
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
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
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // Compress native libs in the APK: much smaller file to share; extracted once at install.
        jniLibs.useLegacyPackaging = true
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core:data"))
    implementation(project(":core:parsing"))
    implementation(project(":core:categorize"))
    implementation(project(":core:embedding"))
    implementation(libs.onnxruntime.android)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    // Category and payment-mode icons; R8 keeps only the ~25 actually used.
    implementation(libs.compose.material.icons.extended)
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
    androidTestImplementation(project(":core:llm")) // LlmOnDeviceTest only; the app wires core:llm in later
}

// ---- Embedding model files (bge-small) -> APK assets/model/ (downloaded by scripts/fetch_model.sh, not in git) ----
// Must match EmbeddingModel.SHIPPED in core/embedding.
abstract class CopyModelAssets : DefaultTask() {
    @get:InputDirectory abstract val modelDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val src = modelDir.get().asFile
        val files = listOf("model.onnx", "vocab.txt").map { File(src, it) }
        files.filterNot { it.exists() }.takeIf { it.isNotEmpty() }?.let {
            throw GradleException("Model files missing in ${src.name}: ${it.map { f -> f.name }}. Run scripts/fetch_model.sh first.")
        }
        val dest = File(outputDir.get().asFile, "model").apply { deleteRecursively(); mkdirs() }
        files.forEach { it.copyTo(File(dest, it.name), overwrite = true) }
    }
}

val copyModelAssets = tasks.register<CopyModelAssets>("copyModelAssets") {
    modelDir.set(rootProject.layout.projectDirectory.dir("models/bge-small"))
    outputDir.set(layout.buildDirectory.dir("generated/model-assets"))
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
        variant.sources.assets?.addGeneratedSourceDirectory(copyModelAssets, CopyModelAssets::outputDir)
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

// Never hand out an unsigned (uninstallable) release APK by accident.
tasks.matching { it.name == "packageRelease" }.configureEach {
    doFirst {
        if (keystoreProps == null) throw GradleException(
            "Release signing is not set up: keystore.properties is missing. See docs/ARCHITECTURE.md (Signing)."
        )
    }
}

import studio.gamestudio.tasks.ExtractOrtApi
import studio.gamestudio.tasks.PackageExamples

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val withDeviceTests = providers.gradleProperty("withDeviceTests").orNull == "true"
if (withDeviceTests) {
    // Keep opt-in tests out of subsequent default builds, even with incremental compilation.
    layout.buildDirectory.set(layout.projectDirectory.dir("build/device-tests"))
}

android {
    namespace = "studio.handheld.sidebar"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "studio.handheld.sidebar"
        minSdk = 31
        targetSdk = 35
        versionCode = 100002
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        debug {
            isDebuggable = true
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            ndk { abiFilters += "arm64-v8a" }
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // A maintainer signs the reviewed artifact outside the contributor build.
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // The optional native engine bundle is never embedded in the host.
    sourceSets.getByName("main").jniLibs.directories.clear()
    // These suites depend on dedicated devices, hardware fixtures and system state.
    if (withDeviceTests) {
        sourceSets.getByName("androidTest").kotlin.directories.add("src/deviceTest/kotlin")
    }
    androidResources.ignoreAssetsPatterns += listOf("lsfg-shaders", "interpolation", "upscale")
    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

val ortArchive = configurations.create("ortArchive") {
    isCanBeConsumed = false
    isTransitive = false
}

val extractOrtApi = tasks.register<ExtractOrtApi>("extractOrtApi") {
    archive.from(ortArchive)
    expectedSha256.set("cc4cfd72a47703aee65d8e6ce7448fa7488e3fff6556f9d6d354ec1687347cfd")
    outputJar.set(layout.buildDirectory.file("generated/ort/onnxruntime-api.jar"))
}

val packageExamples = tasks.register<PackageExamples>("packageExamples") {
    group = "build"
    description = "Assemble the four community examples for the APK and downloads."
    sourceRoot.set(rootProject.layout.projectDirectory.dir("samples/plugins"))
    outputDir.set(layout.buildDirectory.dir("generated/examples"))
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(packageExamples, PackageExamples::getOutputDir)
}

dependencies {
    add(ortArchive.name, "com.microsoft.onnxruntime:onnxruntime-android-qnn:1.29.0@aar")
    implementation(files(extractOrtApi.flatMap { it.outputJar }))
    implementation("androidx.webkit:webkit:1.17.1")
    implementation("androidx.javascriptengine:javascriptengine:1.1.1")
    implementation(platform("androidx.compose:compose-bom:2025.08.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("androidx.savedstate:savedstate:1.3.1")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.08.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

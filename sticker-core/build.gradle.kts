// Engineered by uncoalesced
plugins {
    id("jacoco")
    alias(libs.plugins.android.library)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.uncoalesced.stickykeys.stickercore"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Room writes each schema version here; the JSON is committed so the next migration can be
// tested against the exact schema it upgrades from.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":native-core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // Animated GIF encoding uses the Rust gif_encoder via :native-core with a
    // pure-Kotlin fallback in Gif89aEncoder.kt (zero extra Maven dependencies).

    // Animated WebP encoding uses Android's built-in Bitmap.compress(WEBP_LOSSY / WEBP)
    // muxed by our pure-Kotlin AnimatedWebPMuxer (zero extra native .so libraries).

    // Play-Services-free on-device subject segmentation (zero telemetry, zero transitive deps).
    // Pinned to 1.23.0 (28.65 MB AAR; ~6.61 MB compressed arm64-v8a, ~6.00 MB armeabi-v7a):
    // first release where both libonnxruntime.so and libonnxruntime4j_jni.so are 16 KB
    // ELF-aligned (PT_LOAD p_align = 0x4000) across arm64-v8a AND armeabi-v7a.
    // sherpa-onnx-static-link-onnxruntime statically links ORT for ARM ABIs, so there is
    // no .so filename collision in shipped arm64-v8a / armeabi-v7a splits.
    implementation(libs.onnxruntime.android)

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.5.0")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.room:room-testing:2.6.1")
}

// Instruction coverage floor for jacocoTestCoverageVerification; see the script below.
extra["coverageMinimum"] = 0.11
apply(from = rootProject.file("gradle/jacoco-module.gradle.kts"))

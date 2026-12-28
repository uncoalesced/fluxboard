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
    implementation(libs.androidx.core.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // For GIF encoding
    implementation("com.shakster:gifkt-jvm:0.3.3")

    // For Animated WebP encoding
    implementation("com.aureusapps.android:webp-android:1.1.2")

    // Play-Services-free on-device subject segmentation (zero telemetry).
    // Pinned to 1.20.0 (~26.6 MB AAR; ~6.0 MB compressed arm64-v8a, ~5.6 MB armeabi-v7a)
    // instead of newer 1.32.0 (~56.6 MB AAR) to keep total installed size well under 100 MB.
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

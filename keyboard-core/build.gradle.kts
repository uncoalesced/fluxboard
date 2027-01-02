// Engineered by uncoalesced
plugins {
    id("jacoco")
    alias(libs.plugins.android.library)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.uncoalesced.stickykeys.keyboardcore"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Tester usage logging is gated by source set, not by a BuildConfig flag: the recording
    // implementation exists only in src/debug and a no-op only in src/release, so it cannot
    // be reached -- even by Hilt's generated factories -- in a stable build. A boolean was
    // tried first and did not hold; see verifyNoUsageLoggingInRelease in the app module.
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
    sourceSets {
        getByName("test") {
            assets.directories.add("src/test/assets")
        }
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

// Opt-in Compose compiler stability report:
//   .\gradlew.bat :keyboard-core:assembleDebug -PcomposeMetrics
// Writes which composables are skippable and which parameters are unstable to
// build/compose-reports. Off by default so ordinary builds stay fast.
composeCompiler {
    stabilityConfigurationFiles.add(
        rootProject.layout.projectDirectory.file("compose_compiler_config.conf"),
    )
    if (project.hasProperty("composeMetrics")) {
        metricsDestination.set(layout.buildDirectory.dir("compose-reports"))
        reportsDestination.set(layout.buildDirectory.dir("compose-reports"))
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    // Incognito indicator icon (Icons.Default.Lock); version from Compose BOM
    implementation("androidx.compose.material:material-icons-core")
    implementation(project(":native-core"))
    implementation(project(":sticker-core"))
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.12.1")
    testImplementation("androidx.test:core:1.5.0")
    testImplementation("androidx.test.ext:junit:1.1.5")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    testImplementation("io.mockk:mockk:1.13.9")
    // Compose semantics assertions run under Robolectric, so accessibility labels,
    // roles and state descriptions are verified on the real semantics tree.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// Instruction coverage floor for jacocoTestCoverageVerification; see the script below.
extra["coverageMinimum"] = 0.43
apply(from = rootProject.file("gradle/jacoco-module.gradle.kts"))

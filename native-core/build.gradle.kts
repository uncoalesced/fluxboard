// Engineered by uncoalesced
import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
}

val skipRust: Boolean =
    providers
        .gradleProperty("skipRust")
        .orNull
        ?.equals("true", ignoreCase = true) == true

val requestedAbis: List<String>? =
    providers
        .gradleProperty("rustAbis")
        .orNull
        ?.split(",")
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.takeIf { it.isNotEmpty() }

val rustCrateDir: File = rootProject.file("rust/fluxboard-core")
val debugJniLibsDir: File =
    layout.buildDirectory
        .dir("generated/jniLibs/debug")
        .get()
        .asFile
val releaseJniLibsDir: File =
    layout.buildDirectory
        .dir("generated/jniLibs/release")
        .get()
        .asFile

fun resolveCargoExecutable(): String {
    val cargoHome = System.getenv("CARGO_HOME")
    if (!cargoHome.isNullOrBlank()) {
        val isWin = System.getProperty("os.name").lowercase().contains("win")
        val exe = File(cargoHome, if (isWin) "bin/cargo.exe" else "bin/cargo")
        if (exe.isFile) return exe.absolutePath
    }
    return "cargo"
}

fun resolveAndroidNdkHome(): String? {
    val explicit = System.getenv("ANDROID_NDK_HOME") ?: System.getenv("ANDROID_NDK_ROOT")
    if (!explicit.isNullOrBlank() && File(explicit).isDirectory) return explicit

    val localProps =
        Properties().apply {
            val file = rootProject.file("local.properties")
            if (file.isFile) file.inputStream().use { load(it) }
        }
    val sdkDir =
        System.getenv("ANDROID_HOME")
            ?: System.getenv("ANDROID_SDK_ROOT")
            ?: localProps.getProperty("sdk.dir")
            ?: return null
    val ndkRoot = File(sdkDir, "ndk")
    if (!ndkRoot.isDirectory) return null
    return ndkRoot
        .listFiles()
        ?.filter { it.isDirectory }
        ?.maxByOrNull { it.name }
        ?.absolutePath
}

fun registerRustBuildTask(
    taskName: String,
    abis: List<String>,
    isRelease: Boolean,
    outputDir: File,
) = tasks.register<Exec>(taskName) {
    group = "build"
    description = "Builds rust/fluxboard-core via cargo-ndk for ABIs: ${abis.joinToString(",")}"
    enabled = !skipRust

    workingDir = rustCrateDir
    inputs.file(rustCrateDir.resolve("Cargo.toml"))
    inputs.file(rustCrateDir.resolve(".cargo/config.toml"))
    inputs.dir(rustCrateDir.resolve("src"))
    inputs.property("abis", abis.joinToString(","))
    inputs.property("isRelease", isRelease)
    val cargoLock = rustCrateDir.resolve("Cargo.lock")
    if (cargoLock.isFile) {
        inputs.file(cargoLock)
    }
    outputs.dir(outputDir)

    val args = mutableListOf(resolveCargoExecutable(), "ndk")
    for (abi in abis) {
        args.add("-t")
        args.add(abi)
    }
    args.add("-o")
    args.add(outputDir.absolutePath)
    args.add("build")
    args.add("--lib")
    if (isRelease) {
        args.add("--release")
    }
    commandLine(args)

    doFirst {
        outputDir.mkdirs()
        resolveAndroidNdkHome()?.let { ndkHome ->
            environment("ANDROID_NDK_HOME", ndkHome)
        }
        System.getenv("CARGO_HOME")?.takeIf { it.isNotBlank() }?.let { cargoHome ->
            environment("CARGO_HOME", cargoHome)
            val cargoBin = File(cargoHome, "bin").absolutePath
            val pathKey =
                System.getenv().keys.firstOrNull { it.equals("PATH", ignoreCase = true) }
                    ?: "PATH"
            val currentPath = System.getenv(pathKey).orEmpty()
            if (!currentPath.contains(cargoBin)) {
                environment(pathKey, "$cargoBin${File.pathSeparator}$currentPath")
            }
        }
        System.getenv("RUSTUP_HOME")?.takeIf { it.isNotBlank() }?.let {
            environment("RUSTUP_HOME", it)
        }
    }
}

val debugAbis = requestedAbis ?: listOf("arm64-v8a", "armeabi-v7a")
val releaseAbis = requestedAbis ?: listOf("arm64-v8a", "armeabi-v7a")

val buildRustDebug =
    registerRustBuildTask(
        taskName = "buildRustDebug",
        abis = debugAbis,
        isRelease = false,
        outputDir = debugJniLibsDir,
    )

val buildRustRelease =
    registerRustBuildTask(
        taskName = "buildRustRelease",
        abis = releaseAbis,
        isRelease = true,
        outputDir = releaseJniLibsDir,
    )

android {
    namespace = "com.uncoalesced.stickykeys.nativecore"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    sourceSets {
        getByName("debug") {
            jniLibs.directories.add(debugJniLibsDir.absolutePath)
        }
        getByName("release") {
            jniLibs.directories.add(releaseJniLibsDir.absolutePath)
        }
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

tasks.configureEach {
    if (!skipRust) {
        when (name) {
            "mergeDebugJniLibFolders" -> dependsOn(buildRustDebug)
            "mergeReleaseJniLibFolders" -> dependsOn(buildRustRelease)
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

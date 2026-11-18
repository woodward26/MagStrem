import java.util.Properties

plugins {
    alias(libs.plugins.magstrem.jvm.library)
}

/*
 * The native core (rust_core/, Rust) for the playlist and guide parsers.
 *
 *  - cargoAndroid: cargo-ndk builds libmagstrem_core.so for arm64-v8a and armeabi-v7a (API 26, 16 KB pages) into
 *    build/jniLibs; the app packages that folder.
 *  - cargoHost: cargo builds the library for this machine, so the JVM tests run the native parsers too.
 *
 * Needs a Rust toolchain with the two Android targets, cargo-ndk and the Android NDK (version below, from the SDK
 * folder in local.properties or ANDROID_HOME). See docs/NATIVE.md.
 */
val rustDir = rootProject.layout.projectDirectory.dir("rust_core")
val ndkVersion = providers.gradleProperty("magstrem.ndkVersion").orElse("29.0.14206865")
val sdkDir: String? = run {
    val f = rootProject.file("local.properties")
    val fromFile = if (f.exists()) Properties().apply { f.inputStream().use(::load) }.getProperty("sdk.dir") else null
    fromFile ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
}
val cargo = providers.environmentVariable("CARGO").orElse("cargo")
val rustSources = fileTree(rustDir) { include("src/**", "Cargo.toml", "Cargo.lock") }

val hostLibName = when {
    System.getProperty("os.name").lowercase().contains("mac") -> "libmagstrem_core.dylib"
    System.getProperty("os.name").lowercase().contains("win") -> "magstrem_core.dll"
    else -> "libmagstrem_core.so"
}
val hostLib = rustDir.file("target/release/$hostLibName")

val cargoHost = tasks.register<Exec>("cargoHost") {
    group = "build"
    description = "Builds the native parsers for this machine (used by the JVM tests)."
    inputs.files(rustSources)
    outputs.file(hostLib)
    workingDir(rustDir)
    commandLine(cargo.get(), "build", "--release", "--locked")
}

val jniOut = layout.buildDirectory.dir("jniLibs")
val cargoAndroid = tasks.register<Exec>("cargoAndroid") {
    group = "build"
    description = "Builds libmagstrem_core.so for arm64-v8a and armeabi-v7a with cargo-ndk."
    inputs.files(rustSources)
    inputs.property("ndkVersion", ndkVersion)
    outputs.dir(jniOut)
    workingDir(rustDir)
    // Plain values only below: the task is stored in the configuration cache.
    val ndkV = ndkVersion.get()
    val ndkHome: String = System.getenv("ANDROID_NDK_HOME") ?: sdkDir?.let { "$it/ndk/$ndkV" } ?: ""
    val outDir: File = jniOut.get().asFile
    doFirst {
        check(ndkHome.isNotEmpty() && File(ndkHome).isDirectory) {
            "Android NDK $ndkV not found (set ANDROID_NDK_HOME, or install it: sdkmanager \"ndk;$ndkV\")"
        }
        outDir.deleteRecursively()
    }
    environment("ANDROID_NDK_HOME", ndkHome)
    // 16 KB pages (Android 15+ devices): every LOAD segment aligned to 16 KB.
    environment("RUSTFLAGS", "-C link-arg=-Wl,-z,max-page-size=16384")
    commandLine(cargo.get(), "ndk", "-t", "arm64-v8a", "-t", "armeabi-v7a", "-P", "26", "-o", outDir.absolutePath, "build", "--release", "--locked")
}

tasks.withType<Test>().configureEach {
    dependsOn(cargoHost)
    systemProperty("magstrem.native.lib", hostLib.asFile.absolutePath)
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.truth)
}

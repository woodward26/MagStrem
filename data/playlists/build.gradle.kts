plugins {
    alias(libs.plugins.magstrem.jvm.library)
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:native"))
    implementation(project(":core:common"))
    implementation(project(":core:matching"))
    implementation(libs.kotlinx.serialization.json)
    // XSPF is XML: the XmlPull API ships in the Android framework, so it is compileOnly here.
    compileOnly(libs.xmlpull)
    testImplementation(libs.kxml2)
    testImplementation(libs.xmlpull)
}

// Parsers must stream: the scale tests feed inputs larger than comfortable for this heap.
tasks.withType<Test>().configureEach { maxHeapSize = "96m" }

// Every parser test runs twice: with the native parser (the library built for this machine), and with the Kotlin
// parser, the native library deliberately broken (a path that does not exist), which also proves the fallback.
val hostNativeLib = rootProject.file("rust_core/target/release/" + when {
    System.getProperty("os.name").lowercase().contains("mac") -> "libmagstrem_core.dylib"
    System.getProperty("os.name").lowercase().contains("win") -> "magstrem_core.dll"
    else -> "libmagstrem_core.so"
}).absolutePath
tasks.named<Test>("test") {
    dependsOn(":core:native:cargoHost")
    systemProperty("magstrem.native.lib", hostNativeLib)
    systemProperty("magstrem.expect.engine", "native")
}
val testKotlinParsers = tasks.register<Test>("testKotlinParsers") {
    description = "Runs the parser tests with the native library unavailable (Kotlin fallback)."
    group = "verification"
    val main = tasks.named<Test>("test").get()
    testClassesDirs = main.testClassesDirs
    classpath = main.classpath
    systemProperty("magstrem.native.lib", "/nonexistent/libmagstrem_core_broken.so")
    systemProperty("magstrem.expect.engine", "kotlin")
}
tasks.named("test") { finalizedBy(testKotlinParsers) }
tasks.named("check") { dependsOn(testKotlinParsers) }

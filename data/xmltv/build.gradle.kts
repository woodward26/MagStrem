plugins {
    alias(libs.plugins.magstrem.jvm.library)
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))
    compileOnly(libs.xmlpull)
    testImplementation(libs.kxml2)
    testImplementation(libs.xmlpull)
}

// Parsers must stream: the scale tests feed inputs larger than this heap.
tasks.withType<Test>().configureEach { maxHeapSize = "96m" }

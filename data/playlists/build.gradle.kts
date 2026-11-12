plugins {
    alias(libs.plugins.magstrem.jvm.library)
}

dependencies {
    api(project(":core:model"))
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

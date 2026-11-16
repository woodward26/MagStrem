plugins {
    alias(libs.plugins.magstrem.jvm.library)
}

dependencies {
    api(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.okhttp.mockwebserver)
}

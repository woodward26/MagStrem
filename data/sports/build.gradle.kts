plugins {
    alias(libs.plugins.magstrem.jvm.library)
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.okhttp.mockwebserver)
}

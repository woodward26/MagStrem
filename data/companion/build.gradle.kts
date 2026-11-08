plugins {
    alias(libs.plugins.magstrem.jvm.library)
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
}

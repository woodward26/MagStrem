plugins {
    alias(libs.plugins.magstrem.android.feature)
}

android {
    namespace = "com.magstrem.feature.settings"
}

dependencies {
    implementation(project(":core:player"))
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.zxing.core)
}

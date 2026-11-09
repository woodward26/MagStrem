plugins {
    alias(libs.plugins.magstrem.android.feature)
}

android {
    namespace = "com.magstrem.feature.epg"
}
dependencies {
    implementation(project(":core:player"))
}

plugins {
    alias(libs.plugins.magstrem.android.feature)
}

android {
    namespace = "com.magstrem.feature.vod"
}

dependencies {
    implementation(project(":core:player"))
    implementation(project(":core:mpv"))
}

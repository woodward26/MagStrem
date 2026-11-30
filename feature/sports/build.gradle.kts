plugins {
    alias(libs.plugins.magstrem.android.feature)
}

android {
    namespace = "com.magstrem.feature.sports"
}

dependencies {
    // The hub's game window plays a channel and hands the running player to full screen (and back).
    implementation(project(":core:player"))
}

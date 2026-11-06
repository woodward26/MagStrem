plugins {
    alias(libs.plugins.magstrem.android.feature)
}

android {
    namespace = "com.magstrem.feature.livetv"
}

dependencies {
    implementation(project(":core:player"))
}

plugins {
    alias(libs.plugins.magstrem.android.feature)
}

android {
    namespace = "com.magstrem.feature.home"
}

dependencies {
    implementation(project(":core:player"))
}

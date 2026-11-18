plugins {
    alias(libs.plugins.magstrem.android.feature)
}

android {
    namespace = "com.magstrem.feature.details"
}

dependencies {
    implementation(project(":core:player"))
}

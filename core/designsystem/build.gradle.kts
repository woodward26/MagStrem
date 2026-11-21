plugins {
    alias(libs.plugins.magstrem.android.library)
    alias(libs.plugins.magstrem.android.compose)
}

android {
    namespace = "com.magstrem.core.designsystem"
}

dependencies {
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.tv.material)
    api(libs.androidx.compose.foundation)
    api(libs.androidx.compose.material.icons.core)
    api(libs.coil.compose)
    implementation(libs.androidx.palette.ktx)
    implementation(libs.zxing.core)
    implementation(libs.androidx.activity.compose)
    implementation(project(":core:common"))
    api(project(":core:model"))
}

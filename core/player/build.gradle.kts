plugins {
    alias(libs.plugins.magstrem.android.library)
    alias(libs.plugins.magstrem.android.compose)
    alias(libs.plugins.magstrem.hilt)
}

android {
    namespace = "com.magstrem.core.player"
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))
    api(project(":core:playback"))
    api(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.media3.session)
    implementation(libs.nextlib.media3ext)
    api(libs.androidx.media3.ui)
    implementation(libs.okhttp)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.media3.test.utils.robolectric)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
}

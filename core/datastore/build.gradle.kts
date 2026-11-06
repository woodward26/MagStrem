plugins {
    alias(libs.plugins.magstrem.android.library)
    alias(libs.plugins.magstrem.hilt)
}

android {
    namespace = "com.magstrem.core.datastore"
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))
    api(libs.androidx.datastore.preferences)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}

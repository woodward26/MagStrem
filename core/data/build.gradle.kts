plugins {
    alias(libs.plugins.magstrem.android.library)
    alias(libs.plugins.magstrem.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.magstrem.core.data"
}

dependencies {
    api(project(":core:model"))
    api(project(":core:common"))
    implementation(project(":core:matching"))
    api(project(":core:playback"))
    api(project(":core:recommendations"))
    api(project(":data:companion"))
    implementation(project(":core:database"))
    api(project(":core:datastore"))
    implementation(project(":data:playlists"))
    implementation(project(":core:native"))
    implementation(project(":data:xmltv"))
    implementation(project(":data:xtream"))
    api(project(":data:metadata"))
    api(project(":data:wetrakr"))
    api(project(":data:mediaservers"))
    implementation(project(":data:addons"))
    implementation(project(":data:sports"))
    api(project(":data:recording"))
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kxml2)
    testImplementation(libs.androidx.work.testing)
}

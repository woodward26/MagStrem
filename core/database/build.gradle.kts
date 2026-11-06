plugins {
    alias(libs.plugins.magstrem.android.library)
    alias(libs.plugins.magstrem.hilt)
    alias(libs.plugins.room)
}

android {
    namespace = "com.magstrem.core.database"
    // MigrationTestHelper reads exported schemas from test assets (Robolectric unit tests).
    sourceSets.getByName("test").assets.srcDir("$projectDir/schemas")
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    api(project(":core:model"))
    api(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.room.testing)
}

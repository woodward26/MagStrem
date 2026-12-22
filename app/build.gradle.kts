import java.time.Duration

plugins {
    alias(libs.plugins.magstrem.android.application)
    alias(libs.plugins.magstrem.android.compose)
    alias(libs.plugins.magstrem.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.magstrem.tv"

    defaultConfig {
        applicationId = "com.magstrem.tv"
        versionCode = 126
        versionName = "0.102.1"
        // Android TV devices are ARM. FFmpeg's native libraries cost ~7-8 MB per ABI, so x86/x86_64 are left
        // out (add them back to run on an x86 emulator).
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // Each UI test is named in the log as it starts and ends, so a test that stalls on a CI machine is known.
            test.testLogging {
                events(org.gradle.api.tasks.testing.logging.TestLogEvent.STARTED, org.gradle.api.tasks.testing.logging.TestLogEvent.PASSED,
                    org.gradle.api.tasks.testing.logging.TestLogEvent.FAILED, org.gradle.api.tasks.testing.logging.TestLogEvent.SKIPPED)
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
            // Backstop: the whole app suite takes about 12 minutes; one that has not ended in 35 has stalled (each UI test
            // also has its own 5-minute watchdog). Failing here leaves the CI job time to report it.
            test.timeout.set(Duration.ofMinutes(35))
        }
    }

    // The native parsers (rust_core/, built by :core:native:cargoAndroid for both ABIs above).
    sourceSets["main"].jniLibs.srcDir(project(":core:native").layout.buildDirectory.dir("jniLibs").get().asFile)

    // Release signing comes from the environment (CI secrets or a developer's machine), never from the repo:
    // MAGSTREM_KEYSTORE (path), MAGSTREM_KEYSTORE_PASSWORD, MAGSTREM_KEY_ALIAS, MAGSTREM_KEY_PASSWORD.
    // Without them the release APK is built unsigned.
    val keystore = providers.environmentVariable("MAGSTREM_KEYSTORE").orNull?.takeIf { it.isNotBlank() }
    val releaseSigning = keystore?.let { path ->
        signingConfigs.create("release") {
            storeFile = file(path)
            storePassword = providers.environmentVariable("MAGSTREM_KEYSTORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("MAGSTREM_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("MAGSTREM_KEY_PASSWORD").get()
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            releaseSigning?.let { signingConfig = it }
        }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:data"))
    implementation(project(":core:player"))
    implementation(project(":feature:home"))
    implementation(project(":feature:livetv"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:profiles"))
    implementation(project(":feature:epg"))
    implementation(project(":feature:search"))
    implementation(project(":feature:library"))
    implementation(project(":feature:details"))
    implementation(project(":feature:vod"))
    implementation(project(":feature:sports"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coil.network.okhttp)

    // App-level tests: Robolectric + Hilt + Compose UI driven with remote (D-pad) key events.
    testImplementation(libs.robolectric)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.media3.test.utils.robolectric)
    testImplementation(libs.hilt.android.testing)
    kspTest(libs.hilt.compiler)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    // Leak detection in debug builds on real devices (never in release).
    debugImplementation(libs.leakcanary.android)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.truth)
}

// Package the native parsers: build them before the APK's native libraries are merged.
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach { dependsOn(":core:native:cargoAndroid") }

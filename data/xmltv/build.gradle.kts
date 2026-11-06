plugins {
    alias(libs.plugins.magstrem.jvm.library)
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))
    compileOnly(libs.xmlpull)
    testImplementation(libs.kxml2)
    testImplementation(libs.xmlpull)
}

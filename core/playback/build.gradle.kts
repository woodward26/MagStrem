plugins {
    alias(libs.plugins.magstrem.jvm.library)
}

dependencies {
    api(project(":core:model"))
    api(project(":core:common"))
}

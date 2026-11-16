import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun VersionCatalog.lib(alias: String): Provider<MinimalExternalModuleDependency> =
    findLibrary(alias).orElseThrow { IllegalStateException("Missing library alias '$alias' in libs.versions.toml") }

internal fun VersionCatalog.int(alias: String): Int =
    findVersion(alias).orElseThrow { IllegalStateException("Missing version '$alias'") }.requiredVersion.toInt()

/**
 * Shared Kotlin compiler settings for both Android (built-in Kotlin) and JVM modules. [coroutinesOptIn]: the
 * experimental-coroutines opt-in, for modules that have coroutines (the Android ones); pure JVM modules do not, and
 * the compiler warns about an opt-in marker it cannot find.
 */
internal fun Project.configureKotlinCompile(coroutinesOptIn: Boolean = true) {
    tasks.withType<KotlinJvmCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            freeCompilerArgs.add("-Xjsr305=strict")
            if (coroutinesOptIn) freeCompilerArgs.add("-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi")
        }
    }
}

/**
 * Robolectric downloads android-all jars itself (not via Gradle). Allow overriding its Maven repo with
 * the `robolectric.repoUrl` Gradle property for networks where Maven Central is rate limited.
 */
internal fun Project.configureRobolectricRepo() {
    val repo = providers.gradleProperty("robolectric.repoUrl")
    tasks.withType<Test>().configureEach {
        if (repo.isPresent) systemProperty("robolectric.dependency.repo.url", repo.get())
        // AGP registers test resources for every module, so UI-only modules with no unit tests yet would
        // otherwise fail the build. Coverage gaps are tracked in docs/STATUS.md instead.
        failOnNoDiscoveredTests.set(false)
    }
}

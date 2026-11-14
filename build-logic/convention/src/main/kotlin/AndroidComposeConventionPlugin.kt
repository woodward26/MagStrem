import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.findByType

/** Enables Compose (Compose compiler plugin + BOM) on an Android application or library module. */
class AndroidComposeConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
        extensions.findByType<LibraryExtension>()?.buildFeatures?.compose = true
        extensions.findByType<ApplicationExtension>()?.buildFeatures?.compose = true
        // Immutable model classes from non-Compose modules are declared stable in one shared file.
        extensions.findByType<org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension>()
            ?.let { compose ->
                compose.stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose_stability_config.conf"))
                // `-PcomposeReports=true` writes the compiler's stability and skippability reports per module
                // (build/compose-reports), the starting point of a recomposition audit. Off by default.
                if (providers.gradleProperty("composeReports").orNull == "true") {
                    compose.reportsDestination.set(layout.buildDirectory.dir("compose-reports"))
                    compose.metricsDestination.set(layout.buildDirectory.dir("compose-metrics"))
                }
            }
        dependencies {
            val bom = libs.lib("androidx-compose-bom")
            add("implementation", platform(bom))
            add("implementation", libs.lib("androidx-compose-ui"))
            add("implementation", libs.lib("androidx-compose-foundation"))
            add("implementation", libs.lib("androidx-compose-ui-tooling-preview"))
            add("implementation", libs.lib("androidx-tv-material"))
            add("debugImplementation", libs.lib("androidx-compose-ui-tooling"))
        }
    }
}

import app.luma.buildlogic.lib
import app.luma.buildlogic.libs
import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension

/**
 * Compose for an Android application or library. Apply after `luma.android.application` /
 * `luma.android.library`.
 *
 * Compiler reports: `./gradlew assembleRelease -Pluma.composeReports=true` writes stability and
 * skippability reports to `build/compose-reports` and `build/compose-metrics`.
 */
class AndroidComposeConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("org.jetbrains.kotlin.plugin.compose")

            pluginManager.withPlugin("com.android.application") {
                extensions.configure<ApplicationExtension> { buildFeatures.compose = true }
            }
            pluginManager.withPlugin("com.android.library") {
                extensions.configure<LibraryExtension> { buildFeatures.compose = true }
            }

            extensions.configure<ComposeCompilerGradlePluginExtension> {
                // Marks pure-Kotlin :core:model types stable; see the file for the contract.
                stabilityConfigurationFiles.add(
                    isolated.rootProject.projectDirectory.file("compose-stability.conf")
                )
                // Optional per-module additions (e.g. core/designsystem/compose-stability.conf).
                val moduleConf = layout.projectDirectory.file("compose-stability.conf")
                if (moduleConf.asFile.exists()) stabilityConfigurationFiles.add(moduleConf)
                val reports = providers.gradleProperty("luma.composeReports").orNull == "true"
                if (reports) {
                    reportsDestination.set(layout.buildDirectory.dir("compose-reports"))
                    metricsDestination.set(layout.buildDirectory.dir("compose-metrics"))
                }
            }

            dependencies {
                val bom = platform(libs.lib("androidx-compose-bom"))
                add("implementation", bom)
                add("androidTestImplementation", bom)
                add("implementation", libs.lib("androidx-compose-ui-tooling-preview"))
                add("debugImplementation", libs.lib("androidx-compose-ui-tooling"))
            }
        }
    }
}

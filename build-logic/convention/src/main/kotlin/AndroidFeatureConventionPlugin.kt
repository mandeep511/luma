import app.luma.buildlogic.lib
import app.luma.buildlogic.libs
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies

/**
 * A feature module: Compose UI + Metro-injected ViewModels + a serializable Navigation 3 route.
 *
 * Rules: features never depend on other features. Cross-feature navigation is a callback the
 * feature exposes (e.g. `onOpenMedia(id)`), resolved by `:app` which owns the back stack.
 */
class AndroidFeatureConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("luma.android.library")
            pluginManager.apply("luma.android.compose")
            pluginManager.apply("luma.metro")
            pluginManager.apply("org.jetbrains.kotlin.plugin.serialization")

            dependencies {
                add("implementation", project(":core:common"))
                add("implementation", project(":core:data"))
                add("implementation", project(":core:designsystem"))
                add("implementation", project(":core:imageloading"))
                add("implementation", project(":core:model"))

                add("implementation", libs.lib("androidx-compose-foundation"))
                add("implementation", libs.lib("androidx-lifecycle-runtime-compose"))
                add("implementation", libs.lib("androidx-lifecycle-viewmodel-compose"))
                add("implementation", libs.lib("androidx-navigation3-runtime"))
                add("implementation", libs.lib("kotlinx-collections-immutable"))
                add("implementation", libs.lib("kotlinx-serialization-core"))
                add("implementation", libs.lib("metrox-viewmodel"))
                add("implementation", libs.lib("metrox-viewmodel-compose"))

                add("androidTestImplementation", libs.lib("androidx-compose-ui-test-junit4"))
                add("debugImplementation", libs.lib("androidx-compose-ui-test-manifest"))
            }
        }
    }
}

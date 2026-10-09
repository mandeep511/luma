import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Metro compile-time DI. The Gradle plugin adds the runtime and the compiler plugin; graphs are
 * generated during Kotlin compilation (no KSP/kapt pass, no reflection, no startup scanning).
 *
 * Scope convention: `AppScope` for process singletons; contribute bindings with
 * `@ContributesBinding(AppScope::class)` next to the implementation, never in :app.
 */
class MetroConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("dev.zacsweers.metro")
    }
}

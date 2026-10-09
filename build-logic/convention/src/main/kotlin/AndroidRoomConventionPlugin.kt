import androidx.room3.gradle.RoomExtension
import app.luma.buildlogic.lib
import app.luma.buildlogic.libs
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies

/**
 * Room 3 (KSP-only, coroutine-first, SQLiteDriver-based) with the bundled SQLite driver, so SQLite
 * version/FTS5 availability do not depend on the device's platform SQLite. Exported schemas are
 * committed under `<module>/schemas` for migration tests.
 */
class AndroidRoomConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("androidx.room3")
            pluginManager.apply("com.google.devtools.ksp")

            extensions.configure<RoomExtension> {
                schemaDirectory(layout.projectDirectory.dir("schemas"))
            }

            dependencies {
                add("implementation", libs.lib("androidx-room3-runtime"))
                add("implementation", libs.lib("androidx-room3-paging"))
                add("implementation", libs.lib("androidx-sqlite-bundled"))
                add("ksp", libs.lib("androidx-room3-compiler"))
            }
        }
    }
}

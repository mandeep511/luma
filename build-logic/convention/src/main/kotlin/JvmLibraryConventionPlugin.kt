import app.luma.buildlogic.LUMA_JAVA_VERSION
import app.luma.buildlogic.addLumaPerformanceLint
import app.luma.buildlogic.addUnitTestDependencies
import app.luma.buildlogic.configureKotlin
import app.luma.buildlogic.configureLumaLint
import app.luma.buildlogic.configureTestTempDir
import com.android.build.api.dsl.Lint
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.kotlin.dsl.configure

/** Pure Kotlin/JVM module: no Android framework, unit-testable on the host, fastest to build. */
class JvmLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("org.jetbrains.kotlin.jvm")
            // Without the lint plugin, :app's checkDependencies treats this module as an external
            // jar and never analyzes its sources.
            pluginManager.apply("com.android.lint")
            addLumaPerformanceLint()
            extensions.configure<JavaPluginExtension> {
                sourceCompatibility = LUMA_JAVA_VERSION
                targetCompatibility = LUMA_JAVA_VERSION
            }
            extensions.configure<Lint> { configureLumaLint() }
            configureKotlin()
            addUnitTestDependencies()
            configureTestTempDir()
        }
    }
}

import app.luma.buildlogic.LUMA_JAVA_VERSION
import app.luma.buildlogic.addLumaPerformanceLint
import app.luma.buildlogic.addUnitTestDependencies
import app.luma.buildlogic.compileSdkVersion
import app.luma.buildlogic.configureKotlin
import app.luma.buildlogic.configureLumaLint
import app.luma.buildlogic.configureTestTempDir
import app.luma.buildlogic.lumaNamespace
import app.luma.buildlogic.minSdkVersion
import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/**
 * `com.android.library` with namespace derived from the Gradle path (`:core:media` ->
 * `app.luma.core.media`), shared SDK levels, Java/Kotlin targets and lint.
 */
class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.library")
            addLumaPerformanceLint()

            extensions.configure<LibraryExtension> {
                namespace = lumaNamespace()
                compileSdk = compileSdkVersion
                defaultConfig {
                    minSdk = minSdkVersion
                    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                }
                compileOptions {
                    sourceCompatibility = LUMA_JAVA_VERSION
                    targetCompatibility = LUMA_JAVA_VERSION
                }
                lint { configureLumaLint() }
                testOptions { unitTests.isReturnDefaultValues = true }
            }
            configureKotlin()
            addUnitTestDependencies()
            configureTestTempDir()
        }
    }
}

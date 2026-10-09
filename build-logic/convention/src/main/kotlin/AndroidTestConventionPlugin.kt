import app.luma.buildlogic.LUMA_JAVA_VERSION
import app.luma.buildlogic.compileSdkVersion
import app.luma.buildlogic.configureKotlin
import app.luma.buildlogic.lumaNamespace
import app.luma.buildlogic.minSdkVersion
import app.luma.buildlogic.targetSdkVersion
import com.android.build.api.dsl.TestExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/**
 * `com.android.test` module that instruments `:app` from outside (Macrobenchmark, Baseline Profile
 * generation). Self-instrumenting so it can drive a release-like, non-debuggable target.
 */
class AndroidTestConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.test")

            extensions.configure<TestExtension> {
                namespace = lumaNamespace()
                compileSdk = compileSdkVersion
                targetProjectPath = ":app"
                defaultConfig {
                    minSdk = minSdkVersion
                    targetSdk = targetSdkVersion
                    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                }
                compileOptions {
                    sourceCompatibility = LUMA_JAVA_VERSION
                    targetCompatibility = LUMA_JAVA_VERSION
                }
                experimentalProperties["android.experimental.self-instrumenting"] = true
            }
            configureKotlin()
        }
    }
}

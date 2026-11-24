import app.luma.buildlogic.LUMA_JAVA_VERSION
import app.luma.buildlogic.addLumaPerformanceLint
import app.luma.buildlogic.addUnitTestDependencies
import app.luma.buildlogic.compileSdkVersion
import app.luma.buildlogic.configureKotlin
import app.luma.buildlogic.configureLumaLint
import app.luma.buildlogic.configureTestTempDir
import app.luma.buildlogic.minSdkVersion
import app.luma.buildlogic.targetSdkVersion
import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/** `com.android.application` + SDK levels, Java/Kotlin targets, lint. Build types live in :app. */
class AndroidApplicationConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.application")
            addLumaPerformanceLint()

            extensions.configure<ApplicationExtension> {
                compileSdk = compileSdkVersion
                defaultConfig {
                    minSdk = minSdkVersion
                    targetSdk = targetSdkVersion
                    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                }
                compileOptions {
                    sourceCompatibility = LUMA_JAVA_VERSION
                    targetCompatibility = LUMA_JAVA_VERSION
                }
                // Real WorkManager database tests need its merged Android bool resources.
                testOptions { unitTests.isIncludeAndroidResources = true }
                lint {
                    configureLumaLint()
                    // The app lints its whole dependency graph, so one baseline covers every
                    // module.
                    checkDependencies = true
                    baseline = file("lint-baseline.xml")
                }
                buildTypes.configureEach {
                    if (name == "release" || name == "benchmark") {
                        val telemetryRule =
                            if (providers.gradleProperty("lumaTelemetry").orNull == "off")
                                "telemetry-off.pro"
                            else "telemetry-release.pro"
                        proguardFiles(rootProject.file("core/telemetry/r8/$telemetryRule"))
                    }
                }
                packaging {
                    resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
                    // LiteRT-LM NPU dispatch loads libraries from nativeLibraryDir by filename.
                    jniLibs.useLegacyPackaging = true
                }
            }
            configureKotlin()
            addUnitTestDependencies()
            configureTestTempDir()
        }
    }
}

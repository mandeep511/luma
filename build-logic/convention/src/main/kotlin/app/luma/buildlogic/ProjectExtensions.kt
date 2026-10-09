package app.luma.buildlogic

import com.android.build.api.dsl.Lint
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun VersionCatalog.version(alias: String): String =
    findVersion(alias).get().requiredVersion

internal fun VersionCatalog.lib(alias: String): Provider<MinimalExternalModuleDependency> =
    findLibrary(alias).get()

internal val Project.compileSdkVersion: Int
    get() = libs.version("androidCompileSdk").toInt()

internal val Project.minSdkVersion: Int
    get() = libs.version("androidMinSdk").toInt()

internal val Project.targetSdkVersion: Int
    get() = libs.version("androidTargetSdk").toInt()

internal val LUMA_JAVA_VERSION = JavaVersion.VERSION_17

/** `:core:database` -> `app.luma.core.database`; `:feature:all` -> `app.luma.feature.all`. */
internal fun Project.lumaNamespace(): String =
    "app.luma." + path.removePrefix(":").replace(':', '.').replace('-', '_')

/** Kotlin settings shared by Android (built-in Kotlin) and pure-JVM modules. */
internal fun Project.configureKotlin() {
    val warningsAsErrors =
        providers.gradleProperty("luma.warningsAsErrors").map(String::toBoolean).orElse(false)
    tasks.withType<KotlinJvmCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.fromTarget(libs.version("jvmTarget")))
            allWarningsAsErrors.set(warningsAsErrors)
        }
    }
}

/** Unit-test deps every module gets. Instrumented tests are opt-in per module. */
internal fun Project.addUnitTestDependencies() {
    dependencies.add("testImplementation", libs.lib("junit4"))
    dependencies.add("testImplementation", libs.lib("kotlinx-coroutines-test"))
    dependencies.add("testImplementation", libs.lib("turbine"))
}

internal fun Lint.configureLumaLint() {
    abortOnError = true
    checkReleaseBuilds = true
    warningsAsErrors = false
    // Versions are bumped deliberately from the catalog; these checks need network and add noise.
    disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
    sarifReport = true
}

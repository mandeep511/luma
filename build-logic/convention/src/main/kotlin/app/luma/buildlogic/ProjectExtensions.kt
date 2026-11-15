package app.luma.buildlogic

import com.android.build.api.dsl.Lint
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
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

/**
 * Keep every JVM test's `java.io.tmpdir` inside the module build directory.
 *
 * Why: `Files.createTempDirectory(...)` in a test used to land in the machine-wide `%TEMP%`, and a
 * forgotten fixture lived there forever. Model tests made it expensive: a single
 * `RandomAccessFile.setLength(387_710_976)` allocates the real clusters, so repeated runs left
 * dozens of `models*` / `acceleration*` directories holding tens of gigabytes. Pointing the test
 * JVM at `build/test-tmp/<task>` makes every leak local to the build, reclaimed by `clean`, and the
 * per-task start delete stops the directory growing across incremental runs.
 *
 * Tests should still delete what they create (prefer JUnit's `TemporaryFolder` or the shared
 * `TestFs` helper in `core/ml`); this is the safety net, not a licence to leak.
 */
internal fun Project.configureTestTempDir() {
    tasks.withType<Test>().configureEach {
        val tmp = layout.buildDirectory.dir("test-tmp/$name").get().asFile
        doFirst {
            tmp.deleteRecursively()
            tmp.mkdirs()
        }
        doLast { tmp.deleteRecursively() }
        systemProperty("java.io.tmpdir", tmp.absolutePath)
    }
}

internal fun Lint.configureLumaLint() {
    abortOnError = true
    checkReleaseBuilds = true
    warningsAsErrors = false
    // Versions are bumped deliberately from the catalog; these checks need network and add noise.
    disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
    sarifReport = true
}

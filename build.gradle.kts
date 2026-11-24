// Root build: declares plugin versions once (apply false) so every module shares one classloader
// and one Kotlin Gradle Plugin version. With AGP 9 built-in Kotlin, having KGP here also pins the
// Kotlin compiler version AGP uses. Module configuration lives in build-logic convention plugins.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.androidx.baselineprofile) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.metro) apply false
    alias(libs.plugins.room3) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.spotless)
}

spotless {
    // LF everywhere, matching .editorconfig and .gitattributes. The default GIT_ATTRIBUTES policy
    // follows the machine's core.autocrlf (true on Windows Git), so results differed per machine,
    // and resolving it walked the whole repository.
    lineEndings = com.diffplug.spotless.LineEnding.UNIX
    // ktfmt (kotlinlang style) is the single formatter; .editorconfig mirrors it for IDEs.
    val ktfmtVersion = libs.versions.ktfmt.get()
    // Only Gradle source roots: a repo-wide "**" glob also walks ml/ (multi-GB venv and weights)
    // and .gradle/, which made every spotless run take minutes.
    val sourceRoots =
        listOf(
            "app",
            "core",
            "feature",
            "build-logic",
            "baselineprofile",
            "benchmark",
            "tools/performance-lint",
        )
    kotlin {
        target(sourceRoots.map { "$it/**/*.kt" })
        targetExclude("**/build/**")
        ktfmt(ktfmtVersion).kotlinlangStyle()
    }
    kotlinGradle {
        target(listOf("*.gradle.kts") + sourceRoots.map { "$it/**/*.gradle.kts" })
        targetExclude("**/build/**")
        ktfmt(ktfmtVersion).kotlinlangStyle()
    }
}

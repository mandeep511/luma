package app.luma.designsystem

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every production vertical scroll surface must use the shared [lumaScrollIndicator].
 *
 * The owner's report was precise: the top-level pages had the new thumb, but child pages and
 * sheets still had the platform/absent one. This source guard makes that class of miss fail the
 * normal test gate. It is deliberately coarse — one file can contain more than one scroller — but
 * it catches the actual failure mode: a new `LazyColumn`, `LazyVerticalGrid` or `verticalScroll`
 * added without the indicator. The canonical sheet body and the two internal exceptions are
 * allowlisted with a reason.
 */
class ScrollSurfaceCoverageTest {

    @Test
    fun everyProductionVerticalScrollerAppliesTheIndicator() {
        val start = System.getProperty("user.dir") ?: "."
        val root =
            generateSequence(File(start).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile }
                ?: error("cannot find the Gradle root from $start")

        val scroller = Regex("""\b(LazyColumn|LazyVerticalGrid|verticalScroll)\s*\(""")
        val allowlist =
            setOf(
                // The developer component catalog is a gallery of every component, not a page.
                "core/designsystem/src/main/kotlin/app/luma/designsystem/" +
                    "catalog/DesignSystemCatalog.kt",
                // A KDoc mention only; no scroll container lives in this helper.
                "core/designsystem/src/main/kotlin/app/luma/designsystem/" +
                    "component/LumaReorder.kt",
            )

        val missing = ArrayList<String>()
        for (sourceSet in listOf("feature", "core", "app")) {
            val dir = File(root, sourceSet)
            if (!dir.isDirectory) continue
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .filter { it.invariantSeparatorsPath.contains("/src/main/kotlin/") }
                .forEach { file ->
                    val relative = file.relativeTo(root).invariantSeparatorsPath
                    if (relative in allowlist) return@forEach
                    val text = file.readText()
                    if (scroller.containsMatchIn(text) && !text.contains("lumaScrollIndicator")) {
                        missing += relative
                    }
                }
        }

        assertTrue(
            "vertical scroll surfaces without lumaScrollIndicator:\n" +
                missing.sorted().joinToString("\n"),
            missing.isEmpty(),
        )
    }
}

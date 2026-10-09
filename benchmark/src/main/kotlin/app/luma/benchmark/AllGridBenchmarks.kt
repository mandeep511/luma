package app.luma.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Placeholder journeys. Acceptance numbers (docs/spec.md, "Roadmap and release gates") are judged
 * on physical devices with fixed refresh rate and comparable thermal state; read p50/p95/p99
 * frameOverrunMs, never averages. Seed a fixture library (1k/10k/100k) before trusting results.
 */
@RunWith(AndroidJUnit4::class)
class AllGridBenchmarks {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test
    fun coldStartup() =
        rule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            startupMode = StartupMode.COLD,
            iterations = 10,
            setupBlock = { pressHome() },
        ) {
            startActivityAndWait()
        }

    /**
     * Frame overrun plus the hot sections inside it. The trace sections stay empty until the app
     * installs a real tracer (`LumaTrace.install`), see docs/architecture/performance-audit.md.
     */
    @OptIn(ExperimentalMetricApi::class)
    @Test
    fun scrollAllGrid() =
        rule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics =
                listOf(
                    FrameTimingMetric(),
                    TraceSectionMetric("Grid.bindThumbnail", TraceSectionMetric.Mode.Sum),
                    TraceSectionMetric("Thumb.loadThumbnail", TraceSectionMetric.Mode.Sum),
                    TraceSectionMetric("Timeline.mapBlock", TraceSectionMetric.Mode.Sum),
                ),
            compilationMode = CompilationMode.Partial(),
            startupMode = StartupMode.WARM,
            iterations = 10,
            setupBlock = {
                seedFixtureOnce()
                pressHome()
                startActivityAndWait()
            },
        ) {
            scrollAllGrid()
        }
}

private const val TARGET_PACKAGE = "app.luma.gallery"

/** Keep in sync with `MainActivity.EXTRA_SEED`; honoured in debug and benchmark builds only. */
internal const val EXTRA_SEED = "luma.seedSynthetic"
internal const val FIXTURE_SIZE = 30_000

/** Seeding replaces the previous synthetic source, so do it once per process, not per iteration. */
private var fixtureSeeded = false

/**
 * Launches with the seed extra once, then waits until the grid shows cells, so the scroll is
 * measured over a known 30k library instead of whatever the device happens to hold.
 */
internal fun MacrobenchmarkScope.seedFixtureOnce() {
    if (fixtureSeeded) return
    pressHome()
    startActivityAndWait { it.putExtra(EXTRA_SEED, FIXTURE_SIZE) }
    val grid =
        checkNotNull(device.wait(Until.findObject(By.res("all_grid")), 10_000)) {
            "All grid (resource id all_grid) not found after seeding"
        }
    val deadline = System.currentTimeMillis() + 120_000
    while (grid.childCount < 12 && System.currentTimeMillis() < deadline) device.waitForIdle(500)
    check(grid.childCount >= 12) { "Seeded grid did not fill within 120 s" }
    fixtureSeeded = true
}

/** Keep in sync with `ALL_GRID_TEST_TAG` in :feature:all and the copy in :baselineprofile. */
private fun MacrobenchmarkScope.scrollAllGrid() {
    val grid =
        checkNotNull(device.wait(Until.findObject(By.res("all_grid")), 5_000)) {
            "All grid (resource id all_grid) not found"
        }
    grid.setGestureMargin(device.displayWidth / 5)
    repeat(3) {
        grid.fling(Direction.DOWN)
        device.waitForIdle()
    }
}

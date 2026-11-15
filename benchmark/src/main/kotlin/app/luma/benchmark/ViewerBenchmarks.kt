package app.luma.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Both directions of the photo flight; inspect traces for tap-to-first-motion latency. */
@RunWith(AndroidJUnit4::class)
class ViewerBenchmarks {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test
    fun openAndClosePhotos() =
        rule.measureRepeated(
            packageName = "app.luma.gallery",
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            startupMode = StartupMode.WARM,
            iterations = 10,
            setupBlock = {
                seedFixtureOnce()
                pressHome()
                startActivityAndWait()
            },
        ) {
            openAndCloseViewer()
        }
}

/** Keep in sync with :baselineprofile. The grid remains composed beneath the viewer. */
internal fun MacrobenchmarkScope.openAndCloseViewer() {
    repeat(3) { index ->
        val grid =
            checkNotNull(device.wait(Until.findObject(By.res("all_grid")), 5_000)) {
                "All grid missing before viewer round trip $index"
            }
        val photos = grid.findObjects(By.desc("Photo").enabled(true).clickable(true))
        check(photos.isNotEmpty()) { "No clickable fixture photo in the All grid" }
        photos[index % photos.size].click()
        val close =
            checkNotNull(device.wait(Until.findObject(By.desc("Back").enabled(true)), 5_000)) {
                "Viewer did not finish opening and expose Back"
            }
        close.click()
        check(device.wait(Until.gone(By.desc("Back")), 5_000)) { "Viewer did not finish closing" }
        checkNotNull(device.findObject(By.res("all_grid"))) { "Viewer lost the originating grid" }
    }
}

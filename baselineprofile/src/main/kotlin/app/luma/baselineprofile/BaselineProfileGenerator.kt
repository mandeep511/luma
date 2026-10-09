package app.luma.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records the classes/methods used by startup and the critical journeys so they are AOT-compiled at
 * install. Add every journey that must feel instant (date scrub, open viewer, crop drag) here as it
 * lands, mirroring :benchmark.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    @Test
    fun generate() =
        rule.collect(packageName = TARGET_PACKAGE, includeInStartupProfile = true) {
            pressHome()
            startActivityAndWait()
            scrollAllGrid()
        }
}

internal const val TARGET_PACKAGE = "app.luma.gallery"

/** Keep in sync with `ALL_GRID_TEST_TAG` in :feature:all and the copy in :benchmark. */
internal fun MacrobenchmarkScope.scrollAllGrid() {
    val grid = device.wait(Until.findObject(By.res("all_grid")), 5_000) ?: return
    grid.setGestureMargin(device.displayWidth / 5)
    repeat(3) {
        grid.fling(Direction.DOWN)
        device.waitForIdle()
    }
}

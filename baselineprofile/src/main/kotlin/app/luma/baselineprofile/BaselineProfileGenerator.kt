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
            // A seeded library, so the profile covers the timeline, Room and thumbnail paths.
            startActivityAndWait { it.putExtra("luma.seedSynthetic", 3_000) }
            scrollAllGrid()
            openAndCloseViewer()
        }
}

internal const val TARGET_PACKAGE = "app.luma.gallery"

/** Keep in sync with :benchmark. Include the photo, chrome and close paths in the AOT profile. */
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

/** Keep in sync with `ALL_GRID_TEST_TAG` in :feature:all and the copy in :benchmark. */
internal fun MacrobenchmarkScope.scrollAllGrid() {
    // Fail loudly: a silent return here produced a profile without the grid, thumbnail and Room
    // paths.
    val grid =
        checkNotNull(device.wait(Until.findObject(By.res("all_grid")), 5_000)) {
            "All grid (resource id all_grid) not found; the baseline profile would miss the grid journey"
        }
    grid.setGestureMargin(device.displayWidth / 5)
    repeat(3) {
        grid.fling(Direction.DOWN)
        device.waitForIdle()
    }
}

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
            // A fresh profile target has never been through first run; the seeded synthetic rows
            // are in the catalog, but the UI still gates the roots behind the access decision.
            completeFirstRunIfNeeded()
            visitRoots()
            scrollAllGrid()
            openAndCloseViewer()
        }
}

internal const val TARGET_PACKAGE = "app.luma.gallery"

/**
 * The measured warm-root journey: All → Folders → Explore → All, twice. The profile used to cover
 * only startup, All scrolling and the viewer, so the root-switch code (Folders rows, Explore
 * spaces, the arriving grid) was baseline-compiled during a measured run instead of at install.
 */
internal fun MacrobenchmarkScope.visitRoots() {
    repeat(2) {
        clickRoot("Folders")
        // Soft content waits: the profile is recorded from whatever the seeded library composes.
        // A row that is absent (a seeded catalog without real folders) must not throw away the
        // whole profile - the journey still recorded Folders' composition, which is the point.
        device.wait(Until.hasObject(By.descStartsWith("Recently deleted")), 3_000)
        device.waitForIdle()
        clickRoot("Explore")
        device.waitForIdle()
        clickRoot("All")
        // Soft too: the grid journey is recorded separately by scrollAllGrid(), which fails loudly.
        device.wait(Until.hasObject(By.res("all_grid")), 5_000)
        device.waitForIdle()
    }
}

/**
 * First run on a fresh profile target. The synthetic seed lands in the catalog, but the welcome
 * and access screens still gate the roots. "Not now" is chosen deliberately: the profile is being
 * recorded for the app's own screens, and a runtime grant cannot be issued from inside the test.
 * Every step is soft, so a target that is already onboarded is left untouched.
 */
private fun MacrobenchmarkScope.completeFirstRunIfNeeded() {
    fun tapText(text: String, timeoutMs: Long = 5_000) {
        val node = device.wait(Until.findObject(By.text(text)), timeoutMs) ?: return
        node.click()
        device.waitForIdle()
    }
    tapText("Show my photos", 3_000)
    tapText("Not now")
    tapText("Not now", 2_000)
    device.waitForIdle()
}

/**
 * A journey can leave the app on a child screen (a viewer opened by a stray tap is the usual
 * case); Back returns to the root before the next tab is asked for. Without this the second round
 * found no dock and failed.
 */
private fun MacrobenchmarkScope.requireDock() {
    repeat(2) {
        if (device.wait(Until.hasObject(By.desc("All").enabled(true)), 2_000)) return
        pressBack()
        device.waitForIdle()
    }
    checkNotNull(device.wait(Until.findObject(By.desc("All").enabled(true)), 5_000)) {
        "Root dock is absent: the app is not on a root screen"
    }
}

private fun MacrobenchmarkScope.clickRoot(label: String) {
    requireDock()
    val tab =
        checkNotNull(device.wait(Until.findObject(By.desc(label).enabled(true)), 5_000)) {
            "Root tab $label is absent"
        }
    tab.click()
    // The dock's own selected state is the app-truth that the switch happened; screen content is
    // data-dependent on the seeded library and is only a soft wait above.
    device.wait(Until.hasObject(By.desc(label).selected(true)), 5_000)
    device.waitForIdle()
}

/** Keep in sync with :benchmark. Include the photo, chrome and close paths in the AOT profile. */
internal fun MacrobenchmarkScope.openAndCloseViewer() {
    repeat(3) { index ->
        requireDock()
        clickRoot("All")
        device.waitForIdle()
        val grid =
            checkNotNull(device.wait(Until.findObject(By.res("all_grid")), 10_000)) {
                "All grid missing before viewer round trip $index"
            }
        val photos = grid.findObjects(By.desc("Photo").enabled(true).clickable(true))
        check(photos.isNotEmpty()) { "No clickable fixture photo in the All grid" }
        photos[index % photos.size].click()
        // The viewer root merges its page semantics, so its test tag is not exported as a resource
        // id on this build; the back control is the viewer's own accessible node. `viewer_root` /
        // `viewer_close` stay in the app for a future semantics fix, but the journey uses what the
        // accessibility tree actually exposes. A tap that lands while the seeded grid is still
        // settling can be swallowed, so one retry on the next tile is deliberate.
        if (!device.wait(Until.hasObject(By.desc("Back").enabled(true)), 10_000)) {
            device.waitForIdle()
            val retry = grid.findObjects(By.desc("Photo").enabled(true).clickable(true))
            check(retry.isNotEmpty()) { "No clickable fixture photo after a swallowed tap" }
            retry[(index + 1) % retry.size].click()
            check(device.wait(Until.hasObject(By.desc("Back").enabled(true)), 10_000)) {
                "The viewer did not open the tapped fixture photo"
            }
        }
        // The description sits on the icon; the click action is on its parent, so the node itself
        // is not marked clickable. A gesture at its bounds is what a finger does anyway.
        val close =
            checkNotNull(
                device.wait(Until.findObject(By.desc("Back").enabled(true)), 5_000)
            ) { "The viewer opened but its close control never became interactive" }
        close.click()
        check(device.wait(Until.gone(By.desc("Back")), 5_000)) { "Viewer did not finish closing" }
        check(device.wait(Until.hasObject(By.res("all_grid")), 5_000)) {
            "Viewer lost the originating grid"
        }
    }
}

/** Keep in sync with `ALL_GRID_TEST_TAG` in :feature:all and the copy in :benchmark. */
internal fun MacrobenchmarkScope.scrollAllGrid() {
    // On the All root even if a journey left the app elsewhere (a close that restored a different
    // screen is the usual case).
    requireDock()
    clickRoot("All")
    // Fail loudly: a silent return here produced a profile without the grid, thumbnail and Room
    // paths.
    // The synthetic library is inserted asynchronously; 3,000 rows on a cold non-minified build
    // can take longer than the benchmark's usual readiness window.
    val grid =
        checkNotNull(device.wait(Until.findObject(By.res("all_grid")), 30_000)) {
            "All grid (resource id all_grid) not found; the baseline profile would miss the grid journey"
        }
    grid.setGestureMargin(device.displayWidth / 5)
    repeat(3) {
        grid.fling(Direction.DOWN)
        device.waitForIdle()
    }
}

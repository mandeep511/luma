package app.luma.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Physical-device journeys over the existing library. Prepare photo access and complete onboarding
 * in the target app before running. These journeys never seed, clear, delete, or change settings.
 * Results describe this device, library and compilation mode; retain the generated frame traces.
 */
@RunWith(AndroidJUnit4::class)
class RealLibraryBenchmarks {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test fun allSlow() = thumbnailTravel(120, false)
    @Test fun allMedium() = thumbnailTravel(55, false)
    @Test fun allFast() = thumbnailTravel(16, false)
    @Test fun folderSlow() = thumbnailTravel(120, true)
    @Test fun folderMedium() = thumbnailTravel(55, true)
    @Test fun folderFast() = thumbnailTravel(16, true)

    /** Equal travel per gesture. Count bind outcomes including recycling before first pixels. */
    @OptIn(ExperimentalMetricApi::class)
    private fun thumbnailTravel(steps: Int, folder: Boolean) =
        rule.measureRepeated(
            packageName = REAL_LIBRARY_PACKAGE,
            metrics = listOf(
                FrameTimingMetric(),
                TraceSectionMetric("Thumb.immediate", TraceSectionMetric.Mode.Count),
                TraceSectionMetric("Thumb.waiting", TraceSectionMetric.Mode.Count),
                TraceSectionMetric("Thumb.arrived", TraceSectionMetric.Mode.Count),
                TraceSectionMetric("Thumb.over100ms", TraceSectionMetric.Mode.Count),
                TraceSectionMetric("Thumb.leftBlank", TraceSectionMetric.Mode.Count),
                TraceSectionMetric("Thumb.failed", TraceSectionMetric.Mode.Count),
            ),
            compilationMode = CompilationMode.Ignore(),
            startupMode = StartupMode.WARM,
            iterations = 3,
            setupBlock = {
                openPreparedLibrary()
                if (folder) openFirstFolder()
            },
        ) {
            val x = device.displayWidth / 2
            val top = device.displayHeight / 4
            val bottom = device.displayHeight * 3 / 4
            repeat(8) { check(device.swipe(x, bottom, x, top, steps)) }
            device.waitForIdle(2000)
            requireTargetApp("measuring thumbnail travel")
        }

    @Test
    fun warmRootRoundTrips() =
        rule.measureRepeated(
            packageName = REAL_LIBRARY_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            startupMode = StartupMode.WARM,
            iterations = 5,
            setupBlock = {
                openPreparedLibrary()
                // Populate the retained roots outside the measured warm-return journey.
                visitRoot("Folders")
                visitRoot("Explore")
                visitRoot("All")
            },
        ) {
            repeat(2) {
                visitRoot("Folders")
                visitRoot("Explore")
                visitRoot("All")
            }
        }

    /** Use a first folder with several screens of photos. Exercise both prefetch directions. */
    @Test
    fun folderGridRoundTrip() =
        rule.measureRepeated(
            packageName = REAL_LIBRARY_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            startupMode = StartupMode.WARM,
            iterations = 5,
            setupBlock = { openPreparedLibrary(); openFirstFolder() },
        ) {
            val x = device.displayWidth / 2
            val top = device.displayHeight / 4
            val bottom = device.displayHeight * 3 / 4
            repeat(3) { device.swipe(x, bottom, x, top, 32) }
            device.waitForIdle()
            repeat(3) { device.swipe(x, top, x, bottom, 32) }
            device.waitForIdle()
            requireTargetApp("scrolling a folder")
        }

    @Test
    fun realPhotoOpenAndClose() =
        rule.measureRepeated(
            packageName = REAL_LIBRARY_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            startupMode = StartupMode.WARM,
            iterations = 5,
            // The All grid's accessibility tree exposes only the row under the floating dock, so a
            // node click there is swallowed. A folder's photo grid exposes every tile; it also runs
            // through the generic `LazyPhotoGridTarget`, so the same viewer flight is measured.
            setupBlock = { openPreparedLibrary(); openFirstFolder() },
        ) {
            repeat(3) { index ->
                requireTargetApp("opening a photo")
                openFolderPhoto(index)
                // The viewer root merges its page semantics, so its test tag is not exported as a
                // resource id on this build; the back control is the node the accessibility tree
                // actually exposes. (The `viewer_root`/`viewer_close` tags stay for a future
                // semantics fix.)
                check(
                    device.wait(
                        Until.hasObject(
                            By.descStartsWith("Photo, ").pkg(REAL_LIBRARY_PACKAGE)
                        ),
                        READY_TIMEOUT_MS,
                    )
                ) { "The viewer did not open the tapped photo within 10 seconds." }
                val close = checkNotNull(
                    device.wait(
                        Until.findObject(By.desc("Back").pkg(REAL_LIBRARY_PACKAGE).enabled(true)),
                        READY_TIMEOUT_MS,
                    )
                ) { "The viewer opened but its close control never became interactive." }
                requireTargetApp("closing a photo")
                close.click()
                check(
                    device.wait(
                        Until.gone(By.descStartsWith("Photo, ").pkg(REAL_LIBRARY_PACKAGE)),
                        READY_TIMEOUT_MS,
                    )
                ) { "Viewer did not finish closing within 10 seconds." }
                requireFolderAgain()
                device.waitForIdle(IDLE_TIMEOUT_MS)
            }
        }
}

private const val REAL_LIBRARY_PACKAGE = "app.luma.gallery"
private const val READY_TIMEOUT_MS = 10_000L
private const val IDLE_TIMEOUT_MS = 1_000L

private fun MacrobenchmarkScope.openPreparedLibrary() {
    pressHome()
    startActivityAndWait()
    requireTargetApp("preparing the All root")
    val all = checkNotNull(
        device.wait(Until.findObject(By.desc("All").pkg(REAL_LIBRARY_PACKAGE).enabled(true)), READY_TIMEOUT_MS)
    ) {
        "The prepared All/Folders/Explore dock is absent. Complete onboarding and grant photo " +
            "access in $REAL_LIBRARY_PACKAGE before running; this benchmark will not do it."
    }
    // Native accessibility can put the label on a child and selected/clickable on its parent.
    // Use the actual page as readiness, and tap the labelled child's real bounds when switching.
    if (!device.hasObject(By.res("all_grid").pkg(REAL_LIBRARY_PACKAGE))) {
        requireTargetApp("selecting All during setup")
        all.click()
    }
    requireReadyAll()
    device.waitForIdle(IDLE_TIMEOUT_MS)
}

private fun MacrobenchmarkScope.requireReadyAll() {
    requireTargetApp("waiting for All")
    check(
        device.wait(
            Until.hasObject(
                By.res("all_grid").pkg(REAL_LIBRARY_PACKAGE).hasDescendant(By.desc("Photo").pkg(REAL_LIBRARY_PACKAGE).enabled(true).clickable(true))
            ),
            READY_TIMEOUT_MS,
        )
    ) {
        "All did not expose all_grid with a clickable real photo within 10 seconds. Complete " +
            "onboarding, grant photo access, and prepare a nonempty library in $REAL_LIBRARY_PACKAGE."
    }
}

/**
 * Home → Folders tab → the first folder card. A folder's photo grid is full-screen (no dock, no
 * inline AI card) and exposes every tile to accessibility, unlike All's grid today.
 */
private fun MacrobenchmarkScope.openFirstFolder() {
    val pkg = REAL_LIBRARY_PACKAGE
    val folders =
        checkNotNull(
            device.wait(Until.findObject(By.desc("Folders").pkg(pkg).enabled(true)), READY_TIMEOUT_MS)
        ) { "Folders tab absent; complete onboarding in $pkg" }
    requireTargetApp("opening Folders")
    folders.click()
    device.waitForIdle()
    // The list animates in; a card found during that frame can be stale by the time its bounds are
    // read, so look again instead of failing on the first attempt.
    var card: UiObject2? = null
    repeat(4) {
        if (card == null) {
            card = firstFolderCard()
            if (card == null) {
                device.waitForIdle()
                Thread.sleep(250)
            }
        }
    }
    val target =
        checkNotNull(card) {
            "No folder card on the Folders root; the journey needs a nonempty folder in $pkg"
        }
    requireTargetApp("opening a folder")
    target.click()
    requireReadyFolder()
}

/**
 * The folder cards are the only large clickable nodes on the Folders root. A node can go stale
 * between discovery and a bounds read while the list settles, so stale entries are skipped.
 */
private fun MacrobenchmarkScope.firstFolderCard(): UiObject2? =
    device
        .findObjects(By.clickable(true).pkg(REAL_LIBRARY_PACKAGE))
        .mapNotNull { node -> runCatching { node to node.visibleBounds }.getOrNull() }
        .filter { (_, bounds) -> bounds.width() > 200 && bounds.height() > 200 }
        .minByOrNull { (_, bounds) -> bounds.top }
        ?.first

private fun MacrobenchmarkScope.requireReadyFolder() {
    check(
        device.wait(
            Until.hasObject(By.desc("Photo").pkg(REAL_LIBRARY_PACKAGE).enabled(true).clickable(true)),
            READY_TIMEOUT_MS,
        )
    ) { "The folder grid did not expose a clickable photo within 10 seconds." }
}

/**
 * After a close the app can land on the Folders root instead of the folder's grid (the viewer's
 * back and the folder's back share a position). If the grid is not there, open the first folder
 * again so the next round trip starts from a photo grid.
 */
private fun MacrobenchmarkScope.requireFolderAgain() {
    if (
        device.wait(
            Until.hasObject(
                By.desc("Photo").pkg(REAL_LIBRARY_PACKAGE).enabled(true).clickable(true)
            ),
            3_000,
        )
    )
        return
    requireTargetApp("re-opening the folder")
    var card: UiObject2? = null
    repeat(4) {
        if (card == null) {
            card = firstFolderCard()
            if (card == null) {
                device.waitForIdle()
                Thread.sleep(250)
            }
        }
    }
    val target =
        checkNotNull(card) { "The Folders root exposed no folder card after a close" }
    target.click()
    requireReadyFolder()
}

/**
 * Taps a visible folder tile and waits for the viewer. A tile whose first frame is still landing
 * can swallow the tap, so up to three tiles are tried before the journey fails.
 */
private fun MacrobenchmarkScope.openFolderPhoto(index: Int) {
    val pkg = REAL_LIBRARY_PACKAGE
    val photos =
        device.findObjects(By.desc("Photo").pkg(pkg).enabled(true).clickable(true))
    check(photos.isNotEmpty()) { "No visible photo in the folder grid" }
    for (attempt in 0 until minOf(3, photos.size)) {
        photos[(index + attempt) % photos.size].click()
        if (device.wait(Until.hasObject(By.descStartsWith("Photo, ").pkg(pkg)), 2_500)) return
        device.waitForIdle()
    }
    error("The folder grid did not open a photo after three taps")
}

private fun MacrobenchmarkScope.visitRoot(label: String) {
    requireTargetApp("finding $label")
    val tab = checkNotNull(
        device.wait(
            Until.findObject(By.desc(label).pkg(REAL_LIBRARY_PACKAGE).enabled(true)),
            READY_TIMEOUT_MS,
        )
    ) { "Root tab $label is absent; leave the prepared target app on its root navigation." }
    requireTargetApp("selecting $label")
    tab.click()
    when (label) {
        "All" -> requireReadyAll()
        "Folders" -> check(
            device.wait(Until.hasObject(By.descStartsWith("Recently deleted").pkg(REAL_LIBRARY_PACKAGE)), READY_TIMEOUT_MS)
        ) { "Folders did not expose its header within 10 seconds (English app labels required)." }
        "Explore" -> check(
            device.wait(Until.hasObject(By.res("explore-spaces").pkg(REAL_LIBRARY_PACKAGE)), READY_TIMEOUT_MS)
        ) { "Explore did not expose its loaded spaces list within 10 seconds." }
    }
    device.waitForIdle(IDLE_TIMEOUT_MS)
}

/** Stop rather than sending input when the owner has brought another app to the foreground. */
private fun MacrobenchmarkScope.requireTargetApp(action: String) {
    val foreground = device.currentPackageName
    check(foreground == REAL_LIBRARY_PACKAGE) {
        "Stopped before $action: foreground package is $foreground, expected $REAL_LIBRARY_PACKAGE."
    }
}

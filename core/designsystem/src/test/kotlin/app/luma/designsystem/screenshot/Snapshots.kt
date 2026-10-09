package app.luma.designsystem.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithTag
import app.luma.designsystem.theme.LumaTheme
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage

/** Pixel 9 class phone: 412 x 915dp at 2.625 (420dpi). */
const val PHONE = "w412dp-h915dp-port-420dpi"

/** Same width and density, tall enough that any catalog section fits without scrolling. */
const val TALL = "w412dp-h2600dp-port-420dpi"

/** Goldens live in the module (committed); paths are relative to the module directory. */
const val SNAPSHOT_DIR = "src/test/snapshots"

private val options = RoborazziOptions()

/**
 * One composition per test class run, many captures: each [shot] swaps the content (keyed, so state
 * starts fresh), advances the paused clock so enter animations settle deterministically, and
 * captures the tagged root. The clock never auto-advances, so infinite animations (shimmer,
 * spinners) can't hang idling and every frame is reproducible.
 */
class Snapshotter(private val rule: ComposeContentTestRule) {
    private class Shot(val id: Int, val dark: Boolean, val content: @Composable () -> Unit)

    private val current = mutableStateOf<Shot?>(null)
    private var started = false
    private var counter = 0

    private fun ensureStarted() {
        if (started) return
        started = true
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val shot = current.value ?: return@setContent
            key(shot.id) {
                LumaTheme(darkTheme = shot.dark, reducedMotion = false) {
                    Box(Modifier.fillMaxWidth().background(LumaTheme.colors.canvas).testTag(ROOT)) {
                        shot.content()
                    }
                }
            }
        }
    }

    /** Captures just the content node (height wraps the content). */
    fun shot(
        name: String,
        dark: Boolean = false,
        settleMillis: Long = 1_500,
        content: @Composable () -> Unit,
    ) {
        show(dark, settleMillis, content)
        rule.onNodeWithTag(ROOT).captureRoboImage("$SNAPSHOT_DIR/$name.png", options)
    }

    /** Captures every window (needed for dialogs, which live in their own window). */
    fun screen(
        name: String,
        dark: Boolean = false,
        settleMillis: Long = 1_500,
        content: @Composable () -> Unit,
    ) {
        show(dark, settleMillis, content)
        captureScreenRoboImage("$SNAPSHOT_DIR/$name.png", options)
    }

    private fun show(dark: Boolean, settleMillis: Long, content: @Composable () -> Unit) {
        ensureStarted()
        rule.runOnUiThread {
            current.value = Shot(counter++, dark, content)
            // Written outside composition: publish it so the next frame recomposes.
            Snapshot.sendApplyNotifications()
        }
        rule.mainClock.advanceTimeBy(settleMillis)
    }

    private companion object {
        const val ROOT = "snapshot-root"
    }
}

/** Light and dark suffixes, in that order. */
val Themes = listOf(false to "light", true to "dark")

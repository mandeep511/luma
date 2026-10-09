package app.luma.feature.viewer.testing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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

/** Pixel 9 class phone: 412 x 915dp at 2.625 (420dpi). Mirrors core/designsystem's Snapshots. */
const val PHONE = "w412dp-h915dp-port-420dpi"

/** Goldens live in the module (committed); paths are relative to the module directory. */
const val SNAPSHOT_DIR = "src/test/snapshots"

private val options = RoborazziOptions()

/**
 * One composition per test class, many captures. The paused clock is advanced by `settleMillis` so
 * springs land deterministically; it never auto-advances (no idling hangs on infinite animations).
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
                    Box(Modifier.fillMaxSize().background(LumaTheme.colors.canvas).testTag(ROOT)) {
                        shot.content()
                    }
                }
            }
        }
    }

    fun shot(
        name: String,
        dark: Boolean = false,
        settleMillis: Long = 1_500,
        content: @Composable () -> Unit,
    ) {
        show(dark, settleMillis, content)
        capture(name)
    }

    /** Shows content without capturing, for tests that interact before [capture]. */
    fun show(dark: Boolean, settleMillis: Long = 1_500, content: @Composable () -> Unit) {
        ensureStarted()
        rule.runOnUiThread {
            current.value = Shot(counter++, dark, content)
            Snapshot.sendApplyNotifications()
        }
        rule.mainClock.advanceTimeBy(settleMillis)
    }

    fun capture(name: String) {
        rule.onNodeWithTag(ROOT).captureRoboImage("$SNAPSHOT_DIR/$name.png", options)
    }

    private companion object {
        const val ROOT = "snapshot-root"
    }
}

/** Light and dark suffixes, in that order. */
val Themes = listOf(false to "light", true to "dark")

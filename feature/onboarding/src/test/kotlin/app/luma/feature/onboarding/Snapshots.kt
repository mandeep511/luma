package app.luma.feature.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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

const val SNAPSHOT_DIR = "src/test/snapshots"

/** Light and dark suffixes, in that order. */
val Themes = listOf(false to "light", true to "dark")

private val options = RoborazziOptions()

/**
 * One composition per test, many captures. Each [shot] swaps the content (keyed so state starts
 * fresh) and advances the paused clock so entrances settle deterministically.
 */
class Snapshotter(private val rule: ComposeContentTestRule) {
    private class Shot(
        val id: Int,
        val dark: Boolean,
        val fill: Boolean,
        val content: @Composable () -> Unit,
    )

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
                    val base = if (shot.fill) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
                    Box(base.background(LumaTheme.colors.canvas).testTag(ROOT)) { shot.content() }
                }
            }
        }
    }

    /** Full phone screen (fills the window). */
    fun screen(
        name: String,
        dark: Boolean,
        settleMillis: Long = 2_000,
        content: @Composable () -> Unit,
    ) {
        show(dark, true, settleMillis, content)
        captureScreenRoboImage("$SNAPSHOT_DIR/$name.png", options)
    }

    /** Just the content node (height wraps). */
    fun shot(
        name: String,
        dark: Boolean,
        settleMillis: Long = 2_000,
        content: @Composable () -> Unit,
    ) {
        show(dark, false, settleMillis, content)
        rule.onNodeWithTag(ROOT).captureRoboImage("$SNAPSHOT_DIR/$name.png", options)
    }

    /** Advances the paused clock (for mid-animation poses). */
    fun advance(millis: Long) = rule.mainClock.advanceTimeBy(millis)

    private fun show(
        dark: Boolean,
        fill: Boolean,
        settleMillis: Long,
        content: @Composable () -> Unit,
    ) {
        ensureStarted()
        rule.runOnUiThread {
            current.value = Shot(counter++, dark, fill, content)
            Snapshot.sendApplyNotifications()
        }
        rule.mainClock.advanceTimeBy(settleMillis)
    }

    private companion object {
        const val ROOT = "snapshot-root"
    }
}

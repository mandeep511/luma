package app.luma.feature.onboarding.vault

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.luma.feature.onboarding.PHONE
import app.luma.feature.onboarding.Snapshotter
import app.luma.feature.onboarding.Themes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The miniature has no device to be judged on, so it is rendered: both themes by construction and
 * font scale 2.0, where the labels must still sit inside their rows. Goldens live in
 * `src/test/snapshots/locked-entry-*`; re-record with `:feature:onboarding:recordRoborazziDebug`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class LockedEntryIllustrationTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun theMiniatureReadsAsOneInstructionAtBothThemesAndFontScales() {
        val snapshots = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            for (fontScale in listOf(1f, 2f)) {
                snapshots.shot(
                    name = "locked-entry-$theme-font-${fontScale.toInt()}x",
                    dark = dark,
                ) {
                    CompositionLocalProvider(
                        LocalDensity provides Density(LocalDensity.current.density, fontScale)
                    ) {
                        Box(Modifier.padding(16.dp)) { LockedEntryIllustration() }
                    }
                }
            }
        }
        rule.onNodeWithContentDescription("View options, then Locked").assertExists()
    }
}

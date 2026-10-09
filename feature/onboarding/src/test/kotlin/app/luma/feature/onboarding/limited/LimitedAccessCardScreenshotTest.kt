package app.luma.feature.onboarding.limited

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.PHONE
import app.luma.feature.onboarding.Snapshotter
import app.luma.feature.onboarding.Themes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The end-of-selection placard after the last row of tiles (first-run.md §7). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class LimitedAccessCardScreenshotTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun placards() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            snap.shot("limited/invite_$theme", dark) { EndOfGrid(LimitedCardVariant.Invite, 48) }
            snap.shot("limited/plain_$theme", dark) { EndOfGrid(LimitedCardVariant.Plain, 48) }
        }
        snap.shot("limited/invite_one_video_light", false) {
            EndOfGrid(LimitedCardVariant.Invite, 1, SelectionUnit.Videos)
        }
        snap.shot("limited/invite_fontscale2_light", false) {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, 2f)) {
                EndOfGrid(LimitedCardVariant.Invite, 48)
            }
        }
    }

    @Composable
    private fun EndOfGrid(
        variant: LimitedCardVariant,
        count: Int,
        unit: SelectionUnit = SelectionUnit.Photos,
    ) {
        Column(Modifier.fillMaxWidth()) {
            // The last two rows of the selection, so the placard reads as "after the last tile".
            repeat(2) { row ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    repeat(if (row == 0) 3 else 2) {
                        Box(
                            Modifier.weight(1f)
                                .aspectRatio(1f)
                                .background(
                                    LumaTheme.colors.surfacePlaceholder,
                                    LumaTheme.shapes.gridTile,
                                )
                        )
                    }
                    if (row == 1) Box(Modifier.weight(1f))
                }
            }
            LimitedAccessCard(
                state = rememberLimitedAccessCardState(variant),
                selectedCount = count,
                unit = unit,
                onAllowAll = {},
                onNotNow = {},
                onShowMore = {},
            )
        }
    }
}

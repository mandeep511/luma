package app.luma.designsystem.screenshot

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.luma.designsystem.catalog.CatalogPhotos
import app.luma.designsystem.component.LumaMediaBadges
import app.luma.designsystem.component.LumaMediaTile
import app.luma.designsystem.component.LumaSwitch
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LocalLumaComponents
import app.luma.designsystem.theme.LocalLumaShapes
import app.luma.designsystem.theme.LumaComponentTokens
import app.luma.designsystem.theme.LumaShapes
import app.luma.designsystem.theme.LumaTheme
import app.luma.designsystem.theme.LumaToggleColors
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Decision renders copied to docs/assets: the switch A/B and the grid tile radius. Kept as goldens
 * so the comparison can be regenerated after token changes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = TALL)
class DocComparisonTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun switchComparison() {
        Snapshotter(rule).shot("docs/switch_comparison") {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                LumaText(
                    "Switch: A vs B",
                    style = LumaTheme.typography.headline,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                LumaText(
                    "A = sand ON track, taupe thumb (mock 11, previous).\n" +
                        "B = bronze ON track, ivory thumb (board 07). B is the shipped style.",
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                SwitchPanel(dark = false)
                SwitchPanel(dark = true)
            }
        }
    }

    @Test
    fun tileRadiusComparison() {
        Snapshotter(rule).shot("docs/tile_radius_comparison") {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                LumaText(
                    "Grid tile radius",
                    style = LumaTheme.typography.headline,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                RadiusBlock("8dp (spec)", 8)
                RadiusBlock("4dp", 4)
            }
        }
    }
}

/** Mock 11's switch tokens, as shipped before the board 07 decision. */
private fun mock11Switch(t: LumaComponentTokens, c: app.luma.designsystem.theme.LumaColors) =
    LumaToggleColors(
        uncheckedTrack = c.surface,
        uncheckedBorder = c.outline,
        uncheckedThumb = c.outline,
        checkedTrack = c.accentContainer,
        checkedBorder = c.selectionFillStroke,
        checkedThumb = c.content,
        checkmark = t.switch.checkmark,
        disabledAlpha = t.switch.disabledAlpha,
    )

@Composable
private fun SwitchPanel(dark: Boolean) {
    LumaTheme(darkTheme = dark, reducedMotion = false) {
        val base = LumaTheme.components
        val colors = LumaTheme.colors
        Column(
            Modifier.fillMaxWidth()
                .padding(top = 12.dp)
                .background(colors.canvas)
                .padding(vertical = 16.dp)
        ) {
            LumaText(
                if (dark) "Dark theme" else "Light theme",
                style = LumaTheme.typography.section,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            SwitchVariant(
                "A  Sand track (mock 11)",
                base.copy(switch = mock11Switch(base, colors)),
                chosen = false,
            )
            SwitchVariant("B  Bronze track (board 07)", base, chosen = true)
        }
    }
}

@Composable
private fun SwitchVariant(title: String, tokens: LumaComponentTokens, chosen: Boolean) {
    val colors = LumaTheme.colors
    CompositionLocalProvider(LocalLumaComponents provides tokens) {
        Column(
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .background(colors.surface, LumaTheme.shapes.card)
                .padding(vertical = 12.dp)
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LumaText(title, style = LumaTheme.typography.control)
                if (chosen) {
                    Spacer(Modifier.width(8.dp))
                    LumaText(
                        "CHOSEN",
                        style = LumaTheme.typography.badge,
                        color = colors.onAccent,
                        modifier =
                            Modifier.background(colors.accent, LumaTheme.shapes.pill)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                listOf("OFF" to false, "ON" to true).forEach { (label, checked) ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        // Drawn 1.6x so the track and thumb colours are easy to compare.
                        Box(Modifier.size(width = 96.dp, height = 80.dp), Alignment.Center) {
                            LumaSwitch(
                                checked,
                                onCheckedChange = {},
                                modifier = Modifier.scale(1.6f),
                            )
                        }
                        LumaText(
                            label,
                            style = LumaTheme.typography.controlSmall,
                            color = colors.contentSecondary,
                        )
                    }
                }
            }
            LumaSwitchRow(
                "Remove location (ON, actual size)",
                checked = true,
                onCheckedChange = {},
            )
        }
    }
}

@Composable
private fun RadiusBlock(label: String, radius: Int) {
    val grid = LumaTheme.layout.photoGrid
    LumaText(
        label,
        style = LumaTheme.typography.section,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
    )
    CompositionLocalProvider(LocalLumaShapes provides LumaShapes(gridTileRadius = radius.dp)) {
        Column(
            Modifier.padding(horizontal = grid.outerInset),
            verticalArrangement = Arrangement.spacedBy(grid.gutter),
        ) {
            repeat(3) { r ->
                Row(horizontalArrangement = Arrangement.spacedBy(grid.gutter)) {
                    repeat(3) { c ->
                        val i = r * 3 + c
                        LumaMediaTile(
                            painter = CatalogPhotos.all[i],
                            onClick = {},
                            badges =
                                if (i == 2) LumaMediaBadges.of(video = true, durationSeconds = 42)
                                else LumaMediaBadges.None,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}

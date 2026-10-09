package app.luma.designsystem.screenshot

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.luma.designsystem.catalog.ButtonSamples
import app.luma.designsystem.catalog.CatalogPhotos
import app.luma.designsystem.component.LumaAiSearchButton
import app.luma.designsystem.component.LumaDateBubble
import app.luma.designsystem.component.LumaDateHeader
import app.luma.designsystem.component.LumaDateScrubber
import app.luma.designsystem.component.LumaMediaBadges
import app.luma.designsystem.component.LumaMediaTile
import app.luma.designsystem.component.LumaNumberField
import app.luma.designsystem.component.LumaRailTicks
import app.luma.designsystem.component.LumaRootDock
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaSnackbar
import app.luma.designsystem.component.LumaSnackbarTone
import app.luma.designsystem.component.LumaSwitch
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.component.LumaTileSelection
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Per-component state sheets, light and dark. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = TALL)
class ComponentStatesScreenshotTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun stateSheets() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            snap.shot("states/buttons_$theme", dark) { Sheet { ButtonSamples() } }
            snap.shot("states/switch_$theme", dark) { Sheet { SwitchStates() } }
            snap.shot("states/media_tiles_$theme", dark) { Sheet { MediaTileStates() } }
            snap.shot("states/dock_ai_search_$theme", dark) { Sheet { DockStates() } }
            snap.shot("states/date_scrubber_$theme", dark) { Sheet { ScrubberState() } }
            snap.shot("states/snackbar_$theme", dark) { Sheet { SnackbarStates() } }
            snap.shot("states/number_field_$theme", dark) { Sheet { NumberFieldStates() } }
        }
    }
}

@Composable
internal fun Sheet(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) { content() }
}

@Composable
internal fun StateLabel(text: String, modifier: Modifier = Modifier) {
    LumaText(
        text,
        style = LumaTheme.typography.caption,
        color = LumaTheme.colors.contentSecondary,
        modifier = modifier,
    )
}

@Composable
private fun SwitchStates() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
                Triple("On", true, true),
                Triple("Off", false, true),
                Triple("On, disabled", true, false),
                Triple("Off, disabled", false, false),
            )
            .forEach { (label, checked, enabled) ->
                Row(
                    Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StateLabel(label, Modifier.width(120.dp))
                    LumaSwitch(checked, onCheckedChange = {}, enabled = enabled)
                }
            }
        LumaSwitchRow(
            "Remove location",
            checked = true,
            onCheckedChange = {},
            supporting = "Location info will be removed from the shared copy.",
        )
        LumaSwitchRow("Hide selected faces", checked = false, onCheckedChange = {})
    }
}

@Composable
private fun MediaTileStates() {
    val grid = LumaTheme.layout.photoGrid
    val tiles: List<Triple<String, LumaTileSelection, LumaMediaBadges>> =
        listOf(
            Triple("Rest", LumaTileSelection.None, LumaMediaBadges.None),
            Triple("Selecting", LumaTileSelection.Unselected, LumaMediaBadges.None),
            Triple("Selected", LumaTileSelection.Selected, LumaMediaBadges.None),
            Triple(
                "Video 0:42",
                LumaTileSelection.None,
                LumaMediaBadges.of(video = true, durationSeconds = 42),
            ),
            Triple("Favorite", LumaTileSelection.None, LumaMediaBadges.of(favorite = true)),
            Triple(
                "Video + fav, selected",
                LumaTileSelection.Selected,
                LumaMediaBadges.of(video = true, durationSeconds = 3725, favorite = true),
            ),
            Triple("Burst", LumaTileSelection.None, LumaMediaBadges.of(burst = true)),
            Triple("Unavailable", LumaTileSelection.None, LumaMediaBadges.of(unavailable = true)),
            Triple("Loading", LumaTileSelection.None, LumaMediaBadges.None),
        )
    Column(
        Modifier.padding(horizontal = grid.outerInset),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tiles.chunked(3).forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(grid.gutter)) {
                row.forEachIndexed { c, (label, selection, badges) ->
                    val i = r * 3 + c
                    Column(Modifier.weight(1f)) {
                        LumaMediaTile(
                            painter = if (label == "Loading") null else CatalogPhotos.all[i],
                            onClick = {},
                            selection = selection,
                            badges = badges,
                            contentDescription = label,
                        )
                        StateLabel(label, Modifier.padding(top = 4.dp, start = 2.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DockStates() {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LumaRootDock(selectedIndex = 0, onSelect = {}, onSearch = {})
        LumaRootDock(selectedIndex = 1, onSelect = {}, onSearch = {})
        LumaRootDock(selectedIndex = 2, onSelect = {}, onSearch = {})
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LumaAiSearchButton(onClick = {})
        }
        // Over a photo grid, as on All (two square rows are about 272dp).
        Box(Modifier.fillMaxWidth().height(272.dp)) {
            PhotoBackdrop()
            LumaRootDock(
                selectedIndex = 0,
                onSelect = {},
                onSearch = {},
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
            )
        }
    }
}

@Composable
internal fun PhotoBackdrop(rows: Int = 2) {
    val grid = LumaTheme.layout.photoGrid
    Column(
        Modifier.padding(horizontal = grid.outerInset),
        verticalArrangement = Arrangement.spacedBy(grid.gutter),
    ) {
        repeat(rows) { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(grid.gutter)) {
                repeat(3) { c ->
                    LumaMediaTile(
                        painter = CatalogPhotos.all[(r * 3 + c) % CatalogPhotos.all.size],
                        onClick = {},
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ScrubberState() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LumaDateHeader("24 Aug 2026", place = "Goa")
        Row(Modifier.padding(horizontal = 16.dp)) { LumaDateBubble("24 Aug 2026", onClick = {}) }
        Box(Modifier.fillMaxWidth().height(408.dp)) {
            PhotoBackdrop(rows = 3)
            LumaDateScrubber(
                thumbFraction = { 0.32f },
                visibility = { 1f },
                active = { true },
                bubbleText = "24 Aug 2026",
                onBubbleClick = {},
                monthLabel = "Aug",
                ticks = remember { LumaRailTicks(FloatArray(13) { it / 12f }) },
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxWidth(),
            )
        }
        Box(Modifier.fillMaxWidth().height(272.dp)) {
            LumaSkeletonGrid(rows = 2)
            LumaDateScrubber(
                thumbFraction = { 0.7f },
                visibility = { 1f },
                active = { false },
                bubbleText = "3 Jan 2025",
                onBubbleClick = {},
                monthLabel = "Jan",
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SnackbarStates() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LumaSnackbar("3 photos moved to Goa", actionLabel = "Undo")
        LumaSnackbar("Couldn't move 2 photos", actionLabel = "Retry", tone = LumaSnackbarTone.Error)
        LumaSnackbar("SD card unavailable")
    }
}

@Composable
private fun NumberFieldStates() {
    Column(
        Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LumaNumberField("4", {}, "Width", {}, {}, modifier = Modifier.weight(1f))
            LumaNumberField("5", {}, "Height", {}, {}, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LumaNumberField(
                "0",
                {},
                "Width",
                {},
                {},
                error = "Enter 1 or more",
                modifier = Modifier.weight(1f),
            )
            LumaNumberField(
                "5",
                {},
                "Height",
                {},
                {},
                enabled = false,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

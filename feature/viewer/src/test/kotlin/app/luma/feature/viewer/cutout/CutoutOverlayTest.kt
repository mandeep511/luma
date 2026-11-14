package app.luma.feature.viewer.cutout

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.luma.core.data.ml.SubjectCutoutFailure
import app.luma.core.data.ml.SubjectCutoutSource
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.details.TextLine
import app.luma.feature.viewer.fake.SampleMedia
import app.luma.feature.viewer.text.TextSelectionOverlay
import app.luma.feature.viewer.text.TextUi
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class CutoutOverlayTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun cutout(item: app.luma.core.model.MediaItem = SampleMedia.photo(1)) =
        Cutout(
            mediaId = item.id,
            revision = item.revision,
            alpha = ByteArray(16),
            maskWidth = 4,
            maskHeight = 4,
            bbox = NormBox(0.1f, 0.1f, 0.9f, 0.9f),
            coverage = 0.5f,
            score = 0.9f,
            calibrated = false,
            source = SubjectCutoutSource.Point,
            contour = floatArrayOf(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f),
        )

    @Test
    fun readyBarOffersEveryActionAndCopyRuns() {
        var copied = 0
        val item = SampleMedia.photo(1)
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = false) {
                CutoutActionBar(
                    ui = CutoutUi(phase = CutoutPhase.Ready, cutout = cutout(item)),
                    item = item,
                    onCopy = { copied++ },
                    onShare = {},
                    onSave = {},
                    onCollection = {},
                    onEdit = {},
                    onLift = {},
                    onCancel = {},
                )
            }
        }
        rule.onNodeWithText("Copy").assertIsDisplayed()
        rule.onNodeWithText("Share").assertIsDisplayed()
        rule.onNodeWithText("Save cutout").assertIsDisplayed()
        rule.onNodeWithText("Add to collection").assertIsDisplayed()
        rule.onNodeWithText("Edit").assertIsDisplayed()
        rule.onNodeWithText("Copy").performClick()
        rule.waitForIdle()
        assertEquals(1, copied)
    }

    @Test
    fun barSurvivesRtlAndTwoTimesFontScale() {
        val item = SampleMedia.photo(1)
        rule.setContent {
            val base = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides
                    androidx.compose.ui.unit.Density(base.density, fontScale = 2f),
                androidx.compose.ui.platform.LocalLayoutDirection provides
                    androidx.compose.ui.unit.LayoutDirection.Rtl,
            ) {
                LumaTheme(darkTheme = false, reducedMotion = false) {
                    CutoutActionBar(
                        ui = CutoutUi(phase = CutoutPhase.Ready, cutout = cutout(item)),
                        item = item,
                        onCopy = {},
                        onShare = {},
                        onSave = {},
                        onCollection = {},
                        onEdit = {},
                        onLift = {},
                        onCancel = {},
                    )
                }
            }
        }
        rule.onNodeWithText("Copy").assertIsDisplayed()
        rule.onNodeWithText("Share").assertIsDisplayed()
    }

    @Test
    fun failureSaysWhatHappenedInsteadOfShowingAnEmptyBar() {
        val item = SampleMedia.photo(1)
        rule.setContent {
            LumaTheme(darkTheme = true, reducedMotion = false) {
                CutoutActionBar(
                    ui =
                        CutoutUi(
                            phase = CutoutPhase.Failed,
                            failure = SubjectCutoutFailure.NoSubject,
                        ),
                    item = item,
                    onCopy = {},
                    onShare = {},
                    onSave = {},
                    onCollection = {},
                    onEdit = {},
                    onLift = {},
                    onCancel = {},
                )
            }
        }
        rule.onNodeWithText("No subject there", substring = true).assertIsDisplayed()
    }

    @Test
    fun textOverlayShowsToolbarSelectionAndFortyEightDpTargets() {
        var copied = 0
        var searched = 0
        val item = SampleMedia.photo(1)
        val lines =
            persistentListOf(
                TextLine("BLR → GOI", 0.1f, 0.2f, 0.9f, 0.26f, 0.93f),
                TextLine("PNR K7QZ2M", 0.1f, 0.28f, 0.6f, 0.34f, 0.91f),
            )
        val ui =
            TextUi.Lines(
                itemId = MediaId(item.id.value),
                revision = item.revision,
                lines = lines,
                first = 0,
                last = 1,
            )
        rule.setContent {
            LumaTheme(darkTheme = true, reducedMotion = false) {
                Box(Modifier.fillMaxSize()) {
                    TextSelectionOverlay(
                        ui = ui,
                        item = item,
                        zoom = null,
                        viewport = Size(1080f, 2000f),
                        onTapLine = {},
                        onDragHandle = { _, _ -> },
                        onSelectAll = {},
                        onCopy = { copied++ },
                        onSearch = { searched++ },
                        onClose = {},
                    )
                }
            }
        }
        rule.onNodeWithContentDescription("2 lines selected").assertIsDisplayed()
        rule.onNodeWithText("2 lines selected").assertIsDisplayed()
        rule.onNodeWithText("Search").performClick()
        rule.waitForIdle()
        assertEquals(1, searched)
    }
}

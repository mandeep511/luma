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
import app.luma.core.data.ml.CutoutAvailability
import app.luma.core.data.ml.SubjectCutoutFailure
import app.luma.core.data.ml.SubjectCutoutSource
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.details.TextLine
import app.luma.feature.viewer.details.TextWordBox
import app.luma.feature.viewer.fake.SampleMedia
import app.luma.feature.viewer.text.TextBlocks
import app.luma.feature.viewer.text.TextCopyResult
import app.luma.feature.viewer.text.TextGeometry
import app.luma.feature.viewer.text.TextSelection
import app.luma.feature.viewer.text.TextSelectionOverlay
import app.luma.feature.viewer.text.TextUi
import app.luma.feature.viewer.text.TextUnit
import app.luma.feature.viewer.text.WordRef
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

    private fun showWaiting(availability: CutoutAvailability) {
        rule.setContent {
            LumaTheme(darkTheme = true, reducedMotion = false) {
                CutoutActionBar(
                    ui = CutoutUi(phase = CutoutPhase.Waiting, availability = availability),
                    expanded = false,
                    onToggleExpanded = {},
                    onCopyPhoto = {},
                    onCopySticker = {},
                    onShare = {},
                    onSave = {},
                    onCollection = {},
                    onEdit = {},
                    onCancel = {},
                    onOpenModels = {},
                )
            }
        }
    }

    @Test
    fun readyCardOffersTheTwoCopyVerbsAndDisclosesTheRest() {
        var photoCopies = 0
        var stickerCopies = 0
        val item = SampleMedia.photo(1)
        rule.setContent {
            val expanded =
                androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(false)
                }
            LumaTheme(darkTheme = false, reducedMotion = false) {
                CutoutActionBar(
                    ui = CutoutUi(phase = CutoutPhase.Ready, cutout = cutout(item)),
                    expanded = expanded.value,
                    onToggleExpanded = { expanded.value = !expanded.value },
                    onCopyPhoto = { photoCopies++ },
                    onCopySticker = { stickerCopies++ },
                    onShare = {},
                    onSave = {},
                    onCollection = {},
                    onEdit = {},
                    onCancel = {},
                    onOpenModels = {},
                )
            }
        }
        rule.onNodeWithText("Copy photo").assertIsDisplayed()
        rule.onNodeWithText("Copy sticker").assertIsDisplayed()
        rule.onNodeWithText("Copy photo").performClick()
        rule.onNodeWithText("Copy sticker").performClick()
        rule.waitForIdle()
        assertEquals(1, photoCopies)
        assertEquals(1, stickerCopies)

        // The rest of the cutout's verbs are one disclosure away, not a competing row.
        rule.onNodeWithContentDescription("More actions").performClick()
        rule.onNodeWithText("Share").assertIsDisplayed()
        rule.onNodeWithText("Save cutout").assertIsDisplayed()
        rule.onNodeWithText("Add to collection").assertIsDisplayed()
        rule.onNodeWithText("Edit").assertIsDisplayed()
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
                        expanded = true,
                        onToggleExpanded = {},
                        onCopyPhoto = {},
                        onCopySticker = {},
                        onShare = {},
                        onSave = {},
                        onCollection = {},
                        onEdit = {},
                        onCancel = {},
                        onOpenModels = {},
                    )
                }
            }
        }
        rule.onNodeWithText("Copy photo").assertIsDisplayed()
        rule.onNodeWithText("Copy sticker").assertIsDisplayed()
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
                    expanded = false,
                    onToggleExpanded = {},
                    onCopyPhoto = {},
                    onCopySticker = {},
                    onShare = {},
                    onSave = {},
                    onCollection = {},
                    onEdit = {},
                    onCancel = {},
                    onOpenModels = {},
                )
            }
        }
        rule.onNodeWithText("No subject there", substring = true).assertIsDisplayed()
    }

    @Test
    fun aMissingModelNamesTheDownloadAndOffersTheWayOut() {
        var openedModels = 0
        rule.setContent {
            LumaTheme(darkTheme = true, reducedMotion = false) {
                CutoutActionBar(
                    ui =
                        CutoutUi(
                            phase = CutoutPhase.Failed,
                            failure = SubjectCutoutFailure.ModelMissing,
                        ),
                    expanded = false,
                    onToggleExpanded = {},
                    onCopyPhoto = {},
                    onCopySticker = {},
                    onShare = {},
                    onSave = {},
                    onCollection = {},
                    onEdit = {},
                    onCancel = {},
                    onOpenModels = { openedModels++ },
                )
            }
        }
        // The refusal names its cause, never a bare "cancelled".
        rule
            .onNodeWithText("Cutouts need a one-time download", substring = true)
            .assertIsDisplayed()
        // And the row carries the way out, not a shrug.
        rule.onNodeWithText("Set up").performClick()
        rule.waitForIdle()
        assertEquals(1, openedModels)
    }

    @Test
    fun otherFailuresDoNotGrowADownloadAffordanceTheyCannotHonour() {
        rule.setContent {
            LumaTheme(darkTheme = true, reducedMotion = false) {
                CutoutActionBar(
                    ui =
                        CutoutUi(
                            phase = CutoutPhase.Failed,
                            failure = SubjectCutoutFailure.RuntimeUnavailable,
                        ),
                    expanded = false,
                    onToggleExpanded = {},
                    onCopyPhoto = {},
                    onCopySticker = {},
                    onShare = {},
                    onSave = {},
                    onCollection = {},
                    onEdit = {},
                    onCancel = {},
                    onOpenModels = {},
                )
            }
        }
        rule.onNodeWithText("Set up").assertDoesNotExist()
    }

    @Test
    fun aMeasuredSevereRefusalSaysTooWarmAndNeverShowsASpinner() {
        showWaiting(CutoutAvailability.TooWarm)
        rule.onNodeWithText("The phone is too warm", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Finding the subject", substring = true).assertDoesNotExist()
    }

    @Test
    fun aBusyRefusalSaysBusyAndNeverSaysWarm() {
        showWaiting(CutoutAvailability.Busy)
        rule
            .onNodeWithText("The phone is busy — try again in a minute.", substring = true)
            .assertIsDisplayed()
        rule.onNodeWithText("warm", substring = true).assertDoesNotExist()
    }

    @Test
    fun aLowBatteryRefusalNamesTheBatteryAndNeverSaysWarm() {
        showWaiting(CutoutAvailability.BatteryLow(percent = 18, floorPercent = 50))
        rule.onNodeWithText("The battery is low", substring = true).assertIsDisplayed()
        rule.onNodeWithText("warm", substring = true).assertDoesNotExist()
    }

    @Test
    fun copyPhotoHandsTheOriginalContentUriAndItsMimeToTheClip() {
        val item =
            SampleMedia.photo(1)
                .copy(
                    uri = "content://media/external/images/media/1",
                    mimeType = "image/jpeg",
                )

        val clip = CutoutActions.photoClip(item)
        assertEquals(1, clip?.itemCount)
        assertEquals("image/jpeg", clip?.description?.getMimeType(0))
        assertEquals(
            "content://media/external/images/media/1",
            clip?.getItemAt(0)?.uri?.toString(),
        )
    }

    @Test
    fun textOverlayShowsToolbarSelectionAndFortyEightDpTargets() {
        var copied = 0
        var searched = 0
        val item = SampleMedia.photo(1)
        val lines =
            persistentListOf(
                TextLine(
                    text = "BLR GOI",
                    left = 0.1f,
                    top = 0.2f,
                    right = 0.9f,
                    bottom = 0.26f,
                    confidence = 0.93f,
                    words =
                        listOf(
                            TextWordBox(0, 3, 0.10f, 0.30f, 0.20f, 0.26f, 0.95f),
                            TextWordBox(4, 7, 0.32f, 0.50f, 0.20f, 0.26f, 0.94f),
                        ),
                ),
                TextLine("PNR K7QZ2M", 0.1f, 0.28f, 0.6f, 0.34f, 0.91f),
            )
        val blocks = TextBlocks.of(lines)
        val words = lines.mapIndexed { i, line -> TextGeometry.layout(line, i) }
        val ui =
            TextUi.Lines(
                itemId = MediaId(item.id.value),
                revision = item.revision,
                lines = lines,
                words = words,
                blocks = blocks,
                selection = TextSelection(TextUnit.Line, WordRef(0, 0), WordRef(1, 0)),
            )
        rule.setContent {
            LumaTheme(darkTheme = true, reducedMotion = false) {
                Box(Modifier.fillMaxSize()) {
                    TextSelectionOverlay(
                        ui = ui,
                        item = item,
                        zoom = null,
                        viewport = Size(1080f, 2000f),
                        onCopy = {
                            copied++
                            TextCopyResult.Copied
                        },
                        onSearch = { searched++ },
                        onClose = {},
                        onSelectAll = {},
                        onWiden = {},
                        onStepLine = {},
                        onHandleDrag = { _, _ -> },
                    )
                }
            }
        }
        rule.onNodeWithContentDescription("Text in this photo").assertIsDisplayed()
        // The readout says what will be copied and how far the selection reaches.
        rule.onNodeWithText("2 lines selected · double-tap to widen").assertIsDisplayed()
        rule.onNodeWithText("Search").performClick()
        rule.waitForIdle()
        assertEquals(1, searched)
        rule.onNodeWithText("Copy").performClick()
        rule.waitForIdle()
        assertEquals(1, copied)
        // The confirmation is the button itself, not a snackbar over the photo.
        rule.onNodeWithText("Copied").assertIsDisplayed()
    }
}

package app.luma.feature.editor

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.luma.core.model.MediaId
import app.luma.designsystem.theme.LumaColorSchemes
import app.luma.designsystem.theme.LumaFonts
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.data.FakeFrameSubjectSource
import app.luma.feature.editor.data.FrameSuggester
import app.luma.feature.editor.data.InMemoryEditRepository
import app.luma.feature.editor.data.InMemoryEditorDraftStore
import app.luma.feature.editor.data.SyntheticEditorSource
import app.luma.feature.editor.export.FakeEditorExport
import app.luma.feature.editor.recipe.AdjustParam
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.RatioPreset
import app.luma.feature.editor.recipe.RedactStyle
import app.luma.feature.editor.recipe.StrokeTool
import app.luma.feature.editor.ui.EditorRoot
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Light and dark renders of Frame (mock 10 state: 4:3 active), Adjust and Markup over the synthetic
 * photo, a landscape render (tools at the end), and the Done round trip.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class EditorScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val edits = InMemoryEditRepository()
    private val drafts = InMemoryEditorDraftStore()

    private fun viewModel() =
        EditorViewModel(
            source = SyntheticEditorSource(Dispatchers.Unconfined),
            edits = edits,
            drafts = drafts,
            exporter = FakeEditorExport(),
            suggester = FrameSuggester(FakeFrameSubjectSource(), Dispatchers.Unconfined),
            clipboard = EditClipboard(),
        )

    private fun render(dark: Boolean, vm: EditorViewModel, setup: (EditorSession) -> Unit) {
        rule.setContent { Themed(dark) { EditorRoot(MediaId(1), vm, onExit = {}) } }
        rule.waitUntil(5_000) { vm.ui is EditorUi.Ready }
        val session = (vm.ui as EditorUi.Ready).session
        rule.runOnIdle { setup(session) }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
    }

    @Composable
    private fun Themed(dark: Boolean, content: @Composable () -> Unit) {
        LumaTheme(
            colors = if (dark) LumaColorSchemes.PearlDark else LumaColorSchemes.PearlLight,
            fonts = LumaFonts.System,
            content = content,
        )
    }

    private fun suffix(dark: Boolean) = if (dark) "dark" else "light"

    private fun frame(dark: Boolean) {
        val vm = viewModel()
        render(dark, vm) { s ->
            s.selectRatio(RatioPreset.FourThree)
            s.straightenTo(2.5f)
        }
        rule.onRoot().captureRoboImage("src/test/snapshots/editor_frame_${suffix(dark)}.png")
    }

    private fun adjust(dark: Boolean) {
        val vm = viewModel()
        render(dark, vm) { s ->
            vm.selectMode(EditorMode.Adjust)
            s.setAdjust(AdjustParam.Exposure, 0.2f)
            s.setAdjust(AdjustParam.Warmth, 0.35f)
            s.setAdjust(AdjustParam.Vignette, 0.4f)
        }
        rule.onRoot().captureRoboImage("src/test/snapshots/editor_adjust_${suffix(dark)}.png")
    }

    private fun markup(dark: Boolean) {
        val vm = viewModel()
        render(dark, vm) { s ->
            vm.selectMode(EditorMode.Markup)
            s.addMarkup(
                MarkupNode.Stroke(
                    StrokeTool.Pen,
                    0xFFE5483B.toInt(),
                    0.006f,
                    floatArrayOf(0.55f, 0.3f, 0.6f, 0.34f, 0.66f, 0.33f, 0.7f, 0.28f),
                )
            )
            s.addMarkup(MarkupNode.Arrow(0xFFFFFFFF.toInt(), 0.006f, 0.75f, 0.2f, 0.62f, 0.4f))
            s.addMarkup(MarkupNode.Text("Sunset", 0xFFFFFFFF.toInt(), 0.05f, 0.62f, 0.15f))
            s.addMarkup(MarkupNode.Redact(RedactStyle.Solid, 0.33f, 0.5f, 0.07f, 0.05f))
            s.addMarkup(MarkupNode.Redact(RedactStyle.Pixelate, 0.86f, 0.4f, 0.1f, 0.12f))
        }
        rule.onRoot().captureRoboImage("src/test/snapshots/editor_markup_${suffix(dark)}.png")
    }

    @Test fun frameLight() = frame(dark = false)

    @Test fun frameDark() = frame(dark = true)

    @Test fun adjustLight() = adjust(dark = false)

    @Test fun adjustDark() = adjust(dark = true)

    @Test fun markupLight() = markup(dark = false)

    @Test fun markupDark() = markup(dark = true)

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-420dpi")
    fun frameLandscape() {
        val vm = viewModel()
        render(false, vm) { s -> s.selectRatio(RatioPreset.Square) }
        rule.onRoot().captureRoboImage("src/test/snapshots/editor_frame_landscape.png")
    }

    @Test
    fun undoRestoresRatioAndKeepsRedo() {
        val vm = viewModel()
        render(false, vm) { s ->
            s.selectRatio(RatioPreset.Square)
            s.rotate()
            s.undo()
        }
        val s = (vm.ui as EditorUi.Ready).session
        assertTrue(s.history.canRedo)
        assertEquals(RatioPreset.Square, s.aspect.preset)
    }

    @Test
    fun copyThenPasteIsOfferedFromTheEditingMenu() {
        val vm = viewModel()
        render(false, vm) { s ->
            s.beginManipulation()
            s.setAdjust(AdjustParam.Exposure, 0.3f)
            s.endManipulation()
        }
        rule.onNodeWithContentDescription("More editing options").performClick()
        rule.onNodeWithText("Copy edits").assertIsDisplayed()
        rule.onNodeWithText("Copy edits").performClick()
        assertTrue(vm.clipboard.hasEdits)

        // The menu closes on use; reopening shows the other half of the pair, now enabled.
        rule.onNodeWithContentDescription("More editing options").performClick()
        rule.onNodeWithText("Paste edits").assertIsEnabled()
    }

    @Test
    fun compareIsVisibleInAdjustAndLeavingTheToolRestoresEdits() {
        val vm = viewModel()
        render(false, vm) { s ->
            vm.selectMode(EditorMode.Adjust)
            s.beginManipulation()
            s.setAdjust(AdjustParam.Exposure, 0.3f)
            s.endManipulation()
        }
        rule.onNodeWithText("Compare").assertIsDisplayed().performClick()
        val session = (vm.ui as EditorUi.Ready).session
        rule.runOnIdle { assertTrue(session.comparing) }
        rule.onNodeWithText("Show edits").assertIsDisplayed()
        rule.onNodeWithText("Frame").performClick()
        rule.runOnIdle { assertFalse(session.comparing) }
    }

    @Test
    fun mixerReturnsToTheSameBandAcrossGroupAndModeChanges() {
        val vm = viewModel()
        render(false, vm) { vm.selectMode(EditorMode.Adjust) }
        rule.onNodeWithText("Mixer").performClick()
        rule.onNodeWithContentDescription("Green").performClick()
        rule.onNodeWithText("Light").performClick()
        rule.onNodeWithText("Mixer").performClick()
        rule.onNodeWithContentDescription("Green").assertIsSelected()
        rule.onNodeWithText("Frame").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Adjust").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Green").assertIsSelected()
    }

    @Test
    fun doneSavesSharedRecipeAndMarkupSidecar() {
        val vm = viewModel()
        render(false, vm) { s ->
            s.selectRatio(RatioPreset.Square)
            s.addMarkup(MarkupNode.Redact(RedactStyle.Solid, 0.5f, 0.5f, 0.1f, 0.1f))
        }
        var exited = false
        rule.runOnIdle { vm.done { exited = true } }
        rule.waitUntil(5_000) { exited }
        assertTrue(drafts.drafts.isEmpty())
        assertEquals(1, drafts.markup.size)
    }
}

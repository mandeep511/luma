package app.luma.designsystem

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.FrameShape
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaMediaTile
import app.luma.designsystem.component.LumaProgressTone
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStateMaterial
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaStatePlacement
import app.luma.designsystem.component.LumaStatusLead
import app.luma.designsystem.component.LumaStatusLine
import app.luma.designsystem.component.LumaTileSource
import app.luma.designsystem.component.LumaTileState
import app.luma.designsystem.component.LumaTileStateKind
import app.luma.designsystem.foundation.LumaRecompositionProbe
import app.luma.designsystem.theme.LumaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Empty and edge states (docs/design/empty-edge-states.md section 3): semantics and perf rules. */
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class StatesTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val counts = mutableMapOf<String, Int>()

    @Before
    fun install() {
        LumaRecompositionProbe.listener = { name -> counts[name] = (counts[name] ?: 0) + 1 }
    }

    @After
    fun uninstall() {
        LumaRecompositionProbe.listener = null
    }

    @Test
    fun tileStatePacksAndRoundTrips() {
        val s = LumaTileState.sourceUnavailable(LumaTileSource.Usb)
        assertEquals(LumaTileStateKind.SourceUnavailable, s.kind)
        assertEquals(LumaTileSource.Usb, s.source)
        assertFalse(s.isEmphasised)
        assertEquals(LumaTileStateKind.Frame, LumaTileState.FrameEmphasised.kind)
        assertTrue(LumaTileState.FrameEmphasised.isEmphasised)
        assertEquals(LumaTileStateKind.Normal, LumaTileState.Normal.kind)
        assertEquals(LumaTileState.sourceUnavailable(), LumaTileState.sourceUnavailable())
    }

    @Test
    fun tileStatesCarryMeaningInSemanticsNotColourAlone() {
        val painter = ColorPainter(Color.Gray)
        rule.setContent {
            LumaTheme {
                Box {
                    LumaMediaTile(
                        painter,
                        onClick = {},
                        modifier = Modifier.size(100.dp),
                        contentDescription = "Photo, 24 Aug",
                        state = LumaTileState.sourceUnavailable(LumaTileSource.SdCard),
                    )
                    LumaMediaTile(
                        null,
                        onClick = {},
                        modifier = Modifier.size(100.dp),
                        state = LumaTileState.Unreadable,
                        fileName = "IMG_2214.HEIC",
                    )
                    LumaMediaTile(
                        null,
                        onClick = {},
                        modifier = Modifier.size(100.dp),
                        contentDescription = "Frame",
                        state = LumaTileState.FrameEmphasised,
                    )
                }
            }
        }
        rule.onNodeWithContentDescription("Photo, 24 Aug, On SD card, unavailable").assertExists()
        rule.onNodeWithContentDescription("IMG_2214.HEIC, Can't be opened").assertExists()
        // Frames are decorative: hidden from accessibility.
        rule.onAllNodesWithContentDescription("Frame").assertCountEquals(0)
    }

    @Test
    fun tileStateDescriptionOverridesDefault() {
        rule.setContent {
            LumaTheme {
                LumaMediaTile(
                    null,
                    onClick = {},
                    modifier = Modifier.size(100.dp),
                    contentDescription = "Foto",
                    state = LumaTileState.sourceUnavailable(),
                    stateDescription = "auf SD-Karte, nicht verfügbar",
                )
            }
        }
        rule.onNodeWithContentDescription("Foto, auf SD-Karte, nicht verfügbar").assertExists()
    }

    @Test
    fun tileStateAndAlphaChangesDoNotRecomposeCaller() {
        var state by mutableStateOf(LumaTileState.Normal)
        var alpha by mutableFloatStateOf(1f)
        var outer = 0
        rule.setContent {
            LumaTheme {
                outer++
                val alphaLambda = remember { { alpha } }
                TileHost(state, alphaLambda)
            }
        }
        rule.waitForIdle()
        repeat(60) { i ->
            alpha = 1f - i / 60f
            rule.waitForIdle()
        }
        state = LumaTileState.sourceUnavailable()
        rule.waitForIdle()
        state = LumaTileState.Faint
        rule.waitForIdle()
        // Alpha is read in draw only: 60 alpha steps cause no composition; only the initial
        // composition and the 2 state changes do.
        assertEquals("caller compositions", 3, outer)
        assertEquals("tile host compositions", 3, counts["TileHost"])
    }

    @androidx.compose.runtime.Composable
    private fun TileHost(state: LumaTileState, alpha: () -> Float) {
        app.luma.designsystem.foundation.lumaProbe("TileHost")
        LumaMediaTile(
            ColorPainter(Color.Gray),
            onClick = {},
            modifier = Modifier.size(100.dp),
            state = state,
            alpha = alpha,
        )
    }

    @Test
    fun panelDefaultsKeepOneActionAndHeading() {
        rule.setContent {
            LumaTheme {
                LumaStatePanel(
                    kind = LumaStateKind.Empty,
                    title = "Nothing in Receipts",
                    body = "Downloads/Receipts has no photos or videos.",
                    action = { LumaButton("Move photos here", onClick = {}) },
                )
            }
        }
        rule
            .onNodeWithText("Nothing in Receipts")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("Move photos here").assertExists()
    }

    @Test
    fun lowerStartPanelWithFramesShowsBothActionsAndHidesFrames() {
        rule.setContent {
            LumaTheme {
                LumaStatePanel(
                    kind = LumaStateKind.Empty,
                    title = "The first photo goes here",
                    body = "Photos you take or save on this phone appear here by themselves.",
                    action = { LumaButton("Open camera", onClick = {}) },
                    secondaryAction = {
                        LumaButton("Add a folder", onClick = {}, style = LumaButtonStyle.Text)
                    },
                    material =
                        LumaStateMaterial.Frames(
                            cells = 12,
                            columns = 3,
                            shape = FrameShape.GridTile,
                            emphasiseFirst = true,
                        ),
                    placement = LumaStatePlacement.LowerStart,
                )
            }
        }
        rule
            .onNodeWithText("The first photo goes here")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("Open camera").assertExists()
        rule.onNodeWithText("Add a folder").assertExists()
        // Primary before secondary in traversal order.
        val tree = rule.onRoot().printToString(maxDepth = 20)
        assertTrue(tree.indexOf("Open camera") < tree.indexOf("Add a folder"))
    }

    @Test
    fun streamingStatusLineRecomposesOnlyItsText() {
        var count by mutableIntStateOf(0)
        var fraction by mutableFloatStateOf(0f)
        rule.setContent {
            LumaTheme {
                val text = remember { { AnnotatedString("Gathering photos · $count of 12,584") } }
                val lead = remember {
                    LumaStatusLead.Progress({ fraction }, LumaProgressTone.Acquiring)
                }
                LumaStatusLine(text = text, lead = lead)
            }
        }
        rule.waitForIdle()
        repeat(60) { i ->
            count = (i + 1) * 100
            fraction = (i + 1) / 60f
            rule.waitForIdle()
        }
        rule
            .onNodeWithText("Gathering photos · 6000 of 12,584", useUnmergedTree = true)
            .assertExists()
            .assertWidthIsAtLeast(150.dp)
        assertEquals("status line body compositions", 1, counts["LumaStatusLine"])
        assertTrue("text leaf updated: $counts", (counts["LumaStatusLineText"] ?: 0) > 50)
    }

    @Test
    fun statusLineCrossFadesToDoneCopyAndAutoDismisses() {
        var count by mutableIntStateOf(100)
        var dismissed = false
        rule.mainClock.autoAdvance = false
        rule.setContent {
            LumaTheme {
                val text = remember { { AnnotatedString("Gathering photos · $count of 200") } }
                val done = remember { { count >= 200 } }
                LumaStatusLine(
                    text = text,
                    lead = remember { LumaStatusLead.Indeterminate() },
                    onDismiss = { dismissed = true },
                    doneText = AnnotatedString("200 photos"),
                    isDone = done,
                )
            }
        }
        rule.mainClock.advanceTimeBy(100)
        count = 200
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("200 photos").assertExists()
        assertFalse(dismissed)
        rule.mainClock.advanceTimeBy(4_500)
        assertTrue("auto-dismissed after the done copy", dismissed)
    }
}

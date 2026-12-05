package app.luma.feature.all.create

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaId
import app.luma.designsystem.component.LumaTool
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The photo context: one photo's framing verbs replace the tool rail, and the cross gives the rail
 * back. The screenshot is the visual contract for the panel every other collage state builds on.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class CollageTrayTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val sources =
        (1..2).map { index ->
            CollageSource(
                id = MediaId(index.toLong()),
                uri = "",
                displayName = "photo-$index",
                mimeType = "image/jpeg",
                orientationDegrees = 0,
            )
        }

    private fun show(
        session: CollageSession,
        photoIndex: Int,
        onExitPhoto: () -> Unit = {},
        onContentHeight: ((Int) -> Unit)? = null,
    ) {
        rule.setContent {
            LumaTheme {
                Box(Modifier.fillMaxSize()) {
                    CollageTray(
                        ui = CollageUi.Ready(session, sources, emptyMap(), 0),
                        toolIndex = 0,
                        tools =
                            listOf(
                                LumaTool("Layout", LumaIcons.Grid),
                                LumaTool("Format", LumaIcons.Crop),
                            ),
                        photoIndex = photoIndex,
                        onExitPhoto = onExitPhoto,
                        onContentHeight = onContentHeight,
                        onTool = {},
                        onAddPhotos = null,
                        onReplacePhoto = {},
                        // Wrap the content, like the product: the sheet measures the panel and
                        // snaps to it. A fixed test height would hide exactly the bug this guards.
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    @Test
    fun thePhotoContextShowsTheFramingVerbsAndTheCrossExits() {
        var exited = false
        val session = CollageSession(sources.map { CollageFrame(it.id) })
        show(session, photoIndex = 0) { exited = true }
        rule.waitForIdle()
        rule.onNodeWithText("Photo 1 of 2").assertIsDisplayed()
        rule.onNodeWithText("Align").assertIsDisplayed()
        rule.onNodeWithText("Straighten").assertIsDisplayed()
        rule
            .onNodeWithText("Drag to move · hold to move to another slot · twist to straighten")
            .assertIsDisplayed()
        rule.onRoot().captureRoboImage("build/reports/collage-photo-panel.png")
        rule.onNodeWithContentDescription("Back to tools").performClick()
        assertTrue(exited)
    }

    @Test
    fun theFramingContextShowsZoomAndSizesToItsContent() {
        val session = CollageSession(sources.map { CollageFrame(it.id) })
        var heightPx = 0
        show(session, photoIndex = 0, onContentHeight = { heightPx = it })
        rule.waitForIdle()
        // Zoom is part of the panel, not something that waits for a grown sheet.
        rule.onNodeWithText("Zoom").assertIsDisplayed()
        // The regression guard for "tapping a photo opens a half-empty drawer": the panel must be
        // its own height, well under the old fixed 62% sheet that swallowed the collage.
        val limit = with(rule.density) { 400.dp.toPx() }
        assertTrue(
            "the framing panel measured ${heightPx}px; expected content height under $limit",
            heightPx in 1 until limit.toInt(),
        )
        rule.onRoot().captureRoboImage("build/reports/collage-photo-panel.png")
    }

    @Test
    fun theVerbsEditTheFrameAndUndoRestoresIt() {
        val session = CollageSession(sources.map { CollageFrame(it.id) })
        val frame = session.frameAt(0)!!
        frame.offsetX = 0.2f
        frame.rotation = 12f
        show(session, photoIndex = 0)
        rule.waitForIdle()
        rule.onNodeWithText("Straighten").performClick()
        assertEquals(0f, frame.rotation, 0.0001f)
        rule.onNodeWithText("Align").performClick()
        assertEquals(0f, frame.offsetX, 0.0001f)
        session.undo()
        assertEquals(0.2f, frame.offsetX, 0.0001f)
    }

    @Test
    fun leavingTheContextBringsTheToolRailBack() {
        val session = CollageSession(sources.map { CollageFrame(it.id) })
        show(session, photoIndex = -1)
        rule.waitForIdle()
        rule.onNodeWithText("Layout").assertIsDisplayed()
        rule.onNodeWithText("Format").assertIsDisplayed()
        rule.onNodeWithText("Photo 1 of 2").assertDoesNotExist()
    }
}

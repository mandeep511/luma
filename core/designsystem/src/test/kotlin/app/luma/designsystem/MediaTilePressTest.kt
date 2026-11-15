package app.luma.designsystem

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaMediaTile
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A photo's press feedback must not shrink the source before its shared-element flight. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-mdpi")
class MediaTilePressTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun pressedPhotoKeepsItsImageAtTheMeasuredTileEdges() {
        rule.setContent {
            LumaTheme {
                Box(Modifier.size(200.dp).background(Color.Black)) {
                    LumaMediaTile(
                        ColorPainter(Color.White),
                        onClick = {},
                        modifier = Modifier.size(200.dp),
                        contentDescription = "Photo",
                    )
                }
            }
        }
        val photo = rule.onNodeWithContentDescription("Photo")
        rule.mainClock.autoAdvance = false
        photo.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(160)
        val pixels = photo.captureToImage().toPixelMap()
        // A 0.975 press scale leaves a 2.5px black strip here. The warm wash may change colour,
        // but the image must keep covering both measured edges throughout the press.
        val middle = pixels.height / 2
        assertTrue("left edge must remain covered", pixels[1, middle].red > 0.5f)
        assertTrue("right edge must remain covered", pixels[pixels.width - 2, middle].red > 0.5f)
        photo.performTouchInput { up() }
        rule.mainClock.autoAdvance = true
    }
}

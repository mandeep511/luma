package app.luma.designsystem.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Corner radii and shapes. SPEC: image 8, card 16, sheet 24, pills fully rounded. */
@Immutable
class LumaShapes(
    val imageRadius: Dp = 8.dp,
    /** Grid tiles. Kept separate from [imageRadius] so density tuning never moves cover radii. */
    val gridTileRadius: Dp = 8.dp,
    val cardRadius: Dp = 16.dp,
    /** Ratio tiles, text fields, tray tiles: one step below card (BOARD 05/07). */
    val controlRadius: Dp = 12.dp,
    val sheetRadius: Dp = 24.dp,
    val checkRadius: Dp = 4.dp,
    val faceBoxRadius: Dp = 12.dp,
) {
    val image: Shape = RoundedCornerShape(imageRadius)
    val gridTile: Shape = RoundedCornerShape(gridTileRadius)
    val card: Shape = RoundedCornerShape(cardRadius)
    val control: Shape = RoundedCornerShape(controlRadius)
    val sheet: Shape = RoundedCornerShape(topStart = sheetRadius, topEnd = sheetRadius)
    val dialog: Shape = RoundedCornerShape(sheetRadius)
    val pill: Shape = RoundedCornerShape(percent = 50)
    val circle: Shape = CircleShape
    val check: Shape = RoundedCornerShape(checkRadius)
    val faceBox: Shape = RoundedCornerShape(faceBoxRadius)
}

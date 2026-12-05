package app.luma.designsystem.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Luma's icon set: 24dp grid, 1.6 strokes, round caps and joins, so glyphs feel drawn with the same
 * pen as the humanist sans. Filled variants are used only for the active dock destination and
 * on-media badges. Each icon is built lazily once and cached.
 *
 * Kept in-house (no material-icons-extended): about 70 glyphs instead of a multi-megabyte
 * dependency, and stroke weights tuned to the type.
 */
object LumaIcons {
    val ArrowBack by lazy {
        icon("ArrowBack") {
            stroke {
                moveTo(19f, 12f)
                horizontalLineTo(5f)
                moveTo(11f, 6f)
                lineTo(5f, 12f)
                lineTo(11f, 18f)
            }
        }
    }
    val Close by lazy {
        icon("Close") {
            stroke {
                moveTo(6.5f, 6.5f)
                lineTo(17.5f, 17.5f)
                moveTo(17.5f, 6.5f)
                lineTo(6.5f, 17.5f)
            }
        }
    }
    val Check by lazy {
        icon("Check") {
            stroke(2f) {
                moveTo(5f, 12.5f)
                lineTo(9.5f, 17f)
                lineTo(19f, 7.5f)
            }
        }
    }
    val ChevronRight by lazy {
        icon("ChevronRight") {
            stroke {
                moveTo(9.5f, 6f)
                lineTo(15.5f, 12f)
                lineTo(9.5f, 18f)
            }
        }
    }
    val ChevronDown by lazy {
        icon("ChevronDown") {
            stroke {
                moveTo(6f, 9.5f)
                lineTo(12f, 15.5f)
                lineTo(18f, 9.5f)
            }
        }
    }
    val ChevronUp by lazy {
        icon("ChevronUp") {
            stroke {
                moveTo(6f, 14.5f)
                lineTo(12f, 8.5f)
                lineTo(18f, 14.5f)
            }
        }
    }
    /** Utility settings cog, cached like the rest of the 24dp set. */
    val Settings by lazy {
        icon("Settings") {
            stroke {
                moveTo(9.015f, 4.794f)
                lineTo(9.666f, 2.276f)
                lineTo(14.334f, 2.276f)
                lineTo(14.985f, 4.794f)
                lineTo(14.985f, 4.794f)
                lineTo(17.225f, 3.474f)
                lineTo(20.526f, 6.775f)
                lineTo(19.206f, 9.015f)
                lineTo(19.206f, 9.015f)
                lineTo(21.724f, 9.666f)
                lineTo(21.724f, 14.334f)
                lineTo(19.206f, 14.985f)
                lineTo(19.206f, 14.985f)
                lineTo(20.526f, 17.225f)
                lineTo(17.225f, 20.526f)
                lineTo(14.985f, 19.206f)
                lineTo(14.985f, 19.206f)
                lineTo(14.334f, 21.724f)
                lineTo(9.666f, 21.724f)
                lineTo(9.015f, 19.206f)
                lineTo(9.015f, 19.206f)
                lineTo(6.775f, 20.526f)
                lineTo(3.474f, 17.225f)
                lineTo(4.794f, 14.985f)
                lineTo(4.794f, 14.985f)
                lineTo(2.276f, 14.334f)
                lineTo(2.276f, 9.666f)
                lineTo(4.794f, 9.015f)
                lineTo(4.794f, 9.015f)
                lineTo(3.474f, 6.775f)
                lineTo(6.775f, 3.474f)
                lineTo(9.015f, 4.794f)
                close()
                circle(12f, 12f, 3.2f)
            }
        }
    }
    val Search by lazy {
        icon("Search") {
            stroke {
                circle(10.5f, 10.5f, 6f)
                moveTo(15f, 15f)
                lineTo(20f, 20f)
            }
        }
    }

    /** AI Search: magnifier with a small four-point sparkle (board 03). */
    val SearchSparkle by lazy {
        icon("SearchSparkle") {
            stroke {
                circle(10f, 12f, 6f)
                moveTo(14.4f, 16.4f)
                lineTo(19.5f, 21.5f)
            }
            fill { star(18.6f, 4.6f, 3.0f) }
        }
    }

    /** AI affordance: one larger and one small four-point star. Never a gradient, never purple. */
    val Sparkle by lazy {
        icon("Sparkle") {
            fill {
                star(10.5f, 13f, 7.5f)
                star(18.5f, 5.5f, 3f)
            }
        }
    }

    val Grid by lazy {
        icon("Grid") {
            stroke {
                roundRect(4f, 4f, 7f, 7f, 1.6f)
                roundRect(13f, 4f, 7f, 7f, 1.6f)
                roundRect(4f, 13f, 7f, 7f, 1.6f)
                roundRect(13f, 13f, 7f, 7f, 1.6f)
            }
        }
    }
    val MoreVert by lazy {
        icon("MoreVert") {
            fill {
                circle(12f, 5.5f, 1.6f)
                circle(12f, 12f, 1.6f)
                circle(12f, 18.5f, 1.6f)
            }
        }
    }
    val MoreHoriz by lazy {
        icon("MoreHoriz") {
            fill {
                circle(5.5f, 12f, 1.6f)
                circle(12f, 12f, 1.6f)
                circle(18.5f, 12f, 1.6f)
            }
        }
    }
    val Pin by lazy {
        icon("Pin") {
            stroke {
                moveTo(14.5f, 3.5f)
                lineTo(20.5f, 9.5f)
                moveTo(16.2f, 5.2f)
                lineTo(12.6f, 8.8f)
                lineTo(8.6f, 8.2f)
                lineTo(6.8f, 10f)
                lineTo(14f, 17.2f)
                lineTo(15.8f, 15.4f)
                lineTo(15.2f, 11.4f)
                lineTo(18.8f, 7.8f)
                moveTo(10.4f, 13.6f)
                lineTo(4.5f, 19.5f)
            }
        }
    }
    val CloudOff by lazy {
        icon("CloudOff") {
            stroke {
                moveTo(8f, 18f)
                horizontalLineTo(17.5f)
                arcTo(3.4f, 3.4f, 0f, false, false, 18.6f, 11.4f)
                arcTo(5.6f, 5.6f, 0f, false, false, 9.2f, 8.6f)
                moveTo(6.6f, 10.4f)
                arcTo(3.9f, 3.9f, 0f, false, false, 8f, 18f)
                moveTo(4f, 4f)
                lineTo(20f, 20f)
            }
        }
    }
    val Play by lazy {
        icon("Play") {
            fill {
                moveTo(8f, 5.5f)
                lineTo(18.5f, 12f)
                lineTo(8f, 18.5f)
                close()
            }
        }
    }
    val Heart by lazy { icon("Heart") { stroke { heart() } } }
    val HeartFilled by lazy { icon("HeartFilled") { fill { heart() } } }
    val Share by lazy {
        icon("Share") {
            stroke {
                circle(17.5f, 5.5f, 2.5f)
                circle(6.5f, 12f, 2.5f)
                circle(17.5f, 18.5f, 2.5f)
                moveTo(8.7f, 10.8f)
                lineTo(15.3f, 6.8f)
                moveTo(8.7f, 13.2f)
                lineTo(15.3f, 17.2f)
            }
        }
    }
    val Folder by lazy { icon("Folder") { stroke { folder() } } }
    val FolderFilled by lazy { icon("FolderFilled") { fill { folder() } } }
    val Image by lazy {
        icon("Image") {
            stroke {
                roundRect(3.5f, 4.5f, 17f, 15f, 2.2f)
                moveTo(3.8f, 17f)
                lineTo(9f, 11.8f)
                lineTo(13f, 15.6f)
                lineTo(15.4f, 13.2f)
                lineTo(20.2f, 17.8f)
                circle(15.5f, 9f, 1.5f)
            }
        }
    }
    /** Active "All" dock glyph (board 03): solid photo with a knocked-out landscape. */
    val ImageFilled by lazy {
        icon("ImageFilled") {
            fill(PathFillType.EvenOdd) {
                roundRect(3.5f, 4.5f, 17f, 15f, 2.2f)
                moveTo(6f, 17f)
                lineTo(9.6f, 12.8f)
                lineTo(12.6f, 15.8f)
                lineTo(14.8f, 13.6f)
                lineTo(18f, 17f)
                close()
                circle(15.4f, 8.8f, 1.5f)
            }
        }
    }
    val Compass by lazy {
        icon("Compass") {
            stroke {
                circle(12f, 12f, 8.5f)
                moveTo(15.5f, 8.5f)
                lineTo(13.2f, 13.2f)
                lineTo(8.5f, 15.5f)
                lineTo(10.8f, 10.8f)
                close()
            }
        }
    }
    /** Active "Explore" dock glyph (mock 05). */
    val CompassFilled by lazy {
        icon("CompassFilled") {
            fill(PathFillType.EvenOdd) {
                circle(12f, 12f, 9f)
                moveTo(15.5f, 8.5f)
                lineTo(13.2f, 13.2f)
                lineTo(8.5f, 15.5f)
                lineTo(10.8f, 10.8f)
                close()
            }
        }
    }
    val Trash by lazy {
        icon("Trash") {
            stroke {
                moveTo(4.5f, 7f)
                horizontalLineTo(19.5f)
                moveTo(9.5f, 7f)
                verticalLineTo(4.8f)
                horizontalLineTo(14.5f)
                verticalLineTo(7f)
                moveTo(6.5f, 7f)
                lineTo(7.3f, 18.9f)
                arcTo(1.6f, 1.6f, 0f, false, false, 8.9f, 20.4f)
                horizontalLineTo(15.1f)
                arcTo(1.6f, 1.6f, 0f, false, false, 16.7f, 18.9f)
                lineTo(17.5f, 7f)
                moveTo(10.3f, 10.5f)
                verticalLineTo(16.5f)
                moveTo(13.7f, 10.5f)
                verticalLineTo(16.5f)
            }
        }
    }
    val Plus by lazy {
        icon("Plus") {
            stroke {
                moveTo(12f, 5f)
                verticalLineTo(19f)
                moveTo(5f, 12f)
                horizontalLineTo(19f)
            }
        }
    }
    val PlusCircle by lazy {
        icon("PlusCircle") {
            stroke {
                circle(12f, 12f, 8.5f)
                moveTo(12f, 8f)
                verticalLineTo(16f)
                moveTo(8f, 12f)
                horizontalLineTo(16f)
            }
        }
    }
    val Filter by lazy {
        icon("Filter") {
            stroke {
                moveTo(4f, 7f)
                horizontalLineTo(13f)
                moveTo(17f, 7f)
                horizontalLineTo(20f)
                moveTo(15f, 5f)
                verticalLineTo(9f)
                moveTo(4f, 12f)
                horizontalLineTo(7f)
                moveTo(11f, 12f)
                horizontalLineTo(20f)
                moveTo(9f, 10f)
                verticalLineTo(14f)
                moveTo(4f, 17f)
                horizontalLineTo(14f)
                moveTo(18f, 17f)
                horizontalLineTo(20f)
                moveTo(16f, 15f)
                verticalLineTo(19f)
            }
        }
    }
    val Calendar by lazy {
        icon("Calendar") {
            stroke {
                roundRect(4f, 5.5f, 16f, 14.5f, 2f)
                moveTo(4f, 10f)
                horizontalLineTo(20f)
                moveTo(8.5f, 3.5f)
                verticalLineTo(7f)
                moveTo(15.5f, 3.5f)
                verticalLineTo(7f)
            }
        }
    }
    val Hanger by lazy {
        icon("Hanger") {
            stroke {
                moveTo(10f, 6.5f)
                arcTo(2f, 2f, 0f, true, true, 12f, 8.5f)
                verticalLineTo(10f)
                lineTo(3.9f, 15.9f)
                arcTo(0.9f, 0.9f, 0f, false, false, 4.4f, 17.5f)
                horizontalLineTo(19.6f)
                arcTo(0.9f, 0.9f, 0f, false, false, 20.1f, 15.9f)
                lineTo(12f, 10f)
            }
        }
    }
    /** Search by image (board 03): scan corners around a landscape. */
    val ImageQuery by lazy {
        icon("ImageQuery") {
            stroke { frameCorners() }
            fill {
                moveTo(7f, 16.5f)
                lineTo(10.4f, 12.2f)
                lineTo(12.9f, 15f)
                lineTo(14.5f, 13.4f)
                lineTo(17f, 16.5f)
                close()
            }
        }
    }
    /** Freeform ratio. */
    val Frame by lazy { icon("Frame") { stroke { frameCorners() } } }
    /** Align the photo to the slot centre: a crosshair. */
    val Align by lazy {
        icon("Align") {
            stroke {
                circle(12f, 12f, 5.4f)
                moveTo(12f, 2.6f)
                verticalLineTo(6.6f)
                moveTo(12f, 17.4f)
                verticalLineTo(21.4f)
                moveTo(2.6f, 12f)
                horizontalLineTo(6.6f)
                moveTo(17.4f, 12f)
                horizontalLineTo(21.4f)
            }
        }
    }
    /** Straighten to a right angle: a level with its bubble. */
    val Straighten by lazy {
        icon("Straighten") {
            stroke { roundRect(3.5f, 8.5f, 17f, 7f, 3.5f) }
            fill { circle(12f, 12f, 1.4f) }
        }
    }
    val RatioSquare by lazy { icon("RatioSquare") { stroke { roundRect(6f, 6f, 12f, 12f, 1.5f) } } }
    val Ratio43 by lazy { icon("Ratio43") { stroke { roundRect(4.5f, 7f, 15f, 11f, 1.5f) } } }
    val Reset by lazy {
        icon("Reset") {
            stroke {
                moveTo(7.1f, 7.1f)
                arcTo(7f, 7f, 0f, true, true, 5f, 12f)
                moveTo(7.2f, 3.4f)
                verticalLineTo(7.2f)
                horizontalLineTo(11f)
            }
        }
    }
    val Retry by lazy {
        icon("Retry") {
            stroke {
                moveTo(16.9f, 7.1f)
                arcTo(7f, 7f, 0f, true, false, 19f, 12f)
                moveTo(16.8f, 3.4f)
                verticalLineTo(7.2f)
                horizontalLineTo(13f)
            }
        }
    }
    val Info by lazy {
        icon("Info") {
            stroke {
                circle(12f, 12f, 8.5f)
                moveTo(12f, 11f)
                verticalLineTo(16.5f)
            }
            fill { circle(12f, 7.9f, 1.1f) }
        }
    }
    val Alert by lazy {
        icon("Alert") {
            stroke {
                circle(12f, 12f, 8.5f)
                moveTo(12f, 7.5f)
                verticalLineTo(13f)
            }
            fill { circle(12f, 16.2f, 1.1f) }
        }
    }
    val Lock by lazy {
        icon("Lock") {
            stroke {
                roundRect(5f, 10.5f, 14f, 10f, 2f)
                moveTo(8f, 10.5f)
                verticalLineTo(8f)
                arcTo(4f, 4f, 0f, false, true, 16f, 8f)
                verticalLineTo(10.5f)
            }
            fill { circle(12f, 15.5f, 1.3f) }
        }
    }
    val Pause by lazy {
        icon("Pause") {
            fill {
                roundRect(7f, 5.5f, 3.2f, 13f, 1f)
                roundRect(13.8f, 5.5f, 3.2f, 13f, 1f)
            }
        }
    }
    /** Collapsed burst / stack on a tile. */
    val Burst by lazy {
        icon("Burst") {
            stroke {
                roundRect(8f, 8f, 11.5f, 11.5f, 2f)
                moveTo(5f, 15.5f)
                verticalLineTo(6.6f)
                arcTo(1.6f, 1.6f, 0f, false, true, 6.6f, 5f)
                horizontalLineTo(15.5f)
            }
        }
    }
    val Person by lazy {
        icon("Person") {
            stroke {
                circle(12f, 8.5f, 3.6f)
                moveTo(5f, 19.5f)
                arcTo(7f, 6.2f, 0f, false, true, 19f, 19.5f)
            }
        }
    }
    val PersonAdd by lazy {
        icon("PersonAdd") {
            stroke {
                circle(10f, 8.5f, 3.6f)
                moveTo(3.5f, 19.5f)
                arcTo(6.5f, 6f, 0f, false, true, 16.5f, 19.5f)
                moveTo(19f, 8f)
                verticalLineTo(13f)
                moveTo(16.5f, 10.5f)
                horizontalLineTo(21.5f)
            }
        }
    }
    val People by lazy {
        icon("People") {
            stroke {
                circle(9f, 9f, 3f)
                moveTo(3.5f, 18.5f)
                arcTo(5.5f, 5f, 0f, false, true, 14.5f, 18.5f)
                circle(16.2f, 9.6f, 2.4f)
                moveTo(15.8f, 13.7f)
                arcTo(4.6f, 4.4f, 0f, false, true, 20.5f, 18f)
            }
        }
    }
    val Link by lazy {
        icon("Link") {
            stroke {
                moveTo(10f, 14f)
                lineTo(14f, 10f)
                moveTo(11f, 7.5f)
                lineTo(12.8f, 5.7f)
                arcTo(3.5f, 3.5f, 0f, false, true, 17.8f, 10.7f)
                lineTo(16f, 12.5f)
                moveTo(13f, 16.5f)
                lineTo(11.2f, 18.3f)
                arcTo(3.5f, 3.5f, 0f, false, true, 6.2f, 13.3f)
                lineTo(8f, 11.5f)
            }
        }
    }
    val Pencil by lazy {
        icon("Pencil") {
            stroke {
                moveTo(5f, 19f)
                lineTo(5.7f, 15.5f)
                lineTo(15.6f, 5.6f)
                arcTo(1.6f, 1.6f, 0f, false, true, 17.9f, 5.6f)
                lineTo(18.4f, 6.1f)
                arcTo(1.6f, 1.6f, 0f, false, true, 18.4f, 8.4f)
                lineTo(8.5f, 18.3f)
                close()
                moveTo(14f, 7.2f)
                lineTo(16.8f, 10f)
            }
        }
    }
    val Swap by lazy {
        icon("Swap") {
            stroke {
                moveTo(5f, 9f)
                horizontalLineTo(18f)
                moveTo(14.5f, 5.5f)
                lineTo(18f, 9f)
                lineTo(14.5f, 12.5f)
                moveTo(19f, 15f)
                horizontalLineTo(6f)
                moveTo(9.5f, 11.5f)
                lineTo(6f, 15f)
                lineTo(9.5f, 18.5f)
            }
        }
    }
    val Crop by lazy {
        icon("Crop") {
            stroke {
                moveTo(7f, 3.5f)
                verticalLineTo(15.5f)
                arcTo(1.5f, 1.5f, 0f, false, false, 8.5f, 17f)
                horizontalLineTo(20.5f)
                moveTo(3.5f, 7f)
                horizontalLineTo(15.5f)
                arcTo(1.5f, 1.5f, 0f, false, true, 17f, 8.5f)
                verticalLineTo(20.5f)
            }
        }
    }
    val Adjust by lazy {
        icon("Adjust") {
            stroke {
                moveTo(4f, 8f)
                horizontalLineTo(7f)
                moveTo(11f, 8f)
                horizontalLineTo(20f)
                circle(9f, 8f, 2f)
                moveTo(4f, 16f)
                horizontalLineTo(13f)
                moveTo(17f, 16f)
                horizontalLineTo(20f)
                circle(15f, 16f, 2f)
            }
        }
    }
    val Markup by lazy {
        icon("Markup") {
            stroke {
                moveTo(4f, 17f)
                curveTo(7f, 9f, 9f, 6f, 10.5f, 7.5f)
                curveTo(12f, 9f, 8f, 17f, 10f, 17.5f)
                curveTo(12f, 18f, 14f, 12f, 16f, 12.5f)
                curveTo(17.5f, 13f, 16.5f, 17f, 20f, 17f)
            }
        }
    }
    val SdCard by lazy {
        icon("SdCard") {
            fill(PathFillType.EvenOdd) {
                moveTo(8.5f, 3.5f)
                horizontalLineTo(17f)
                arcTo(2f, 2f, 0f, false, true, 19f, 5.5f)
                verticalLineTo(18.5f)
                arcTo(2f, 2f, 0f, false, true, 17f, 20.5f)
                horizontalLineTo(7f)
                arcTo(2f, 2f, 0f, false, true, 5f, 18.5f)
                verticalLineTo(7f)
                close()
                roundRect(9f, 6f, 1.4f, 3.5f, 0.4f)
                roundRect(11.8f, 6f, 1.4f, 3.5f, 0.4f)
                roundRect(14.6f, 6f, 1.4f, 3.5f, 0.4f)
            }
        }
    }
    val Phone by lazy {
        icon("Phone") {
            stroke {
                roundRect(7f, 3f, 10f, 18f, 2.2f)
                moveTo(10.5f, 18f)
                horizontalLineTo(13.5f)
            }
        }
    }
    val Clock by lazy {
        icon("Clock") {
            stroke {
                circle(12f, 12f, 8.5f)
                moveTo(12f, 7.5f)
                verticalLineTo(12f)
                lineTo(15f, 14f)
            }
        }
    }
    val Download by lazy {
        icon("Download") {
            stroke {
                moveTo(12f, 4f)
                verticalLineTo(15f)
                moveTo(7.5f, 10.5f)
                lineTo(12f, 15f)
                lineTo(16.5f, 10.5f)
                moveTo(5f, 19.5f)
                horizontalLineTo(19f)
            }
        }
    }
    val Collection by lazy {
        icon("Collection") {
            stroke {
                roundRect(7f, 7f, 13f, 13f, 2f)
                moveTo(4f, 16f)
                verticalLineTo(5.6f)
                arcTo(1.6f, 1.6f, 0f, false, true, 5.6f, 4f)
                horizontalLineTo(16f)
                moveTo(7.4f, 17.6f)
                lineTo(11.2f, 13.6f)
                lineTo(14f, 16.2f)
                lineTo(15.6f, 14.8f)
                lineTo(19.6f, 18.4f)
            }
        }
    }
    val Camera by lazy {
        icon("Camera") {
            stroke {
                moveTo(8.2f, 7f)
                lineTo(9.6f, 4.8f)
                horizontalLineTo(14.4f)
                lineTo(15.8f, 7f)
                roundRect(3.5f, 7f, 17f, 12.5f, 2f)
                circle(12f, 13.2f, 3.3f)
            }
        }
    }

    // Editor (mock 10)

    /** Free ratio: four short corner brackets (mock 10 "Free"). */
    val RatioFree by lazy {
        icon("RatioFree") {
            stroke {
                moveTo(5f, 9f)
                verticalLineTo(5f)
                horizontalLineTo(9f)
                moveTo(15f, 5f)
                horizontalLineTo(19f)
                verticalLineTo(9f)
                moveTo(19f, 15f)
                verticalLineTo(19f)
                horizontalLineTo(15f)
                moveTo(9f, 19f)
                horizontalLineTo(5f)
                verticalLineTo(15f)
            }
        }
    }
    val Ratio169 by lazy { icon("Ratio169") { stroke { roundRect(3f, 7f, 18f, 10f, 1.5f) } } }
    val Ratio32 by lazy { icon("Ratio32") { stroke { roundRect(3.75f, 6.5f, 16.5f, 11f, 1.5f) } } }
    /** Original ratio: the photo itself (mock 10 "Original"). */
    val RatioOriginal by lazy {
        icon("RatioOriginal") {
            stroke {
                roundRect(4f, 5f, 16f, 14f, 1.8f)
                moveTo(6.8f, 16f)
                lineTo(10.2f, 11.6f)
                lineTo(13f, 14.6f)
                lineTo(14.8f, 12.8f)
                lineTo(17.2f, 16f)
            }
        }
    }
    /** Rotate 90 degrees counter-clockwise: a square under a leftward-turning arrow. */
    val Rotate90 by lazy {
        icon("Rotate90") {
            stroke {
                roundRect(4f, 11f, 9f, 9f, 1.5f)
                moveTo(19f, 15f)
                arcTo(7.5f, 7.5f, 0f, false, false, 11.5f, 7.5f)
                moveTo(14f, 5f)
                lineTo(11.5f, 7.5f)
                lineTo(14f, 10f)
            }
        }
    }
    /** Mirror left to right: two facing triangles across a dashed axis. */
    val FlipHorizontal by lazy {
        icon("FlipHorizontal") {
            stroke {
                moveTo(9.5f, 6.5f)
                lineTo(3.5f, 17.5f)
                horizontalLineTo(9.5f)
                close()
                moveTo(14.5f, 6.5f)
                lineTo(20.5f, 17.5f)
                horizontalLineTo(14.5f)
                close()
                moveTo(12f, 3.5f)
                verticalLineTo(5f)
                moveTo(12f, 8.5f)
                verticalLineTo(10f)
                moveTo(12f, 13.5f)
                verticalLineTo(15f)
                moveTo(12f, 18.5f)
                verticalLineTo(20f)
            }
        }
    }
    val Undo by lazy {
        icon("Undo") {
            stroke {
                moveTo(8.5f, 14f)
                lineTo(4f, 9.5f)
                lineTo(8.5f, 5f)
                moveTo(4f, 9.5f)
                horizontalLineTo(14.5f)
                arcTo(5.25f, 5.25f, 0f, false, true, 14.5f, 20f)
                horizontalLineTo(9f)
            }
        }
    }
    val Redo by lazy {
        icon("Redo") {
            stroke {
                moveTo(15.5f, 14f)
                lineTo(20f, 9.5f)
                lineTo(15.5f, 5f)
                moveTo(20f, 9.5f)
                horizontalLineTo(9.5f)
                arcTo(5.25f, 5.25f, 0f, false, false, 9.5f, 20f)
                horizontalLineTo(15f)
            }
        }
    }
    /** Before/after compare: a square split down the middle, the "after" half filled. */
    val Compare by lazy {
        icon("Compare") {
            fill {
                moveTo(12f, 4.5f)
                horizontalLineTo(17.5f)
                arcTo(2f, 2f, 0f, false, true, 19.5f, 6.5f)
                verticalLineTo(17.5f)
                arcTo(2f, 2f, 0f, false, true, 17.5f, 19.5f)
                horizontalLineTo(12f)
                close()
            }
            stroke {
                roundRect(4.5f, 4.5f, 15f, 15f, 2f)
                moveTo(12f, 2.5f)
                verticalLineTo(21.5f)
            }
        }
    }

    // Viewer

    /** Verified provenance: scalloped seal with a check. */
    val SealCheck by lazy {
        icon("SealCheck") {
            stroke {
                seal()
                moveTo(8.6f, 12.2f)
                lineTo(11f, 14.6f)
                lineTo(15.5f, 9.9f)
            }
        }
    }
    /** Unknown provenance: scalloped seal with a question mark. */
    val SealQuestion by lazy {
        icon("SealQuestion") {
            stroke {
                seal()
                moveTo(9.8f, 9.9f)
                curveTo(10f, 8.6f, 11f, 7.9f, 12.1f, 7.9f)
                curveTo(13.4f, 7.9f, 14.3f, 8.8f, 14.3f, 9.9f)
                curveTo(14.3f, 11.4f, 12.1f, 11.7f, 12.1f, 13.4f)
            }
            fill { circle(12.1f, 16.1f, 0.95f) }
        }
    }
    /** Fit to screen / reset zoom: frame corners around the whole picture. */
    val FitScreen by lazy {
        icon("FitScreen") {
            stroke {
                frameCorners()
                roundRect(8.5f, 8.5f, 7f, 7f, 1.2f)
            }
        }
    }

    val Minus by lazy {
        icon("Minus") {
            stroke {
                moveTo(5f, 12f)
                horizontalLineTo(19f)
            }
        }
    }
    /** Reorder handle: three short rules. */
    val DragHandle by lazy {
        icon("DragHandle") {
            stroke {
                moveTo(6f, 8.5f)
                horizontalLineTo(18f)
                moveTo(6f, 12f)
                horizontalLineTo(18f)
                moveTo(6f, 15.5f)
                horizontalLineTo(18f)
            }
        }
    }
    /** Leaves the app (opens Android settings or a web page). */
    val External by lazy {
        icon("External") {
            stroke {
                moveTo(9f, 6f)
                horizontalLineTo(18f)
                verticalLineTo(15f)
                moveTo(18f, 6f)
                lineTo(6.5f, 17.5f)
            }
        }
    }
    val Shield by lazy {
        icon("Shield") {
            stroke {
                moveTo(12f, 3.8f)
                lineTo(19f, 6.5f)
                verticalLineTo(11.5f)
                curveTo(19f, 15.8f, 16f, 18.9f, 12f, 20.3f)
                curveTo(8f, 18.9f, 5f, 15.8f, 5f, 11.5f)
                verticalLineTo(6.5f)
                close()
                moveTo(9f, 12f)
                lineTo(11.2f, 14.2f)
                lineTo(15.2f, 10f)
            }
        }
    }

    /** Copy: two offset sheets, the standard clipboard meaning. */
    val Copy by lazy {
        icon("Copy") {
            stroke {
                roundRect(9f, 9f, 11f, 11f, 2f)
                moveTo(15f, 6.5f)
                verticalLineTo(5.6f)
                arcTo(1.6f, 1.6f, 0f, false, true, 13.4f, 4f)
                horizontalLineTo(5.6f)
                arcTo(1.6f, 1.6f, 0f, false, true, 4f, 5.6f)
                verticalLineTo(13.4f)
                arcTo(1.6f, 1.6f, 0f, false, true, 5.6f, 15f)
                horizontalLineTo(6.5f)
            }
        }
    }

    /** Select text: a letter T inside selection brackets. */
    val TextSelect by lazy {
        icon("TextSelect") {
            stroke {
                moveTo(8f, 6f)
                horizontalLineTo(16f)
                moveTo(12f, 6f)
                verticalLineTo(18f)
                moveTo(9.5f, 18f)
                horizontalLineTo(14.5f)
                moveTo(4f, 8f)
                verticalLineTo(5.6f)
                arcTo(1.6f, 1.6f, 0f, false, true, 5.6f, 4f)
                horizontalLineTo(8f)
                moveTo(16f, 4f)
                horizontalLineTo(18.4f)
                arcTo(1.6f, 1.6f, 0f, false, true, 20f, 5.6f)
                verticalLineTo(8f)
                moveTo(20f, 16f)
                verticalLineTo(18.4f)
                arcTo(1.6f, 1.6f, 0f, false, true, 18.4f, 20f)
                horizontalLineTo(16f)
                moveTo(8f, 20f)
                horizontalLineTo(5.6f)
                arcTo(1.6f, 1.6f, 0f, false, true, 4f, 18.4f)
                verticalLineTo(16f)
            }
        }
    }
}

// Builders

private inline fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        .apply(block)
        .build()

private val Ink = SolidColor(Color.Black)

private inline fun ImageVector.Builder.stroke(width: Float = 1.6f, block: PathBuilder.() -> Unit) {
    path(
        stroke = Ink,
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = block,
    )
}

private inline fun ImageVector.Builder.fill(
    type: PathFillType = PathFillType.NonZero,
    block: PathBuilder.() -> Unit,
) {
    path(fill = Ink, pathFillType = type, pathBuilder = block)
}

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx - r, cy)
    arcToRelative(r, r, 0f, true, true, r * 2f, 0f)
    arcToRelative(r, r, 0f, true, true, -r * 2f, 0f)
    close()
}

private fun PathBuilder.roundRect(x: Float, y: Float, w: Float, h: Float, r: Float) {
    moveTo(x + r, y)
    horizontalLineTo(x + w - r)
    arcTo(r, r, 0f, false, true, x + w, y + r)
    verticalLineTo(y + h - r)
    arcTo(r, r, 0f, false, true, x + w - r, y + h)
    horizontalLineTo(x + r)
    arcTo(r, r, 0f, false, true, x, y + h - r)
    verticalLineTo(y + r)
    arcTo(r, r, 0f, false, true, x + r, y)
    close()
}

/** Four-point star with concave sides (the Luma sparkle). */
private fun PathBuilder.star(cx: Float, cy: Float, r: Float) {
    val k = r * 0.16f
    moveTo(cx, cy - r)
    quadTo(cx + k, cy - k, cx + r, cy)
    quadTo(cx + k, cy + k, cx, cy + r)
    quadTo(cx - k, cy + k, cx - r, cy)
    quadTo(cx - k, cy - k, cx, cy - r)
    close()
}

private fun PathBuilder.heart() {
    moveTo(12f, 19.6f)
    curveTo(12f, 19.6f, 3.8f, 14.8f, 3.8f, 9.2f)
    arcTo(4.4f, 4.4f, 0f, false, true, 12f, 7.1f)
    arcTo(4.4f, 4.4f, 0f, false, true, 20.2f, 9.2f)
    curveTo(20.2f, 14.8f, 12f, 19.6f, 12f, 19.6f)
    close()
}

private fun PathBuilder.folder() {
    moveTo(3.5f, 7f)
    arcTo(1.5f, 1.5f, 0f, false, true, 5f, 5.5f)
    horizontalLineTo(9.4f)
    lineTo(11.4f, 7.5f)
    horizontalLineTo(19f)
    arcTo(1.5f, 1.5f, 0f, false, true, 20.5f, 9f)
    verticalLineTo(17.5f)
    arcTo(1.5f, 1.5f, 0f, false, true, 19f, 19f)
    horizontalLineTo(5f)
    arcTo(1.5f, 1.5f, 0f, false, true, 3.5f, 17.5f)
    close()
}

/** Eight-lobed seal outline centred in the 24dp grid (outer radius about 8.5). */
private fun PathBuilder.seal() {
    val lobes = 8
    val step = (2.0 * Math.PI / lobes)
    val valley = 7.4
    val control = 10.2
    for (i in 0..lobes) {
        val a = step * i - Math.PI / 2.0
        val vx = (12.0 + valley * kotlin.math.cos(a)).toFloat()
        val vy = (12.0 + valley * kotlin.math.sin(a)).toFloat()
        if (i == 0) {
            moveTo(vx, vy)
        } else {
            val c = a - step / 2.0
            quadTo(
                (12.0 + control * kotlin.math.cos(c)).toFloat(),
                (12.0 + control * kotlin.math.sin(c)).toFloat(),
                vx,
                vy,
            )
        }
    }
    close()
}

private fun PathBuilder.frameCorners() {
    moveTo(4f, 8.5f)
    verticalLineTo(5.6f)
    arcTo(1.6f, 1.6f, 0f, false, true, 5.6f, 4f)
    horizontalLineTo(8.5f)
    moveTo(15.5f, 4f)
    horizontalLineTo(18.4f)
    arcTo(1.6f, 1.6f, 0f, false, true, 20f, 5.6f)
    verticalLineTo(8.5f)
    moveTo(20f, 15.5f)
    verticalLineTo(18.4f)
    arcTo(1.6f, 1.6f, 0f, false, true, 18.4f, 20f)
    horizontalLineTo(15.5f)
    moveTo(8.5f, 20f)
    horizontalLineTo(5.6f)
    arcTo(1.6f, 1.6f, 0f, false, true, 4f, 18.4f)
    verticalLineTo(15.5f)
}

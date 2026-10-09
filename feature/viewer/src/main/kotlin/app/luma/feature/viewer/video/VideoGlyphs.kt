package app.luma.feature.viewer.video

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Sound glyphs drawn with LumaIcons' pen (24dp grid, 1.6 strokes, round caps and joins).
 *
 * TODO-move: core/designsystem's LumaIcons once its owner adds VolumeOn/VolumeOff; kept here so the
 * viewer does not edit the shared icon set.
 */
internal object VideoGlyphs {
    val SoundOn: ImageVector by lazy {
        glyph("SoundOn") {
            speaker()
            moveTo(15.4f, 9.3f)
            curveTo(16.9f, 10.8f, 16.9f, 13.2f, 15.4f, 14.7f)
            moveTo(17.9f, 6.8f)
            curveTo(20.8f, 9.7f, 20.8f, 14.3f, 17.9f, 17.2f)
        }
    }

    /** Speaker with a cross: the muted state reads at a glance, not only through colour. */
    val SoundOff: ImageVector by lazy {
        glyph("SoundOff") {
            speaker()
            moveTo(15.8f, 9.6f)
            lineTo(20.6f, 14.4f)
            moveTo(20.6f, 9.6f)
            lineTo(15.8f, 14.4f)
        }
    }

    private fun PathBuilder.speaker() {
        moveTo(4.6f, 9.4f)
        horizontalLineTo(7.6f)
        lineTo(11.8f, 5.8f)
        verticalLineTo(18.2f)
        lineTo(7.6f, 14.6f)
        horizontalLineTo(4.6f)
        close()
    }

    private inline fun glyph(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
                name = name,
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
            .path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
            .build()
}

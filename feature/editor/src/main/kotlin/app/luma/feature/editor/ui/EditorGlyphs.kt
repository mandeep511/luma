package app.luma.feature.editor.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.unit.dp

/**
 * Editor glyphs the design system doesn't have yet (requested from the design-system owner; swap to
 * LumaIcons when they land). Same grid as LumaIcons: 24dp, 1.6 stroke, round caps.
 */
internal object EditorGlyphs {
    val Ratio169 by lazy { glyph("Ratio169") { roundRect(3f, 7.5f, 18f, 9f, 1.5f) } }
    val Ratio32 by lazy { glyph("Ratio32") { roundRect(4f, 7f, 16f, 10.6f, 1.5f) } }
    val Custom by lazy {
        glyph("RatioCustom") {
            roundRect(4f, 6f, 16f, 12f, 1.5f)
            moveTo(8f, 10f)
            horizontalLineTo(16f)
            moveTo(8f, 14f)
            horizontalLineTo(12.5f)
        }
    }
    val RotateLeft by lazy {
        glyph("RotateLeft") {
            roundRect(8.5f, 9.5f, 11f, 10.5f, 1.5f)
            moveTo(4.5f, 12.5f)
            verticalLineTo(9f)
            arcTo(4.5f, 4.5f, 0f, false, true, 9f, 4.5f)
            horizontalLineTo(12.5f)
            moveTo(10.5f, 2.5f)
            lineTo(12.5f, 4.5f)
            lineTo(10.5f, 6.5f)
        }
    }
    val FlipHorizontal by lazy {
        glyph("FlipHorizontal") {
            moveTo(12f, 3.5f)
            verticalLineTo(20.5f)
            moveTo(9f, 6.5f)
            lineTo(3.5f, 17.5f)
            horizontalLineTo(9f)
            close()
            moveTo(15f, 6.5f)
            lineTo(20.5f, 17.5f)
            horizontalLineTo(15f)
            close()
        }
    }
    val Undo by lazy {
        glyph("Undo") {
            moveTo(8.5f, 5.5f)
            lineTo(4.5f, 9.5f)
            lineTo(8.5f, 13.5f)
            moveTo(4.5f, 9.5f)
            horizontalLineTo(14.5f)
            arcTo(5f, 5f, 0f, false, true, 14.5f, 19.5f)
            horizontalLineTo(10f)
        }
    }
    val Redo by lazy {
        glyph("Redo") {
            moveTo(15.5f, 5.5f)
            lineTo(19.5f, 9.5f)
            lineTo(15.5f, 13.5f)
            moveTo(19.5f, 9.5f)
            horizontalLineTo(9.5f)
            arcTo(5f, 5f, 0f, false, true, 9.5f, 19.5f)
            horizontalLineTo(14f)
        }
    }
    val Compare by lazy {
        glyph("Compare") {
            roundRect(4f, 5f, 16f, 14f, 2f)
            moveTo(12f, 3f)
            verticalLineTo(21f)
        }
    }
    val Export by lazy {
        glyph("Export") {
            moveTo(12f, 14.5f)
            verticalLineTo(3.5f)
            moveTo(8f, 7.5f)
            lineTo(12f, 3.5f)
            lineTo(16f, 7.5f)
            moveTo(5f, 12.5f)
            verticalLineTo(18.5f)
            arcTo(2f, 2f, 0f, false, false, 7f, 20.5f)
            horizontalLineTo(17f)
            arcTo(2f, 2f, 0f, false, false, 19f, 18.5f)
            verticalLineTo(12.5f)
        }
    }
}

private val Ink = SolidColor(Color.Black)

private inline fun glyph(name: String, block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathBuilder().apply(block).nodes,
            stroke = Ink,
            strokeLineWidth = 1.6f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()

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

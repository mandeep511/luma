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
 * LumaIcons when they land). Same grid as LumaIcons: 24dp, 1.6 stroke, round caps. Built lazily,
 * once per process.
 */
internal object EditorGlyphs {
    val Custom by lazy {
        glyph("RatioCustom") {
            roundRect(4f, 6f, 16f, 12f, 1.5f)
            moveTo(8f, 10f)
            horizontalLineTo(16f)
            moveTo(8f, 14f)
            horizontalLineTo(12.5f)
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
    val Highlighter by lazy {
        glyph("Highlighter") {
            moveTo(14.5f, 4f)
            lineTo(20f, 9.5f)
            lineTo(11f, 18.5f)
            lineTo(5.5f, 13f)
            close()
            moveTo(5.5f, 13f)
            lineTo(3.5f, 19f)
            lineTo(8f, 18.5f)
            moveTo(3.5f, 21f)
            horizontalLineTo(20.5f)
        }
    }
    val Arrow by lazy {
        glyph("Arrow") {
            moveTo(5f, 19f)
            lineTo(19f, 5f)
            moveTo(11f, 5f)
            horizontalLineTo(19f)
            verticalLineTo(13f)
        }
    }
    /** Paste: a document with a fold and an arrow landing inside it. */
    val Paste by lazy {
        glyph("Paste") {
            moveTo(7f, 3.5f)
            horizontalLineTo(14.5f)
            lineTo(18f, 7f)
            verticalLineTo(20.5f)
            horizontalLineTo(7f)
            close()
            moveTo(14.5f, 3.5f)
            verticalLineTo(7f)
            horizontalLineTo(18f)
            moveTo(12.5f, 10.5f)
            verticalLineTo(16.5f)
            moveTo(10f, 14f)
            lineTo(12.5f, 16.5f)
            lineTo(15f, 14f)
        }
    }
    val Text by lazy {
        glyph("Text") {
            moveTo(5f, 6.5f)
            verticalLineTo(4.5f)
            horizontalLineTo(19f)
            verticalLineTo(6.5f)
            moveTo(12f, 4.5f)
            verticalLineTo(19.5f)
            moveTo(9f, 19.5f)
            horizontalLineTo(15f)
        }
    }
    val Redact by lazy {
        glyph("Redact") {
            roundRect(3.5f, 7f, 17f, 10f, 1.5f)
            moveTo(7f, 10.5f)
            horizontalLineTo(17f)
            moveTo(7f, 13.5f)
            horizontalLineTo(17f)
        }
    }
    val Pixelate by lazy {
        glyph("Pixelate") {
            roundRect(4f, 4f, 16f, 16f, 1.5f)
            moveTo(9.33f, 4f)
            verticalLineTo(20f)
            moveTo(14.67f, 4f)
            verticalLineTo(20f)
            moveTo(4f, 9.33f)
            horizontalLineTo(20f)
            moveTo(4f, 14.67f)
            horizontalLineTo(20f)
        }
    }
    val Blur by lazy {
        glyph("Blur") {
            moveTo(12f, 3.5f)
            arcTo(8.5f, 8.5f, 0f, true, true, 11.99f, 3.5f)
            moveTo(12f, 7.5f)
            arcTo(4.5f, 4.5f, 0f, true, true, 11.99f, 7.5f)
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

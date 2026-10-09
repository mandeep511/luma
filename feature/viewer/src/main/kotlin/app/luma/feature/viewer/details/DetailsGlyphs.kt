package app.luma.feature.viewer.details

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

// Glyphs the details sheet needs that LumaIcons lacks (spec §8: seal-check, seal-question, file).
// Same pen as LumaIcons: 24dp grid, 1.6 strokes, round caps and joins.
// TODO-move: core/designsystem (agent a83103ef9778a3280) into LumaIcons.

private val Ink = SolidColor(Color.Black)

private inline fun glyph(name: String, crossinline block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .path(
            stroke = Ink,
            strokeLineWidth = 1.6f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            block()
        }
        .build()

/** Scalloped seal outline (8 lobes) around (12, 12). */
private fun PathBuilder.seal() {
    val outer = 9f
    val inner = 7.6f
    val n = 16
    for (i in 0..n) {
        val a = Math.PI * 2 * i / n - Math.PI / 2
        val r = if (i % 2 == 0) outer else inner
        val x = 12f + (r * Math.cos(a)).toFloat()
        val y = 12f + (r * Math.sin(a)).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

internal val SealCheck: ImageVector by lazy {
    glyph("SealCheck") {
        seal()
        moveTo(8.6f, 12.2f)
        lineTo(10.9f, 14.4f)
        lineTo(15.4f, 9.8f)
    }
}

internal val SealQuestion: ImageVector by lazy {
    glyph("SealQuestion") {
        seal()
        moveTo(9.8f, 10f)
        curveTo(9.8f, 8.7f, 10.8f, 8f, 12f, 8f)
        curveTo(13.2f, 8f, 14.2f, 8.8f, 14.2f, 9.9f)
        curveTo(14.2f, 11.4f, 12f, 11.6f, 12f, 13.2f)
        moveTo(12f, 15.8f)
        lineTo(12f, 15.9f)
    }
}

internal val FileGlyph: ImageVector by lazy {
    glyph("File") {
        moveTo(14f, 3.5f)
        horizontalLineTo(7.5f)
        curveTo(6.4f, 3.5f, 5.5f, 4.4f, 5.5f, 5.5f)
        verticalLineTo(18.5f)
        curveTo(5.5f, 19.6f, 6.4f, 20.5f, 7.5f, 20.5f)
        horizontalLineTo(16.5f)
        curveTo(17.6f, 20.5f, 18.5f, 19.6f, 18.5f, 18.5f)
        verticalLineTo(8f)
        close()
        moveTo(14f, 3.5f)
        verticalLineTo(8f)
        horizontalLineTo(18.5f)
        moveTo(8.5f, 12.5f)
        horizontalLineTo(15.5f)
        moveTo(8.5f, 16f)
        horizontalLineTo(13f)
    }
}

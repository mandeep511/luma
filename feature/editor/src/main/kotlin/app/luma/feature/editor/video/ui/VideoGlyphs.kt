package app.luma.feature.editor.video.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Small in-house glyph set for video controls, drawn with the same 24dp/1.6 stroke pen. */
internal object VideoGlyphs {
    val Sound by lazy {
        icon("VideoSound") {
            stroke {
                moveTo(4.5f, 9.5f)
                horizontalLineTo(8f)
                lineTo(12f, 6f)
                verticalLineTo(18f)
                lineTo(8f, 14.5f)
                horizontalLineTo(4.5f)
                close()
                moveTo(15.5f, 9f)
                arcTo(4.2f, 4.2f, 0f, false, true, 15.5f, 15f)
                moveTo(18f, 6.5f)
                arcTo(7.5f, 7.5f, 0f, false, true, 18f, 17.5f)
            }
        }
    }

    val Muted by lazy {
        icon("VideoMuted") {
            stroke {
                moveTo(4.5f, 9.5f)
                horizontalLineTo(8f)
                lineTo(12f, 6f)
                verticalLineTo(18f)
                lineTo(8f, 14.5f)
                horizontalLineTo(4.5f)
                close()
                moveTo(16f, 9.5f)
                lineTo(20f, 14.5f)
                moveTo(20f, 9.5f)
                lineTo(16f, 14.5f)
            }
        }
    }

    /** Two trim bars with arrows between them. */
    val Trim by lazy {
        icon("VideoTrim") {
            stroke {
                moveTo(7f, 4.5f)
                verticalLineTo(19.5f)
                moveTo(17f, 4.5f)
                verticalLineTo(19.5f)
                moveTo(10f, 12f)
                horizontalLineTo(14f)
                moveTo(11.5f, 10.5f)
                lineTo(10f, 12f)
                lineTo(11.5f, 13.5f)
                moveTo(12.5f, 10.5f)
                lineTo(14f, 12f)
                lineTo(12.5f, 13.5f)
            }
        }
    }

    /** Three arcs: a measured movement, not a sparkle. */
    val Motion by lazy {
        icon("VideoMotion") {
            stroke {
                moveTo(4f, 8f)
                arcTo(9f, 9f, 0f, false, true, 20f, 8f)
                moveTo(6.5f, 12f)
                arcTo(6f, 6f, 0f, false, true, 17.5f, 12f)
                moveTo(9f, 16f)
                arcTo(3.5f, 3.5f, 0f, false, true, 15f, 16f)
            }
        }
    }

    val StepBack by lazy {
        icon("VideoStepBack") {
            stroke {
                moveTo(7f, 6f)
                verticalLineTo(18f)
            }
            fill {
                moveTo(17f, 6.5f)
                lineTo(9.5f, 12f)
                lineTo(17f, 17.5f)
                close()
            }
        }
    }

    val StepForward by lazy {
        icon("VideoStepForward") {
            stroke {
                moveTo(17f, 6f)
                verticalLineTo(18f)
            }
            fill {
                moveTo(7f, 6.5f)
                lineTo(14.5f, 12f)
                lineTo(7f, 17.5f)
                close()
            }
        }
    }

    val Loop by lazy {
        icon("VideoLoop") {
            stroke {
                moveTo(7f, 7.5f)
                arcTo(6.5f, 6.5f, 0f, true, true, 5.5f, 12f)
                moveTo(7.2f, 3.8f)
                verticalLineTo(7.6f)
                horizontalLineTo(11f)
            }
        }
    }
}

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

private inline fun ImageVector.Builder.stroke(
    width: Float = 1.6f,
    block: PathBuilder.() -> Unit,
) {
    path(
        stroke = Ink,
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = block,
    )
}

private inline fun ImageVector.Builder.fill(block: PathBuilder.() -> Unit) {
    path(fill = Ink, pathBuilder = block)
}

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
    /** A single still inside the capture marks. */
    val Frame by lazy {
        icon("VideoFrame") {
            stroke {
                moveTo(4f, 9f)
                verticalLineTo(6.5f)
                arcTo(1.5f, 1.5f, 0f, false, true, 5.5f, 5f)
                horizontalLineTo(9f)
                moveTo(15f, 5f)
                horizontalLineTo(18.5f)
                arcTo(1.5f, 1.5f, 0f, false, true, 20f, 6.5f)
                verticalLineTo(9f)
                moveTo(20f, 15f)
                verticalLineTo(17.5f)
                arcTo(1.5f, 1.5f, 0f, false, true, 18.5f, 19f)
                horizontalLineTo(15f)
                moveTo(9f, 19f)
                horizontalLineTo(5.5f)
                arcTo(1.5f, 1.5f, 0f, false, true, 4f, 17.5f)
                verticalLineTo(15f)
                moveTo(7.5f, 14.5f)
                lineTo(11f, 10.5f)
                lineTo(15.5f, 14.5f)
            }
            fill { disc(15.5f, 9.5f, 1.25f) }
        }
    }

    val Speed by lazy {
        icon("VideoSpeed") {
            stroke {
                moveTo(5f, 18f)
                arcTo(8.5f, 8.5f, 0f, true, true, 19f, 18f)
                moveTo(6.5f, 13.5f)
                horizontalLineTo(7.5f)
                moveTo(8f, 9.5f)
                lineTo(8.8f, 10.3f)
                moveTo(12f, 8f)
                verticalLineTo(9f)
                moveTo(12f, 14.5f)
                lineTo(16.5f, 10f)
            }
            fill { disc(12f, 14.5f, 1.65f) }
        }
    }

    val Text by lazy {
        icon("VideoText") {
            stroke {
                moveTo(5.5f, 8.5f)
                verticalLineTo(5.5f)
                horizontalLineTo(18.5f)
                verticalLineTo(8.5f)
                moveTo(12f, 5.5f)
                verticalLineTo(18.5f)
                moveTo(9f, 18.5f)
                horizontalLineTo(15f)
            }
        }
    }

    val Reel by lazy {
        icon("VideoReel") {
            stroke {
                screen()
                moveTo(4f, 9f)
                horizontalLineTo(20f)
                moveTo(8f, 5f)
                lineTo(10.5f, 9f)
                moveTo(13.5f, 5f)
                lineTo(16f, 9f)
            }
            fill {
                moveTo(10.5f, 11.3f)
                lineTo(15f, 14f)
                lineTo(10.5f, 16.7f)
                close()
            }
        }
    }

    val Captions by lazy {
        icon("VideoCaptions") {
            stroke {
                screen()
                moveTo(7.5f, 11.5f)
                horizontalLineTo(9.5f)
                moveTo(13f, 11.5f)
                horizontalLineTo(16.5f)
                moveTo(7.5f, 15f)
                horizontalLineTo(12f)
                moveTo(15.5f, 15f)
                horizontalLineTo(16.5f)
            }
        }
    }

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

private fun PathBuilder.disc(x: Float, y: Float, radius: Float) {
    moveTo(x - radius, y)
    arcTo(radius, radius, 0f, false, true, x + radius, y)
    arcTo(radius, radius, 0f, false, true, x - radius, y)
    close()
}

private fun PathBuilder.screen() {
    moveTo(6.5f, 5f)
    horizontalLineTo(17.5f)
    arcTo(2.5f, 2.5f, 0f, false, true, 20f, 7.5f)
    verticalLineTo(16.5f)
    arcTo(2.5f, 2.5f, 0f, false, true, 17.5f, 19f)
    horizontalLineTo(6.5f)
    arcTo(2.5f, 2.5f, 0f, false, true, 4f, 16.5f)
    verticalLineTo(7.5f)
    arcTo(2.5f, 2.5f, 0f, false, true, 6.5f, 5f)
    close()
}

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

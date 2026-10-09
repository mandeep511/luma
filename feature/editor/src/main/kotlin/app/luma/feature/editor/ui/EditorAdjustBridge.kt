package app.luma.feature.editor.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.adjust.AdjustPanel
import app.luma.feature.editor.adjust.AdjustRenderer
import app.luma.feature.editor.adjust.compareOnHold as adjustCompareOnHold
import app.luma.feature.editor.adjust.rememberAdjustRenderer
import app.luma.feature.editor.crop.PhotoPainter
import app.luma.feature.editor.recipe.Adjustments

/**
 * The canvas painter: the preview bitmap through the adjustment renderer (AGSL on API 33+, CPU
 * fallback below). Parameters are read from the session's live states inside draw, so a slider
 * drag invalidates only the canvas draw.
 */
@Composable
internal fun rememberEditorPainter(bitmap: Bitmap, session: EditorSession): PhotoPainter {
    // The CPU fallback finishes off-frame; bumping this (read in draw) redraws the canvas.
    val tick = remember { mutableIntStateOf(0) }
    val renderer = rememberAdjustRenderer(bitmap) { tick.intValue++ }
    return remember(renderer, session) { SessionPainter(renderer, session, tick) }
}

private class SessionPainter(
    private val renderer: AdjustRenderer,
    private val session: EditorSession,
    private val tick: androidx.compose.runtime.MutableIntState,
) : PhotoPainter {
    private val params = FloatArray(Adjustments.Count)

    override fun draw(
        canvas: Canvas,
        matrix: Matrix,
        frameLeft: Float,
        frameTop: Float,
        frameRight: Float,
        frameBottom: Float,
    ) {
        tick.intValue // observe fallback results
        session.adjustInto(params)
        renderer.draw(canvas, matrix, params, frameLeft, frameTop, frameRight, frameBottom)
    }
}

@Composable
internal fun EditorAdjustPanel(session: EditorSession) = AdjustPanel(session)

internal fun Modifier.compareOnHold(session: EditorSession): Modifier = adjustCompareOnHold(session)

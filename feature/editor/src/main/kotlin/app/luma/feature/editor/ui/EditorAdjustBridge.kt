package app.luma.feature.editor.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.adjust.AdjustPanel
import app.luma.feature.editor.adjust.AdjustRenderer
import app.luma.feature.editor.adjust.compareOnHold as adjustCompareOnHold
import app.luma.feature.editor.adjust.rememberAdjustRenderer
import app.luma.feature.editor.crop.PhotoPainter
import app.luma.feature.editor.markup.RedactionPatches
import app.luma.feature.editor.recipe.Adjustments
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.pixelRedactions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The preview base: the screen-sized photo with the pixel redactions in [included] applied. */
internal class PreviewBase(val bitmap: Bitmap, val included: List<MarkupNode.Redact>)

/**
 * The redacted preview base. Pixel redactions (pixelate, blur) replace source pixels before the
 * adjustments, exactly as export does, so the base bitmap is recomposited off the main thread when
 * that set changes (a commit or undo, never per frame). Until it lands, the overlay shows a
 * placeholder over the new rectangle. [included] reports which redactions the current base has.
 */
@Composable
internal fun rememberPreviewBase(
    preview: Bitmap,
    session: EditorSession,
): Pair<State<PreviewBase>, State<List<MarkupNode.Redact>>> {
    val base = remember(preview) { mutableStateOf(PreviewBase(preview, emptyList())) }
    val included = remember(base) { derivedStateOf { base.value.included } }
    LaunchedEffect(preview, session) {
        snapshotFlow { session.markup.pixelRedactions() }
            .collect { redactions ->
                val current = base.value
                if (redactions == current.included) return@collect
                val bmp =
                    if (redactions.isEmpty()) preview
                    else
                        withContext(Dispatchers.Default) {
                            RedactionPatches.composePreview(
                                preview,
                                redactions,
                                session.srcW,
                                session.srcH,
                            )
                        }
                base.value = PreviewBase(bmp, redactions)
            }
    }
    return base to included
}

/**
 * The canvas painter: the base bitmap through the adjustment renderer (AGSL on API 33+, CPU
 * fallback below). Parameters are read from the session's live states inside draw, so a slider drag
 * invalidates only the canvas draw.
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
    private val tick: MutableIntState,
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
internal fun EditorAdjustPanel(session: EditorSession, modifier: Modifier = Modifier) =
    AdjustPanel(session, modifier)

internal fun Modifier.compareOnHold(session: EditorSession): Modifier = adjustCompareOnHold(session)

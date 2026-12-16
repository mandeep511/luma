package app.luma.feature.editor.adjust

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.recipe.Adjustments
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Fixed-point Rec. 709. Keep the full 8-bit distribution for Auto's percentile queries. */
internal fun lumaCounts(pixels: IntArray): IntArray {
    val counts = IntArray(256)
    for (pixel in pixels) {
        if (pixel ushr 24 == 0) continue
        val r = pixel ushr 16 and 255
        val g = pixel ushr 8 and 255
        val b = pixel and 255
        counts[(54 * r + 183 * g + 19 * b + 128) ushr 8]++
    }
    return counts
}

/** A whole-image exposure guide. Sampling stops when hidden. Only commits trigger a new pass. */
@Composable
internal fun PhotoHistogram(session: EditorSession, bitmap: Bitmap, modifier: Modifier) {
    var bars by remember(bitmap) { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(session, bitmap) {
        val scale = minOf(1f, 128f / maxOf(bitmap.width, bitmap.height))
        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
        val pixels =
            withContext(Dispatchers.Default) {
                val thumb = Bitmap.createScaledBitmap(bitmap, w, h, true)
                try {
                    IntArray(w * h).also { thumb.getPixels(it, 0, w, 0, 0, w, h) }
                } finally {
                    if (thumb !== bitmap) thumb.recycle()
                }
            }
        val params = FloatArray(Adjustments.Count)
        val output = IntArray(pixels.size)
        val mapping = AdjustFrameMapping.identity(w, h)
        snapshotFlow {
            if (session.comparing) Adjustments.Neutral
            else session.history.present.recipe.adjustments
        }
            .collect { edits ->
                bars =
                    withContext(Dispatchers.Default) {
                        edits.copyInto(params)
                        AdjustMath.processRows(pixels, 0, h, w, h, 0, h, output, 0, params, mapping)
                        val counts = lumaCounts(output)
                        val distribution =
                            FloatArray(64) { i ->
                                val k = i * 4
                                sqrt(
                                    (counts[k] + counts[k + 1] + counts[k + 2] + counts[k + 3])
                                        .toFloat()
                                )
                            }
                        val peak = distribution.max().coerceAtLeast(1f)
                        for (i in distribution.indices) distribution[i] /= peak
                        distribution
                    }
            }
    }
    val values = bars ?: return
    val colors = LumaTheme.colors
    Canvas(
        modifier
            .size(136.dp, 60.dp)
            .background(colors.mediaStage.copy(alpha = .76f), LumaTheme.shapes.pill)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics {
                contentDescription =
                    "Whole photo brightness, shadows on the left and highlights on the right"
            }
    ) {
        val step = size.width / values.size
        for (i in values.indices) {
            val x = (i + .5f) * step
            drawLine(
                colors.onMedia,
                Offset(x, size.height),
                Offset(x, size.height * (1f - values[i])),
                step,
            )
        }
    }
}

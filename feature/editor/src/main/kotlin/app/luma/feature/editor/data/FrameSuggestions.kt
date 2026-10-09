package app.luma.feature.editor.data

import androidx.compose.runtime.Immutable
import app.luma.core.model.MediaId
import app.luma.feature.editor.recipe.CropBox
import app.luma.feature.editor.recipe.CropMath
import app.luma.feature.editor.recipe.Geometry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

/**
 * One reviewable framing candidate (spec: Keep everyone / Subject / Composition). [reason] says
 * why in plain words ("Keeps all four people"). Applying it is one undo step; it never changes a
 * crop on its own.
 */
@Immutable
data class FrameSuggestion(val title: String, val reason: String, val geometry: Geometry)

/**
 * Integration point: the real implementation runs face/person detection and horizon estimation on
 * the ML lane (docs/architecture/ml-runtime.md) and returns nothing when confidence is low.
 */
interface FrameSuggester {
    suspend fun suggest(id: MediaId, srcW: Int, srcH: Int, current: Geometry): List<FrameSuggestion>
}

/** Fixed candidates for the synthetic photo (tilted horizon, a figure on the left third). */
@Inject
@ContributesBinding(AppScope::class)
class SyntheticFrameSuggester : FrameSuggester {
    override suspend fun suggest(
        id: MediaId,
        srcW: Int,
        srcH: Int,
        current: Geometry,
    ): List<FrameSuggestion> {
        val bw = srcW.toFloat()
        val bh = srcH.toFloat()
        val level = 2.5f
        val levelled =
            CropMath.straighten(CropBox(bw / 2f, bh / 2f, bw, bh), level, bw, bh).let {
                Geometry(straighten = level, crop = CropMath.toNorm(it, bw, bh))
            }
        val subject =
            CropBox(bw * 0.34f, bh * 0.6f, bh * 0.64f, bh * 0.8f).also {
                CropMath.constrain(it, level, bw, bh)
            }
        val composition =
            CropMath.maxCrop(16f / 9f, level, bw, bh).also {
                it.cy = bh * 0.47f
                CropMath.clampCenter(it, level, bw, bh)
            }
        return listOf(
            FrameSuggestion("Level", "Horizon tilted 2.5°", levelled),
            FrameSuggestion(
                "Subject",
                "Person on the left, framed 4:5",
                Geometry(straighten = level, crop = CropMath.toNorm(subject, bw, bh)),
            ),
            FrameSuggestion(
                "Composition",
                "Horizon on the lower third, 16:9",
                Geometry(straighten = level, crop = CropMath.toNorm(composition, bw, bh)),
            ),
        )
    }
}

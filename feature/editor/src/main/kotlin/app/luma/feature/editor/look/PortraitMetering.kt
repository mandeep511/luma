package app.luma.feature.editor.look

import android.graphics.Bitmap
import app.luma.feature.editor.data.FrameAnalysis
import app.luma.feature.editor.data.FrameSuggestionMath
import app.luma.feature.editor.data.SubjectKind
import app.luma.feature.editor.recipe.AdjustParam
import kotlin.math.roundToInt

/** Meter the most prominent reliable face on the oriented Look thumbnail, never the original. */
internal fun FrameAnalysis.meteredAuto(sample: Bitmap): EditLook {
    val scene = LookAnalysis.analyze(sample)
    val box =
        subjects
            .asSequence()
            .filter {
                it.kind == SubjectKind.Face &&
                    it.confidence in FrameSuggestionMath.MinConfidence..1f &&
                    it.box.left in 0f..1f &&
                    it.box.top in 0f..1f &&
                    it.box.right in 0f..1f &&
                    it.box.bottom in 0f..1f &&
                    it.box.width > 0f &&
                    it.box.height > 0f
            }
            .maxByOrNull { it.box.width * it.box.height * it.confidence }
            ?.box ?: return EditLooks.auto(scene)
    val left = (box.left * sample.width).roundToInt()
    val top = (box.top * sample.height).roundToInt()
    val width = (box.right * sample.width).roundToInt() - left
    val height = (box.bottom * sample.height).roundToInt() - top
    if (minOf(width, height) < 5) return EditLooks.auto(scene)
    val pixels = IntArray(width * height)
    sample.getPixels(pixels, 0, width, left, top, width, height)
    return backlightAuto(scene, LookAnalysis.analyzePixels(pixels))
}

/** Respond to a light gap against a bright scene, without assigning a target skin tone. */
internal fun backlightAuto(scene: PhotoStats, face: PhotoStats): EditLook {
    val auto = EditLooks.auto(scene)
    val gap = scene.meanLuma - face.meanLuma
    if (scene.p90Luma < .75f || gap <= .16f || face.meanLuma >= .42f) return auto
    val lift = ((gap - .16f) * .85f).coerceAtMost(.28f)
    return auto.copy(
        description = "Lifts shadows across the photo for a backlit face",
        values =
            auto.values
                .with(AdjustParam.Shadows, maxOf(auto.values[AdjustParam.Shadows], lift))
                .with(AdjustParam.Exposure, maxOf(auto.values[AdjustParam.Exposure], -0.04f))
                .with(
                    AdjustParam.Highlights,
                    minOf(auto.values[AdjustParam.Highlights], -lift * .5f),
                ),
    )
}

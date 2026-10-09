package app.luma.feature.editor.recipe

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** Ratio presets (spec: Free, Original, 1:1, 4:3, 3:2, 16:9, custom). Values are long:short. */
enum class RatioPreset(val label: String, val longSide: Float, val shortSide: Float) {
    Free("Free", 0f, 0f),
    Original("Original", 0f, 0f),
    Square("1:1", 1f, 1f),
    FourThree("4:3", 4f, 3f),
    ThreeTwo("3:2", 3f, 2f),
    SixteenNine("16:9", 16f, 9f),
    Custom("Custom", 0f, 0f),
}

/**
 * The selected ratio lock. [portrait] is the explicit orientation swap; [customW]/[customH] hold
 * the custom ratio. Lives in the editor session (and its draft), not in the recipe: the recipe only
 * stores the resulting crop.
 */
@Immutable
@Serializable
data class AspectChoice(
    val preset: RatioPreset = RatioPreset.Free,
    val portrait: Boolean = false,
    val customW: Int = 5,
    val customH: Int = 4,
) {
    val locked: Boolean
        get() = preset != RatioPreset.Free

    /** Square and Free have no orientation to swap. */
    val canSwap: Boolean
        get() =
            preset != RatioPreset.Free &&
                preset != RatioPreset.Square &&
                !(preset == RatioPreset.Custom && customW == customH)

    /** w / h of the lock in base space, or null for Free. */
    fun ratio(baseW: Float, baseH: Float): Float? =
        when (preset) {
            RatioPreset.Free -> null
            RatioPreset.Original -> {
                val r = baseW / baseH
                // Original follows the photo; the swap turns it to the other orientation.
                val photoPortrait = r < 1f
                if (portrait != photoPortrait) 1f / r else r
            }
            RatioPreset.Custom -> {
                val r = customW.toFloat() / customH
                orient(r)
            }
            else -> orient(preset.longSide / preset.shortSide)
        }

    private fun orient(longOverShort: Float): Float =
        if (portrait) min(longOverShort, 1f / longOverShort)
        else max(longOverShort, 1f / longOverShort)

    private fun min(a: Float, b: Float) = if (a < b) a else b

    private fun max(a: Float, b: Float) = if (a > b) a else b

    fun swapped(): AspectChoice = copy(portrait = !portrait)

    companion object {
        /** A preset picked fresh follows the photo's orientation. */
        fun fresh(preset: RatioPreset, baseW: Float, baseH: Float): AspectChoice =
            AspectChoice(preset = preset, portrait = baseH > baseW)
    }
}

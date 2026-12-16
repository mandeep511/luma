package app.luma.feature.editor.data

import app.luma.core.model.CommittedText
import app.luma.feature.editor.recipe.MarkupLimits
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.RedactStyle

internal sealed interface CoverPlan {
    data class Ready(val covers: List<MarkupNode.Redact>) : CoverPlan

    data class Unavailable(val reason: String) : CoverPlan
}

/** Bound draw and history costs. Never silently truncate a privacy action. */
private const val MaxTextCovers = 96

internal fun CommittedText?.coverPlan(width: Int, height: Int): CoverPlan {
    if (this == null)
        return CoverPlan.Unavailable("Text hasn’t been indexed. Draw solid covers by hand.")
    if (lines.isEmpty()) {
        return CoverPlan.Unavailable(
            if (text.isNullOrBlank()) "No text was detected. Check the photo and draw any covers."
            else "Text positions aren’t available. Draw solid covers by hand."
        )
    }
    if (lines.size > MaxTextCovers)
        return CoverPlan.Unavailable(
            "Too many lines to cover individually. Draw over whole sections."
        )
    val edge = maxOf(width, height).toFloat()
    val covers = LinkedHashSet<MarkupNode.Redact>()
    for (line in lines) {
        val b = line.box
        if (
            width <= 0 ||
                height <= 0 ||
                b.left !in 0f..1f ||
                b.top !in 0f..1f ||
                b.right !in 0f..1f ||
                b.bottom !in 0f..1f ||
                b.width <= 0f ||
                b.height <= 0f
        )
            return CoverPlan.Unavailable(
                "Some text positions are missing. Draw solid covers by hand."
            )
        // Pad all four edges by a fraction of the shorter side, including vertical text.
        val w = b.width * width / edge
        val h = b.height * height / edge
        val padding = maxOf(MarkupLimits.MinRedactSide, minOf(w, h) * .32f)
        covers +=
            MarkupNode.Redact(
                RedactStyle.Solid,
                (b.left + b.right) / 2f,
                (b.top + b.bottom) / 2f,
                w + padding,
                h + padding,
            )
    }
    return CoverPlan.Ready(covers.toList())
}

package app.luma.feature.editor.recipe

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Freehand tools. A highlighter is wide, translucent and multiplies over the photo. */
@Serializable
enum class StrokeTool {
    Pen,
    Highlighter,
}

/**
 * Redaction styles. [Solid] is the only one that is a secrecy guarantee (spec: "cosmetic blur is
 * not a secrecy guarantee"); [Pixelate] and [Blur] are offered for looks and say so in the UI.
 */
@Serializable
enum class RedactStyle {
    Solid,
    Pixelate,
    Blur,
}

/**
 * Markup nodes. They are recipe nodes like crop and adjust (they extend [EditNode]), drawn after
 * the adjustments in list order, so a later node covers an earlier one.
 *
 * ## Coordinates (pinned)
 * Markup is attached to the photo's *content*: it lives in **oriented source space** (EXIF applied,
 * before quarter turns, flip, straighten and crop), so it stays on the same pixels whatever the
 * frame does afterwards.
 * - Points ([Stroke.points], arrow ends, centres) are normalized: `x / srcW`, `y / srcH`.
 * - Lengths (stroke widths, text size, rectangle sides) are fractions of the source **long edge**
 *   `L = max(srcW, srcH)`, so they are uniform and resolution independent.
 * - Rotations are degrees, clockwise in oriented pixel space (y down), about the node's centre.
 *
 * Preview (screen-sized bitmap) and export (full resolution) map these through the same
 * [CropMath.orientedToOutput] transform, so the two agree by construction.
 *
 * ## Order
 * [RedactStyle.Pixelate] and [RedactStyle.Blur] are *pixel* redactions: they replace source pixels
 * before the adjustments run (so the adjusted look stays uniform and no detail survives).
 * Everything else ([Stroke], [Arrow], [Text], [RedactStyle.Solid]) is drawn on top of the adjusted
 * photo, so a solid mask stays solid whatever exposure or vignette does.
 */
@Serializable
sealed interface MarkupNode : EditNode {
    /**
     * Freehand stroke. [points] interleaves normalized x, y (at least one point). [color] is ARGB.
     * [width] is a fraction of the long edge.
     */
    @Serializable
    @SerialName("stroke")
    class Stroke(
        val tool: StrokeTool,
        val color: Int,
        val width: Float,
        val points: FloatArray,
    ) : MarkupNode {
        val pointCount: Int
            get() = points.size / 2

        override fun equals(other: Any?): Boolean =
            other is Stroke &&
                tool == other.tool &&
                color == other.color &&
                width == other.width &&
                points.contentEquals(other.points)

        override fun hashCode(): Int {
            var h = tool.hashCode()
            h = 31 * h + color
            h = 31 * h + width.hashCode()
            h = 31 * h + points.contentHashCode()
            return h
        }

        override fun toString(): String = "Stroke($tool, ${pointCount}pts)"
    }

    /** Straight arrow from ([x0], [y0]) to the head at ([x1], [y1]). */
    @Serializable
    @SerialName("arrow")
    data class Arrow(
        val color: Int,
        val width: Float,
        val x0: Float,
        val y0: Float,
        val x1: Float,
        val y1: Float,
    ) : MarkupNode

    /**
     * Text, editable until export (the string is kept, never rasterized into the recipe). [size] is
     * the line height as a fraction of the long edge; ([cx], [cy]) is the centre of the text block.
     * [mirror] counters a horizontal flip that was active while placing it, so the text reads
     * correctly on screen.
     */
    @Serializable
    @SerialName("text")
    data class Text(
        val text: String,
        val color: Int,
        val size: Float,
        val cx: Float,
        val cy: Float,
        val rotation: Float = 0f,
        val mirror: Boolean = false,
    ) : MarkupNode

    /**
     * Redaction rectangle centred at ([cx], [cy]) with sides [w] × [h] (fractions of the long
     * edge), rotated by [rotation].
     */
    @Serializable
    @SerialName("redact")
    data class Redact(
        val style: RedactStyle,
        val cx: Float,
        val cy: Float,
        val w: Float,
        val h: Float,
        val rotation: Float = 0f,
    ) : MarkupNode {
        val isPixel: Boolean
            get() = style != RedactStyle.Solid
    }
}

/** Defaults and limits for markup, shared by the tools and the decoder. */
object MarkupLimits {
    /** Longest stroke kept; a longer drag ends the stroke there. */
    const val MaxStrokePoints = 4096

    const val MaxTextLength = 280

    /** Smallest redaction side, as a fraction of the long edge. */
    const val MinRedactSide = 0.004f

    /** Pen widths (fraction of the long edge) for Small / Medium / Large. */
    val PenWidths = floatArrayOf(0.003f, 0.006f, 0.012f)

    /** Highlighter widths are wider. */
    val HighlighterWidths = floatArrayOf(0.012f, 0.022f, 0.036f)

    /** Text line heights. */
    val TextSizes = floatArrayOf(0.028f, 0.045f, 0.07f)

    /** Validates a decoded node; null drops it (corrupt or out of range values never draw). */
    fun sanitize(node: MarkupNode): MarkupNode? =
        when (node) {
            is MarkupNode.Stroke ->
                if (
                    node.points.size < 2 ||
                        node.points.size % 2 != 0 ||
                        !node.width.isFiniteIn(0f, 0.5f)
                )
                    null
                else if (node.points.any { !it.isFinite() }) null else node
            is MarkupNode.Arrow ->
                if (
                    !node.width.isFiniteIn(0f, 0.5f) ||
                        !allFinite(node.x0, node.y0, node.x1, node.y1)
                )
                    null
                else node
            is MarkupNode.Text ->
                if (
                    node.text.isBlank() ||
                        !node.size.isFiniteIn(0f, 1f) ||
                        !allFinite(node.cx, node.cy, node.rotation)
                )
                    null
                else node.copy(text = node.text.take(MaxTextLength))
            is MarkupNode.Redact ->
                if (
                    !node.w.isFiniteIn(0f, 2f) ||
                        !node.h.isFiniteIn(0f, 2f) ||
                        !allFinite(node.cx, node.cy, node.rotation)
                )
                    null
                else node
        }

    private fun Float.isFiniteIn(lo: Float, hi: Float) = isFinite() && this > lo && this <= hi

    private fun allFinite(vararg v: Float) = v.all { it.isFinite() }
}

/** The [RedactStyle.Pixelate] / [RedactStyle.Blur] nodes, in drawing order. */
fun List<MarkupNode>.pixelRedactions(): List<MarkupNode.Redact> {
    var out: ArrayList<MarkupNode.Redact>? = null
    for (n in this) {
        if (n is MarkupNode.Redact && n.isPixel) {
            val list = out ?: ArrayList<MarkupNode.Redact>()
            list.add(n)
            out = list
        }
    }
    return out ?: emptyList()
}

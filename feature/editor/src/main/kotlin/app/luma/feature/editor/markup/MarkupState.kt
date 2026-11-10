package app.luma.feature.editor.markup

import android.graphics.Path
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.feature.editor.recipe.MarkupLimits
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.RedactStyle
import app.luma.feature.editor.recipe.StrokeTool
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** Markup tools in priority order (spec: pen, text, arrow and solid redaction first). */
enum class MarkupTool(val label: String) {
    Pen("Pen"),
    Text("Text"),
    Arrow("Arrow"),
    Redact("Redact"),
    Highlighter("Highlight"),
}

enum class MarkupWidth(val label: String) {
    Small("S"),
    Medium("M"),
    Large("L"),
}

/** Ink colours with spoken names (colour never carries meaning alone: the name is the label). */
@Immutable data class MarkupColor(val argb: Int, val name: String)

val MarkupPalette: List<MarkupColor> =
    listOf(
        MarkupColor(0xFFE5483B.toInt(), "Red"),
        MarkupColor(0xFFF4B740.toInt(), "Amber"),
        MarkupColor(0xFFFFFFFF.toInt(), "White"),
        MarkupColor(0xFF1B1714.toInt(), "Black"),
        MarkupColor(0xFF3A7BD5.toInt(), "Blue"),
        MarkupColor(0xFF3FA66B.toInt(), "Green"),
    )

/** A request to add text at an oriented point, or to edit [existing]. */
@Immutable
data class TextRequest(
    val existing: MarkupNode.Text?,
    val x: Float,
    val y: Float,
    val rotation: Float,
    val mirror: Boolean,
)

/**
 * Markup tool choices and the current selection: chrome state, outside the recipe and the undo
 * history. Changes only on taps.
 */
@Stable
class MarkupTools {
    var tool: MarkupTool by mutableStateOf(MarkupTool.Pen)
    var color: MarkupColor by mutableStateOf(MarkupPalette[0])
    var width: MarkupWidth by mutableStateOf(MarkupWidth.Medium)
    var redactStyle: RedactStyle by mutableStateOf(RedactStyle.Solid)

    /** The node selected by a tap (Delete / Edit), or null. Compared by identity. */
    var selected: MarkupNode? by mutableStateOf(null)

    var textRequest: TextRequest? by mutableStateOf(null)

    fun strokeWidth(tool: MarkupTool): Float =
        when (tool) {
            MarkupTool.Highlighter -> MarkupLimits.HighlighterWidths[width.ordinal]
            else -> MarkupLimits.PenWidths[width.ordinal]
        }

    fun textSize(): Float = MarkupLimits.TextSizes[width.ordinal]
}

/**
 * The shape being drawn right now, in oriented source pixels. Plain fields written by the pointer
 * handler (no allocation per move; the point buffer grows geometrically and is kept), plus one
 * [version] counter that the overlay reads in draw, so a finger move invalidates only the canvas
 * draw pass.
 */
class LiveMarkup {
    enum class Kind {
        None,
        Stroke,
        Arrow,
        Rect,
    }

    var kind = Kind.None
        private set

    val path = Path()
    private var points = FloatArray(512)
    var count = 0
        private set

    var tool = StrokeTool.Pen
    var color = 0
    var widthPx = 0f
    var redactStyle = RedactStyle.Solid

    // Arrow ends / rectangle (centre, sides, rotation), oriented px.
    var x0 = 0f
    var y0 = 0f
    var x1 = 0f
    var y1 = 0f
    var rectCx = 0f
    var rectCy = 0f
    var rectW = 0f
    var rectH = 0f
    var rectRotation = 0f

    val version = mutableIntStateOf(0)

    private var lastX = 0f
    private var lastY = 0f

    fun beginStroke(x: Float, y: Float, tool: StrokeTool, color: Int, widthPx: Float) {
        kind = Kind.Stroke
        this.tool = tool
        this.color = color
        this.widthPx = widthPx
        count = 0
        path.rewind()
        path.moveTo(x, y)
        push(x, y)
        lastX = x
        lastY = y
        bump()
    }

    /** Adds a point if it moved at least [minDistance]; returns false when the stroke is full. */
    fun addPoint(x: Float, y: Float, minDistance: Float): Boolean {
        if (count / 2 >= MarkupLimits.MaxStrokePoints) return false
        if (hypot(x - lastX, y - lastY) < minDistance) return true
        path.quadTo(lastX, lastY, (lastX + x) / 2f, (lastY + y) / 2f)
        push(x, y)
        lastX = x
        lastY = y
        bump()
        return true
    }

    fun beginArrow(x: Float, y: Float, color: Int, widthPx: Float) {
        kind = Kind.Arrow
        this.color = color
        this.widthPx = widthPx
        x0 = x
        y0 = y
        x1 = x
        y1 = y
        rebuildArrow()
        bump()
    }

    fun moveArrow(x: Float, y: Float) {
        x1 = x
        y1 = y
        rebuildArrow()
        bump()
    }

    fun beginRect(style: RedactStyle) {
        kind = Kind.Rect
        redactStyle = style
        rectW = 0f
        rectH = 0f
        bump()
    }

    fun setRect(cx: Float, cy: Float, w: Float, h: Float, rotation: Float) {
        rectCx = cx
        rectCy = cy
        rectW = abs(w)
        rectH = abs(h)
        rectRotation = rotation
        bump()
    }

    fun clear() {
        if (kind == Kind.None) return
        kind = Kind.None
        count = 0
        path.rewind()
        bump()
    }

    /** The finished node for an oriented [srcW] × [srcH] source, or null when too small to keep. */
    fun toNode(srcW: Int, srcH: Int): MarkupNode? {
        val l = max(srcW, srcH).toFloat()
        return when (kind) {
            Kind.None -> null
            Kind.Stroke -> {
                val out = FloatArray(count)
                var i = 0
                while (i < count) {
                    out[i] = points[i] / srcW
                    out[i + 1] = points[i + 1] / srcH
                    i += 2
                }
                MarkupNode.Stroke(tool, color, widthPx / l, out)
            }
            Kind.Arrow ->
                if (hypot(x1 - x0, y1 - y0) < widthPx * 3f) null
                else
                    MarkupNode.Arrow(color, widthPx / l, x0 / srcW, y0 / srcH, x1 / srcW, y1 / srcH)
            Kind.Rect -> {
                val minSide = MarkupLimits.MinRedactSide * l
                if (rectW < minSide || rectH < minSide) null
                else
                    MarkupNode.Redact(
                        redactStyle,
                        rectCx / srcW,
                        rectCy / srcH,
                        rectW / l,
                        rectH / l,
                        rectRotation,
                    )
            }
        }
    }

    private fun rebuildArrow() {
        MarkupRenderer.arrowPath(x0, y0, x1, y1, widthPx, path)
    }

    private fun push(x: Float, y: Float) {
        if (count + 2 > points.size) points = points.copyOf(points.size * 2)
        points[count] = x
        points[count + 1] = y
        count += 2
    }

    private fun bump() {
        version.intValue++
    }
}

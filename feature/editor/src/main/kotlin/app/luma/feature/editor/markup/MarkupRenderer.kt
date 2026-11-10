package app.luma.feature.editor.markup

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Typeface
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.StrokeTool
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Draws markup nodes in **oriented source pixels** (the caller concatenates the oriented -> target
 * matrix first). The single definition of how markup looks: the preview overlay and the export
 * renderer both call [draw], so exported pixels match the preview.
 *
 * Geometry (paths, text lines) is built once per node and cached by identity; [draw] itself does
 * not allocate for nodes it has seen. Recipes are immutable and undo steps share node instances, so
 * the cache stays small and hits across undo and redo.
 *
 * Not thread safe: one instance per drawing thread (the canvas has its own, export makes its own).
 */
class MarkupRenderer(private val srcW: Int, private val srcH: Int) {
    enum class Mode {
        /**
         * Normal colours over the adjusted photo. Pixel redactions are skipped (already applied).
         */
        Photo,

        /**
         * Ultra HDR gain map: every shape (pixel redactions included) clears the gain to its
         * minimum, so markup isn't boosted and the gain map keeps no detail under a redaction.
         */
        GainMask,
    }

    private val longEdge = max(srcW, srcH).toFloat()

    private class TextShape(
        val lines: List<String>,
        val lineHeight: Float,
        val textSize: Float,
        val width: Float,
    )

    private val paths = IdentityHashMap<MarkupNode, Path>()
    private val texts = IdentityHashMap<MarkupNode.Text, TextShape>()

    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
    private val haloPaint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
    private val clearXfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)

    fun px(nx: Float): Float = nx * srcW

    fun py(ny: Float): Float = ny * srcH

    fun len(f: Float): Float = f * longEdge

    /** Builds the cached geometry for [node] now (call at commit, outside the draw pass). */
    fun prepare(node: MarkupNode) {
        when (node) {
            is MarkupNode.Stroke -> if (!paths.containsKey(node)) paths[node] = strokePath(node)
            is MarkupNode.Arrow -> if (!paths.containsKey(node)) paths[node] = arrowPath(node)
            is MarkupNode.Text -> if (!texts.containsKey(node)) texts[node] = textShape(node)
            is MarkupNode.Redact -> Unit
        }
    }

    /** Drops cached geometry for nodes not in [keep] (call when the recipe changes wholesale). */
    fun retainOnly(keep: Collection<MarkupNode>) {
        if (paths.size + texts.size <= keep.size * 2 + 32) return
        val set = java.util.Collections.newSetFromMap(IdentityHashMap<MarkupNode, Boolean>())
        set.addAll(keep)
        paths.keys.retainAll(set)
        texts.keys.retainAll(set)
    }

    fun draw(canvas: Canvas, nodes: List<MarkupNode>, mode: Mode = Mode.Photo) {
        for (i in nodes.indices) drawNode(canvas, nodes[i], mode)
    }

    fun drawNode(canvas: Canvas, node: MarkupNode, mode: Mode = Mode.Photo) {
        val mask = mode == Mode.GainMask
        when (node) {
            is MarkupNode.Stroke -> {
                prepare(node)
                val p = paths.getValue(node)
                strokePaint.reset(node.color, mask)
                strokePaint.strokeWidth = len(node.width)
                if (node.tool == StrokeTool.Highlighter) {
                    strokePaint.strokeCap = Paint.Cap.SQUARE
                    if (!mask) {
                        strokePaint.alpha = (Color.alpha(node.color) * HIGHLIGHTER_ALPHA).toInt()
                        strokePaint.blendMode = BlendMode.MULTIPLY
                    }
                } else {
                    strokePaint.strokeCap = Paint.Cap.ROUND
                }
                canvas.drawPath(p, strokePaint)
            }
            is MarkupNode.Arrow -> {
                prepare(node)
                strokePaint.reset(node.color, mask)
                strokePaint.strokeCap = Paint.Cap.ROUND
                strokePaint.strokeWidth = len(node.width)
                canvas.drawPath(paths.getValue(node), strokePaint)
            }
            is MarkupNode.Text -> {
                prepare(node)
                drawText(canvas, node, texts.getValue(node), mask)
            }
            is MarkupNode.Redact -> {
                if (node.isPixel && !mask) return
                fillPaint.reset(SOLID_REDACT, mask)
                val cx = px(node.cx)
                val cy = py(node.cy)
                val hw = len(node.w) / 2f
                val hh = len(node.h) / 2f
                val save = canvas.save()
                canvas.rotate(node.rotation, cx, cy)
                canvas.drawRect(cx - hw, cy - hh, cx + hw, cy + hh, fillPaint)
                canvas.restoreToCount(save)
            }
        }
    }

    private fun Paint.reset(color: Int, mask: Boolean) {
        blendMode = null
        if (mask) {
            this.color = Color.BLACK
            xfermode = clearXfermode
        } else {
            xfermode = null
            this.color = color
        }
    }

    private fun drawText(canvas: Canvas, node: MarkupNode.Text, shape: TextShape, mask: Boolean) {
        val cx = px(node.cx)
        val cy = py(node.cy)
        textPaint.textSize = shape.textSize
        haloPaint.textSize = shape.textSize
        haloPaint.strokeWidth = shape.textSize * HALO_OF_TEXT
        if (mask) {
            textPaint.color = Color.BLACK
            textPaint.xfermode = clearXfermode
            haloPaint.color = Color.BLACK
            haloPaint.xfermode = clearXfermode
        } else {
            textPaint.xfermode = null
            haloPaint.xfermode = null
            textPaint.color = node.color
            haloPaint.color = haloFor(node.color)
        }
        val save = canvas.save()
        canvas.rotate(node.rotation, cx, cy)
        if (node.mirror) canvas.scale(-1f, 1f, cx, cy)
        val fm = textPaint.fontMetrics
        val blockH = shape.lineHeight * shape.lines.size
        val inLine = (shape.lineHeight - (fm.descent - fm.ascent)) / 2f - fm.ascent
        var y = cy - blockH / 2f + inLine
        for (line in shape.lines) {
            canvas.drawText(line, cx, y, haloPaint)
            canvas.drawText(line, cx, y, textPaint)
            y += shape.lineHeight
        }
        canvas.restoreToCount(save)
    }

    /** Half width and half height of a text node's block, in oriented pixels. */
    fun textHalfExtents(node: MarkupNode.Text, out: FloatArray) {
        prepare(node)
        val s = texts.getValue(node)
        out[0] = s.width / 2f + s.textSize * 0.2f
        out[1] = s.lineHeight * s.lines.size / 2f
    }

    /**
     * Topmost node under the oriented point ([x], [y]), within [slop] oriented pixels; null when
     * none. Linear in the markup size; for taps only.
     */
    fun hitTest(nodes: List<MarkupNode>, x: Float, y: Float, slop: Float): MarkupNode? {
        val ext = FloatArray(2)
        for (i in nodes.indices.reversed()) {
            val n = nodes[i]
            val hit =
                when (n) {
                    is MarkupNode.Stroke -> {
                        val tol = len(n.width) / 2f + slop
                        var near = false
                        val pts = n.points
                        if (pts.size == 2) near = hypot(px(pts[0]) - x, py(pts[1]) - y) <= tol
                        var k = 2
                        while (!near && k + 1 < pts.size) {
                            near =
                                segmentDistance(
                                    x,
                                    y,
                                    px(pts[k - 2]),
                                    py(pts[k - 1]),
                                    px(pts[k]),
                                    py(pts[k + 1]),
                                ) <= tol
                            k += 2
                        }
                        near
                    }
                    is MarkupNode.Arrow ->
                        segmentDistance(x, y, px(n.x0), py(n.y0), px(n.x1), py(n.y1)) <=
                            len(n.width) / 2f + slop
                    is MarkupNode.Text -> {
                        textHalfExtents(n, ext)
                        insideRotated(
                            x,
                            y,
                            px(n.cx),
                            py(n.cy),
                            ext[0] + slop,
                            ext[1] + slop,
                            n.rotation,
                        )
                    }
                    is MarkupNode.Redact ->
                        insideRotated(
                            x,
                            y,
                            px(n.cx),
                            py(n.cy),
                            len(n.w) / 2f + slop,
                            len(n.h) / 2f + slop,
                            n.rotation,
                        )
                }
            if (hit) return n
        }
        return null
    }

    private fun strokePath(n: MarkupNode.Stroke): Path {
        val p = Path()
        val pts = n.points
        if (pts.size < 2) return p
        val x0 = px(pts[0])
        val y0 = py(pts[1])
        p.moveTo(x0, y0)
        if (pts.size == 2) {
            // A tap: a dot (the round cap draws it).
            p.lineTo(x0 + 0.01f, y0)
            return p
        }
        // Quadratic through midpoints: smooth, and passes the first and last points exactly.
        var prevX = x0
        var prevY = y0
        var k = 2
        while (k + 1 < pts.size) {
            val x = px(pts[k])
            val y = py(pts[k + 1])
            p.quadTo(prevX, prevY, (prevX + x) / 2f, (prevY + y) / 2f)
            prevX = x
            prevY = y
            k += 2
        }
        p.lineTo(prevX, prevY)
        return p
    }

    private fun arrowPath(n: MarkupNode.Arrow): Path =
        arrowPath(px(n.x0), py(n.y0), px(n.x1), py(n.y1), len(n.width), Path())

    private fun textShape(n: MarkupNode.Text): TextShape {
        val lineHeight = len(n.size)
        val textSize = lineHeight * TEXT_OF_LINE
        val lines = n.text.split('\n').ifEmpty { listOf("") }
        textPaint.textSize = textSize
        var w = 0f
        for (l in lines) w = max(w, textPaint.measureText(l))
        return TextShape(lines, lineHeight, textSize, w)
    }

    companion object {
        const val HIGHLIGHTER_ALPHA = 0.42f
        const val TEXT_OF_LINE = 0.8f
        const val HALO_OF_TEXT = 0.14f
        const val SOLID_REDACT = Color.BLACK

        /** Arrow shaft plus a two-stroke head at ([x1], [y1]); [width] in the same pixels. */
        fun arrowPath(x0: Float, y0: Float, x1: Float, y1: Float, width: Float, out: Path): Path {
            out.reset()
            out.moveTo(x0, y0)
            out.lineTo(x1, y1)
            val angle = atan2(y1 - y0, x1 - x0)
            val length = hypot(x1 - x0, y1 - y0)
            val head = minOf(max(width * 4.5f, 6f), length * 0.6f)
            val spread = Math.toRadians(28.0)
            val a1 = angle + Math.PI - spread
            val a2 = angle + Math.PI + spread
            out.moveTo(x1 + (head * cos(a1)).toFloat(), y1 + (head * sin(a1)).toFloat())
            out.lineTo(x1, y1)
            out.lineTo(x1 + (head * cos(a2)).toFloat(), y1 + (head * sin(a2)).toFloat())
            return out
        }

        /** A readable outline for text: dark under light colours, light under dark ones. */
        fun haloFor(color: Int): Int {
            val l =
                0.2126f * Color.red(color) +
                    0.7152f * Color.green(color) +
                    0.0722f * Color.blue(color)
            return if (l > 140f) 0x8C000000.toInt() else 0x8CFFFFFF.toInt()
        }

        fun segmentDistance(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
            val dx = bx - ax
            val dy = by - ay
            val l2 = dx * dx + dy * dy
            val t = if (l2 == 0f) 0f else (((x - ax) * dx + (y - ay) * dy) / l2).coerceIn(0f, 1f)
            return hypot(x - (ax + t * dx), y - (ay + t * dy))
        }

        /** Whether ([x], [y]) lies in the rectangle centred at ([cx], [cy]) rotated by [deg]. */
        fun insideRotated(
            x: Float,
            y: Float,
            cx: Float,
            cy: Float,
            hw: Float,
            hh: Float,
            deg: Float,
        ): Boolean {
            val r = Math.toRadians(-deg.toDouble())
            val c = cos(r).toFloat()
            val s = sin(r).toFloat()
            val dx = x - cx
            val dy = y - cy
            val u = c * dx - s * dy
            val v = s * dx + c * dy
            return abs(u) <= hw && abs(v) <= hh
        }
    }
}

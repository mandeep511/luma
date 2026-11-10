package app.luma.feature.editor.markup

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.runtime.State
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.crop.CanvasOverlay
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.StrokeTool

/**
 * The markup layer on the editor canvas: committed nodes through the shared [MarkupRenderer], the
 * shape in progress ([LiveMarkup]), placeholders for pixel redactions whose patch is still being
 * computed, and the selection outline. Everything is read in the draw pass (snapshot reads of
 * [EditorSession.markup], the live version, the selection and the redacted base), so drawing a
 * stroke invalidates only the canvas draw, never composition. Paints are preallocated; outline
 * widths are converted from screen pixels with `Matrix.mapRadius`, which doesn't allocate.
 *
 * [includedInBase] is the set of pixel redactions already composited into the preview base.
 */
class MarkupOverlay(
    private val session: EditorSession,
    private val renderer: MarkupRenderer,
    private val live: LiveMarkup,
    private val tools: MarkupTools,
    private val includedInBase: State<List<MarkupNode.Redact>>,
    private val density: Float,
) : CanvasOverlay {
    private val liveStroke =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val outline =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
        }
    private val outlineShadow =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x66000000
        }
    private val pendingFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x8C5E554C.toInt() }
    private val solidFill =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MarkupRenderer.SOLID_REDACT }
    private val ext = FloatArray(2)
    private var dashScale = -1f
    private var dash: DashPathEffect? = null

    override fun draw(canvas: Canvas, orientedToScreen: Matrix) {
        val nodes = session.markup
        live.version.intValue // observe the shape in progress
        val included = includedInBase.value
        val selected = tools.selected
        // Oriented px per screen px, for constant on-screen outline widths.
        val px = 1f / orientedToScreen.mapRadius(1f).coerceAtLeast(1e-4f)
        renderer.draw(canvas, nodes)
        for (i in nodes.indices) {
            val n = nodes[i]
            if (n is MarkupNode.Redact && n.isPixel && !included.contains(n)) {
                rect(
                    canvas,
                    n.cx * session.srcW,
                    n.cy * session.srcH,
                    renderer.len(n.w),
                    renderer.len(n.h),
                    n.rotation,
                    pendingFill,
                )
            }
        }
        drawLive(canvas, px)
        if (selected != null && containsIdentity(nodes, selected))
            drawSelection(canvas, selected, px)
    }

    private fun drawLive(canvas: Canvas, px: Float) {
        when (live.kind) {
            LiveMarkup.Kind.None -> Unit
            LiveMarkup.Kind.Stroke -> {
                liveStroke.blendMode = null
                liveStroke.color = live.color
                liveStroke.strokeWidth = live.widthPx
                if (live.tool == StrokeTool.Highlighter) {
                    liveStroke.strokeCap = Paint.Cap.SQUARE
                    liveStroke.alpha =
                        (Color.alpha(live.color) * MarkupRenderer.HIGHLIGHTER_ALPHA).toInt()
                    liveStroke.blendMode = BlendMode.MULTIPLY
                } else {
                    liveStroke.strokeCap = Paint.Cap.ROUND
                }
                canvas.drawPath(live.path, liveStroke)
            }
            LiveMarkup.Kind.Arrow -> {
                liveStroke.blendMode = null
                liveStroke.color = live.color
                liveStroke.strokeCap = Paint.Cap.ROUND
                liveStroke.strokeWidth = live.widthPx
                canvas.drawPath(live.path, liveStroke)
            }
            LiveMarkup.Kind.Rect -> {
                val fill =
                    if (live.redactStyle == app.luma.feature.editor.recipe.RedactStyle.Solid)
                        solidFill
                    else pendingFill
                rect(
                    canvas,
                    live.rectCx,
                    live.rectCy,
                    live.rectW,
                    live.rectH,
                    live.rectRotation,
                    fill,
                )
                outlineRect(
                    canvas,
                    live.rectCx,
                    live.rectCy,
                    live.rectW / 2f,
                    live.rectH / 2f,
                    live.rectRotation,
                    px,
                )
            }
        }
    }

    private fun drawSelection(canvas: Canvas, n: MarkupNode, px: Float) {
        val pad = 6f * density * px
        when (n) {
            is MarkupNode.Redact ->
                outlineRect(
                    canvas,
                    n.cx * session.srcW,
                    n.cy * session.srcH,
                    renderer.len(n.w) / 2f + pad,
                    renderer.len(n.h) / 2f + pad,
                    n.rotation,
                    px,
                )
            is MarkupNode.Text -> {
                renderer.textHalfExtents(n, ext)
                outlineRect(
                    canvas,
                    n.cx * session.srcW,
                    n.cy * session.srcH,
                    ext[0] + pad,
                    ext[1] + pad,
                    n.rotation,
                    px,
                )
            }
            is MarkupNode.Arrow -> {
                val x0 = renderer.px(n.x0)
                val y0 = renderer.py(n.y0)
                val x1 = renderer.px(n.x1)
                val y1 = renderer.py(n.y1)
                val half = renderer.len(n.width) / 2f + pad
                outlineBox(
                    canvas,
                    minOf(x0, x1) - half,
                    minOf(y0, y1) - half,
                    maxOf(x0, x1) + half,
                    maxOf(y0, y1) + half,
                    px,
                )
            }
            is MarkupNode.Stroke -> {
                val p = n.points
                var l = Float.MAX_VALUE
                var t = Float.MAX_VALUE
                var r = -Float.MAX_VALUE
                var b = -Float.MAX_VALUE
                var k = 0
                while (k + 1 < p.size) {
                    val x = renderer.px(p[k])
                    val y = renderer.py(p[k + 1])
                    if (x < l) l = x
                    if (x > r) r = x
                    if (y < t) t = y
                    if (y > b) b = y
                    k += 2
                }
                val half = renderer.len(n.width) / 2f + pad
                outlineBox(canvas, l - half, t - half, r + half, b + half, px)
            }
        }
    }

    private fun rect(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        rotation: Float,
        paint: Paint,
    ) {
        val save = canvas.save()
        canvas.rotate(rotation, cx, cy)
        canvas.drawRect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f, paint)
        canvas.restoreToCount(save)
    }

    private fun outlineRect(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        hw: Float,
        hh: Float,
        rotation: Float,
        px: Float,
    ) {
        val save = canvas.save()
        canvas.rotate(rotation, cx, cy)
        outlineBox(canvas, cx - hw, cy - hh, cx + hw, cy + hh, px)
        canvas.restoreToCount(save)
    }

    private fun outlineBox(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, px: Float) {
        if (dashScale != px) {
            // Rebuilt only when the on-screen scale changes (crop or layout), not per frame.
            dashScale = px
            dash = DashPathEffect(floatArrayOf(6f * density * px, 4f * density * px), 0f)
        }
        outlineShadow.strokeWidth = 3f * density * px
        outline.strokeWidth = 1.5f * density * px
        outline.pathEffect = dash
        canvas.drawRect(l, t, r, b, outlineShadow)
        canvas.drawRect(l, t, r, b, outline)
    }

    private fun <T> containsIdentity(list: List<T>, item: Any): Boolean {
        for (i in list.indices) if (list[i] === item) return true
        return false
    }
}

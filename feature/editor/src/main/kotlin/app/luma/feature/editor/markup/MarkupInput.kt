package app.luma.feature.editor.markup

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.crop.CanvasTransform
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.StrokeTool
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Markup input over the canvas (Markup mode only; the crop gestures are off then).
 *
 * - Pen / Highlight draw a stroke, Arrow drags from tail to head, Redact drags a rectangle that is
 *   axis-aligned on screen (stored rotated in the photo so it stays put on the pixels).
 * - A tap (no movement past touch slop) selects the topmost node under the finger, or with the Text
 *   tool places new text / edits the tapped text.
 * - A second finger cancels the shape in progress (no accidental marks while adjusting the grip).
 *
 * Every finished shape is one undo step. Moves write [LiveMarkup] only (no allocation per move,
 * except when its point buffer doubles), and the overlay reads it in draw.
 */
internal fun Modifier.markupInput(
    session: EditorSession,
    tools: MarkupTools,
    live: LiveMarkup,
    renderer: MarkupRenderer,
    transform: CanvasTransform,
): Modifier =
    pointerInput(session, tools, live, renderer, transform) {
        val slop = viewConfiguration.touchSlop
        val pt = FloatArray(2)
        awaitEachGesture {
            val down = awaitFirstDown()
            if (!transform.valid) return@awaitEachGesture
            val tool = tools.tool
            val sx = down.position.x
            val sy = down.position.y
            transform.toOriented(sx, sy, pt)
            val ox = pt[0]
            val oy = pt[1]
            val k = transform.scale.coerceAtLeast(1e-4f) // screen px per oriented px
            val l = maxOf(session.srcW, session.srcH).toFloat()
            var moved = false
            var cancelled = false
            var started = false
            while (true) {
                val ev = awaitPointerEvent()
                var pressed = 0
                for (i in ev.changes.indices) if (ev.changes[i].pressed) pressed++
                if (pressed > 1) {
                    cancelled = true
                    break
                }
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                if (!moved && hypot(c.position.x - sx, c.position.y - sy) > slop) moved = true
                if (!moved || !c.positionChanged()) continue
                if (!started) {
                    started = true
                    when (tool) {
                        MarkupTool.Pen,
                        MarkupTool.Highlighter -> {
                            val st =
                                if (tool == MarkupTool.Pen) StrokeTool.Pen
                                else StrokeTool.Highlighter
                            live.beginStroke(
                                ox,
                                oy,
                                st,
                                tools.color.argb,
                                tools.strokeWidth(tool) * l,
                            )
                        }
                        MarkupTool.Arrow ->
                            live.beginArrow(ox, oy, tools.color.argb, tools.strokeWidth(tool) * l)
                        MarkupTool.Redact -> live.beginRect(tools.redactStyle)
                        MarkupTool.Text -> Unit
                    }
                }
                transform.toOriented(c.position.x, c.position.y, pt)
                when (tool) {
                    MarkupTool.Pen,
                    MarkupTool.Highlighter -> {
                        if (!live.addPoint(pt[0], pt[1], minDistance = 1.5f / k)) break
                    }
                    MarkupTool.Arrow -> live.moveArrow(pt[0], pt[1])
                    MarkupTool.Redact -> {
                        transform.toOriented((sx + c.position.x) / 2f, (sy + c.position.y) / 2f, pt)
                        live.setRect(
                            pt[0],
                            pt[1],
                            abs(c.position.x - sx) / k,
                            abs(c.position.y - sy) / k,
                            transform.screenXAxisAngle(),
                        )
                    }
                    MarkupTool.Text -> Unit
                }
                c.consume()
            }
            if (cancelled) {
                live.clear()
                return@awaitEachGesture
            }
            if (!moved || tool == MarkupTool.Text) {
                live.clear()
                onTap(session, tools, renderer, transform, ox, oy, slop / k)
                return@awaitEachGesture
            }
            val node = live.toNode(session.srcW, session.srcH)
            live.clear()
            if (node != null) {
                renderer.prepare(node)
                tools.selected = null
                session.addMarkup(node)
            }
        }
    }

private fun onTap(
    session: EditorSession,
    tools: MarkupTools,
    renderer: MarkupRenderer,
    transform: CanvasTransform,
    x: Float,
    y: Float,
    slop: Float,
) {
    val hit = renderer.hitTest(session.markup, x, y, slop)
    when {
        hit is MarkupNode.Text && tools.tool == MarkupTool.Text ->
            tools.textRequest =
                TextRequest(
                    hit,
                    hit.cx * session.srcW,
                    hit.cy * session.srcH,
                    hit.rotation,
                    hit.mirror,
                )
        hit != null -> tools.selected = if (tools.selected === hit) null else hit
        tools.tool == MarkupTool.Text -> {
            tools.selected = null
            // Upright on screen: the text's x axis follows the screen's x axis. Under a mirror the
            // node's own mirror flips local x back, which turns the needed angle by 180°.
            val mirror = transform.mirrored()
            val axis = transform.screenXAxisAngle()
            tools.textRequest =
                TextRequest(
                    existing = null,
                    x = x,
                    y = y,
                    rotation = if (mirror) axis + 180f else axis,
                    mirror = mirror,
                )
        }
        else -> tools.selected = null
    }
}

/** The text node for [request] with [text], or null for blank text. */
internal fun textNodeFor(
    request: TextRequest,
    text: String,
    tools: MarkupTools,
    srcW: Int,
    srcH: Int,
): MarkupNode.Text? {
    val t = text.trim()
    if (t.isEmpty()) return null
    val e = request.existing
    return e?.copy(text = t)
        ?: MarkupNode.Text(
            text = t,
            color = tools.color.argb,
            size = tools.textSize(),
            cx = request.x / srcW,
            cy = request.y / srcH,
            rotation = request.rotation,
            mirror = request.mirror,
        )
}

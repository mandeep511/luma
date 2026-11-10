package app.luma.feature.editor.crop

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.CarrySpring
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.recipe.Affine
import app.luma.feature.editor.recipe.CropBox
import app.luma.feature.editor.recipe.CropMath
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.launch

/** Draws the photo (already adjusted, if the caller wants) for this frame. */
fun interface PhotoPainter {
    /**
     * [matrix] maps bitmap pixels to canvas pixels; the frame is the crop rect in canvas pixels.
     * Called in the draw phase: must not allocate.
     */
    fun draw(
        canvas: android.graphics.Canvas,
        matrix: Matrix,
        frameLeft: Float,
        frameTop: Float,
        frameRight: Float,
        frameBottom: Float,
    )
}

/**
 * Drawn right after the photo, under the dimmed surround, in oriented source pixels: the canvas
 * concatenates [orientedToScreen] before calling. Called in the draw phase: must not allocate.
 */
fun interface CanvasOverlay {
    fun draw(canvas: android.graphics.Canvas, orientedToScreen: Matrix)
}

/**
 * The canvas's latest oriented-source -> screen mapping, written in every draw pass (plain fields,
 * not snapshot state). Pointer handlers on top of the canvas (Markup) read it to map touches into
 * the photo. [valid] is false until the first draw.
 */
class CanvasTransform {
    val orientedToScreen = Matrix()
    val screenToOriented = Matrix()

    /** Screen pixels per oriented source pixel. */
    var scale = 1f
        internal set

    var valid = false
        internal set

    /** The crop frame on screen, l, t, r, b. */
    val frame = FloatArray(4)

    private val pt = FloatArray(2)
    private val values = FloatArray(9)

    /** Maps a screen point into oriented pixels, into [out] (x, y). */
    fun toOriented(x: Float, y: Float, out: FloatArray) {
        out[0] = x
        out[1] = y
        screenToOriented.mapPoints(out)
    }

    /** The oriented-space angle (degrees, clockwise) of the screen's x axis. */
    fun screenXAxisAngle(): Float {
        pt[0] = 1f
        pt[1] = 0f
        screenToOriented.mapVectors(pt)
        return Math.toDegrees(kotlin.math.atan2(pt[1], pt[0]).toDouble()).toFloat()
    }

    /** True when the mapping mirrors (an odd number of flips). */
    fun mirrored(): Boolean {
        orientedToScreen.getValues(values)
        val det =
            values[Matrix.MSCALE_X] * values[Matrix.MSCALE_Y] -
                values[Matrix.MSKEW_X] * values[Matrix.MSKEW_Y]
        return det < 0f
    }
}

/** Plain bitmap painter (no adjustments). */
class PlainPhotoPainter(private val bitmap: Bitmap) : PhotoPainter {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    override fun draw(
        canvas: android.graphics.Canvas,
        matrix: Matrix,
        frameLeft: Float,
        frameTop: Float,
        frameRight: Float,
        frameBottom: Float,
    ) {
        canvas.drawBitmap(bitmap, matrix, paint)
    }
}

/**
 * Everything the canvas computes per frame, preallocated once. Plain fields (not snapshot state):
 * they are derived inside draw from the session's snapshot values.
 */
private class CanvasScratch {
    val box = CropBox()
    val view = CropView()
    val steady = CropView()
    val frozen = CropView()
    val frame = FloatArray(4)
    val viewport = FloatArray(4)
    val affine = Affine()
    val toBase = Affine()
    val baseToScreen = Affine()
    val orientedToScreen = Affine()
    val values = FloatArray(9)
    val matrix = Matrix()
    val orientedMatrix = Matrix()
    var dragging = false
    val drag = HandleDrag()
}

/**
 * The crop canvas: photo, dimmed surround, frame, handles and the rule-of-thirds grid.
 *
 * Gestures write the session's live crop; drawing reads it. Nothing here recomposes during a
 * gesture: every live value is read inside [drawWithCache]'s draw block or the pointer handler.
 *
 * - Handles (corners and edges, [handleSlop] touch radius) resize the frame; the photo stays put
 *   and the view settles afterwards with the carry spring.
 * - Anywhere else, one finger pans and two fingers pinch the photo under the frame, keeping the
 *   point under the fingers in place.
 * - [interactive] false (Adjust, Markup) shows just the cropped photo, fitted, without chrome.
 * - The rule-of-thirds grid shows while manipulating, or always when pinned
 *   ([EditorSession.gridPinned]). A wallpaper lock can preview the clock and icon safe regions.
 * - [overlay] (markup) is drawn over the photo; [transform] receives the mapping for input layers.
 */
@Composable
fun CropCanvas(
    session: EditorSession,
    bitmap: Bitmap,
    painter: PhotoPainter,
    interactive: Boolean,
    modifier: Modifier = Modifier,
    padding: Dp = 24.dp,
    overlay: CanvasOverlay? = null,
    transform: CanvasTransform? = null,
) {
    val colors = LumaTheme.colors
    val density = LocalDensity.current
    val s = remember { CanvasScratch() }
    val settle = remember { Animatable(1f) }
    val gridAlpha = remember { Animatable(0f) }
    val chromeAlpha = remember { Animatable(if (interactive) 1f else 0f) }
    val scope = rememberCoroutineScope()
    val padPx = with(density) { padding.toPx() }
    val handleSlop = with(density) { 24.dp.toPx() }
    val minFrame = with(density) { 56.dp.toPx() }
    val reducedMotion = LumaTheme.motion.reduced

    LaunchedEffect(session) {
        snapshotFlow { session.isManipulating || session.gridPinned }
            .collect { on ->
                if (on) gridAlpha.animateTo(1f, tween(120))
                else gridAlpha.animateTo(0f, tween(220, delayMillis = 200))
            }
    }
    LaunchedEffect(interactive) {
        chromeAlpha.animateTo(if (interactive) 1f else 0f, tween(if (reducedMotion) 120 else 180))
    }

    // Computes the view for this frame into s.view (and the frame rect into s.frame).
    fun computeView(w: Float, h: Float) {
        val pad = if (interactive) padPx else padPx * 0.5f
        s.viewport[0] = pad
        s.viewport[1] = pad
        s.viewport[2] = w - pad
        s.viewport[3] = h - pad
        session.readBox(s.box)
        val deg = session.straighten
        s.steady.fit(s.box, deg, w / 2f, h / 2f, w - 2 * pad, h - 2 * pad)
        val p = settle.value
        when {
            s.dragging -> s.view.set(s.frozen)
            p < 1f -> s.view.lerp(s.frozen, s.steady, p)
            else -> s.view.set(s.steady)
        }
        s.view.frameRect(s.box, deg, s.frame)
    }

    val gestures =
        if (!interactive) Modifier
        else
            Modifier.pointerInput(session) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    // Catch a settling view where it is.
                    computeView(w, h)
                    if (settle.isRunning) scope.launch { settle.snapTo(1f) }
                    s.frozen.set(s.view)
                    val edges =
                        HandleDrag.hitTest(down.position.x, down.position.y, s.frame, handleSlop)
                    session.beginManipulation()
                    try {
                        if (edges != 0) {
                            s.drag.start(
                                edges,
                                s.frame,
                                s.view,
                                session.straighten,
                                session.baseW,
                                session.baseH,
                                session.lockedRatio(),
                                s.viewport,
                                minFrame,
                            )
                            s.dragging = true
                            val start = down.position
                            val out = CropBox()
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Main)
                                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                if (c.positionChanged()) {
                                    s.drag.drag(c.position.x - start.x, c.position.y - start.y, out)
                                    session.writeBox(out)
                                    c.consume()
                                }
                            }
                        } else {
                            val box = CropBox()
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Main)
                                if (ev.changes.none { it.pressed }) break
                                val zoom = ev.calculateZoom()
                                val pan = ev.calculatePan()
                                if (zoom != 1f || pan != Offset.Zero) {
                                    val centroid = ev.calculateCentroid(useCurrent = false)
                                    computeView(w, h)
                                    session.readBox(box)
                                    val fx =
                                        if (centroid == Offset.Unspecified) 0f
                                        else centroid.x - w / 2f
                                    val fy =
                                        if (centroid == Offset.Unspecified) 0f
                                        else centroid.y - h / 2f
                                    CropMath.pinch(
                                        box,
                                        session.straighten,
                                        session.baseW,
                                        session.baseH,
                                        s.view.k,
                                        zoom,
                                        fx,
                                        fy,
                                        pan.x,
                                        pan.y,
                                        maxK = 6f,
                                    )
                                    session.writeBox(box)
                                    ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        }
                    } finally {
                        val wasDragging = s.dragging
                        s.dragging = false
                        session.endManipulation()
                        if (wasDragging) {
                            scope.launch {
                                settle.snapTo(0f)
                                if (reducedMotion) settle.snapTo(1f)
                                else settle.animateTo(1f, CarrySpring)
                            }
                        }
                    }
                }
            }

    Box(
        modifier
            .fillMaxSize()
            .semantics {
                contentDescription =
                    if (interactive) {
                        "Photo crop. Drag corners or edges to resize; drag the photo to move it; " +
                            "pinch to zoom."
                    } else {
                        "Photo preview"
                    }
                if (interactive) {
                    customActions =
                        listOf(
                            CustomAccessibilityAction("Zoom in") { zoomBy(session, 1.25f) },
                            CustomAccessibilityAction("Zoom out") { zoomBy(session, 0.8f) },
                            CustomAccessibilityAction("Reset frame") {
                                session.resetGeometry()
                                true
                            },
                        )
                }
            }
            .then(gestures)
            .drawWithCache {
                val stroke = 1.5.dp.toPx()
                val gridStroke = 1.dp.toPx()
                val handleR = 7.dp.toPx()
                val handleRing = Stroke(1.dp.toPx())
                val edgeLen = 18.dp.toPx()
                val edgeThick = 4.dp.toPx()
                val scrim = colors.cropScrim
                val dash =
                    androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                        floatArrayOf(6.dp.toPx(), 5.dp.toPx())
                    )
                val safeStroke = Stroke(1.dp.toPx(), pathEffect = dash)
                val safeCorner = CornerRadius(12.dp.toPx())
                val frameColor = Color(0xFFFFFCF6)
                val handleShadow = Color.Black.copy(alpha = 0.22f)
                onDrawBehind {
                    val w = size.width
                    val h = size.height
                    computeView(w, h)
                    val deg = session.straighten
                    val turn = session.turnAnimation.value
                    // bitmap px -> oriented px -> base px -> screen px
                    val geomScale = session.srcW.toFloat() / bitmap.width
                    CropMath.orientedToBase(
                        session.quarterTurns,
                        session.flipH,
                        session.srcW,
                        session.srcH,
                        s.toBase,
                    )
                    s.view.baseToScreen(deg, s.baseToScreen)
                    s.orientedToScreen.set(s.toBase).postConcat(s.baseToScreen)
                    s.affine.reset().postScale(geomScale).postConcat(s.orientedToScreen)
                    s.affine.toValues(s.values)
                    s.matrix.setValues(s.values)
                    s.orientedToScreen.toValues(s.values)
                    s.orientedMatrix.setValues(s.values)
                    val f = s.frame
                    if (transform != null) {
                        transform.orientedToScreen.set(s.orientedMatrix)
                        transform.valid =
                            transform.orientedToScreen.invert(transform.screenToOriented)
                        transform.scale = s.view.k
                        f.copyInto(transform.frame)
                    }
                    // Quarter-turn animation: rotate the whole picture about the centre, scaled so
                    // it starts where the old orientation was.
                    val turnScale =
                        if (turn == 0f) 1f
                        else 1f + (turnFit(f, s.viewport) - 1f) * (abs(turn) / 90f)
                    withTransform({
                        if (turn != 0f) {
                            rotate(turn, Offset(w / 2f, h / 2f))
                            scale(turnScale, turnScale, Offset(w / 2f, h / 2f))
                        }
                    }) {
                        drawIntoCanvas { c ->
                            val nc = c.nativeCanvas
                            painter.draw(nc, s.matrix, f[0], f[1], f[2], f[3])
                            if (overlay != null) {
                                val save = nc.save()
                                nc.concat(s.orientedMatrix)
                                overlay.draw(nc, s.orientedMatrix)
                                nc.restoreToCount(save)
                            }
                        }
                        val chrome = chromeAlpha.value
                        // Outside the frame: dimmed photo in Frame, plain canvas elsewhere.
                        val surround = lerpColor(colors.canvas, scrim, chrome)
                        drawRect(surround, Offset(0f, 0f), Size(w, max(0f, f[1])))
                        drawRect(surround, Offset(0f, f[3]), Size(w, max(0f, h - f[3])))
                        drawRect(surround, Offset(0f, f[1]), Size(max(0f, f[0]), f[3] - f[1]))
                        drawRect(surround, Offset(f[2], f[1]), Size(max(0f, w - f[2]), f[3] - f[1]))
                        if (chrome > 0f) {
                            val fw = f[2] - f[0]
                            val fh = f[3] - f[1]
                            val g = gridAlpha.value * chrome
                            if (g > 0f) {
                                for (i in 1..2) {
                                    val x = f[0] + fw * i / 3f
                                    val y = f[1] + fh * i / 3f
                                    drawLine(
                                        frameColor,
                                        Offset(x, f[1]),
                                        Offset(x, f[3]),
                                        gridStroke,
                                        alpha = 0.7f * g,
                                    )
                                    drawLine(
                                        frameColor,
                                        Offset(f[0], y),
                                        Offset(f[2], y),
                                        gridStroke,
                                        alpha = 0.7f * g,
                                    )
                                }
                            }
                            if (session.aspect.wallpaper && session.showSafeRegions) {
                                // Home-screen clock (upper band) and icon rows with the dock
                                // (lower).
                                for (band in 0..1) {
                                    val top = if (band == 0) f[1] + fh * 0.07f else f[3] - fh * 0.2f
                                    val bandH = if (band == 0) fh * 0.13f else fh * 0.15f
                                    val left =
                                        if (band == 0) f[0] + fw * 0.2f else f[0] + fw * 0.08f
                                    val bandW = if (band == 0) fw * 0.6f else fw * 0.84f
                                    drawRoundRect(
                                        frameColor,
                                        Offset(left, top),
                                        Size(bandW, bandH),
                                        safeCorner,
                                        alpha = 0.14f * chrome,
                                    )
                                    drawRoundRect(
                                        frameColor,
                                        Offset(left, top),
                                        Size(bandW, bandH),
                                        safeCorner,
                                        alpha = 0.8f * chrome,
                                        style = safeStroke,
                                    )
                                }
                            }
                            drawRect(
                                frameColor,
                                Offset(f[0], f[1]),
                                Size(fw, fh),
                                alpha = chrome,
                                style = Stroke(stroke),
                            )
                            // Edge grips (free crop) and corner handles.
                            if (!session.aspect.locked) {
                                drawEdgeGrip(
                                    frameColor,
                                    (f[0] + f[2]) / 2f,
                                    f[1],
                                    edgeLen,
                                    edgeThick,
                                    true,
                                    chrome,
                                )
                                drawEdgeGrip(
                                    frameColor,
                                    (f[0] + f[2]) / 2f,
                                    f[3],
                                    edgeLen,
                                    edgeThick,
                                    true,
                                    chrome,
                                )
                                drawEdgeGrip(
                                    frameColor,
                                    f[0],
                                    (f[1] + f[3]) / 2f,
                                    edgeLen,
                                    edgeThick,
                                    false,
                                    chrome,
                                )
                                drawEdgeGrip(
                                    frameColor,
                                    f[2],
                                    (f[1] + f[3]) / 2f,
                                    edgeLen,
                                    edgeThick,
                                    false,
                                    chrome,
                                )
                            }
                            for (i in 0..3) {
                                val x = if (i % 2 == 0) f[0] else f[2]
                                val y = if (i < 2) f[1] else f[3]
                                drawCircle(
                                    handleShadow,
                                    handleR + 1.5f,
                                    Offset(x, y + 1f),
                                    alpha = chrome,
                                )
                                drawCircle(frameColor, handleR, Offset(x, y), alpha = chrome)
                                drawCircle(
                                    handleShadow,
                                    handleR,
                                    Offset(x, y),
                                    alpha = chrome * 0.5f,
                                    style = handleRing,
                                )
                            }
                        }
                    }
                }
            }
    )
}

/** Scale that makes the rotated (by 90°) frame occupy the size the old orientation had. */
private fun turnFit(f: FloatArray, vp: FloatArray): Float {
    val fw = f[2] - f[0]
    val fh = f[3] - f[1]
    val vw = vp[2] - vp[0]
    val vh = vp[3] - vp[1]
    // Before the turn the frame was fh × fw fitted into the viewport.
    val old = min(vw / fh, vh / fw)
    val now = min(vw / fw, vh / fh)
    return old / now
}

private fun lerpColor(a: Color, b: Color, t: Float): Color =
    Color(
        red = a.red + (b.red - a.red) * t,
        green = a.green + (b.green - a.green) * t,
        blue = a.blue + (b.blue - a.blue) * t,
        alpha = a.alpha + (b.alpha - a.alpha) * t,
    )

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEdgeGrip(
    color: Color,
    x: Float,
    y: Float,
    len: Float,
    thick: Float,
    horizontal: Boolean,
    alpha: Float,
) {
    val size = if (horizontal) Size(len, thick) else Size(thick, len)
    drawRoundRect(
        color,
        topLeft = Offset(x - size.width / 2f, y - size.height / 2f),
        size = size,
        cornerRadius = CornerRadius(thick / 2f),
        alpha = alpha,
    )
}

private fun zoomBy(session: EditorSession, zoom: Float): Boolean {
    val box = session.readBox(CropBox())
    session.beginManipulation()
    CropMath.pinch(
        box,
        session.straighten,
        session.baseW,
        session.baseH,
        1f,
        zoom,
        0f,
        0f,
        0f,
        0f,
        maxK = Float.MAX_VALUE,
    )
    session.writeBox(box)
    session.endManipulation()
    return true
}

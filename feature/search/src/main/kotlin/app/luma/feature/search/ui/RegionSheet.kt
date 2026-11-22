package app.luma.feature.search.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.NormBox
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.data.PreviewLookup
import app.luma.feature.search.data.PreviewRef
import app.luma.feature.search.state.RegionHandle
import app.luma.feature.search.state.RegionMath
import app.luma.feature.search.state.SearchController
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * "Search inside this photo": a non-destructive region editor over the current image query.
 *
 * The photo is fitted once to a fixed stage and never zooms, scales or re-measures while the finger
 * moves. Dragging on empty space draws a loose region; the release pads that bounding shape, gives
 * it a usable minimum and snaps it to the image (the one settle moment). An existing region can be
 * moved by dragging inside it and resized from any corner or edge. Clear, whole photo and apply are
 * always visible buttons, so the gesture is never the only way to finish.
 */
@Composable
internal fun RegionSheet(
    controller: SearchController,
    thumbnails: ThumbnailPipeline,
    previews: PreviewLookup?,
) {
    val image = controller.image
    if (image == null) return
    val mediaId = image.mediaId
    var ref by remember(mediaId) { mutableStateOf<PreviewRef?>(null) }
    var loading by remember(mediaId) { mutableStateOf(true) }
    LaunchedEffect(mediaId, previews, controller.regionOpen) {
        if (!controller.regionOpen) return@LaunchedEffect
        loading = true
        ref = previews?.resolve(mediaId)
        loading = false
    }
    LumaBottomSheet(
        visible = controller.regionOpen,
        onDismissRequest = { controller.regionOpen = false },
        title = stringResource(R.string.search_region_title),
        scrollableBody = false,
    ) {
        val current = ref
        if (current == null) {
            RegionUnavailable(loading) { controller.regionOpen = false }
        } else {
            RegionEditor(current, image.region, thumbnails) { region ->
                controller.setImageRegion(region)
            }
        }
    }
}

@Composable
private fun RegionUnavailable(loading: Boolean, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
        LumaText(
            if (loading) stringResource(R.string.search_region_opening)
            else stringResource(R.string.search_region_unavailable_title),
            style = LumaTheme.typography.headline,
            color = LumaTheme.colors.content,
        )
        Spacer(Modifier.height(10.dp))
        if (!loading)
            LumaText(
                stringResource(R.string.search_region_unavailable_body),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
        Spacer(Modifier.height(24.dp))
        LumaButton(
            stringResource(R.string.search_region_close),
            onClick = onClose,
            style = LumaButtonStyle.Secondary,
            size = LumaButtonSize.Compact,
        )
    }
}

@Composable
private fun RegionEditor(
    ref: PreviewRef,
    initial: NormBox?,
    thumbnails: ThumbnailPipeline,
    onApply: (NormBox?) -> Unit,
) {
    val draft = remember(ref.id, initial) { RegionDraft(initial) }
    var hasRegion by remember(ref.id, initial) { mutableStateOf(initial != null) }
    val settle = remember { SettleMotion() }
    val from = remember { FloatArray(4) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val haptics = LumaTheme.haptics
    val reduced = LumaTheme.motion.reduced
    val colors = LumaTheme.colors
    val aspect = displayAspect(ref)
    val selectedText = stringResource(R.string.search_region_selected)
    val emptyText = stringResource(R.string.search_region_none)
    val description = stringResource(R.string.search_region_stage)

    fun settleTo(raw: NormBox, fitted: NormBox) {
        draft.set(fitted)
        settle.launch(scope) {
            if (reduced) {
                settle.value = 1f
            } else {
                from[0] = raw.left
                from[1] = raw.top
                from[2] = raw.right
                from[3] = raw.bottom
                settle.value = 0f
                animate(0f, 1f, animationSpec = LumaSprings.glide) { v, _ -> settle.value = v }
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
        val scroll = rememberScrollState()
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(scroll).lumaScrollIndicator(scroll)
        ) {
            LumaText(
                stringResource(R.string.search_region_body),
                style = LumaTheme.typography.body,
                color = colors.contentSecondary,
            )
            Spacer(Modifier.height(14.dp))
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val maxHeight = 400.dp
                val stageWidth =
                    if (maxWidth / aspect <= maxHeight) maxWidth else maxHeight * aspect
                val stageHeight = stageWidth / aspect
                Box(
                    Modifier.width(stageWidth).height(stageHeight).semantics {
                        contentDescription = description
                        stateDescription = if (hasRegion) selectedText else emptyText
                    }
                ) {
                    val painter = remember { ThumbnailPainter() }
                    val px = with(LocalDensity.current) { stageWidth.roundToPx() }
                    LumaImage(
                        painter = painter,
                        modifier =
                            Modifier.fillMaxSize()
                                .thumbnail(
                                    pipeline = thumbnails,
                                    painter = painter,
                                    mediaId = ref.id.value,
                                    revision = ref.revision,
                                    rotationDegrees = 0,
                                    uri = ref.uri,
                                    sizePx = px,
                                ),
                        shape = LumaTheme.shapes.card,
                        contentScale = ContentScale.FillBounds,
                    )
                    Canvas(
                        Modifier.fillMaxSize().pointerInput(ref.id) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                var lastX = down.position.x / w
                                var lastY = down.position.y / h
                                val startX = lastX
                                val startY = lastY
                                var handle =
                                    if (hasRegion) {
                                        RegionMath.handleAt(draft.box(), lastX, lastY)
                                    } else RegionHandle.None
                                if (handle == RegionHandle.None) {
                                    draft.set(NormBox(startX, startY, startX, startY))
                                }
                                settle.stop()
                                settle.value = 1f
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change =
                                        event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    val x = change.position.x / w
                                    val y = change.position.y / h
                                    when (handle) {
                                        RegionHandle.Inside ->
                                            draft.set(
                                                RegionMath.move(draft.box(), x - lastX, y - lastY)
                                            )
                                        RegionHandle.None ->
                                            draft.set(
                                                NormBox(
                                                    minOf(startX, x),
                                                    minOf(startY, y),
                                                    maxOf(startX, x),
                                                    maxOf(startY, y),
                                                )
                                            )
                                        else ->
                                            draft.set(
                                                RegionMath.resize(
                                                    draft.box(),
                                                    handle,
                                                    x - lastX,
                                                    y - lastY,
                                                )
                                            )
                                    }
                                    lastX = x
                                    lastY = y
                                    change.consume()
                                }
                                val raw = draft.box()
                                val fitted =
                                    if (RegionMath.isUsable(raw))
                                        RegionMath.fit(
                                            raw.left,
                                            raw.top,
                                            raw.right,
                                            raw.bottom,
                                        )
                                    else null
                                if (fitted == null) {
                                    draft.clear()
                                    hasRegion = false
                                } else {
                                    settleTo(raw, fitted)
                                    hasRegion = true
                                    haptics.perform(view, LumaHapticEvent.Confirm)
                                }
                            }
                        }
                    ) {
                        val t = settle.value
                        val target = draft
                        val l = if (t >= 1f) target.left else from[0] + (target.left - from[0]) * t
                        val top = if (t >= 1f) target.top else from[1] + (target.top - from[1]) * t
                        val r =
                            if (t >= 1f) target.right else from[2] + (target.right - from[2]) * t
                        val b =
                            if (t >= 1f) target.bottom else from[3] + (target.bottom - from[3]) * t
                        if (target.right <= target.left || target.bottom <= target.top)
                            return@Canvas
                        val left = l * size.width
                        val topPx = top * size.height
                        val right = r * size.width
                        val bottom = b * size.height
                        val scrim = colors.scrim.copy(alpha = 0.42f)
                        drawRect(scrim, Offset.Zero, Size(size.width, topPx))
                        drawRect(scrim, Offset(0f, bottom), Size(size.width, size.height - bottom))
                        drawRect(scrim, Offset(0f, topPx), Size(left, bottom - topPx))
                        drawRect(
                            scrim,
                            Offset(right, topPx),
                            Size(size.width - right, bottom - topPx),
                        )
                        val radius = 12.dp.toPx()
                        drawRoundRect(
                            colors.accent,
                            topLeft = Offset(left, topPx),
                            size = Size(right - left, bottom - topPx),
                            cornerRadius = CornerRadius(radius),
                            style = Stroke(2.dp.toPx()),
                        )
                        if (hasRegion) {
                            val handleRadius = 5.dp.toPx()
                            val ring = 1.5.dp.toPx()
                            val cx = (left + right) / 2f
                            val cy = (topPx + bottom) / 2f
                            val points =
                                arrayOf(
                                    Offset(left, topPx),
                                    Offset(right, topPx),
                                    Offset(right, bottom),
                                    Offset(left, bottom),
                                )
                            for (p in points) {
                                drawCircle(colors.surfaceRaised, handleRadius + ring, p)
                                drawCircle(
                                    colors.accent,
                                    handleRadius + ring,
                                    p,
                                    style = Stroke(ring),
                                )
                                drawCircle(colors.accent, handleRadius * 0.55f, p)
                            }
                            // Edge grips: smaller than the corners, so the hierarchy is legible.
                            val edge = 3.dp.toPx()
                            for (p in
                                arrayOf(
                                    Offset(cx, topPx),
                                    Offset(right, cy),
                                    Offset(cx, bottom),
                                    Offset(left, cy),
                                )) {
                                drawCircle(colors.surfaceRaised, edge + ring, p)
                                drawCircle(colors.accent, edge + ring, p, style = Stroke(ring))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LumaText(
                    if (hasRegion) stringResource(R.string.search_region_selected)
                    else stringResource(R.string.search_region_none),
                    style = LumaTheme.typography.caption,
                    color = colors.contentSecondary,
                    modifier = Modifier.weight(1f),
                )
                if (hasRegion)
                    LumaButton(
                        stringResource(R.string.search_region_clear),
                        onClick = {
                            draft.clear()
                            settle.stop()
                            settle.value = 1f
                            hasRegion = false
                        },
                        style = LumaButtonStyle.Text,
                        size = LumaButtonSize.Compact,
                    )
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LumaButton(
                stringResource(R.string.search_region_whole),
                onClick = { onApply(null) },
                style = LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
                modifier = Modifier.weight(1f),
            )
            LumaButton(
                if (hasRegion) stringResource(R.string.search_region_use)
                else stringResource(R.string.search_region_use_whole),
                onClick = { onApply(if (hasRegion) draft.box() else null) },
                size = LumaButtonSize.Compact,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** Exact stage aspect for the displayed image; portrait when the source did not report a size. */
private fun displayAspect(ref: PreviewRef): Float {
    val w = ref.widthPx
    val h = ref.heightPx
    if (w <= 0 || h <= 0) return 0.75f
    val swaps = ((ref.orientationDegrees % 360 + 360) % 360).let { it == 90 || it == 270 }
    val displayW = if (swaps) h else w
    val displayH = if (swaps) w else h
    return (displayW.toFloat() / displayH.toFloat()).coerceIn(0.35f, 3.2f)
}

/**
 * Editing coordinates in normalized image space. The four fields are snapshot state read only in
 * the draw lambda, so a finger moving updates the overlay and never recomposes the sheet, buttons
 * or the photo.
 */
@Stable
private class RegionDraft(initial: NormBox?) {
    var left by mutableFloatStateOf(initial?.left ?: 0f)
    var top by mutableFloatStateOf(initial?.top ?: 0f)
    var right by mutableFloatStateOf(initial?.right ?: 0f)
    var bottom by mutableFloatStateOf(initial?.bottom ?: 0f)

    fun box(): NormBox = NormBox(left, top, right, bottom)

    fun set(box: NormBox) {
        left = box.left
        top = box.top
        right = box.right
        bottom = box.bottom
    }

    fun clear() {
        left = 0f
        top = 0f
        right = 0f
        bottom = 0f
    }
}

/** The one settle animation, cancellable synchronously from a gesture callback. */
@Stable
private class SettleMotion {
    var value by mutableFloatStateOf(1f)
    private var job: Job? = null

    fun stop() {
        job?.cancel()
        job = null
    }

    fun launch(scope: kotlinx.coroutines.CoroutineScope, block: suspend () -> Unit) {
        stop()
        job = scope.launch { block() }
    }
}

package app.luma.feature.viewer.cutout

import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.common.Outcome
import app.luma.core.data.api.CollectionsRepository
import app.luma.core.model.CollectionId
import app.luma.core.model.CollectionKind
import app.luma.core.model.MediaItem
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaPalette
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.R
import app.luma.feature.viewer.zoom.ViewerZoomState
import kotlin.math.max
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * The quiet contour of a landed subject, drawn inside the photo box so it inherits fit, zoom, pan,
 * orientation and the dismiss transform for free. One Path is built per size change only; the draw
 * never allocates. A soft under-stroke and a crisp bronze line read as a pencil outline, never
 * marching ants (there is no repeating dash and no loop).
 *
 * [fadeInMillis] is the Ready arrival (120 ms in the viewer). [reveal] is the press's bottom-up
 * edge: the line is clipped to it, so it can never appear above the air that uncovered it.
 */
@Composable
fun CutoutContour(
    cutout: Cutout,
    zoom: ViewerZoomState?,
    fadeInMillis: Int = 0,
    pulse: () -> Float = { 1f },
    /**
     * 0..1 from the bottom of the photo. The outline is revealed upward with the press, so it
     * arrives with the subject instead of appearing whole after a wait. 1 means fully drawn.
     */
    reveal: () -> Float = { 1f },
    modifier: Modifier = Modifier,
) {
    val colors = LumaTheme.colors
    val path = remember { android.graphics.Path() }
    val built = remember(cutout) { FloatArray(2) }
    val haloPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeJoin = android.graphics.Paint.Join.ROUND
            strokeCap = android.graphics.Paint.Cap.ROUND
            maskFilter = BlurMaskFilter(1f, BlurMaskFilter.Blur.NORMAL)
        }
    }
    val inkPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeJoin = android.graphics.Paint.Join.ROUND
            strokeCap = android.graphics.Paint.Cap.ROUND
        }
    }
    val haloColor = remember(colors) { colors.canvas.toArgb() }
    val inkColor = remember(colors) { colors.accent.toArgb() }
    val contourLabel = stringResource(R.string.cutout_contour)
    val stateLabel = stringResource(R.string.cutout_selected)
    val appear = remember { Animatable(if (fadeInMillis > 0) 0f else 1f) }
    LaunchedEffect(cutout, fadeInMillis) {
        if (fadeInMillis > 0) {
            appear.snapTo(0f)
            appear.animateTo(1f, tween(durationMillis = fadeInMillis))
        } else {
            appear.snapTo(1f)
        }
    }
    Canvas(
        modifier.fillMaxSize().semantics {
            contentDescription = contourLabel
            stateDescription = stateLabel
        }
    ) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        if (built[0] != size.width || built[1] != size.height) {
            path.reset()
            val c = cutout.contour
            if (c.size >= 4) {
                path.moveTo(c[0] * size.width, c[1] * size.height)
                var i = 2
                while (i + 1 < c.size) {
                    path.lineTo(c[i] * size.width, c[i + 1] * size.height)
                    i += 2
                }
                path.close()
            }
            built[0] = size.width
            built[1] = size.height
        }
        if (cutout.contour.size < 4) return@Canvas
        val scale = max(0.35f, zoom?.scale ?: 1f)
        // The press reveal and the 120 ms Ready fade are the same bottom-up arrival: the edge is
        // never allowed to appear above the air that uncovered it.
        val fade = minOf(appear.value, reveal())
        if (fade <= 0f) return@Canvas
        clipRect(top = size.height * (1f - fade)) {
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                val progress = pulse()
                val bloom = 4f * progress * (1f - progress)
                if (bloom > 0f) {
                    haloPaint.color = android.graphics.Color.WHITE
                    haloPaint.alpha = (80 * bloom * fade).toInt()
                    haloPaint.strokeWidth = (4f + 6f * bloom) * density / scale
                    native.drawPath(path, haloPaint)
                }
                haloPaint.color = haloColor
                haloPaint.alpha = (120 * fade).toInt()
                haloPaint.strokeWidth = 5f / scale
                inkPaint.color = inkColor
                inkPaint.alpha = (225 * fade).toInt()
                inkPaint.strokeWidth = (1.2f + bloom) * density / scale
                native.drawPath(path, haloPaint)
                native.drawPath(path, inkPaint)
            }
        }
    }
}

/**
 * The press reveal's air: a low warm veil over the part of the photo the press has uncovered, with
 * a feathered leading edge that travels upward with [reveal]. It is drawn in the photo box, below
 * the contour, and it never intercepts a touch. Eight feather bands instead of a per-frame shader:
 * the draw allocates nothing.
 */
@Composable
fun CutoutRevealVeil(reveal: () -> Float, veil: () -> Float, modifier: Modifier = Modifier) {
    val color = LumaTheme.colors.content
    Canvas(modifier) {
        val p = reveal().coerceIn(0f, 1f)
        val a = veil().coerceIn(0f, 1f)
        if (p <= 0f || a <= 0f) return@Canvas
        val top = size.height * (1f - p)
        val feather = 56.dp.toPx().coerceAtMost(size.height - top)
        val steps = 8
        for (i in 0 until steps) {
            val t = i.toFloat() / steps
            drawRect(
                color = color.copy(alpha = (0.07f * a * t).coerceIn(0f, 1f)),
                topLeft = androidx.compose.ui.geometry.Offset(0f, top + feather * t),
                size =
                    androidx.compose.ui.geometry.Size(
                        size.width,
                        (feather / steps + 1f).coerceAtMost(size.height - top),
                    ),
            )
        }
        val solidTop = top + feather
        if (solidTop < size.height) {
            drawRect(
                color = color.copy(alpha = (0.07f * a).coerceIn(0f, 1f)),
                topLeft = androidx.compose.ui.geometry.Offset(0f, solidTop),
                size = androidx.compose.ui.geometry.Size(size.width, size.height - solidTop),
            )
        }
    }
}

/**
 * The hint: three path strokes around the automatic mask's own contour. One pass, 1,300 ms, no
 * loop, no travel, no dash, no scale. The whole choreography is one progress value read in draw.
 *
 * - Bloom: 9 dp Parchment100 at 16 %, 3 dp blur, in over 240 ms.
 * - Separation: 4.5 dp Parchment100 at 26 %, 1.2 dp blur, with the bloom.
 * - Core: 1.5 dp Bronze300 at 88 %, in 80 ms later over 200 ms.
 * - Hold 640 ms; core leaves over 420 ms, bloom 40 ms after it. 1,300 ms total.
 *
 * A touch exits in 90 ms; a press inside the contour cross-fades to the static `Ready` edge in 120
 * ms. Reduced motion is the core alone at 70 %, 120 ms in/out, 1,600 ms hold.
 *
 * No clickable, no semantics, no pointer input: a Canvas cannot consume a touch, and a tap still
 * means what it meant before.
 */
@Composable
fun CutoutHintGlow(
    contour: FloatArray,
    pass: Long,
    visible: Boolean,
    crossFade: Boolean,
    zoom: ViewerZoomState?,
    reducedMotion: Boolean,
    onPassComplete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (contour.size < 4) return
    val density = androidx.compose.ui.platform.LocalDensity.current
    val d = density.density
    val colors = LumaTheme.colors
    val pearl = colors.content.luminance() < 0.5f
    val bloomColor =
        remember(pearl, colors) {
            (if (pearl) colors.canvas else LumaPalette.Parchment100).toArgb()
        }
    val coreColor =
        remember(pearl, colors) { (if (pearl) colors.accent else LumaPalette.Bronze300).toArgb() }

    val progress = remember { Animatable(0f) }
    val path = remember { android.graphics.Path() }
    val built = remember { FloatArray(2) }
    val bloomPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeJoin = android.graphics.Paint.Join.ROUND
            strokeCap = android.graphics.Paint.Cap.ROUND
        }
    }
    val corePaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeJoin = android.graphics.Paint.Join.ROUND
            strokeCap = android.graphics.Paint.Cap.ROUND
        }
    }
    val total = if (reducedMotion) REDUCED_TOTAL_MS else TOTAL_MS
    val easeIn = remember { CubicBezierEasing(0.2f, 0f, 0f, 1f) }
    val easeOut = remember { CubicBezierEasing(0.4f, 0f, 1f, 1f) }
    val complete by rememberUpdatedState(onPassComplete)

    LaunchedEffect(pass, visible, crossFade) {
        if (!visible) return@LaunchedEffect
        if (crossFade) {
            // The press landed inside: the light becomes the edge of the thing being held.
            progress.animateTo(0f, tween(durationMillis = CROSS_FADE_MS, easing = easeOut))
            complete()
            return@LaunchedEffect
        }
        progress.snapTo(0f)
        progress.animateTo(1f, tween(durationMillis = total.toInt(), easing = LinearEasing))
        complete()
    }
    // A touch, a page change or a viewer close while the pass is up: 90 ms, bloom first.
    LaunchedEffect(visible) {
        if (visible) return@LaunchedEffect
        if (progress.value > 0f) {
            progress.animateTo(0f, tween(durationMillis = EXIT_QUICK_MS, easing = easeOut))
        }
    }

    Canvas(modifier.fillMaxSize()) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        if (built[0] != size.width || built[1] != size.height) {
            path.reset()
            path.moveTo(contour[0] * size.width, contour[1] * size.height)
            var i = 2
            while (i + 1 < contour.size) {
                path.lineTo(contour[i] * size.width, contour[i + 1] * size.height)
                i += 2
            }
            path.close()
            built[0] = size.width
            built[1] = size.height
        }
        val t = progress.value * total
        val scale = max(0.35f, zoom?.scale ?: 1f)
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            if (reducedMotion) {
                corePaint.color = coreColor
                corePaint.strokeWidth = 1.5f * d / scale
                corePaint.alpha =
                    (0.70f * coreEnvelope(t, total, easeIn, easeOut) * 255).toInt().coerceIn(0, 255)
                native.drawPath(path, corePaint)
                return@drawIntoCanvas
            }
            val bloom = bloomEnvelope(t, easeIn, easeOut)
            if (bloom > 0f) {
                bloomPaint.color = bloomColor
                bloomPaint.strokeWidth = 9f * d / scale
                bloomPaint.maskFilter =
                    BlurMaskFilter((3.0f * d).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
                bloomPaint.alpha = (0.16f * bloom * 255).toInt().coerceIn(0, 255)
                native.drawPath(path, bloomPaint)

                bloomPaint.strokeWidth = 4.5f * d / scale
                bloomPaint.maskFilter =
                    BlurMaskFilter((1.2f * d).coerceAtLeast(0.5f), BlurMaskFilter.Blur.NORMAL)
                bloomPaint.alpha = (0.26f * bloom * 255).toInt().coerceIn(0, 255)
                native.drawPath(path, bloomPaint)
            }
            val core = coreEnvelope(t, total, easeIn, easeOut)
            if (core > 0f) {
                corePaint.color = coreColor
                corePaint.strokeWidth = 1.5f * d / scale
                corePaint.alpha = (0.88f * core * 255).toInt().coerceIn(0, 255)
                native.drawPath(path, corePaint)
            }
        }
    }
}

/** Light arrives first and leaves last; the line resolves 80 ms later and leaves 40 ms earlier. */
private fun bloomEnvelope(t: Float, easeIn: CubicBezierEasing, easeOut: CubicBezierEasing): Float =
    when {
        t <= BLOOM_IN_MS -> easeIn.transform((t / BLOOM_IN_MS).coerceIn(0f, 1f))
        t <= BLOOM_OUT_START_MS -> 1f
        t <= TOTAL_MS ->
            1f -
                easeOut.transform(
                    ((t - BLOOM_OUT_START_MS) / (TOTAL_MS - BLOOM_OUT_START_MS)).coerceIn(0f, 1f)
                )
        else -> 0f
    }

private fun coreEnvelope(
    t: Float,
    total: Float,
    easeIn: CubicBezierEasing,
    easeOut: CubicBezierEasing,
): Float =
    when {
        total == REDUCED_TOTAL_MS ->
            when {
                t <= REDUCED_FADE_MS -> easeIn.transform((t / REDUCED_FADE_MS).coerceIn(0f, 1f))
                t <= REDUCED_HOLD_END_MS -> 1f
                t <= REDUCED_TOTAL_MS ->
                    1f -
                        easeOut.transform(
                            ((t - REDUCED_HOLD_END_MS) / REDUCED_FADE_MS).coerceIn(0f, 1f)
                        )
                else -> 0f
            }
        t < CORE_IN_START_MS -> 0f
        t <= CORE_IN_END_MS ->
            easeIn.transform(
                ((t - CORE_IN_START_MS) / (CORE_IN_END_MS - CORE_IN_START_MS)).coerceIn(0f, 1f)
            )
        t <= CORE_OUT_START_MS -> 1f
        t <= TOTAL_MS ->
            1f -
                easeOut.transform(
                    ((t - CORE_OUT_START_MS) / (TOTAL_MS - CORE_OUT_START_MS)).coerceIn(0f, 1f)
                )
        else -> 0f
    }

private const val TOTAL_MS = 1_300f
private const val BLOOM_IN_MS = 240f
private const val BLOOM_OUT_START_MS = 920f
private const val CORE_IN_START_MS = 80f
private const val CORE_IN_END_MS = 280f
private const val CORE_OUT_START_MS = 880f
private const val EXIT_QUICK_MS = 90
private const val CROSS_FADE_MS = 120
private const val REDUCED_TOTAL_MS = 1_840f
private const val REDUCED_FADE_MS = 120f
private const val REDUCED_HOLD_END_MS = 1_720f

/**
 * The subject's action card. It appears after the reveal completes and is anchored to the subject
 * by the caller (not to a screen edge), so the two verbs sit where the held thing is. The primary
 * pair is exactly **Copy photo** and **Copy sticker**; the rest of the cutout's verbs stay one
 * disclosure away rather than competing for the same line.
 *
 * [CutoutPhase.Working] draws nothing: the photo's own bottom-up reveal is the wait. A
 * [CutoutPhase.Waiting] line is a calm "not now", never an error and never a spinner.
 */
@Composable
fun CutoutActionBar(
    ui: CutoutUi,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onCopyPhoto: () -> Unit,
    onCopySticker: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onCollection: () -> Unit,
    onEdit: () -> Unit,
    onCancel: () -> Unit,
    /** Opens Settings › Models over this photo, for the one failure that has a way out. */
    onOpenModels: () -> Unit,
    modifier: Modifier = Modifier,
    busy: () -> Boolean = { false },
) {
    val processingAction = busy()
    val colors = LumaTheme.colors
    val shape = RoundedCornerShape(24.dp)
    when (ui.phase) {
        CutoutPhase.Idle -> Unit
        CutoutPhase.Working -> {
            Row(
                modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LumaText(
                    stringResource(R.string.cutout_preparing),
                    color = colors.contentSecondary,
                    style = LumaTheme.typography.caption,
                )
                Spacer(Modifier.width(12.dp))
                LumaLinkButton(stringResource(R.string.cutout_cancel), onClick = onCancel)
            }
        }
        CutoutPhase.Waiting -> {
            val text =
                stringResource(
                    when (ui.availability) {
                        is app.luma.core.data.ml.CutoutAvailability.BatteryLow ->
                            R.string.cutout_wait_battery_low
                        app.luma.core.data.ml.CutoutAvailability.TooWarm ->
                            R.string.cutout_wait_too_warm
                        else -> R.string.cutout_wait_busy
                    }
                )
            Row(
                modifier
                    .clip(shape)
                    .background(colors.surfaceOverlay)
                    .border(1.dp, colors.divider, shape)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LumaText(
                    text,
                    color = colors.contentSecondary,
                    style = LumaTheme.typography.caption,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
        CutoutPhase.Ready -> {
            val actions = stringResource(R.string.cutout_actions)
            val processing = stringResource(R.string.cutout_preparing)
            Column(
                modifier
                    .clip(shape)
                    .background(colors.surfaceOverlay)
                    .border(1.dp, colors.divider, shape)
                    .padding(4.dp)
                    .semantics {
                        contentDescription = actions
                        if (processingAction) stateDescription = processing
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Action(
                        icon = LumaIcons.Image,
                        label = stringResource(R.string.cutout_copy_photo),
                        onClick = onCopyPhoto,
                        enabled = !processingAction,
                        minWidth = 104.dp,
                    )
                    Action(
                        icon = LumaIcons.Copy,
                        label = stringResource(R.string.cutout_copy_sticker),
                        onClick = onCopySticker,
                        enabled = !processingAction,
                        minWidth = 104.dp,
                    )
                    MoreAction(
                        expanded = expanded,
                        onClick = onToggleExpanded,
                        enabled = !processingAction,
                    )
                }
                if (expanded) {
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Action(
                            icon = LumaIcons.Share,
                            label = stringResource(R.string.cutout_share),
                            onClick = onShare,
                            enabled = !processingAction,
                            minWidth = 68.dp,
                        )
                        Action(
                            icon = LumaIcons.Download,
                            label = stringResource(R.string.cutout_save),
                            onClick = onSave,
                            enabled = !processingAction,
                            minWidth = 68.dp,
                        )
                        Action(
                            icon = LumaIcons.Collection,
                            label = stringResource(R.string.cutout_collection),
                            onClick = onCollection,
                            enabled = !processingAction,
                            minWidth = 68.dp,
                        )
                        Action(
                            icon = LumaIcons.Pencil,
                            label = stringResource(R.string.cutout_edit),
                            onClick = onEdit,
                            enabled = !processingAction,
                            minWidth = 68.dp,
                        )
                    }
                }
            }
        }
        CutoutPhase.Failed -> {
            val message =
                stringResource(
                    when (ui.failure) {
                        app.luma.core.data.ml.SubjectCutoutFailure.ModelMissing ->
                            R.string.cutout_model_missing
                        app.luma.core.data.ml.SubjectCutoutFailure.RuntimeUnavailable ->
                            R.string.cutout_runtime_unavailable
                        app.luma.core.data.ml.SubjectCutoutFailure.TooLarge ->
                            R.string.cutout_too_large
                        app.luma.core.data.ml.SubjectCutoutFailure.Video -> R.string.cutout_video
                        app.luma.core.data.ml.SubjectCutoutFailure.OutOfScope ->
                            R.string.cutout_out_of_scope
                        app.luma.core.data.ml.SubjectCutoutFailure.Cancelled ->
                            R.string.cutout_cancelled
                        app.luma.core.data.ml.SubjectCutoutFailure.NoSubject ->
                            R.string.cutout_no_subject
                        else -> R.string.cutout_failed
                    }
                )
            Row(
                modifier
                    .clip(shape)
                    .background(colors.surfaceOverlay)
                    .border(1.dp, colors.divider, shape)
                    .clickable(role = Role.Button, onClick = onCancel)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LumaIcon(LumaIcons.Info, null, tint = colors.contentSecondary, size = 16.dp)
                Spacer(Modifier.width(10.dp))
                LumaText(
                    message,
                    color = colors.content,
                    style = LumaTheme.typography.caption,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // The one refusal with a way out gets the way out, right here: "Set up" opens
                // Settings › Models without leaving the photo.
                if (ui.failure == app.luma.core.data.ml.SubjectCutoutFailure.ModelMissing) {
                    Spacer(Modifier.width(12.dp))
                    LumaLinkButton(
                        stringResource(R.string.cutout_set_up),
                        onClick = onOpenModels,
                    )
                }
            }
        }
    }
}

@Composable
private fun Action(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    minWidth: androidx.compose.ui.unit.Dp = 74.dp,
    enabled: Boolean = true,
) {
    val colors = LumaTheme.colors
    Column(
        Modifier.widthIn(min = minWidth)
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(20.dp))
            .graphicsLayer { alpha = if (enabled) 1f else 0.48f }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LumaIcon(icon, null, tint = colors.content, size = 20.dp)
        Spacer(Modifier.height(2.dp))
        LumaText(
            label,
            color = colors.content,
            style = LumaTheme.typography.caption,
            maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun MoreAction(expanded: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    val colors = LumaTheme.colors
    val label = stringResource(R.string.cutout_more_actions)
    Box(
        Modifier.size(48.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .graphicsLayer { alpha = if (enabled) 1f else 0.48f }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        LumaIcon(
            if (expanded) LumaIcons.ChevronUp else LumaIcons.ChevronDown,
            null,
            tint = colors.contentSecondary,
            size = 20.dp,
        )
    }
}

/**
 * A small, complete "Add to collection" sheet for a staged cutout. Lists manual collections (live
 * queries cannot take members) and creates a new one when the name is not blank.
 */
@Composable
fun CutoutCollectionSheet(
    visible: Boolean,
    item: MediaItem,
    collections: CollectionsRepository?,
    onDismiss: () -> Unit,
    onAdded: (String) -> Unit,
    onFailed: () -> Unit,
) {
    if (collections == null) return
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val list by
        remember(visible, collections) {
                if (visible) collections.observeCollections()
                else flowOf(emptyList<app.luma.core.model.MediaCollection>())
            }
            .collectAsStateWithLifecycle(emptyList())
    var name by remember(visible) { androidx.compose.runtime.mutableStateOf("") }
    var busy by remember(visible) { androidx.compose.runtime.mutableStateOf(false) }
    val manual = remember(list) { list.filter { it.kind == CollectionKind.Manual } }

    fun addTo(id: CollectionId, label: String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                when (collections.add(id, listOf(item.id))) {
                    is Outcome.Success -> {
                        onAdded(label)
                        onDismiss()
                    }
                    is Outcome.Failure -> onFailed()
                }
            } finally {
                busy = false
            }
        }
    }

    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.cutout_collection_title),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            LumaTextField(
                value = name,
                onValueChange = { name = it.take(60) },
                label = stringResource(R.string.cutout_collection_name),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            LumaButton(
                text = stringResource(R.string.cutout_collection_add),
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isEmpty() || busy) return@LumaButton
                    busy = true
                    scope.launch {
                        try {
                            when (val r = collections.createManual(trimmed, listOf(item.id))) {
                                is Outcome.Success -> {
                                    onAdded(trimmed)
                                    onDismiss()
                                }
                                is Outcome.Failure -> onFailed()
                            }
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = name.isNotBlank() && !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            if (manual.isEmpty()) {
                LumaText(
                    stringResource(R.string.cutout_collection_empty),
                    color = LumaTheme.colors.contentSecondary,
                    style = LumaTheme.typography.caption,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                manual.forEach { c ->
                    LumaListRow(
                        title = c.name,
                        supporting = null,
                        leading = { LumaIcon(LumaIcons.Collection, null, size = 20.dp) },
                        enabled = !busy,
                        onClick = { addTo(c.id, c.name) },
                    )
                }
            }
        }
    }
}

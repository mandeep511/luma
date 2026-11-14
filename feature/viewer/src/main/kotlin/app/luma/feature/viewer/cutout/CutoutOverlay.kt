package app.luma.feature.viewer.cutout

import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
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
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.R
import app.luma.feature.viewer.zoom.ViewerZoomState
import kotlin.math.max
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * The quiet contour of a landed subject, drawn inside the photo box so it inherits fit, zoom, pan,
 * orientation and the dismiss transform for free. One Path is built per size change only; the draw
 * never allocates. A soft 1px-blurred under-stroke and a crisp bronze line read as a pencil
 * outline, never marching ants (there is no repeating dash and no loop).
 */
@Composable
fun CutoutContour(
    cutout: Cutout,
    zoom: ViewerZoomState?,
    suggestion: Boolean,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LumaTheme.colors
    val path = remember { android.graphics.Path() }
    val sweepPath = remember { android.graphics.Path() }
    val built = remember { FloatArray(2) }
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
    val measure = remember { android.graphics.PathMeasure() }
    val contourLabel = stringResource(R.string.cutout_contour)
    val stateLabel =
        stringResource(if (suggestion) R.string.cutout_suggested else R.string.cutout_selected)
    val sweep = remember(cutout) { Animatable(if (suggestion && !reducedMotion) 0f else 1f) }
    LaunchedEffect(cutout, suggestion) {
        if (suggestion && !reducedMotion) {
            sweep.snapTo(0f)
            sweep.animateTo(1f, tween(durationMillis = 900))
        } else {
            sweep.snapTo(1f)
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
        val progress = sweep.value
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            haloPaint.color = haloColor
            haloPaint.alpha = 120
            haloPaint.strokeWidth = 5f / scale
            inkPaint.color = inkColor
            inkPaint.alpha = if (suggestion) 150 else 225
            inkPaint.strokeWidth = 1.6f / scale
            if (progress < 1f) {
                // One sweep along the outline for the suggestion path only.
                measure.setPath(path, false)
                val len = measure.length
                if (len > 0f) {
                    sweepPath.reset()
                    measure.getSegment(0f, len * progress, sweepPath, true)
                    native.drawPath(sweepPath, haloPaint)
                    native.drawPath(sweepPath, inkPaint)
                }
            } else {
                native.drawPath(path, haloPaint)
                native.drawPath(path, inkPaint)
            }
        }
    }
}

/** The action bar. Only shown after a mask lands; the photo is not dimmed before this. */
@Composable
fun CutoutActionBar(
    ui: CutoutUi,
    item: MediaItem,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onCollection: () -> Unit,
    onEdit: () -> Unit,
    onLift: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LumaTheme.colors
    val shape = RoundedCornerShape(28.dp)
    when (ui.phase) {
        CutoutPhase.Idle -> Unit
        CutoutPhase.Working -> {
            StatusPill(
                text = stringResource(R.string.cutout_working),
                accent = true,
                modifier = modifier,
            )
        }
        CutoutPhase.Suggestion -> {
            val label = stringResource(R.string.cutout_suggested)
            Row(
                modifier
                    .clip(shape)
                    .background(colors.surfaceOverlay)
                    .border(1.dp, colors.divider, shape)
                    .clickable(role = Role.Button, onClick = onLift)
                    .semantics { contentDescription = label }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LumaIcon(LumaIcons.Sparkle, null, tint = colors.accent, size = 16.dp)
                Spacer(Modifier.width(8.dp))
                LumaText(
                    stringResource(R.string.cutout_lift),
                    color = colors.content,
                    style = LumaTheme.typography.control,
                )
            }
        }
        CutoutPhase.Ready -> {
            val scroll = rememberScrollState()
            Row(
                modifier
                    .clip(shape)
                    .background(colors.surfaceOverlay)
                    .border(1.dp, colors.divider, shape)
                    .horizontalScroll(scroll)
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Action(
                    icon = LumaIcons.Copy,
                    label = stringResource(R.string.cutout_copy),
                    onClick = onCopy,
                )
                Action(
                    icon = LumaIcons.Share,
                    label = stringResource(R.string.cutout_share),
                    onClick = onShare,
                )
                Action(
                    icon = LumaIcons.Download,
                    label = stringResource(R.string.cutout_save),
                    onClick = onSave,
                )
                Action(
                    icon = LumaIcons.Collection,
                    label = stringResource(R.string.cutout_collection),
                    onClick = onCollection,
                )
                Action(
                    icon = LumaIcons.Pencil,
                    label = stringResource(R.string.cutout_edit),
                    onClick = onEdit,
                )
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
                        app.luma.core.data.ml.SubjectCutoutFailure.Throttled ->
                            R.string.cutout_throttled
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
            }
        }
    }
}

@Composable
private fun Action(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val colors = LumaTheme.colors
    Column(
        Modifier.widthIn(min = 74.dp)
            .height(56.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LumaIcon(icon, null, tint = colors.content, size = 20.dp)
        Spacer(Modifier.height(2.dp))
        LumaText(label, color = colors.content, style = LumaTheme.typography.caption, maxLines = 1)
    }
}

@Composable
private fun StatusPill(
    text: String,
    accent: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LumaTheme.colors
    val shape = RoundedCornerShape(28.dp)
    Row(
        modifier
            .clip(shape)
            .background(colors.surfaceOverlay)
            .border(1.dp, colors.divider, shape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (accent) {
            LumaProgressRing(progress = null, size = 16.dp, strokeWidth = 1.5.dp)
            Spacer(Modifier.width(10.dp))
        }
        LumaText(text, color = colors.content, style = LumaTheme.typography.caption)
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

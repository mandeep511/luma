package app.luma.feature.viewer.text

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.luma.core.data.cutout.CutoutGeometry
import app.luma.core.model.MediaItem
import app.luma.core.model.NormBox
import app.luma.core.model.NormPoint
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.R
import app.luma.feature.viewer.zoom.ViewerZoomState
import app.luma.feature.viewer.zoom.fitRect
import kotlinx.coroutines.delay

/** What the Copy action did, so the button can say it without a snackbar over the photo. */
enum class TextCopyResult {
    Copied,
    Empty,
    Failed,
}

/**
 * How long the Copy label holds its answer. Long enough to read once at 1x, short enough that the
 * control is ready for a second copy: three 240ms carries, one shimmer period.
 */
private const val COPY_CONFIRM_MS = 1_400L

/**
 * The on-photo text overlay.
 *
 * It is a drawing layer and a bottom bar, not a gesture surface: the photo's long-press, tap,
 * pinch, pan, double-tap and drag-to-dismiss stay with the viewer page that owns them. Only the two
 * 48dp handles take pointer input, and they are positioned in a graphicsLayer so the photo can zoom
 * under a live selection without a layout pass per frame.
 *
 * Boxes are mapped through the same fit/zoom transform as the photo on every frame, so orientation,
 * pinch and pan cannot drift them. It never dims the photo and never runs OCR.
 */
@Composable
fun TextSelectionOverlay(
    ui: TextUi.Lines,
    item: MediaItem,
    zoom: ViewerZoomState?,
    viewport: Size,
    onCopy: () -> TextCopyResult,
    onSearch: () -> Unit,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onWiden: () -> Unit,
    onStepLine: (Int) -> Unit,
    onHandleDrag: (start: Boolean, point: NormPoint) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fit =
        remember(viewport, item.widthPx, item.heightPx, item.orientationDegrees) {
            fitRect(viewport, item)
        }
    val density = LocalDensity.current
    val colors = LumaTheme.colors
    val handleHalf = with(density) { 24.dp.toPx() }
    val corner = remember(density) { CornerRadius(with(density) { 3.dp.toPx() }) }
    val selectedStroke = remember(density) { Stroke(with(density) { 1.2.dp.toPx() }) }
    val haloStroke = remember(density) { Stroke(with(density) { 3.2.dp.toPx() }) }
    val lineStroke = remember(density) { Stroke(with(density) { 0.5.dp.toPx() }) }
    val handleStroke = remember(density) { Stroke(with(density) { 2.dp.toPx() }) }
    val lineRect = remember { FloatArray(4) }
    val norm = remember { FloatArray(2) }
    val copyLabel = stringResource(R.string.text_select_copy)
    val copiedLabel = stringResource(R.string.text_copied)
    val copyFailedLabel = stringResource(R.string.text_copy_failed)
    val copyEmptyLabel = stringResource(R.string.text_copy_empty)
    val searchLabel = stringResource(R.string.text_select_search)
    val closeLabel = stringResource(R.string.text_select_close)
    val a11yLabel = stringResource(R.string.text_select_a11y)
    val selectAllLabel = stringResource(R.string.text_select_select_all)
    val nextLineLabel = stringResource(R.string.text_select_next_line)
    val previousLineLabel = stringResource(R.string.text_select_previous_line)
    val widenLabel =
        stringResource(
            if (ui.selection.unit == TextUnit.Word) R.string.text_select_whole_line
            else R.string.text_select_paragraph
        )
    val unitLabel = unitLabel(ui)
    val preview =
        remember(ui.selectedText) {
            ui.selectedText
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" ")
        }
    val spans = remember(ui.lines, ui.words, ui.blocks, ui.selection) { ui.spans }

    // The confirmation lives in the control that committed the action. It changes no layout (the
    // label is one line and the button has a min width) and never covers the chosen words.
    var copyState by remember(ui.itemId, ui.revision) { mutableStateOf<TextCopyResult?>(null) }
    var copyNonce by remember { mutableStateOf(0) }
    LaunchedEffect(copyNonce) {
        if (copyNonce == 0) return@LaunchedEffect
        delay(COPY_CONFIRM_MS)
        copyState = null
    }

    fun runCopy(): TextCopyResult {
        val result = onCopy()
        copyState = result
        copyNonce++
        return result
    }

    fun rectOf(span: TextSpan?): Boolean {
        if (span == null) return false
        CutoutGeometry.screenRect(
            NormBox(span.left, span.top, span.right, span.bottom),
            fit.left,
            fit.top,
            fit.width,
            fit.height,
            zoom?.scale ?: 1f,
            zoom?.offsetX ?: 0f,
            zoom?.offsetY ?: 0f,
            lineRect,
        )
        return true
    }

    fun toNorm(x: Float, y: Float): NormPoint? =
        TextGeometry.screenToNorm(
            x,
            y,
            fit.left,
            fit.top,
            fit.width,
            fit.height,
            zoom?.scale ?: 1f,
            zoom?.offsetX ?: 0f,
            zoom?.offsetY ?: 0f,
            norm,
        )

    Box(modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize().semantics {
                // The committed text is the node's text, so TalkBack reads it as text and the same
                // Copy/Search/step actions are reachable without a long-press on a word.
                text = AnnotatedString(ui.selectedText)
                contentDescription = a11yLabel
                stateDescription = unitLabel
                customActions =
                    listOf(
                        CustomAccessibilityAction(copyLabel) {
                            runCopy()
                            true
                        },
                        CustomAccessibilityAction(searchLabel) {
                            onSearch()
                            true
                        },
                        CustomAccessibilityAction(selectAllLabel) {
                            onSelectAll()
                            true
                        },
                        CustomAccessibilityAction(widenLabel) {
                            onWiden()
                            true
                        },
                        CustomAccessibilityAction(previousLineLabel) {
                            onStepLine(-1)
                            true
                        },
                        CustomAccessibilityAction(nextLineLabel) {
                            onStepLine(1)
                            true
                        },
                        CustomAccessibilityAction(closeLabel) {
                            onClose()
                            true
                        },
                    )
            }
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas

            // Unselected text stays faint framing, never a competing highlight.
            val selectedLines = ui.selectedLines
            for (i in ui.lines.indices) {
                if (i in selectedLines) continue
                val line = ui.lines[i]
                if (!rectOf(TextSpan(i, line.left, line.top, line.right, line.bottom))) continue
                val l = lineRect[0]
                val t = lineRect[1]
                val w = (lineRect[2] - lineRect[0]).coerceAtLeast(1f)
                val h = (lineRect[3] - lineRect[1]).coerceAtLeast(1f)
                drawRoundRect(
                    color = colors.content.copy(alpha = 0.05f),
                    topLeft = Offset(l, t),
                    size = Size(w, h),
                    cornerRadius = corner,
                )
                drawRoundRect(
                    color = colors.content.copy(alpha = 0.14f),
                    topLeft = Offset(l, t),
                    size = Size(w, h),
                    cornerRadius = corner,
                    style = lineStroke,
                )
            }

            // A dark halo under a light edge (or the reverse in the pearl theme). The pair always
            // contrasts with each other, so the selection survives a white document and a night
            // sky.
            for (span in spans) {
                if (!rectOf(span)) continue
                val l = lineRect[0]
                val t = lineRect[1]
                val w = (lineRect[2] - lineRect[0]).coerceAtLeast(1f)
                val h = (lineRect[3] - lineRect[1]).coerceAtLeast(1f)
                drawRoundRect(
                    color = colors.accent.copy(alpha = 0.24f),
                    topLeft = Offset(l, t),
                    size = Size(w, h),
                    cornerRadius = corner,
                )
                drawRoundRect(
                    color = colors.canvas.copy(alpha = 0.55f),
                    topLeft = Offset(l, t),
                    size = Size(w, h),
                    cornerRadius = corner,
                    style = haloStroke,
                )
                drawRoundRect(
                    color = colors.content.copy(alpha = 0.92f),
                    topLeft = Offset(l, t),
                    size = Size(w, h),
                    cornerRadius = corner,
                    style = selectedStroke,
                )
            }

            // 48dp targets, 15dp dots: the touch area never depends on the photo's zoom.
            fun handle(cx: Float, cy: Float) {
                drawCircle(
                    colors.canvas.copy(alpha = 0.85f),
                    radius = 7.5.dp.toPx(),
                    center = Offset(cx, cy),
                )
                drawCircle(
                    colors.accent,
                    radius = 7.5.dp.toPx(),
                    center = Offset(cx, cy),
                    style = handleStroke,
                )
            }
            spans.firstOrNull()?.let {
                if (rectOf(it)) handle((lineRect[0] + lineRect[2]) / 2f, lineRect[1])
            }
            spans.lastOrNull()?.let {
                if (rectOf(it)) handle((lineRect[0] + lineRect[2]) / 2f, lineRect[3])
            }
        }

        HandleTarget(
            start = true,
            span = spans.firstOrNull(),
            fit = fit,
            zoom = zoom,
            half = handleHalf,
            onDrag = { x, y -> toNorm(x, y)?.let { onHandleDrag(true, it) } },
        )
        HandleTarget(
            start = false,
            span = spans.lastOrNull(),
            fit = fit,
            zoom = zoom,
            half = handleHalf,
            onDrag = { x, y -> toNorm(x, y)?.let { onHandleDrag(false, it) } },
        )

        // Bottom, where the cutout's actions live: one grammar for "I have something on this
        // photo".
        Column(
            Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 20.dp, start = 16.dp, end = 16.dp)
                .pointerInput(Unit) { detectTapGestures(onTap = {}) },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (preview.isNotBlank()) {
                Column(
                    Modifier.widthIn(max = 360.dp)
                        .heightIn(min = 48.dp)
                        .background(colors.surfaceOverlay, RoundedCornerShape(18.dp))
                        .border(1.dp, colors.divider, RoundedCornerShape(18.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LumaText(
                        preview,
                        color = colors.content,
                        style = LumaTheme.typography.control,
                        maxLines = 2,
                    )
                    LumaText(
                        unitLabel,
                        color = colors.contentSecondary,
                        style = LumaTheme.typography.caption,
                        maxLines = 1,
                    )
                }
            }
            Row(
                Modifier.background(colors.surfaceOverlay, RoundedCornerShape(26.dp))
                    .border(1.dp, colors.divider, RoundedCornerShape(26.dp))
                    .padding(horizontal = 4.dp, vertical = 3.dp)
                    .pointerInput(Unit) { detectTapGestures(onTap = {}) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolbarAction(
                    icon =
                        if (copyState == TextCopyResult.Copied) LumaIcons.Check else LumaIcons.Copy,
                    label =
                        when (copyState) {
                            TextCopyResult.Copied -> copiedLabel
                            TextCopyResult.Empty -> copyEmptyLabel
                            TextCopyResult.Failed -> copyFailedLabel
                            null -> copyLabel
                        },
                    live = copyState != null,
                    onClick = { runCopy() },
                )
                ToolbarAction(
                    icon = LumaIcons.Search,
                    label = searchLabel,
                    live = false,
                    onClick = onSearch,
                )
                ToolbarAction(
                    icon = LumaIcons.Close,
                    label = closeLabel,
                    live = false,
                    onClick = onClose,
                )
            }
        }
    }
}

/**
 * A 48dp grab area at one end of the selection. Its position is computed in the layer block from
 * the live transform, so a pinch moves the target without recomposing or re-laying out. Drag deltas
 * are accumulated from the last drawn centre and mapped back through the same transform.
 */
@Composable
private fun HandleTarget(
    start: Boolean,
    span: TextSpan?,
    fit: Rect,
    zoom: ViewerZoomState?,
    half: Float,
    onDrag: (Float, Float) -> Unit,
) {
    if (span == null) return
    val rect = remember { FloatArray(4) }
    val centre = remember { floatArrayOf(0f, 0f) }
    val drag by rememberUpdatedState(onDrag)
    Box(
        Modifier.size(48.dp)
            .graphicsLayer {
                CutoutGeometry.screenRect(
                    NormBox(span.left, span.top, span.right, span.bottom),
                    fit.left,
                    fit.top,
                    fit.width,
                    fit.height,
                    zoom?.scale ?: 1f,
                    zoom?.offsetX ?: 0f,
                    zoom?.offsetY ?: 0f,
                    rect,
                )
                centre[0] = (rect[0] + rect[2]) / 2f
                centre[1] = if (start) rect[1] else rect[3]
                translationX = centre[0] - half
                translationY = centre[1] - half
            }
            .pointerInput(start, fit) {
                var x = 0f
                var y = 0f
                detectDragGestures(
                    onDragStart = {
                        x = centre[0]
                        y = centre[1]
                    },
                    onDrag = { change, delta ->
                        change.consume()
                        x += delta.x
                        y += delta.y
                        drag(x, y)
                    },
                )
            }
    )
}

@Composable
private fun unitLabel(ui: TextUi.Lines): String =
    when (ui.selection.unit) {
        TextUnit.Word -> {
            val selected = ui.selectedLines
            // A legacy row inside a word selection is copied as a whole line; say "line" rather
            // than under-counting its words.
            val legacy = selected.any { ui.words.getOrNull(it)?.sourced == false }
            if (legacy) {
                val count = selected.count()
                if (count <= 1) stringResource(R.string.text_select_line_hint)
                else stringResource(R.string.text_select_lines_hint, count)
            } else {
                val count = ui.selection.wordCount(ui.words, ui.blocks)
                if (count <= 1) stringResource(R.string.text_select_word_hint)
                else stringResource(R.string.text_select_words_hint, count)
            }
        }
        TextUnit.Line -> {
            val count = ui.selectedLines.count()
            if (count <= 1) stringResource(R.string.text_select_line_hint)
            else stringResource(R.string.text_select_lines_hint, count)
        }
        TextUnit.Block -> {
            val blocks = ui.blocks.countIn(ui.selectedLines)
            if (blocks <= 1) stringResource(R.string.text_select_block_hint)
            else stringResource(R.string.text_select_blocks_hint, blocks)
        }
    }

@Composable
private fun ToolbarAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    live: Boolean,
    onClick: () -> Unit,
) {
    val modifier =
        Modifier.widthIn(min = 64.dp)
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                if (live) liveRegion = LiveRegionMode.Polite
            }
            .padding(vertical = 6.dp)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        LumaIcon(icon, null, tint = LumaTheme.colors.content, size = 19.dp)
        LumaText(
            label,
            color = LumaTheme.colors.contentSecondary,
            style = LumaTheme.typography.caption,
            maxLines = 1,
        )
    }
}

/**
 * Loading and unavailable states. Tap anywhere (or the label) to dismiss; the page's own gestures
 * are still underneath, so this never becomes a full-screen modal.
 */
@Composable
fun TextSelectionNotice(
    message: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.background(LumaTheme.colors.surfaceOverlay, RoundedCornerShape(20.dp))
                .border(1.dp, LumaTheme.colors.divider, RoundedCornerShape(20.dp))
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LumaText(message, color = LumaTheme.colors.content, style = LumaTheme.typography.body)
            LumaText(
                stringResource(R.string.text_select_close),
                color = LumaTheme.colors.accent,
                style = LumaTheme.typography.control,
                modifier = Modifier.clickable(role = Role.Button, onClick = onClose).padding(8.dp),
            )
        }
    }
}

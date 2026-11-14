package app.luma.feature.viewer.text

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.data.cutout.CutoutGeometry
import app.luma.core.model.MediaItem
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.R
import app.luma.feature.viewer.zoom.ViewerZoomState
import app.luma.feature.viewer.zoom.fitRect
import kotlin.math.abs
import kotlin.math.min

/**
 * The on-photo text overlay. Boxes are mapped through the same fit/zoom transform as the photo on
 * every frame (read only in draw), so orientation and rotation cannot drift them. Handles are 48dp
 * touch targets even when the photo is zoomed; their dots stay small.
 *
 * It never dims the photo and never starts OCR. It draws committed lines or says why it cannot.
 */
@Composable
fun TextSelectionOverlay(
    ui: TextUi,
    item: MediaItem,
    zoom: ViewerZoomState?,
    viewport: Size,
    onTapLine: (Int) -> Unit,
    onDragHandle: (start: Boolean, line: Int) -> Unit,
    onSelectAll: () -> Unit,
    onCopy: () -> Unit,
    onSearch: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (ui) {
        TextUi.Idle -> Unit
        TextUi.Loading -> Pane(Modifier, stringResource(R.string.text_select_title))
        is TextUi.Unavailable -> Unavailable(ui.reason, onClose, modifier)
        is TextUi.Lines -> {
            val fit =
                remember(viewport, item.widthPx, item.heightPx, item.orientationDegrees) {
                    fitRect(viewport, item)
                }
            val density = LocalDensity.current
            val handleRadius = with(density) { 24.dp.toPx() }
            val colors = LumaTheme.colors
            val selectedStroke = remember(density) { Stroke(with(density) { 1.5.dp.toPx() }) }
            val unselectedStroke = remember(density) { Stroke(with(density) { 0.5.dp.toPx() }) }
            val handleStroke = remember(density) { Stroke(with(density) { 2.dp.toPx() }) }
            val lineRect = remember { FloatArray(4) }
            val selectedLabel = stringResource(R.string.text_select_lines, ui.last - ui.first + 1)
            val selectAllLabel = stringResource(R.string.text_select_select_all)
            val nextLineLabel = stringResource(R.string.text_select_next_line)
            val previousLineLabel = stringResource(R.string.text_select_previous_line)
            val copyLabel = stringResource(R.string.text_select_copy)
            val searchLabel = stringResource(R.string.text_select_search)

            fun rectOf(index: Int): Boolean {
                if (index !in ui.lines.indices) return false
                val l = ui.lines[index]
                CutoutGeometry.screenRect(
                    app.luma.core.model.NormBox(l.left, l.top, l.right, l.bottom),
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

            /** Nearest line (by vertical centre) to a screen y; -1 when not near the photo text. */
            fun lineAt(y: Float): Int {
                if (ui.lines.isEmpty()) return -1
                var best = -1
                var bestD = Float.MAX_VALUE
                for (i in ui.lines.indices) {
                    if (!rectOf(i)) continue
                    val c = (lineRect[1] + lineRect[3]) / 2f
                    val d = abs(c - y)
                    if (d < bestD) {
                        bestD = d
                        best = i
                    }
                }
                return if (bestD <= handleRadius * 1.6f) best else -1
            }

            fun handleAt(pos: Offset): Boolean? {
                if (!rectOf(ui.first)) return null
                val sx = (lineRect[0] + lineRect[2]) / 2f
                val sy = lineRect[1]
                if ((pos - Offset(sx, sy)).getDistance() <= handleRadius) return true
                if (!rectOf(ui.last)) return null
                val ex = (lineRect[0] + lineRect[2]) / 2f
                val ey = lineRect[3]
                if ((pos - Offset(ex, ey)).getDistance() <= handleRadius) return false
                return null
            }

            Box(modifier.fillMaxSize()) {
                Canvas(
                    Modifier.fillMaxSize()
                        .pointerInput(ui.itemId, ui.revision, ui.first, ui.last, fit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val handle = handleAt(down.position)
                                if (handle != null) {
                                    drag(down.id) { change ->
                                        val i = lineAt(change.position.y)
                                        if (i >= 0) onDragHandle(handle, i)
                                        change.consume()
                                    }
                                } else {
                                    val up = waitForUpOrCancellation()
                                    if (up != null) {
                                        val i = lineAt(up.position.y)
                                        if (i >= 0) onTapLine(i)
                                    }
                                }
                            }
                        }
                        .semantics {
                            contentDescription = selectedLabel
                            customActions =
                                listOf(
                                    CustomAccessibilityAction(selectAllLabel) {
                                        onSelectAll()
                                        true
                                    },
                                    CustomAccessibilityAction(nextLineLabel) {
                                        if (ui.last + 1 < ui.lines.size)
                                            onDragHandle(false, ui.last + 1)
                                        true
                                    },
                                    CustomAccessibilityAction(previousLineLabel) {
                                        if (ui.first > 0) onDragHandle(true, ui.first - 1)
                                        true
                                    },
                                    CustomAccessibilityAction(copyLabel) {
                                        onCopy()
                                        true
                                    },
                                    CustomAccessibilityAction(searchLabel) {
                                        onSearch()
                                        true
                                    },
                                )
                        }
                ) {
                    if (size.width <= 0f) return@Canvas
                    val selected = ui.first..ui.last
                    for (i in ui.lines.indices) {
                        if (!rectOf(i)) continue
                        val l = lineRect[0]
                        val t = lineRect[1]
                        val w = (lineRect[2] - lineRect[0]).coerceAtLeast(1f)
                        val h = (lineRect[3] - lineRect[1]).coerceAtLeast(1f)
                        val isSelected = i in selected
                        drawRoundRect(
                            color =
                                if (isSelected) colors.accent.copy(alpha = 0.16f)
                                else colors.content.copy(alpha = 0.05f),
                            topLeft = Offset(l, t),
                            size = Size(w, h),
                            cornerRadius = CornerRadius(3.dp.toPx()),
                        )
                        drawRoundRect(
                            color =
                                if (isSelected) colors.accent.copy(alpha = 0.85f)
                                else colors.content.copy(alpha = 0.16f),
                            topLeft = Offset(l, t),
                            size = Size(w, h),
                            cornerRadius = CornerRadius(3.dp.toPx()),
                            style = if (isSelected) selectedStroke else unselectedStroke,
                        )
                    }
                    // 48dp targets, 16dp dots: the touch area never depends on the photo's zoom.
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
                    if (rectOf(ui.first)) handle((lineRect[0] + lineRect[2]) / 2f, lineRect[1])
                    if (rectOf(ui.last)) handle((lineRect[0] + lineRect[2]) / 2f, lineRect[3])
                }

                Row(
                    Modifier.align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(top = 8.dp)
                        .background(colors.surfaceOverlay, RoundedCornerShape(26.dp))
                        .border(1.dp, colors.divider, RoundedCornerShape(26.dp))
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToolbarAction(
                        icon = LumaIcons.Copy,
                        label = stringResource(R.string.text_select_copy),
                        onClick = onCopy,
                    )
                    ToolbarAction(
                        icon = LumaIcons.Search,
                        label = stringResource(R.string.text_select_search),
                        onClick = onSearch,
                    )
                    ToolbarAction(
                        icon = LumaIcons.Close,
                        label = stringResource(R.string.text_select_close),
                        onClick = onClose,
                    )
                }

                Column(
                    Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = 20.dp)
                        .background(colors.surfaceOverlay, RoundedCornerShape(22.dp))
                        .border(1.dp, colors.divider, RoundedCornerShape(22.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LumaText(
                        stringResource(R.string.text_select_lines, ui.last - ui.first + 1),
                        color = colors.content,
                        style = LumaTheme.typography.caption,
                    )
                    Spacer(Modifier.width(4.dp))
                    LumaText(
                        stringResource(R.string.text_select_hint),
                        color = colors.contentSecondary,
                        style = LumaTheme.typography.caption,
                    )
                }
            }
        }
    }
}

@Composable
private fun Unavailable(reason: TextFailure, onClose: () -> Unit, modifier: Modifier) {
    val message =
        stringResource(
            when (reason) {
                TextFailure.NoText -> R.string.text_select_none
                TextFailure.NotRead -> R.string.text_select_not_read
                TextFailure.NoBoxes -> R.string.text_select_no_boxes
                TextFailure.Video -> R.string.text_select_video
                TextFailure.Document -> R.string.text_select_document
                TextFailure.OutOfScope -> R.string.cutout_out_of_scope
                TextFailure.Failed -> R.string.cutout_failed
            }
        )
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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

@Composable
private fun Pane(modifier: Modifier, text: String) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        LumaText(
            text,
            Modifier.background(LumaTheme.colors.surfaceOverlay, RoundedCornerShape(20.dp))
                .padding(horizontal = 18.dp, vertical = 12.dp),
            color = LumaTheme.colors.content,
            style = LumaTheme.typography.caption,
        )
    }
}

@Composable
private fun ToolbarAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Column(
        Modifier.widthIn(min = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LumaIcon(icon, null, tint = LumaTheme.colors.content, size = 19.dp)
        LumaText(
            label,
            color = LumaTheme.colors.contentSecondary,
            style = LumaTheme.typography.caption,
            maxLines = 1,
        )
    }
}

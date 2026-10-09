package app.luma.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme

/**
 * Switch (board 07 style, conflict #2): ON is a bronze-filled track with a 24dp ivory thumb; OFF is
 * an ivory track with a 3:1 outline and a 16dp taupe thumb. State is carried three ways: track fill
 * (3:1 or more between ON and OFF), thumb position and thumb size. Use [LumaSwitchRow] for labelled
 * switches so the whole row toggles.
 */
@Composable
fun LumaSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val t = LumaTheme.components.switch
    val view = LocalView.current
    val haptics = LumaTheme.haptics
    val progress =
        animateFloatAsState(if (checked) 1f else 0f, LumaTheme.motion.toggle, label = "switch")
    val toggle =
        if (onCheckedChange != null) {
            Modifier.toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = null,
                indication = LumaIndication.Pill,
                onValueChange = {
                    haptics.perform(
                        view,
                        if (it) LumaHapticEvent.ToggleOn else LumaHapticEvent.ToggleOff,
                    )
                    onCheckedChange(it)
                },
            )
        } else Modifier
    val alpha = if (enabled) 1f else t.disabledAlpha
    Box(
        modifier.size(width = 56.dp, height = 48.dp).then(toggle),
        contentAlignment = Alignment.Center,
    ) {
        Spacer(
            Modifier.size(width = 52.dp, height = 32.dp).drawWithCache {
                val r = CornerRadius(size.height / 2f)
                val borderW = 1.dp.toPx()
                val stroke = Stroke(borderW)
                val offR = 8.dp.toPx()
                val onR = 12.dp.toPx()
                val pad = 4.dp.toPx()
                onDrawBehind {
                    val p = progress.value
                    drawRoundRect(
                        lerp(t.uncheckedTrack, t.checkedTrack, p),
                        cornerRadius = r,
                        alpha = alpha,
                    )
                    drawRoundRect(
                        lerp(t.uncheckedBorder, t.checkedBorder, p),
                        topLeft = Offset(borderW / 2f, borderW / 2f),
                        size = Size(size.width - borderW, size.height - borderW),
                        cornerRadius = r,
                        style = stroke,
                        alpha = alpha,
                    )
                    val radius = offR + (onR - offR) * p
                    val startX = pad + onR
                    val endX = size.width - pad - onR
                    val cx = startX + (endX - startX) * p
                    drawCircle(
                        lerp(t.uncheckedThumb, t.checkedThumb, p),
                        radius,
                        Offset(cx, size.height / 2f),
                        alpha = alpha,
                    )
                }
            }
        )
    }
}

/**
 * Labelled switch row (mock 11): icon, serif-free title, supporting text; the whole row toggles.
 */
@Composable
fun LumaSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = LumaTheme.colors
    val view = LocalView.current
    val haptics = LumaTheme.haptics
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = LumaTheme.layout.listRowHeight)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = null,
                indication = LumaIndication.Default,
                onValueChange = {
                    haptics.perform(
                        view,
                        if (it) LumaHapticEvent.ToggleOn else LumaHapticEvent.ToggleOff,
                    )
                    onCheckedChange(it)
                },
            )
            .padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            LumaIcon(
                icon,
                contentDescription = null,
                tint = if (enabled) colors.content else colors.contentDisabled,
            )
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            LumaText(
                title,
                style = LumaTheme.typography.title,
                color = if (enabled) colors.content else colors.contentDisabled,
            )
            if (supporting != null) {
                LumaText(
                    supporting,
                    style = LumaTheme.typography.body,
                    color = if (enabled) colors.contentSecondary else colors.contentDisabled,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        LumaSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** Checkbox (board 07 D): 24dp, 4dp radius, accent fill with tick when checked; 48dp target. */
@Composable
fun LumaCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val t = LumaTheme.components.check
    val progress =
        animateFloatAsState(if (checked) 1f else 0f, LumaTheme.motion.selection, label = "check")
    val toggle =
        if (onCheckedChange != null) {
            Modifier.toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                interactionSource = null,
                indication = LumaIndication.Circle,
                onValueChange = onCheckedChange,
            )
        } else Modifier
    val alpha = if (enabled) 1f else t.disabledAlpha
    Box(modifier.size(48.dp).then(toggle), contentAlignment = Alignment.Center) {
        Spacer(
            Modifier.size(22.dp).drawWithCache {
                val w = 1.6.dp.toPx()
                val r = CornerRadius(4.dp.toPx())
                val border = Stroke(w)
                val tick =
                    Path().apply {
                        moveTo(size.width * 0.24f, size.height * 0.52f)
                        lineTo(size.width * 0.43f, size.height * 0.70f)
                        lineTo(size.width * 0.77f, size.height * 0.33f)
                    }
                val tickStroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                onDrawBehind {
                    val p = progress.value.coerceIn(0f, 1.2f)
                    if (p < 1f) {
                        drawRoundRect(
                            t.uncheckedBorder,
                            topLeft = Offset(w / 2, w / 2),
                            size = Size(size.width - w, size.height - w),
                            cornerRadius = r,
                            style = border,
                            alpha = alpha,
                        )
                    }
                    if (p > 0f) {
                        drawRoundRect(
                            t.checkedTrack,
                            cornerRadius = r,
                            alpha = alpha * p.coerceAtMost(1f),
                        )
                        scale(0.6f + 0.4f * p) {
                            drawPath(
                                tick,
                                t.checkmark,
                                alpha = alpha * p.coerceAtMost(1f),
                                style = tickStroke,
                            )
                        }
                    }
                }
            }
        )
    }
}

/** Radio (board 07, mocks 19/21): accent ring and dot when selected; outline ring otherwise. */
@Composable
fun LumaRadio(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val t = LumaTheme.components.check
    val progress =
        animateFloatAsState(if (selected) 1f else 0f, LumaTheme.motion.selection, label = "radio")
    val select =
        if (onClick != null) {
            Modifier.selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                interactionSource = null,
                indication = LumaIndication.Circle,
                onClick = onClick,
            )
        } else Modifier
    val alpha = if (enabled) 1f else t.disabledAlpha
    Box(modifier.size(48.dp).then(select), contentAlignment = Alignment.Center) {
        Spacer(
            Modifier.size(24.dp).drawWithCache {
                val outer = size.minDimension / 2f
                val thin = Stroke(1.6.dp.toPx())
                val thick = Stroke(2.dp.toPx())
                val dot = 5.5.dp.toPx()
                onDrawBehind {
                    val p = progress.value
                    val color = lerp(t.uncheckedBorder, t.checkedBorder, p.coerceIn(0f, 1f))
                    val stroke = if (p > 0.5f) thick else thin
                    drawCircle(color, outer - stroke.width / 2f, alpha = alpha, style = stroke)
                    if (p > 0f) drawCircle(t.checkedThumb, dot * p, alpha = alpha)
                }
            }
        )
    }
}

/**
 * Radio card (mock 19): radio, title, optional supporting line in a rounded card. Selected uses the
 * selection fill; disabled stays readable ("Unavailable on this device") but inert.
 */
@Composable
fun LumaRadioCard(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
) {
    val t = LumaTheme.components.radioCard
    val shape = LumaTheme.shapes.card
    val content =
        if (enabled) (if (selected) t.selectedContent else t.content) else t.disabledContent
    val secondary =
        if (!enabled) t.disabledContent
        else if (selected) t.selectedSecondaryContent else t.secondaryContent
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .background(if (selected) t.selectedContainer else t.container, shape)
            .border(1.dp, if (selected) t.selectedBorder else t.border, shape)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                interactionSource = null,
                indication = LumaIndication(shape),
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaRadio(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            LumaText(title, style = LumaTheme.typography.title, color = content)
            if (supporting != null)
                LumaText(supporting, style = LumaTheme.typography.body, color = secondary)
        }
    }
}

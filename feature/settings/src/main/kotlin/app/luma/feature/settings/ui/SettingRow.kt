package app.luma.feature.settings.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme

/** A [State] that never changes; for rows without a value. */
internal val NoChange: State<Boolean> =
    object : State<Boolean> {
        override val value: Boolean = false
    }

/**
 * Settings row (`LumaSettingRow`, docs/design/settings.md section 3.1). TODO-move to
 * :core:designsystem (requested from the design-system agent).
 *
 * Performance: [changed] is read only in draw (the change dot), [subtitle] only in its own leaf
 * text, so a value change recomposes at most the subtitle, and a "changed" flip only redraws.
 */
@Composable
fun SettingRow(
    label: String,
    modifier: Modifier = Modifier,
    subtitle: State<String?>? = null,
    staticSubtitle: String? = null,
    changed: State<Boolean> = NoChange,
    leadingIcon: ImageVector? = null,
    leadingSwatch: androidx.compose.ui.graphics.Color? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    below: (@Composable () -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    val accent = colors.accent
    val click =
        if (onClick != null || onLongClick != null) {
            Modifier.lumaClickable(
                enabled = enabled,
                role = role,
                onLongClick = onLongClick,
                onClick = onClick ?: {},
            )
        } else Modifier
    Column(
        modifier
            .fillMaxWidth()
            .then(click)
            .heightIn(min = if (subtitle != null || staticSubtitle != null) 72.dp else 56.dp)
            .semantics { if (changed.value) stateDescription = "Changed from default" }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leadingIcon != null) {
                LumaIconWell(leadingIcon, size = 40.dp)
                Spacer(Modifier.width(16.dp))
            }
            if (leadingSwatch != null) {
                Spacer(
                    Modifier.size(10.dp).drawBehind {
                        drawRoundRect(leadingSwatch, cornerRadius = CornerRadius(2.dp.toPx()))
                    }
                )
                Spacer(Modifier.width(12.dp))
            }
            Column(
                Modifier.weight(1f).drawBehind {
                    // Change dot sits in the start margin, so it never shifts the label.
                    if (changed.value) {
                        drawCircle(accent, 3.dp.toPx(), Offset(-9.dp.toPx(), 11.dp.toPx()))
                    }
                }
            ) {
                if (label.isNotEmpty()) {
                    LumaText(
                        label,
                        style = type.controlRegular,
                        color =
                            when {
                                !enabled -> colors.contentSecondary.copy(alpha = 0.72f)
                                danger -> colors.error
                                else -> colors.content
                            },
                    )
                }
                if (subtitle != null) SubtitleLeaf(subtitle)
                else if (staticSubtitle != null) {
                    LumaText(staticSubtitle, style = type.body, color = colors.contentSecondary)
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(16.dp))
                trailing()
            }
        }
        if (below != null) {
            Spacer(Modifier.height(10.dp))
            below()
        }
    }
}

/** Leaf text: the only node that recomposes when a value-derived subtitle changes. */
@Composable
private fun SubtitleLeaf(subtitle: State<String?>) {
    val text = subtitle.value ?: return
    LumaText(text, style = LumaTheme.typography.body, color = LumaTheme.colors.contentSecondary)
}

@Composable
fun SettingChevron() {
    LumaIcon(LumaIcons.ChevronRight, null, tint = LumaTheme.colors.contentSecondary)
}

/** Section label (14/20 sans 500 secondary, 28dp above / 6dp below). */
@Composable
fun SettingsSectionLabel(text: String, modifier: Modifier = Modifier) {
    LumaText(
        text,
        modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 6.dp)
            .semantics { heading() },
        style = LumaTheme.typography.controlSmall,
        color = LumaTheme.colors.contentSecondary,
    )
}

@Composable
fun SettingsFootnote(text: String, modifier: Modifier = Modifier, error: Boolean = false) {
    LumaText(
        text,
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        style = LumaTheme.typography.caption,
        color = if (error) LumaTheme.colors.error else LumaTheme.colors.contentSecondary,
    )
}

/**
 * Deep-link highlight: a sand wash (0.9 to 0 over 2600ms, holding for the first 55%) and a 2dp
 * bronze ring. Animated in draw only. Reduced motion: static wash at 0.7 for 3.2s.
 */
@Composable
fun Modifier.settingHighlight(active: Boolean, onDone: () -> Unit = {}): Modifier {
    if (!active) return this
    val wash = LumaTheme.colors.accentContainer
    val ring = LumaTheme.colors.accent
    val reduced = LumaTheme.motion.reduced
    val alpha = remember { Animatable(if (reduced) 0.7f else 0.9f) }
    LaunchedEffect(Unit) {
        if (reduced) {
            kotlinx.coroutines.delay(3_200)
            alpha.snapTo(0f)
        } else {
            kotlinx.coroutines.delay(1_430)
            alpha.animateTo(0f, tween(1_170, easing = LinearEasing))
        }
        onDone()
    }
    return drawBehind {
        val a = alpha.value
        if (a <= 0f) return@drawBehind
        val r = CornerRadius(12.dp.toPx())
        val inset = 4.dp.toPx()
        drawRoundRect(
            wash,
            topLeft = Offset(inset, 0f),
            size = size.copy(width = size.width - inset * 2),
            cornerRadius = r,
            alpha = a,
        )
        drawRoundRect(
            ring,
            topLeft = Offset(inset, 0f),
            size = size.copy(width = size.width - inset * 2),
            cornerRadius = r,
            alpha = (a / 0.9f).coerceIn(0f, 1f),
            style = Stroke(2.dp.toPx()),
        )
    }
}

/** Box that only adds the highlight; keeps call sites short. */
@Composable
fun HighlightBox(active: Boolean, onDone: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.settingHighlight(active, onDone)) { content() }
}

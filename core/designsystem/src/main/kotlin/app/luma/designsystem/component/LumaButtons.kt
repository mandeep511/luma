package app.luma.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.theme.LocalLumaContentColor
import app.luma.designsystem.theme.LocalLumaTextStyle
import app.luma.designsystem.theme.LumaButtonColors
import app.luma.designsystem.theme.LumaTheme

/**
 * Button hierarchy. Spec: primary is pale sand with dark text; secondary is a fine outline or quiet
 * text.
 */
enum class LumaButtonStyle {
    Primary,
    Secondary,
    Text,
    Destructive,
}

/** Visual size. Both keep a 48dp touch target. */
enum class LumaButtonSize {
    Regular,
    Compact,
}

/**
 * Slot-based button. Prefer the text overload; use this one for custom content.
 *
 * States: resting, pressed and hover (drawn by [LumaIndication], no recomposition), focused (2dp
 * accent ring), disabled (disabled fill and content), loading (spinner replaces the leading icon,
 * label stays so width doesn't jump, clicks are ignored, TalkBack hears "Loading"). Destructive
 * must only be the separate confirm step (spec).
 */
@Composable
fun LumaButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: LumaButtonStyle = LumaButtonStyle.Primary,
    size: LumaButtonSize = LumaButtonSize.Regular,
    enabled: Boolean = true,
    loading: Boolean = false,
    contentPadding: PaddingValues = defaultPadding(style, size),
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = colorsFor(style)
    val shape = LumaTheme.shapes.pill
    val layout = LumaTheme.layout
    val container = if (enabled) colors.container else colors.disabledContainer
    val contentColor = if (enabled) colors.content else colors.disabledContent
    val border = if (enabled) colors.border else colors.disabledBorder
    val minHeight =
        when {
            style == LumaButtonStyle.Text -> layout.minTouchTarget
            size == LumaButtonSize.Compact -> layout.buttonHeightCompact
            else -> layout.buttonHeight
        }
    Row(
        modifier =
            modifier
                // Compact visuals still get a 48dp target via the outer min size.
                .defaultMinSize(minWidth = layout.minTouchTarget, minHeight = minHeight)
                .then(
                    if (container != Color.Transparent) Modifier.background(container, shape)
                    else Modifier
                )
                .then(
                    if (border != Color.Transparent) Modifier.border(layout.hairline, border, shape)
                    else Modifier
                )
                .lumaClickable(
                    shape = shape,
                    enabled = enabled && !loading,
                    interactionSource = interactionSource,
                    onClick = onClick,
                )
                .then(
                    if (loading) Modifier.semantics { stateDescription = "Loading" } else Modifier
                )
                .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(
            LocalLumaContentColor provides contentColor,
            LocalLumaTextStyle provides LumaTheme.typography.control,
        ) {
            content()
        }
    }
}

/** Text button with optional leading/trailing icon. The common entry point. */
@Composable
fun LumaButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: LumaButtonStyle = LumaButtonStyle.Primary,
    size: LumaButtonSize = LumaButtonSize.Regular,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
) {
    LumaButton(
        onClick = onClick,
        modifier = modifier,
        style = style,
        size = size,
        enabled = enabled,
        loading = loading,
        interactionSource = interactionSource,
    ) {
        val iconSize = if (size == LumaButtonSize.Compact) 18.dp else 22.dp
        if (loading) {
            LumaProgressRing(progress = null, size = iconSize, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
        } else if (leadingIcon != null) {
            LumaIcon(leadingIcon, contentDescription = null, size = iconSize)
            Spacer(Modifier.width(10.dp))
        }
        LumaText(text, maxLines = 1)
        if (trailingIcon != null) {
            Spacer(Modifier.width(6.dp))
            LumaIcon(trailingIcon, contentDescription = null, size = 18.dp)
        }
    }
}

/**
 * 48dp target, 40dp visual. [LumaIconButtonStyle.Tonal] is the round surface button (View options
 * in mock 01); [LumaIconButtonStyle.OnMedia] floats on photos (pin, overflow on covers).
 */
enum class LumaIconButtonStyle {
    Plain,
    Tonal,
    OnMedia,
}

@Composable
fun LumaIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: LumaIconButtonStyle = LumaIconButtonStyle.Plain,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
    visualSize: androidx.compose.ui.unit.Dp = LumaTheme.layout.iconButtonVisual,
    iconSize: androidx.compose.ui.unit.Dp = LumaTheme.layout.iconSize,
    /**
     * The square the finger may hit. The default is the global 48dp target; a secondary action
     * drawn inside a dense photo tile may use a smaller target so it cannot swallow the tile.
     */
    touchTarget: androidx.compose.ui.unit.Dp = LumaTheme.layout.minTouchTarget,
    interactionSource: MutableInteractionSource? = null,
) {
    val colors = LumaTheme.colors
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val fill =
        when (style) {
            LumaIconButtonStyle.Plain -> Color.Transparent
            LumaIconButtonStyle.Tonal -> colors.surface
            LumaIconButtonStyle.OnMedia -> colors.mediaControl
        }
    val content =
        if (!enabled) colors.contentDisabled
        else if (tint != Color.Unspecified) tint else colors.content
    Box(
        modifier =
            modifier
                .size(touchTarget)
                .clickable(
                    interactionSource = source,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = null,
                    onClick = onClick,
                ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(visualSize)
                .then(
                    if (fill != Color.Transparent)
                        Modifier.background(fill, LumaTheme.shapes.circle)
                    else Modifier
                )
                .indication(source, LumaIndication.Circle),
            contentAlignment = Alignment.Center,
        ) {
            LumaIcon(icon, contentDescription = contentDescription, tint = content, size = iconSize)
        }
    }
}

@Composable
private fun colorsFor(style: LumaButtonStyle): LumaButtonColors {
    val c = LumaTheme.components
    return when (style) {
        LumaButtonStyle.Primary -> c.primaryButton
        LumaButtonStyle.Secondary -> c.secondaryButton
        LumaButtonStyle.Text -> c.textButton
        LumaButtonStyle.Destructive -> c.destructiveButton
    }
}

private fun defaultPadding(style: LumaButtonStyle, size: LumaButtonSize): PaddingValues =
    when {
        style == LumaButtonStyle.Text -> PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        size == LumaButtonSize.Compact -> PaddingValues(horizontal = 18.dp, vertical = 8.dp)
        else -> PaddingValues(horizontal = 24.dp, vertical = 14.dp)
    }

/** Shorthand for the trailing-chevron text link ("View photos ›", "Coverage ›"). */
@Composable
fun LumaLinkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    quiet: Boolean = false,
) {
    // `quiet` renders in secondary content (mock 05 "See all ›"); otherwise accent (bronze).
    val color = if (quiet) LumaTheme.colors.contentSecondary else LumaTheme.colors.accent
    Row(
        modifier
            .heightIn(min = LumaTheme.layout.minTouchTarget)
            .lumaClickable(shape = LumaTheme.shapes.pill, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaText(text, style = LumaTheme.typography.body, color = color, maxLines = 1)
        Spacer(Modifier.width(4.dp))
        LumaIcon(
            app.luma.designsystem.icons.LumaIcons.ChevronRight,
            null,
            tint = color,
            size = 16.dp,
        )
    }
}

package app.luma.designsystem.foundation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LocalLumaColors
import app.luma.designsystem.theme.LocalLumaContentColor
import app.luma.designsystem.theme.LocalLumaTextStyle
import app.luma.designsystem.theme.LumaElevationLevel
import app.luma.designsystem.theme.LumaTheme
import app.luma.designsystem.theme.lumaShadow

/**
 * Text that inherits Luma content color and text style. Color precedence: [color] if set, then
 * [style]'s color, then [LocalLumaContentColor].
 */
@Composable
fun LumaText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalLumaTextStyle.current,
    color: Color = Color.Unspecified,
    textAlign: TextAlign = TextAlign.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    softWrap: Boolean = true,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = resolveStyle(style, color, textAlign),
        onTextLayout = onTextLayout,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
    )
}

@Composable
fun LumaText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalLumaTextStyle.current,
    color: Color = Color.Unspecified,
    textAlign: TextAlign = TextAlign.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    softWrap: Boolean = true,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = resolveStyle(style, color, textAlign),
        onTextLayout = onTextLayout ?: {},
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
    )
}

@Composable
private fun resolveStyle(style: TextStyle, color: Color, textAlign: TextAlign): TextStyle {
    val resolved = color.takeOrElse { style.color.takeOrElse { LocalLumaContentColor.current } }
    val align = if (textAlign != TextAlign.Unspecified) textAlign else style.textAlign
    return if (resolved == style.color && align == style.textAlign) style
    else style.copy(color = resolved, textAlign = align)
}

/**
 * Vector icon tinted with the current content color. Decorative when [contentDescription] is null.
 * Icons are drawn on a 24dp grid with 1.6dp strokes (see [LumaIcons]).
 */
@Composable
fun LumaIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    size: Dp = 24.dp,
) {
    val painter = rememberVectorPainter(imageVector)
    val resolved = tint.takeOrElse { LocalLumaContentColor.current }
    val filter = remember(resolved) { ColorFilter.tint(resolved) }
    val semantics =
        if (contentDescription != null) {
            Modifier.semantics {
                this.contentDescription = contentDescription
                role = Role.Image
            }
        } else Modifier
    Box(
        modifier
            .size(size)
            .then(semantics)
            .paint(painter, colorFilter = filter, contentScale = ContentScale.Fit)
    )
}

/** Provides [color] as the content color for [content]. */
@Composable
@NonRestartableComposable
fun ProvideLumaContentColor(color: Color, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLumaContentColor provides color, content = content)
}

/**
 * Basic container: color, shape, optional border, elevation and content color. Light theme
 * elevation is a warm shadow; dark theme is tonal plus a 1dp edge highlight. Doesn't clip by
 * default (clipping costs a layer); pass [clip] for image content.
 */
@Composable
fun LumaSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    color: Color = LumaTheme.colors.surface,
    contentColor: Color = LumaTheme.colors.content,
    border: BorderStroke? = null,
    elevation: LumaElevationLevel = LumaElevationLevel.Flat,
    clip: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalLumaColors.current
    val spec = LumaTheme.elevation[elevation]
    Box(
        modifier
            .lumaShadow(spec, shape, colors.shadow)
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
            .then(
                if (spec.edge && border == null) Modifier.border(1.dp, colors.edgeHighlight, shape)
                else Modifier
            )
            .background(color, shape)
            .then(if (clip) Modifier.clip(shape) else Modifier),
        propagateMinConstraints = true,
    ) {
        CompositionLocalProvider(LocalLumaContentColor provides contentColor) { content() }
    }
}

/** Clickable [LumaSurface] with [LumaIndication] matching its [shape]. */
@Composable
fun LumaSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = RectangleShape,
    color: Color = LumaTheme.colors.surface,
    contentColor: Color = LumaTheme.colors.content,
    border: BorderStroke? = null,
    elevation: LumaElevationLevel = LumaElevationLevel.Flat,
    role: Role = Role.Button,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val indication = remember(shape) { LumaIndication(shape) }
    LumaSurface(
        modifier = modifier,
        shape = shape,
        color = color,
        contentColor = contentColor,
        border = border,
        elevation = elevation,
        clip = false,
        content = {
            Box(
                Modifier.clip(shape)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = indication,
                        enabled = enabled,
                        role = role,
                        onClick = onClick,
                    ),
                propagateMinConstraints = true,
                content = content,
            )
        },
    )
}

package app.luma.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme

/**
 * Circular icon well (mocks 07/18): neutral tint behind a content glyph. Status rows use neutral
 * wells too; status colour is reserved for the glyph when the state is a real error or success
 * (spec: status colours for status cues only).
 */
@Composable
fun LumaIconWell(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    container: Color = LumaTheme.colors.surfaceTint,
    tint: Color = LumaTheme.colors.content,
) {
    Box(
        modifier.size(size).background(container, LumaTheme.shapes.circle),
        contentAlignment = Alignment.Center,
    ) {
        LumaIcon(icon, contentDescription = null, tint = tint, size = size * 0.46f)
    }
}

/**
 * List row: leading slot, title (sans 18), optional supporting line(s), trailing slot. Clickable
 * when [onClick] is set; [showChevron] adds the navigation chevron. Hit area is the full row; min
 * height 72dp with supporting text, 56dp without.
 */
@Composable
fun LumaListRow(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    tertiary: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    showChevron: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onTint: Boolean = false,
) {
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    val layout = LumaTheme.layout
    val secondary =
        when {
            !enabled -> colors.contentDisabled
            onTint -> colors.contentSecondaryOnTint
            else -> colors.contentSecondary
        }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(
                min = if (supporting != null) layout.listRowHeight else layout.compactRowHeight
            )
            .then(
                if (onClick != null)
                    Modifier.lumaClickable(enabled = enabled, role = Role.Button, onClick = onClick)
                else Modifier
            )
            .padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            LumaText(
                title,
                style = type.title,
                color = if (enabled) colors.content else colors.contentDisabled,
                maxLines = 2,
            )
            if (supporting != null)
                LumaText(supporting, style = type.body, color = secondary, maxLines = 3)
            if (tertiary != null)
                LumaText(tertiary, style = type.body, color = secondary, maxLines = 3)
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
        if (showChevron) {
            Spacer(Modifier.width(8.dp))
            LumaIcon(
                LumaIcons.ChevronRight,
                contentDescription = null,
                tint = secondary,
                size = 22.dp,
            )
        }
    }
}

/** Hairline divider. Decorative (spec `line`), inset to align with row text when [inset] is set. */
@Composable
fun LumaDivider(modifier: Modifier = Modifier, inset: Dp = 0.dp) {
    val color = LumaTheme.colors.divider
    Spacer(
        modifier.fillMaxWidth().heightIn(min = 1.dp).padding(start = inset).drawBehind {
            val y = size.height / 2f
            drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
        }
    )
}

/** Status tone for [LumaStatusRow]. Unavailable storage is Neutral: not an error, not deletion. */
enum class LumaStatusTone {
    Neutral,
    Success,
    Error,
    Paused,
}

/**
 * Status row (board 06 "System readiness", mock 18 "Sources"): neutral well with a glyph, title,
 * state line, optional help line, and either a chevron or an inline action.
 */
@Composable
fun LumaStatusRow(
    title: String,
    status: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    help: String? = null,
    tone: LumaStatusTone = LumaStatusTone.Neutral,
    action: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    val glyph =
        when (tone) {
            LumaStatusTone.Error -> colors.error
            LumaStatusTone.Success -> colors.success
            LumaStatusTone.Neutral,
            LumaStatusTone.Paused -> colors.content
        }
    LumaListRow(
        title = title,
        supporting = status,
        tertiary = help,
        modifier = modifier,
        leading = { LumaIconWell(icon, tint = glyph) },
        trailing = action,
        showChevron = onClick != null && action == null,
        onClick = onClick,
    )
}

/** Review entry banner (mock 07 "Review 4 matches"): tint fill, icon well, label, chevron. */
@Composable
fun LumaBanner(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
) {
    val colors = LumaTheme.colors
    LumaSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = LumaTheme.shapes.card,
        color = colors.surfaceTint,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaIconWell(
                icon,
                size = 40.dp,
                container = colors.accentContainer,
                tint = colors.accent,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                LumaText(text, style = LumaTheme.typography.title)
                if (supporting != null) {
                    LumaText(
                        supporting,
                        style = LumaTheme.typography.body,
                        color = colors.contentSecondaryOnTint,
                    )
                }
            }
            LumaIcon(
                LumaIcons.ChevronRight,
                contentDescription = null,
                tint = colors.contentSecondaryOnTint,
                size = 22.dp,
            )
        }
    }
}

/** Card-wrapped group of rows (mock 03 sheet rows, mock 11 toggles): surface card with dividers. */
@Composable
fun LumaRowGroup(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    LumaSurface(
        modifier = modifier.fillMaxWidth(),
        shape = LumaTheme.shapes.card,
        color = LumaTheme.colors.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, LumaTheme.colors.divider),
        clip = true,
    ) {
        Column { content() }
    }
}

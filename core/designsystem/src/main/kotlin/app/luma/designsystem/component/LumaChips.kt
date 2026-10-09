package app.luma.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme

/**
 * Removable scope chip (board 03/04, mock 06): leading avatar or icon, label, and a separate remove
 * target. Tapping the body edits the scope; the x removes it. Both are 44dp or taller.
 */
@Composable
fun LumaScopeChip(
    label: String,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    leadingIcon: ImageVector? = null,
    leading: (@Composable () -> Unit)? = null,
    removeContentDescription: String = "Remove $label",
) {
    val t = LumaTheme.components.chip
    val shape = LumaTheme.shapes.pill
    Row(
        modifier
            .heightIn(min = LumaTheme.layout.chipHeight)
            .background(t.container, shape)
            .border(1.dp, t.border, shape)
            .then(
                if (onClick != null) Modifier.lumaClickable(shape = shape, onClick = onClick)
                else Modifier
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            leading != null -> {
                Spacer(Modifier.width(4.dp))
                Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) { leading() }
                Spacer(Modifier.width(8.dp))
            }
            leadingIcon != null -> {
                Spacer(Modifier.width(14.dp))
                LumaIcon(leadingIcon, contentDescription = null, tint = t.content, size = 20.dp)
                Spacer(Modifier.width(8.dp))
            }
            else -> Spacer(Modifier.width(16.dp))
        }
        LumaText(
            label,
            style =
                LumaTheme.typography.control.copy(
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Normal
                ),
            color = t.content,
            maxLines = 1,
        )
        Box(
            Modifier.size(width = 40.dp, height = LumaTheme.layout.chipHeight)
                .lumaClickable(
                    shape = LumaTheme.shapes.circle,
                    onClickLabel = removeContentDescription,
                    onClick = onRemove,
                ),
            contentAlignment = Alignment.Center,
        ) {
            LumaIcon(
                LumaIcons.Close,
                contentDescription = removeContentDescription,
                tint = t.secondaryContent,
                size = 18.dp,
            )
        }
    }
}

/**
 * Filter chip (board 04 "Filter", mock 06): icon + label; [selected] toggles a sand fill and a
 * check glyph replaces the icon (non-colour cue).
 */
@Composable
fun LumaFilterChip(
    label: String,
    selected: Boolean,
    onSelectedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val t = LumaTheme.components.chip
    val shape = LumaTheme.shapes.pill
    val content =
        if (!enabled) t.disabledContent else if (selected) t.selectedContent else t.content
    Row(
        modifier
            .heightIn(min = LumaTheme.layout.chipHeight)
            .background(if (selected) t.selectedContainer else t.container, shape)
            .border(1.dp, if (selected) t.selectedBorder else t.border, shape)
            .toggleable(
                value = selected,
                enabled = enabled,
                role = Role.Checkbox,
                interactionSource = null,
                indication = LumaIndication(shape),
                onValueChange = onSelectedChange,
            )
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val glyph = if (selected) LumaIcons.Check else icon
        if (glyph != null) {
            LumaIcon(glyph, contentDescription = null, tint = content, size = 20.dp)
            Spacer(Modifier.width(8.dp))
        }
        LumaText(
            label,
            style =
                LumaTheme.typography.control.copy(
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Normal
                ),
            color = content,
            maxLines = 1,
        )
    }
}

/**
 * Non-interactive label pill ("Optional", "Exact cutouts"). Sand fill, caption sans, on-tint text.
 */
@Composable
fun LumaLabelChip(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    container: Color = LumaTheme.colors.accentContainer,
    content: Color = LumaTheme.colors.contentSecondaryOnTint,
) {
    Row(
        modifier
            .background(container, LumaTheme.shapes.pill)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            LumaIcon(icon, contentDescription = null, tint = LumaTheme.colors.accent, size = 14.dp)
            Spacer(Modifier.width(6.dp))
        }
        LumaText(text, style = LumaTheme.typography.caption, color = content, maxLines = 1)
    }
}

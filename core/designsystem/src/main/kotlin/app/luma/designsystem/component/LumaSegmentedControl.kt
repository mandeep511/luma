package app.luma.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme

/**
 * One segment: label, optional icon (Frame/Adjust/Markup) and optional second line ("Optional").
 */
@Immutable
data class LumaSegment(
    val label: String,
    val icon: ImageVector? = null,
    val supporting: String? = null,
    val enabled: Boolean = true,
)

/**
 * The single local-switch style for Luma (conflict #11): a filled track with a sand thumb. Used for
 * Items/Outfits, Source/Cutout/Studio, Collage/AI preview, Frame/Adjust/Markup, Folders/Collections
 * and Exact copies/Similar shots.
 *
 * The thumb slides in 180ms (spec "local tab") and is drawn in the draw phase from an [Animatable],
 * so switching recomposes only the two labels that change weight. Selection is also carried by
 * weight (medium vs regular) and by Tab semantics, not just by the sand fill. Reduced motion: the
 * thumb jumps; labels still change.
 */
@Composable
fun LumaSegmentedControl(
    segments: List<LumaSegment>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LumaTheme.components.segmented
    val motion = LumaTheme.motion
    val shape = LumaTheme.shapes.pill
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val position = remember { Animatable(selectedIndex.toFloat()) }
    LaunchedEffect(selectedIndex) { position.animateTo(selectedIndex.toFloat(), motion.tab) }

    val type = LumaTheme.typography
    val regular = remember(type) { type.control.copy(fontWeight = FontWeight.Normal) }
    val count = segments.size.coerceAtLeast(1)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = LumaTheme.layout.segmentedHeight)
            .border(1.dp, t.border, shape)
            .drawBehind {
                val pad = 4.dp.toPx()
                drawRoundRect(t.container, cornerRadius = CornerRadius(size.height / 2f))
                val w = (size.width - pad * 2f) / count
                val logicalX = pad + position.value * w
                val x = if (rtl) size.width - logicalX - w else logicalX
                val h = size.height - pad * 2f
                drawRoundRect(
                    t.selectedContainer,
                    topLeft = Offset(x, pad),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(h / 2f),
                )
            }
            .padding(4.dp)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        segments.forEachIndexed { index, segment ->
            val selected = index == selectedIndex
            val content =
                when {
                    !segment.enabled -> t.disabledContent
                    selected -> t.selectedContent
                    else -> t.content
                }
            Box(
                Modifier.weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 40.dp)
                    .selectable(
                        selected = selected,
                        enabled = segment.enabled,
                        role = Role.Tab,
                        interactionSource = null,
                        indication = LumaIndication.Pill,
                        onClick = { onSelect(index) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) {
                    if (segment.icon != null) {
                        LumaIcon(
                            segment.icon,
                            contentDescription = null,
                            tint = content,
                            size = 22.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LumaText(
                            segment.label,
                            style = if (selected) type.control else regular,
                            color = content,
                            maxLines = 1,
                        )
                        if (segment.supporting != null) {
                            LumaText(
                                segment.supporting,
                                style = type.caption,
                                color =
                                    if (selected) t.selectedSecondaryContent
                                    else t.secondaryContent,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Convenience for plain labels. */
@JvmName("LumaSegmentedControlLabels")
@Composable
fun LumaSegmentedControl(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val segments = remember(labels) { labels.map { LumaSegment(it) } }
    LumaSegmentedControl(segments, selectedIndex, onSelect, modifier)
}

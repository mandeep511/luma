package app.luma.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme

/** One item in a [LumaToolRail]. [badge] marks a non-default state without spending colour alone. */
@androidx.compose.runtime.Immutable
data class LumaTool(
    val label: String,
    val icon: ImageVector,
    val badge: Boolean = false,
    val enabled: Boolean = true,
)

/**
 * A horizontally scrollable tool rail (editor modes, video tools, create choices).
 *
 * Why this exists: an equal-width segmented control silently shrinks every label as the count or
 * the font scale grows, and a fixed bottom bar turns into five unreadable slivers at 360 dp. This
 * rail gives every tool its natural width, keeps 48 dp targets, and lets the overflow be reached
 * with the thumb instead of truncating the words. The rail itself scrolls; the page underneath
 * never does.
 *
 * Selection is carried by fill, weight and the Tab role, not by colour alone. The active item never
 * animates layout: the pill is painted behind the row.
 *
 * The selected tab is brought to the centre of the rail, the same mechanism Google Photos' editor
 * tab container uses (TabContainerView: a scroll animator plus a shared-element transition). This
 * matters when a tool is chosen for the user — opening the video editor directly on Trim, or a
 * 320 dp phone where the fourth tool starts off-screen. Reduced motion scrolls without animation.
 */
@Composable
fun LumaToolRail(
    tools: List<LumaTool>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean? = null,
) {
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val width = ToolWidth * density.fontScale.coerceIn(1f, 2f)
    val slotPx = with(density) { (width + ToolGap).toPx() }
    val contentWidth =
        width * tools.size + ToolGap * (tools.size - 1).coerceAtLeast(0)
    val reduced = LumaTheme.motion.reduced
    BoxWithConstraints(modifier) {
        // When the tools fit, centre the row instead of leaving a dead gap at the end. When they
        // don't, keep the 4 dp inset and let the rail scroll. Box constraints are known before the
        // row measures, so the inset does not jump on the first frame.
        val side =
            if (maxWidth.value.isFinite()) {
                ((maxWidth - contentWidth) / 2f).coerceAtLeast(4.dp)
            } else {
                4.dp
            }
        val sidePx = with(density) { side.toPx() }
        // maxValue arrives after the row measures; keying on it re-runs the centring once the rail
        // can actually scroll, without a second state holder or a per-frame scroll listener.
        LaunchedEffect(selectedIndex, tools.size, scroll.maxValue, sidePx) {
            if (scroll.viewportSize <= 0) return@LaunchedEffect
            val target =
                (sidePx + selectedIndex * slotPx + slotPx / 2f - scroll.viewportSize / 2f)
                    .coerceIn(0f, scroll.maxValue.toFloat())
                    .toInt()
            if (abs(scroll.value - target) < 1) return@LaunchedEffect
            if (reduced) scroll.scrollTo(target) else scroll.animateScrollTo(target)
        }
        Row(
            Modifier.horizontalScroll(scroll)
                .selectableGroup()
                .padding(horizontal = side),
            horizontalArrangement = Arrangement.spacedBy(ToolGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tools.forEachIndexed { index, tool ->
                val selected = index == selectedIndex
                val content =
                    when {
                        !tool.enabled -> colors.contentDisabled
                        selected -> colors.content
                        else -> colors.contentSecondary
                    }
                Column(
                    Modifier.width(width)
                        .heightIn(min = 56.dp)
                        .then(
                            if (selected) {
                                Modifier.background(
                                    colors.accentContainer,
                                    LumaTheme.shapes.card,
                                )
                            } else Modifier
                        )
                        .selectable(
                            selected = selected,
                            enabled = tool.enabled,
                            role = Role.Tab,
                            interactionSource = null,
                            indication = LumaIndication(shape = LumaTheme.shapes.card),
                            onClick = { onSelect(index) },
                        )
                        .semantics {
                            if (selected && expanded != null) {
                                val state = if (expanded) "Expanded" else "Collapsed"
                                stateDescription = if (tool.badge) "Changed, $state" else state
                            } else if (tool.badge) stateDescription = "Changed"
                        }
                        .padding(vertical = 7.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LumaIcon(tool.icon, contentDescription = null, tint = content, size = 21.dp)
                        if (selected && expanded != null) {
                            LumaIcon(
                                if (expanded) app.luma.designsystem.icons.LumaIcons.ChevronDown
                                else app.luma.designsystem.icons.LumaIcons.ChevronUp,
                                contentDescription = null,
                                tint = content,
                                size = 14.dp,
                            )
                        }
                        if (tool.badge) {
                            Spacer(Modifier.width(3.dp))
                            Spacer(
                                Modifier.size(5.dp)
                                    .background(colors.accent, LumaTheme.shapes.circle)
                            )
                        }
                    }
                    Spacer(Modifier.size(3.dp))
                    LumaText(
                        tool.label,
                        style = if (selected) type.controlSmall else type.controlSmallRegular,
                        color = content,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private val ToolWidth = 76.dp
private val ToolGap = 2.dp

package app.luma.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaElevationLevel
import app.luma.designsystem.theme.LumaTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** A root destination. Only the active one shows its [activeIcon] (spec). */
@Immutable data class LumaDockItem(val label: String, val activeIcon: ImageVector)

/** The three permanent destinations, in order. */
object LumaDockDefaults {
    val Items =
        listOf(
            LumaDockItem("All", LumaIcons.ImageFilled),
            LumaDockItem("Folders", LumaIcons.FolderFilled),
            LumaDockItem("Explore", LumaIcons.CompassFilled),
        )
}

/**
 * Root navigation: a compact floating pearl pill with the three destinations, plus a separate 52dp
 * AI Search circle 8dp to its right (spec, board 03). Root screens only.
 *
 * Geometry: 52dp high, at least 204dp wide (grows for font scale and long labels, never truncates),
 * 48dp targets per item. Place it 12dp above the system navigation inset.
 *
 * Motion: the sand pill slides (critically damped, about 180ms) and the active icon unfolds; both
 * are read in layout/draw only, so switching recomposes nothing per frame.
 */
@Composable
fun LumaRootDock(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    items: List<LumaDockItem> = LumaDockDefaults.Items,
    searchContentDescription: String = "Search",
    /** Applied to the AI Search circle, e.g. a draw-only progress or awakening ring. */
    searchModifier: Modifier = Modifier,
) {
    val dock = LumaTheme.layout.dock
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(dock.gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaDockBar(selectedIndex, onSelect, items)
        LumaAiSearchButton(
            onClick = onSearch,
            contentDescription = searchContentDescription,
            modifier = searchModifier,
        )
    }
}

@Composable
private fun LumaDockBar(selectedIndex: Int, onSelect: (Int) -> Unit, items: List<LumaDockItem>) {
    val dock = LumaTheme.layout.dock
    val t = LumaTheme.components.dock
    val motion = LumaTheme.motion
    val view = LocalView.current

    // Pill target (px, in the bar's coordinate space), written from layout, never from composition.
    var targetLeft by remember { mutableFloatStateOf(Float.NaN) }
    var targetRight by remember { mutableFloatStateOf(Float.NaN) }
    val pillLeft = remember { Animatable(0f) }
    val pillRight = remember { Animatable(0f) }
    val pillReady = remember { booleanArrayOf(false) }

    LaunchedEffect(pillLeft, motion.reduced) {
        val follow = spring<Float>(Spring.DampingRatioNoBouncy, stiffness = 900f)
        snapshotFlow { targetLeft to targetRight }
            .collect { (l, r) ->
                if (l.isNaN() || r.isNaN()) return@collect
                if (!pillReady[0] || motion.reduced) {
                    pillLeft.snapTo(l)
                    pillRight.snapTo(r)
                    pillReady[0] = true
                } else {
                    launch { pillLeft.animateTo(l, follow) }
                    launch { pillRight.animateTo(r, follow) }
                }
            }
    }

    LumaSurface(
        shape = LumaTheme.shapes.pill,
        color = t.container,
        elevation = LumaElevationLevel.Floating,
    ) {
        Row(
            Modifier.widthIn(min = dock.width)
                .height(dock.height)
                .drawBehind {
                    if (!pillReady[0]) return@drawBehind
                    val inset = (size.height - dock.activePillHeight.toPx()) / 2f
                    val h = size.height - inset * 2f
                    // Item positions are inside the bar's horizontal padding; draw space is outside
                    // it.
                    val pad = dock.innerPadding.toPx()
                    drawRoundRect(
                        t.selectedContainer,
                        topLeft = Offset(pad + pillLeft.value, inset),
                        size = Size(pillRight.value - pillLeft.value, h),
                        cornerRadius = CornerRadius(h / 2f),
                    )
                }
                .padding(horizontal = dock.innerPadding)
                .selectableGroup(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val reveal =
                    animateFloatAsState(
                        if (selected) 1f else 0f,
                        motion.dockSwitch,
                        label = "dockReveal",
                    )
                Row(
                    Modifier.fillMaxHeight()
                        .widthIn(min = dock.minTarget)
                        .onPlaced { c ->
                            if (index == selectedIndex) {
                                val x = c.positionInParent().x
                                targetLeft = x
                                targetRight = x + c.size.width
                            }
                        }
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            interactionSource = null,
                            indication = LumaIndication.Pill,
                            onClick = {
                                if (!selected) {
                                    view.playSoundEffect(android.view.SoundEffectConstants.CLICK)
                                    onSelect(index)
                                }
                            },
                        )
                        .padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RevealIcon(item.activeIcon, reveal)
                    LumaText(
                        item.label,
                        style = LumaTheme.typography.controlSmall,
                        color = if (selected) t.selectedContent else t.content,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Icon that unfolds horizontally with [reveal] (0..1), read only in measure and placement. */
@Composable
private fun RevealIcon(icon: ImageVector, reveal: State<Float>) {
    val gap = 8.dp
    Box(
        Modifier.layout { measurable, constraints ->
            val p = reveal.value
            val placeable = measurable.measure(constraints)
            val width = ((placeable.width + gap.roundToPx()) * p).roundToInt()
            layout(width, placeable.height) {
                if (p > 0f) {
                    placeable.placeRelativeWithLayer(0, 0) {
                        alpha = p
                        scaleX = 0.7f + 0.3f * p
                        scaleY = 0.7f + 0.3f * p
                    }
                }
            }
        }
    ) {
        LumaIcon(icon, contentDescription = null, size = 20.dp)
    }
}

/**
 * AI Search circle (board 03): 52dp, raised pearl surface, magnifier with sparkle. An action beside
 * the dock, not a fourth destination.
 */
@Composable
fun LumaAiSearchButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Search",
) {
    val dock = LumaTheme.layout.dock
    LumaSurface(
        modifier = modifier.size(dock.searchSize),
        shape = LumaTheme.shapes.circle,
        color = LumaTheme.colors.surfaceRaised,
        elevation = LumaElevationLevel.Floating,
    ) {
        Box(
            Modifier.size(dock.searchSize)
                .lumaClickable(shape = LumaTheme.shapes.circle, onClick = onClick)
                .semantics { this.contentDescription = contentDescription },
            contentAlignment = Alignment.Center,
        ) {
            LumaIcon(LumaIcons.SearchSparkle, contentDescription = null, size = 26.dp)
        }
    }
}

package app.luma.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.luma.core.common.automation.AutomationTag
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.foundation.lumaNode
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaElevationLevel
import app.luma.designsystem.theme.LumaMotion
import app.luma.designsystem.theme.LumaTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * A root destination. The horizontal dock shows only the active one's [activeIcon] (spec); the rail
 * shows every destination's icon, [icon] when inactive.
 */
@Immutable
data class LumaDockItem(
    val label: String,
    val activeIcon: ImageVector,
    val icon: ImageVector = activeIcon,
)

/** The three permanent destinations, in order. */
object LumaDockDefaults {
    val Items =
        listOf(
            LumaDockItem("All", LumaIcons.ImageFilled, LumaIcons.Image),
            LumaDockItem("Folders", LumaIcons.FolderFilled, LumaIcons.Folder),
            LumaDockItem("Explore", LumaIcons.CompassFilled, LumaIcons.Compass),
        )
}

/**
 * Where the dock sits (adaptive-layouts.md 3). The rail is the same component as the dock, stood up
 * at the start edge: one active destination, a sand pill and the same switch physics. Pick it with
 * [app.luma.designsystem.foundation.LumaWindowInfo.dockOrientation].
 */
enum class LumaDockOrientation {
    /** Bottom dock: 56 high, at least 204 wide, AI Search circle 8dp to its end. */
    Horizontal,
    /** Start-edge rail: 64 wide, 52 x 52 items, AI Search circle 12dp below the pill. */
    Vertical,
}

/**
 * Root navigation: one compact floating shell for the three destinations and a distinct Search
 * action after an inset divider. The adaptive rail keeps its separate Search circle.
 *
 * Horizontal geometry: 60dp high, at least 204dp of destinations (grows for labels, never
 * truncates), 60dp targets per item. Place it 12dp above the system navigation inset.
 *
 * Vertical (rail) geometry: 64dp wide, 6dp padding, 52 x 52 items (20dp icon plus an 11/14 label),
 * vertically centred, 12dp from the start edge after the cutout inset; root content starts at
 * [app.luma.designsystem.theme.LumaDockSpec.railContentStart]. At font scale 2.0 the rail labels
 * hide (icons and content descriptions stay).
 *
 * Motion (motion.md 8e): the sand pill's two edges are separate springs. The edge leading the
 * direction of travel uses [app.luma.designsystem.theme.LumaSprings.lock] and the trailing edge
 * [app.luma.designsystem.theme.LumaSprings.focus], so the pill stretches a little toward its
 * destination and gathers as it lands, with no overshoot. Both edges and the icon reveal are read
 * in layer or draw only, so a switch recomposes nothing per frame. Reduced motion: the pill jumps.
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
    orientation: LumaDockOrientation = LumaDockOrientation.Horizontal,
    /**
     * Hoisted pill springs, so a dock that is re-created between root scenes still travels from
     * the previous destination instead of snapping. The host owns one instance for the session.
     */
    pillState: LumaDockPillState? = null,
    /**
     * True for the dock on screen. Only the active dock drives the shared springs; cached roots
     * keep their own dock composed (so a tab switch can never show a frame with no dock) but must
     * not write the pill. Everything still draws from the same spring values, in identical
     * geometry, so the visible dock is the same object to the eye.
     */
    active: Boolean = true,
) {
    val dock = LumaTheme.layout.dock
    val pill = pillState ?: remember { LumaDockPillState() }
    when (orientation) {
        LumaDockOrientation.Horizontal ->
            BoxWithConstraints(modifier) {
                val textMeasurer = rememberTextMeasurer()
                val style = LumaTheme.typography.controlSmall
                val density = LocalDensity.current
                val labelWidth =
                    remember(items, style, density, textMeasurer) {
                        items.sumOf {
                            textMeasurer.measure(AnnotatedString(it.label), style).size.width
                        }
                    }
                // Decide once per window/type change, never from animation progress. At large
                // font scale the icon rail vocabulary preserves every destination without clipping.
                val labeledWidth =
                    with(density) { labelWidth.toDp() } +
                        (28.dp + 20.dp) * items.size +
                        dock.innerPadding * 2 +
                        dock.searchSize +
                        9.dp
                val showLabels = labeledWidth <= maxWidth
                LumaSurface(
                    shape = LumaTheme.shapes.pill,
                    color = LumaTheme.components.dock.container,
                    elevation = LumaElevationLevel.Floating,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LumaDockBar(selectedIndex, onSelect, items, showLabels, pill, active)
                        val divider = LumaTheme.colors.divider
                        Spacer(
                            Modifier.width(9.dp).height(24.dp).drawBehind {
                                val x = size.width / 2f
                                drawLine(divider, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                            }
                        )
                        DockSearchTarget(onSearch, searchContentDescription, searchModifier)
                    }
                }
            }
        LumaDockOrientation.Vertical ->
            Column(
                modifier,
                verticalArrangement = Arrangement.spacedBy(dock.railSearchGap),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LumaDockRail(selectedIndex, onSelect, items, pill, active)
                LumaAiSearchButton(
                    onClick = onSearch,
                    contentDescription = searchContentDescription,
                    modifier = searchModifier,
                )
            }
    }
}

/**
 * The active pill's two edges along the dock's axis (px, in the bar's content coordinates). Targets
 * are written from placement, never from composition; the edges are read in draw only.
 */
@Stable
class LumaDockPillState {
    private val bounds = mutableStateMapOf<Int, Pair<Float, Float>>()

    fun placed(index: Int, start: Float, length: Int) {
        bounds[index] = start to start + length
    }

    val start = Animatable(0f)
    val end = Animatable(0f)
    /** State, so the first snap redraws the bar that skipped the pill before it was placed. */
    var ready by mutableStateOf(false)

    /**
     * Follows the targets until cancelled. Each edge animation is launched, not awaited, so a new
     * target retargets the running springs from their current value and velocity.
     */
    suspend fun follow(motion: LumaMotion, selectedIndex: Int) = coroutineScope {
        snapshotFlow { bounds[selectedIndex] }
            .collect { target ->
                val (s, e) = target ?: return@collect
                if (!ready || motion.reduced) {
                    start.snapTo(s)
                    end.snapTo(e)
                    ready = true
                    return@collect
                }
                // The edge leading the travel locks on; the trailing edge follows on focus.
                val forward = s > start.value
                val lead = motion.dockLead
                val trail = motion.dockSwitch
                launch { start.animateEdge(s, if (forward) trail else lead) }
                launch { end.animateEdge(e, if (forward) lead else trail) }
            }
    }

    private suspend fun Animatable<Float, AnimationVector1D>.animateEdge(
        target: Float,
        spec: FiniteAnimationSpec<Float>,
    ) {
        animateTo(target, spec)
    }
}

@Composable
private fun LumaDockBar(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    items: List<LumaDockItem>,
    showLabels: Boolean,
    pill: LumaDockPillState,
    active: Boolean,
) {
    val dock = LumaTheme.layout.dock
    val t = LumaTheme.components.dock
    val motion = LumaTheme.motion
    val view = LocalView.current
    LaunchedEffect(pill, motion, selectedIndex, active) {
        if (active) pill.follow(motion, selectedIndex)
    }
    // The wash is the sand pill's own height, behind the icon and label. A full-target oval over a
    // 60dp tab reads as a generic ripple; this reads as the destination's pill deepening under the
    // finger, and its edges sit exactly where the selected pill will land.
    val pillShape = LumaTheme.shapes.pill
    val itemIndication =
        remember(dock, pillShape) {
            LumaIndication.tab(pillShape, (dock.height - dock.activePillHeight) / 2)
        }

    Box {
        Row(
            Modifier.widthIn(min = dock.width)
                .height(dock.height)
                .drawBehind {
                    if (!pill.ready) return@drawBehind
                    val inset = (size.height - dock.activePillHeight.toPx()) / 2f
                    val h = size.height - inset * 2f
                    // Item positions are inside the bar's horizontal padding; draw space is outside
                    // it.
                    val pad = dock.innerPadding.toPx()
                    drawRoundRect(
                        t.selectedContainer,
                        topLeft = Offset(pad + pill.start.value, inset),
                        size = Size(pill.end.value - pill.start.value, h),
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
                            pill.placed(index, c.positionInParent().x, c.size.width)
                        }
                        .semantics { contentDescription = item.label }
                        .lumaNode(
                            id = AutomationTag.dock(index),
                            label = item.label,
                            role = "tab",
                            onClick = { onSelect(index) },
                        )
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            interactionSource = null,
                            indication = itemIndication,
                            onClick = {
                                // A tap on the active destination is the reselect gesture: the host
                                // animates that root's list to the top. It is never a no-op tap.
                                if (!selected)
                                    view.playSoundEffect(android.view.SoundEffectConstants.CLICK)
                                onSelect(index)
                            },
                        )
                        .padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showLabels) {
                        RevealIcon(item.activeIcon, reveal)
                        val labelShift = with(LocalDensity.current) { 14.dp.toPx() }
                        val direction =
                            if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else -1f
                        LumaText(
                            item.label,
                            modifier =
                                Modifier.graphicsLayer {
                                    translationX = direction * labelShift * (1f - reveal.value)
                                },
                            style = LumaTheme.typography.controlSmall,
                            color = if (selected) t.selectedContent else t.content,
                            maxLines = 1,
                        )
                    } else {
                        LumaIcon(
                            if (selected) item.activeIcon else item.icon,
                            contentDescription = null,
                            tint = if (selected) t.selectedContent else t.content,
                            size = 22.dp,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The rail: the dock pill stood up. Every item shows its icon and label; the sand pill travels
 * vertically on the same two-edge springs.
 */
@Composable
private fun LumaDockRail(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    items: List<LumaDockItem>,
    pill: LumaDockPillState,
    active: Boolean,
) {
    val dock = LumaTheme.layout.dock
    val t = LumaTheme.components.dock
    val motion = LumaTheme.motion
    val view = LocalView.current
    LaunchedEffect(pill, motion, selectedIndex, active) {
        if (active) pill.follow(motion, selectedIndex)
    }
    val showLabels = LocalDensity.current.fontScale < 2f
    val itemShape = LumaTheme.shapes.control
    val indication = remember(itemShape) { LumaIndication.tab(itemShape, 0.dp) }
    val radius = LumaTheme.shapes.controlRadius

    LumaSurface(
        shape = LumaTheme.shapes.pill,
        color = t.container,
        elevation = LumaElevationLevel.Floating,
    ) {
        Column(
            Modifier.width(dock.railWidth)
                .drawBehind {
                    if (!pill.ready) return@drawBehind
                    val pad = dock.innerPadding.toPx()
                    val w = size.width - pad * 2f
                    drawRoundRect(
                        t.selectedContainer,
                        topLeft = Offset(pad, pad + pill.start.value),
                        size = Size(w, pill.end.value - pill.start.value),
                        cornerRadius = CornerRadius(radius.toPx()),
                    )
                }
                .padding(dock.innerPadding)
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                Column(
                    Modifier.size(dock.railItem)
                        .onPlaced { c ->
                            pill.placed(index, c.positionInParent().y, c.size.height)
                        }
                        .semantics { contentDescription = item.label }
                        .lumaNode(
                            id = AutomationTag.dock(index),
                            label = item.label,
                            role = "tab",
                            onClick = { onSelect(index) },
                        )
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            interactionSource = null,
                            indication = indication,
                            onClick = {
                                // See the horizontal dock: an active-tab tap is a reselect.
                                if (!selected)
                                    view.playSoundEffect(android.view.SoundEffectConstants.CLICK)
                                onSelect(index)
                            },
                        ),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val tint = if (selected) t.selectedContent else t.content
                    LumaIcon(
                        if (selected) item.activeIcon else item.icon,
                        contentDescription = null,
                        tint = tint,
                        size = 20.dp,
                    )
                    if (showLabels) {
                        Spacer(Modifier.height(2.dp))
                        LumaText(
                            item.label,
                            style = LumaTheme.typography.badge,
                            color = tint,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** Fixed icon slot: animation changes only its layer, never the neighbouring tab's bounds. */
@Composable
private fun RevealIcon(icon: ImageVector, reveal: State<Float>) {
    Box(Modifier.width(28.dp)) {
        Box(
            Modifier.graphicsLayer {
                val p = reveal.value
                alpha = p
                scaleX = 0.85f + 0.15f * p
                scaleY = 0.85f + 0.15f * p
            }
        ) {
            LumaIcon(icon, contentDescription = null, size = 20.dp)
        }
    }
}

/**
 * AI Search circle (board 03): 56dp, raised pearl surface, magnifier with sparkle. An action beside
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
        DockSearchTarget(onClick, contentDescription)
    }
}

/** Shared target keeps the AI readiness ring attached to Search in both dock orientations. */
@Composable
private fun DockSearchTarget(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.size(LumaTheme.layout.dock.searchSize)
            .lumaClickable(shape = LumaTheme.shapes.circle, onClick = onClick)
            .lumaNode(
                id = AutomationTag.DOCK_SEARCH,
                label = contentDescription,
                role = "button",
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        LumaIcon(LumaIcons.SearchSparkle, contentDescription = null, size = 24.dp)
    }
}

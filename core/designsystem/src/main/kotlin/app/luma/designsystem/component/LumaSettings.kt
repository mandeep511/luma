package app.luma.designsystem.component

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaArrival
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaArrival
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.foundation.lumaProbe
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LocalLumaColors
import app.luma.designsystem.theme.LocalLumaMotion
import app.luma.designsystem.theme.LumaColors
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaElevationLevel
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// Settings components (docs/design/settings.md section 4). Generic and token-based; the settings
// feature owns copy, values and storage. Performance contract (settings.md 12): every value is a
// lambda or a State read in its own leaf or in draw, so a value change recomposes one leaf.

/** Shared default for "not changed from default"; one instance so default callers skip. */
val LumaNotChanged: () -> Boolean = { false }

/** Settings row metrics (settings.md 3.1). */
object LumaSettingDefaults {
    val SingleLineHeight: Dp = 56.dp
    val TwoLineHeight: Dp = 72.dp
    val HorizontalPadding: Dp = 16.dp
    val VerticalPadding: Dp = 12.dp
    /** Gap above a stacked control (segmented, theme, grid, battery). */
    val StackedGap: Dp = 10.dp
    /** Change dot: 6dp bronze circle, 6dp before the label, in the start margin. */
    val ChangeDot: Dp = 6.dp
    val ChangeDotGap: Dp = 6.dp
    /** Disabled label opacity (in secondary content). */
    const val DISABLED_ALPHA = 0.72f
}

/**
 * The setting row (settings.md 3.1): optional leading icon well (root only), change dot, label,
 * subtitle (what is true now), and a trailing control; [below] stacks a control under the text
 * (segmented, theme, grid, battery).
 *
 * - Heights: 56dp single line, 72dp with a subtitle; grows with font scale, never clips.
 * - The whole row is the target (at least 48dp); a trailing control stays separately reachable.
 * - Long-press ([onLongClick]) opens the reset sheet ("Reset to default").
 * - Disabled: label at 72% in secondary, no press; put the reason in the subtitle.
 *
 * Performance: [liveSubtitle] is read in its own leaf text and [changed] only in draw (the dot) and
 * semantics, so a value change recomposes the subtitle leaf at most and a changed flip only
 * redraws. Pass remembered lambdas (for example `{ state.value }`).
 *
 * @param subtitle a static subtitle; [liveSubtitle] wins when both are set.
 * @param changedLabel appended for TalkBack when [changed] is true.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LumaSettingRow(
    label: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    liveSubtitle: (() -> String?)? = null,
    changed: () -> Boolean = LumaNotChanged,
    leadingIcon: ImageVector? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    changedLabel: String = "Changed from default",
    trailing: (@Composable () -> Unit)? = null,
    below: (@Composable () -> Unit)? = null,
) {
    lumaProbe("LumaSettingRow")
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    val accent = colors.accent
    val currentChanged by rememberUpdatedState(changed)
    val click =
        if (onClick != null || onLongClick != null) {
            Modifier.lumaClickable(
                enabled = enabled,
                role = role,
                onLongClickLabel = onLongClickLabel,
                onLongClick = if (enabled) onLongClick else null,
                onClick = onClick ?: {},
            )
        } else Modifier
    val hasSubtitle = subtitle != null || liveSubtitle != null
    Column(
        modifier
            .fillMaxWidth()
            .then(click)
            .heightIn(
                min =
                    if (hasSubtitle) LumaSettingDefaults.TwoLineHeight
                    else LumaSettingDefaults.SingleLineHeight
            )
            .semantics { if (currentChanged()) stateDescription = changedLabel }
            .padding(
                horizontal = LumaSettingDefaults.HorizontalPadding,
                vertical = LumaSettingDefaults.VerticalPadding,
            ),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leadingIcon != null) {
                LumaIconWell(leadingIcon, size = 40.dp)
                Spacer(Modifier.width(16.dp))
            }
            Column(
                Modifier.weight(1f).drawBehind {
                    // The dot sits in the start margin, so a changed flip never shifts the label.
                    if (currentChanged()) {
                        val r = LumaSettingDefaults.ChangeDot.toPx() / 2f
                        val x = -(LumaSettingDefaults.ChangeDotGap.toPx() + r)
                        val cx = if (layoutDirection == LayoutDirection.Rtl) size.width - x else x
                        drawCircle(accent, r, Offset(cx, 11.dp.toPx()))
                    }
                }
            ) {
                if (label.isNotEmpty()) {
                    LumaText(
                        label,
                        style = type.controlRegular,
                        color =
                            when {
                                !enabled ->
                                    colors.contentSecondary.copy(
                                        alpha = LumaSettingDefaults.DISABLED_ALPHA
                                    )
                                danger -> colors.error
                                else -> colors.content
                            },
                    )
                }
                if (liveSubtitle != null) SettingSubtitleLeaf(liveSubtitle)
                else if (subtitle != null) {
                    LumaText(subtitle, style = type.body, color = colors.contentSecondary)
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(16.dp))
                trailing()
            }
        }
        if (below != null) {
            Spacer(Modifier.height(LumaSettingDefaults.StackedGap))
            below()
        }
    }
}

/** The only scope that reads a live subtitle, so a value change recomposes this leaf alone. */
@Composable
private fun SettingSubtitleLeaf(subtitle: () -> String?) {
    lumaProbe("LumaSettingSubtitle")
    val text = subtitle() ?: return
    LumaText(text, style = LumaTheme.typography.body, color = LumaTheme.colors.contentSecondary)
}

/**
 * Switch row: the whole row toggles (role Switch, one TalkBack node with label, subtitle and
 * state), the switch is drawn trailing. Toggle haptics follow the app and system settings.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LumaSettingSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    liveSubtitle: (() -> String?)? = null,
    changed: () -> Boolean = LumaNotChanged,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    changedLabel: String = "Changed from default",
) {
    val view = LocalView.current
    val haptics = LumaTheme.haptics
    val change: (Boolean) -> Unit = {
        haptics.perform(view, if (it) LumaHapticEvent.ToggleOn else LumaHapticEvent.ToggleOff)
        onCheckedChange(it)
    }
    // One pointer handler per row: toggleable, or a combined click (toggle plus long-press reset)
    // carrying the same switch semantics.
    val toggle =
        if (onLongClick != null && enabled) {
            Modifier.combinedClickable(
                    role = Role.Switch,
                    onLongClick = onLongClick,
                    onClick = { change(!checked) },
                )
                .semantics(mergeDescendants = true) {
                    toggleableState = ToggleableState(checked)
                }
        } else {
            Modifier.toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = change,
            )
        }
    LumaSettingRow(
        label = label,
        modifier = modifier.then(toggle),
        subtitle = subtitle,
        liveSubtitle = liveSubtitle,
        changed = changed,
        enabled = enabled,
        role = null,
        changedLabel = changedLabel,
        trailing = { LumaSwitch(checked = checked, onCheckedChange = null, enabled = enabled) },
    )
}

/**
 * Link row: opens a page (chevron), or leaves the app (an accent "Manage access ↗" style label in
 * [externalLabel]). Sheet rows pass neither: the subtitle is the value and the row opens the sheet.
 */
@Composable
fun LumaSettingLinkRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    liveSubtitle: (() -> String?)? = null,
    changed: () -> Boolean = LumaNotChanged,
    leadingIcon: ImageVector? = null,
    externalLabel: String? = null,
    showChevron: Boolean = externalLabel == null,
    danger: Boolean = false,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    LumaSettingRow(
        label = label,
        modifier = modifier,
        subtitle = subtitle,
        liveSubtitle = liveSubtitle,
        changed = changed,
        leadingIcon = leadingIcon,
        danger = danger,
        enabled = enabled,
        onClick = onClick,
        onLongClick = onLongClick,
        trailing =
            when {
                externalLabel != null -> {
                    {
                        LumaText(
                            "$externalLabel ↗",
                            style = LumaTheme.typography.controlSmall,
                            color = if (enabled) colors.accent else colors.contentDisabled,
                            maxLines = 1,
                        )
                    }
                }
                showChevron -> {
                    {
                        LumaIcon(
                            LumaIcons.ChevronRight,
                            contentDescription = null,
                            tint = colors.contentSecondary,
                            size = 24.dp,
                        )
                    }
                }
                else -> null
            },
    )
}

/** Section label (settings.md 2): 14/20 sans medium, secondary, 28dp above and 6dp below. */
@Composable
fun LumaSettingsSection(text: String, modifier: Modifier = Modifier) {
    LumaText(
        text,
        style = LumaTheme.typography.controlSmall,
        color = LumaTheme.colors.contentSecondary,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 6.dp)
                .semantics { heading() },
    )
}

/** Page footnote (caption 12/16, secondary): fixed behaviour stated, not offered as a setting. */
@Composable
fun LumaSettingsFootnote(text: String, modifier: Modifier = Modifier, error: Boolean = false) {
    LumaText(
        text,
        style = LumaTheme.typography.caption,
        color = if (error) LumaTheme.colors.error else LumaTheme.colors.contentSecondary,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/**
 * Collapsed section header (settings.md 2.2, "› Fine-tuning · 3 settings"): 56dp row, a chevron
 * that turns 90 degrees on [LumaSettingsMotion] (graphics layer only) and a change dot when
 * anything inside differs from default. The section's rows are the caller's own lazy items, shown
 * when [expanded]; give them `Modifier.lumaArrival()` so they come into focus instead of growing.
 */
@Composable
fun LumaMoreSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    countLabel: String? = null,
    changed: () -> Boolean = LumaNotChanged,
    expandLabel: String = "Expand",
    collapseLabel: String = "Collapse",
) {
    val colors = LumaTheme.colors
    val accent = colors.accent
    val motion = LumaTheme.motion
    val turn = animateFloatAsState(if (expanded) 1f else 0f, motion.tab, label = "moreChevron")
    val currentChanged by rememberUpdatedState(changed)
    val text = if (countLabel != null) "$title · $countLabel" else title
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = 16.dp)
            .heightIn(min = LumaSettingDefaults.SingleLineHeight)
            .lumaClickable(
                onClickLabel = if (expanded) collapseLabel else expandLabel,
                onClick = onToggle,
            )
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIcon(
            LumaIcons.ChevronRight,
            contentDescription = null,
            tint = colors.contentSecondary,
            modifier = Modifier.graphicsLayer { rotationZ = 90f * turn.value },
        )
        Spacer(Modifier.width(8.dp))
        LumaText(
            text,
            style = LumaTheme.typography.controlSmall,
            color = colors.contentSecondary,
            modifier =
                Modifier.drawBehind {
                    if (currentChanged()) {
                        val r = LumaSettingDefaults.ChangeDot.toPx() / 2f
                        drawCircle(accent, r, Offset(size.width + 10.dp.toPx(), size.height / 2f))
                    }
                },
        )
    }
}

/**
 * The deep-link return pill (settings.md 1.5): "‹ Back to {caller}", centred, 24dp above the
 * gesture area, 44dp visual inside a 48dp target, for the life of the page. Comes into focus on
 * arrival. Place it last in the page's Box, aligned bottom centre.
 */
@Composable
fun LumaReturnPill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .navigationBarsPadding()
            .padding(bottom = 22.dp)
            .lumaArrival(arrival = LumaArrival.Breath)
            .heightIn(min = LumaTheme.layout.minTouchTarget)
            .lumaClickable(shape = LumaTheme.shapes.pill, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        LumaSurface(
            shape = LumaTheme.shapes.pill,
            color = LumaTheme.colors.surfaceRaised,
            elevation = LumaElevationLevel.Floating,
        ) {
            Row(
                Modifier.height(44.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LumaIcon(LumaIcons.ArrowBack, contentDescription = null, size = 18.dp)
                LumaText(label, style = LumaTheme.typography.controlSmall, maxLines = 1)
            }
        }
    }
}

/** Timing of the deep-link highlight (settings.md 1.5 and 6). */
object LumaHighlightDefaults {
    /** Wash and ring run this long in total. */
    const val DURATION_MILLIS = 2600
    /** The wash holds at full strength for this share of [DURATION_MILLIS], then fades. */
    const val HOLD_SHARE = 0.55f
    /** Wash opacity while holding. */
    const val WASH_ALPHA = 0.9f
    /** Ring fade-in (with its 0.98 to 1 scale). */
    const val RING_IN_MILLIS = 200
    /** Reduced motion: a static wash at this opacity and the ring, for [REDUCED_MILLIS]. */
    const val REDUCED_WASH_ALPHA = 0.7f
    const val REDUCED_MILLIS = 3200

    /** Wash opacity at [t] ms into a full-motion highlight. */
    fun washAlpha(t: Float): Float {
        val hold = DURATION_MILLIS * HOLD_SHARE
        return when {
            t < 0f || t >= DURATION_MILLIS -> 0f
            t <= hold -> WASH_ALPHA
            else ->
                WASH_ALPHA *
                    (1f - LumaEasing.Standard.transform((t - hold) / (DURATION_MILLIS - hold)))
        }
    }

    /** Ring opacity at [t] ms: fades in, holds with the wash, fades out with it. */
    fun ringAlpha(t: Float): Float {
        val hold = DURATION_MILLIS * HOLD_SHARE
        return when {
            t < 0f || t >= DURATION_MILLIS -> 0f
            t < RING_IN_MILLIS -> t / RING_IN_MILLIS
            t <= hold -> 1f
            else -> 1f - (t - hold) / (DURATION_MILLIS - hold)
        }
    }

    /** Ring scale at [t] ms: 0.98 to 1 while it fades in. */
    fun ringScale(t: Float): Float =
        if (t >= RING_IN_MILLIS) 1f else 0.98f + 0.02f * (t.coerceAtLeast(0f) / RING_IN_MILLIS)
}

/**
 * Deep-link landing highlight (settings.md 1.5): a sand wash under the row (0.9, holding for the
 * first 55%, fading out by 2600ms) and a 2dp inset bronze ring that fades in (0.98 to 1), holds and
 * fades. Plays once each time [key] changes to a non-null value (the deep link's id); null draws
 * nothing. Reduced motion: a static wash at 0.7 and the ring for 3.2s.
 *
 * One draw node: its clock is a float read in draw only, so the highlight never recomposes the row
 * or the page. Put it before the row's clickable so the wash sits under the content.
 */
fun Modifier.lumaDeepLinkHighlight(key: Any?, shape: Shape = RectangleShape): Modifier =
    this then HighlightElement(key, shape)

private data class HighlightElement(val key: Any?, val shape: Shape) :
    ModifierNodeElement<HighlightNode>() {
    override fun create() = HighlightNode(key, shape)

    override fun update(node: HighlightNode) = node.update(key, shape)

    override fun InspectorInfo.inspectableProperties() {
        name = "lumaDeepLinkHighlight"
        properties["key"] = key
    }
}

private class HighlightNode(private var key: Any?, private var shape: Shape) :
    Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {

    override val shouldAutoInvalidate: Boolean
        get() = false

    /** Milliseconds into the highlight; negative when idle. Read in draw only. */
    private var t by mutableFloatStateOf(-1f)
    private var reduced = false
    private var job: Job? = null
    private var outlineSize = Size.Unspecified
    private var outlineDirection = LayoutDirection.Ltr
    private var outline: Outline? = null
    private var ringOutline: Outline? = null
    private var ring = Stroke(1f)

    override fun onAttach() {
        if (key != null) play()
    }

    fun update(key: Any?, shape: Shape) {
        if (shape != this.shape) {
            this.shape = shape
            outline = null
        }
        if (key == this.key) return
        this.key = key
        if (key != null) play() else stop()
    }

    private fun stop() {
        job?.cancel()
        t = -1f
    }

    private fun play() {
        job?.cancel()
        reduced = currentValueOf(LocalLumaMotion).reduced
        job = coroutineScope.launch {
            if (reduced) {
                t = 0f
                delay(LumaHighlightDefaults.REDUCED_MILLIS.toLong())
            } else {
                val total = LumaHighlightDefaults.DURATION_MILLIS.toFloat()
                animate(
                    0f,
                    total,
                    0f,
                    tween(LumaHighlightDefaults.DURATION_MILLIS, easing = LumaEasing.Linear),
                ) { v, _ ->
                    t = v
                }
            }
            t = -1f
        }
    }

    override fun ContentDrawScope.draw() {
        val time = t
        if (time < 0f) {
            drawContent()
            return
        }
        val colors = currentValueOf(LocalLumaColors)
        val ringWidth = 2.dp.toPx()
        if (outline == null || size != outlineSize || layoutDirection != outlineDirection) {
            outlineSize = size
            outlineDirection = layoutDirection
            outline = shape.createOutline(size, layoutDirection, this)
            ringOutline =
                shape.createOutline(
                    Size(size.width - ringWidth, size.height - ringWidth),
                    layoutDirection,
                    this,
                )
            ring = Stroke(ringWidth)
        }
        val wash =
            if (reduced) LumaHighlightDefaults.REDUCED_WASH_ALPHA
            else LumaHighlightDefaults.washAlpha(time)
        if (wash > 0f) drawOutline(outline!!, colors.accentContainer, alpha = wash)
        drawContent()
        val ringAlpha = if (reduced) 1f else LumaHighlightDefaults.ringAlpha(time)
        if (ringAlpha > 0f) {
            val s = if (reduced) 1f else LumaHighlightDefaults.ringScale(time)
            scale(s, pivot = center) {
                translate(ringWidth / 2f, ringWidth / 2f) {
                    drawOutline(ringOutline!!, colors.accent, alpha = ringAlpha, style = ring)
                }
            }
        }
    }
}

/**
 * A removable row (settings.md 4: connected and excluded folders): list row with a trailing 48dp
 * remove button. Removal is reversible (the caller shows an Undo snackbar).
 */
@Composable
fun LumaRemovableRow(
    title: String,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    leading: (@Composable () -> Unit)? = null,
    removeContentDescription: String = "Remove $title",
    onClick: (() -> Unit)? = null,
) {
    LumaListRow(
        title = title,
        modifier = modifier,
        supporting = supporting,
        leading = leading,
        onClick = onClick,
        trailing = {
            LumaIconButton(
                LumaIcons.Close,
                contentDescription = removeContentDescription,
                onClick = onRemove,
                tint = LumaTheme.colors.contentSecondary,
            )
        },
    )
}

/**
 * Route summary (settings.md 2.4, "Where previews are made"): icon well, one line ("This phone
 * first") and the reason in plain words. Informational; it is not a control.
 */
@Composable
fun LumaRouteSummary(
    icon: ImageVector,
    title: String,
    reason: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = LumaSettingDefaults.TwoLineHeight)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIconWell(icon, size = 40.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            LumaText(title, style = LumaTheme.typography.controlRegular)
            LumaText(
                reason,
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
        }
    }
}

/** One promise line: icon, what goes online, and its limit. */
@Immutable data class LumaPromiseLine(val icon: ImageVector, val text: String, val detail: String)

/**
 * Privacy promise header (settings.md 2.8): serif title, a lead, then one 52dp line per thing the
 * app goes online for. Plain language, no switches.
 */
@Composable
fun LumaPromiseHeader(
    title: String,
    lead: String,
    lines: List<LumaPromiseLine>,
    modifier: Modifier = Modifier,
) {
    val colors = LumaTheme.colors
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        LumaText(
            title,
            style = LumaTheme.typography.section,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(6.dp))
        LumaText(lead, style = LumaTheme.typography.body, color = colors.contentSecondary)
        Spacer(Modifier.height(8.dp))
        lines.forEach { line ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LumaIcon(line.icon, contentDescription = null, tint = colors.accent, size = 20.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    LumaText(line.text, style = LumaTheme.typography.body)
                    LumaText(
                        line.detail,
                        style = LumaTheme.typography.caption,
                        color = colors.contentSecondary,
                    )
                }
            }
        }
    }
}

/**
 * AI readiness header (settings.md 2.2): 56dp ring (4dp stroke, divider track, bronze progress),
 * serif title, the count line and one state line. [progress], [countLine] and [stateLine] are read
 * in draw or in their own leaves (throttle them to 4 Hz and whole photos upstream), so indexing
 * never recomposes the header.
 */
@Composable
fun LumaReadinessHeader(
    title: String,
    progress: () -> Float,
    countLine: () -> String,
    stateLine: () -> String,
    modifier: Modifier = Modifier,
) {
    lumaProbe("LumaReadinessHeader")
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaProgressRing(progress = progress, size = 56.dp, strokeWidth = 4.dp)
        Spacer(Modifier.width(16.dp))
        Column(
            Modifier.weight(1f).semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
            }
        ) {
            LumaText(title, style = type.section)
            LumaLiveText(countLine, type.bodyNumeric, colors.content)
            LumaLiveText(stateLine, type.bodyNumeric, colors.contentSecondary)
        }
    }
}

/**
 * The settings root search field (settings.md 1.4): the open query field with "Search settings".
 * Rank off the main thread and pass ranked results to [LumaSettingsSearchResult] rows with stable
 * keys (the setting key), so the list diffs instead of rebuilding.
 */
@Composable
fun LumaSettingsSearch(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search settings",
    focusRequester: FocusRequester? = null,
    clearContentDescription: String = "Clear search",
) {
    LumaSearchField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.padding(horizontal = 16.dp),
        placeholder = placeholder,
        focusRequester = focusRequester,
        clearContentDescription = clearContentDescription,
    )
}

/**
 * Builds a label with matched ranges highlighted: accent, medium, underlined (colour is never the
 * only cue). [ranges] holds `[start, end)` pairs. Build it once per result in the model (off the
 * main thread), never in composition.
 */
fun lumaMatchHighlight(text: String, ranges: IntArray, colors: LumaColors): AnnotatedString {
    val style =
        SpanStyle(
            color = colors.accent,
            fontWeight = FontWeight.Medium,
            textDecoration = TextDecoration.Underline,
        )
    return buildAnnotatedString {
        append(text)
        var i = 0
        while (i + 1 < ranges.size) {
            val start = ranges[i].coerceIn(0, text.length)
            val end = ranges[i + 1].coerceIn(start, text.length)
            if (end > start) addStyle(style, start, end)
            i += 2
        }
    }
}

/**
 * A settings search result (settings.md 1.4): caption path, the label with matches highlighted, the
 * current value, and for switches an inline switch so "turn X off" finishes in search. Tapping the
 * row deep-links to the setting.
 */
@Composable
fun LumaSettingsSearchResult(
    path: String,
    label: AnnotatedString,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    switchChecked: Boolean? = null,
    onSwitchChange: ((Boolean) -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = LumaSettingDefaults.TwoLineHeight)
            .lumaClickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            LumaText(path, style = type.caption, color = colors.contentSecondary, maxLines = 1)
            LumaText(label, style = type.controlRegular)
            if (value != null) LumaText(value, style = type.body, color = colors.contentSecondary)
        }
        if (switchChecked != null && onSwitchChange != null) {
            Spacer(Modifier.width(16.dp))
            LumaSwitch(checked = switchChecked, onCheckedChange = onSwitchChange)
        }
    }
}

/**
 * Empty search (settings.md 1.4): "No setting matches …", a hint, and suggestion chips that run a
 * new query.
 */
@Composable
fun LumaSettingsSearchEmpty(
    title: String,
    body: String,
    suggestions: List<String>,
    onSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp)) {
        LumaText(title, style = LumaTheme.typography.section)
        Spacer(Modifier.height(6.dp))
        LumaText(body, style = LumaTheme.typography.body, color = LumaTheme.colors.contentSecondary)
        Spacer(Modifier.height(12.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            suggestions.forEach { s ->
                LumaFilterChip(label = s, selected = false, onSelectedChange = { onSuggestion(s) })
            }
        }
    }
}

// Async rows (settings.md 3.5)

/**
 * A value slot that may still be measuring: a skeleton line until [value] returns non-null, then
 * the value cross-fades in, in the same fixed-width slot (tabular figures), so nothing shifts. The
 * value is read in its own leaf; the slot recomposes once, on the measured transition.
 */
@Composable
fun LumaAsyncValue(
    value: () -> String?,
    modifier: Modifier = Modifier,
    minWidth: Dp = 56.dp,
    color: Color = LumaTheme.colors.content,
) {
    val currentValue by rememberUpdatedState(value)
    val measured by remember { derivedStateOf { currentValue() != null } }
    val reveal =
        animateFloatAsState(
            if (measured) 1f else 0f,
            LumaTheme.motion.opacity(tween(240, easing = LumaEasing.Standard)),
            label = "asyncValue",
        )
    // The skeleton leaves composition once the value has fully faded in (one recomposition), so
    // its shimmer stops; the cross-fade itself is graphics-layer alpha only.
    var skeletonGone by remember { mutableStateOf(false) }
    LaunchedEffect(measured) {
        if (measured) {
            snapshotFlow { reveal.value }.first { it >= 1f }
            skeletonGone = true
        } else {
            skeletonGone = false
        }
    }
    Box(modifier.widthIn(min = minWidth), contentAlignment = Alignment.CenterEnd) {
        if (!skeletonGone) {
            LumaSkeletonLine(Modifier.graphicsLayer { alpha = 1f - reveal.value }, width = 44.dp)
        }
        if (measured) {
            Box(Modifier.graphicsLayer { alpha = reveal.value }) {
                AsyncValueLeaf(currentValue, color)
            }
        }
    }
}

@Composable
private fun AsyncValueLeaf(value: () -> String?, color: Color) {
    lumaProbe("LumaAsyncValue")
    LumaText(
        value().orEmpty(),
        style = LumaTheme.typography.bodyNumeric,
        color = color,
        maxLines = 1,
    )
}

/**
 * An in-row action that runs work (settings.md 3.5 "Clearing a cache"): shows [busyLabel] and is
 * disabled while [busy]; the result is reported by the caller (snackbar), never by the button.
 */
@Composable
fun LumaAsyncAction(
    label: String,
    busyLabel: String,
    busy: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    LumaButton(
        text = if (busy) busyLabel else label,
        onClick = onClick,
        modifier = modifier,
        style = if (destructive && !busy) LumaButtonStyle.Destructive else LumaButtonStyle.Text,
        size = LumaButtonSize.Compact,
        enabled = enabled && !busy,
    )
}

/**
 * A trailing 24dp progress ring that is also Cancel (settings.md 3.5 "Model download"), in a 48dp
 * target. [progress] is read in draw only.
 */
@Composable
fun LumaProgressCancel(
    progress: () -> Float,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Cancel download",
) {
    val colors = LumaTheme.colors
    val stop = colors.accent
    Box(
        modifier
            .size(LumaTheme.layout.minTouchTarget)
            .lumaClickable(shape = LumaTheme.shapes.circle, onClick = onCancel)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        LumaProgressRing(progress = progress, size = 24.dp, strokeWidth = 2.dp)
        Spacer(
            Modifier.size(8.dp).drawWithCache {
                val r = 1.5.dp.toPx()
                onDrawBehind {
                    drawRoundRect(stop, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
                }
            }
        )
    }
}

/** Status dot shapes (settings.md 2.4): never colour alone. */
enum class LumaStatusDot {
    /** Filled: ready. */
    Ready,
    /** Ring: offline or off. */
    Off,
    /** Diamond: a problem (key rejected). */
    Problem,
    /** Slashed ring: unavailable on this phone. */
    Unavailable,
}

/** 10dp status dot drawn by shape; colour follows the meaning (success, secondary, error). */
@Composable
fun LumaStatusDotMark(dot: LumaStatusDot, modifier: Modifier = Modifier) {
    val colors = LumaTheme.colors
    val color =
        when (dot) {
            LumaStatusDot.Ready -> colors.success
            LumaStatusDot.Off,
            LumaStatusDot.Unavailable -> colors.contentSecondary
            LumaStatusDot.Problem -> colors.error
        }
    Spacer(
        modifier.size(10.dp).drawWithCache {
            val w = 1.5.dp.toPx()
            val r = size.minDimension / 2f
            val ring = Stroke(w)
            val diamond =
                androidx.compose.ui.graphics.Path().apply {
                    moveTo(r, 0f)
                    lineTo(size.width, r)
                    lineTo(r, size.height)
                    lineTo(0f, r)
                    close()
                }
            onDrawBehind {
                when (dot) {
                    LumaStatusDot.Ready -> drawCircle(color, r)
                    LumaStatusDot.Off -> drawCircle(color, r - w / 2f, style = ring)
                    LumaStatusDot.Problem -> drawPath(diamond, color)
                    LumaStatusDot.Unavailable -> {
                        drawCircle(color, r - w / 2f, style = ring)
                        drawLine(
                            color,
                            Offset(size.width * 0.15f, size.height * 0.85f),
                            Offset(size.width * 0.85f, size.height * 0.15f),
                            w,
                            StrokeCap.Round,
                        )
                    }
                }
            }
        }
    )
}

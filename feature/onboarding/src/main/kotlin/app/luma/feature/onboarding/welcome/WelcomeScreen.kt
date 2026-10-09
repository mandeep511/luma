package app.luma.feature.onboarding.welcome

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.R
import app.luma.feature.onboarding.flow.OnboardingStep
import app.luma.feature.onboarding.ui.OnboardingTokens
import kotlin.math.abs

private enum class WelcomePanel {
    None,
    Welcome,
    WelcomeBack,
    Access,
}

private fun panelFor(step: OnboardingStep): WelcomePanel =
    when (step) {
        OnboardingStep.Welcome -> WelcomePanel.Welcome
        OnboardingStep.WelcomeBack -> WelcomePanel.WelcomeBack
        OnboardingStep.Access,
        OnboardingStep.AwaitingSystem -> WelcomePanel.Access
        OnboardingStep.Loading,
        is OnboardingStep.Handoff,
        is OnboardingStep.Done -> WelcomePanel.None
    }

private fun isCompact(step: OnboardingStep): Boolean =
    step == OnboardingStep.Access ||
        step == OnboardingStep.AwaitingSystem ||
        step is OnboardingStep.Handoff

/** Plain (non-snapshot) layout memory: the Welcome panel height that sized the wall. */
private class WallLayoutMemo {
    var basePanelPx = -1
}

private const val COMPACT_MS = 420
private const val COMPACT_REDUCED_MS = 240
private const val PANEL_IN_MS = 240
private const val PANEL_OUT_MS = 200
private const val PANEL_REDUCED_MS = 120

/**
 * Welcome, Welcome back and the access explainer (first-run.md §4, §5.1, §12): the salon wall on
 * top, the panel bottom-aligned. Static composition: a step switch swaps the panel once; the wall's
 * compaction is a graphics-layer read of one [Animatable]. Blocks touches to whatever lies below.
 *
 * [Handoff][OnboardingStep.Handoff] keeps only the compacted wall (no ground, no panel) so the grid
 * and the hang overlay show through; [Loading][OnboardingStep.Loading] draws the canvas only.
 */
@Composable
fun WelcomeScreen(
    step: OnboardingStep,
    apiLevel: Int,
    wallPlacement: WallPlacement,
    onShowMyPhotos: () -> Unit,
    onChooseAccess: () -> Unit,
    onNotNow: () -> Unit,
    onStartFresh: () -> Unit,
    onPrivacy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LumaTheme.motion.reduced
    val compact = isCompact(step)
    val showWall = step != OnboardingStep.Loading && step !is OnboardingStep.Done
    val panel = panelFor(step)
    val compaction = remember { Animatable(if (compact) 1f else 0f) }
    LaunchedEffect(compact) {
        val ms = if (reduced) COMPACT_REDUCED_MS else COMPACT_MS
        compaction.animateTo(if (compact) 1f else 0f, tween(ms, easing = LumaEasing.Standard))
    }
    val memo = remember { WallLayoutMemo() }
    val risePx = with(LocalDensity.current) { 12.dp.roundToPx() }
    val ground =
        if (step is OnboardingStep.Handoff || step is OnboardingStep.Done) Modifier
        else Modifier.background(LumaTheme.colors.canvas)

    Layout(
        modifier =
            modifier
                .fillMaxSize()
                .then(ground)
                // During the hand-off the grid underneath is live ("the ninth tile onward have been
                // touchable since 0 ms", first-run.md §6.1): nothing here may consume touches.
                .then(if (step is OnboardingStep.Handoff) Modifier else Modifier.blockTouches())
                .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.navigationBars)),
        content = {
            if (showWall) WelcomeWall(Modifier.layoutId(WALL))
            AnimatedContent(
                targetState = panel,
                modifier = Modifier.layoutId(PANEL),
                contentAlignment = Alignment.BottomStart,
                transitionSpec = {
                    if (reduced) {
                        fadeIn(tween(PANEL_REDUCED_MS)) togetherWith
                            fadeOut(tween(PANEL_REDUCED_MS)) using
                            null
                    } else {
                        (fadeIn(tween(PANEL_IN_MS, delayMillis = 60)) +
                            slideInVertically(tween(PANEL_IN_MS, easing = LumaEasing.Standard)) {
                                risePx
                            }) togetherWith fadeOut(tween(PANEL_OUT_MS)) using null
                    }
                },
                label = "welcome-panel",
            ) { target ->
                when (target) {
                    WelcomePanel.None -> Spacer(Modifier.fillMaxWidth())
                    WelcomePanel.Welcome -> WelcomeContent(onShowMyPhotos)
                    WelcomePanel.WelcomeBack -> WelcomeBackContent(onStartFresh, onShowMyPhotos)
                    WelcomePanel.Access ->
                        AccessContent(apiLevel, onNotNow, onChooseAccess, onPrivacy)
                }
            }
        },
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val panelPlaceable =
            measurables
                .first { it.layoutId == PANEL }
                .measure(Constraints(maxWidth = w, maxHeight = h))
        val wallMeasurable = measurables.firstOrNull { it.layoutId == WALL }
        val panelH = panelPlaceable.height
        if (!compact) memo.basePanelPx = panelH
        val top = WallGeometry.TOP_DP.dp.toPx()
        val gap = 24.dp.toPx()
        val lift = WallGeometry.COMPACT_LIFT_DP.dp.toPx()
        val widthDp = w / density
        val scale =
            if (memo.basePanelPx >= 0) {
                WallGeometry.scaleFor(widthDp, (h - memo.basePanelPx - top - gap) / density)
            } else {
                // Started on the access step: size the wall so its compacted form clears the panel.
                val availDp = (h - panelH - top - gap + lift) / density
                WallGeometry.scaleFor(widthDp, availDp / WallGeometry.COMPACT_SCALE)
            }
        val wallW = (WallGeometry.WIDTH_DP * scale * density).toInt()
        val wallH = (WallGeometry.HEIGHT_DP * scale * density).toInt()
        val wallPlaceable =
            if (wallMeasurable != null && scale > 0f)
                wallMeasurable.measure(Constraints.fixed(wallW, wallH))
            else null
        layout(w, h) {
            val panelTop = h - panelH
            panelPlaceable.place(0, panelTop)
            if (wallPlaceable == null) {
                wallPlacement.hide()
                return@layout
            }
            val x = (w - wallW) / 2
            val y = top.toInt()
            val origin = coordinates?.positionInRoot() ?: Offset.Zero
            wallPlacement.rootOffset = origin + Offset(x.toFloat(), y.toFloat())
            wallPlacement.widthPx = wallW.toFloat()
            wallPlacement.unitPx = wallW / WallGeometry.WIDTH_DP
            wallPlacement.scale = scale
            wallPlacement.rtl = layoutDirection == LayoutDirection.Rtl
            // When the compacted wall would still meet the access panel (small screens, large
            // fonts), it fades away as it compacts: panel copy wins over the wall (§14).
            val compactBottom = y + wallH * WallGeometry.COMPACT_SCALE - lift
            val clashes = compact && compactBottom > panelTop - 8.dp.toPx()
            wallPlaceable.placeWithLayer(x, y) {
                val raw = compaction.value
                val c: Float
                var a: Float
                if (reduced) {
                    // Crossfade instead of travel: fade out, snap, fade back in.
                    c = if (raw < 0.5f) 0f else 1f
                    a = abs(1f - 2f * raw)
                } else {
                    c = raw
                    a = 1f
                }
                if (clashes) a *= 1f - raw
                val s = lerp(1f, WallGeometry.COMPACT_SCALE, c)
                transformOrigin = TransformOrigin(0.5f, 0f)
                scaleX = s
                scaleY = s
                translationY = -lift * c
                alpha = a
                wallPlacement.layerScale = s
                wallPlacement.layerTranslationY = translationY
                wallPlacement.layerAlpha = a
                wallPlacement.compaction = raw
            }
        }
    }
}

private const val WALL = "wall"
private const val PANEL = "panel"

/** Consumes every pointer change that reaches the welcome, so nothing underneath sees it. */
private fun Modifier.blockTouches(): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val changes = awaitPointerEvent(PointerEventPass.Main).changes
                for (i in changes.indices) changes[i].consume()
            }
        }
    }

private val PanelMargin = 16.dp
private val ButtonHeight = 56.dp

@Composable
private fun MarkSlot() {
    val shape = LumaTheme.shapes.control
    Spacer(
        Modifier.size(40.dp)
            .clearAndSetSemantics {}
            .background(OnboardingTokens.wallMat, shape)
            .border(LumaTheme.layout.hairline, LumaTheme.colors.divider, shape)
    )
}

@Composable
private fun WelcomeContent(onShowMyPhotos: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(start = PanelMargin, end = PanelMargin, bottom = 16.dp)
    ) {
        MarkSlot()
        Spacer(Modifier.height(20.dp))
        LumaText(
            stringResource(R.string.onb_welcome_wordmark),
            style = OnboardingTokens.brand,
            color = LumaTheme.colors.content,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(6.dp))
        LumaText(
            stringResource(R.string.onb_welcome_line),
            style = LumaTheme.typography.controlRegular,
            color = LumaTheme.colors.contentSecondary,
        )
        Spacer(Modifier.height(32.dp))
        LumaButton(
            text = stringResource(R.string.onb_welcome_show_my_photos),
            onClick = onShowMyPhotos,
            modifier = Modifier.fillMaxWidth().height(ButtonHeight),
        )
    }
}

@Composable
private fun WelcomeBackContent(onStartFresh: () -> Unit, onShowMyPhotos: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(start = PanelMargin, end = PanelMargin, bottom = 16.dp)
    ) {
        MarkSlot()
        Spacer(Modifier.height(20.dp))
        LumaText(
            stringResource(R.string.onb_welcome_back_headline),
            style = OnboardingTokens.brand,
            color = LumaTheme.colors.content,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(10.dp))
        LumaText(
            stringResource(R.string.onb_welcome_back_body),
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.widthIn(max = 380.dp),
        )
        Spacer(Modifier.height(32.dp))
        ActionRow(
            quiet = stringResource(R.string.onb_welcome_start_fresh),
            onQuiet = onStartFresh,
            primary = stringResource(R.string.onb_welcome_show_my_photos),
            onPrimary = onShowMyPhotos,
        )
    }
}

@Composable
private fun AccessContent(
    apiLevel: Int,
    onNotNow: () -> Unit,
    onChooseAccess: () -> Unit,
    onPrivacy: () -> Unit,
) {
    val allowDesc = stringResource(R.string.onb_access_choice_allow_desc)
    val choices =
        if (apiLevel >= 34)
            listOf(
                PermissionChoice(stringResource(R.string.onb_access_choice_allow_all), allowDesc),
                PermissionChoice(
                    stringResource(R.string.onb_access_choice_select),
                    stringResource(R.string.onb_access_choice_select_desc),
                ),
                PermissionChoice(
                    stringResource(R.string.onb_access_choice_deny),
                    stringResource(R.string.onb_access_choice_deny_desc),
                ),
            )
        else
            listOf(
                PermissionChoice(stringResource(R.string.onb_access_choice_allow), allowDesc),
                PermissionChoice(
                    stringResource(R.string.onb_access_choice_deny),
                    stringResource(R.string.onb_access_choice_deny_desc),
                ),
            )
    Column(Modifier.fillMaxWidth().padding(start = PanelMargin, end = PanelMargin, bottom = 4.dp)) {
        LumaText(
            stringResource(R.string.onb_access_headline),
            style = LumaTheme.typography.headline,
            color = LumaTheme.colors.content,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        LumaText(
            stringResource(R.string.onb_access_body),
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.widthIn(max = 380.dp),
        )
        Spacer(Modifier.height(20.dp))
        LumaPermissionChoices(choices)
        Spacer(Modifier.height(24.dp))
        ActionRow(
            quiet = stringResource(R.string.onb_access_not_now),
            onQuiet = onNotNow,
            primary = stringResource(R.string.onb_access_choose),
            onPrimary = onChooseAccess,
        )
        Spacer(Modifier.height(12.dp))
        LumaText(
            stringResource(R.string.onb_access_caption),
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
        )
        LumaLinkButton(
            text = stringResource(R.string.onb_access_privacy_link),
            onClick = onPrivacy,
            // The link's 8dp touch padding hangs outside the text column.
            modifier = Modifier.offset(x = (-8).dp),
        )
    }
}

@Composable
private fun ActionRow(quiet: String, onQuiet: () -> Unit, primary: String, onPrimary: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        LumaButton(
            text = quiet,
            onClick = onQuiet,
            style = LumaButtonStyle.Text,
            modifier = Modifier.height(ButtonHeight),
        )
        Spacer(Modifier.width(8.dp))
        LumaButton(
            text = primary,
            onClick = onPrimary,
            modifier = Modifier.weight(1f).height(ButtonHeight),
        )
    }
}

/** One option Android will offer, explained before the dialog. */
@Immutable internal class PermissionChoice(val label: String, val description: String)

/**
 * LumaPermissionChoices (first-run.md §5.1): a quiet two-column list, 136dp label column, 12dp gap,
 * hairline dividers. Labels stack above descriptions at font scale >= 1.3 or below 360dp width. No
 * option is marked recommended.
 */
@Composable
internal fun LumaPermissionChoices(choices: List<PermissionChoice>, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val windowWidthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val stacked = density.fontScale >= 1.3f || windowWidthDp < 360.dp
    val divider = LumaTheme.colors.divider
    val hairline = LumaTheme.layout.hairline
    Column(
        modifier.fillMaxWidth().semantics {
            collectionInfo = CollectionInfo(rowCount = choices.size, columnCount = 1)
        }
    ) {
        Spacer(Modifier.fillMaxWidth().height(hairline).background(divider))
        choices.forEachIndexed { index, choice ->
            val row =
                Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(
                    mergeDescendants = true
                ) {
                    collectionItemInfo = CollectionItemInfo(index, 1, 0, 1)
                }
            if (stacked) {
                Column(row, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ChoiceLabel(choice.label, Modifier)
                    ChoiceDescription(choice.description, Modifier)
                }
            } else {
                Row(row) {
                    ChoiceLabel(choice.label, Modifier.width(136.dp))
                    Spacer(Modifier.width(12.dp))
                    ChoiceDescription(choice.description, Modifier.weight(1f))
                }
            }
            Spacer(Modifier.fillMaxWidth().height(hairline).background(divider))
        }
    }
}

@Composable
private fun ChoiceLabel(text: String, modifier: Modifier) {
    LumaText(text, modifier, style = LumaTheme.typography.control, color = LumaTheme.colors.content)
}

@Composable
private fun ChoiceDescription(text: String, modifier: Modifier) {
    LumaText(
        text,
        modifier,
        style = LumaTheme.typography.body,
        color = LumaTheme.colors.contentSecondary,
    )
}

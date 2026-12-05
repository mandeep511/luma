package app.luma.feature.onboarding.ai

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaElevationLevel
import app.luma.designsystem.theme.LumaTheme
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.theme.lumaShadow
import app.luma.feature.onboarding.R
import kotlin.math.sqrt

/** Callout geometry (first-run.md §8.1). */
object InvitationCalloutDefaults {
    val Width = 300.dp
    val EndMargin = 16.dp

    /** Gap between the callout's body (not the pointer) and the dock's top edge. */
    val AboveDock = 24.dp

    val Radius = 16.dp

    /** Side of the rotated-square pointer. */
    val Pointer = 12.dp

    /**
     * Horizontal distance from the callout's end edge to the Search circle's centre at the
     * reference size (412dp wide, 204dp dock + 8dp gap + 52dp circle, centred, 16dp end margin).
     * The dock owner passes the measured value.
     */
    val PointerFromEnd = 84.dp

    const val ENTER_MS = 240
    const val ENTER_SCALE = 0.98f
}

/**
 * The AI invitation (first-run.md §8.1): a callout anchored to the Search circle, with the copy and
 * the actions Not now · Set up. Place it with `Alignment.BottomEnd`, end padding
 * [InvitationCalloutDefaults.EndMargin] and bottom padding (dock top + [AboveDock]); the pointer
 * hangs below the body, centred [pointerFromEnd] from the end edge.
 *
 * It enters with opacity and scale 0.98 → 1 over 240ms (graphicsLayer only; reduced motion: opacity
 * 120ms). It's a dialog for accessibility: announced once through its pane title, focus moves in,
 * and Back is Not now. Whether to show it is [inviteDecision]'s job.
 */
@Composable
fun InvitationCallout(
    onNotNow: () -> Unit,
    onSetUp: () -> Unit,
    modifier: Modifier = Modifier,
    pointerFromEnd: Dp = InvitationCalloutDefaults.PointerFromEnd,
) {
    val colors = LumaTheme.colors
    val reduced = LumaTheme.motion.reduced
    val body = stringResource(R.string.onb_ai_invite_body)
    val shape =
        remember(pointerFromEnd) {
            CalloutShape(
                InvitationCalloutDefaults.Radius,
                InvitationCalloutDefaults.Pointer,
                pointerFromEnd,
            )
        }
    val edge = if (colors.isDark) colors.edgeHighlight else colors.divider
    val enter = remember { Animatable(0f) }
    val focus = remember { FocusRequester() }
    // Pointer centre as a fraction of the width, so the scale grows out of the pointer.
    val originX = 1f - pointerFromEnd.value / InvitationCalloutDefaults.Width.value
    // Font scale 1.3 to 2: the callout grows, up to 60% of the screen, then scrolls (§14).
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
    val bodyScroll = rememberScrollState()

    BackHandler(onBack = onNotNow)
    LaunchedEffect(Unit) {
        enter.animateTo(
            1f,
            if (reduced) tween(LumaDurations.FADE_REDUCED)
            else tween(InvitationCalloutDefaults.ENTER_MS, easing = LumaEasing.Decelerate),
        )
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Column(
        modifier
            .width(InvitationCalloutDefaults.Width)
            .graphicsLayer {
                val t = enter.value
                alpha = t
                if (!reduced) {
                    val s =
                        InvitationCalloutDefaults.ENTER_SCALE +
                            (1f - InvitationCalloutDefaults.ENTER_SCALE) * t
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(originX, 1f)
                }
            }
            .semantics { paneTitle = body }
            .focusRequester(focus)
            .focusable()
            .lumaShadow(LumaTheme.elevation[LumaElevationLevel.Modal], shape, colors.shadow)
            .border(1.dp, edge, shape)
            .background(colors.surfaceOverlay, shape)
            .heightIn(max = maxHeight)
            .padding(top = 16.dp, start = 16.dp, end = 8.dp, bottom = 4.dp)
    ) {
        LumaText(
            body,
            style = LumaTheme.typography.body,
            color = colors.content,
            modifier =
                Modifier.weight(1f, fill = false)
                    .verticalScroll(bodyScroll)
                    .lumaScrollIndicator(bodyScroll)
                    .padding(end = 8.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            LumaButton(onClick = onNotNow, style = LumaButtonStyle.Text) {
                LumaText(
                    stringResource(R.string.onb_ai_invite_not_now),
                    color = colors.contentSecondary,
                )
            }
            LumaButton(onClick = onSetUp, style = LumaButtonStyle.Text) {
                LumaText(
                    stringResource(R.string.onb_ai_invite_set_up),
                    color = colors.accent,
                    style = LumaTheme.typography.control.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

/**
 * Rounded body plus a rotated-square pointer below it. The pointer extends past the bounds by half
 * its diagonal; the layout box is the body only, so placement math stays simple.
 */
private class CalloutShape(
    private val radius: Dp,
    private val pointer: Dp,
    private val pointerFromEnd: Dp,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        with(density) {
            val r = radius.toPx()
            val half = pointer.toPx() * sqrt(2f) / 2f
            val cx =
                if (layoutDirection == LayoutDirection.Ltr) size.width - pointerFromEnd.toPx()
                else pointerFromEnd.toPx()
            val bodyPath =
                Path().apply {
                    addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r)))
                }
            // Diamond centred on the bottom edge, nudged up so the tip sits a pointer-half below.
            val cy = size.height
            val diamond =
                Path().apply {
                    moveTo(cx, cy - half)
                    lineTo(cx + half, cy)
                    lineTo(cx, cy + half)
                    lineTo(cx - half, cy)
                    close()
                }
            return Outline.Generic(Path.combine(PathOperation.Union, bodyPath, diamond))
        }
    }
}

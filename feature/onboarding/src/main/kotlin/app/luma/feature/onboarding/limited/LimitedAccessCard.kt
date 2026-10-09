package app.luma.feature.onboarding.limited

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.R
import java.text.NumberFormat

/**
 * Holds the placard variant for one appearance. The variant is decided when the placard enters
 * composition (the person scrolled to the end of the grid), so a 30-day expiry never swaps it under
 * their eyes; afterwards only [dismiss] changes it, in place.
 */
@Stable
class LimitedAccessCardState(initial: LimitedCardVariant) {
    var variant by mutableStateOf(initial)
        private set

    /** Not now, or Keep current selection: swap to the plain placard in place. */
    fun dismiss() {
        variant = LimitedCardVariant.Plain
    }
}

@Composable
fun rememberLimitedAccessCardState(initial: LimitedCardVariant): LimitedAccessCardState = remember {
    LimitedAccessCardState(initial)
}

/**
 * The end-of-selection placard for Android 14+ limited access (first-run.md §7, D25), exported for
 * feature/all to place as one full-span item after the last tile (key "limited-access-card", its
 * own contentType). Composed only there, so it appears only when the person scrolls to the end.
 *
 * Plate/Ink voice: no surface, no elevation, no photo ghosts; a hairline on top, a 4dp
 * `selectionStroke` bar on the start edge that stretches with the text.
 *
 * @param onAllowAll re-request the media permission (or open settings when the system won't ask).
 * @param onNotNow persist the dismissal ([LimitedAccessPolicy.dismissed]); the swap is local.
 * @param onShown fires once per Invite appearance (`permission.card_shown`).
 */
@Composable
fun LimitedAccessCard(
    state: LimitedAccessCardState,
    selectedCount: Int,
    unit: SelectionUnit,
    onAllowAll: () -> Unit,
    onNotNow: () -> Unit,
    onShowMore: () -> Unit,
    modifier: Modifier = Modifier,
    onShown: () -> Unit = {},
) {
    val reduced = LumaTheme.motion.reduced
    val shown by rememberUpdatedState(onShown)
    LaunchedEffect(Unit) { if (state.variant == LimitedCardVariant.Invite) shown() }
    val count = remember(selectedCount) { NumberFormat.getIntegerInstance().format(selectedCount) }
    Crossfade(
        targetState = state.variant,
        animationSpec = tween(if (reduced) LumaDurations.FADE_REDUCED else LumaDurations.CROSSFADE),
        label = "limitedCard",
        modifier = modifier,
    ) { variant ->
        when (variant) {
            LimitedCardVariant.Invite ->
                Placard(
                    title = stringResource(R.string.onb_limited_invite_title),
                    body = pluralStringResource(inviteBody(unit), selectedCount, count),
                    caption = stringResource(R.string.onb_limited_invite_caption),
                ) {
                    InviteActions(
                        onAllowAll = onAllowAll,
                        onNotNow = {
                            state.dismiss()
                            onNotNow()
                        },
                    )
                }
            LimitedCardVariant.Plain ->
                Placard(
                    title = stringResource(R.string.onb_limited_plain_title),
                    body = pluralStringResource(plainBody(unit), selectedCount, count),
                    caption = stringResource(R.string.onb_limited_plain_caption),
                ) {
                    LumaButton(
                        text = stringResource(R.string.onb_limited_show_more),
                        onClick = onShowMore,
                        style = LumaButtonStyle.Secondary,
                    )
                }
        }
    }
}

/**
 * Convenience for feature/all's footer slot: decides the variant on arrival from [memory] and hides
 * itself when no placard may show. Returns without composing anything when ineligible.
 */
@Composable
fun LimitedAccessFooter(
    selectedCount: Int,
    hasPhotos: Boolean,
    hasVideos: Boolean,
    memory: LimitedCardMemory,
    todayEpochDay: Long,
    access: app.luma.core.model.MediaAccessLevel,
    sdkInt: Int,
    onAllowAll: () -> Unit,
    onNotNow: () -> Unit,
    onShowMore: () -> Unit,
    modifier: Modifier = Modifier,
    onShown: () -> Unit = {},
) {
    val initial =
        remember {
            LimitedAccessPolicy.variant(memory, todayEpochDay, access, selectedCount, sdkInt)
        } ?: return
    LimitedAccessCard(
        state = rememberLimitedAccessCardState(initial),
        selectedCount = selectedCount,
        unit = selectionUnit(hasPhotos, hasVideos),
        onAllowAll = onAllowAll,
        onNotNow = onNotNow,
        onShowMore = onShowMore,
        modifier = modifier,
        onShown = onShown,
    )
}

@Composable
private fun Placard(
    title: String,
    body: String,
    caption: String,
    actions: @Composable () -> Unit,
) {
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    val titleStyle = remember(type) { type.date.copy(lineBreak = LineBreak.Heading) }
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 24.dp)
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.divider))
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(top = 16.dp)) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(colors.selectionStroke))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                LumaText(
                    title,
                    style = titleStyle,
                    color = colors.content,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(6.dp))
                LumaText(body, style = type.body, color = colors.contentSecondary)
                Spacer(Modifier.height(8.dp))
                LumaText(caption, style = type.caption, color = colors.contentSecondary)
                Spacer(Modifier.height(14.dp))
                actions()
            }
        }
    }
}

@Composable
private fun InviteActions(onAllowAll: () -> Unit, onNotNow: () -> Unit) {
    val allowLabel = stringResource(R.string.onb_limited_allow_all_a11y)
    val notNowLabel = stringResource(R.string.onb_limited_not_now_a11y)
    val allow: @Composable (Modifier) -> Unit = { m ->
        LumaButton(
            text = stringResource(R.string.onb_limited_allow_all),
            onClick = onAllowAll,
            style = LumaButtonStyle.Primary,
            modifier = m.semantics { onClick(label = allowLabel, action = null) },
        )
    }
    val notNow: @Composable (Modifier) -> Unit = { m ->
        LumaButton(
            text = stringResource(R.string.onb_limited_not_now),
            onClick = onNotNow,
            style = LumaButtonStyle.Text,
            modifier = m.semantics { onClick(label = notNowLabel, action = null) },
        )
    }
    // At 1.5x and above the actions stack in one start-aligned column (first-run.md §7).
    if (LocalDensity.current.fontScale >= 1.5f) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            allow(Modifier)
            notNow(Modifier)
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            allow(Modifier)
            notNow(Modifier)
        }
    }
}

private fun inviteBody(unit: SelectionUnit): Int =
    when (unit) {
        SelectionUnit.Photos -> R.plurals.onb_limited_invite_body_photos
        SelectionUnit.Videos -> R.plurals.onb_limited_invite_body_videos
        SelectionUnit.Items -> R.plurals.onb_limited_invite_body_items
    }

private fun plainBody(unit: SelectionUnit): Int =
    when (unit) {
        SelectionUnit.Photos -> R.plurals.onb_limited_plain_body_photos
        SelectionUnit.Videos -> R.plurals.onb_limited_plain_body_videos
        SelectionUnit.Items -> R.plurals.onb_limited_plain_body_items
    }

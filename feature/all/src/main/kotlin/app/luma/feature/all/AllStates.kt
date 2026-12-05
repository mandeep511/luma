package app.luma.feature.all

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.common.automation.AutomationTag
import app.luma.core.model.MediaAccessLevel
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaIconButtonStyle
import app.luma.designsystem.component.LumaLabelChip
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaRootBar
import app.luma.designsystem.component.LumaSettingsAction
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.lumaHeaderLight
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.foundation.lumaNode
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import java.text.NumberFormat

/**
 * Title block (mock 01): the real library count, View options, and a quiet partial-access link. The
 * dock already says "All", so the destination is not repeated in display type. The count is the
 * number of items the grant lets us show; under partial access the link says so and offers to choose
 * more, so a small library never reads as missing photos. Reads its own state, so a changing count
 * recomposes this block only.
 */
@Composable
internal fun AllTitle(
    mediaCount: Int,
    access: MediaAccessLevel,
    onViewOptions: () -> Unit,
    onChooseMore: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
) {
    val numbers = remember { NumberFormat.getIntegerInstance() }
    Column(Modifier.fillMaxWidth().lumaHeaderLight()) {
        LumaRootBar(
            // The grid carries OUTER_INSET on both sides; the count should still sit on the same
            // optical margin as the fixed Folders and Explore bars.
            leadingOffsetX = -OUTER_INSET,
            leading =
                if (mediaCount > 0)
                    pluralStringResource(
                        R.plurals.all_count,
                        mediaCount,
                        numbers.format(mediaCount),
                    )
                else null,
            actions = {
                onOpenSettings?.let { LumaSettingsAction(it) }
                LumaIconButton(
                    icon = LumaIcons.Grid,
                    contentDescription = stringResource(R.string.all_view_options),
                    onClick = onViewOptions,
                    style = LumaIconButtonStyle.Tonal,
                    modifier =
                        Modifier.lumaNode(
                            id = AutomationTag.ALL_VIEW_OPTIONS,
                            label = stringResource(R.string.all_view_options),
                            role = "button",
                            onClick = onViewOptions,
                        ),
                )
            },
        )
        if (access == MediaAccessLevel.Partial) {
            Row(Modifier.padding(start = 8.dp, bottom = 4.dp)) {
                LumaLinkButton(stringResource(R.string.all_limited_access), onClick = onChooseMore)
            }
        }
    }
}

/**
 * Fallback for hosts that do not pass the designed access panel (previews and older call sites). It
 * never decides "denied" from a session flag: both the permission request and Android's app
 * settings are always reachable, so no tap is a dead end.
 */
@Composable
internal fun PermissionPanel(onAllow: () -> Unit, onSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LumaStatePanel(
            kind = LumaStateKind.Unavailable,
            title = stringResource(R.string.all_permission_title),
            body = stringResource(R.string.all_permission_body),
            icon = LumaIcons.Image,
            action = {
                LumaButton(stringResource(R.string.all_permission_allow), onClick = onAllow)
            },
            secondaryAction = {
                LumaButton(
                    stringResource(R.string.all_permission_settings),
                    onClick = onSettings,
                    style = LumaButtonStyle.Text,
                )
            },
        )
    }
}

/** Discovery running with nothing committed yet: a quiet skeleton, no blocking progress gate. */
@Composable
internal fun DiscoveringPlaceholder(columns: Int) {
    LumaSkeletonGrid(Modifier.padding(top = 8.dp), columns = columns, rows = 4)
}

@Composable
internal fun EmptyPanel(limited: Boolean, onChooseMore: () -> Unit) {
    LumaStatePanel(
        kind = if (limited) LumaStateKind.Partial else LumaStateKind.Empty,
        title = stringResource(R.string.all_empty_title),
        body =
            stringResource(
                if (limited) R.string.all_limited_empty_body else R.string.all_empty_body
            ),
        icon = LumaIcons.Image,
        action =
            if (limited) {
                { LumaButton(stringResource(R.string.all_choose_photos), onClick = onChooseMore) }
            } else null,
    )
}

/**
 * The date locator that appears when the real day header has scrolled away. It stays while the
 * header is gone (the date is the one fact a timeline must never make the user guess), says the
 * full day, and opens the date picker. It is the compact form of the header, not a second one:
 * hidden while the header itself is on screen, and at the very top.
 *
 * [shown] and [text] are coarse values: the caller derives them at day granularity, so scrolling
 * does not recompose this pill per item. Only opacity and a 4dp focus lift animate.
 */
@Composable
internal fun FloatingDatePill(
    text: () -> String,
    shown: () -> Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = LumaTheme.motion
    val colors = LumaTheme.colors
    val show = shown()
    val appear by
        animateFloatAsState(
            targetValue = if (show) 1f else 0f,
            animationSpec = motion.arrive,
            label = "datePill",
        )
    Row(
        modifier
            .graphicsLayer {
                alpha = appear
                if (!motion.reduced) translationY = (1f - appear) * -4.dp.toPx()
            }
            .background(colors.accentContainer, LumaTheme.shapes.pill)
            .then(
                if (show)
                    Modifier.lumaClickable(
                        shape = LumaTheme.shapes.pill,
                        onClickLabel = "Choose a date",
                        onClick = onClick,
                    )
                else Modifier.clearAndSetSemantics {}
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaText(
            text(),
            style = LumaTheme.typography.dateBubble,
            color = colors.onAccentContainer,
            maxLines = 1,
        )
    }
}

/**
 * The live density readout. Google Photos surfaces grid density as a control; ours is already a
 * direct pinch, so the honest thing is a readout of the ramp the pinch is on: it appears under the
 * fingers, names the stop in the product's own words ("4 per row"), and leaves when the pinch does.
 * It is a leaf, not chrome: the count changes only when a commit happens.
 */
@Composable
internal fun DensityReadout(
    columns: () -> Int,
    shown: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val motion = LumaTheme.motion
    val show = shown()
    val appear by
        animateFloatAsState(
            targetValue = if (show) 1f else 0f,
            animationSpec = motion.arrive,
            label = "densityPill",
        )
    val count = columns()
    val text = pluralStringResource(R.plurals.all_density_readout, count, count)
    LumaLabelChip(
        text = text,
        icon = LumaIcons.Grid,
        container = LumaTheme.colors.surfaceRaised,
        content = LumaTheme.colors.content,
        modifier =
            modifier
                .graphicsLayer {
                    alpha = appear
                    val s = if (motion.reduced) 1f else 0.96f + 0.04f * appear
                    scaleX = s
                    scaleY = s
                }
                .then(
                    if (show)
                        Modifier.semantics {
                            contentDescription = text
                            liveRegion = LiveRegionMode.Polite
                        }
                    else Modifier.clearAndSetSemantics {}
                ),
    )
}

/** Secondary floating pill ("New items", "Back to where you were"). */
@Composable
internal fun FloatingAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    LumaButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        style = LumaButtonStyle.Primary,
        size = app.luma.designsystem.component.LumaButtonSize.Compact,
    )
}

package app.luma.feature.all

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaAccessLevel
import app.luma.core.model.TimelineDay
import app.luma.core.model.TimelineLayout
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaIconButtonStyle
import app.luma.designsystem.component.LumaLabelChip
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaRootHeader
import app.luma.designsystem.component.LumaSettingsAction
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.lumaHeaderLight
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import java.text.NumberFormat
import kotlinx.coroutines.flow.collectLatest

/**
 * Title block (mock 01): serif "All", the accessible-library count and View options. The count is
 * the number of items the grant lets us show; under partial access a quiet link says so and offers
 * to choose more, so a small library never reads as missing photos. Reads its own state, so a
 * changing count recomposes this block only.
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
        LumaRootHeader(
            title = stringResource(R.string.all_title),
            subtitle =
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
 * Sticky-ish month landmark: once the day headers scroll away, a small "Aug 2026" pill rides at the
 * top while the grid moves and fades after it settles. Text changes at month granularity (a derived
 * state), opacity is a layer property, so scrolling recomposes nothing here.
 */
@Composable
internal fun FloatingMonth(
    grid: LazyGridState,
    layout: TimelineLayout,
    labels: DateLabels,
    modifier: Modifier = Modifier,
) {
    val alpha = remember { Animatable(0f) }
    val motion = LumaTheme.motion
    LaunchedEffect(grid, motion) {
        snapshotFlow { grid.isScrollInProgress && grid.firstVisibleItemIndex > 1 }
            .collectLatest { show ->
                if (show) alpha.animateTo(1f, motion.datePillIn)
                else {
                    kotlinx.coroutines.delay(600)
                    alpha.animateTo(0f, motion.datePillOut)
                }
            }
    }
    val text by
        remember(layout, labels) {
            derivedStateOf {
                labels.monthYear(TimelineDay.monthKey(dayAt(layout, grid.firstVisibleItemIndex)))
            }
        }
    LumaLabelChip(
        text = text,
        modifier = modifier.graphicsLayer { this.alpha = alpha.value },
        container = LumaTheme.colors.surfaceRaised,
        content = LumaTheme.colors.content,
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

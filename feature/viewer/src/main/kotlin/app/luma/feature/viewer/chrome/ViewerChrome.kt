package app.luma.feature.viewer.chrome

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.luma.core.common.automation.AutomationTag
import app.luma.designsystem.component.LumaActionBar
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaToolbarAction
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.foundation.lumaNode
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.R

/**
 * Stable handles for device journeys. The app exposes Compose test tags as Android resource ids
 * (`testTagsAsResourceId` in `:app`), so a macrobenchmark can wait on the viewer itself instead of
 * matching localized accessibility copy.
 */
internal const val VIEWER_ROOT_TAG: String = "viewer_root"

internal const val VIEWER_CLOSE_TAG: String = AutomationTag.VIEWER_BACK

/**
 * Top bar (mock 09): Back, the serif date (tappable: opens details), overflow. Transparent over the
 * viewer canvas; [alpha] is read only in the layer. [interactive] flips at thresholds.
 */
@Composable
internal fun ViewerTopBar(
    title: String,
    subtitle: String?,
    alpha: () -> Float,
    interactive: Boolean,
    onBack: () -> Unit,
    onTitleClick: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    showMore: Boolean = true,
) {
    val type = LumaTheme.typography
    val colors = LumaTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .graphicsLayer { this.alpha = alpha() }
            .windowInsetsPadding(WindowInsets.statusBars)
            .heightIn(min = 64.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIconButton(
            LumaIcons.ArrowBack,
            stringResource(R.string.viewer_back),
            onClick = onBack,
            // Stable handle for device journeys: chrome descriptions are localized, and the
            // benchmark must wait for the real control rather than match English copy.
            modifier =
                Modifier.lumaNode(
                    id = VIEWER_CLOSE_TAG,
                    label = stringResource(R.string.viewer_back),
                    role = "button",
                    onClick = onBack,
                ),
            enabled = interactive,
        )
        Spacer(Modifier.width(4.dp))
        if (title.isEmpty()) {
            // Landscape: the date moves to the bottom-start caption.
            Spacer(Modifier.weight(1f))
        } else
            Column(
                Modifier.weight(1f)
                    .lumaClickable(
                        shape = LumaTheme.shapes.control,
                        enabled = interactive,
                        role = Role.Button,
                        onClick = onTitleClick,
                    )
                    .lumaNode(
                        id = AutomationTag.VIEWER_TITLE,
                        label = title,
                        role = "button",
                        enabled = interactive,
                        onClick = onTitleClick,
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .semantics(mergeDescendants = true) {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    }
            ) {
                LumaText(title, style = type.section, color = colors.content, maxLines = 1)
                if (subtitle != null) {
                    LumaText(
                        subtitle,
                        style = type.caption,
                        color = colors.contentSecondary,
                        maxLines = 1,
                    )
                }
            }
        if (showMore)
            LumaIconButton(
                LumaIcons.MoreVert,
                stringResource(R.string.viewer_more_options),
                onClick = onMore,
                enabled = interactive,
                modifier =
                    Modifier.lumaNode(
                        id = AutomationTag.VIEWER_MORE,
                        label = stringResource(R.string.viewer_more_options),
                        role = "button",
                        onClick = onMore,
                    ),
            )
    }
}

/** Share / Edit / Favorite / More, docked (mock 09). */
@Composable
internal fun ViewerBottomBar(
    favourite: Boolean,
    alpha: () -> Float,
    interactive: Boolean,
    canEdit: Boolean,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onFavourite: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    above: @Composable () -> Unit = {},
) {
    Column(modifier.fillMaxWidth().graphicsLayer { this.alpha = alpha() }) {
        above()
        LumaActionBar(floating = false) {
            Row(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                LumaToolbarAction(
                    LumaIcons.Share,
                    stringResource(R.string.viewer_share),
                    onClick = onShare,
                    enabled = interactive,
                    modifier =
                        Modifier.lumaNode(
                            id = AutomationTag.VIEWER_SHARE,
                            label = stringResource(R.string.viewer_share),
                            role = "button",
                            enabled = interactive,
                            onClick = onShare,
                        ),
                )
                LumaToolbarAction(
                    LumaIcons.Adjust,
                    stringResource(R.string.viewer_edit),
                    onClick = onEdit,
                    enabled = interactive && canEdit,
                    modifier =
                        Modifier.lumaNode(
                            id = AutomationTag.VIEWER_EDIT,
                            label = stringResource(R.string.viewer_edit),
                            role = "button",
                            enabled = interactive && canEdit,
                            onClick = onEdit,
                        ),
                )
                val favouriteState =
                    stringResource(
                        if (favourite) R.string.viewer_favourited else R.string.viewer_favourite
                    )
                Box(Modifier.semantics { stateDescription = favouriteState }) {
                    LumaToolbarAction(
                        if (favourite) LumaIcons.HeartFilled else LumaIcons.Heart,
                        stringResource(R.string.viewer_favourite),
                        onClick = onFavourite,
                        enabled = interactive,
                        selected = favourite,
                        modifier =
                            Modifier.lumaNode(
                                id = AutomationTag.VIEWER_FAVOURITE,
                                label =
                                    stringResource(
                                        if (favourite) R.string.viewer_favourited
                                        else R.string.viewer_favourite
                                    ),
                                role = "button",
                                enabled = interactive,
                                onClick = onFavourite,
                            ),
                    )
                }
                LumaToolbarAction(
                    LumaIcons.MoreVert,
                    stringResource(R.string.viewer_more),
                    onClick = onMore,
                    enabled = interactive,
                    modifier =
                        Modifier.lumaNode(
                            id = AutomationTag.VIEWER_MORE,
                            label = stringResource(R.string.viewer_more),
                            role = "button",
                            enabled = interactive,
                            onClick = onMore,
                        ),
                )
            }
        }
    }
}

/** Screen-reader description of a page (the photo itself). */
@Composable
internal fun Modifier.viewerPageSemantics(description: String): Modifier = semantics {
    contentDescription = description
}

/**
 * Phone landscape (adaptive-layouts.md "Viewer"): Share, Edit, Favorite, Info and More as a
 * vertical column on the end edge, 64 wide with 62 per item, vertically centred in thumb reach.
 */
@Composable
internal fun ViewerActionColumn(
    favourite: Boolean,
    alpha: () -> Float,
    interactive: Boolean,
    canEdit: Boolean,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onFavourite: () -> Unit,
    onInfo: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .graphicsLayer { this.alpha = alpha() }
            .windowInsetsPadding(WindowInsets.navigationBars)
            .width(64.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ViewerActions(
            favourite,
            interactive,
            canEdit,
            onShare,
            onEdit,
            onFavourite,
            onInfo,
            onMore,
        ) {
            Box(Modifier.heightIn(min = 62.dp), contentAlignment = Alignment.Center) { it() }
        }
    }
}

/**
 * Expanded and wider: the actions float as a pill 28 above the bottom, at most 560 wide, with
 * labels (adaptive-layouts.md "Viewer").
 */
@Composable
internal fun ViewerFloatingActions(
    favourite: Boolean,
    alpha: () -> Float,
    interactive: Boolean,
    canEdit: Boolean,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onFavourite: () -> Unit,
    onInfo: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    above: @Composable () -> Unit = {},
) {
    Column(
        modifier
            .graphicsLayer { this.alpha = alpha() }
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = 28.dp)
            .widthIn(max = 560.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        above()
        LumaActionBar(floating = true) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                ViewerActions(
                    favourite,
                    interactive,
                    canEdit,
                    onShare,
                    onEdit,
                    onFavourite,
                    onInfo,
                    onMore,
                ) {
                    it()
                }
            }
        }
    }
}

/** The five actions in reading order; [slot] wraps each (column cell or row cell). */
@Composable
private fun ViewerActions(
    favourite: Boolean,
    interactive: Boolean,
    canEdit: Boolean,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onFavourite: () -> Unit,
    onInfo: () -> Unit,
    onMore: () -> Unit,
    slot: @Composable (@Composable () -> Unit) -> Unit,
) {
    slot {
        LumaToolbarAction(
            LumaIcons.Share,
            stringResource(R.string.viewer_share),
            onClick = onShare,
            enabled = interactive,
        )
    }
    slot {
        LumaToolbarAction(
            LumaIcons.Adjust,
            stringResource(R.string.viewer_edit),
            onClick = onEdit,
            enabled = interactive && canEdit,
        )
    }
    slot {
        val favouriteState =
            stringResource(if (favourite) R.string.viewer_favourited else R.string.viewer_favourite)
        Box(Modifier.semantics { stateDescription = favouriteState }) {
            LumaToolbarAction(
                if (favourite) LumaIcons.HeartFilled else LumaIcons.Heart,
                stringResource(R.string.viewer_favourite),
                onClick = onFavourite,
                enabled = interactive,
                selected = favourite,
            )
        }
    }
    slot {
        LumaToolbarAction(
            LumaIcons.Info,
            stringResource(R.string.viewer_info),
            onClick = onInfo,
            enabled = interactive,
        )
    }
    slot {
        LumaToolbarAction(
            LumaIcons.MoreVert,
            stringResource(R.string.viewer_more),
            onClick = onMore,
            enabled = interactive,
        )
    }
}

/** Landscape caption, bottom-start: the date in `title` (adaptive-layouts.md "Viewer"). */
@Composable
internal fun ViewerCornerCaption(
    title: String,
    alpha: () -> Float,
    interactive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .graphicsLayer { this.alpha = alpha() }
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 16.dp, bottom = 12.dp)
            .lumaClickable(
                shape = LumaTheme.shapes.control,
                enabled = interactive,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) { heading() }
    ) {
        LumaText(
            title,
            style = LumaTheme.typography.title,
            color = LumaTheme.colors.content,
            maxLines = 1,
        )
    }
}

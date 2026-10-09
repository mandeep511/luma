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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaActionBar
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaToolbarAction
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.R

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
            enabled = interactive,
        )
        Spacer(Modifier.width(4.dp))
        Column(
            Modifier.weight(1f)
                .lumaClickable(
                    shape = LumaTheme.shapes.control,
                    enabled = interactive,
                    role = Role.Button,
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
        LumaIconButton(
            LumaIcons.MoreVert,
            stringResource(R.string.viewer_more_options),
            onClick = onMore,
            enabled = interactive,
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
                )
                LumaToolbarAction(
                    LumaIcons.Adjust,
                    stringResource(R.string.viewer_edit),
                    onClick = onEdit,
                    enabled = interactive && canEdit,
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
                    )
                }
                LumaToolbarAction(
                    LumaIcons.MoreVert,
                    stringResource(R.string.viewer_more),
                    onClick = onMore,
                    enabled = interactive,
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

package app.luma.feature.viewer.chrome

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaSelectionCheck
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.R

/**
 * The viewer's selection control: a quiet on-media pill with a check ring and a verb.
 *
 * It exists for the whole life of a viewer opened from a selected tile, whatever the selection is:
 * the user can deselect the last photo here and the pill still offers to select it again. It
 * follows the photo under the pager, so swiping never leaves a stale verb on screen. It sits under
 * the top bar rather than in it, so it never competes with Back, and it does not fade with the
 * chrome: it is a mode, not an action.
 *
 * The visual pill is 34dp; the touch target is the standard 48dp minimum.
 */
@Composable
internal fun ViewerSelectionPill(
    selected: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.pill
    val label =
        stringResource(
            if (selected) R.string.viewer_selection_deselect else R.string.viewer_selection_select
        )
    val state =
        stringResource(
            if (selected) R.string.viewer_selection_state_on
            else R.string.viewer_selection_state_off
        )
    Row(
        modifier
            .heightIn(min = LumaTheme.layout.minTouchTarget)
            .lumaClickable(
                shape = shape,
                role = Role.Checkbox,
                onClickLabel = label,
                onClick = onToggle,
            )
            .semantics {
                role = Role.Checkbox
                stateDescription = state
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.background(colors.mediaControl, shape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LumaSelectionCheck(selected = selected, size = 18.dp)
            LumaText(label, style = LumaTheme.typography.body, color = colors.content, maxLines = 1)
        }
    }
}

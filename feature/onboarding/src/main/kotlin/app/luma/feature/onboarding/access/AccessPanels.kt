package app.luma.feature.onboarding.access

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.R
import app.luma.feature.onboarding.flow.AccessPanelKind
import app.luma.feature.onboarding.welcome.FrameInk
import app.luma.feature.onboarding.welcome.drawEmptyFrame
import app.luma.feature.onboarding.welcome.rememberEmptyFrameColors

private class PanelCopy(
    @StringRes val headline: Int,
    @StringRes val body: Int,
    @StringRes val action: Int,
)

private fun copyFor(kind: AccessPanelKind): PanelCopy =
    when (kind) {
        AccessPanelKind.None ->
            PanelCopy(
                R.string.onb_access_none_headline,
                R.string.onb_access_none_body,
                R.string.onb_access_choose,
            )
        AccessPanelKind.Denied ->
            PanelCopy(
                R.string.onb_access_denied_headline,
                R.string.onb_access_denied_body,
                R.string.onb_access_choose,
            )
        AccessPanelKind.Blocked ->
            PanelCopy(
                R.string.onb_access_blocked_headline,
                R.string.onb_access_blocked_body,
                R.string.onb_access_open_settings,
            )
        AccessPanelKind.Revoked ->
            PanelCopy(
                R.string.onb_access_revoked_headline,
                R.string.onb_access_revoked_body,
                R.string.onb_access_turn_on,
            )
        AccessPanelKind.PartialNone ->
            PanelCopy(
                R.string.onb_access_partial_none_headline,
                R.string.onb_access_partial_none_body,
                R.string.onb_access_pick_photos,
            )
    }

/**
 * The in-app access panels on All (first-run.md §5.4, empty-edge-states.md `access_revoked`,
 * `access_limited_none`): lower-start, 136dp from the top of its container, 16dp margins, an
 * empty-frame plate, a serif headline, one plain body and one 56dp primary. Start-aligned.
 *
 * Actions: None, Denied and Revoked call [onChooseAccess] (the host falls back to app settings when
 * Android won't ask); Blocked calls [onOpenSettings]; PartialNone calls [onPickPhotos], with a
 * quiet "Allow all photos" that calls [onChooseAccess].
 */
@Composable
fun AccessRecoveryPanel(
    kind: AccessPanelKind,
    onChooseAccess: () -> Unit,
    onOpenSettings: () -> Unit,
    onPickPhotos: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val copy = copyFor(kind)
    val onPrimary =
        when (kind) {
            AccessPanelKind.Blocked -> onOpenSettings
            AccessPanelKind.PartialNone -> onPickPhotos
            AccessPanelKind.None,
            AccessPanelKind.Denied,
            AccessPanelKind.Revoked -> onChooseAccess
        }
    val colors = LumaTheme.colors
    Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 136.dp)) {
        Spacer(Modifier.height(24.dp))
        FramePlate()
        Spacer(Modifier.height(36.dp))
        LumaText(
            stringResource(copy.headline),
            style = LumaTheme.typography.headline,
            color = colors.content,
            modifier = Modifier.widthIn(max = 340.dp).semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        LumaText(
            stringResource(copy.body),
            style = LumaTheme.typography.body,
            color = colors.contentSecondary,
            modifier = Modifier.widthIn(max = 340.dp),
        )
        if (kind == AccessPanelKind.Blocked) {
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (step in BlockedSteps) {
                    LumaText(
                        stringResource(step),
                        style = LumaTheme.typography.body,
                        color = colors.content,
                        modifier = Modifier.widthIn(max = 340.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LumaButton(
                text = stringResource(copy.action),
                onClick = onPrimary,
                modifier = Modifier.height(56.dp),
            )
            if (kind == AccessPanelKind.PartialNone) {
                Spacer(Modifier.width(8.dp))
                LumaButton(
                    text = stringResource(R.string.onb_access_allow_all_photos),
                    onClick = onChooseAccess,
                    style = LumaButtonStyle.Text,
                    modifier = Modifier.height(56.dp),
                )
            }
        }
    }
}

private val BlockedSteps =
    intArrayOf(
        R.string.onb_access_blocked_step_1,
        R.string.onb_access_blocked_step_2,
        R.string.onb_access_blocked_step_3,
    )

/** Two empty frames, 168 x 128 and 96 x 128dp with a 16dp gap, in one decorative Canvas. */
@Composable
private fun FramePlate() {
    val frameColors = rememberEmptyFrameColors()
    Spacer(
        Modifier.size(width = 280.dp, height = 128.dp)
            .clearAndSetSemantics {}
            .drawWithCache {
                val ink = FrameInk(1.dp.toPx())
                val big = 168.dp.toPx()
                val small = 96.dp.toPx()
                val gap = 16.dp.toPx()
                val h = size.height
                val rtl = layoutDirection == LayoutDirection.Rtl
                val first =
                    if (rtl) Rect(size.width - big, 0f, size.width, h) else Rect(0f, 0f, big, h)
                val second =
                    if (rtl) Rect(size.width - big - gap - small, 0f, size.width - big - gap, h)
                    else Rect(big + gap, 0f, big + gap + small, h)
                onDrawBehind {
                    drawEmptyFrame(first, frameColors, 1f, ink)
                    drawEmptyFrame(second, frameColors, 1f, ink)
                }
            }
    )
}

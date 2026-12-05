package app.luma.feature.search.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.model.SearchUnavailable
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R

/**
 * What the search status slot says when exact/text results are already on screen but the visual
 * half is still working, paused or stopped. The results are never hidden for this: the note sits in
 * the one status slot that already owns query state, so the grid keeps all of its height and the
 * user can keep using what is there.
 */
@Immutable
internal enum class VisualAction {
    Retry,
    Settings,
    Details,
}

@Immutable
internal data class VisualNotice(
    /** The query is still alive (or the model is still loading) and may still add visual matches. */
    val working: Boolean,
    /** The visual model itself is still coming up; this is not a search failure. */
    val loadingModel: Boolean,
    val reason: SearchUnavailable?,
    val action: VisualAction,
)

/** Reasons that mean "the model or its first admission is still coming up", not "search failed". */
private val LOADING_REASONS =
    setOf(
        SearchUnavailable.Preparing,
        SearchUnavailable.Restarting,
        SearchUnavailable.RuntimeBusy,
        SearchUnavailable.TimedOut,
    )

/** True when the visual reason is a cold model/admission wait, not a finished search failure. */
internal fun isLoadingVisual(reason: SearchUnavailable?, modelReady: Boolean): Boolean =
    !modelReady && reason in LOADING_REASONS

/**
 * Pure decision, so the empty-result panel and the inline note cannot disagree about when a visual
 * state is worth naming. Null means the ordinary coverage line belongs in the slot.
 *
 * A working or cold query always gets a notice when it has delivered hits: without it the user sees
 * a partial list and has no way to know more visual matches may still arrive. A finished query gets
 * a notice only when the runtime actually reported a visual reason; an ordinary completed search
 * falls through to coverage.
 */
internal fun visualNotice(
    hasHits: Boolean,
    semantic: Boolean,
    delivered: Boolean,
    running: Boolean,
    modelReady: Boolean,
    unavailable: SearchUnavailable?,
    canOpenSettings: Boolean,
): VisualNotice? {
    // A filter-only query (Favorites, a person chip) has no visual phase to explain. While a new
    // query runs, the previous query's hits stay on screen; those are not "exact matches" for the
    // new text, so the note also waits for the current query's first phase.
    if (!hasHits || !semantic || !delivered) return null
    if (running) {
        return VisualNotice(
            working = true,
            loadingModel = !modelReady && (unavailable == null || unavailable in LOADING_REASONS),
            reason = unavailable,
            action = VisualAction.Details,
        )
    }
    val reason = unavailable ?: return null
    // A cold model that has not reported ready is still loading even if the gateway's short budget
    // already expired. Keep the calm loading line and let readiness re-run the query; do not ask the
    // user to tap "Try again" through a model load.
    if (isLoadingVisual(reason, modelReady)) {
        return VisualNotice(
            working = true,
            loadingModel = true,
            reason = reason,
            action = VisualAction.Details,
        )
    }
    val action =
        when (reason) {
            SearchUnavailable.ModelMissing,
            SearchUnavailable.IndexNotStarted,
            SearchUnavailable.DeviceUnsupported ->
                if (canOpenSettings) VisualAction.Settings else VisualAction.Details
            SearchUnavailable.Preparing,
            SearchUnavailable.Restarting,
            SearchUnavailable.RuntimeBusy,
            SearchUnavailable.TimedOut,
            SearchUnavailable.RuntimeFailure,
            SearchUnavailable.RuntimeError -> VisualAction.Retry
            SearchUnavailable.Throttled,
            SearchUnavailable.Rebuilding,
            SearchUnavailable.ReferenceUnavailable -> VisualAction.Details
        }
    return VisualNotice(
        working = false,
        loadingModel = false,
        reason = reason,
        action = action,
    )
}

/**
 * The inline note. It uses the same 18dp sparkle as the working status (the lens signature, not a
 * spinner) and a quiet text action; nothing here competes with the photos.
 */
@Composable
internal fun VisualSearchStatus(
    notice: VisualNotice,
    onAction: (VisualAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LumaTheme.colors
    val label =
        when (notice.action) {
            VisualAction.Retry -> stringResource(R.string.search_retry)
            VisualAction.Settings -> stringResource(R.string.search_coverage_open_settings)
            VisualAction.Details -> stringResource(R.string.search_visual_details)
        }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = LumaTheme.layout.minTouchTarget)
            .padding(start = LumaTheme.spacing.screenMargin, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (notice.working) {
            ThinkingSparkle(running = { true }, glint = { 0 }, size = 18.dp)
        } else {
            LumaIcon(LumaIcons.Alert, null, tint = colors.contentSecondary, size = 18.dp)
        }
        Spacer(Modifier.width(10.dp))
        LumaText(
            visualNoticeText(notice),
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            style = LumaTheme.typography.bodyNumeric,
            color = colors.contentSecondary,
            maxLines = 2,
        )
        LumaLinkButton(label, onClick = { onAction(notice.action) })
    }
}

@Composable
private fun visualNoticeText(notice: VisualNotice): String =
    when {
        notice.loadingModel -> stringResource(R.string.search_visual_loading_model)
        // A live query has one calm sentence, whatever admission is doing internally. The specific
        // reason is for the terminal state and the Details sheet, not for a line that would flicker
        // through Preparing -> Restarting -> RuntimeBusy while the user is reading it.
        notice.working -> stringResource(R.string.search_visual_working)
        notice.reason == SearchUnavailable.Preparing ->
            stringResource(R.string.search_visual_preparing)
        notice.reason == SearchUnavailable.Restarting ->
            stringResource(R.string.search_visual_restarting)
        notice.reason == SearchUnavailable.RuntimeBusy ->
            stringResource(R.string.search_visual_busy)
        notice.reason == SearchUnavailable.Throttled ->
            stringResource(R.string.search_visual_throttled)
        notice.reason == SearchUnavailable.Rebuilding ->
            stringResource(R.string.search_visual_rebuilding)
        notice.reason == SearchUnavailable.TimedOut ->
            stringResource(R.string.search_visual_timed_out)
        notice.reason == SearchUnavailable.RuntimeFailure ->
            stringResource(R.string.search_visual_failed)
        notice.reason == SearchUnavailable.RuntimeError ->
            stringResource(R.string.search_visual_error)
        notice.reason == SearchUnavailable.ModelMissing ->
            stringResource(R.string.search_visual_model_missing)
        notice.reason == SearchUnavailable.IndexNotStarted ->
            stringResource(R.string.search_visual_off)
        notice.reason == SearchUnavailable.DeviceUnsupported ->
            stringResource(R.string.search_visual_unsupported)
        notice.reason == SearchUnavailable.ReferenceUnavailable ->
            stringResource(R.string.search_visual_reference)
        else -> stringResource(R.string.search_visual_error)
    }

package app.luma.feature.search.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaKind
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.core.model.SearchUnavailable
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStateMaterial
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaStatePlacement
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.state.DocumentsEmptyState
import app.luma.feature.search.state.ReformulationKind
import app.luma.feature.search.state.ReformulationResult
import app.luma.feature.search.state.SearchController
import app.luma.feature.search.state.SearchMode
import app.luma.feature.search.state.documentsEmptyState

/**
 * Empty, error and not-ready states are copy only. Blank grid frames read as loading skeletons on a
 * real device (emulator walk, 12 November 2026): nine outlined cells dominated the screen while the
 * real message sat under the keyboard. A state panel must never imply that cells are coming.
 */
internal val SEARCH_STATE_MATERIAL: LumaStateMaterial = LumaStateMaterial.None

/** Stable test tag for the copy-only state panel (the results grid must not be present). */
internal const val SEARCH_STATE_TAG = "search-state"

/**
 * Idle (research "first state is mostly whitespace"): Recent queries, then Try chips that always
 * work (metadata), then a quiet hint. Reads only `recent`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IdlePanel(controller: SearchController, contentPadding: PaddingValues) {
    val recent = controller.recent
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(scroll)
            .lumaScrollIndicator(scroll)
            .padding(contentPadding)
            .padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 8.dp)
    ) {
        if (recent.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel(stringResource(R.string.search_recent), Modifier.weight(1f))
                LumaLinkButton(
                    stringResource(R.string.search_recent_clear),
                    onClick = controller::clearRecent,
                    quiet = true,
                )
            }
            val similarLabel = stringResource(R.string.search_recent_image)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (q in recent.take(MAX_RECENT)) {
                    LumaFilterChip(
                        label = recentLabel(q, similarLabel),
                        selected = false,
                        onSelectedChange = { controller.runRecent(q) },
                        icon = LumaIcons.Clock,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
        SectionLabel(stringResource(R.string.search_try))
        val today = stringResource(R.string.search_try_today)
        val screenshots = stringResource(R.string.search_try_screenshots)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Metadata searches: they work from the first second, before any model is ready.
            LumaFilterChip(
                label = today,
                selected = false,
                onSelectedChange = { controller.onTextChange(today) },
                icon = LumaIcons.Calendar,
            )
            LumaFilterChip(
                label = stringResource(R.string.search_try_videos),
                selected = false,
                onSelectedChange = { controller.setKind(MediaKind.Video, true) },
                icon = LumaIcons.Play,
            )
            LumaFilterChip(
                label = screenshots,
                selected = false,
                onSelectedChange = { controller.onTextChange(screenshots) },
                icon = LumaIcons.Phone,
            )
            LumaFilterChip(
                label = stringResource(R.string.search_try_favorites),
                selected = false,
                onSelectedChange = { controller.setFavoritesOnly(true) },
                icon = LumaIcons.Heart,
            )
        }
        Spacer(Modifier.height(24.dp))
        LumaText(
            stringResource(R.string.search_idle_hint),
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
    }
}

private const val MAX_RECENT = 6

private fun recentLabel(q: SearchQuery, similar: String): String =
    q.text?.takeIf { it.isNotBlank() } ?: similar

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    LumaText(
        text,
        modifier.padding(vertical = 10.dp).semantics { heading() },
        style = LumaTheme.typography.caption,
        color = LumaTheme.colors.contentSecondary,
    )
}

/**
 * Nothing yet while the visual index is partial or unavailable (empty-edge-states.md
 * `search_not_ready`): never claims there is no such photo. The counts come from coarse coverage
 * (at most ~1 Hz) through a derived state, so the panel recomposes only when a shown number
 * changes; results append below without reflow when they arrive.
 */
@Composable
internal fun NotReadyPanel(
    controller: SearchController,
    contentPadding: PaddingValues,
    onOpenSettings: (() -> Unit)? = null,
) {
    val formatter = rememberCountFormat()
    val titleFormat = stringResource(R.string.search_not_ready_title)
    val bodyFormat = stringResource(R.string.search_not_ready_body)
    val generic = stringResource(R.string.search_no_results_generic)
    val off = stringResource(R.string.search_coverage_off)
    val disabledTitle = stringResource(R.string.search_coverage_status_consent_off)
    val disabledBody = stringResource(R.string.search_understanding_off_body)
    val preparing = stringResource(R.string.search_coverage_preparing)
    val loadingBody = stringResource(R.string.search_visual_loading_body)
    val restarting = stringResource(R.string.search_coverage_restarting)
    val throttled = stringResource(R.string.search_coverage_throttled)
    val failed = stringResource(R.string.search_coverage_failed)
    val runtimeFailed = stringResource(R.string.search_coverage_runtime_failed)
    val busyTitle = stringResource(R.string.search_visual_busy_title)
    val busyBody = stringResource(R.string.search_visual_busy_body)
    val rebuilding = stringResource(R.string.search_coverage_rebuilding)
    val similarTitle = stringResource(R.string.search_similar_none_title)
    val similarBody = stringResource(R.string.search_similar_none_body)
    val referenceTitle = stringResource(R.string.search_similar_reference_title)
    val referenceBody = stringResource(R.string.search_similar_reference_body)
    val timedOutTitle = stringResource(R.string.search_timed_out_title)
    val timedOutBody = stringResource(R.string.search_timed_out_body)
    val copy by
        remember(
            controller,
            formatter,
            titleFormat,
            bodyFormat,
            generic,
            off,
            disabledTitle,
            disabledBody,
            preparing,
            loadingBody,
            restarting,
            throttled,
            failed,
            runtimeFailed,
            busyTitle,
            busyBody,
            rebuilding,
            similarTitle,
            similarBody,
            referenceTitle,
            referenceBody,
            timedOutTitle,
            timedOutBody,
        ) {
            derivedStateOf {
                val c = controller.coverage
                val similar = controller.image != null && controller.text.isBlank()
                when {
                    !c.space(app.luma.core.model.IndexSpace.Visual).consented ->
                        disabledTitle to disabledBody
                    // A cold model is a load, not a failed search. Keep the calm preparing copy
                    // even when the gateway's short request budget already expired.
                    isLoadingVisual(controller.unavailableNow, controller.encoderReady) ->
                        preparing to loadingBody
                    // A technical reason outranks the "no similar photos yet" copy: saying that
                    // while the encoder is loading (or the source is unreadable) is a lie.
                    controller.unavailable == SearchUnavailable.ReferenceUnavailable ->
                        referenceTitle to referenceBody
                    // The query did not finish in its bound. That is the app's problem, stated
                    // calmly, and the rest of search still works.
                    controller.unavailable == SearchUnavailable.TimedOut ->
                        timedOutTitle to timedOutBody
                    // A first encoder load is not "no such photo": say what is happening.
                    controller.unavailableNow == SearchUnavailable.Preparing -> preparing to off
                    controller.unavailableNow == SearchUnavailable.Restarting -> restarting to off
                    controller.unavailableNow == SearchUnavailable.Throttled -> throttled to off
                    controller.unavailableNow == SearchUnavailable.RuntimeFailure -> failed to off
                    controller.unavailableNow == SearchUnavailable.RuntimeError ->
                        runtimeFailed to off
                    controller.unavailableNow == SearchUnavailable.RuntimeBusy ->
                        busyTitle to busyBody
                    // The corpus is being rebuilt into another space (or is paused): visual ranking
                    // is withheld on purpose, so this is never "no matching photo".
                    controller.unavailableNow == SearchUnavailable.Rebuilding -> rebuilding to off
                    similar -> similarTitle to similarBody
                    controller.unavailableNow != null || c.total <= 0 -> generic to off
                    else ->
                        titleFormat.format(formatter.format(c.visualIndexed)) to
                            bodyFormat.format(formatter.format(c.total))
                }
            }
        }
    LumaStatePanel(
        kind = LumaStateKind.Partial,
        title = copy.first,
        body = copy.second,
        modifier = Modifier.fillMaxSize().padding(contentPadding).testTag(SEARCH_STATE_TAG),
        material = SEARCH_STATE_MATERIAL,
        placement = LumaStatePlacement.LowerStart,
        action = {
            if (
                !controller.coverage.space(app.luma.core.model.IndexSpace.Visual).consented &&
                    onOpenSettings != null
            ) {
                LumaLinkButton(
                    stringResource(R.string.search_coverage_open_settings),
                    onOpenSettings,
                )
            } else if (isLoadingVisual(controller.unavailableNow, controller.encoderReady)) {
                // The model is still coming up; retrying now just adds another cold request.
                LumaLinkButton(
                    stringResource(R.string.search_visual_details),
                    onClick = { controller.coverageOpen = true },
                )
            } else if (
                when (controller.unavailableNow) {
                    SearchUnavailable.Preparing,
                    SearchUnavailable.TimedOut,
                    SearchUnavailable.Restarting,
                    SearchUnavailable.RuntimeBusy,
                    SearchUnavailable.RuntimeFailure,
                    SearchUnavailable.RuntimeError -> true
                    else -> false
                }
            ) {
                LumaLinkButton(stringResource(R.string.search_retry), controller::refreshCurrent)
            } else {
                LumaLinkButton(
                    stringResource(R.string.search_coverage),
                    onClick = { controller.coverageOpen = true },
                )
            }
        },
    )
}

/**
 * Documents with no cards. Browsing the space reads the Visual space's real readiness: a partial
 * pass says Gallery is still looking, a complete pass says none look like documents, and a missing
 * pack or consent says what to do. A typed query inside Documents keeps the ordinary empty-result
 * help below instead, so this never hides a real "no match" behind a space state.
 */
@Composable
internal fun DocumentsEmptyPanel(
    controller: SearchController,
    mode: SearchMode,
    actions: ResultActions,
    cellPx: Int,
    contentPadding: PaddingValues,
    onOpenSettings: (() -> Unit)?,
) {
    // Only the untouched Documents scope is a browsing space. A typed query, find-similar or any
    // extra filter is a real search: use the ordinary empty-result help so the space copy never
    // explains away a filter that matched nothing.
    val browsing =
        controller.text.isBlank() &&
            controller.image == null &&
            controller.scope == SearchScope(hasText = true)
    if (!browsing) {
        if (mode == SearchMode.NotReady) NotReadyPanel(controller, contentPadding, onOpenSettings)
        else NoResultsPanel(controller, actions, cellPx, contentPadding)
        return
    }
    val state by
        remember(controller) {
            derivedStateOf { documentsEmptyState(controller.coverage) }
        }
    val title: String
    val body: String
    val kind: LumaStateKind
    when (state) {
        DocumentsEmptyState.Loading,
        DocumentsEmptyState.StillLooking -> {
            title = stringResource(R.string.documents_empty_looking_title)
            body = stringResource(R.string.documents_empty_looking_body)
            kind = LumaStateKind.Partial
        }
        DocumentsEmptyState.NoneFound -> {
            title = stringResource(R.string.documents_empty_none_title)
            body = stringResource(R.string.documents_empty_none_body)
            kind = LumaStateKind.Empty
        }
        DocumentsEmptyState.ConsentOff -> {
            title = stringResource(R.string.documents_empty_off_title)
            body = stringResource(R.string.documents_empty_off_body)
            kind = LumaStateKind.Unavailable
        }
        DocumentsEmptyState.ModelMissing -> {
            title = stringResource(R.string.documents_empty_model_title)
            body = stringResource(R.string.documents_empty_model_body)
            kind = LumaStateKind.Unavailable
        }
    }
    val openSettings = onOpenSettings
    val settingsAction: (@Composable () -> Unit)? =
        if (openSettings == null) null
        else {
            {
                LumaLinkButton(
                    stringResource(R.string.documents_open_settings),
                    onClick = openSettings,
                )
            }
        }
    LumaStatePanel(
        kind = kind,
        title = title,
        body = body,
        modifier = Modifier.fillMaxSize().padding(contentPadding).testTag(SEARCH_STATE_TAG),
        material = SEARCH_STATE_MATERIAL,
        placement = LumaStatePlacement.LowerStart,
        action = {
            LumaLinkButton(
                stringResource(R.string.search_coverage),
                onClick = { controller.coverageOpen = true },
            )
        },
        secondaryAction = settingsAction,
    )
}

/**
 * The face scope removed every person-matched photo. This is not "no results": the photos exist,
 * the user asked to leave them out, and one action brings them back. It also names what remains
 * (literal and visual matches) so the toggle explains itself after the fact.
 */
@Composable
internal fun PeopleHiddenPanel(controller: SearchController, contentPadding: PaddingValues) {
    LumaStatePanel(
        kind = LumaStateKind.Empty,
        title = stringResource(R.string.search_faces_hidden_title),
        body = stringResource(R.string.search_faces_hidden_body),
        modifier = Modifier.fillMaxSize().padding(contentPadding).testTag(SEARCH_STATE_TAG),
        material = SEARCH_STATE_MATERIAL,
        placement = LumaStatePlacement.LowerStart,
        action = {
            LumaFilterChip(
                label = stringResource(R.string.search_faces_show),
                selected = false,
                onSelectedChange = { controller.setPeopleHidden(false) },
                icon = LumaIcons.Person,
            )
        },
    )
}

/**
 * Complete index, nothing above the floor (empty-edge-states.md `search_no_results`): the headline
 * names the query, then reformulation chips with counts (tap applies, Back restores the original),
 * then Closest matches at 72% (still openable).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NoResultsPanel(
    controller: SearchController,
    actions: ResultActions,
    cellPx: Int,
    contentPadding: PaddingValues,
) {
    val text = controller.text.trim()
    val similar = controller.image != null && text.isEmpty()
    val title =
        when {
            similar -> stringResource(R.string.search_similar_none_title)
            text.isNotEmpty() -> stringResource(R.string.search_no_results_title, "“$text”")
            else -> stringResource(R.string.search_no_results_generic)
        }
    val reformulations = controller.reformulations
    val done = controller.reformulated
    val formatter = rememberCountFormat()
    val locale = LocalConfiguration.current.locales[0]
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(scroll)
            .lumaScrollIndicator(scroll)
            .padding(contentPadding)
            .padding(top = 24.dp, bottom = 24.dp)
    ) {
        LumaText(
            title,
            Modifier.padding(horizontal = 24.dp).semantics { heading() },
            style = LumaTheme.typography.headline,
            color = LumaTheme.colors.content,
        )
        Spacer(Modifier.height(12.dp))
        when {
            reformulations.isNotEmpty() -> {
                LumaText(
                    stringResource(R.string.search_no_results_reformulate),
                    Modifier.padding(horizontal = 24.dp),
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    Modifier.padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (r in reformulations) {
                        val label = reformulationLabel(r, controller, locale)
                        LumaFilterChip(
                            label =
                                stringResource(
                                    R.string.search_reformulate_count,
                                    label,
                                    formatter.format(r.count),
                                ),
                            selected = false,
                            onSelectedChange = { controller.applyReformulation(r) },
                            icon = LumaIcons.Search,
                        )
                    }
                }
            }
            done ->
                LumaText(
                    stringResource(R.string.search_no_results_fallback),
                    Modifier.padding(horizontal = 24.dp),
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
            else -> Spacer(Modifier.height(LumaTheme.layout.chipHeight))
        }
        val closest = reformulations.firstOrNull()?.top.orEmpty()
        if (closest.isNotEmpty()) {
            Spacer(Modifier.height(28.dp))
            SectionLabel(
                stringResource(R.string.search_closest),
                Modifier.padding(horizontal = LumaTheme.spacing.screenMargin),
            )
            ClosestStrip(closest, actions, cellPx)
        }
    }
}

@Composable
private fun reformulationLabel(
    r: ReformulationResult,
    controller: SearchController,
    locale: java.util.Locale,
): String {
    val f = r.reformulation
    return when (f.kind) {
        ReformulationKind.DropScope -> {
            val name =
                f.droppedPerson?.let { controller.personNames[it] }
                    ?: stringResource(R.string.search_scope_person_unnamed)
            stringResource(R.string.search_reformulate_without, name)
        }
        ReformulationKind.WidenDate -> {
            val range = f.range
            val label =
                if (range == null) "" else remember(range, locale) { formatRange(range, locale) }
            stringResource(R.string.search_reformulate_around, label)
        }
        ReformulationKind.DropTerm,
        ReformulationKind.Synonym -> f.query.text.orEmpty()
    }
}

/** Faint, openable nearest matches in the results grid's own geometry (3 columns). */
@Composable
private fun ClosestStrip(hits: List<SearchHit>, actions: ResultActions, cellPx: Int) {
    val grid = LumaTheme.layout.photoGrid
    Column(
        Modifier.fillMaxWidth().padding(horizontal = grid.outerInset),
        verticalArrangement = Arrangement.spacedBy(grid.gutter),
    ) {
        for (row in hits.chunked(grid.columns)) {
            Row(horizontalArrangement = Arrangement.spacedBy(grid.gutter)) {
                for (hit in row) {
                    ResultCell(
                        id = hit.mediaId.value,
                        uri = hit.uri,
                        revision = hit.revision,
                        video = hit.kind == MediaKind.Video,
                        durationSeconds = (hit.durationMillis / 1000L).toInt(),
                        cellPx = cellPx,
                        actions = actions,
                        faint = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(grid.columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

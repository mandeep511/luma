package app.luma.feature.search.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.model.AiFilter
import app.luma.core.model.MediaKind
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaIndexingCard
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaScopeChip
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.state.CoverageCopy
import app.luma.feature.search.state.CoverageMeasure
import app.luma.feature.search.state.CoverageRow
import app.luma.feature.search.state.CoverageSpace
import app.luma.feature.search.state.DatePreset
import app.luma.feature.search.state.SearchController
import app.luma.feature.search.state.coverageCopy
import app.luma.feature.search.state.coverageMeasure
import app.luma.feature.search.state.coverageRows
import app.luma.feature.search.state.range
import java.text.NumberFormat
import java.time.ZoneId

/**
 * Filters (spec screen 06: people, date, source and media type) plus the AI information filter
 * (ai-image-provenance.md §6.3), including "AI-generated". Every change applies at once (the query
 * supersedes in place, results stream behind the scrim); Done just closes.
 *
 * TODO(sources): editing sources/folders needs a sources list (FoldersRepository / Sources); today
 *   a sources scope set elsewhere shows as a removable chip in the scope row.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FiltersSheet(controller: SearchController) {
    // A sheet is a reading surface: never let the search field's keyboard cover its chips.
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(controller.filtersOpen) {
        if (controller.filtersOpen) {
            focus.clearFocus(force = true)
            keyboard?.hide()
        }
    }
    LumaBottomSheet(
        visible = controller.filtersOpen,
        onDismissRequest = { controller.filtersOpen = false },
        title = stringResource(R.string.search_filters_title),
        // This sheet owns its scroll so Reset and Done stay pinned above the navigation bar.
        scrollableBody = false,
    ) {
        val scope = controller.scope
        val names = controller.personNames
        val unnamed = stringResource(R.string.search_scope_person_unnamed)
        // Presets are computed once per opening, in the user's zone.
        val presets = remember {
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            DatePreset.entries.map { it to it.range(now, zone) }
        }
        // The footer is outside the scroll and the scroll is capped by the sheet's height, so Reset
        // and Done are reachable on open even when every section is present (emulator 12 Nov 2026).
        // The sheet owns the IME inset now; adding it here would count the keyboard twice.
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            val sheetScroll = rememberScrollState()
            Column(
                Modifier.weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(sheetScroll)
                    .lumaScrollIndicator(sheetScroll)
            ) {
                SheetSection(stringResource(R.string.search_filters_people))
                if (scope.people.isEmpty()) {
                    LumaText(
                        stringResource(R.string.search_filters_people_none),
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (id in scope.people) {
                            LumaScopeChip(
                                label = names[id] ?: unnamed,
                                onRemove = { controller.removePerson(id) },
                                leadingIcon = LumaIcons.Person,
                            )
                        }
                    }
                }

                SheetSection(stringResource(R.string.search_filters_date))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LumaFilterChip(
                        label = stringResource(R.string.search_filters_date_any),
                        selected = scope.time == null,
                        onSelectedChange = { controller.setTime(null) },
                    )
                    for ((preset, range) in presets) {
                        LumaFilterChip(
                            label =
                                stringResource(
                                    when (preset) {
                                        DatePreset.ThisMonth -> R.string.search_filters_date_month
                                        DatePreset.ThisYear -> R.string.search_filters_date_year
                                        DatePreset.Last12Months -> R.string.search_filters_date_12
                                    }
                                ),
                            selected = scope.time == range,
                            onSelectedChange = { on ->
                                controller.setTime(if (on) range else null)
                            },
                            icon = LumaIcons.Calendar,
                        )
                    }
                }

                SheetSection(stringResource(R.string.search_filters_type))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LumaFilterChip(
                        label = stringResource(R.string.search_scope_photos),
                        selected = MediaKind.Image in scope.kinds,
                        onSelectedChange = { controller.setKind(MediaKind.Image, it) },
                        icon = LumaIcons.Image,
                    )
                    LumaFilterChip(
                        label = stringResource(R.string.search_scope_videos),
                        selected = MediaKind.Video in scope.kinds,
                        onSelectedChange = { controller.setKind(MediaKind.Video, it) },
                        icon = LumaIcons.Play,
                    )
                    LumaFilterChip(
                        label = stringResource(R.string.search_scope_favorites),
                        selected = scope.favoritesOnly,
                        onSelectedChange = controller::setFavoritesOnly,
                        icon = LumaIcons.Heart,
                    )
                }

                SheetSection(stringResource(R.string.search_filters_content))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LumaFilterChip(
                        label = stringResource(R.string.search_filters_text),
                        selected = scope.hasText,
                        onSelectedChange = controller::setHasText,
                        icon = LumaIcons.Pencil,
                    )
                }

                SheetSection(stringResource(R.string.search_filters_ai))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (filter in AI_FILTERS) {
                        LumaFilterChip(
                            label = aiFilterLabel(filter),
                            selected = scope.ai == filter,
                            onSelectedChange = { on ->
                                controller.setAiFilter(if (on) filter else null)
                            },
                            icon =
                                if (filter == AiFilter.HasContentCredentials) LumaIcons.SealCheck
                                else LumaIcons.Sparkle,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                LumaSwitchRow(
                    title = stringResource(R.string.search_ai_estimates),
                    checked = scope.includeAiEstimates,
                    onCheckedChange = controller::setIncludeAiEstimates,
                    supporting = stringResource(R.string.search_ai_estimates_supporting),
                    enabled = scope.ai == AiFilter.AnyAi,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth()) {
                LumaButton(
                    stringResource(R.string.search_filters_reset),
                    onClick = controller::resetFilters,
                    style = LumaButtonStyle.Text,
                )
                Spacer(Modifier.weight(1f))
                LumaButton(
                    stringResource(R.string.search_filters_done),
                    onClick = { controller.filtersOpen = false },
                )
            }
        }
    }
}

/** "AI-generated" first: the filter most people want (any AI signal). */
private val AI_FILTERS =
    listOf(
        AiFilter.AnyAi,
        AiFilter.MadeWithAi,
        AiFilter.EditedWithAi,
        AiFilter.HasContentCredentials,
    )

@Composable
private fun SheetSection(title: String) {
    Spacer(Modifier.height(20.dp))
    LumaText(
        title,
        Modifier.padding(bottom = 10.dp).semantics { heading() },
        style = LumaTheme.typography.caption,
        color = LumaTheme.colors.contentSecondary,
    )
}

/**
 * Coverage (spec screen 06): separate readiness for visual search, text and people. Each card reads
 * its own space ([app.luma.core.model.SearchSpaceCoverage]) rather than repeating one aggregate:
 * model presence, consent, committed results, durable queue depth and failures are all real. Counts
 * are read in each card's leaf text and the bars in draw, so a coverage tick recomposes the cards
 * and nothing else. A missing pack on a shipped space offers "Open Settings" when [onOpenSettings]
 * is wired; its copy is "Model not downloaded". Text without an executor still says "Not available
 * on this build".
 */
@Composable
internal fun CoverageSheet(
    controller: SearchController,
    onOpenSettings: (() -> Unit)? = null,
) {
    // A sheet is a reading surface: never let the search field's keyboard cover its rows.
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(controller.coverageOpen) {
        if (controller.coverageOpen) {
            focus.clearFocus(force = true)
            keyboard?.hide()
        }
    }
    LumaBottomSheet(
        visible = controller.coverageOpen,
        onDismissRequest = { controller.coverageOpen = false },
        title = stringResource(R.string.search_coverage_title),
    ) {
        val formatter = rememberCountFormat()
        val rows by
            remember(controller) {
                derivedStateOf { coverageRows(controller.coverage) }
            }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            for (row in rows) {
                CoverageCard(row = row, formatter = formatter, onOpenSettings = onOpenSettings)
            }
            LumaText(
                stringResource(R.string.search_coverage_note),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
        }
    }
}

/**
 * One space card. The count line names the measure ("photos searchable", "photos checked for
 * text/faces"), never a shared "of" that could read as understanding; an unreported total shows no
 * count rather than "0 of 0".
 */
@Composable
private fun CoverageCard(
    row: CoverageRow,
    formatter: NumberFormat,
    onOpenSettings: (() -> Unit)?,
) {
    val countFormat = stringResource(row.space.countRes())
    val scanFormat = stringResource(R.string.search_coverage_checked)
    val progressCount = row.checked ?: row.indexed
    val copy = coverageCopy(row)
    val openSettings = onOpenSettings
    val settingsAction: (@Composable () -> Unit)? =
        if (
            (copy == CoverageCopy.ModelMissing ||
                copy == CoverageCopy.ConsentOff ||
                copy == CoverageCopy.PeopleConsentOff) && openSettings != null
        ) {
            { LumaLinkButton(stringResource(R.string.search_coverage_open_settings), openSettings) }
        } else null
    LumaIndexingCard(
        title = stringResource(row.space.titleRes()),
        status = coverageStatus(row),
        countLabel = {
            if (row.total <= 0) ""
            else if (row.checked != null)
                scanFormat.format(formatter.format(progressCount), formatter.format(row.total), formatter.format(row.indexed))
            else countFormat.format(formatter.format(row.indexed), formatter.format(row.total))
        },
        progress = {
            if (row.total <= 0) 0f else (progressCount.toFloat() / row.total).coerceIn(0f, 1f)
        },
        action = settingsAction,
    )
}

private fun CoverageSpace.titleRes(): Int =
    when (this) {
        CoverageSpace.Visual -> R.string.search_coverage_visual
        CoverageSpace.Text -> R.string.search_coverage_text
        CoverageSpace.People -> R.string.search_coverage_people
    }

private fun CoverageSpace.countRes(): Int =
    when (coverageMeasure(this)) {
        CoverageMeasure.PhotosSearchable -> R.string.search_coverage_count
        CoverageMeasure.PhotosWithText -> R.string.search_coverage_count_text
        CoverageMeasure.PhotosWithFaces -> R.string.search_coverage_count_people
    }

private fun CoverageSpace.waitingRes(): Int =
    when (this) {
        CoverageSpace.Visual -> R.string.search_coverage_status_waiting
        CoverageSpace.Text -> R.string.search_coverage_status_waiting_text
        CoverageSpace.People -> R.string.search_coverage_status_waiting_people
    }

private fun CoverageSpace.queuedRes(): Int =
    when (this) {
        CoverageSpace.Visual -> R.string.search_coverage_status_queued
        CoverageSpace.Text -> R.string.search_coverage_status_queued_text
        CoverageSpace.People -> R.string.search_coverage_status_queued_people
    }

private fun CoverageSpace.resumingRes(): Int =
    when (this) {
        CoverageSpace.Visual -> R.string.search_coverage_status_resuming
        CoverageSpace.Text -> R.string.search_coverage_status_resuming_text
        CoverageSpace.People -> R.string.search_coverage_status_resuming_people
    }

private fun CoverageSpace.indexingRes(): Int =
    when (this) {
        CoverageSpace.Visual -> R.string.search_coverage_status_indexing
        CoverageSpace.Text -> R.string.search_coverage_status_indexing_text
        CoverageSpace.People -> R.string.search_coverage_status_indexing_people
    }

private fun CoverageSpace.partialRes(): Int =
    when (this) {
        CoverageSpace.Visual -> R.string.search_coverage_status_partial
        CoverageSpace.Text -> R.string.search_coverage_status_partial_text
        CoverageSpace.People -> R.string.search_coverage_status_partial_people
    }

private fun CoverageSpace.completeRes(): Int =
    when (this) {
        CoverageSpace.Visual -> R.string.search_coverage_status_complete
        CoverageSpace.Text -> R.string.search_coverage_status_complete_text
        CoverageSpace.People -> R.string.search_coverage_status_complete_people
    }

private fun CoverageSpace.failedRes(): Int =
    when (this) {
        CoverageSpace.Visual -> R.string.search_coverage_status_failed
        CoverageSpace.Text -> R.string.search_coverage_status_failed
        CoverageSpace.People -> R.string.search_coverage_status_failed_people
    }

@Composable
private fun coverageStatus(row: CoverageRow): String =
    when (coverageCopy(row)) {
        CoverageCopy.Waiting -> stringResource(row.space.waitingRes())
        CoverageCopy.NotSupported -> stringResource(R.string.search_coverage_status_unsupported)
        CoverageCopy.ConsentOff ->
            stringResource(
                if (row.space == CoverageSpace.Text) R.string.search_coverage_text_off
                else R.string.search_coverage_status_consent_off
            )
        CoverageCopy.PeopleConsentOff -> stringResource(R.string.search_coverage_people_off)
        CoverageCopy.ModelMissing -> stringResource(R.string.search_coverage_status_model_missing)
        CoverageCopy.Queued ->
            stringResource(
                row.space.queuedRes(),
                formatCount(row.queued),
            )
        CoverageCopy.Resuming -> stringResource(row.space.resumingRes())
        CoverageCopy.Indexing ->
            stringResource(
                row.space.indexingRes(),
                formatCount(row.queued),
            )
        CoverageCopy.Partial -> stringResource(row.space.partialRes())
        CoverageCopy.Complete -> stringResource(row.space.completeRes())
        CoverageCopy.Failed -> stringResource(row.space.failedRes(), formatCount(row.failed))
        CoverageCopy.Resolved ->
            stringResource(
                when (row.space) {
                    CoverageSpace.Visual -> R.string.search_coverage_resolved_visual
                    CoverageSpace.Text -> R.string.search_coverage_resolved_text
                    CoverageSpace.People -> R.string.search_coverage_resolved_people
                }
            )
        // Only People can land here (see coverageCopy): zero face rows, scan settled.
        CoverageCopy.ResolvedNone -> stringResource(R.string.search_coverage_resolved_people_none)
    }

/**
 * Small live counts in status copy use a grouped integer; a plain number for the test-size case.
 */
private fun formatCount(n: Int): String =
    if (n < 1_000) n.toString() else String.format(java.util.Locale.getDefault(), "%,d", n)

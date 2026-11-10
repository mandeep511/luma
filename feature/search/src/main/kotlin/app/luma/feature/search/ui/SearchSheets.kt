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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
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
import app.luma.designsystem.component.LumaScopeChip
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.state.DatePreset
import app.luma.feature.search.state.SearchController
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
    LumaBottomSheet(
        visible = controller.filtersOpen,
        onDismissRequest = { controller.filtersOpen = false },
        title = stringResource(R.string.search_filters_title),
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
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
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
                        onSelectedChange = { on -> controller.setTime(if (on) range else null) },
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

            Spacer(Modifier.height(24.dp))
            Row {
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
 * Coverage (spec screen 06): separate readiness for visual search, text and people. Counts are read
 * in each card's leaf text and the bars in draw, so a coverage tick (at most ~1 Hz) recomposes
 * three text nodes and nothing else.
 */
@Composable
internal fun CoverageSheet(controller: SearchController) {
    LumaBottomSheet(
        visible = controller.coverageOpen,
        onDismissRequest = { controller.coverageOpen = false },
        title = stringResource(R.string.search_coverage_title),
    ) {
        val formatter = rememberCountFormat()
        val count = stringResource(R.string.search_coverage_count)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CoverageCard(
                title = stringResource(R.string.search_coverage_visual),
                status = stringResource(R.string.search_coverage_visual_status),
                done = { controller.coverage.visualIndexed },
                total = { controller.coverage.total },
                countFormat = count,
                formatter = formatter,
            )
            CoverageCard(
                title = stringResource(R.string.search_coverage_text),
                status = stringResource(R.string.search_coverage_text_status),
                done = { controller.coverage.textIndexed },
                total = { controller.coverage.total },
                countFormat = count,
                formatter = formatter,
            )
            CoverageCard(
                title = stringResource(R.string.search_coverage_people),
                status = stringResource(R.string.search_coverage_people_status),
                done = { controller.coverage.facesIndexed },
                total = { controller.coverage.total },
                countFormat = count,
                formatter = formatter,
            )
            LumaText(
                stringResource(R.string.search_coverage_note),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
        }
    }
}

@Composable
private fun CoverageCard(
    title: String,
    status: String,
    done: () -> Int,
    total: () -> Int,
    countFormat: String,
    formatter: NumberFormat,
) {
    LumaIndexingCard(
        title = title,
        status = status,
        countLabel = { countFormat.format(formatter.format(done()), formatter.format(total())) },
        progress = {
            val t = total()
            if (t <= 0) 0f else (done().toFloat() / t).coerceIn(0f, 1f)
        },
    )
}

package app.luma.feature.search.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.luma.core.common.automation.AutomationTag
import app.luma.core.model.AiFilter
import app.luma.core.model.MediaKind
import app.luma.core.model.SuggestionKind
import app.luma.core.model.TimeRange
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaScopeChip
import app.luma.designsystem.component.LumaSearchField
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.state.SearchController
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The open query field (mock 06): back, the query, clear, and the image-query button. The only
 * composable that reads `controller.text` (plus the derived hasText bit that names the Documents
 * placeholder), so a keystroke recomposes the field and nothing else. Every edit supersedes the
 * running query immediately (no debounce; see SearchController).
 */
@Composable
internal fun QueryField(
    controller: SearchController,
    focusRequester: FocusRequester,
    onBack: () -> Unit,
    onImageQuery: (() -> Unit)?,
    modifier: Modifier = Modifier,
    surface: SearchSurface = SearchSurface.Search,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    // Only a Documents-scope change should re-read this; unrelated scope edits keep the field
    // still.
    val documentsScope by remember(controller) { derivedStateOf { controller.scope.hasText } }
    val placeholder =
        when {
            controller.image != null -> stringResource(R.string.search_placeholder_similar)
            // The chip can be removed; the placeholder follows the real scope, not the host.
            surface == SearchSurface.Documents && documentsScope ->
                stringResource(R.string.search_placeholder_documents)
            else -> stringResource(R.string.search_placeholder)
        }
    val imageLabel = stringResource(R.string.search_image_query)
    LumaSearchField(
        value = controller.text,
        onValueChange = controller::onTextChange,
        modifier = modifier.padding(horizontal = 4.dp),
        placeholder = placeholder,
        onBack = onBack,
        onSearch = {
            controller.onSubmit()
            keyboard?.hide()
        },
        focusRequester = focusRequester,
        clearContentDescription = stringResource(R.string.search_clear),
        automationTag = AutomationTag.SEARCH_FIELD,
        trailing =
            if (onImageQuery == null) null
            else {
                { LumaIconButton(LumaIcons.ImageQuery, imageLabel, onClick = onImageQuery) }
            },
    )
}

/**
 * Editable scope chips (person, date, type, favourites, AI, sources, image), the Filter chip, then
 * typing suggestions, in one horizontally scrolling row of fixed height, so chips arriving or
 * leaving never shift the results below (no layout shift).
 */
@Composable
internal fun ScopeRow(controller: SearchController, modifier: Modifier = Modifier) {
    val scope = controller.scope
    val image = controller.image
    val names = controller.personNames
    val suggestions = controller.suggestions
    val moreLike = controller.moreLike
    val unnamed = stringResource(R.string.search_scope_person_unnamed)
    val similar =
        if (image?.region != null) stringResource(R.string.search_scope_similar_region)
        else stringResource(R.string.search_scope_similar)
    val photos = stringResource(R.string.search_scope_photos)
    val videos = stringResource(R.string.search_scope_videos)
    val favourites = stringResource(R.string.search_scope_favorites)
    val documents = stringResource(R.string.search_scope_documents)
    val filter = stringResource(R.string.search_filter)
    val removeFormat = stringResource(R.string.search_remove_scope)
    val hidePeople = controller.hidePeople
    val showFaceScope = controller.showFaceScope
    val selectPart = stringResource(R.string.search_region_select)
    val regionSelected = stringResource(R.string.search_region_selected)
    val hideFaces = stringResource(R.string.search_faces_hide)
    val facesHidden = stringResource(R.string.search_faces_hidden)
    val aiLabel = scope.ai?.let { aiFilterLabel(it) }
    val sourcesLabel =
        when {
            scope.sources.isNotEmpty() ->
                stringResource(R.string.search_scope_sources, scope.sources.size)
            scope.folders.isNotEmpty() ->
                stringResource(R.string.search_scope_folders, scope.folders.size)
            else -> null
        }
    val moreLabel =
        if (moreLike.isEmpty()) null
        else stringResource(R.string.search_scope_more_like, moreLike.size)
    val locale = LocalConfiguration.current.locales[0]
    val dateLabel = scope.time?.let { t -> remember(t, locale) { formatRange(t, locale) } }
    LazyRow(
        modifier.fillMaxWidth().heightIn(min = LumaTheme.layout.chipHeight + 12.dp),
        contentPadding =
            PaddingValues(horizontal = LumaTheme.spacing.screenMargin, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (image != null)
            item(key = "img", contentType = CHIP) {
                LumaScopeChip(
                    label = similar,
                    onRemove = controller::clearImage,
                    leadingIcon = LumaIcons.ImageQuery,
                    removeContentDescription = removeFormat.format(similar),
                )
            }
        if (image != null)
            item(key = "region", contentType = FILTER) {
                val label = if (image.region != null) regionSelected else selectPart
                LumaFilterChip(
                    label = label,
                    selected = image.region != null,
                    onSelectedChange = { controller.regionOpen = true },
                    icon = LumaIcons.Frame,
                )
            }
        if (showFaceScope)
            item(key = "faces", contentType = FILTER) {
                LumaFilterChip(
                    label = if (hidePeople) facesHidden else hideFaces,
                    selected = hidePeople,
                    onSelectedChange = controller::setPeopleHidden,
                    icon = LumaIcons.Person,
                )
            }
        for (id in scope.people) {
            item(key = "p:${id.value}", contentType = CHIP) {
                val label = names[id] ?: unnamed
                LumaScopeChip(
                    label = label,
                    onRemove = { controller.removePerson(id) },
                    leadingIcon = LumaIcons.Person,
                    removeContentDescription = removeFormat.format(label),
                )
            }
        }
        if (dateLabel != null)
            item(key = "date", contentType = CHIP) {
                LumaScopeChip(
                    label = dateLabel,
                    onRemove = { controller.setTime(null) },
                    onClick = { controller.filtersOpen = true },
                    leadingIcon = LumaIcons.Calendar,
                    removeContentDescription = removeFormat.format(dateLabel),
                )
            }
        for (kind in scope.kinds) {
            item(key = "k:${kind.name}", contentType = CHIP) {
                val label = if (kind == MediaKind.Video) videos else photos
                LumaScopeChip(
                    label = label,
                    onRemove = { controller.setKind(kind, false) },
                    leadingIcon = if (kind == MediaKind.Video) LumaIcons.Play else LumaIcons.Image,
                    removeContentDescription = removeFormat.format(label),
                )
            }
        }
        if (scope.hasText)
            item(key = "text", contentType = CHIP) {
                val label = documents
                LumaScopeChip(
                    label = label,
                    onRemove = { controller.setHasText(false) },
                    leadingIcon = LumaIcons.Pencil,
                    removeContentDescription = removeFormat.format(label),
                )
            }
        if (scope.favoritesOnly)
            item(key = "fav", contentType = CHIP) {
                LumaScopeChip(
                    label = favourites,
                    onRemove = { controller.setFavoritesOnly(false) },
                    leadingIcon = LumaIcons.HeartFilled,
                    removeContentDescription = removeFormat.format(favourites),
                )
            }
        if (aiLabel != null)
            item(key = "ai", contentType = CHIP) {
                LumaScopeChip(
                    label = aiLabel,
                    onRemove = { controller.setAiFilter(null) },
                    leadingIcon = LumaIcons.Sparkle,
                    removeContentDescription = removeFormat.format(aiLabel),
                )
            }
        if (sourcesLabel != null)
            item(key = "src", contentType = CHIP) {
                LumaScopeChip(
                    label = sourcesLabel,
                    onRemove = controller::clearSources,
                    leadingIcon = LumaIcons.Folder,
                    removeContentDescription = removeFormat.format(sourcesLabel),
                )
            }
        if (moreLabel != null)
            item(key = "more", contentType = CHIP) {
                LumaScopeChip(
                    label = moreLabel,
                    onRemove = controller::clearImage,
                    leadingIcon = LumaIcons.Sparkle,
                    removeContentDescription = removeFormat.format(moreLabel),
                )
            }
        item(key = "filter", contentType = FILTER) {
            LumaFilterChip(
                label = filter,
                selected = false,
                onSelectedChange = { controller.filtersOpen = true },
                icon = LumaIcons.Filter,
            )
        }
        for (s in suggestions) {
            item(key = "s:${s.id}", contentType = SUGGESTION) {
                LumaFilterChip(
                    label = s.label,
                    selected = false,
                    onSelectedChange = { controller.applySuggestion(s) },
                    icon = suggestionIcon(s.kind),
                )
            }
        }
    }
}

private const val CHIP = 0
private const val FILTER = 1
private const val SUGGESTION = 2

internal fun suggestionIcon(kind: SuggestionKind) =
    when (kind) {
        SuggestionKind.Person -> LumaIcons.Person
        SuggestionKind.Place -> LumaIcons.Compass
        SuggestionKind.Thing -> LumaIcons.Sparkle
        SuggestionKind.Date -> LumaIcons.Calendar
        SuggestionKind.Recent -> LumaIcons.Clock
        SuggestionKind.Collection -> LumaIcons.Collection
    }

@Composable
internal fun aiFilterLabel(filter: AiFilter): String =
    when (filter) {
        AiFilter.AnyAi -> stringResource(R.string.search_ai_any)
        AiFilter.MadeWithAi -> stringResource(R.string.search_ai_made)
        AiFilter.EditedWithAi -> stringResource(R.string.search_ai_edited)
        AiFilter.HasContentCredentials -> stringResource(R.string.search_ai_credentials)
    }

/**
 * Compact chip label for a time range: "Aug 2026" for a calendar month, "3 Aug – 9 Aug 2026" within
 * a year, otherwise "Jun 2025 – Aug 2026". Called once per range (remembered).
 */
internal fun formatRange(
    range: TimeRange,
    locale: Locale,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val month = DateTimeFormatter.ofPattern("MMM yyyy", locale)
    val day = DateTimeFormatter.ofPattern("d MMM", locale)
    val dayYear = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
    val from = range.fromMillis?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
    val to = range.toMillis?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
    return when {
        from == null && to == null -> ""
        from == null -> "… – ${to!!.format(dayYear)}"
        to == null -> "${from.format(dayYear)} – …"
        from.year == to.year &&
            from.month == to.month &&
            from.dayOfMonth == 1 &&
            to.dayOfMonth == to.lengthOfMonth() -> from.format(month)
        from.year == to.year -> "${from.format(day)} – ${to.format(dayYear)}"
        else -> "${from.format(month)} – ${to.format(month)}"
    }
}

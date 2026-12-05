package app.luma.feature.search.ui

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.ViewportPrefetch
import app.luma.core.imageloading.ThumbnailResult
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.PersonId
import app.luma.core.model.SearchQuery
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaMediaBadges
import app.luma.designsystem.component.LumaMediaTile
import app.luma.designsystem.component.LumaTileExpandButton
import app.luma.designsystem.component.LumaTileSelection
import app.luma.designsystem.component.LumaTileState
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.gesture.LumaGridDragSelection
import app.luma.designsystem.gesture.LumaGridGestureHandler
import app.luma.designsystem.gesture.lumaGridGestures
import app.luma.designsystem.photo.LocalPhotoGridTarget
import app.luma.designsystem.photo.rememberLazyPhotoGridTarget
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.data.PreviewLookup
import app.luma.feature.search.data.PreviewRef
import app.luma.feature.search.state.CoverageLine
import app.luma.feature.search.state.PersonMatch
import app.luma.feature.search.state.ResultsEnd
import app.luma.feature.search.state.SearchController
import app.luma.feature.search.state.resultsEnd
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Behaviour shared by every result cell: one instance per screen, never per item. Click handlers
 * look the hit up by id at click time, so cells take only primitives and skip when a refined
 * snapshot changes a hit's score or evidence.
 */
@Stable
internal class ResultActions(
    val controller: SearchController,
    val pipeline: ThumbnailPipeline,
    val onOpen: (MediaId, SearchQuery) -> Unit,
    val photoLabel: String,
    val videoLabel: String,
    val evidenceLabel: String,
    /** Resolves a person's cover media for the people strip; null when the host cannot. */
    val previews: PreviewLookup? = null,
    /** Opens the existing People person page. */
    val onOpenPerson: (PersonId) -> Unit = {},
) {
    fun open(id: Long) {
        controller.onOpenResult(id)
        onOpen(MediaId(id), controller.viewerQuery(id))
    }

    fun evidence(id: Long) {
        val hit = controller.hitById(id) ?: return
        controller.showEvidence(hit)
    }

    fun person(id: PersonId) = onOpenPerson(id)
}

/** Test probe: counts cell compositions (recomposition-scope tests). One null check otherwise. */
internal object SearchProbe {
    @JvmField var onCellComposed: ((id: Long) -> Unit)? = null
    @JvmField var onGridComposed: (() -> Unit)? = null
    @JvmField var onScreenComposed: (() -> Unit)? = null
}

internal const val RESULTS_GRID_TAG = "search-results"
private const val CELL = 0
private const val END_NOTE = 1
private const val PEOPLE = 2

/**
 * The streaming results: a stable 3-column grid keyed by media id (spec screen 06). Coarse then
 * refined (motion.md §g): new hits come into focus with opacity, survivors glide to their new
 * places on `drift` (one FLIP via `animateItem`), dropped ones fade. The controller freezes the
 * order once the grid is touched, so nothing ever moves under a finger; the first down of any
 * gesture reports the touch (one call per gesture, no allocation).
 *
 * Only this composable reads `controller.hits`; cells take primitives and skip unless their own
 * item changes.
 */
@Composable
internal fun ResultsGrid(
    controller: SearchController,
    actions: ResultActions,
    state: LazyGridState,
    cellPx: Int,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    SearchProbe.onGridComposed?.invoke()
    val grid = LumaTheme.layout.photoGrid
    val motion = LumaTheme.motion
    val haptics = LumaTheme.haptics
    val view = LocalView.current
    val specs =
        remember(motion) {
            if (motion.reduced) {
                ItemSpecs(
                    tween(LumaDurations.FADE_REDUCED),
                    null,
                    tween(LumaDurations.FADE_REDUCED),
                )
            } else
                ItemSpecs(
                    fadeIn = LumaSprings.focus,
                    placement = spring(LumaSprings.DAMPING, LumaSprings.DRIFT, IntOffset(1, 1)),
                    fadeOut = LumaSprings.lock,
                )
        }
    val hits = controller.hits
    val people = controller.peopleMatches
    val showPeople = people.isNotEmpty() && !controller.hidePeople
    val headerCount = if (showPeople) 1 else 0
    LaunchedEffect(state, hits, headerCount, grid.columns, cellPx, actions.pipeline) {
        if (cellPx <= 0) return@LaunchedEffect
        val prefetch = ViewportPrefetch(actions.pipeline, grid.columns) { gridIndex ->
            // Search hits already carry media refs; do not resolve covers or query extra rows here.
            hits.getOrNull(gridIndex - headerCount)?.takeIf { it.uri.isNotBlank() }?.let { hit ->
                ThumbnailRequest(
                    ThumbnailKey(hit.mediaId, hit.revision, 0),
                    hit.uri,
                    cellPx,
                    cellPx,
                    LoadPriority.Prefetch,
                )
            }
        }
        try {
            snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                .distinctUntilChanged()
                .collect { last ->
                    prefetch.update(state.firstVisibleItemIndex, last, headerCount + hits.size)
                }
        } finally {
            prefetch.cancel()
        }
    }
    // The viewer's shared-element hand-off for this result set. The holder belongs to this search
    // navigation entry; a refined list changes the index, so the lambda reads the current hits.
    val hiddenMediaId = remember { mutableStateOf<Long?>(null) }
    val currentHits by rememberUpdatedState(hits)
    val currentHeaderCount by rememberUpdatedState(headerCount)
    val indexOfMedia = remember {
        { id: Long ->
            currentHits
                .indexOfFirst { it.mediaId.value == id }
                .takeIf { it >= 0 }
                ?.plus(currentHeaderCount)
        }
    }
    val gridTarget =
        rememberLazyPhotoGridTarget(
            grid = state,
            contentPadding = contentPadding,
            indexOf = indexOfMedia,
            hidden = hiddenMediaId,
        )
    val gridTargetHolder = LocalPhotoGridTarget.current
    DisposableEffect(gridTargetHolder, gridTarget) {
        gridTargetHolder?.target = gridTarget
        onDispose { if (gridTargetHolder?.target === gridTarget) gridTargetHolder.target = null }
    }
    // The same long-press + drag-to-select as All, Folders and a person's photos. Long press is
    // selection now; evidence stays a TalkBack action and a single-selection bar action, so the
    // two gestures no longer fight over the same press.
    val drag = remember { LumaGridDragSelection() }
    drag.idAt = { index -> hits.getOrNull(index - headerCount)?.mediaId?.value }
    drag.isSelected = controller::isSelected
    drag.setSelected = controller::setSelected
    drag.onBegin = {
        controller.markTouched()
        haptics.perform(view, LumaHapticEvent.SelectionStart)
    }
    drag.onEnd = { if (!controller.selecting) controller.clearSelection() }
    val gesture = remember { LumaGridGestureHandler() }
    gesture.onLongPress = { index -> drag.begin(index) }
    gesture.onDragSelect = { index -> drag.move(index) }
    gesture.onDragSelectEnd = { drag.end() }
    LazyVerticalGrid(
        columns = GridCells.Fixed(grid.columns),
        state = state,
        modifier =
            modifier
                .lumaScrollIndicator(
                    state = state,
                    insetEnd = contentPadding.calculateBottomPadding().coerceAtLeast(12.dp),
                )
                .lumaGridGestures(state, gesture)
                .onGloballyPositioned { gridTarget.rootOffset = it.positionInRoot() }
                .testTag(RESULTS_GRID_TAG)
                .pointerInput(controller) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        controller.markTouched()
                    }
                },
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(grid.gutter),
        verticalArrangement = Arrangement.spacedBy(grid.gutter),
    ) {
        if (showPeople)
            item(span = { GridItemSpan(maxLineSpan) }, key = "people", contentType = PEOPLE) {
                PeopleStrip(people, actions)
            }
        items(hits, key = { it.mediaId.value }, contentType = { CELL }) { hit ->
            val id = hit.mediaId.value
            val isHidden by
                remember(id, hiddenMediaId) { derivedStateOf { hiddenMediaId.value == id } }
            val selected by
                remember(id, controller) { derivedStateOf { controller.isSelected(id) } }
            val selecting by
                remember(id, controller) { derivedStateOf { controller.selecting } }
            ResultCell(
                id = id,
                uri = hit.uri,
                revision = hit.revision,
                video = hit.kind == MediaKind.Video,
                durationSeconds = (hit.durationMillis / 1000L).toInt(),
                cellPx = cellPx,
                actions = actions,
                selected = selected,
                selecting = selecting,
                faint = false,
                hidden = remember(id, isHidden) { { isHidden } },
                modifier =
                    Modifier.animateItem(
                        fadeInSpec = specs.fadeIn,
                        placementSpec = specs.placement,
                        fadeOutSpec = specs.fadeOut,
                    ),
            )
        }
        // The list ends at the relevance floor, not at the library boundary. When the visual index
        // is partial (the common case on a 23k-photo device), say so here, where the user actually
        // stops scrolling. This item reads coverage itself, so a coverage tick never recomposes
        // the grid or its cells.
        item(span = { GridItemSpan(maxLineSpan) }, contentType = END_NOTE) {
            ResultsEndNote(controller)
        }
    }
}

/**
 * One line under the last tile: "Strongest matches among 601 of 23,477 photos searchable" plus the
 * Coverage action. Nothing is shown for a literal/metadata list: those did search the catalog.
 */
@Composable
private fun ResultsEndNote(controller: SearchController) {
    val line by
        remember(controller) {
            derivedStateOf { CoverageLine.of(controller.coverage, controller.unavailableNow) }
        }
    val hasVisual by remember(controller) { derivedStateOf { controller.hasVisualResults } }
    val formatter = rememberCountFormat()
    val end = resultsEnd(line, hasVisual)
    if (end == ResultsEnd.None) return
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaText(
            text =
                when (end) {
                    is ResultsEnd.Partial ->
                        stringResource(
                            R.string.search_results_end_partial,
                            formatter.format(end.searchable),
                            formatter.format(end.total),
                        )
                    else -> stringResource(R.string.search_results_end_complete)
                },
            modifier = Modifier.weight(1f),
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
        )
        if (end is ResultsEnd.Partial)
            LumaLinkButton(
                stringResource(R.string.search_coverage),
                onClick = { controller.coverageOpen = true },
                quiet = true,
            )
    }
}

@Stable
private class ItemSpecs(
    val fadeIn: FiniteAnimationSpec<Float>,
    val placement: FiniteAnimationSpec<IntOffset>?,
    val fadeOut: FiniteAnimationSpec<Float>,
)

/**
 * The people strip above the results: a face shortcut for the person the query is about. It is a
 * quiet row, not a hero: circular cover media, the user's name, the real photo count. A person
 * without a cover gets initials or the person glyph, never a generated face.
 *
 * The row lives inside the results grid as a full-span item, so it scrolls away with the results
 * and cannot push the status line or filters around. Keys are person ids and the content type is
 * constant.
 */
@Composable
private fun PeopleStrip(people: List<PersonMatch>, actions: ResultActions) {
    val unknown = stringResource(R.string.search_scope_person_unnamed)
    Column(Modifier.fillMaxWidth()) {
        LumaText(
            stringResource(R.string.search_people_title),
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(people.size, key = { people[it].id.value }, contentType = { PEOPLE }) { i ->
                PersonShortcut(people[i], unknown, actions)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PersonShortcut(match: PersonMatch, unknown: String, actions: ResultActions) {
    val density = LocalDensity.current
    val size = 58.dp
    val px = with(density) { size.roundToPx() }
    val painter = remember(match.id) { ThumbnailPainter() }
    var ref by remember(match.id, match.coverMediaId) { mutableStateOf<PreviewRef?>(null) }
    LaunchedEffect(match.coverMediaId, actions.previews) {
        ref =
            match.coverMediaId?.let { id ->
                actions.previews?.resolve(MediaId(id))
            }
    }
    val name = match.name ?: unknown
    val openLabel = stringResource(R.string.search_people_open, name)
    val colors = LumaTheme.colors
    Column(
        Modifier.width(82.dp)
            .lumaClickable(shape = LumaTheme.shapes.card, onClick = { actions.person(match.id) })
            .semantics { contentDescription = openLabel },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(size).background(colors.surfaceTint, LumaTheme.shapes.circle),
            contentAlignment = Alignment.Center,
        ) {
            val cover = ref
            if (cover != null) {
                LumaImage(
                    painter = painter,
                    modifier =
                        Modifier.size(size)
                            .thumbnail(
                                pipeline = actions.pipeline,
                                painter = painter,
                                mediaId = cover.id.value,
                                revision = cover.revision,
                                // Same cache identity as the grid: the decoder applies EXIF.
                                rotationDegrees = 0,
                                uri = cover.uri,
                                sizePx = px,
                            ),
                    shape = LumaTheme.shapes.circle,
                )
            } else {
                val initials = initialsOf(match.name)
                if (initials.isEmpty())
                    LumaIcon(
                        LumaIcons.Person,
                        contentDescription = null,
                        tint = colors.contentSecondary,
                        size = 26.dp,
                    )
                else
                    LumaText(
                        initials,
                        style = LumaTheme.typography.title,
                        color = colors.contentSecondary,
                        maxLines = 1,
                    )
            }
        }
        Spacer(Modifier.height(6.dp))
        LumaText(
            name,
            style = LumaTheme.typography.controlSmall,
            color = colors.content,
            maxLines = 1,
        )
        LumaText(
            pluralStringResource(
                R.plurals.search_people_photos,
                match.photoCount,
                match.photoCount,
            ),
            style = LumaTheme.typography.caption,
            color = colors.contentSecondary,
            maxLines = 1,
        )
    }
}

/** First letters of up to two name words; empty for an unnamed group. */
private fun initialsOf(name: String?): String {
    if (name.isNullOrBlank()) return ""
    val words = name.trim().split(' ', '\t', '\n').filter { it.isNotEmpty() }.take(2)
    return buildString(words.size) {
        for (word in words) word.firstOrNull()?.let { append(it.uppercaseChar()) }
    }
}

/**
 * One result tile. Primitives only, so it skips when a refinement changes a hit's score or
 * evidence; the painter's pixels arrive in draw. A long press starts selection (the grid owns that
 * gesture); "Why this matched" stays a TalkBack custom action and a single-selection bar action.
 */
@Composable
internal fun ResultCell(
    id: Long,
    uri: String,
    revision: Long,
    video: Boolean,
    durationSeconds: Int,
    cellPx: Int,
    actions: ResultActions,
    selected: Boolean = false,
    selecting: Boolean = false,
    faint: Boolean,
    modifier: Modifier = Modifier,
    /** The viewer's shared-element hole; draw-only, so a landing photo leaves no duplicate. */
    hidden: () -> Boolean = { false },
) {
    SearchProbe.onCellComposed?.invoke(id)
    val painter = remember { ThumbnailPainter() }
    val onClick =
        remember(id, selecting, actions) {
            {
                if (selecting) actions.controller.toggleSelected(id) else actions.open(id)
            }
        }
    val onSelect =
        remember(id, actions) {
            {
                actions.controller.markTouched()
                actions.controller.setSelected(id, true)
            }
        }
    val selectLabel = stringResource(R.string.search_tile_select)
    val deselectLabel = stringResource(R.string.search_tile_deselect)
    val a11y =
        remember(id, actions, selected, selectLabel, deselectLabel) {
            listOf(
                CustomAccessibilityAction(actions.evidenceLabel) {
                    actions.evidence(id)
                    true
                },
                CustomAccessibilityAction(if (selected) deselectLabel else selectLabel) {
                    if (selected) actions.controller.setSelected(id, false)
                    else onSelect()
                    true
                },
            )
        }
    val failure = painter.failure
    val badges =
        LumaMediaBadges.of(
            video = video,
            durationSeconds = durationSeconds,
            unavailable =
                failure == ThumbnailResult.Failed.Reason.AccessRevoked ||
                    failure == ThumbnailResult.Failed.Reason.SourceUnavailable,
        )
    val compact = cellPx < with(LocalDensity.current) { 96.dp.toPx() }
    Box(Modifier.fillMaxWidth()) {
        LumaMediaTile(
            painter = painter,
            onClick = onClick,
            hidden = hidden,
            modifier =
                modifier
                    .thumbnail(
                        pipeline = actions.pipeline,
                        painter = painter,
                        mediaId = id,
                        revision = revision,
                        // Same key as the All grid (rotation 0: the decoder applies EXIF), so a
                        // thumbnail already cached by All is a memory hit here.
                        rotationDegrees = 0,
                        uri = uri,
                        sizePx = cellPx,
                    )
                    .semantics { customActions = a11y },
            badges = badges,
            selection =
                when {
                    !selecting -> LumaTileSelection.None
                    selected -> LumaTileSelection.Selected
                    else -> LumaTileSelection.Unselected
                },
            state = if (faint) LumaTileState.Faint else LumaTileState.Normal,
            contentDescription = if (video) actions.videoLabel else actions.photoLabel,
        )
        LumaTileExpandButton(
            visible = selecting,
            contentDescription = stringResource(R.string.search_action_open),
            onClick = { actions.open(id) },
            compact = compact,
            subdued = !selected,
            modifier = Modifier.align(Alignment.BottomEnd),
        )
    }
}

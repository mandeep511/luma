package app.luma.feature.search.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.luma.core.data.action.PhotoActionSession
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.core.model.SearchQuery
import app.luma.designsystem.component.LumaConsentEffect
import app.luma.designsystem.component.LumaConsentRequest
import app.luma.designsystem.component.LumaPhotoFeedback
import app.luma.designsystem.component.LumaPhotoFeedbackEffect
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarTone
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.photo.PhotoActionMessage
import app.luma.designsystem.photo.photoActionErrorText
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.data.PreviewLookup
import app.luma.feature.search.state.SearchController
import app.luma.feature.search.state.SearchMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch

/**
 * The AI Search circle's bounds in window pixels, measured by `:app` on the dock's circle
 * (`Modifier.onGloballyPositioned { it.boundsInWindow() }`), for the container transform.
 */
@Immutable
data class SearchOrigin(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * Which host is drawing the query surface. Documents is the same real search pipeline scoped to
 * `hasText`, but its empty state is about the space ("still looking", "none look like documents"),
 * not about a missing query.
 */
@Immutable
internal enum class SearchSurface {
    Search,
    Documents,
}

/**
 * Plain holder for geometry written in layout callbacks and read in draw. Not snapshot state: a
 * write never schedules a recomposition, and draw always follows layout in the same frame.
 */
private class MorphGeometry {
    var rootX = 0f
    var rootY = 0f
    var fieldLeft = 0f
    var fieldTop = 0f
    var fieldRight = 0f
    var fieldBottom = 0f
    val measured: Boolean
        get() = fieldRight > fieldLeft
}

/**
 * AI Search (spec screen 06, motion.md §e and §g): the open query field, editable scope chips, the
 * status slot (thinking / coverage), and the body for the current [SearchMode].
 *
 * Arrival is a container transform from the dock's circle ([origin]) on `glide`: the morph pill and
 * the travelling glass are drawn behind the content in draw only; the field content and the rest
 * come into focus (opacity, 1.015 → 1) from 55% progress. The field is focused at once unless
 * [autoFocus] is false (the Documents browsing space); the keyboard follows the IME animation, the
 * field never waits for it. Close reverses on `glide` after Back has unwound any
 * reformulation/find-similar history.
 *
 * The screen composable reads only `mode`; every changing value is read by its own leaf.
 */
@Composable
internal fun SearchContent(
    controller: SearchController,
    thumbnails: ThumbnailPipeline,
    onOpenMedia: (MediaId, SearchQuery) -> Unit,
    onClose: (() -> Unit)?,
    onImageQuery: (() -> Unit)?,
    origin: SearchOrigin?,
    modifier: Modifier = Modifier,
    autoFocus: Boolean = true,
    surface: SearchSurface = SearchSurface.Search,
    onOpenSettings: (() -> Unit)? = null,
    /** Opens the existing People person page from the people strip. */
    onOpenPerson: ((PersonId) -> Unit)? = null,
    /** Resolves cover media for the people strip and the reference photo for region editing. */
    previews: PreviewLookup? = null,
    gridState: LazyGridState = rememberLazyGridState(),
    /**
     * The normal photo actions (Share, Move to Locked, Trash). Null hides them (tests, previews).
     */
    media: PhotoActionSession? = null,
    /** The first-use Locked explainer; the move runs only after it completes. */
    moveToLocked: ((LongArray) -> Unit)? = null,
) {
    SearchProbe.onScreenComposed?.invoke()
    val motion = LumaTheme.motion
    val colors = LumaTheme.colors
    val scales = motion.scales
    val morphs = origin != null && !motion.reduced
    val arrival = remember { Animatable(if (morphs) 0f else 1f) }
    val geometry = remember { MorphGeometry() }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbar = remember { LumaSnackbarHostState() }
    val currentClose by rememberUpdatedState(onClose)

    LaunchedEffect(Unit) {
        if (autoFocus) focus.requestFocus()
        if (arrival.value < 1f) arrival.animateTo(1f, LumaSprings.glide)
    }
    // Scrolling the results hides the keyboard and freezes their order (principle 7).
    LaunchedEffect(gridState, controller) {
        snapshotFlow { gridState.isScrollInProgress }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                keyboard?.hide()
                controller.markTouched()
            }
    }
    // A new query's first snapshot starts at the top; refinements never scroll.
    LaunchedEffect(gridState, controller) {
        snapshotFlow { controller.epoch }.drop(1).collect { gridState.scrollToItem(0) }
    }

    val close: () -> Unit =
        remember(controller, morphs) {
            {
                if (!controller.back()) {
                    keyboard?.hide()
                    val done = currentClose
                    if (done != null)
                        scope.launch {
                            if (morphs) arrival.animateTo(0f, LumaSprings.glide)
                            done()
                        }
                }
            }
        }
    BackHandler(enabled = onClose != null || controller.canGoBack) {
        // Selection is a mode inside Search, so Back leaves it before leaving Search. Reading the
        // state inside the callback keeps this decision off the composition path.
        if (controller.selecting) controller.clearSelection() else close()
    }

    val glass = rememberVectorPainter(LumaIcons.SearchSparkle)
    val glassTint = remember(colors) { ColorFilter.tint(colors.content) }
    val cellPx = rememberCellPx()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val grid = LumaTheme.layout.photoGrid
    val gridPadding =
        remember(navBottom, grid) {
            PaddingValues(
                start = grid.outerInset,
                end = grid.outerInset,
                top = 0.dp,
                bottom = grid.outerInset + navBottom + 16.dp,
            )
        }
    val panelPadding = remember(navBottom) { PaddingValues(bottom = navBottom) }
    // The Documents chip is removable; the tile label follows the real scope, not the host.
    val documentsScope by remember(controller) { derivedStateOf { controller.scope.hasText } }
    val photoLabel =
        stringResource(
            if (surface == SearchSurface.Documents && documentsScope) R.string.search_tile_document
            else R.string.search_tile_photo
        )
    val videoLabel = stringResource(R.string.search_tile_video)
    val evidenceLabel = stringResource(R.string.search_tile_evidence)
    val actions =
        remember(
            controller,
            thumbnails,
            onOpenMedia,
            photoLabel,
            videoLabel,
            evidenceLabel,
            previews,
            onOpenPerson,
        ) {
            ResultActions(
                controller,
                thumbnails,
                onOpenMedia,
                photoLabel,
                videoLabel,
                evidenceLabel,
                previews,
                onOpenPerson ?: {},
            )
        }

    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned {
                val p = it.positionInWindow()
                geometry.rootX = p.x
                geometry.rootY = p.y
            }
            .drawBehind {
                val p = arrival.value
                // The canvas comes up as the screen behind recedes (0 → 0.6).
                drawRect(colors.canvas, alpha = smoothstep(0f, 0.6f, p))
                if (origin == null || p >= 1f || !geometry.measured) return@drawBehind
                val l = lerp(origin.left - geometry.rootX, geometry.fieldLeft - geometry.rootX, p)
                val t = lerp(origin.top - geometry.rootY, geometry.fieldTop - geometry.rootY, p)
                val r = lerp(origin.right - geometry.rootX, geometry.fieldRight - geometry.rootX, p)
                val b =
                    lerp(origin.bottom - geometry.rootY, geometry.fieldBottom - geometry.rootY, p)
                val h = b - t
                drawRoundRect(
                    colors.surfaceRaised,
                    topLeft = Offset(l, t),
                    size = Size(r - l, h),
                    cornerRadius = CornerRadius(h / 2f, h / 2f),
                    alpha = 1f - smoothstep(0.6f, 1f, p),
                )
                // The glass travels from the circle's centre to the field's leading slot.
                val iconPx = 26.dp.toPx()
                val startX = (origin.left + origin.right) / 2f - geometry.rootX
                val startY = (origin.top + origin.bottom) / 2f - geometry.rootY
                val endX = geometry.fieldLeft - geometry.rootX + 28.dp.toPx()
                val endY = (geometry.fieldTop + geometry.fieldBottom) / 2f - geometry.rootY
                val glassAlpha = 1f - smoothstep(0.7f, 1f, p)
                if (glassAlpha > 0f) {
                    val x = lerp(startX, endX, p) - iconPx / 2f
                    val y = lerp(startY, endY, p) - iconPx / 2f
                    translate(x, y) {
                        with(glass) {
                            draw(Size(iconPx, iconPx), alpha = glassAlpha, colorFilter = glassTint)
                        }
                    }
                }
            }
    ) {
        // The IME inset shrinks the body, so a no-result/not-ready message is never under the
        // keyboard while the user is still typing (emulator 12 November 2026).
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).imePadding()) {
            QueryField(
                controller = controller,
                focusRequester = focus,
                onBack = close,
                onImageQuery = onImageQuery,
                surface = surface,
                modifier =
                    Modifier.padding(top = 4.dp)
                        .onFocusChanged { if (it.hasFocus) controller.onSearchFocus() }
                        .onGloballyPositioned {
                            val p = it.positionInWindow()
                            geometry.fieldLeft = p.x
                            geometry.fieldTop = p.y
                            geometry.fieldRight = p.x + it.size.width
                            geometry.fieldBottom = p.y + it.size.height
                        }
                        .graphicsLayer { alpha = smoothstep(0.55f, 1f, arrival.value) },
            )
            SearchHairline(
                controller,
                Modifier.padding(horizontal = 16.dp).graphicsLayer {
                    // The selection bar covers the query field; the hairline under it would be a
                    // stray line at the bar's edge. Read in draw: selecting does not recompose
                    // this row.
                    alpha = if (controller.selecting) 0f else 1f
                },
            )
            Column(
                Modifier.weight(1f).graphicsLayer {
                    val p = arrival.value
                    alpha = smoothstep(0.55f, 1f, p)
                    val s = lerp(scales.arrivalFrom, 1f, p)
                    scaleX = s
                    scaleY = s
                }
            ) {
                ScopeRow(controller)
                StatusSlot(controller, onOpenSettings = onOpenSettings)
                Box(Modifier.weight(1f)) {
                    SearchBody(
                        controller,
                        actions,
                        gridState,
                        cellPx,
                        gridPadding,
                        panelPadding,
                        surface,
                        onOpenSettings,
                    )
                    RefinedPill(controller, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
                }
            }
        }
        EvidenceSheet(controller, actions)
        FiltersSheet(controller)
        CoverageSheet(controller, onOpenSettings)
        RegionSheet(controller, thumbnails, previews)
        SearchSelectionLayer(
            thumbnails = thumbnails,
            controller = controller,
            actions = actions,
            media = media,
            moveToLocked = moveToLocked,
        )
        LumaSnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp),
        )
    }
    if (media != null) {
        val resources = context.resources
        LumaPhotoFeedbackEffect(
            feedback = remember(media) { media.outcomes.mapNotNull { it.toFeedback() } },
            snackbar = snackbar,
            onUndo = { token, vault ->
                scope.launch {
                    val outcome = if (vault) media.undoVault(token) else media.undoTrash(token)
                    if (outcome is app.luma.core.common.Outcome.Failure) {
                        snackbar.show(
                            photoActionErrorText(resources, outcome.error),
                            tone = LumaSnackbarTone.Error,
                        )
                    } else {
                        // The removed rows were dropped optimistically; re-run the query so Undo
                        // really brings them back in their ranked places.
                        controller.refreshCurrent()
                    }
                }
            },
        )
        LumaConsentEffect(
            requests =
                remember(media) {
                    media.consentRequests.map { LumaConsentRequest(it.intentSender, it.ticket) }
                },
            onResult = media::onConsent,
        )
    }
}

/** The runner's outcome in the design system's one feedback shape. */
private fun app.luma.core.data.action.PhotoActionOutcome.toFeedback(): LumaPhotoFeedback? =
    when (this) {
        is app.luma.core.data.action.PhotoActionOutcome.Trashed ->
            LumaPhotoFeedback(PhotoActionMessage.Trashed, count, undo)
        is app.luma.core.data.action.PhotoActionOutcome.MovedToLocked ->
            when {
                moved == 0 && skippedVideos > 0 ->
                    LumaPhotoFeedback(PhotoActionMessage.VideosNotMoved)
                moved == 0 -> LumaPhotoFeedback(PhotoActionMessage.NothingMoved)
                else ->
                    LumaPhotoFeedback(
                        PhotoActionMessage.MovedToLocked,
                        moved,
                        undo,
                        undoIsVault = true,
                    )
            }
        is app.luma.core.data.action.PhotoActionOutcome.MovedOutOfLocked ->
            if (moved == 0) LumaPhotoFeedback(PhotoActionMessage.NothingMoved)
            else LumaPhotoFeedback(PhotoActionMessage.MovedOutOfLocked, moved)
        is app.luma.core.data.action.PhotoActionOutcome.DeletedFromLocked ->
            if (deleted == 0) LumaPhotoFeedback(PhotoActionMessage.NothingMoved)
            else LumaPhotoFeedback(PhotoActionMessage.DeletedFromLocked, deleted)
        app.luma.core.data.action.PhotoActionOutcome.Declined ->
            LumaPhotoFeedback(PhotoActionMessage.NothingChanged)
        is app.luma.core.data.action.PhotoActionOutcome.MoveFailed ->
            LumaPhotoFeedback(error = error)
        is app.luma.core.data.action.PhotoActionOutcome.Failed -> LumaPhotoFeedback(error = error)
        is app.luma.core.data.action.PhotoActionOutcome.NeedsConsent -> null
    }

/** Switches on the coarse mode only; each body reads its own values. */
@Composable
private fun SearchBody(
    controller: SearchController,
    actions: ResultActions,
    gridState: LazyGridState,
    cellPx: Int,
    gridPadding: PaddingValues,
    panelPadding: PaddingValues,
    surface: SearchSurface,
    onOpenSettings: (() -> Unit)?,
) {
    val mode = controller.mode
    val documents = surface == SearchSurface.Documents
    when (mode) {
        SearchMode.Idle -> IdlePanel(controller, panelPadding)
        // Thinking shows in the status slot; the grid area stays calm (no spinner, no skeleton).
        SearchMode.Searching -> Spacer(Modifier.fillMaxSize())
        SearchMode.Results ->
            ResultsGrid(controller, actions, gridState, cellPx, gridPadding, Modifier.fillMaxSize())
        SearchMode.NoResults ->
            if (documents)
                DocumentsEmptyPanel(
                    controller,
                    mode,
                    actions,
                    cellPx,
                    panelPadding,
                    onOpenSettings,
                )
            else NoResultsPanel(controller, actions, cellPx, panelPadding)
        SearchMode.NotReady ->
            if (documents)
                DocumentsEmptyPanel(
                    controller,
                    mode,
                    actions,
                    cellPx,
                    panelPadding,
                    onOpenSettings,
                )
            else NotReadyPanel(controller, panelPadding, onOpenSettings)
        SearchMode.PeopleHidden -> PeopleHiddenPanel(controller, panelPadding)
    }
}

/** Cell size in px for the 3-column photo grid at the current width (decode size). */
@Composable
internal fun rememberCellPx(): Int {
    val grid = LumaTheme.layout.photoGrid
    val widthDp = LocalConfiguration.current.screenWidthDp
    val density = LocalDensity.current
    return remember(widthDp, density, grid) {
        with(density) {
            val usable = widthDp.dp - grid.outerInset * 2 - grid.gutter * (grid.columns - 1)
            (usable / grid.columns).roundToPx().coerceAtLeast(1)
        }
    }
}

private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

internal fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

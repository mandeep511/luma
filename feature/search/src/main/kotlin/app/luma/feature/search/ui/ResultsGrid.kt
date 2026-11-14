package app.luma.feature.search.ui

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.ThumbnailResult
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.SearchQuery
import app.luma.designsystem.component.LumaMediaBadges
import app.luma.designsystem.component.LumaMediaTile
import app.luma.designsystem.component.LumaTileState
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.state.SearchController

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
) {
    fun open(id: Long) {
        controller.onOpenResult(id)
        onOpen(MediaId(id), controller.viewerQuery(id))
    }

    fun evidence(id: Long) {
        val hit = controller.hitById(id) ?: return
        controller.showEvidence(hit)
    }
}

/** Test probe: counts cell compositions (recomposition-scope tests). One null check otherwise. */
internal object SearchProbe {
    @JvmField var onCellComposed: ((id: Long) -> Unit)? = null
    @JvmField var onGridComposed: (() -> Unit)? = null
    @JvmField var onScreenComposed: (() -> Unit)? = null
}

internal const val RESULTS_GRID_TAG = "search-results"
private const val CELL = 0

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
    LazyVerticalGrid(
        columns = GridCells.Fixed(grid.columns),
        state = state,
        modifier =
            modifier.testTag(RESULTS_GRID_TAG).pointerInput(controller) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    controller.markTouched()
                }
            },
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(grid.gutter),
        verticalArrangement = Arrangement.spacedBy(grid.gutter),
    ) {
        items(hits, key = { it.mediaId.value }, contentType = { CELL }) { hit ->
            ResultCell(
                id = hit.mediaId.value,
                uri = hit.uri,
                revision = hit.revision,
                video = hit.kind == MediaKind.Video,
                durationSeconds = (hit.durationMillis / 1000L).toInt(),
                cellPx = cellPx,
                actions = actions,
                faint = false,
                modifier =
                    Modifier.animateItem(
                        fadeInSpec = specs.fadeIn,
                        placementSpec = specs.placement,
                        fadeOutSpec = specs.fadeOut,
                    ),
            )
        }
    }
}

@Stable
private class ItemSpecs(
    val fadeIn: FiniteAnimationSpec<Float>,
    val placement: FiniteAnimationSpec<IntOffset>?,
    val fadeOut: FiniteAnimationSpec<Float>,
)

/**
 * One result tile. Primitives only, so it skips when a refinement changes a hit's score or
 * evidence; the painter's pixels arrive in draw. Long press opens "Why this matched" (also a
 * TalkBack custom action).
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
    faint: Boolean,
    modifier: Modifier = Modifier,
) {
    SearchProbe.onCellComposed?.invoke(id)
    val painter = remember { ThumbnailPainter() }
    val onClick = remember(id, actions) { { actions.open(id) } }
    val onLongClick = remember(id, actions) { { actions.evidence(id) } }
    val a11y =
        remember(id, actions) {
            listOf(
                CustomAccessibilityAction(actions.evidenceLabel) {
                    actions.evidence(id)
                    true
                }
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
    LumaMediaTile(
        painter = painter,
        onClick = onClick,
        onLongClick = onLongClick,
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
        state = if (faint) LumaTileState.Faint else LumaTileState.Normal,
        contentDescription = if (video) actions.videoLabel else actions.photoLabel,
    )
}

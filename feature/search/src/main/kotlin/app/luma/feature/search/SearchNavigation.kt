package app.luma.feature.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavKey
import app.luma.core.model.ExploreSpace
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.ImageQuery
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.SearchScope
import app.luma.feature.search.explore.ExploreContent
import app.luma.feature.search.state.SearchEntry
import app.luma.feature.search.ui.SearchContent
import app.luma.feature.search.ui.SearchOrigin
import app.luma.feature.search.ui.ThingsContent
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.serialization.Serializable

/** AI Search from the dock's circle: empty query, field focused. */
@Serializable data object SearchRoute : NavKey

/** AI Search with a preset text query (Explore's Places, a Things label, "Try it"). */
@Serializable data class SearchQueryRoute(val text: String) : NavKey

/**
 * The Documents space: AI Search scoped to photos with recognised text for the current revision.
 * Not a text query — `SearchScope(hasText = true)` is a real catalog filter.
 */
@Serializable data object DocumentsRoute : NavKey

/** The Things space: detected labels with their photo counts and previews. */
@Serializable data object ThingsRoute : NavKey

/**
 * Find similar (image-to-image) from the viewer. Ids are raw longs and the optional region is four
 * normalized floats (displayed-image coordinates, 0..1), so the key stays serializable.
 */
@Serializable
data class FindSimilarRoute(
    val mediaId: Long,
    val left: Float? = null,
    val top: Float? = null,
    val right: Float? = null,
    val bottom: Float? = null,
) : NavKey {
    val entry: SearchEntry
        get() {
            val region =
                if (left != null && top != null && right != null && bottom != null)
                    NormBox(left, top, right, bottom)
                else null
            return SearchEntry.Similar(ImageQuery(MediaId(mediaId), region))
        }
}

/** Explore root (third root destination). */
@Serializable data object ExploreRoute : NavKey

/**
 * AI Search: exact metadata/OCR results first, semantic results streaming in as coverage allows,
 * editable scope, evidence on long press, filters (including AI-generated), coverage.
 *
 * Navigation out of the feature is a callback; `:app` owns the back stack.
 * - [onOpenMedia]: a result was tapped (open the viewer).
 * - [onBack]: pass it to let Search own Back (history first, then the close morph); it is called
 *   after the close lands. Without it, Back only unwinds reformulation/find-similar history.
 * - [onImageQuery]: shows the image-query button; `:app` opens a picker and pushes
 *   [FindSimilarRoute].
 * - [origin]: the dock circle's bounds for the container transform; null fades in.
 */
@Composable
fun SearchScreen(
    onOpenMedia: (MediaId) -> Unit,
    modifier: Modifier = Modifier,
    entry: SearchEntry = SearchEntry.Blank,
    onBack: (() -> Unit)? = null,
    onImageQuery: (() -> Unit)? = null,
    origin: SearchOrigin? = null,
    viewModel: SearchViewModel = metroViewModel(),
) {
    val controller = viewModel.controller
    LaunchedEffect(controller) { controller.start(entry) }
    SearchContent(
        controller = controller,
        thumbnails = viewModel.thumbnails,
        onOpenMedia = onOpenMedia,
        onClose = onBack,
        onImageQuery = onImageQuery,
        origin = origin,
        modifier = modifier,
    )
}

/** AI Search for documents: every photo with real OCR text for its current revision. */
@Composable
fun DocumentsScreen(
    onOpenMedia: (MediaId) -> Unit,
    onBack: (() -> Unit)? = null,
    onImageQuery: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: SearchViewModel = metroViewModel(),
) {
    val controller = viewModel.controller
    LaunchedEffect(controller) {
        controller.start(SearchEntry.Scope(SearchScope(hasText = true)))
    }
    SearchContent(
        controller = controller,
        thumbnails = viewModel.thumbnails,
        onOpenMedia = onOpenMedia,
        onClose = onBack,
        onImageQuery = onImageQuery,
        origin = null,
        modifier = modifier,
    )
}

/**
 * Things space: one card per object label the catalog really holds. [onOpenLabel] opens that
 * label's photos (a real object search), so no tap here is decorative.
 */
@Composable
fun ThingsScreen(
    onOpenLabel: (String) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    viewModel: ThingsViewModel = metroViewModel(),
) {
    val controller = viewModel.controller
    LaunchedEffect(controller) { controller.start() }
    ThingsContent(
        controller = controller,
        thumbnails = viewModel.thumbnails,
        onOpenLabel = onOpenLabel,
        onBack = onBack,
        modifier = modifier,
    )
}

/**
 * Explore root (spec screen 05): pinned spaces, Edit, Add a space. [onOpenSpace] routes a space
 * (People → People, Wardrobe → Wardrobe, Collections → Folders' Collections, Documents →
 * [DocumentsRoute], Things → [ThingsRoute], Places → [SearchQueryRoute], LiveCollection → its
 * collection). [dock] is drawn above the list, like All's.
 */
@Composable
fun ExploreScreen(
    onOpenSpace: (ExploreSpace) -> Unit,
    modifier: Modifier = Modifier,
    dock: @Composable () -> Unit = {},
    viewModel: ExploreViewModel = metroViewModel(),
    onSetupSpace: (ExploreSpaceKind) -> Unit = {},
    onOpenSettings: (() -> Unit)? = null,
) {
    val controller = viewModel.controller
    LaunchedEffect(controller) { controller.start() }
    ExploreContent(
        controller = controller,
        thumbnails = viewModel.thumbnails,
        onOpenSpace = onOpenSpace,
        modifier = modifier,
        dock = dock,
        onSetupSpace = onSetupSpace,
        onOpenSettings = onOpenSettings,
    )
}

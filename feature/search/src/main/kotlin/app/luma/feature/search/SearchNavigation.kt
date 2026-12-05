package app.luma.feature.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.navigation3.runtime.NavKey
import app.luma.core.model.ExploreSpace
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.ImageQuery
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.PersonId
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.designsystem.component.RootPaging
import app.luma.feature.search.explore.ExploreContent
import app.luma.feature.search.state.SearchEntry
import app.luma.feature.search.ui.SearchContent
import app.luma.feature.search.ui.SearchOrigin
import app.luma.feature.search.ui.SearchSurface
import app.luma.feature.search.ui.ThingsContent
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.serialization.Serializable

/** AI Search from the dock's circle: empty query, field focused. */
@Serializable data object SearchRoute : NavKey

/** AI Search with a preset text query (a Things label, "Try it", a saved search). */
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
 * - [onOpenSettings]: optional; enables the Coverage "Open Settings" action for a missing model
 *   (the Documents host already passes it).
 * - [onOpenPerson]: a people-strip tap opens that person's existing People page. Optional so the
 *   feature still builds and explains without it.
 */
@Composable
fun SearchScreen(
    onOpenMedia: (MediaId, SearchQuery) -> Unit,
    modifier: Modifier = Modifier,
    entry: SearchEntry = SearchEntry.Blank,
    onBack: (() -> Unit)? = null,
    onImageQuery: (() -> Unit)? = null,
    origin: SearchOrigin? = null,
    onOpenSettings: (() -> Unit)? = null,
    onOpenPerson: ((PersonId) -> Unit)? = null,
    /** The first-use Locked explainer; the move runs only after it completes. */
    beforeMoveToLocked: ((move: () -> Unit) -> Unit)? = null,
    viewModel: SearchViewModel = metroViewModel(),
) {
    val controller = viewModel.controller
    val media = viewModel.mediaActions
    LaunchedEffect(controller) { controller.start(entry) }
    SearchContent(
        controller = controller,
        thumbnails = viewModel.thumbnails,
        onOpenMedia = onOpenMedia,
        onClose = onBack,
        onImageQuery = onImageQuery,
        origin = origin,
        modifier = modifier,
        onOpenSettings = onOpenSettings,
        onOpenPerson = onOpenPerson,
        previews = viewModel.previews,
        media = media,
        moveToLocked =
            remember(media, beforeMoveToLocked) {
                { ids ->
                    val move = { media.moveToLocked(ids) }
                    beforeMoveToLocked?.invoke(move) ?: move()
                }
            },
    )
}

/**
 * The Documents space: every photo the document classifier labelled for its current revision.
 *
 * It is a browsing space, so the field does not steal focus or raise the keyboard on open. The
 * empty state reads the Visual pass (documents come from image vectors, not OCR rows) and offers
 * Coverage; [onOpenSettings] is optional wiring for the consent/model actions.
 */
@Composable
fun DocumentsScreen(
    onOpenMedia: (MediaId) -> Unit,
    onBack: (() -> Unit)? = null,
    onImageQuery: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onOpenSettings: (() -> Unit)? = null,
    beforeMoveToLocked: ((move: () -> Unit) -> Unit)? = null,
    viewModel: SearchViewModel = metroViewModel(),
) {
    val controller = viewModel.controller
    val media = viewModel.mediaActions
    LaunchedEffect(controller) {
        controller.start(SearchEntry.Scope(SearchScope(hasText = true)))
    }
    SearchContent(
        controller = controller,
        thumbnails = viewModel.thumbnails,
        onOpenMedia = { id, _ -> onOpenMedia(id) },
        onClose = onBack,
        onImageQuery = onImageQuery,
        origin = null,
        modifier = modifier,
        autoFocus = false,
        surface = SearchSurface.Documents,
        onOpenSettings = onOpenSettings,
        previews = viewModel.previews,
        media = media,
        moveToLocked =
            remember(media, beforeMoveToLocked) {
                { ids ->
                    val move = { media.moveToLocked(ids) }
                    beforeMoveToLocked?.invoke(move) ?: move()
                }
            },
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
 * [DocumentsRoute], Things → [ThingsRoute], LiveCollection → its collection). Places has catalog
 * place names but no grouped browse view yet, so its card explains that instead of running a
 * literal "Places" text query; [onOpenSearch] is optional wiring for its "Search by place name"
 * action. [dock] is drawn above the list, like All's.
 */
@Composable
fun ExploreScreen(
    onOpenSpace: (ExploreSpace) -> Unit,
    modifier: Modifier = Modifier,
    dock: @Composable () -> Unit = {},
    viewModel: ExploreViewModel = metroViewModel(),
    onSetupSpace: (ExploreSpaceKind) -> Unit = {},
    onOpenSettings: (() -> Unit)? = null,
    onOpenSearch: (() -> Unit)? = null,
    reselectToken: Long = 0L,
    onReselectHandled: () -> Unit = {},
    paging: RootPaging? = null,
    /** The page-level Memories entry, supplied by `:app` so Explore never depends on the module. */
    memoriesEntry: (@Composable () -> Unit)? = null,
) {
    val controller = viewModel.controller
    LifecycleStartEffect(controller) {
        controller.start()
        onStopOrDispose { controller.stop() }
    }
    ExploreContent(
        controller = controller,
        thumbnails = viewModel.thumbnails,
        onOpenSpace = onOpenSpace,
        modifier = modifier,
        dock = dock,
        onSetupSpace = onSetupSpace,
        onOpenSettings = onOpenSettings,
        onOpenSearch = onOpenSearch,
        reselectToken = reselectToken,
        onReselectHandled = onReselectHandled,
        paging = paging,
        memoriesEntry = memoriesEntry,
    )
}

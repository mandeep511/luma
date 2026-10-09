package app.luma.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import app.luma.core.model.MediaId
import app.luma.feature.all.AllRoute
import app.luma.feature.all.AllScreen
import app.luma.feature.editor.EditorRoute
import app.luma.feature.editor.EditorScreen
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.folders.FoldersScreen
import app.luma.feature.people.PeopleRoute
import app.luma.feature.people.PeopleScreen
import app.luma.feature.search.SearchRoute
import app.luma.feature.search.SearchScreen
import app.luma.feature.viewer.ViewerRoute
import app.luma.feature.viewer.ViewerScreen
import app.luma.feature.wardrobe.WardrobeRoute
import app.luma.feature.wardrobe.WardrobeScreen

/**
 * App-owned back stack (Navigation 3). Features expose a route key + screen and report intents
 * through callbacks; only this file knows how features connect. The back stack is saveable, so
 * position survives process death; each entry gets its own saveable state and ViewModelStore.
 */
@Composable
fun LumaNavDisplay(modifier: Modifier = Modifier) {
    val backStack = rememberNavBackStack(AllRoute)
    val openMedia: (MediaId) -> Unit = { backStack.add(ViewerRoute(it.value)) }

    NavDisplay(
        backStack = backStack,
        // Exposes Compose test tags as resource ids for UiAutomator (benchmarks, profiles).
        modifier = modifier.semantics { testTagsAsResourceId = true },
        onBack = { backStack.removeLastOrNull() },
        entryDecorators =
            listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
        entryProvider =
            entryProvider<NavKey> {
                entry<AllRoute> { AllScreen(onOpenMedia = openMedia) }
                entry<FoldersRoute> { FoldersScreen(onOpenFolder = {}) }
                entry<ViewerRoute> { key ->
                    ViewerScreen(
                        mediaId = MediaId(key.mediaId),
                        onEdit = { backStack.add(EditorRoute(it.value)) },
                    )
                }
                entry<EditorRoute> { key ->
                    EditorScreen(
                        mediaId = MediaId(key.mediaId),
                        onDone = { backStack.removeLastOrNull() },
                    )
                }
                entry<SearchRoute> { SearchScreen(onOpenMedia = openMedia) }
                entry<PeopleRoute> { PeopleScreen(onOpenMedia = openMedia) }
                entry<WardrobeRoute> { WardrobeScreen(onOpenMedia = openMedia) }
            },
    )
}

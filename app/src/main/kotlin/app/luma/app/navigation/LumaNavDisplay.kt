package app.luma.app.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import app.luma.core.data.LibrarySync
import app.luma.core.model.MediaId
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaRootDock
import app.luma.designsystem.theme.LumaTheme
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
import kotlinx.coroutines.launch

@Composable
private fun RootDock(selected: Int, onSelect: (Int) -> Unit, onSearch: () -> Unit) {
    LumaRootDock(selectedIndex = selected, onSelect = onSelect, onSearch = onSearch)
}

/**
 * App-owned back stack (Navigation 3). Features expose a route key + screen and report intents
 * through callbacks; only this file knows how features connect. The back stack is saveable, so
 * position survives process death; each entry gets its own saveable state and ViewModelStore.
 */
@Composable
fun LumaNavDisplay(modifier: Modifier = Modifier, fixtures: LibrarySync? = null) {
    val backStack = rememberNavBackStack(AllRoute)
    val openMedia: (MediaId) -> Unit =
        remember(backStack) { { backStack.add(ViewerRoute(it.value)) } }
    // Root tabs keep All at the bottom of the stack, so its scroll position, selection and
    // ViewModel survive a trip to Folders (continuity).
    val selectRoot: (Int) -> Unit =
        remember(backStack) {
            { index ->
                when (index) {
                    0 -> while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
                    1 ->
                        if (backStack.lastOrNull() !is FoldersRoute) {
                            while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
                            backStack.add(FoldersRoute)
                        }
                    // Explore has no route yet; it lands with its feature module.
                    else -> Unit
                }
            }
        }
    val openSearch: () -> Unit = remember(backStack) { { backStack.add(SearchRoute) } }
    val scope = rememberCoroutineScope()
    val debugTools: (@Composable ColumnScope.() -> Unit)? = fixtures?.let { sync ->
        {
            LumaButton(
                text = "Seed sample library (50,000)",
                onClick = { scope.launch { sync.seedSynthetic(50_000) } },
                style = LumaButtonStyle.Secondary,
            )
            LumaButton(
                text = "Remove sample library",
                onClick = { scope.launch { sync.clearSynthetic() } },
                style = LumaButtonStyle.Text,
            )
        }
    }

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
                entry<AllRoute> {
                    AllScreen(
                        onOpenMedia = openMedia,
                        dock = { RootDock(0, selectRoot, openSearch) },
                        debugTools = debugTools,
                    )
                }
                entry<FoldersRoute> {
                    Box(Modifier.fillMaxSize()) {
                        FoldersScreen(onOpenFolder = {})
                        Box(
                            Modifier.align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = LumaTheme.layout.dock.bottomOffset)
                        ) {
                            RootDock(1, selectRoot, openSearch)
                        }
                    }
                }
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

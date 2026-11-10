package app.luma.app.navigation

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.feature.all.AllFirstGrid
import app.luma.feature.onboarding.hang.FrameHangController
import app.luma.feature.onboarding.ai.AiRingState
import app.luma.feature.onboarding.ai.aiSearchRing
import app.luma.feature.onboarding.hang.finishHangOnTouch
import app.luma.feature.onboarding.flow.OnboardingStep
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import app.luma.app.LumaApplication
import app.luma.core.data.LibrarySync
import app.luma.core.model.CollectionId
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.FolderId
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDockOrientation
import app.luma.designsystem.component.LumaRootDock
import app.luma.designsystem.foundation.LocalLumaWindowInfo
import app.luma.designsystem.foundation.rememberLumaWindowInfo
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.all.AllPhotoPicker
import app.luma.feature.all.AllRoute
import app.luma.feature.all.AllScreen
import app.luma.feature.diagnostics.DiagnosticsRoute
import app.luma.feature.diagnostics.DiagnosticsScreen
import app.luma.feature.editor.EditorRoute
import app.luma.feature.editor.EditorScreen
import app.luma.feature.folders.CollectionRoute
import app.luma.feature.folders.CollectionScreen
import app.luma.feature.folders.FolderDetailRoute
import app.luma.feature.folders.FolderDetailScreen
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.folders.FoldersScreen
import app.luma.feature.folders.RecentlyDeletedRoute
import app.luma.feature.folders.RecentlyDeletedScreen
import app.luma.feature.folders.SourcesRoute
import app.luma.feature.folders.SourcesScreen
import app.luma.feature.onboarding.privacy.PrivacyRoute
import app.luma.feature.onboarding.privacy.PrivacyScreen
import app.luma.feature.people.PeopleRoute
import app.luma.feature.people.PeopleScreen
import app.luma.feature.people.PersonRoute
import app.luma.feature.people.PersonScreen
import app.luma.feature.search.ExploreRoute
import app.luma.feature.search.ExploreScreen
import app.luma.feature.search.FindSimilarRoute
import app.luma.feature.search.SearchQueryRoute
import app.luma.feature.search.SearchRoute
import app.luma.feature.search.SearchScreen
import app.luma.feature.search.state.SearchEntry
import app.luma.feature.settings.SettingsRoute
import app.luma.feature.settings.SettingsScreen
import app.luma.feature.viewer.ViewerDestination
import app.luma.feature.viewer.ViewerRoute
import app.luma.core.model.ViewerOrigin
import app.luma.feature.viewer.ViewerScreen
import app.luma.feature.wardrobe.OutfitBuilderRoute
import app.luma.feature.wardrobe.OutfitBuilderScreen
import app.luma.feature.wardrobe.OutfitRoute
import app.luma.feature.wardrobe.OutfitScreen
import app.luma.feature.wardrobe.ReferencePickerRoute
import app.luma.feature.wardrobe.ReferencePickerScreen
import app.luma.feature.wardrobe.TripCapsuleRoute
import app.luma.feature.wardrobe.TripCapsuleScreen
import app.luma.feature.wardrobe.WardrobeItemRoute
import app.luma.feature.wardrobe.WardrobeItemScreen
import app.luma.feature.wardrobe.WardrobeNavigator
import app.luma.feature.wardrobe.WardrobeReviewRoute
import app.luma.feature.wardrobe.WardrobeReviewScreen
import app.luma.feature.wardrobe.WardrobeRoute
import app.luma.feature.wardrobe.WardrobeScreen
import app.luma.feature.wardrobe.WardrobeSetupRoute
import app.luma.feature.wardrobe.WardrobeSetupScreen
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import kotlinx.coroutines.launch

@Composable
private fun RootDock(selected: Int, onSelect: (Int) -> Unit, onSearch: () -> Unit, ring: (() -> AiRingState)? = null) {
    LumaRootDock(selectedIndex = selected, onSelect = onSelect, onSearch = onSearch,
        searchModifier = if (ring == null) Modifier else Modifier.aiSearchRing(ring, onSearch))
}

/**
 * App-owned back stack (Navigation 3). Features expose a route key + screen and report intents
 * through callbacks; only this file knows how features connect. The back stack is saveable, so
 * position survives process death; each entry gets its own saveable state and ViewModelStore.
 */
@Composable
fun LumaNavDisplay(modifier: Modifier = Modifier, fixtures: LibrarySync? = null) {
    val backStack = rememberNavBackStack(AllRoute)
    val context = LocalContext.current
    val hang = remember { FrameHangController() }
    var firstGrid by remember { mutableStateOf<AllFirstGrid?>(null) }
    val receiveFirstGrid: (AllFirstGrid?) -> Unit = remember { { firstGrid = it } }
    val ghost: (Int) -> Boolean = remember(hang) { hang::isGhost }
    var ringReader by remember { mutableStateOf<(() -> AiRingState)?>(null) }
    val receiveRing: ((() -> AiRingState)?) -> Unit = remember { { ringReader = it } }
    val photoPicker = (context.applicationContext as LumaApplication).graph.photoPicker
    val pickRequest by photoPicker.request.collectAsStateWithLifecycle()
    val windowInfo = rememberLumaWindowInfo()
    val back: () -> Unit =
        remember(backStack, photoPicker) {
            {
                if (backStack.size > 1) {
                    val removed = backStack.removeLastOrNull()
                    if (removed is CatalogPhotoPickRoute) photoPicker.cancel(removed.token)
                }
            }
        }
    LaunchedEffect(pickRequest?.token) {
        val request = pickRequest
        // Cancellation and process restoration can leave a saved route without a live caller.
        backStack.removeAll { it is CatalogPhotoPickRoute && it.token != request?.token }
        if (
            request != null &&
                backStack.none { it is CatalogPhotoPickRoute && it.token == request.token }
        ) {
            backStack.add(CatalogPhotoPickRoute(request.token))
        }
    }
    val openMedia: (MediaId) -> Unit =
        remember(backStack) {
            { id ->
                val origin = when (val entry = backStack.lastOrNull()) {
                    is AllRoute -> ViewerOrigin.All()
                    is FolderDetailRoute -> ViewerOrigin.Folder(entry.folderId)
                    is CollectionRoute -> ViewerOrigin.Collection(entry.collectionId)
                    is PersonRoute -> ViewerOrigin.Person(entry.personId)
                    else -> ViewerOrigin.Single
                }
                backStack.add(ViewerRoute(id.value, origin = origin))
            }
        }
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
                    2 ->
                        if (backStack.lastOrNull() !is ExploreRoute) {
                            while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
                            backStack.add(ExploreRoute)
                        }
                    else -> Unit
                }
            }
        }
    val openSearch: () -> Unit = remember(backStack) { { backStack.add(SearchRoute) } }
    val wardrobeNav =
        remember(backStack, context) {
            WardrobeNavigator(
                navigate = { backStack.add(it) },
                back = back,
                openMedia = openMedia,
                openSettings = {
                    backStack.add(SettingsRoute(highlightKey = it, from = "Wardrobe"))
                },
                openUrl = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) },
            )
        }
    val scope = rememberCoroutineScope()
    val openImageQuery: () -> Unit =
        remember(photoPicker, backStack, scope) {
            {
                scope.launch {
                    photoPicker.pickPhotos()?.singleOrNull()?.let { chosen ->
                        backStack.add(FindSimilarRoute(chosen.value))
                    }
                }
            }
        }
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

    CompositionLocalProvider(
        LocalLumaWindowInfo provides windowInfo,
        LocalWardrobeImages provides
            (context.applicationContext as LumaApplication).graph.wardrobeImages,
    ) {
        val handoff = (context.applicationContext as LumaApplication).onboardingController.step is OnboardingStep.Handoff
        Box(modifier.fillMaxSize().then(if (handoff) Modifier.finishHangOnTouch(hang) else Modifier)) {
            val rail = windowInfo.dockOrientation == LumaDockOrientation.Vertical
            val root = backStack.lastOrNull()
            val rootModifier =
                if (rail) Modifier.padding(start = LumaTheme.layout.dock.railContentStart)
                else Modifier
            NavDisplay(
                backStack = backStack,
                // Exposes Compose test tags as resource ids for UiAutomator (benchmarks, profiles).
                modifier = Modifier.semantics { testTagsAsResourceId = true },
                onBack = back,
                sceneStrategies = listOf(remember { ViewerSceneStrategy() }),
                entryDecorators =
                    listOf(
                        rememberSaveableStateHolderNavEntryDecorator(),
                        rememberViewModelStoreNavEntryDecorator(),
                    ),
                entryProvider =
                    entryProvider<NavKey> {
                        entry<AllRoute> {
                            Box(rootModifier.fillMaxSize()) {
                                AllScreen(
                                    onOpenMedia = openMedia,
                                    onOpenMediaWithSort = { id, sort -> backStack.add(ViewerRoute(id.value, origin = ViewerOrigin.All(sort))) },
                                    onFirstGrid = receiveFirstGrid,
                                    firstGridGhost = ghost,
                                    dock = { if (!rail) RootDock(0, selectRoot, openSearch, ringReader) },
                                    debugTools = debugTools,
                                    onOpenSettings = { backStack.openRootSettings(AllRoute, "All") },
                                    onMoreSettings = { backStack.openRootSettings(AllRoute, "All", "appearance.grid_columns") },
                                )
                            }
                        }
                        entry<CatalogPhotoPickRoute> { key ->
                            val request = pickRequest?.takeIf { it.token == key.token }
                            if (request != null) {
                                AllScreen(
                                    onOpenMedia = {},
                                    picker =
                                        AllPhotoPicker(
                                            multiple = request.multiple,
                                            onSelected = { ids ->
                                                scope.launch { photoPicker.complete(key.token, ids) }
                                            },
                                            onCancel = back,
                                        ),
                                )
                            }
                        }
                        entry<FoldersRoute> {
                            FoldersScreen(
                                modifier = rootModifier,
                                onOpenFolder = { backStack.add(FolderDetailRoute(it.value)) },
                                onOpenCollection = { backStack.add(CollectionRoute(it.value)) },
                                onOpenRecentlyDeleted = { backStack.add(RecentlyDeletedRoute) },
                                onOpenSources = { backStack.add(SourcesRoute) },
                                onOpenAppSettings = { backStack.openRootSettings(FoldersRoute, "Folders") },
                                onOpenMedia = openMedia,
                                dock = { if (!rail) RootDock(1, selectRoot, openSearch) },
                            )
                        }
                        entry<FolderDetailRoute> { key ->
                            FolderDetailScreen(
                                FolderId(key.folderId),
                                onBack = back,
                                onOpenMedia = openMedia,
                                onOpenMediaWithSort = { id, sort -> backStack.add(ViewerRoute(id.value, origin = ViewerOrigin.Folder(key.folderId, sort))) },
                                onOpenSources = { backStack.add(SourcesRoute) },
                            )
                        }
                        entry<CollectionRoute> {
                            CollectionScreen(
                                CollectionId(it.collectionId),
                                onBack = back,
                                onOpenMedia = openMedia,
                            )
                        }
                        entry<RecentlyDeletedRoute> {
                            RecentlyDeletedScreen(
                                onBack = back,
                                onOpenSources = { backStack.add(SourcesRoute) },
                            )
                        }
                        entry<SourcesRoute> {
                            SourcesScreen(
                                onBack = back,
                                onOpenRecentlyDeleted = { backStack.add(RecentlyDeletedRoute) },
                            )
                        }
                        entry<ExploreRoute> {
                            ExploreScreen(
                                onOpenSettings = { backStack.openRootSettings(ExploreRoute, "Explore") },
                                onSetupSpace = { kind ->
                                    backStack.add(when (kind) {
                                        ExploreSpaceKind.People -> PeopleRoute
                                        ExploreSpaceKind.Wardrobe -> WardrobeSetupRoute
                                        ExploreSpaceKind.Collections -> FoldersRoute
                                        else -> SettingsRoute(highlightKey = "ai.understand_enabled", from = "Explore")
                                    })
                                },
                                modifier = rootModifier,
                                dock = { if (!rail) RootDock(2, selectRoot, openSearch) },
                                onOpenSpace = { space ->
                                    when (space.kind) {
                                        ExploreSpaceKind.People -> backStack.add(PeopleRoute)
                                        ExploreSpaceKind.Wardrobe -> backStack.add(WardrobeRoute)
                                        ExploreSpaceKind.Collections -> backStack.add(FoldersRoute)
                                        ExploreSpaceKind.LiveCollection ->
                                            space.collectionId?.let {
                                                backStack.add(CollectionRoute(it.value))
                                            }
                                        else -> backStack.add(SearchQueryRoute(space.title))
                                    }
                                },
                            )
                        }
                        entry<ViewerRoute>(metadata = mapOf(VIEWER_OVERLAY to true)) { key ->
                            ViewerScreen(
                                mediaId = MediaId(key.mediaId),
                                origin = key.origin,
                                onBack = back,
                                openDetails = key.details,
                                onNavigate = { destination ->
                                    when (destination) {
                                        is ViewerDestination.Editor ->
                                            backStack.add(EditorRoute(destination.mediaId.value))
                                        is ViewerDestination.Person ->
                                            backStack.add(PersonRoute(destination.personId.value))
                                        is ViewerDestination.Folder ->
                                            backStack.add(
                                                FolderDetailRoute(destination.folderId.value)
                                            )
                                        ViewerDestination.Sources -> backStack.add(SourcesRoute)
                                        is ViewerDestination.SourceItems ->
                                            backStack.add(WardrobeRoute)
                                        else -> Unit // Dedicated compare / copies / add-collection
                                    // tasks are not implemented yet.
                                    }
                                },
                            )
                        }
                        entry<EditorRoute> { key ->
                            EditorScreen(
                                mediaId = MediaId(key.mediaId),
                                onDone = { backStack.removeLastOrNull() },
                            )
                        }
                        entry<SearchRoute> {
                            SearchScreen(
                                onOpenMedia = openMedia,
                                onBack = back,
                                onImageQuery = openImageQuery,
                            )
                        }
                        entry<SearchQueryRoute> {
                            SearchScreen(
                                onOpenMedia = openMedia,
                                entry = SearchEntry.Text(it.text),
                                onBack = back,
                                onImageQuery = openImageQuery,
                            )
                        }
                        entry<FindSimilarRoute> {
                            SearchScreen(
                                onOpenMedia = openMedia,
                                entry = it.entry,
                                onBack = back,
                                onImageQuery = openImageQuery,
                            )
                        }
                        entry<PeopleRoute> {
                            PeopleScreen(
                                onOpenMedia = openMedia,
                                onBack = back,
                                onOpenSettings = {
                                    backStack.add(
                                        SettingsRoute(highlightKey = "ai.faces", from = "People")
                                    )
                                },
                            )
                        }
                        entry<PersonRoute> {
                            PersonScreen(
                                PersonId(it.personId),
                                onBack = back,
                                onOpenMedia = openMedia,
                            )
                        }
                        entry<WardrobeRoute> {
                            WardrobeScreen(
                                onOpenMedia = openMedia,
                                onNavigate = wardrobeNav.navigate,
                                onBack = back,
                                onOpenSettings = wardrobeNav.openSettings,
                                onOpenUrl = wardrobeNav.openUrl,
                            )
                        }
                        entry<WardrobeSetupRoute> { WardrobeSetupScreen(wardrobeNav) }
                        entry<WardrobeReviewRoute> { WardrobeReviewScreen(wardrobeNav) }
                        entry<WardrobeItemRoute> { WardrobeItemScreen(it, wardrobeNav) }
                        entry<OutfitBuilderRoute> { OutfitBuilderScreen(it, wardrobeNav) }
                        entry<OutfitRoute> { OutfitScreen(it, wardrobeNav) }
                        entry<ReferencePickerRoute> { ReferencePickerScreen(it, wardrobeNav) }
                        entry<TripCapsuleRoute> { TripCapsuleScreen(it, wardrobeNav) }
                        entry<PrivacyRoute> { PrivacyScreen(onBack = back) }
                        entry<SettingsRoute> { SettingsScreen(it, back) }
                        entry<DiagnosticsRoute> { DiagnosticsScreen(onBack = back) }
                    },
            )
            if (rail && (root == AllRoute || root == FoldersRoute || root == ExploreRoute)) {
                LumaRootDock(
                    selectedIndex =
                        if (root == FoldersRoute) 1 else if (root == ExploreRoute) 2 else 0,
                    onSelect = selectRoot,
                    onSearch = openSearch,
                    orientation = LumaDockOrientation.Vertical,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
            }
            // Welcome covers root chrome too, including the wide-layout rail.
            if (root == AllRoute) FirstRunOverlay(firstGrid, hang, openSearch, receiveRing) { backStack.add(PrivacyRoute) }
        }
    }
}

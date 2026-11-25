package app.luma.app.navigation

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.NavDisplay
import app.luma.app.LumaApplication
import app.luma.app.memories.MemoriesReminderScheduler
import app.luma.core.data.LibrarySync
import app.luma.core.ml.work.IndexScheduler
import app.luma.core.model.CollectionId
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.FolderId
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.core.model.TimelineItem
import app.luma.core.model.ViewerOrigin
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDockOrientation
import app.luma.designsystem.component.LumaRootDock
import app.luma.designsystem.component.RootPaging
import app.luma.designsystem.foundation.LocalLumaWindowInfo
import app.luma.designsystem.foundation.rememberLumaWindowInfo
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.all.AllFirstGrid
import app.luma.feature.all.AllPhotoPicker
import app.luma.feature.all.AllRoute
import app.luma.feature.all.AllScreen
import app.luma.feature.all.GridSurface
import app.luma.feature.all.LockedRoute
import app.luma.feature.all.SelectionState
import app.luma.feature.all.ViewerReturnRequest
import app.luma.feature.diagnostics.DiagnosticsRoute
import app.luma.feature.diagnostics.DiagnosticsScreen
import app.luma.feature.editor.EditorRoute
import app.luma.feature.editor.EditorScreen
import app.luma.feature.editor.VideoEditorRoute
import app.luma.feature.editor.VideoEditorScreen
import app.luma.feature.folders.CollectionRoute
import app.luma.feature.folders.CollectionScreen
import app.luma.feature.folders.FolderDetailRoute
import app.luma.feature.folders.FolderDetailScreen
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.folders.FoldersScope
import app.luma.feature.folders.FoldersScreen
import app.luma.feature.folders.RecentlyDeletedRoute
import app.luma.feature.folders.RecentlyDeletedScreen
import app.luma.feature.folders.SourcesRoute
import app.luma.feature.folders.SourcesScreen
import app.luma.feature.memories.AllMemoriesLine
import app.luma.feature.memories.MemoriesDeepLinks
import app.luma.feature.memories.MemoriesExploreCard
import app.luma.feature.memories.MemoriesLink
import app.luma.feature.memories.MemoriesLinkTarget
import app.luma.feature.memories.MemoriesPersonRoute
import app.luma.feature.memories.MemoriesPersonScreen
import app.luma.feature.memories.MemoriesRoute
import app.luma.feature.memories.MemoriesScreen
import app.luma.feature.memories.MemoriesStoryRoute
import app.luma.feature.memories.MemoriesStoryScreen
import app.luma.feature.onboarding.access.AccessPanelHost
import app.luma.feature.onboarding.access.openAppSettings
import app.luma.feature.onboarding.access.rememberAccessRecovery
import app.luma.feature.onboarding.ai.AiRingState
import app.luma.feature.onboarding.ai.aiSearchRing
import app.luma.feature.onboarding.flow.OnboardingStep
import app.luma.feature.onboarding.flow.accessPanelFor
import app.luma.feature.onboarding.hang.FrameHangController
import app.luma.feature.onboarding.hang.finishHangOnTouch
import app.luma.feature.onboarding.privacy.PrivacyRoute
import app.luma.feature.onboarding.privacy.PrivacyScreen
import app.luma.feature.onboarding.vault.VaultSetupSheet
import app.luma.feature.people.PeopleRoute
import app.luma.feature.people.PeopleScreen
import app.luma.feature.people.PeopleTagRoute
import app.luma.feature.people.PersonRoute
import app.luma.feature.people.PersonScreen
import app.luma.feature.people.TagFaceScreen
import app.luma.feature.search.DocumentsRoute
import app.luma.feature.search.DocumentsScreen
import app.luma.feature.search.ExploreRoute
import app.luma.feature.search.ExploreScreen
import app.luma.feature.search.FindSimilarRoute
import app.luma.feature.search.SearchQueryRoute
import app.luma.feature.search.SearchRoute
import app.luma.feature.search.SearchScreen
import app.luma.feature.search.ThingsRoute
import app.luma.feature.search.ThingsScreen
import app.luma.feature.search.state.SearchEntry
import app.luma.feature.settings.SettingsLibraryActions
import app.luma.feature.settings.SettingsRoute
import app.luma.feature.settings.SettingsScreen
import app.luma.feature.viewer.ViewerDestination
import app.luma.feature.viewer.ViewerRoute
import app.luma.feature.viewer.ViewerScreen
import app.luma.feature.viewer.ViewerSelection
import app.luma.feature.viewer.image.ViewerPreviewRequest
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
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

@Composable
private fun RootDock(
    selected: Int,
    onSelect: (Int) -> Unit,
    onSearch: () -> Unit,
    ring: (() -> AiRingState)? = null,
) {
    LumaRootDock(
        selectedIndex = selected,
        onSelect = onSelect,
        onSearch = onSearch,
        searchModifier = if (ring == null) Modifier else Modifier.aiSearchRing(ring, onSearch),
    )
}

/**
 * Switches to a root without rebuilding it. `All` stays at the bottom of the stack (its scroll,
 * selection and ViewModel survive every trip), a root already in the stack is reused by trimming
 * whatever sits above it, and a root that is not in the stack is pushed on top of the roots already
 * there, so switching Folders -> Explore keeps Folders (and its tab) alive. Selecting the current
 * root calls [onReselect] instead of doing nothing, so a root never appears twice because of
 * repeated taps and the host can animate that root's list to the top.
 *
 * [index] is the dock position: 0 All, 1 Folders, 2 Explore. [foldersScope] only applies when the
 * Folders root has to be created; an existing entry keeps the scope and state it already owns.
 */
internal fun MutableList<NavKey>.selectRoot(
    index: Int,
    foldersScope: FoldersScope,
    onReselect: (Int) -> Unit = {},
) {
    val route: NavKey =
        when (index) {
            0 -> AllRoute
            1 -> FoldersRoute(foldersScope)
            2 -> ExploreRoute
            else -> return
        }
    if (lastOrNull()?.isRootAt(index) == true) {
        onReselect(index)
        return
    }
    // All is pinned at index 0, so it is always "present"; selecting it returns home.
    val existing = if (index == 0) 0 else indexOfLast { it.isRootAt(index) }
    if (existing >= 0) {
        while (size > existing + 1) removeAt(lastIndex)
    } else {
        add(route)
    }
}

/**
 * Opens the Folders root's Collections scope as its own entry above the caller. The caller and the
 * physical Folders entry (if any) stay untouched, so Back returns exactly where the user was.
 * Returns false when that scope is already the top entry, which keeps rapid taps from stacking two.
 */
internal fun MutableList<NavKey>.openCollectionsScope(): Boolean {
    val route = FoldersRoute(FoldersScope.Collections)
    if (lastOrNull() == route) return false
    add(route)
    return true
}

/**
 * Opens Settings › AI & search on the photo-understanding row over the viewer. The viewer entry
 * stays in the stack, so Back restores the same photo and origin without rebuilding either.
 */
internal fun MutableList<NavKey>.openViewerAiSetup() {
    if (lastOrNull() !is ViewerRoute) return
    add(SettingsRoute(highlightKey = "ai.understand_enabled", from = "Viewer"))
}

/**
 * Opens Settings › AI & search › Models over the viewer, for the cutout refusal whose fix is a
 * download. Same return contract as [openViewerAiSetup]: Back lands on the same photo. The
 * highlight id is the Models block itself (`ai.models_list`, page `ai.models`) so the user lands in
 * the room with the pack rows, not one tap away.
 */
internal fun MutableList<NavKey>.openViewerModels() {
    if (lastOrNull() !is ViewerRoute) return
    add(SettingsRoute(highlightKey = "ai.models_list", from = "Viewer"))
}

private fun NavKey.isRootAt(index: Int): Boolean =
    when (index) {
        0 -> this is AllRoute
        1 -> this is FoldersRoute
        else -> this is ExploreRoute
    }

/** A tap on the already-active root. [token] makes each tap distinct; 0 means "none". */
internal data class RootReselect(val index: Int, val token: Long)

/**
 * The collection the viewer pages through, from the entry the user opened it from. Surfaces whose
 * order is not a durable catalog/ranked order (a wardrobe item, a single-item picker task) get
 * [ViewerOrigin.Single]: the pager must not invent neighbours it cannot page back to. Ranked search
 * passes its query explicitly ([ViewerOrigin.Search]) because it is not a route-shaped order;
 * in-place folder/collection grids pass their own origin for the same reason.
 */
internal fun List<NavKey>.viewerOrigin(): ViewerOrigin =
    when (val entry = lastOrNull()) {
        is AllRoute -> ViewerOrigin.All()
        LockedRoute -> ViewerOrigin.Locked()
        is FolderDetailRoute -> ViewerOrigin.Folder(entry.folderId)
        is CollectionRoute -> ViewerOrigin.Collection(entry.collectionId)
        is PersonRoute -> ViewerOrigin.Person(entry.personId)
        // The Documents space is a real catalog scope with a durable timeline order, so the viewer
        // pages through exactly the photos the grid showed. Things feeds a typed query (Search),
        // and a wardrobe item has no ordered browsing context here, so it stays single on purpose.
        is DocumentsRoute -> ViewerOrigin.Documents
        else -> ViewerOrigin.Single
    }

/**
 * The All grid's selection seen by the viewer. Kept in `:app`, the only module allowed to know both
 * features; the viewer only sees [ViewerSelection].
 */
private class AllViewerSelection(private val state: SelectionState) : ViewerSelection {
    override fun isSelected(mediaId: Long): Boolean = state.isSelected(mediaId)

    override fun toggle(mediaId: Long): Boolean = state.toggleInViewer(mediaId)
}

/**
 * App-owned back stack (Navigation 3). Features expose a route key + screen and report intents
 * through callbacks; only this file knows how features connect. The back stack is saveable, so
 * position survives process death; each entry gets its own saveable state and ViewModelStore.
 */
@Composable
fun LumaNavDisplay(
    modifier: Modifier = Modifier,
    fixtures: LibrarySync? = null,
    destination: String? = null,
    onDestinationConsumed: () -> Unit = {},
    memoriesLink: MemoriesLink? = null,
    onMemoriesLinkConsumed: () -> Unit = {},
) {
    val backStack = rememberNavBackStack(AllRoute)
    // The door closes on ON_STOP; a viewer over Locked must not survive that lock on return.
    val appContext = LocalContext.current.applicationContext as LumaApplication
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) {
        val top = backStack.lastOrNull()
        if (
            !appContext.graph.vaultSession.isUnlocked &&
                top is ViewerRoute &&
                top.origin is app.luma.core.model.ViewerOrigin.Locked
        ) {
            backStack.removeLastOrNull()
        }
    }
    LaunchedEffect(destination) {
        when {
            destination == IndexScheduler.DESTINATION_INDEXING -> {
                val top = backStack.lastOrNull()
                if ((top as? SettingsRoute)?.highlightKey != "ai.status") {
                    backStack.add(SettingsRoute(highlightKey = "ai.status", from = "Notification"))
                }
                onDestinationConsumed()
            }
            destination == "memories" -> {
                if (backStack.lastOrNull() !is MemoriesRoute) backStack.add(MemoriesRoute())
                onDestinationConsumed()
            }
            destination?.startsWith("memories:") == true -> {
                val storyId = destination.substringAfter(':')
                if (backStack.lastOrNull() !is MemoriesRoute) backStack.add(MemoriesRoute())
                backStack.add(MemoriesStoryRoute(storyId))
                onDestinationConsumed()
            }
        }
    }
    val context = LocalContext.current
    LaunchedEffect(memoriesLink) {
        val link = memoriesLink ?: return@LaunchedEffect
        val repository =
            (context.applicationContext as? LumaApplication)?.graph?.memoriesRepository
                ?: return@LaunchedEffect
        val target = MemoriesDeepLinks.resolve(link, repository)
        val routes = MemoriesDeepLinks.routesFor(target)
        val pageOnTop = backStack.lastOrNull() is MemoriesRoute
        when {
            target == MemoriesLinkTarget.Page && pageOnTop -> Unit
            target == MemoriesLinkTarget.Neutral && pageOnTop ->
                backStack[backStack.lastIndex] = MemoriesRoute(notice = true)
            pageOnTop -> backStack.addAll(routes.drop(1))
            else -> backStack.addAll(routes)
        }
        onMemoriesLinkConsumed()
    }
    val hang = remember { FrameHangController() }
    var firstGrid by remember { mutableStateOf<AllFirstGrid?>(null) }
    // The All grid's selection lives here so the viewer above it can read and toggle the same
    // state (features never depend on each other) and so it survives with the back stack.
    val selection = rememberSaveable(saver = SelectionState.Saver) { SelectionState() }
    val viewerSelection = remember(selection) { AllViewerSelection(selection) }
    // The closing viewer's last settled photo. Set while the viewer's close fade still covers the
    // grid; All resolves it once through its layout and then clears it. Only the All grid owns it,
    // so a viewer opened over a folder never scrolls the hidden All entry.
    var viewerReturn by remember { mutableStateOf<ViewerReturnRequest?>(null) }
    val receiveFirstGrid: (AllFirstGrid?) -> Unit = remember { { firstGrid = it } }
    val ghost: (Int) -> Boolean = remember(hang) { hang::isGhost }
    var ringReader by remember { mutableStateOf<(() -> AiRingState)?>(null) }
    val receiveRing: ((() -> AiRingState)?) -> Unit = remember { { ringReader = it } }
    val photoPicker = (context.applicationContext as LumaApplication).graph.photoPicker
    val pickRequest by photoPicker.request.collectAsStateWithLifecycle()
    val windowInfo = rememberLumaWindowInfo()
    val layoutDirection = LocalLayoutDirection.current
    val motion = LumaTheme.motion
    // Stable across recompositions so AnimatedContent never restarts a running transition.
    val navTransitions =
        remember(layoutDirection, motion) {
            LumaNavTransitions(
                rtl = layoutDirection == LayoutDirection.Rtl,
                reduced = motion.reduced,
            )
        }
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
            { id -> backStack.add(ViewerRoute(id.value, origin = backStack.viewerOrigin())) }
        }
    // A ranked result set is paged by its exact query identity, never by a catalog/date fallback.
    val openSearchMedia: (MediaId, app.luma.core.model.SearchQuery) -> Unit =
        remember(backStack) {
            { id, query ->
                backStack.add(ViewerRoute(id.value, origin = ViewerOrigin.Search(query)))
            }
        }
    // Opened from a selected tile's expand affordance: same origin, but the viewer keeps the
    // selection control and Back returns to the grid still selecting.
    val openMediaInSelection: (MediaId) -> Unit =
        remember(backStack) {
            { id ->
                backStack.add(
                    ViewerRoute(
                        id.value,
                        origin = backStack.viewerOrigin(),
                        selecting = true,
                    )
                )
            }
        }
    // Root tabs keep All at the bottom of the stack, so its scroll position, selection and
    // ViewModel survive a trip to Folders (continuity). A non-All root that is already in the
    // stack is reused rather than rebuilt, so its tab, scroll and selection come back with it;
    // repeated taps therefore never add a second entry for the same root.
    var foldersScope by rememberSaveable { mutableIntStateOf(FoldersScope.Folders.tabIndex) }
    // A tap on the already-active root is a reselect: the token changes only for that root so it
    // scrolls once, and a normal switch never leaves a stale token on the destination.
    var reselect by remember { mutableStateOf<RootReselect?>(null) }
    var reselectToken by remember { mutableLongStateOf(0L) }
    val rootTapGate = remember { RootTapGate() }
    val selectRoot: (Int) -> Unit =
        remember(backStack) {
            // The delegate read sees the latest remembered scope; the lambda itself is stable.
            { index ->
                val currentIndex = when (backStack.lastOrNull()) {
                    is AllRoute -> 0
                    is FoldersRoute -> 1
                    is ExploreRoute -> 2
                    else -> -1
                }
                if (rootTapGate.accept(index, currentIndex, android.os.SystemClock.uptimeMillis()))
                backStack.selectRoot(index, FoldersScope.ofTab(foldersScope)) {
                    reselectToken += 1L
                    reselect = RootReselect(index, reselectToken)
                }
            }
        }
    // A root that is no longer the top entry can no longer honour its reselect: clear it rather
    // than scroll a root the user left before the frame that would have handled it.
    LaunchedEffect(backStack.lastOrNull()) {
        val pending = reselect ?: return@LaunchedEffect
        val topIndex =
            when (backStack.lastOrNull()) {
                is AllRoute -> 0
                is FoldersRoute -> 1
                is ExploreRoute -> 2
                else -> -1
            }
        if (pending.index != topIndex) reselect = null
    }
    val consumeReselect: () -> Unit = remember { { reselect = null } }
    val noteFoldersScope: (FoldersScope) -> Unit = remember {
        { scope -> foldersScope = scope.tabIndex }
    }
    // Explore's Collections card opens the Folders *Collections* scope as its own entry: Back
    // returns to Explore, and the physical Folders entry underneath keeps its own context.
    val openCollections: () -> Unit =
        remember(backStack) {
            {
                foldersScope = FoldersScope.Collections.tabIndex
                backStack.openCollectionsScope()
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
    // Folders' batch bar has its own selection model; the move itself still goes through the one
    // VaultRepository and reports a delete-consent dialog here. All and Locked own their snackbar.
    val vaultRepo = (context.applicationContext as LumaApplication).graph.vaultRepository
    // One first-use gate for every Move to Locked (All, Folders, the viewer): the explainer runs
    // once, then the pending move is performed by the surface that asked for it.
    val vaultSetup = (context.applicationContext as LumaApplication).graph.vaultSetupStore
    val vaultSetupComplete by vaultSetup.completed.collectAsStateWithLifecycle()
    var pendingVaultMove by remember { mutableStateOf<(() -> Unit)?>(null) }
    val requestVaultMove: ((move: () -> Unit) -> Unit) =
        remember(vaultSetupComplete) {
            { move -> if (vaultSetupComplete) move() else pendingVaultMove = move }
        }
    var vaultTicket by remember { mutableStateOf<Long?>(null) }
    val vaultConsentLauncher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            val ticket = vaultTicket
            vaultTicket = null
            if (ticket != null) {
                scope.launch {
                    vaultRepo.onMoveConsent(
                        ticket,
                        result.resultCode == android.app.Activity.RESULT_OK,
                    )
                }
            }
        }
    val moveToLocked: (LongArray) -> Unit =
        remember(scope, vaultRepo, vaultConsentLauncher, requestVaultMove) {
            { ids ->
                requestVaultMove {
                    scope.launch {
                        try {
                            when (val attempt = vaultRepo.moveIn(ids.map(::MediaId))) {
                                is app.luma.core.data.api.WriteAttempt.NeedsConsent -> {
                                    vaultTicket = attempt.ticket
                                    vaultConsentLauncher.launch(
                                        androidx.activity.result.IntentSenderRequest.Builder(
                                                attempt.intentSender
                                            )
                                            .build()
                                    )
                                }
                                else -> Unit
                            }
                        } catch (c: kotlinx.coroutines.CancellationException) {
                            throw c
                        } catch (t: Throwable) {
                            // The Folders surface owns the photo's own snackbar; this path must at
                            // least never die silently with the coroutine. All and Locked report
                            // the same failure with their calm line.
                            android.util.Log.w(
                                "LumaVault",
                                "move to Locked failed; the photo was left in the library",
                                t,
                            )
                        }
                    }
                }
            }
        }
    // The viewer's pixel lane, for the tap-time warm-up. It needs only the tile's identity and
    // URI (no catalog read), and the warm decode is bounded by the viewer's own preview cap.
    val viewerImages = (context.applicationContext as LumaApplication).graph.viewerImages
    val prefetch: (TimelineItem) -> Unit =
        remember(viewerImages) {
            { item ->
                viewerImages.prefetchPreview(
                    ViewerPreviewRequest(item.id.value, item.revision, item.uri)
                )
            }
        }
    val openImageQuery: () -> Unit =
        remember(photoPicker, backStack, scope) {
            {
                // The picker takes a few seconds; warming now is what makes the picked photo
                // answer with results instead of a cold "Preparing".
                runCatching {
                    (context.applicationContext as LumaApplication)
                        .graph
                        .mlGateway
                        .hintSearchLikely()
                }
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

    // One movable composition: tab changes preserve dock springs, press nodes and hit geometry.
    // It remains inside each root scaffold, below that root's sheets and above its scrolling list.
    val currentSelect by androidx.compose.runtime.rememberUpdatedState(selectRoot)
    val currentSearch by androidx.compose.runtime.rememberUpdatedState(openSearch)
    val currentRing by androidx.compose.runtime.rememberUpdatedState(ringReader)
    val sharedDock = remember {
        movableContentOf<Int> { index ->
            RootDock(index, currentSelect, currentSearch, if (index == 0) currentRing else null)
        }
    }
    CompositionLocalProvider(
        LocalLumaWindowInfo provides windowInfo,
        LocalWardrobeImages provides
            (context.applicationContext as LumaApplication).graph.wardrobeImages,
    ) {
        val handoff =
            (context.applicationContext as LumaApplication).onboardingController.step is
                OnboardingStep.Handoff
        Box(
            modifier.fillMaxSize().then(if (handoff) Modifier.finishHangOnTouch(hang) else Modifier)
        ) {
            val rail = windowInfo.dockOrientation == LumaDockOrientation.Vertical
            val root = backStack.lastOrNull()
            val rootModifier =
                if (rail) Modifier.padding(start = LumaTheme.layout.dock.railContentStart)
                else Modifier
            val activeKeys = backStack.toList()
            val decoratedEntries = rememberDecoratedNavEntries(
                backStack = rememberRootEntryCache(activeKeys),
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                ),
                entryProvider =
                    entryProvider<NavKey> {
                        entry<AllRoute>(metadata = mapOf(ROOT_PAGE to true)) {
                            Box(rootModifier.fillMaxSize()) {
                                AllScreen(
                                    onOpenMedia = openMedia,
                                    onOpenMediaWithSort = { id, sort ->
                                        backStack.add(
                                            ViewerRoute(id.value, origin = ViewerOrigin.All(sort))
                                        )
                                    },
                                    onOpenMediaInSelection = openMediaInSelection,
                                    selection = selection,
                                    viewerReturn = viewerReturn,
                                    onViewerReturnHandled = { viewerReturn = null },
                                    reselectToken =
                                        reselect?.let { if (it.index == 0) it.token else 0L } ?: 0L,
                                    onReselectHandled = consumeReselect,
                                    paging = RootPaging(0, selectRoot),
                                    onPrefetch = prefetch,
                                    onFirstGrid = receiveFirstGrid,
                                    firstGridGhost = ghost,
                                    dock = {
                                        if (!rail) sharedDock(0)
                                    },
                                    debugTools = debugTools,
                                    onOpenSettings = {
                                        backStack.openRootSettings(AllRoute, "All")
                                    },
                                    onMoreSettings = {
                                        backStack.openRootSettings(
                                            AllRoute,
                                            "All",
                                            "appearance.grid_columns",
                                        )
                                    },
                                    onOpenRecentlyDeleted = {
                                        if (backStack.lastOrNull() != RecentlyDeletedRoute) {
                                            backStack.add(RecentlyDeletedRoute)
                                        }
                                    },
                                    // The designed access path: the same panel kind and recovery
                                    // actions as first run, so a blocked tap opens Android settings
                                    // instead of re-asking into a dead dialog.
                                    accessPanel = { access, onResult ->
                                        val app = context.applicationContext as LumaApplication
                                        val prefs by
                                            app.onboardingStore.prefs.collectAsStateWithLifecycle()
                                        val kind =
                                            accessPanelFor(
                                                access = access,
                                                lastOutcome = prefs?.lastOutcome,
                                                everGranted = prefs?.everGranted == true,
                                                partialSelectionCount = 0,
                                            )
                                        if (kind != null) {
                                            val recovery =
                                                rememberAccessRecovery(app.onboardingController) {
                                                    _,
                                                    level ->
                                                    onResult(level)
                                                }
                                            AccessPanelHost(kind, recovery)
                                        }
                                    },
                                    onOpenLocked = { backStack.add(LockedRoute) },
                                    beforeMoveToLocked = requestVaultMove,
                                    memoriesLine = {
                                        AllMemoriesLine(
                                            onOpen = { id ->
                                                backStack.add(MemoriesStoryRoute(id.value))
                                            }
                                        )
                                    },
                                )
                            }
                        }
                        entry<LockedRoute> {
                            // The same All screen, one surface flag. The viewer origin is Locked,
                            // so a swipe can never cross into the library.
                            var lockedSort by rememberSaveable {
                                mutableStateOf(app.luma.core.model.MediaSort.Taken)
                            }
                            Box(Modifier.fillMaxSize()) {
                                AllScreen(
                                    surface = GridSurface.Locked,
                                    onExitLocked = back,
                                    onOpenMedia = { id ->
                                        backStack.add(
                                            ViewerRoute(
                                                id.value,
                                                origin = ViewerOrigin.Locked(lockedSort),
                                            )
                                        )
                                    },
                                    onOpenMediaWithSort = { id, sort ->
                                        lockedSort = sort
                                        backStack.add(
                                            ViewerRoute(
                                                id.value,
                                                origin = ViewerOrigin.Locked(sort),
                                            )
                                        )
                                    },
                                    onOpenMediaInSelection = { id ->
                                        backStack.add(
                                            ViewerRoute(
                                                id.value,
                                                origin = ViewerOrigin.Locked(lockedSort),
                                                selecting = true,
                                            )
                                        )
                                    },
                                    onSortChanged = { lockedSort = it },
                                    selection = selection,
                                    viewerReturn = viewerReturn,
                                    onViewerReturnHandled = { viewerReturn = null },
                                    onPrefetch = prefetch,
                                    onFirstGrid = receiveFirstGrid,
                                    firstGridGhost = ghost,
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
                                                scope.launch {
                                                    photoPicker.complete(key.token, ids)
                                                }
                                            },
                                            onCancel = back,
                                        ),
                                )
                            }
                        }
                        entry<FoldersRoute>(metadata = mapOf(ROOT_PAGE to true)) { key ->
                            FoldersScreen(
                                modifier = rootModifier,
                                initialScope = key.initialScope,
                                onScopeChange = noteFoldersScope,
                                onOpenFolder = { backStack.add(FolderDetailRoute(it.value)) },
                                onOpenCollection = { backStack.add(CollectionRoute(it.value)) },
                                onOpenRecentlyDeleted = { backStack.add(RecentlyDeletedRoute) },
                                onOpenSources = { backStack.add(SourcesRoute) },
                                onOpenAppSettings = { backStack.openRootSettings(key, "Folders") },
                                onOpenMedia = openMedia,
                                // The in-place folder/collection grid at Expanded width owns its
                                // own order; the viewer must page it instead of falling back to
                                // Single just because the route is Folders.
                                onOpenMediaWithOrigin = { id, origin ->
                                    backStack.add(ViewerRoute(id.value, origin = origin))
                                },
                                reselectToken =
                                    reselect?.let { if (it.index == 1) it.token else 0L } ?: 0L,
                                onReselectHandled = consumeReselect,
                                paging = RootPaging(1, selectRoot),
                                dock = { if (!rail) sharedDock(1) },
                            )
                        }
                        entry<FolderDetailRoute> { key ->
                            FolderDetailScreen(
                                FolderId(key.folderId),
                                onBack = back,
                                onOpenMedia = openMedia,
                                onOpenMediaWithSort = { id, sort ->
                                    backStack.add(
                                        ViewerRoute(
                                            id.value,
                                            origin = ViewerOrigin.Folder(key.folderId, sort),
                                        )
                                    )
                                },
                                onOpenSources = { backStack.add(SourcesRoute) },
                                onMoveToLocked = moveToLocked,
                            )
                        }
                        entry<CollectionRoute> {
                            CollectionScreen(
                                CollectionId(it.collectionId),
                                onBack = back,
                                onOpenMedia = openMedia,
                                onOpenMediaWithSort = { id, sort ->
                                    backStack.add(
                                        ViewerRoute(
                                            id.value,
                                            origin = ViewerOrigin.Collection(it.collectionId, sort),
                                        )
                                    )
                                },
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
                        entry<ExploreRoute>(metadata = mapOf(ROOT_PAGE to true)) {
                            ExploreScreen(
                                onOpenSettings = {
                                    backStack.openRootSettings(ExploreRoute, "Explore")
                                },
                                // The Places sheet offers "Search by place name" only when the host
                                // wires this; it opens the real search surface (typed place
                                // search).
                                onOpenSearch = { backStack.add(SearchRoute) },
                                onSetupSpace = { kind ->
                                    when (kind) {
                                        ExploreSpaceKind.People -> backStack.add(PeopleRoute)
                                        ExploreSpaceKind.Wardrobe ->
                                            backStack.add(WardrobeSetupRoute)
                                        ExploreSpaceKind.Collections -> openCollections()
                                        else ->
                                            backStack.add(
                                                SettingsRoute(
                                                    highlightKey = "ai.understand_enabled",
                                                    from = "Explore",
                                                )
                                            )
                                    }
                                },
                                modifier = rootModifier,
                                reselectToken =
                                    reselect?.let { if (it.index == 2) it.token else 0L } ?: 0L,
                                onReselectHandled = consumeReselect,
                                paging = RootPaging(2, selectRoot),
                                dock = { if (!rail) sharedDock(2) },
                                onOpenSpace = { space ->
                                    when (space.kind) {
                                        ExploreSpaceKind.People -> backStack.add(PeopleRoute)
                                        ExploreSpaceKind.Wardrobe -> backStack.add(WardrobeRoute)
                                        ExploreSpaceKind.Collections -> openCollections()
                                        ExploreSpaceKind.LiveCollection ->
                                            space.collectionId?.let {
                                                backStack.add(CollectionRoute(it.value))
                                            }
                                        ExploreSpaceKind.Documents -> backStack.add(DocumentsRoute)
                                        ExploreSpaceKind.Things -> backStack.add(ThingsRoute)
                                        else -> backStack.add(SearchQueryRoute(space.title))
                                    }
                                },
                                memoriesCard = {
                                    MemoriesExploreCard(onOpen = { backStack.add(MemoriesRoute()) })
                                },
                            )
                        }
                        entry<MemoriesRoute> { key ->
                            MemoriesScreen(
                                onBack = back,
                                notice = key.notice,
                                onOpenStory = { id, bounds ->
                                    backStack.add(
                                        MemoriesStoryRoute(
                                            storyId = id.value,
                                            originLeft = bounds?.getOrNull(0) ?: -1f,
                                            originTop = bounds?.getOrNull(1) ?: -1f,
                                            originRight = bounds?.getOrNull(2) ?: -1f,
                                            originBottom = bounds?.getOrNull(3) ?: -1f,
                                        )
                                    )
                                },
                                onOpenPerson = { id ->
                                    backStack.add(MemoriesPersonRoute(id.value))
                                },
                                onOpenAll = { selectRoot(0) },
                                onOpenReminders = { enabled ->
                                    MemoriesReminderScheduler.sync(context, enabled)
                                },
                                onOpenPeople = { backStack.add(PeopleRoute) },
                            )
                        }
                        entry<MemoriesPersonRoute> { key ->
                            MemoriesPersonScreen(
                                route = key,
                                onBack = back,
                                onOpenStory = { id, itemId ->
                                    backStack.add(
                                        MemoriesStoryRoute(
                                            storyId = id.value,
                                            startAtItemId = itemId,
                                        )
                                    )
                                },
                                onOpenPeople = { person ->
                                    backStack.add(PersonRoute(person.value))
                                },
                            )
                        }
                        entry<MemoriesStoryRoute>(
                            metadata = mapOf(MEMORIES_STORY_OVERLAY to true)
                        ) { key ->
                            MemoriesStoryScreen(
                                route = key,
                                onBack = back,
                                onOpenAll = { selectRoot(0) },
                            )
                        }
                        entry<ViewerRoute>(metadata = mapOf(VIEWER_OVERLAY to true)) { key ->
                            // One memory per viewer entry: the entry's saveable state is keyed by
                            // the entry, so two stacked viewers cannot share a settled photo.
                            val requestReturn: (Long, Boolean) -> Unit =
                                remember(backStack, key.mediaId) {
                                    { settled, moveGrid ->
                                        // The viewer decides whether it can fly (the settled tile
                                        // is at the reveal line or is the opened photo). If it
                                        // fades, the grid is positioned underneath; if it flies,
                                        // moving the grid would invalidate the flight target.
                                        val previous = backStack.getOrNull(backStack.lastIndex - 1)
                                        val underAll =
                                            backStack.size >= 2 &&
                                                (previous is AllRoute || previous is LockedRoute)
                                        if (underAll) {
                                            viewerReturn =
                                                ViewerReturnRequest(
                                                    key.mediaId,
                                                    settled,
                                                    moveGrid = moveGrid,
                                                )
                                        }
                                    }
                                }
                            val returnMemory =
                                rememberSaveable(
                                    key.mediaId,
                                    saver = ViewerReturnMemory.saver(key.mediaId, requestReturn),
                                ) {
                                    ViewerReturnMemory(key.mediaId, requestReturn)
                                }
                            // Only All exposes tile rects. Any other entry under the viewer (a
                            // folder, a collection, a search result) gets no target, so the
                            // viewer fades rather than flying to the hidden All grid's tile.
                            val previous = backStack.getOrNull(backStack.lastIndex - 1)
                            val underAll =
                                backStack.size >= 2 &&
                                    (previous is AllRoute || previous is LockedRoute)
                            val returnTarget =
                                remember(underAll) {
                                    if (underAll) AllViewerReturnTarget { firstGrid } else null
                                }
                            ViewerScreen(
                                mediaId = MediaId(key.mediaId),
                                origin = key.origin,
                                onBack = back,
                                returnTarget = returnTarget,
                                openingBounds = remember(key) { returnTarget?.boundsOf(key.mediaId) },
                                openDetails = key.details,
                                selecting = key.selecting,
                                selection = if (key.selecting) viewerSelection else null,
                                onMediaGone = { gone -> selection.set(gone.value, false) },
                                onOpenAiSetup = { backStack.openViewerAiSetup() },
                                onOpenModels = { backStack.openViewerModels() },
                                onFindSimilar = { id -> backStack.add(FindSimilarRoute(id.value)) },
                                beforeVaultMove = requestVaultMove,
                                // The settled id is recorded per swipe (cheap); the grid is moved
                                // only when the close starts, under the viewer's fade.
                                onCurrentChanged = { returnMemory.onSettled(it.value) },
                                onCloseStarted = returnMemory::onClosing,
                                onNavigate = { destination ->
                                    when (destination) {
                                        is ViewerDestination.Editor ->
                                            backStack.add(EditorRoute(destination.mediaId.value))
                                        is ViewerDestination.VideoEditor ->
                                            backStack.add(
                                                VideoEditorRoute(destination.mediaId.value)
                                            )
                                        is ViewerDestination.Person ->
                                            backStack.add(PersonRoute(destination.personId.value))
                                        is ViewerDestination.Folder ->
                                            backStack.add(
                                                FolderDetailRoute(destination.folderId.value)
                                            )
                                        ViewerDestination.Sources -> backStack.add(SourcesRoute)
                                        is ViewerDestination.SearchText ->
                                            backStack.add(SearchQueryRoute(destination.query))
                                        is ViewerDestination.SourceItems ->
                                            backStack.add(WardrobeRoute)
                                        is ViewerDestination.ShowInAll -> {
                                            // The request is set before the stack moves so All can
                                            // position itself while the viewer still covers it (or
                                            // as it composes after a folder/search viewer is
                                            // trimmed). A deliberate reveal always scrolls, even
                                            // to the photo the viewer opened at, because All may not
                                            // have been the grid underneath.
                                            viewerReturn =
                                                ViewerReturnRequest(
                                                    openedId = destination.mediaId.value,
                                                    settledId = destination.mediaId.value,
                                                    moveGrid = true,
                                                    revealAlways = true,
                                                )
                                            // A tap that somehow reaches an already-visible All
                                            // must not also fire the root reselect scroll to top.
                                            if (backStack.lastOrNull() !is AllRoute) selectRoot(0)
                                        }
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
                        entry<VideoEditorRoute> { key ->
                            VideoEditorScreen(
                                mediaId = MediaId(key.mediaId),
                                onDone = { backStack.removeLastOrNull() },
                            )
                        }
                        entry<SearchRoute> {
                            SearchScreen(
                                onOpenMedia = openSearchMedia,
                                onBack = back,
                                onImageQuery = openImageQuery,
                                onOpenPerson = { id -> backStack.add(PersonRoute(id.value)) },
                                onOpenSettings = {
                                    backStack.add(
                                        SettingsRoute(
                                            highlightKey = "ai.understand_enabled",
                                            from = "Search",
                                        )
                                    )
                                },
                            )
                        }
                        entry<SearchQueryRoute> {
                            SearchScreen(
                                onOpenMedia = openSearchMedia,
                                entry = SearchEntry.Text(it.text),
                                onBack = back,
                                onImageQuery = openImageQuery,
                                onOpenPerson = { id -> backStack.add(PersonRoute(id.value)) },
                                onOpenSettings = {
                                    backStack.add(
                                        SettingsRoute(
                                            highlightKey = "ai.understand_enabled",
                                            from = "Search",
                                        )
                                    )
                                },
                            )
                        }
                        entry<FindSimilarRoute> {
                            SearchScreen(
                                onOpenMedia = openSearchMedia,
                                entry = it.entry,
                                onBack = back,
                                onImageQuery = openImageQuery,
                                onOpenPerson = { id -> backStack.add(PersonRoute(id.value)) },
                                onOpenSettings = {
                                    backStack.add(
                                        SettingsRoute(
                                            highlightKey = "ai.understand_enabled",
                                            from = "Search",
                                        )
                                    )
                                },
                            )
                        }
                        entry<DocumentsRoute> {
                            DocumentsScreen(
                                onOpenMedia = openMedia,
                                onBack = back,
                                onImageQuery = openImageQuery,
                                onOpenSettings = {
                                    backStack.add(
                                        SettingsRoute(
                                            highlightKey = "ai.understand_enabled",
                                            from = "Documents",
                                        )
                                    )
                                },
                            )
                        }
                        entry<ThingsRoute> {
                            ThingsScreen(
                                onOpenLabel = { backStack.add(SearchQueryRoute(it)) },
                                onBack = back,
                            )
                        }
                        entry<PeopleRoute> {
                            PeopleScreen(
                                onOpenMedia = { id, person ->
                                    backStack.add(
                                        ViewerRoute(
                                            id.value,
                                            origin = ViewerOrigin.Person(person.value),
                                        )
                                    )
                                },
                                // Inferred nearby photos are not in the face-neighbour set; open
                                // them as single plates instead of a pager that cannot page them.
                                onOpenNearbyMedia = { id, _ ->
                                    backStack.add(
                                        ViewerRoute(id.value, origin = ViewerOrigin.Single)
                                    )
                                },
                                onBack = back,
                                onOpenSettings = {
                                    backStack.add(
                                        SettingsRoute(highlightKey = "ai.faces", from = "People")
                                    )
                                },
                                // The empty state's primary action was a dead tap: the screen
                                // defaulted this callback to {}. Pick one photo, then tag its
                                // faces.
                                onNameAFace = {
                                    scope.launch {
                                        photoPicker.pickPhotos()?.singleOrNull()?.let { chosen ->
                                            backStack.add(PeopleTagRoute(chosen.value))
                                        }
                                    }
                                },
                            )
                        }
                        entry<PeopleTagRoute> { key ->
                            TagFaceScreen(
                                mediaId = MediaId(key.mediaId),
                                onDone = { backStack.removeLastOrNull() },
                            )
                        }
                        entry<PersonRoute> {
                            PersonScreen(
                                PersonId(it.personId),
                                onBack = back,
                                onOpenMedia = { id, person ->
                                    backStack.add(
                                        ViewerRoute(
                                            id.value,
                                            origin = ViewerOrigin.Person(person.value),
                                        )
                                    )
                                },
                                onOpenNearbyMedia = { id, _ ->
                                    backStack.add(
                                        ViewerRoute(id.value, origin = ViewerOrigin.Single)
                                    )
                                },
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
                        entry<SettingsRoute> { route ->
                            val app = context.applicationContext as LumaApplication
                            val folderPicker =
                                rememberLauncherForActivityResult(
                                    ActivityResultContracts.OpenDocumentTree()
                                ) { tree ->
                                    if (tree != null) {
                                        // Persist the grant before recording it: a URI we cannot
                                        // reopen is not a connected folder.
                                        val persisted = runCatching {
                                            context.contentResolver.takePersistableUriPermission(
                                                tree,
                                                Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                            )
                                        }
                                            .isSuccess
                                        if (persisted) {
                                            scope.launch {
                                                val current =
                                                    app.graph.settingsStore.read(
                                                        SettingKeys.LibraryConnectedFolders
                                                    )
                                                app.graph.settingsStore.set(
                                                    SettingKeys.LibraryConnectedFolders,
                                                    (current + tree.toString())
                                                        .distinct()
                                                        .toImmutableList(),
                                                )
                                            }
                                        }
                                    }
                                }
                            val libraryActions =
                                remember(backStack, folderPicker, app, context) {
                                    SettingsLibraryActions(
                                        managePhotoAccess = { openAppSettings(context) },
                                        openTrash = { backStack.add(RecentlyDeletedRoute) },
                                        connectFolder = { folderPicker.launch(null) },
                                        openRecovery = { backStack.add(SourcesRoute) },
                                        refreshPhotoAccess = {
                                            app.graph.librarySync.refreshAccess()
                                        },
                                    )
                                }
                            SettingsScreen(
                                route = route,
                                onBack = back,
                                library = libraryActions,
                            )
                        }
                        entry<DiagnosticsRoute> { DiagnosticsScreen(onBack = back) }
                    },
            )
            NavDisplay(
                entries = decoratedEntries.takeLast(activeKeys.size),
                modifier = Modifier.semantics { testTagsAsResourceId = true },
                onBack = back,
                sceneStrategies = listOf(remember { ViewerSceneStrategy() }),
                sizeTransform = null,
                transitionSpec = navTransitions.forward,
                popTransitionSpec = navTransitions.back,
                predictivePopTransitionSpec = navTransitions.predictive,
            )
            if (rail && (root is AllRoute || root is FoldersRoute || root is ExploreRoute)) {
                LumaRootDock(
                    selectedIndex =
                        when (root) {
                            is FoldersRoute -> 1
                            is ExploreRoute -> 2
                            else -> 0
                        },
                    onSelect = selectRoot,
                    onSearch = openSearch,
                    orientation = LumaDockOrientation.Vertical,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
            }
            // Welcome covers root chrome too, including the wide-layout rail.
            if (root == AllRoute)
                FirstRunOverlay(firstGrid, hang, openSearch, receiveRing) {
                    backStack.add(PrivacyRoute)
                }
            // The first-use Locked setup sits above every surface that can start a move. It owns
            // the pending move, so cancelling leaves the photo exactly where it was.
            pendingVaultMove?.let { move ->
                VaultSetupSheet(
                    onCancel = { pendingVaultMove = null },
                    onComplete = { method ->
                        val pending = pendingVaultMove
                        pendingVaultMove = null
                        scope.launch {
                            vaultSetup.complete(method)
                            pending?.invoke()
                        }
                    },
                )
            }
        }
    }
}

/**
 * Signed share of the scene width the receding page moves toward the start: a parallax, never a
 * second full-width slide.
 */
private const val NAV_PARALLAX = 0.25f

/** How one navigation step moves its two scenes, as signed shares of the scene width. */
internal data class NavPageMotion(
    /** Signed offset the entering scene starts at, as a share of its width. */
    val enterFraction: Float,
    /** Signed offset the leaving scene ends at, as a share of its width. */
    val exitFraction: Float,
    val enterFades: Boolean,
    val exitFades: Boolean,
) {
    val travels: Boolean
        get() = enterFraction != 0f || exitFraction != 0f
}

/**
 * The forward/back contract as pure data, shared by the Compose specs and the navigation tests.
 *
 * A push sends the new destination in from the logical end (right in LTR, left in RTL) at a full
 * width, while the old one recedes a quarter width toward the start and fades. Back is the exact
 * reverse: the popped destination leaves toward the end and the previous one returns from the
 * start. [rtl] only mirrors the axis, never the semantics. [reduced] removes all travel and leaves
 * a short cross-fade (motion.md section 6).
 */
internal fun navPageMotion(back: Boolean, rtl: Boolean, reduced: Boolean): NavPageMotion {
    if (reduced) return NavPageMotion(0f, 0f, enterFades = true, exitFades = true)
    val end = if (rtl) -1f else 1f
    return if (back) {
        NavPageMotion(
            enterFraction = -end * NAV_PARALLAX,
            exitFraction = end,
            enterFades = false,
            exitFades = false,
        )
    } else {
        NavPageMotion(
            enterFraction = end,
            exitFraction = -end * NAV_PARALLAX,
            enterFades = false,
            exitFades = true,
        )
    }
}

/**
 * The specs handed to [NavDisplay]. Built once per layout direction / reduced-motion change and
 * kept stable, so AnimatedContent never restarts a running transition when `:app` recomposes.
 *
 * Travel uses [LumaSprings.glide] (critically damped, about 300ms): a full-screen page is the
 * heaviest thing the app moves, so it gets the softest spring. AnimatedContent retargets these
 * animations from their current value and velocity, which is what makes a Back during a forward
 * push continue instead of snapping.
 *
 * Overlay scenes own their open/close and predictive back. The host adds no transition: even a
 * parent fade would delay the first visible flight and fade the grid beneath its landing.
 * `sizeTransform` stays null everywhere: animating the container size is a scale-to-centre.
 */
internal class LumaNavTransitions(rtl: Boolean, reduced: Boolean) {
    private val travel: FiniteAnimationSpec<IntOffset> =
        if (reduced) snap() else LumaSprings.glide()
    // The receding page fades over the same spring as its travel, so it is out of focus exactly
    // when the incoming page has covered it (a shorter tween would expose bare canvas).
    private val fade: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED, easing = LumaEasing.Standard)
        else LumaSprings.glide()

    private val forwardMotion = navPageMotion(back = false, rtl = rtl, reduced = reduced)
    private val backMotion = navPageMotion(back = true, rtl = rtl, reduced = reduced)

    internal val overlay =
        ContentTransform(EnterTransition.None, ExitTransition.None, sizeTransform = null)

    val forward: AnimatedContentTransitionScope<Scene<NavKey>>.() -> ContentTransform = {
        if (crossesOverlay() || switchesRoot()) overlay else forwardMotion.toContentTransform(travel, fade)
    }

    val back: AnimatedContentTransitionScope<Scene<NavKey>>.() -> ContentTransform = {
        if (crossesOverlay() || switchesRoot()) overlay else backMotion.toContentTransform(travel, fade)
    }

    /**
     * Previewing a back gesture uses the committed back transform, so cancel and commit are
     * continuous. The swipe edge is ignored on purpose: the preview must move the same way the
     * commit does. (The default spec scales the scene to 0.7, the centre shrink being removed.)
     */
    val predictive: AnimatedContentTransitionScope<Scene<NavKey>>.(Int) -> ContentTransform = { _ ->
        if (crossesOverlay() || switchesRoot()) overlay else backMotion.toContentTransform(travel, fade)
    }
}

private fun AnimatedContentTransitionScope<*>.crossesOverlay(): Boolean =
    ownsOverlayTransition(initialState as Scene<*>, targetState as Scene<*>)

private fun NavPageMotion.toContentTransform(
    travel: FiniteAnimationSpec<IntOffset>,
    fade: FiniteAnimationSpec<Float>,
): ContentTransform {
    val enterSlide =
        if (travels) slideInHorizontally(animationSpec = travel) { (it * enterFraction).toInt() }
        else EnterTransition.None
    val exitSlide =
        if (travels) slideOutHorizontally(animationSpec = travel) { (it * exitFraction).toInt() }
        else ExitTransition.None
    return ContentTransform(
        targetContentEnter = if (enterFades) enterSlide + fadeIn(fade) else enterSlide,
        initialContentExit = if (exitFades) exitSlide + fadeOut(fade) else exitSlide,
        sizeTransform = null,
    )
}

// Root tabs exchange content in place; only the shared dock indicator travels. Child navigation
// retains the ordinary push/back transition and viewers retain their own photo flight.
internal const val ROOT_PAGE = "luma.root.page"
private fun AnimatedContentTransitionScope<*>.switchesRoot(): Boolean =
    (initialState as Scene<*>).entries.lastOrNull()?.metadata?.get(ROOT_PAGE) == true &&
        (targetState as Scene<*>).entries.lastOrNull()?.metadata?.get(ROOT_PAGE) == true

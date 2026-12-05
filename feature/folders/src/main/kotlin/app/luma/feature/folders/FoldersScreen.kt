package app.luma.feature.folders

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import app.luma.designsystem.foundation.stationaryPageHeader
import androidx.compose.runtime.Composable

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.data.LibraryStatus
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.model.CollectionId
import app.luma.core.model.FolderId
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaAccessLevel
import app.luma.core.model.MediaCollection
import app.luma.core.model.MediaId
import app.luma.core.model.ViewerOrigin
import app.luma.designsystem.component.FrameShape
import app.luma.designsystem.component.LumaAddTile
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaFolderCard
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaRootBar
import app.luma.designsystem.component.LumaRootInsets
import app.luma.designsystem.component.LumaRootScaffold
import app.luma.designsystem.component.LumaUnderlineTabs
import app.luma.designsystem.component.LumaSettingsAction
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStateMaterial
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaStatusLead
import app.luma.designsystem.component.LumaStatusLine
import app.luma.designsystem.component.LumaStatusLineDefaults
import app.luma.designsystem.component.RootPaging
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.text.NumberFormat
import kotlin.math.roundToInt

/**
 * Folders root (mock 04): the physical folder grid with a Folders / Collections switch.
 *
 * Opens from cached catalog rows only (counts, covers, preferences): never a storage walk. At
 * Expanded width (and not short) it becomes list-detail (docs/design/adaptive-layouts.md section 5)
 * and [onOpenFolder] is not called: the detail pane shows the folder instead.
 *
 * Navigation out is a callback; `:app` owns the back stack.
 *
 * @param dock the root dock, supplied by `:app`. Not drawn at Expanded width, where `:app` shows
 *   the rail instead.
 * @param detailViewModel supplies the detail pane's ViewModel; only invoked at Expanded width.
 * @param splitAt list-pane width in list-detail. `:app` passes `hinge x - rail` on a foldable with
 *   a vertical hinge so nothing straddles the fold; null uses 320dp.
 * @param initialScope the route's one-shot local-scope intent (Explore opens Collections). It seeds
 *   the first composition only; Back, rotation and process recreation restore the user's own tab.
 * @param onScopeChange reports the user's tab choice so `:app` can reopen this root on it later.
 */
@Composable
public fun FoldersScreen(
    onOpenFolder: (FolderId) -> Unit,
    modifier: Modifier = Modifier,
    dock: @Composable () -> Unit = {},
    onOpenCollection: (CollectionId) -> Unit = {},
    onOpenRecentlyDeleted: () -> Unit = {},
    onOpenSources: () -> Unit = {},
    onOpenMedia: (MediaId) -> Unit = {},
    /**
     * The in-place folder/collection grid at Expanded width: its viewer must page in that grid's
     * order. Null falls back to [onOpenMedia] (single, for hosts without a viewer).
     */
    onOpenMediaWithOrigin: ((MediaId, ViewerOrigin) -> Unit)? = null,
    splitAt: Dp? = null,
    viewModel: FoldersViewModel = metroViewModel(),
    detailViewModel: @Composable () -> FolderDetailViewModel = { metroViewModel() },
    onOpenAppSettings: (() -> Unit)? = null,
    initialScope: FoldersScope = FoldersScope.Folders,
    onScopeChange: (FoldersScope) -> Unit = {},
    /** A tap on the active Folders tab: animate the visible tab's list to the top. */
    reselectToken: Long = 0L,
    onReselectHandled: () -> Unit = {},
    /** The host's All / Folders / Explore swipe; null on non-root hosts. */
    paging: RootPaging? = null,
) {
    val vm = viewModel
    val state by vm.state.collectAsStateWithLifecycle()
    val library by vm.library.collectAsStateWithLifecycle()
    val snackbar = remember { LumaSnackbarHostState() }
    CollectMessages(vm, snackbar)
    LifecycleResumeEffect(vm) {
        vm.refreshAccess()
        onPauseOrDispose {}
    }

    val config = LocalConfiguration.current
    val expanded = config.screenWidthDp >= EXPANDED_WIDTH_DP && config.screenHeightDp >= 480

    // Seeded once from the route intent; the state then owns it, so recomposition and restoration
    // never re-apply the initial scope over the user's later choice.
    var tab by rememberSaveable { mutableIntStateOf(initialScope.tabIndex) }
    val selected = rememberSaveable { mutableLongStateOf(0L) }
    val overlays = remember { FolderOverlays() }
    // One scroll state per tab, hoisted so reselect can animate the visible one and so switching
    // Folders ⇄ Collections never lands at the other tab's row. Both are saveable.
    val foldersGrid = rememberLazyGridState()
    val collectionsGrid = rememberLazyGridState()
    val activeGrid = if (tab == 0) foldersGrid else collectionsGrid
    val overlaysOpen = overlays.anyVisible()
    LaunchedEffect(reselectToken) {
        if (reselectToken == 0L) return@LaunchedEffect
        if (!overlaysOpen) activeGrid.animateScrollToItem(0)
        onReselectHandled()
    }
    val currentOnScopeChange by rememberUpdatedState(onScopeChange)
    val onTab: (Int) -> Unit = remember {
        { index ->
            if (index != tab) {
                tab = index
                currentOnScopeChange(FoldersScope.ofTab(index))
            }
        }
    }

    val currentOpenFolder by rememberUpdatedState(onOpenFolder)
    val currentOpenCollection by rememberUpdatedState(onOpenCollection)
    val actions =
        remember(vm, expanded, selected, overlays) {
            FolderGridActions(
                onOpen = { id ->
                    if (expanded) selected.longValue = id else currentOpenFolder(FolderId(id))
                },
                onOverflow = { overlays.actionsId = it },
                onTogglePin = { id ->
                    val pinned = vm.state.value.find(id)?.pinned ?: false
                    vm.setPinned(id, !pinned)
                },
                onOpenCollection = { id ->
                    if (expanded) selected.longValue = -id
                    else currentOpenCollection(CollectionId(id))
                },
                onCollectionOverflow = { overlays.collectionActionsId = it },
                onRetry = vm::retryCatalog,
            )
        }

    val context = LocalContext.current
    val openSettings =
        remember(context) {
            {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }

    // One central scaffold owns the dock, its content clearance and every window inset. The header
    // is a Column sibling above the grid, so it can never sit over the first row.
    LumaRootScaffold(
        modifier = modifier,
        dock = dock,
        dockVisible = !expanded,
        snackbar = snackbar,
        // A sheet/dialog owns the surface; list-detail has two panes, so the gesture stays off
        // there.
        swipe = paging?.swipe(!expanded && !overlaysOpen, activeGrid.isScrollInProgress),
        // A genuine scope change animates the body, while title and tabs stay at rest.
        arrivalKey = tab,
        overlays = {
            FoldersOverlays(
                state = state,
                overlays = overlays,
                vm = vm,
                onOpenSources = onOpenSources,
            )
        },
    ) { insets ->
        val bottomInset = if (expanded) insets.navigationBar + 24.dp else insets.contentBottom
        if (expanded) {
            FoldersListDetail(
                state = state,
                library = library,
                pipeline = vm.thumbnails,
                tab = tab,
                onTab = onTab,
                selected = selected,
                actions = actions,
                overlays = overlays,
                splitAt = splitAt ?: LIST_PANE_WIDTH,
                bottomInset = bottomInset,
                onOpenRecentlyDeleted = onOpenRecentlyDeleted,
                onOpenSources = onOpenSources,
                onOpenMedia = onOpenMedia,
                onOpenMediaWithOrigin = onOpenMediaWithOrigin,
                onOpenSettings = openSettings,
                onOpenAppSettings = onOpenAppSettings,
                detailViewModel = detailViewModel,
            )
        } else {
            FoldersGrid(
                state = state,
                library = library,
                pipeline = vm.thumbnails,
                tab = tab,
                onTab = onTab,
                actions = actions,
                overlays = overlays,
                insets = insets,
                bottomInset = bottomInset,
                foldersGrid = foldersGrid,
                collectionsGrid = collectionsGrid,
                onOpenRecentlyDeleted = onOpenRecentlyDeleted,
                onOpenSettings = openSettings,
                onOpenAppSettings = onOpenAppSettings,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

internal const val EXPANDED_WIDTH_DP = 840
internal val LIST_PANE_WIDTH: Dp = 320.dp

/** What the grid cards and rows call. One instance per screen, so cards never get new lambdas. */
@Stable
internal class FolderGridActions(
    val onOpen: (Long) -> Unit,
    val onOverflow: (Long) -> Unit,
    val onTogglePin: (Long) -> Unit,
    val onOpenCollection: (Long) -> Unit,
    val onCollectionOverflow: (Long) -> Unit,
    val onRetry: () -> Unit = {},
)

/** Which sheet or dialog is up. Plain state; each field is read by the one overlay it drives. */
@Stable
internal class FolderOverlays {
    var actionsId: Long by mutableLongStateOf(0L)
    var renameId: Long by mutableLongStateOf(0L)
    var inspectId: Long by mutableLongStateOf(0L)
    var collectionActionsId: Long by mutableLongStateOf(0L)
    var deleteCollectionId: Long by mutableLongStateOf(0L)
    var showMore: Boolean by mutableStateOf(false)
    var showExcluded: Boolean by mutableStateOf(false)
    var showNewCollection: Boolean by mutableStateOf(false)
    var showNoMedia: Boolean by mutableStateOf(false)

    /** A sheet or dialog owns the surface: root reselect and swipe must not move the list. */
    fun anyVisible(): Boolean =
        actionsId != 0L ||
            renameId != 0L ||
            inspectId != 0L ||
            collectionActionsId != 0L ||
            deleteCollectionId != 0L ||
            showMore ||
            showExcluded ||
            showNewCollection ||
            showNoMedia
}

private const val T_SECTION = 2
private const val T_FOLDER = 3
private const val T_NOTICE = 4
private const val T_STATE = 5
private const val T_COLLECTION = 6
private const val T_ADD = 7

private const val K_NOTICE = -3L
private const val K_PINNED = -4L
private const val K_DEVICE = -5L
private const val K_STATE = -6L
private const val K_ADD = -7L
private const val K_PARTIAL = -8L
private const val K_INTRO = -9L
private const val COLLECTION_KEY_BASE = -(1L shl 40)

private val FolderKey: (FolderSummary) -> Any = { it.idValue }
private val CollectionKey: (MediaCollection) -> Any = { COLLECTION_KEY_BASE - it.id.value }
private val FolderType: (FolderSummary) -> Any? = { T_FOLDER }
private val CollectionType: (MediaCollection) -> Any? = { T_COLLECTION }
private val FullSpan:
    androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan =
    {
        GridItemSpan(maxLineSpan)
    }

@Composable
private fun FoldersGrid(
    state: FoldersUiState,
    library: LibraryStatus,
    pipeline: ThumbnailPipeline,
    tab: Int,
    onTab: (Int) -> Unit,
    actions: FolderGridActions,
    overlays: FolderOverlays,
    insets: LumaRootInsets,
    bottomInset: Dp,
    foldersGrid: LazyGridState,
    collectionsGrid: LazyGridState,
    onOpenRecentlyDeleted: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAppSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val spec = LumaTheme.layout.coverGrid
    var gridWidth by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val coverPx =
        remember(gridWidth, density) {
            with(density) {
                if (gridWidth == 0) 0
                else
                    ((gridWidth - 2 * spec.outerInset.toPx() - spec.gutter.toPx()) / spec.columns)
                        .roundToInt()
            }
        }
    val grid = ctxOf(pipeline, coverPx, actions)
    val padding =
        remember(spec, insets, bottomInset) {
            PaddingValues(
                start = spec.outerInset + insets.start,
                end = spec.outerInset + insets.end,
                top = 16.dp,
                bottom = bottomInset,
            )
        }
    // One scroll state per tab, hoisted by FoldersScreen so reselect can animate the visible one.
    val lazy = if (tab == 0) foldersGrid else collectionsGrid
    // The scroll label names the folder under the thumb. The list mirrors foldersTab's item order,
    // including its full-span notices; nulls are those items. Collections keep the quiet thumb
    // because a collection card's name is the card itself, not a section.
    val scrollLabels =
        remember(tab, state, library.access) {
            if (tab == 0) folderScrollLabels(state, library) else emptyList()
        }
    Column(modifier) {
        FoldersHeader(
            visibleCount = state.visibleCount,
            trashCount = state.trashCount,
            onOpenRecentlyDeleted = onOpenRecentlyDeleted,
            onMore = { overlays.showMore = true },
            onOpenAppSettings = onOpenAppSettings,
        )
        ScopeSwitch(tab, onTab, Modifier.padding(horizontal = spec.outerInset))
        // One focus arrival per tab: the incoming list starts just out of focus and settles on the
        // shared lens entrance, exactly like All and Explore. Only draw-phase reads, and only the
        // paint this switch was going to do anyway - the segment thumb is the travel.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(spec.columns),
                state = lazy,
                modifier =
                    Modifier.fillMaxSize()
                        .lumaScrollIndicator(
                            state = lazy,
                            insetEnd = padding.calculateBottomPadding().coerceAtLeast(12.dp),
                            labelAt = { index -> scrollLabels.getOrNull(index) },
                        )
                        .onSizeChanged { gridWidth = it.width },
                contentPadding = padding,
                horizontalArrangement = Arrangement.spacedBy(spec.gutter),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                if (tab == 0) {
                    foldersTab(state, library, grid, overlays, onOpenSettings)
                } else {
                    collectionsTab(state, grid, overlays)
                }
            }
        }
    }
}

@Stable
internal class GridContext(
    val pipeline: ThumbnailPipeline,
    val coverPx: Int,
    val actions: FolderGridActions,
)

@Composable
internal fun ctxOf(
    pipeline: ThumbnailPipeline,
    coverPx: Int,
    actions: FolderGridActions,
): GridContext = remember(pipeline, coverPx, actions) { GridContext(pipeline, coverPx, actions) }

@Composable
internal fun FoldersHeader(
    visibleCount: Int,
    trashCount: Int,
    onOpenRecentlyDeleted: () -> Unit,
    onMore: () -> Unit,
    onOpenAppSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val subtitle =
        if (visibleCount == 0) null
        else
            pluralStringResource(
                R.plurals.folders_count,
                visibleCount,
                NumberFormat.getInstance().format(visibleCount),
            )
    val trashLabel =
        if (trashCount == 0) stringResource(R.string.folders_recently_deleted)
        else
            pluralStringResource(
                R.plurals.folders_recently_deleted_count,
                trashCount,
                NumberFormat.getInstance().format(trashCount),
            )
    LumaRootBar(
        leading = subtitle,
        modifier = modifier,
        actions = {
            onOpenAppSettings?.let { LumaSettingsAction(it) }
            LumaIconButton(LumaIcons.Trash, trashLabel, onClick = onOpenRecentlyDeleted)
            LumaIconButton(
                LumaIcons.MoreVert,
                stringResource(R.string.folders_more),
                onClick = onMore,
            )
        },
    )
}

@Composable
internal fun ScopeSwitch(tab: Int, onTab: (Int) -> Unit, modifier: Modifier = Modifier) {
    val folders = stringResource(R.string.folders_tab_folders)
    val collections = stringResource(R.string.folders_tab_collections)
    val labels = remember(folders, collections) { listOf(folders, collections) }
    LumaUnderlineTabs(
        labels = labels,
        selectedIndex = tab,
        onSelect = onTab,
        modifier = modifier.stationaryPageHeader().fillMaxWidth().padding(top = 4.dp, bottom = 4.dp),
    )
}

// Folders tab ---------------------------------------------------------------------------------

/**
 * The scroll label list for the Folders grid: one entry per lazy item in exactly the order
 * [foldersTab] composes them. Full-span notices and section titles carry null; folder cards carry
 * the name the card shows. Kept beside the DSL so a new item in one must be mirrored in the other.
 */
private fun folderScrollLabels(
    state: FoldersUiState,
    library: LibraryStatus,
): List<String?> {
    if (!state.loaded || state.visibleCount == 0) return emptyList()
    val detached = maxOf(library.unavailableSources, if (state.unavailableCount > 0) 1 else 0)
    val out = ArrayList<String?>(state.visibleCount + 5)
    if (detached > 0) out += null
    if (state.pinned.isNotEmpty()) {
        out += null
        state.pinned.forEach { out += it.scrollLabel() }
        if (state.folders.isNotEmpty()) out += null
    }
    state.folders.forEach { out += it.scrollLabel() }
    if (library.access == MediaAccessLevel.Partial) out += null
    return out
}

private fun FolderSummary.scrollLabel(): String =
    customLabel?.takeIf { it.isNotBlank() } ?: folder.displayName

private fun LazyGridScope.foldersTab(
    state: FoldersUiState,
    library: LibraryStatus,
    grid: GridContext,
    overlays: FolderOverlays,
    onOpenSettings: () -> Unit,
) {
    if (state.foldersFailed) {
        item(key = "folders-query-failure", span = FullSpan, contentType = T_STATE) {
            FolderCatalogFailure(grid.actions.onRetry)
        }
        if (!state.loaded) return
    }
    if (!state.loaded) {
        item(key = K_STATE, span = FullSpan, contentType = T_STATE) {
            LumaSkeletonGrid(columns = 2, rows = 3, withLabels = true)
        }
        return
    }
    if (state.visibleCount == 0) {
        item(key = K_STATE, span = FullSpan, contentType = T_STATE) {
            EmptyFolders(state, library, overlays, onOpenSettings)
        }
        return
    }

    val detached = maxOf(library.unavailableSources, if (state.unavailableCount > 0) 1 else 0)
    if (detached > 0) {
        item(key = K_NOTICE, span = FullSpan, contentType = T_NOTICE) {
            UnavailableNotice(state.unavailableCount)
        }
    }
    if (state.pinned.isNotEmpty()) {
        item(key = K_PINNED, span = FullSpan, contentType = T_SECTION) {
            SectionTitle(stringResource(R.string.folders_section_pinned))
        }
        items(state.pinned, key = FolderKey, contentType = FolderType) { s ->
            FolderCardItem(s, s.idValue in state.ambiguousIds, grid)
        }
        if (state.folders.isNotEmpty()) {
            item(key = K_DEVICE, span = FullSpan, contentType = T_SECTION) {
                SectionTitle(stringResource(R.string.folders_section_device))
            }
        }
    }
    items(state.folders, key = FolderKey, contentType = FolderType) { s ->
        FolderCardItem(s, s.idValue in state.ambiguousIds, grid)
    }
    if (library.access == MediaAccessLevel.Partial) {
        item(key = K_PARTIAL, span = FullSpan, contentType = T_NOTICE) {
            PartialAccessNote(onOpenSettings)
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    LumaText(
        text,
        style = LumaTheme.typography.section,
        modifier = Modifier.padding(top = 8.dp, start = 4.dp),
        maxLines = 1,
    )
}

/**
 * Test probe: counts card compositions so tests can assert recomposition scope. One static null
 * check per composition in production.
 */
internal object FolderProbe {
    @JvmField var onCardComposed: ((folderId: Long) -> Unit)? = null
}

@Composable
private fun FolderCardItem(summary: FolderSummary, ambiguous: Boolean, grid: GridContext) {
    val id = summary.idValue
    FolderProbe.onCardComposed?.invoke(id)
    val cover = summary.folder.cover
    val painter = rememberCoverPainter(cover)
    val caption = rememberCaption(summary, ambiguous, rememberCaptionBudget())
    val unavailable = rememberUnavailableText(summary)
    val actions = grid.actions
    val onClick = remember(id, actions) { { actions.onOpen(id) } }
    val onOverflow = remember(id, actions) { { actions.onOverflow(id) } }
    val onPin = remember(id, actions) { { actions.onTogglePin(id) } }
    LumaFolderCard(
        name = summary.label,
        caption = caption,
        cover = painter,
        onClick = onClick,
        onOverflow = onOverflow,
        modifier = Modifier.coverThumbnail(grid.pipeline, painter, cover, grid.coverPx),
        pinned = summary.pinned,
        onTogglePin = onPin,
        unavailableText = unavailable,
        coverLoading = cover != null && !painter.hasImage && painter.failure == null,
    )
}

@Composable
internal fun rememberCaptionBudget(): Int {
    val fontScale = LocalDensity.current.fontScale
    return remember(fontScale) { folderCaptionBudget(fontScale) }
}

@Composable
internal fun rememberCaption(s: FolderSummary, ambiguous: Boolean, budget: Int): String {
    val res = LocalContext.current.resources
    return remember(
        res,
        s.folder.itemCount,
        s.sourceLabel,
        s.parentLabel,
        s.hiddenByNoMedia,
        ambiguous,
        budget,
    ) {
        folderCaption(res, s, ambiguous, budget)
    }
}

internal fun folderCaption(
    res: android.content.res.Resources,
    s: FolderSummary,
    ambiguous: Boolean,
    budget: Int = FOLDER_CAPTION_BUDGET,
): String {
    val count = s.folder.itemCount
    val number = NumberFormat.getInstance().format(count)
    val countText =
        if (count == 0) res.getString(R.string.folders_caption_empty)
        else res.getQuantityString(R.plurals.folders_item_count, count, number)
    return fitCaption(
        count = countText,
        compactCount = if (count == 0) null else number,
        source = compactSourceLabel(s.sourceLabel),
        parent = if (ambiguous) s.parentLabel else null,
        nomedia = if (s.hiddenByNoMedia) res.getString(R.string.folders_caption_nomedia) else null,
        budget = budget,
    )
}

@Composable
internal fun rememberUnavailableText(s: FolderSummary): String? {
    val res = LocalContext.current.resources
    return remember(res, s.available, s.lastSeenMillis) {
        if (s.available) null
        else {
            val seen = s.lastSeenMillis
            if (seen == null) res.getString(R.string.folders_unavailable)
            else
                res.getString(
                    R.string.folders_unavailable_since,
                    DateUtils.getRelativeTimeSpanString(
                        seen,
                        System.currentTimeMillis(),
                        DateUtils.MINUTE_IN_MILLIS,
                    ),
                )
        }
    }
}

@Composable
internal fun UnavailableNotice(count: Int) {
    val colors = LumaTheme.colors
    val emphasis = remember(colors) { LumaStatusLineDefaults.emphasis(colors) }
    val head = stringResource(R.string.folders_notice_source_removed)
    val tail =
        pluralStringResource(
            R.plurals.folders_notice_stay_listed,
            count.coerceAtLeast(1),
            NumberFormat.getInstance().format(count.coerceAtLeast(1)),
        )
    val text: AnnotatedString =
        remember(head, tail, emphasis) {
            buildAnnotatedString {
                withStyle(emphasis) { append(head) }
                append(" · ")
                append(tail)
            }
        }
    val lead = remember { LumaStatusLead.Glyph(LumaIcons.CloudOff) }
    LumaStatusLine(text = text, lead = lead, modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun PartialAccessNote(onManage: () -> Unit) {
    LumaStatusLine(
        text = AnnotatedString(stringResource(R.string.folders_notice_partial)),
        lead = remember { LumaStatusLead.Glyph(LumaIcons.Image) },
        modifier = Modifier.fillMaxWidth(),
        action = {
            LumaLinkButton(
                text = stringResource(R.string.folders_manage_access),
                onClick = onManage,
            )
        },
    )
}

/** The highest-priority empty state wins (docs/design/empty-edge-states.md section 6). */
@Composable
internal fun EmptyFolders(
    state: FoldersUiState,
    library: LibraryStatus,
    overlays: FolderOverlays,
    onOpenSettings: () -> Unit,
) {
    val frames = remember {
        LumaStateMaterial.Frames(cells = 4, columns = 2, shape = FrameShape.Cover)
    }
    val modifier = Modifier.fillMaxWidth().padding(top = 24.dp)
    when {
        library.access == MediaAccessLevel.None ->
            LumaStatePanel(
                kind = LumaStateKind.Unavailable,
                title = stringResource(R.string.folders_empty_access_title),
                body = stringResource(R.string.folders_empty_access_body),
                modifier = modifier,
                action = {
                    LumaButton(
                        text = stringResource(R.string.folders_open_settings),
                        onClick = onOpenSettings,
                    )
                },
            )
        state.excluded.isNotEmpty() ->
            LumaStatePanel(
                kind = LumaStateKind.Empty,
                title = stringResource(R.string.folders_empty_all_excluded_title),
                body = stringResource(R.string.folders_empty_all_excluded_body),
                modifier = modifier,
                material = frames,
                action = {
                    LumaButton(
                        text = stringResource(R.string.folders_show_excluded),
                        onClick = { overlays.showExcluded = true },
                    )
                },
            )
        library.syncing || !library.discoveryComplete ->
            LumaStatePanel(
                kind = LumaStateKind.Partial,
                title = stringResource(R.string.folders_empty_finding_title),
                body = stringResource(R.string.folders_empty_finding_body),
                modifier = modifier,
                material = frames,
            )
        else ->
            LumaStatePanel(
                kind = LumaStateKind.Empty,
                title = stringResource(R.string.folders_empty_title),
                body = stringResource(R.string.folders_empty_body),
                modifier = modifier,
                material = frames,
            )
    }
}

// Collections tab -----------------------------------------------------------------------------

private fun LazyGridScope.collectionsTab(
    state: FoldersUiState,
    grid: GridContext,
    overlays: FolderOverlays,
) {
    item(key = K_INTRO, span = FullSpan, contentType = T_NOTICE) {
        LumaText(
            stringResource(R.string.folders_collections_intro),
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
    if (state.collectionsFailed) {
        item(key = "collections-query-failure", span = FullSpan, contentType = T_STATE) {
            FolderCatalogFailure(grid.actions.onRetry)
        }
        if (!state.collectionsLoaded) return
    }
    if (!state.collectionsLoaded) {
        item(key = K_STATE, span = FullSpan, contentType = T_STATE) {
            LumaSkeletonGrid(columns = 2, rows = 3, withLabels = true)
        }
        return
    }
    if (state.collections.isEmpty()) {
        item(key = K_STATE, span = FullSpan, contentType = T_STATE) {
            LumaStatePanel(
                kind = LumaStateKind.Empty,
                title = stringResource(R.string.folders_collections_empty_title),
                body = stringResource(R.string.folders_collections_empty_body),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                action = {
                    LumaButton(
                        text = stringResource(R.string.folders_new_collection),
                        onClick = { overlays.showNewCollection = true },
                    )
                },
            )
        }
        return
    }
    items(state.collections, key = CollectionKey, contentType = CollectionType) { c ->
        CollectionCardItem(c, grid)
    }
    item(key = K_ADD, contentType = T_ADD) {
        LumaAddTile(
            label = stringResource(R.string.folders_new_collection),
            onClick = { overlays.showNewCollection = true },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** A catalog failure is terminal until retry; it must never look like an endless skeleton. */
@Composable
internal fun FolderCatalogFailure(onRetry: () -> Unit) {
    LumaStatePanel(
        kind = LumaStateKind.Error,
        title = stringResource(R.string.folders_catalog_failed_title),
        body = stringResource(R.string.folders_catalog_failed_body),
        modifier = Modifier.fillMaxWidth(),
        action = {
            LumaButton(text = stringResource(R.string.folders_catalog_retry), onClick = onRetry)
        },
    )
}

@Composable
private fun CollectionCardItem(c: MediaCollection, grid: GridContext) {
    val id = c.id.value
    val cover = c.cover
    val painter = rememberCoverPainter(cover)
    val res = LocalContext.current.resources
    val caption =
        remember(res, c.itemCount, c.kind) {
            res.getQuantityString(
                R.plurals.folders_item_count,
                c.itemCount,
                NumberFormat.getInstance().format(c.itemCount),
            ) + " · " + res.getString(R.string.folders_collection_caption)
        }
    val actions = grid.actions
    val onClick = remember(id, actions) { { actions.onOpenCollection(id) } }
    val onOverflow = remember(id, actions) { { actions.onCollectionOverflow(id) } }
    LumaFolderCard(
        name = c.name,
        caption = caption,
        cover = painter,
        onClick = onClick,
        onOverflow = onOverflow,
        modifier = Modifier.coverThumbnail(grid.pipeline, painter, cover, grid.coverPx),
        pinned = c.pinned,
        onTogglePin = onOverflow,
        coverLoading = cover != null && !painter.hasImage && painter.failure == null,
    )
}

// Overlays ------------------------------------------------------------------------------------

@Composable
private fun FoldersOverlays(
    state: FoldersUiState,
    overlays: FolderOverlays,
    vm: FoldersViewModel,
    onOpenSources: () -> Unit,
) {
    val actionsTarget = state.find(overlays.actionsId)
    FolderActionsSheet(
        visible = overlays.actionsId != 0L,
        folder = actionsTarget,
        onDismiss = { overlays.actionsId = 0L },
        onTogglePin = {
            vm.setPinned(it.idValue, !it.pinned)
            overlays.actionsId = 0L
        },
        onRename = {
            overlays.actionsId = 0L
            overlays.renameId = it.idValue
        },
        onExclude = {
            vm.exclude(it.idValue, it.label)
            overlays.actionsId = 0L
        },
        onInspect = {
            overlays.actionsId = 0L
            overlays.inspectId = it.idValue
        },
    )
    FoldersMoreSheet(
        visible = overlays.showMore,
        excludedCount = state.excluded.size,
        onDismiss = { overlays.showMore = false },
        onSources = {
            overlays.showMore = false
            onOpenSources()
        },
        onExcluded = {
            overlays.showMore = false
            overlays.showExcluded = true
        },
    )
    ExcludedFoldersSheet(
        visible = overlays.showExcluded,
        folders = state.excluded,
        onShowAgain = { vm.include(it.idValue) },
        onDismiss = { overlays.showExcluded = false },
    )
    val collectionTarget =
        state.collections.firstOrNull { it.id.value == overlays.collectionActionsId }
    CollectionActionsSheet(
        visible = overlays.collectionActionsId != 0L,
        collection = collectionTarget,
        onDismiss = { overlays.collectionActionsId = 0L },
        onTogglePin = {
            vm.setCollectionPinned(it.id, !it.pinned)
            overlays.collectionActionsId = 0L
        },
        onDelete = {
            overlays.collectionActionsId = 0L
            overlays.deleteCollectionId = it.id.value
        },
    )
    state.find(overlays.renameId)?.let { target ->
        RenameFolderDialog(
            folder = target,
            onConfirm = {
                vm.setLabel(target.idValue, it)
                overlays.renameId = 0L
            },
            onDismiss = { overlays.renameId = 0L },
        )
    }
    state.find(overlays.inspectId)?.let { target ->
        InspectFolderDialog(target, onDismiss = { overlays.inspectId = 0L })
    }
    state.collections
        .firstOrNull { it.id.value == overlays.deleteCollectionId }
        ?.let { target ->
            LumaDialog(
                title = stringResource(R.string.folders_delete_collection_title, target.name),
                body = stringResource(R.string.folders_delete_collection_body),
                confirmLabel = stringResource(R.string.folders_delete_collection_confirm),
                onConfirm = {
                    vm.deleteCollection(target.id, target.name)
                    overlays.deleteCollectionId = 0L
                },
                onDismissRequest = { overlays.deleteCollectionId = 0L },
                destructive = true,
                dismissLabel = stringResource(R.string.folders_cancel),
            )
        }
    if (overlays.showNewCollection) {
        CreateCollectionDialog(
            onCreate = {
                vm.createCollection(it)
                overlays.showNewCollection = false
            },
            onDismiss = { overlays.showNewCollection = false },
        )
    }
    if (overlays.showNoMedia) NoMediaInfoDialog { overlays.showNoMedia = false }
}

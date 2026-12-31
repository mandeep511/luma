package app.luma.feature.folders

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.core.data.LibraryStatus
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.prefetchThumbnails
import app.luma.core.model.CollectionId
import app.luma.core.model.CoverImage
import app.luma.core.model.FolderId
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaCollection
import app.luma.core.model.MediaId
import app.luma.core.model.ViewerOrigin
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import java.text.NumberFormat

/**
 * Expanded width: list pane (default 320dp, or the hinge-snapped [splitAt]), a 1dp divider, then
 * the detail pane (docs/design/adaptive-layouts.md section 5). The first item is selected by
 * default.
 *
 * Selecting only swaps the detail slot (keyed on the id); the list never recomposes for it. The
 * selected-row highlight is a draw-phase read of [selected].
 *
 * [selected] encodes the selection in one long: > 0 is a folder id, < 0 is a collection id negated,
 * 0 means "the first row".
 */
@Composable
internal fun FoldersListDetail(
    state: FoldersUiState,
    library: LibraryStatus,
    pipeline: ThumbnailPipeline,
    tab: Int,
    onTab: (Int) -> Unit,
    selected: MutableLongState,
    actions: FolderGridActions,
    overlays: FolderOverlays,
    splitAt: Dp,
    bottomInset: Dp,
    onOpenRecentlyDeleted: () -> Unit,
    onOpenSources: () -> Unit,
    onOpenMedia: (MediaId) -> Unit,
    onOpenMediaWithOrigin: ((MediaId, ViewerOrigin) -> Unit)? = null,
    onOpenSettings: () -> Unit,
    detailViewModel: @Composable () -> FolderDetailViewModel,
    onOpenAppSettings: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val rowCoverPx = remember(density) { with(density) { 52.dp.roundToPx() } }
    val ctx = ctxOf(pipeline, rowCoverPx, actions)
    // Scroll is per folder/collection: switching the detail source and coming back keeps the row
    // you left. The map lives with this screen (process death resets list-detail scroll, as it does
    // for any plain LazyGridState).
    val grids = remember { mutableMapOf<Long, LazyGridState>() }
    val gridFor: (Long) -> LazyGridState = remember {
        { id -> grids.getOrPut(id) { LazyGridState() } }
    }
    // The list pane's scope switch changes the item set; the previous scope's id cannot stay the
    // detail source (it would show a folder while the Collections list is on screen).
    var lastTab by remember { mutableIntStateOf(tab) }
    LaunchedEffect(tab) {
        if (tab != lastTab) {
            lastTab = tab
            selected.longValue = 0L
        }
    }
    val firstId =
        if (tab == 0)
            state.pinned.firstOrNull()?.idValue ?: state.folders.firstOrNull()?.idValue ?: 0L
        else state.collections.firstOrNull()?.let { -it.id.value } ?: 0L

    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(splitAt).fillMaxHeight()) {
            FoldersHeader(
                visibleCount = state.visibleCount,
                trashCount = state.trashCount,
                onOpenRecentlyDeleted = onOpenRecentlyDeleted,
                onMore = { overlays.showMore = true },
                onOpenAppSettings = onOpenAppSettings,
            )
            ScopeSwitch(tab, onTab, Modifier.padding(horizontal = 16.dp))
            ListPane(
                state = state,
                library = library,
                tab = tab,
                firstId = firstId,
                selected = selected,
                ctx = ctx,
                overlays = overlays,
                bottomInset = bottomInset,
                onOpenSettings = onOpenSettings,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(LumaTheme.colors.divider))
        Box(Modifier.weight(1f).fillMaxHeight()) {
            DetailSlot(
                selected = selected,
                firstId = firstId,
                onOpenMedia = onOpenMedia,
                onOpenMediaWithOrigin = onOpenMediaWithOrigin,
                onOpenSources = onOpenSources,
                detailViewModel = detailViewModel,
                gridFor = gridFor,
            )
        }
    }
}

@Composable
private fun DetailSlot(
    selected: MutableLongState,
    firstId: Long,
    onOpenMedia: (MediaId) -> Unit,
    onOpenMediaWithOrigin: ((MediaId, ViewerOrigin) -> Unit)?,
    onOpenSources: () -> Unit,
    detailViewModel: @Composable () -> FolderDetailViewModel,
    gridFor: (Long) -> LazyGridState,
) {
    val raw = selected.longValue
    val id = if (raw == 0L) firstId else raw
    when {
        id > 0L ->
            key(id) {
                FolderDetailScreen(
                    folderId = FolderId(id),
                    onBack = null,
                    onOpenMedia = onOpenMedia,
                    onOpenSources = onOpenSources,
                    onOpenMediaWithSort =
                        onOpenMediaWithOrigin?.let { open ->
                            { media, sort -> open(media, ViewerOrigin.Folder(id, sort)) }
                        },
                    viewModel = detailViewModel(),
                    grid = gridFor(id),
                )
            }
        id < 0L ->
            key(id) {
                CollectionScreen(
                    collectionId = CollectionId(-id),
                    onBack = null,
                    onOpenMedia = onOpenMedia,
                    onOpenMediaWithSort =
                        onOpenMediaWithOrigin?.let { open ->
                            { media, sort -> open(media, ViewerOrigin.Collection(-id, sort)) }
                        },
                    viewModel = detailViewModel(),
                    grid = gridFor(id),
                )
            }
        else ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LumaText(
                    stringResource(R.string.folders_pick_one),
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
    }
}

@Composable
private fun ListPane(
    state: FoldersUiState,
    library: LibraryStatus,
    tab: Int,
    firstId: Long,
    selected: MutableLongState,
    ctx: GridContext,
    overlays: FolderOverlays,
    bottomInset: Dp,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val padding = remember(bottomInset) { PaddingValues(top = 8.dp, bottom = bottomInset) }
    val listState = rememberLazyListState()
    val collectionHeaders = if (state.collectionsFailed) 1 else 0
    LaunchedEffect(listState, tab, state, ctx.pipeline, ctx.coverPx) {
        if (ctx.coverPx <= 0) return@LaunchedEffect
        listState.prefetchThumbnails(ctx.pipeline) { index ->
            val cover = if (tab == 0) state.folderAt(index, sectionTitles = false)?.folder?.cover
                else state.collections.getOrNull(index - collectionHeaders)?.cover
            cover?.prefetchRequest(ctx.coverPx)
        }
    }
    LazyColumn(
        modifier.lumaScrollIndicator(
            state = listState,
            labelAt = { index ->
                if (tab == 0) state.folderAt(index, sectionTitles = false)?.label
                else state.collections.getOrNull(index - collectionHeaders)?.name
            },
            insetEnd = padding.calculateBottomPadding().coerceAtLeast(12.dp),
        ),
        state = listState,
        contentPadding = padding,
        verticalArrangement = Arrangement.Top,
    ) {
        val loaded = if (tab == 0) state.loaded else state.collectionsLoaded
        val failed = if (tab == 0) state.foldersFailed else state.collectionsFailed
        if (failed) {
            item(key = "catalog-query-failure", contentType = 4) {
                FolderCatalogFailure(ctx.actions.onRetry)
            }
            if (!loaded) return@LazyColumn
        }
        if (!loaded) {
            item(key = "catalog-query-loading", contentType = 4) {
                LumaSkeletonGrid(columns = 1, rows = 3, withLabels = true)
            }
            return@LazyColumn
        }
        if (tab == 0) {
            if (state.visibleCount == 0) {
                item(key = -1L, contentType = 0) {
                    EmptyFolders(state, library, overlays, onOpenSettings)
                }
                return@LazyColumn
            }
            if (state.unavailableCount > 0) {
                item(key = -2L, contentType = 1) { UnavailableNotice(state.unavailableCount) }
            }
            items(state.pinned, key = { it.idValue }, contentType = { 2 }) { s ->
                FolderRow(s, s.idValue in state.ambiguousIds, firstId, selected, ctx)
            }
            items(state.folders, key = { it.idValue }, contentType = { 2 }) { s ->
                FolderRow(s, s.idValue in state.ambiguousIds, firstId, selected, ctx)
            }
        } else {
            items(state.collections, key = { -it.id.value - (1L shl 40) }, contentType = { 3 }) { c
                ->
                CollectionRow(c, firstId, selected, ctx)
            }
        }
    }
}

@Composable
private fun FolderRow(
    s: FolderSummary,
    ambiguous: Boolean,
    firstId: Long,
    selected: MutableLongState,
    ctx: GridContext,
) {
    val id = s.idValue
    val cover = s.folder.cover
    val caption = rememberCaption(s, ambiguous, rememberCaptionBudget())
    val unavailable = rememberUnavailableText(s)
    val actions = ctx.actions
    ListRow(
        key = id,
        name = s.label,
        caption = unavailable ?: caption,
        cover = cover,
        pinned = s.pinned,
        firstId = firstId,
        selected = selected,
        ctx = ctx,
        onClick = remember(id, actions) { { actions.onOpen(id) } },
        onOverflow = remember(id, actions) { { actions.onOverflow(id) } },
    )
}

@Composable
private fun CollectionRow(
    c: MediaCollection,
    firstId: Long,
    selected: MutableLongState,
    ctx: GridContext,
) {
    val id = c.id.value
    val res = LocalContext.current.resources
    val caption =
        remember(res, c.itemCount) {
            res.getQuantityString(
                R.plurals.folders_item_count,
                c.itemCount,
                NumberFormat.getInstance().format(c.itemCount),
            )
        }
    val actions = ctx.actions
    ListRow(
        key = -id,
        name = c.name,
        caption = caption,
        cover = c.cover,
        pinned = c.pinned,
        firstId = firstId,
        selected = selected,
        ctx = ctx,
        onClick = remember(id, actions) { { actions.onOpenCollection(id) } },
        onOverflow = remember(id, actions) { { actions.onCollectionOverflow(id) } },
    )
}

/**
 * 72dp row: 52dp cover (8dp radius), name, caption (source and count; an unavailable source shows
 * its own words). Selection is a draw-phase read, so a tap redraws two rows and recomposes none.
 */
@Composable
private fun ListRow(
    key: Long,
    name: String,
    caption: String,
    cover: CoverImage?,
    pinned: Boolean,
    firstId: Long,
    selected: MutableLongState,
    ctx: GridContext,
    onClick: () -> Unit,
    onOverflow: () -> Unit,
) {
    val painter = rememberCoverPainter(cover)
    val wash = LumaTheme.colors.accentContainer
    Row(
        Modifier.fillMaxWidth()
            .height(72.dp)
            .drawBehind {
                val current = selected.longValue
                if ((if (current == 0L) firstId else current) == key) {
                    drawRect(wash)
                }
            }
            .lumaClickable(
                role = Role.Button,
                onLongClick = onOverflow,
                onClick = onClick,
            )
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaImage(
            painter = painter,
            modifier =
                Modifier.size(52.dp).coverThumbnail(ctx.pipeline, painter, cover, ctx.coverPx),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            LumaText(name, style = LumaTheme.typography.control, maxLines = 1)
            LumaText(
                caption,
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
                maxLines = 1,
            )
        }
        if (pinned) {
            LumaIconButton(
                LumaIcons.Pin,
                stringResource(R.string.folders_pinned),
                onClick = onOverflow,
                iconSize = 18.dp,
            )
        }
        LumaIconButton(
            LumaIcons.MoreVert,
            stringResource(R.string.folders_more_options, name),
            onClick = onOverflow,
            iconSize = 22.dp,
        )
    }
}

/** Collection actions at the root: pin and delete (the arrangement only; photos stay put). */
@Composable
internal fun CollectionActionsSheet(
    visible: Boolean,
    collection: MediaCollection?,
    onDismiss: () -> Unit,
    onTogglePin: (MediaCollection) -> Unit,
    onDelete: (MediaCollection) -> Unit,
) {
    val held = remember { Retained<MediaCollection>() }
    val shown = held.update(collection)
    LumaBottomSheet(
        visible = visible && shown != null,
        onDismissRequest = onDismiss,
        title = shown?.name,
    ) {
        val c = shown ?: return@LumaBottomSheet
        SheetRow(
            icon = LumaIcons.Pin,
            title =
                stringResource(
                    if (c.pinned) R.string.folders_action_unpin else R.string.folders_action_pin
                ),
            supporting = stringResource(R.string.folders_action_pin_collection_help),
            onClick = { onTogglePin(c) },
        )
        LumaDivider(inset = 24.dp)
        SheetRow(
            icon = LumaIcons.Trash,
            title = stringResource(R.string.folders_delete_collection_confirm),
            supporting = stringResource(R.string.folders_delete_collection_body),
            onClick = { onDelete(c) },
        )
    }
}

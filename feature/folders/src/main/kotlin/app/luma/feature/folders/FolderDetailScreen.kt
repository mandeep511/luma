package app.luma.feature.folders

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.model.CollectionId
import app.luma.core.model.FolderId
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaCollection
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.PhotoAction
import app.luma.core.model.PhotoSpace
import app.luma.core.model.TimelineItem
import app.luma.designsystem.component.LumaActionBar
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaRadio
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStateMaterial
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaStatusLead
import app.luma.designsystem.component.LumaStatusLine
import app.luma.designsystem.component.LumaStatusLineDefaults
import app.luma.designsystem.component.LumaTileSource
import app.luma.designsystem.component.LumaTileState
import app.luma.designsystem.component.LumaToolbarAction
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.photo.LocalPhotoGridTarget
import app.luma.designsystem.photo.photoActionLabel
import app.luma.designsystem.photo.rememberLazyPhotoGridTarget
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.text.NumberFormat
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Folder detail: the folder's media in a stable square grid (3 columns on phones), with selection,
 * Organize (collection, move, copy), trash with Undo, and every empty or edge state the spec lists.
 *
 * [onBack] is null in the list-detail pane (the list is the way back). Navigation out is a
 * callback; `:app` owns the back stack.
 *
 * @param onAddPhotosHere offered on an empty folder ("Move photos here"). `:app` opens All in
 *   picking mode; null hides the button.
 */
@Composable
public fun FolderDetailScreen(
    folderId: FolderId,
    onBack: (() -> Unit)?,
    onOpenMedia: (MediaId) -> Unit,
    modifier: Modifier = Modifier,
    onOpenSources: () -> Unit = {},
    /** One canonical batch entry: the same VaultRepository the All grid uses. */
    onMoveToLocked: (LongArray) -> Unit = {},
    onAddPhotosHere: ((FolderId) -> Unit)? = null,
    onOpenMediaWithSort: ((MediaId, MediaSort) -> Unit)? = null,
    /**
     * Makes a collage from an explicit 2–9 photo selection. Folder album creation already lives in
     * Organize ("New album"); this is the one creation Folders lacked. Null hides the action.
     */
    onCreateCollage: ((List<Long>) -> Unit)? = null,
    viewModel: FolderDetailViewModel = metroViewModel(),
    grid: LazyGridState = rememberLazyGridState(),
) {
    MediaGridScreen(
        source = GridSource.OfFolder(folderId),
        onBack = onBack,
        onMoveToLocked = onMoveToLocked,
        onOpenMedia = { id ->
            if (onOpenMediaWithSort != null) onOpenMediaWithSort(id, viewModel.sort)
            else onOpenMedia(id)
        },
        onOpenSources = onOpenSources,
        onAddPhotosHere = onAddPhotosHere?.let { add -> { add(folderId) } },
        onCreateCollage = onCreateCollage,
        modifier = modifier,
        vm = viewModel,
        grid = grid,
    )
}

/** A collection's members: the same grid, with Remove from collection instead of folder actions. */
@Composable
public fun CollectionScreen(
    collectionId: CollectionId,
    onBack: (() -> Unit)?,
    onOpenMedia: (MediaId) -> Unit,
    modifier: Modifier = Modifier,
    onOpenMediaWithSort: ((MediaId, MediaSort) -> Unit)? = null,
    /** Makes a collage from an explicit 2–9 photo selection; null hides the action. */
    onCreateCollage: ((List<Long>) -> Unit)? = null,
    viewModel: FolderDetailViewModel = metroViewModel(),
    grid: LazyGridState = rememberLazyGridState(),
) {
    MediaGridScreen(
        source = GridSource.OfCollection(collectionId),
        onBack = onBack,
        onMoveToLocked = {},
        onOpenMedia = { id ->
            if (onOpenMediaWithSort != null) onOpenMediaWithSort(id, viewModel.sort)
            else onOpenMedia(id)
        },
        onOpenSources = {},
        onAddPhotosHere = null,
        onCreateCollage = onCreateCollage,
        modifier = modifier,
        vm = viewModel,
        grid = grid,
    )
}

@Composable
private fun MediaGridScreen(
    source: GridSource,
    onBack: (() -> Unit)?,
    onOpenMedia: (MediaId) -> Unit,
    onOpenSources: () -> Unit,
    onMoveToLocked: (LongArray) -> Unit,
    onAddPhotosHere: (() -> Unit)?,
    onCreateCollage: ((List<Long>) -> Unit)?,
    modifier: Modifier,
    vm: FolderDetailViewModel,
    grid: LazyGridState,
) {
    LaunchedEffect(vm, source) { vm.load(source) }
    // A warm cached page must not keep observing the catalog while another page is on screen.
    DisposableEffect(vm) {
        vm.onScreenVisible()
        onDispose { vm.onScreenHidden() }
    }
    val header by vm.header.collectAsStateWithLifecycle()
    val gridItems = vm.items
    // Sort changes the order under the same keys; keeping the scroll row would anchor to a
    // different photo. Reset once per user sort change (not on entry, so continuity survives).
    val sort = vm.sort
    var lastSort by remember { mutableStateOf(sort) }
    LaunchedEffect(sort) {
        if (sort != lastSort) {
            lastSort = sort
            grid.scrollToItem(0)
        }
    }
    val selection = rememberSaveable(saver = SelectionState.Saver) { SelectionState() }
    val snackbar = remember { LumaSnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val view = LocalView.current
    val haptics = LumaTheme.haptics

    CollectMessages(vm, snackbar)
    ConsentEffect(vm.consentRequests, vm::onConsentResult)

    val total =
        when (val h = header) {
            is DetailHeader.OfFolder -> h.summary.folder.itemCount
            is DetailHeader.OfCollection -> h.collection.itemCount
            else -> 0
        }
    SideEffect { selection.total = total }

    // A retry or interrupted undo can ask for the failed subset to stay selected.
    val restore = vm.restoreSelection
    LaunchedEffect(restore) {
        if (restore != null) {
            selection.selectOnly(restore)
            vm.consumeRestoredSelection()
        }
    }

    val pipeline = vm.thumbnails
    LaunchedEffect(grid, pipeline) {
        snapshotFlow { grid.isScrollInProgress }
            .distinctUntilChanged()
            .collect { pipeline.setInteracting(it) }
    }
    DisposableEffect(pipeline) { onDispose { pipeline.setInteracting(false) } }

    // Geometry from the width this pane actually has (phone, fold, or list-detail pane).
    val density = LocalDensity.current
    var widthPx by remember { mutableIntStateOf(0) }
    val geometry = remember(widthPx, density) { GridGeometry.forWidthDp(widthPx / density.density) }
    val cellPx =
        remember(geometry, widthPx, density) {
            with(density) {
                if (widthPx == 0) 0
                else
                    ((widthPx -
                            2 * geometry.inset.toPx() -
                            (geometry.columns - 1) * geometry.gutter.toPx()) / geometry.columns)
                        .roundToInt()
            }
        }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val contentPadding =
        remember(geometry, navBottom) {
            PaddingValues(
                start = geometry.inset,
                end = geometry.inset,
                top = 4.dp,
                bottom = navBottom + ACTION_BAR_CLEARANCE,
            )
        }

    // The viewer's shared-element hand-off for this grid. The holder is scoped to this navigation
    // entry by `:app`; the target only answers while the grid is actually laid out.
    val hiddenMediaId = remember { mutableStateOf<Long?>(null) }
    val currentItems by rememberUpdatedState(gridItems.items)
    val indexOfMedia = remember {
        { id: Long -> currentItems.indexOfFirst { it.id.value == id }.takeIf { it >= 0 } }
    }
    val gridTarget =
        rememberLazyPhotoGridTarget(
            grid = grid,
            contentPadding = contentPadding,
            indexOf = indexOfMedia,
            hidden = hiddenMediaId,
        )
    val gridTargetHolder = LocalPhotoGridTarget.current
    DisposableEffect(gridTargetHolder, gridTarget) {
        gridTargetHolder?.target = gridTarget
        onDispose { if (gridTargetHolder?.target === gridTarget) gridTargetHolder.target = null }
    }

    val photoLabel = stringResource(R.string.folders_photo)
    val videoLabel = stringResource(R.string.folders_video)
    val ghost = (header as? DetailHeader.OfFolder)?.summary?.takeIf { !it.available }
    val ghostDescription = ghost?.let {
        stringResource(R.string.folders_tile_unavailable, it.sourceLabel)
    }
    val tileState =
        remember(ghost != null) {
            if (ghost != null) LumaTileState.sourceUnavailable(LumaTileSource.SdCard)
            else LumaTileState.Normal
        }
    val onOpen = remember(onOpenMedia) { { item: TimelineItem -> onOpenMedia(item.id) } }
    val actions =
        remember(selection, pipeline, onOpen, photoLabel, videoLabel, tileState, ghostDescription) {
            CellActions(
                selection = selection,
                pipeline = pipeline,
                onOpen = onOpen,
                onToggle = { item ->
                    val nowSelected = !selection.isSelected(item.id.value)
                    selection.set(item.id.value, nowSelected)
                    haptics.perform(
                        view,
                        if (nowSelected) LumaHapticEvent.SelectionOn
                        else LumaHapticEvent.SelectionOff,
                    )
                    if (selection.count == 0) selection.clear()
                },
                onStartSelect = { item ->
                    haptics.perform(view, LumaHapticEvent.SelectionOn)
                    selection.start(item.id.value)
                },
                photoLabel = photoLabel,
                videoLabel = videoLabel,
                tileState = tileState,
                stateDescription = ghostDescription,
            )
        }

    var showMore by rememberSaveable { mutableStateOf(false) }
    var showRename by rememberSaveable { mutableStateOf(false) }
    var showDelete by rememberSaveable { mutableStateOf(false) }
    var showInspect by rememberSaveable { mutableStateOf(false) }
    var showNoMedia by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = selection.active) { selection.clear() }

    val organizeStage = vm.organize.stage

    Box(modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        Column(Modifier.fillMaxSize()) {
            // The bar morphs in place: same component, same subtitle, same height. Swapping in a
            // shorter contextual bar moved every cell under the finger and could turn a still
            // long-press into a range.
            if (selection.active) {
                SelectionBar(
                    header = header,
                    selection = selection,
                    onCollage =
                        onCreateCollage?.let { create ->
                            if (collageSelection(selection.snapshot()) != null) {
                                {
                                    val ids = collageSelection(selection.snapshot())
                                    if (ids != null) {
                                        selection.clear()
                                        create(ids)
                                    }
                                }
                            } else null
                        },
                )
            } else {
                DetailTopBar(header, onBack, onMore = { showMore = true })
            }
            if (ghost != null) UnavailableLine(ghost, total, onOpenSources)
            Box(
                Modifier.weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { widthPx = it.width }
                    .onGloballyPositioned { gridTarget.rootOffset = it.positionInRoot() }
            ) {
                DetailContent(
                    header = header,
                    items = gridItems,
                    grid = grid,
                    geometry = geometry,
                    cellPx = cellPx,
                    actions = actions,
                    contentPadding = contentPadding,
                    hiddenMediaId = hiddenMediaId,
                    onNearEnd = vm::loadMore,
                    onBack = onBack,
                    onOpenSources = onOpenSources,
                    onAddPhotosHere = onAddPhotosHere,
                    onShowAgain = vm::showFolderAgain,
                    onNoMediaInfo = { showNoMedia = true },
                )
            }
        }

        if (selection.active) {
            val isCollection = source is GridSource.OfCollection
            SelectionActionBar(
                selection = selection,
                isCollection = isCollection,
                onShare = {
                    scope.launch {
                        val uris = vm.shareUris(selection.snapshot())
                        if (uris.isNotEmpty()) context.shareMedia(uris)
                    }
                },
                onOrganize = { vm.organize.open(selection.snapshot()) },
                onMoveToLocked = {
                    val explicit = selection.snapshot().takeUnless { it.allSelected }?.ids
                    selection.clear()
                    if (explicit != null) onMoveToLocked(explicit)
                },
                onRemove = {
                    vm.removeFromCollection(selection.snapshot())
                    selection.clear()
                },
                onTrash = {
                    vm.trash(selection.snapshot())
                    selection.clear()
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        val running = organizeStage as? OrganizeStage.Running
        if (running != null) {
            MoveProgressLine(
                running,
                vm.organize,
                Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = if (selection.active) 96.dp else 16.dp),
            )
        }

        LumaSnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (selection.active) 96.dp else 16.dp),
        )

        OrganizeHost(vm)

        DetailMoreSheet(
            visible = showMore,
            header = header,
            sort = vm.sort,
            onDismiss = { showMore = false },
            onSort = {
                vm.updateSort(it)
                showMore = false
            },
            onSelect = {
                showMore = false
                selection.enter()
            },
            onTogglePin = {
                vm.setPinned(it)
                showMore = false
            },
            onExclude = {
                vm.excludeFolder()
                showMore = false
            },
            onInspect = {
                showMore = false
                showInspect = true
            },
            onRename = {
                showMore = false
                showRename = true
            },
            onDelete = {
                showMore = false
                showDelete = true
            },
        )

        val h = header
        if (showRename && h is DetailHeader.OfCollection) {
            CreateCollectionDialog(
                initialName = h.collection.name,
                onCreate = {
                    vm.renameCollection(it)
                    showRename = false
                },
                onDismiss = { showRename = false },
            )
        }
        if (showDelete && h is DetailHeader.OfCollection) {
            LumaDialog(
                title = stringResource(R.string.folders_delete_collection_title, h.collection.name),
                body = stringResource(R.string.folders_delete_collection_body),
                confirmLabel = stringResource(R.string.folders_delete_collection_confirm),
                onConfirm = {
                    showDelete = false
                    vm.deleteCollection { onBack?.invoke() }
                },
                onDismissRequest = { showDelete = false },
                destructive = true,
                dismissLabel = stringResource(R.string.folders_cancel),
            )
        }
        if (showInspect && h is DetailHeader.OfFolder) {
            InspectFolderDialog(h.summary) { showInspect = false }
        }
        if (showNoMedia) NoMediaInfoDialog { showNoMedia = false }
    }
}

private val ACTION_BAR_CLEARANCE = 96.dp

// Chrome ---------------------------------------------------------------------------------------

@Composable
private fun DetailTopBar(header: DetailHeader, onBack: (() -> Unit)?, onMore: () -> Unit) {
    val title =
        when (header) {
            is DetailHeader.OfFolder -> header.summary.label
            is DetailHeader.OfCollection -> header.collection.name
            else -> ""
        }
    LumaTopAppBar(
        title = title,
        onBack = onBack,
        subtitle = detailSubtitle(header),
        backContentDescription = stringResource(R.string.folders_back),
        actions = {
            LumaIconButton(
                LumaIcons.MoreVert,
                stringResource(R.string.folders_more),
                onClick = onMore,
            )
        },
    )
}

/** The same count-and-source line in both modes, so the bar's height cannot change. */
@Composable
private fun detailSubtitle(header: DetailHeader): String? {
    val res = LocalContext.current.resources
    return when (header) {
        is DetailHeader.OfFolder ->
            remember(res, header.summary.folder.itemCount, header.summary.sourceLabel) {
                res.getQuantityString(
                    R.plurals.folders_item_count,
                    header.summary.folder.itemCount,
                    NumberFormat.getInstance().format(header.summary.folder.itemCount),
                ) + " · " + header.summary.sourceLabel
            }
        is DetailHeader.OfCollection ->
            remember(res, header.collection.itemCount) {
                res.getQuantityString(
                    R.plurals.folders_item_count,
                    header.collection.itemCount,
                    NumberFormat.getInstance().format(header.collection.itemCount),
                ) + " · " + res.getString(R.string.folders_collection_caption)
            }
        else -> null
    }
}

/**
 * "3 selected" in its own leaf: only this reads the count, so a toggle never recomposes the grid.
 * It is the same [LumaTopAppBar] as [DetailTopBar], with the count as the title and the folder as
 * the subtitle, so entering selection does not resize the chrome above the grid.
 */
@Composable
private fun SelectionBar(
    header: DetailHeader,
    selection: SelectionState,
    onCollage: (() -> Unit)? = null,
) {
    val numbers = remember { NumberFormat.getIntegerInstance() }
    val count = selection.count
    val title =
        if (count == 0) stringResource(R.string.folders_select_title)
        else pluralStringResource(R.plurals.folders_selected_count, count, numbers.format(count))
    LumaTopAppBar(
        title = title,
        onBack = selection::clear,
        subtitle = detailSubtitle(header),
        backContentDescription = stringResource(R.string.folders_cancel_selection),
        navigationIcon = LumaIcons.Close,
        actions = {
            if (onCollage != null) {
                // Contextual: it appears exactly when a collage is possible (2–9 explicit photos),
                // so the bar never carries a dead control and never explains a limit in a place
                // with no room for the sentence. A whole-folder select-all stays out: a collage is
                // an arrangement of chosen photos, not a scope.
                LumaLinkButton(
                    stringResource(R.string.folders_collage),
                    onClick = onCollage,
                    modifier = Modifier.padding(end = 4.dp),
                )
            }
            Box(Modifier.padding(end = 8.dp)) {
                LumaLinkButton(
                    stringResource(R.string.folders_select_all),
                    onClick = selection::selectAll,
                )
            }
        },
    )
}

/**
 * The exact photos a collage may use, or null when this selection cannot make one. Select-all is a
 * scope, not an arrangement, so it never becomes a collage; the editor itself holds 2–9.
 */
internal fun collageSelection(snapshot: SelectionSnapshot): List<Long>? {
    if (snapshot.allSelected) return null
    if (snapshot.count !in 2..9) return null
    if (snapshot.ids.isEmpty()) return null
    return snapshot.ids.toList()
}

@Composable
private fun SelectionActionBar(
    selection: SelectionState,
    isCollection: Boolean,
    onShare: () -> Unit,
    onOrganize: () -> Unit,
    onRemove: () -> Unit,
    onMoveToLocked: () -> Unit,
    onTrash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Share needs concrete uris; a whole-folder inverted selection is too large for an Intent.
    val canAct = selection.count > 0
    LumaActionBar(modifier = modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
        LumaToolbarAction(
            icon = LumaIcons.Share,
            label = stringResource(R.string.folders_share),
            onClick = onShare,
            enabled = canAct && !selection.allSelected,
        )
        LumaToolbarAction(
            icon = LumaIcons.Collection,
            label = stringResource(R.string.folders_organize),
            onClick = onOrganize,
            enabled = canAct,
        )
        LumaToolbarAction(
            icon = LumaIcons.Lock,
            label = photoActionLabel(PhotoAction.MoveToLocked, PhotoSpace.Library),
            onClick = onMoveToLocked,
            enabled = canAct && !selection.allSelected,
        )
        if (isCollection) {
            LumaToolbarAction(
                icon = LumaIcons.Close,
                label = stringResource(R.string.folders_remove),
                onClick = onRemove,
                enabled = canAct,
            )
        }
        LumaToolbarAction(
            icon = LumaIcons.Trash,
            label = stringResource(R.string.folders_trash),
            onClick = onTrash,
            enabled = canAct,
        )
    }
}

@Composable
private fun UnavailableLine(folder: FolderSummary, total: Int, onOpenSources: () -> Unit) {
    val colors = LumaTheme.colors
    val emphasis = remember(colors) { LumaStatusLineDefaults.emphasis(colors) }
    val head = stringResource(R.string.folders_detail_source_removed, folder.sourceLabel)
    val tail =
        pluralStringResource(
            R.plurals.folders_notice_stay_listed,
            total.coerceAtLeast(1),
            NumberFormat.getInstance().format(total),
        )
    val text =
        remember(head, tail, emphasis) {
            androidx.compose.ui.text.buildAnnotatedString {
                withStyle(emphasis) { append(head) }
                append(" · ")
                append(tail)
            }
        }
    LumaStatusLine(
        text = text,
        lead = remember { LumaStatusLead.Glyph(LumaIcons.CloudOff) },
        modifier = Modifier.fillMaxWidth(),
        action = {
            LumaLinkButton(stringResource(R.string.folders_sources_link), onClick = onOpenSources)
        },
    )
}

// Content and states --------------------------------------------------------------------------

@Composable
private fun DetailContent(
    header: DetailHeader,
    items: GridItems,
    grid: androidx.compose.foundation.lazy.grid.LazyGridState,
    geometry: GridGeometry,
    cellPx: Int,
    actions: CellActions,
    contentPadding: PaddingValues,
    hiddenMediaId: State<Long?>? = null,
    onNearEnd: () -> Unit,
    onBack: (() -> Unit)?,
    onOpenSources: () -> Unit,
    onAddPhotosHere: (() -> Unit)?,
    onShowAgain: () -> Unit,
    onNoMediaInfo: () -> Unit,
) {
    val frames = remember(geometry.columns) { LumaStateMaterial.Frames(cells = 9, columns = 3) }
    val centered = Modifier.fillMaxSize().padding(top = 16.dp)
    // The header already knows the folder's real extent. Fold that into the thumb's denominator
    // (plus the footer row while more pages exist) so an append cannot shift the position.
    val expectedItems =
        remember(header, items.endReached) {
            val media =
                when (header) {
                    is DetailHeader.OfFolder -> header.summary.folder.itemCount
                    is DetailHeader.OfCollection -> header.collection.itemCount
                    else -> 0
                }
            (media + if (items.endReached) 0 else 1).coerceAtLeast(0)
        }
    when {
        header is DetailHeader.Missing ->
            LumaStatePanel(
                kind = LumaStateKind.Error,
                title = stringResource(R.string.folders_missing_title),
                body = stringResource(R.string.folders_missing_body),
                modifier = centered,
                action =
                    if (onBack != null) {
                        {
                            LumaButton(
                                text = stringResource(R.string.folders_back_to_folders),
                                onClick = onBack,
                            )
                        }
                    } else null,
            )
        header is DetailHeader.Loading && items.items.isEmpty() ->
            LumaSkeletonGrid(columns = geometry.columns, rows = 4)
        items.items.isNotEmpty() ->
            MediaGrid(
                items = items,
                state = grid,
                geometry = geometry,
                cellPx = cellPx,
                actions = actions,
                contentPadding = contentPadding,
                hiddenMediaId = hiddenMediaId,
                onNearEnd = onNearEnd,
                expectedItemCount = expectedItems,
                modifier = Modifier.fillMaxSize(),
            )
        !items.endReached || items.loading -> LumaSkeletonGrid(columns = geometry.columns, rows = 4)
        header is DetailHeader.OfFolder -> {
            val f = header.summary
            when {
                !f.available ->
                    LumaStatePanel(
                        kind = LumaStateKind.Unavailable,
                        title =
                            stringResource(
                                R.string.folders_detail_unavailable_title,
                                f.sourceLabel,
                            ),
                        body = stringResource(R.string.folders_detail_unavailable_body),
                        modifier = centered,
                        action = {
                            LumaButton(
                                text = stringResource(R.string.folders_sources_link),
                                onClick = onOpenSources,
                            )
                        },
                    )
                f.excluded || f.hiddenByNoMedia ->
                    LumaStatePanel(
                        kind = LumaStateKind.Empty,
                        title = stringResource(R.string.folders_hidden_title),
                        body =
                            stringResource(
                                if (f.excluded) R.string.folders_hidden_body_excluded
                                else R.string.folders_hidden_body_nomedia
                            ),
                        modifier = centered,
                        material = frames,
                        action = {
                            if (f.excluded) {
                                LumaButton(
                                    text = stringResource(R.string.folders_show_in_gallery),
                                    onClick = onShowAgain,
                                )
                            }
                        },
                        secondaryAction = {
                            LumaButton(
                                text = stringResource(R.string.folders_what_is_nomedia),
                                onClick = onNoMediaInfo,
                                style = LumaButtonStyle.Text,
                            )
                        },
                    )
                else ->
                    LumaStatePanel(
                        kind = LumaStateKind.Empty,
                        title = stringResource(R.string.folders_empty_folder_title, f.label),
                        body =
                            stringResource(
                                if (onAddPhotosHere != null) R.string.folders_empty_folder_body
                                else R.string.folders_empty_folder_body_how,
                                f.folder.relativePath,
                            ),
                        modifier = centered,
                        material = frames,
                        action =
                            if (onAddPhotosHere != null) {
                                {
                                    LumaButton(
                                        text = stringResource(R.string.folders_move_photos_here),
                                        onClick = onAddPhotosHere,
                                    )
                                }
                            } else null,
                    )
            }
        }
        header is DetailHeader.OfCollection ->
            LumaStatePanel(
                kind = LumaStateKind.Empty,
                title = stringResource(R.string.folders_empty_collection_title),
                body = stringResource(R.string.folders_empty_collection_body),
                modifier = centered,
                material = frames,
            )
        else -> Unit
    }
}

// More sheet ----------------------------------------------------------------------------------

@Composable
private fun DetailMoreSheet(
    visible: Boolean,
    header: DetailHeader,
    sort: MediaSort,
    onDismiss: () -> Unit,
    onSort: (MediaSort) -> Unit,
    onSelect: () -> Unit,
    onTogglePin: (Boolean) -> Unit,
    onExclude: () -> Unit,
    onInspect: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val held = remember { Retained<DetailHeader>() }
    val shown =
        held.update(
            header.takeIf { it is DetailHeader.OfFolder || it is DetailHeader.OfCollection }
        )
    LumaBottomSheet(visible = visible && shown != null, onDismissRequest = onDismiss) {
        SheetRow(
            icon = LumaIcons.Check,
            title = stringResource(R.string.folders_select),
            supporting = null,
            onClick = onSelect,
        )
        for (option in SORTS) {
            LumaListRow(
                title = stringResource(option.second),
                leading = { LumaRadio(selected = sort == option.first, onClick = null) },
                onClick = { onSort(option.first) },
            )
        }
        when (shown) {
            is DetailHeader.OfFolder -> {
                val f = shown.summary
                SheetRow(
                    icon = LumaIcons.Pin,
                    title =
                        stringResource(
                            if (f.pinned) R.string.folders_action_unpin
                            else R.string.folders_action_pin
                        ),
                    supporting = null,
                    onClick = { onTogglePin(!f.pinned) },
                )
                SheetRow(
                    icon = LumaIcons.Lock,
                    title = stringResource(R.string.folders_action_exclude),
                    supporting = stringResource(R.string.folders_action_exclude_help),
                    onClick = onExclude,
                )
                SheetRow(
                    icon = LumaIcons.Info,
                    title = stringResource(R.string.folders_action_inspect),
                    supporting = null,
                    onClick = onInspect,
                )
            }
            is DetailHeader.OfCollection -> {
                val c: MediaCollection = shown.collection
                SheetRow(
                    icon = LumaIcons.Pin,
                    title =
                        stringResource(
                            if (c.pinned) R.string.folders_action_unpin
                            else R.string.folders_action_pin
                        ),
                    supporting = null,
                    onClick = { onTogglePin(!c.pinned) },
                )
                SheetRow(
                    icon = LumaIcons.Pencil,
                    title = stringResource(R.string.folders_rename_collection),
                    supporting = null,
                    onClick = onRename,
                )
                SheetRow(
                    icon = LumaIcons.Trash,
                    title = stringResource(R.string.folders_delete_collection_confirm),
                    supporting = stringResource(R.string.folders_delete_collection_body),
                    onClick = onDelete,
                )
            }
            else -> Unit
        }
    }
}

private val SORTS: List<Pair<MediaSort, Int>> =
    listOf(
        MediaSort.Taken to R.string.folders_sort_taken,
        MediaSort.Added to R.string.folders_sort_added,
        MediaSort.Modified to R.string.folders_sort_modified,
    )

private fun Context.shareMedia(uris: List<String>) {
    val parsed = uris.map(Uri::parse)
    val intent =
        if (parsed.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, parsed[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(parsed))
        }
    intent.type = "*/*"
    intent.clipData =
        ClipData.newRawUri(null, parsed[0]).apply {
            parsed.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

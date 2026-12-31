package app.luma.feature.folders

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.luma.core.data.api.TrashRepository
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.prefetchThumbnails
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.TrashItem
import app.luma.designsystem.component.LumaActionBar
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaMediaBadges
import app.luma.designsystem.component.LumaMediaTile
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaTileSelection
import app.luma.designsystem.component.LumaToolbarAction
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.gesture.LumaGridDragSelection
import app.luma.designsystem.gesture.LumaGridGestureHandler
import app.luma.designsystem.gesture.lumaGridGestures
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.text.NumberFormat
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One row of the Recently deleted grid: a "N days left" header or one trashed item. */
@Immutable
public sealed interface TrashRow {
    public data class Header(val daysLeft: Int) : TrashRow

    public data class Entry(val item: TrashItem) : TrashRow
}

@Immutable
public data class TrashUiState(
    val loaded: Boolean = false,
    val rows: List<TrashRow> = emptyList(),
    val items: List<TrashItem> = emptyList(),
) {
    val count: Int
        get() = items.size
}

/**
 * Groups trashed items by the days they have left (spec: Trash shows expiry). Items are already
 * newest-trashed first, so groups come out soonest-to-expire last and no sort is needed.
 */
internal fun buildTrashState(items: List<TrashItem>, nowMillis: Long): TrashUiState {
    val rows = ArrayList<TrashRow>(items.size + 8)
    var last = Int.MIN_VALUE
    for (item in items) {
        val days = daysLeft(item.expiresAtMillis, nowMillis)
        if (days != last) {
            rows.add(TrashRow.Header(days))
            last = days
        }
        rows.add(TrashRow.Entry(item))
    }
    return TrashUiState(loaded = true, rows = rows, items = items)
}

/**
 * Recently deleted: restore or delete for good, with the consent flow for MediaStore trash. Nothing
 * here is permanent until the user confirms Delete forever or Empty.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
public class RecentlyDeletedViewModel(
    trash: TrashRepository,
    public val thumbnails: ThumbnailPipeline,
) : ViewModel(), FolderMessageSource {
    public val state: StateFlow<TrashUiState> =
        trash
            .observeTrash()
            .map { buildTrashState(it, System.currentTimeMillis()) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TrashUiState())

    private val coordinator = TrashCoordinator(trash)
    private val outbox = Channel<FolderMessage>(Channel.BUFFERED)
    override val messages: Flow<FolderMessage> = outbox.receiveAsFlow()
    private val consentChannel = Channel<PendingConsent>(Channel.BUFFERED)
    public val consentRequests: Flow<PendingConsent> = consentChannel.receiveAsFlow()

    internal fun restore(ids: List<MediaId>) = execute { coordinator.restore(ids) }

    internal fun deleteForever(ids: List<MediaId>) = execute { coordinator.deleteForever(ids) }

    public fun emptyTrash() = execute { coordinator.empty(state.value.count) }

    public fun onConsentResult(ticket: Long, granted: Boolean) = execute {
        coordinator.onConsent(ticket, granted)
    }

    private fun execute(op: suspend () -> TrashResult) {
        viewModelScope.launch {
            when (val result = op()) {
                is TrashResult.NeedsConsent -> consentChannel.send(result.request)
                else -> result.toMessage()?.let { outbox.trySend(it) }
            }
        }
    }

    override fun undo(message: FolderMessage) = Unit
}

/**
 * Recently deleted screen: items grouped by days left, selection to restore or delete forever,
 * Empty with a confirmation, and the ink empty state.
 *
 * @param onOpenSources "Recent file activity" from the empty state.
 */
@Composable
public fun RecentlyDeletedScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSources: () -> Unit = {},
    viewModel: RecentlyDeletedViewModel = metroViewModel(),
) {
    val vm = viewModel
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { LumaSnackbarHostState() }
    CollectMessages(vm, snackbar)
    ConsentEffect(vm.consentRequests, vm::onConsentResult)

    val selection = rememberSaveable(saver = SelectionState.Saver) { SelectionState() }
    SideEffect { selection.total = state.count }
    BackHandler(enabled = selection.active) { selection.clear() }

    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var confirmEmpty by rememberSaveable { mutableStateOf(false) }

    val view = LocalView.current
    val haptics = LumaTheme.haptics
    val pipeline = vm.thumbnails
    val grid = rememberLazyGridState()
    LaunchedEffect(grid, pipeline) {
        try {
            snapshotFlow { grid.isScrollInProgress }.collect { pipeline.setInteracting(it) }
        } finally {
            pipeline.setInteracting(false)
        }
    }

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
    LaunchedEffect(grid, pipeline, state.rows, geometry.columns, cellPx) {
        if (cellPx <= 0) return@LaunchedEffect
        grid.prefetchThumbnails(pipeline, geometry.columns) { index ->
            (state.rows.getOrNull(index) as? TrashRow.Entry)?.item?.let { item ->
                ThumbnailRequest(
                    ThumbnailKey(item.mediaId, item.revision, 0),
                    item.uri, cellPx, cellPx, LoadPriority.Prefetch,
                )
            }
        }
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val padding =
        remember(geometry, navBottom) {
            PaddingValues(start = geometry.inset, end = geometry.inset, bottom = navBottom + 96.dp)
        }
    val photoLabel = stringResource(R.string.folders_photo)
    val videoLabel = stringResource(R.string.folders_video)
    val onToggle =
        remember(selection, view, haptics) {
            { id: Long ->
                if (!selection.active) selection.start(id) else selection.toggle(id)
                haptics.perform(
                    view,
                    if (selection.isSelected(id)) LumaHapticEvent.SelectionOn
                    else LumaHapticEvent.SelectionOff,
                )
                if (selection.count == 0) selection.clear()
            }
        }
    // Same long-press + drag-to-select as All and folder detail. Trash rows have headers, so the
    // id lookup returns null there and the range pauses instead of selecting a day label.
    val drag = remember { LumaGridDragSelection() }
    drag.idAt = { index ->
        (state.rows.getOrNull(index) as? TrashRow.Entry)?.item?.mediaId?.value
    }
    drag.isSelected = selection::isSelected
    drag.setSelected = selection::set
    drag.onBegin = { id ->
        haptics.perform(view, LumaHapticEvent.SelectionStart)
        if (!selection.active) selection.start(id)
    }
    drag.onEnd = { if (selection.count == 0) selection.clear() }
    val gesture = remember { LumaGridGestureHandler() }
    gesture.onLongPress = { index -> drag.begin(index) }
    gesture.onDragSelect = { index -> drag.move(index) }
    gesture.onDragSelectEnd = { drag.end() }

    Box(modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        Column(Modifier.fillMaxSize()) {
            // Same bar geometry in both modes: opening selection never moves the grid.
            if (selection.active) {
                TrashSelectionBar(state.count, selection)
            } else {
                TrashTopBar(
                    state.count,
                    onBack,
                    onEmpty = { confirmEmpty = true },
                    onSelect = selection::enter,
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { widthPx = it.width }) {
                when {
                    !state.loaded ->
                        // The trash page is one read away: paint its grid shape instead of an
                        // empty body that the first data frame immediately replaces.
                        LumaSkeletonGrid(
                            modifier = Modifier.fillMaxSize().padding(top = 8.dp),
                            columns = geometry.columns,
                            rows = 3,
                        )
                    state.count == 0 ->
                        LumaStatePanel(
                            kind = LumaStateKind.Empty,
                            title = stringResource(R.string.folders_trash_empty_title),
                            body = stringResource(R.string.folders_trash_empty_body),
                            modifier = Modifier.fillMaxSize().padding(top = 16.dp),
                            secondaryAction = {
                                LumaLinkButton(
                                    stringResource(R.string.folders_recent_activity),
                                    onClick = onOpenSources,
                                )
                            },
                        )
                    else ->
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(geometry.columns),
                            state = grid,
                            modifier =
                                Modifier.fillMaxSize()
                                    .lumaScrollIndicator(
                                        state = grid,
                                        insetEnd =
                                            padding.calculateBottomPadding().coerceAtLeast(12.dp),
                                        // The row is the photo; its name is the only per-item fact
                                        // this screen has. Header rows stay quiet.
                                        labelAt = { index ->
                                            // Called in draw: no takeIf/ifBlank lambda per frame.
                                            val name =
                                                (state.rows.getOrNull(index) as? TrashRow.Entry)
                                                    ?.item
                                                    ?.displayName
                                            if (name.isNullOrBlank()) null else name
                                        },
                                    )
                                    .lumaGridGestures(state = grid, handler = gesture),
                            contentPadding = padding,
                            horizontalArrangement = Arrangement.spacedBy(geometry.gutter),
                            verticalArrangement = Arrangement.spacedBy(geometry.gutter),
                        ) {
                            val rows = state.rows
                            items(
                                count = rows.size,
                                key = { index -> rowKey(rows[index]) },
                                span = { index ->
                                    if (rows[index] is TrashRow.Header) GridItemSpan(maxLineSpan)
                                    else GridItemSpan(1)
                                },
                                contentType = { index ->
                                    if (rows[index] is TrashRow.Header) 0 else 1
                                },
                            ) { index ->
                                when (val row = rows[index]) {
                                    is TrashRow.Header -> ExpiryHeader(row.daysLeft)
                                    is TrashRow.Entry ->
                                        TrashCell(
                                            item = row.item,
                                            cellPx = cellPx,
                                            selection = selection,
                                            pipeline = pipeline,
                                            onToggle = onToggle,
                                            photoLabel = photoLabel,
                                            videoLabel = videoLabel,
                                        )
                                }
                            }
                        }
                }
            }
        }

        if (selection.active) {
            LumaActionBar(
                modifier =
                    Modifier.align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 12.dp)
            ) {
                val canAct = selection.count > 0
                LumaToolbarAction(
                    icon = LumaIcons.Undo,
                    label = stringResource(R.string.folders_restore),
                    enabled = canAct,
                    onClick = {
                        vm.restore(selectedIds(state, selection))
                        selection.clear()
                    },
                )
                LumaToolbarAction(
                    icon = LumaIcons.Trash,
                    label = stringResource(R.string.folders_delete_forever),
                    enabled = canAct,
                    onClick = { confirmDelete = true },
                )
            }
        }
        LumaSnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (selection.active) 96.dp else 16.dp),
        )

        if (confirmDelete) {
            val n = selection.count
            LumaDialog(
                title =
                    pluralStringResource(
                        R.plurals.folders_delete_forever_title,
                        n,
                        NumberFormat.getInstance().format(n),
                    ),
                body = stringResource(R.string.folders_delete_forever_body),
                confirmLabel = stringResource(R.string.folders_delete_forever),
                onConfirm = {
                    confirmDelete = false
                    vm.deleteForever(selectedIds(state, selection))
                    selection.clear()
                },
                onDismissRequest = { confirmDelete = false },
                destructive = true,
                dismissLabel = stringResource(R.string.folders_cancel),
            )
        }
        if (confirmEmpty) {
            LumaDialog(
                title = stringResource(R.string.folders_empty_trash_title),
                body = stringResource(R.string.folders_empty_trash_body),
                confirmLabel = stringResource(R.string.folders_empty_trash_confirm),
                onConfirm = {
                    confirmEmpty = false
                    vm.emptyTrash()
                },
                onDismissRequest = { confirmEmpty = false },
                destructive = true,
                dismissLabel = stringResource(R.string.folders_cancel),
            )
        }
    }
}

private fun rowKey(row: TrashRow): Any =
    when (row) {
        is TrashRow.Header -> -(row.daysLeft.toLong()) - 1L
        is TrashRow.Entry -> row.item.mediaId.value
    }

private fun selectedIds(state: TrashUiState, selection: SelectionState): List<MediaId> =
    state.items.filter { selection.isSelected(it.mediaId.value) }.map { it.mediaId }

@Composable
private fun TrashTopBar(
    count: Int,
    onBack: () -> Unit,
    onEmpty: () -> Unit,
    onSelect: () -> Unit,
) {
    val subtitle =
        if (count == 0) null
        else
            pluralStringResource(
                R.plurals.folders_trash_subtitle,
                count,
                NumberFormat.getInstance().format(count),
            )
    LumaTopAppBar(
        title = stringResource(R.string.folders_recently_deleted),
        onBack = onBack,
        subtitle = subtitle,
        backContentDescription = stringResource(R.string.folders_back),
        actions = {
            if (count > 0) {
                Box(Modifier.padding(end = 8.dp)) {
                    LumaLinkButton(
                        stringResource(R.string.folders_select),
                        onClick = onSelect,
                    )
                }
                Box(Modifier.padding(end = 8.dp)) {
                    LumaLinkButton(
                        stringResource(R.string.folders_empty_trash_action),
                        onClick = onEmpty,
                    )
                }
            }
        },
    )
}

@Composable
private fun TrashSelectionBar(total: Int, selection: SelectionState) {
    val numbers = remember { NumberFormat.getIntegerInstance() }
    val count = selection.count
    LumaTopAppBar(
        title =
            pluralStringResource(R.plurals.folders_selected_count, count, numbers.format(count)),
        onBack = selection::clear,
        subtitle =
            if (total == 0) null
            else
                pluralStringResource(
                    R.plurals.folders_trash_subtitle,
                    total,
                    NumberFormat.getInstance().format(total),
                ),
        backContentDescription = stringResource(R.string.folders_cancel_selection),
        navigationIcon = LumaIcons.Close,
        actions = {
            Box(Modifier.padding(end = 8.dp)) {
                LumaLinkButton(
                    stringResource(R.string.folders_select_all),
                    onClick = selection::selectAll,
                )
            }
        },
    )
}

@Composable
private fun ExpiryHeader(daysLeft: Int) {
    val text =
        if (daysLeft <= 0) stringResource(R.string.folders_expires_today)
        else
            pluralStringResource(
                R.plurals.folders_days_left,
                daysLeft,
                NumberFormat.getInstance().format(daysLeft),
            )
    LumaText(
        text,
        style = LumaTheme.typography.section,
        modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp),
        maxLines = 1,
    )
}

@Composable
private fun TrashCell(
    item: TrashItem,
    cellPx: Int,
    selection: SelectionState,
    pipeline: ThumbnailPipeline,
    onToggle: (Long) -> Unit,
    photoLabel: String,
    videoLabel: String,
) {
    val id = item.mediaId.value
    val painter = remember { ThumbnailPainter() }
    val selected by remember(id) { derivedSelected(selection, id) }
    val tileSelection =
        when {
            !selection.active -> LumaTileSelection.None
            selected -> LumaTileSelection.Selected
            else -> LumaTileSelection.Unselected
        }
    val onClick = remember(id, onToggle) { { onToggle(id) } }
    LumaMediaTile(
        painter = painter,
        onClick = onClick,
        modifier =
            Modifier.thumbnail(
                pipeline = pipeline,
                painter = painter,
                mediaId = id,
                revision = item.revision,
                rotationDegrees = 0,
                uri = item.uri,
                sizePx = cellPx,
            ),
        selection = tileSelection,
        badges =
            LumaMediaBadges.of(
                video = item.kind == MediaKind.Video,
                durationSeconds = (item.durationMillis / 1000L).toInt(),
                unavailable = false,
            ),
        contentDescription = if (item.kind == MediaKind.Video) videoLabel else photoLabel,

    )
}

private fun derivedSelected(selection: SelectionState, id: Long) =
    androidx.compose.runtime.derivedStateOf { selection.isSelected(id) }

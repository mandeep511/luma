package app.luma.feature.folders

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.luma.core.data.LibraryStatus
import app.luma.core.data.LibrarySync
import app.luma.core.data.api.DeviceStorage
import app.luma.core.data.api.DeviceStorageSource
import app.luma.core.data.api.FoldersRepository
import app.luma.core.data.api.IndexingControl
import app.luma.core.data.api.IndexingStatusSource
import app.luma.core.data.api.SearchRepository
import app.luma.core.model.Capabilities
import app.luma.core.model.FolderSummary
import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.MediaAccessLevel
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchSpaceCoverage
import app.luma.core.model.SourceKind
import app.luma.core.model.WaitReason
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaLinearProgress
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSkeletonLine
import app.luma.designsystem.component.LumaSnackbarTone
import app.luma.designsystem.component.LumaStatusRow
import app.luma.designsystem.component.LumaStatusTone
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One storage source as Sources shows it. Unavailable is a state, never a deletion. */
@Immutable
public data class SourceRow(
    val key: Long,
    val label: String,
    val kind: SourceKind,
    val available: Boolean,
    val folderCount: Int,
    val itemCount: Int,
    val lastSeenMillis: Long?,
    /** False when the source is read-only for Gallery (no Write capability). */
    val writable: Boolean,
    /** True when deletions here can be recovered (system or Gallery-managed trash). */
    val hasTrash: Boolean,
)

/** Pure grouping of folder rows into source rows. Runs on a background dispatcher. */
internal fun buildSourceRows(all: List<FolderSummary>): List<SourceRow> {
    val groups = LinkedHashMap<Long, MutableList<FolderSummary>>()
    for (f in all) groups.getOrPut(f.folder.sourceId.value) { ArrayList() }.add(f)
    return groups.map { (key, list) ->
        val first = list.first()
        SourceRow(
            key = key,
            label = first.sourceLabel,
            kind = first.sourceKind,
            available = list.all { it.available },
            folderCount = list.size,
            itemCount = list.sumOf { it.folder.itemCount },
            lastSeenMillis = list.mapNotNull { it.lastSeenMillis }.maxOrNull(),
            writable = list.any { Capabilities.Write in it.capabilities },
            hasTrash = list.any { Capabilities.Trash in it.capabilities },
        )
    }
}

/**
 * Sources and recovery (mock 18): storage, each source's availability, photo access, photo
 * understanding, recent file activity and what Trash can recover. Partial permission, unavailable
 * storage and paused analysis are three different states and read as three different rows.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
public class SourcesViewModel(
    folders: FoldersRepository,
    private val sync: LibrarySync,
    private val indexingSource: IndexingStatusSource,
    private val indexingControl: IndexingControl,
    private val activitySource: FileActivitySource,
    private val search: SearchRepository,
    private val storageSource: DeviceStorageSource,
) : ViewModel() {
    public val sources: StateFlow<List<SourceRow>> =
        folders
            .observeFolders()
            .map { buildSourceRows(it) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    public val library: StateFlow<LibraryStatus> = sync.status
    public val indexing: StateFlow<IndexingStatus> = indexingSource.status

    /**
     * Committed Visual coverage, the same fact the Search coverage line and Settings read. The
     * runtime ledger in [indexing] is pass progress; it reads zero until the runtime answers, so it
     * must never be the number under "Photo understanding". Null until the catalog reports.
     */
    public val coverage: StateFlow<SearchCoverage?> =
        search
            .observeCoverage()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val activitySeen = kotlinx.coroutines.flow.MutableStateFlow(false)

    public val activity: StateFlow<List<FileActivity>> =
        activitySource
            .observeRecent(ACTIVITY_LIMIT)
            .onEach { activitySeen.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** False before the first answer: "no recent activity" is a fact, not a loading state. */
    public val activityLoaded: StateFlow<Boolean> = activitySeen

    /** The one device-storage fact Settings → Library reads too; never a second measurement. */
    public val storage: StateFlow<DeviceStorage?> = storageSource.storage

    /** Free space changes: re-measure on resume, off the main thread, through the shared owner. */
    public fun refresh() {
        sync.refreshAccess()
        viewModelScope.launch { storageSource.refresh() }
    }

    /** One control outcome the screen turns into a toast; the kinds are the copy's owners. */
    public sealed interface IndexingControlEvent {
        public data object Failed : IndexingControlEvent

        public data object Resumed : IndexingControlEvent
    }

    private val indexingControlChannel =
        kotlinx.coroutines.channels.Channel<IndexingControlEvent>(
            kotlinx.coroutines.channels.Channel.BUFFERED
        )
    public val indexingControlEvents: kotlinx.coroutines.flow.Flow<IndexingControlEvent> =
        indexingControlChannel.receiveAsFlow()

    /**
     * Low priority: opening photos stays fast while understanding catches up. The data layer bounds
     * the native acknowledgement; success confirms with [IndexingControlEvent.Resumed] because a
     * resumed background pass looks identical to a stalled one.
     */
    public fun resumeIndexing() {
        viewModelScope.launch {
            val event =
                if (indexingControl.resume() is app.luma.core.common.Outcome.Failure)
                    IndexingControlEvent.Failed
                else IndexingControlEvent.Resumed
            indexingControlChannel.send(event)
        }
    }

    public fun finishActivity(id: Long) {
        viewModelScope.launch { activitySource.finish(id) }
    }

    private companion object {
        const val ACTIVITY_LIMIT = 20
    }
}

@Composable
public fun SourcesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenRecentlyDeleted: () -> Unit = {},
    viewModel: SourcesViewModel = metroViewModel(),
) {
    val vm = viewModel
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose {}
    }
    val sources by vm.sources.collectAsStateWithLifecycle()
    val activityLoaded by vm.activityLoaded.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Configuration-aware: a locale change while this screen is open must change the snackbar copy,
    // and the effect restarts with the new resources (lint LocalContextGetResourceValueCall).
    val resources = LocalResources.current
    val snackbar = remember { LumaSnackbarHostState() }
    LaunchedEffect(vm, snackbar, resources) {
        vm.indexingControlEvents.collect { event ->
            val failed = event == SourcesViewModel.IndexingControlEvent.Failed
            snackbar.show(
                message =
                    resources.getString(
                        if (failed) R.string.folders_indexing_control_failed
                        else R.string.folders_indexing_resumed
                    ),
                tone = if (failed) LumaSnackbarTone.Error else LumaSnackbarTone.Neutral,
            )
        }
    }
    val manageAccess =
        remember(context) {
            {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    Box(modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        Column(Modifier.fillMaxSize()) {
            LumaTopAppBar(
                title = stringResource(R.string.folders_sources_title),
                onBack = onBack,
                backContentDescription = stringResource(R.string.folders_back),
            )
            // Single column capped at 720dp (adaptive-layouts section 7).
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                val listState = rememberLazyListState()
                LazyColumn(
                    Modifier.widthIn(max = 720.dp)
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .lumaScrollIndicator(listState),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item(key = "storage", contentType = 0) { StorageRow(vm.storage) }
                    items(sources, key = { it.key }, contentType = { 1 }) { SourceStatusRow(it) }
                    item(key = "access", contentType = 2) {
                        AccessRow(vm.library, manageAccess)
                    }
                    item(key = "indexing", contentType = 3) {
                        IndexingRow(vm.indexing, vm.coverage, vm::resumeIndexing)
                    }
                    item(key = "activity-title", contentType = 4) {
                        SectionLabel(stringResource(R.string.folders_recent_activity))
                    }
                    item(key = "activity", contentType = 5) {
                        ActivityList(vm.activity, activityLoaded, vm::finishActivity)
                    }
                    item(key = "trash-title", contentType = 4) {
                        SectionLabel(stringResource(R.string.folders_recently_deleted))
                    }
                    item(key = "trash", contentType = 6) {
                        TrashCapabilityRow(sources, onOpenRecentlyDeleted)
                    }
                }
            }
        }
        LumaSnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(bottom = 16.dp),
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    LumaText(
        text,
        style = LumaTheme.typography.section,
        modifier = Modifier.padding(start = 24.dp, top = 20.dp, bottom = 4.dp),
        maxLines = 1,
    )
}

/** Reads its own flow: free space is the only thing here that changes while the screen is open. */
@Composable
private fun StorageRow(storage: StateFlow<DeviceStorage?>) {
    val info by storage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val i = info
    val status =
        if (i == null) stringResource(R.string.folders_storage_reading)
        else
            stringResource(
                R.string.folders_storage_status,
                Formatter.formatShortFileSize(context, i.freeBytes),
                Formatter.formatShortFileSize(context, i.totalBytes),
            )
    Column(Modifier.padding(horizontal = 16.dp)) {
        LumaStatusRow(
            title = stringResource(R.string.folders_storage_internal),
            status = status,
            icon = LumaIcons.Phone,
        )
        if (i != null && i.totalBytes > 0) {
            val usedBytes = (i.totalBytes - i.freeBytes).coerceAtLeast(0L)
            val used = (usedBytes.toFloat() / i.totalBytes).coerceIn(0f, 1f)
            LumaLinearProgress(
                progress = { used },
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                contentDescription =
                    stringResource(
                        R.string.folders_storage_used,
                        Formatter.formatShortFileSize(context, usedBytes),
                        Formatter.formatShortFileSize(context, i.totalBytes),
                    ),
            )
        }
    }
}

@Composable
private fun SourceStatusRow(row: SourceRow) {
    val res = LocalContext.current.resources
    val fmt = remember { NumberFormat.getInstance() }
    val status =
        if (row.available)
            res.getQuantityString(
                R.plurals.folders_source_status,
                row.itemCount,
                fmt.format(row.folderCount),
                fmt.format(row.itemCount),
            )
        else res.getString(R.string.folders_source_unavailable)
    Column(Modifier.padding(horizontal = 16.dp)) {
        LumaStatusRow(
            title = row.label,
            status = status,
            icon =
                when {
                    row.kind == SourceKind.SafTree || row.kind == SourceKind.Picked ->
                        LumaIcons.Folder
                    row.available -> LumaIcons.Phone
                    else -> LumaIcons.SdCard
                },
            // Unavailable storage is calm, never an error: the photos stay listed.
            tone = LumaStatusTone.Neutral,
            help =
                if (row.available) null
                else stringResource(R.string.folders_source_unavailable_help),
        )
    }
}

@Composable
private fun AccessRow(library: StateFlow<LibraryStatus>, onManage: () -> Unit) {
    val status by library.collectAsStateWithLifecycle()
    val text =
        stringResource(
            when (status.access) {
                MediaAccessLevel.Full -> R.string.folders_access_full
                MediaAccessLevel.Partial -> R.string.folders_access_partial
                MediaAccessLevel.None -> R.string.folders_access_none
            }
        )
    Column(Modifier.padding(horizontal = 16.dp)) {
        LumaStatusRow(
            title = stringResource(R.string.folders_access_title),
            status = text,
            icon = LumaIcons.Image,
            action = {
                if (status.access != MediaAccessLevel.Full) {
                    LumaButton(
                        text = stringResource(R.string.folders_manage_access),
                        onClick = onManage,
                        style = LumaButtonStyle.Secondary,
                        size = LumaButtonSize.Compact,
                    )
                }
            },
        )
    }
}

/** Reads the indexing status in this leaf only (coarse steps, at most ~4 Hz). */
@Composable
private fun IndexingRow(
    source: StateFlow<IndexingStatus>,
    coverage: StateFlow<SearchCoverage?>,
    onResume: () -> Unit,
) {
    val s by source.collectAsStateWithLifecycle()
    val cov by coverage.collectAsStateWithLifecycle()
    val fmt = remember { NumberFormat.getInstance() }
    val headline = stringResource(indexingHeadline(s))
    val counts =
        understandingCounts(cov)?.let {
            stringResource(
                R.string.folders_indexing_counts,
                fmt.format(it.indexed),
                fmt.format(it.total),
            )
        }
    val paused = s.phase == IndexingPhase.Paused || s.phase == IndexingPhase.Waiting
    Column(Modifier.padding(horizontal = 16.dp)) {
        LumaStatusRow(
            title = stringResource(R.string.folders_indexing_title),
            status = headline,
            icon = LumaIcons.Sparkle,
            help = counts,
            tone = if (paused) LumaStatusTone.Paused else LumaStatusTone.Neutral,
            action = {
                if (paused) {
                    LumaButton(
                        text = stringResource(R.string.folders_indexing_resume),
                        onClick = onResume,
                        style = LumaButtonStyle.Secondary,
                        size = LumaButtonSize.Compact,
                    )
                }
            },
        )
    }
}

/**
 * What "Photo understanding" may count: committed Visual embeddings out of the accessible photos,
 * from the same [SearchCoverage] the Search coverage line shows. Null while coverage has not
 * reported, for an empty library, and while photo understanding is off (the headline already says
 * that; "0 of N" next to "Needs your permission" would read as a failure).
 */
internal data class UnderstandingCounts(val indexed: Int, val total: Int)

internal fun understandingCounts(coverage: SearchCoverage?): UnderstandingCounts? {
    if (coverage == null) return null
    val visual: SearchSpaceCoverage = coverage.space(IndexSpace.Visual)
    if (!visual.consented) return null
    val total = visual.total.coerceAtLeast(0)
    if (total <= 0) return null
    return UnderstandingCounts(visual.indexed.coerceIn(0, total), total)
}

internal fun indexingHeadline(s: IndexingStatus): Int =
    when (s.phase) {
        IndexingPhase.Idle -> R.string.folders_indexing_idle
        IndexingPhase.Running -> R.string.folders_indexing_running
        IndexingPhase.FinishingNow -> R.string.folders_indexing_finishing
        IndexingPhase.Complete -> R.string.folders_indexing_complete
        IndexingPhase.Paused -> R.string.folders_indexing_paused
        IndexingPhase.Waiting ->
            when (s.waitingFor) {
                WaitReason.Charger -> R.string.folders_wait_charger
                WaitReason.BatteryLow -> R.string.folders_wait_battery
                WaitReason.PowerSaver -> R.string.folders_wait_power_saver
                WaitReason.Thermal -> R.string.folders_wait_thermal
                WaitReason.DeviceInUse -> R.string.folders_wait_in_use
                WaitReason.Model -> R.string.folders_wait_model
                WaitReason.Consent -> R.string.folders_wait_consent
                WaitReason.Storage -> R.string.folders_wait_storage
                null -> R.string.folders_indexing_paused
            }
    }

@Composable
private fun ActivityList(
    source: StateFlow<List<FileActivity>>,
    loaded: Boolean,
    onFinish: (Long) -> Unit,
) {
    val list by source.collectAsStateWithLifecycle()
    if (!loaded) {
        // The first file-activity answer is one read away; a skeleton row is honest, while the
        // empty copy would be a claim the app cannot make yet.
        Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
            LumaSkeletonLine(width = 180.dp)
            Spacer(Modifier.height(10.dp))
            LumaSkeletonLine(width = 120.dp, height = 8.dp)
        }
        return
    }
    if (list.isEmpty()) {
        LumaText(
            stringResource(R.string.folders_activity_empty),
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        return
    }
    Column {
        for (a in list) {
            ActivityRow(a, onFinish)
            LumaDivider(inset = 24.dp)
        }
    }
}

@Composable
private fun ActivityRow(a: FileActivity, onFinish: (Long) -> Unit) {
    val res = LocalContext.current.resources
    val fmt = remember { NumberFormat.getInstance() }
    val text =
        remember(a, res) {
            val destination = a.destinationLabel.orEmpty()
            if (a.interrupted) {
                res.getString(
                    when (a.kind) {
                        FileActivityKind.Copy -> R.string.folders_activity_copy_stopped
                        else -> R.string.folders_activity_move_stopped
                    },
                    destination,
                    fmt.format(a.done),
                    fmt.format(a.total),
                )
            } else {
                val plural =
                    when (a.kind) {
                        FileActivityKind.Move -> R.plurals.folders_msg_moved
                        FileActivityKind.Copy -> R.plurals.folders_msg_copied
                        FileActivityKind.Trash -> R.plurals.folders_msg_trashed
                        FileActivityKind.Restore -> R.plurals.folders_msg_restored
                        FileActivityKind.DeleteForever -> R.plurals.folders_msg_deleted_forever
                    }
                if (a.kind == FileActivityKind.Move || a.kind == FileActivityKind.Copy)
                    res.getQuantityString(plural, a.total, fmt.format(a.total), destination)
                else res.getQuantityString(plural, a.total, fmt.format(a.total))
            }
        }
    LumaListRow(
        title = text,
        trailing = {
            if (a.interrupted) {
                LumaButton(
                    text =
                        stringResource(
                            R.string.folders_activity_finish,
                            fmt.format(a.total - a.done),
                        ),
                    onClick = { onFinish(a.id) },
                    style = LumaButtonStyle.Secondary,
                    size = LumaButtonSize.Compact,
                )
            }
        },
    )
}

/** Trash reflects each source's real recovery capability; no source is promised a 30-day bin. */
@Composable
private fun TrashCapabilityRow(sources: List<SourceRow>, onOpen: () -> Unit) {
    val res = LocalContext.current.resources
    val text =
        remember(sources, res) {
            if (sources.isEmpty()) res.getString(R.string.folders_trash_capability_default)
            else
                sources.joinToString("\n") { s ->
                    res.getString(
                        if (s.hasTrash) R.string.folders_trash_capability_has
                        else R.string.folders_trash_capability_none,
                        s.label,
                    )
                }
        }
    LumaListRow(
        title = stringResource(R.string.folders_recently_deleted),
        supporting = text,
        leading = {
            LumaIconWell(LumaIcons.Trash, size = 40.dp)
        },
        showChevron = true,
        onClick = onOpen,
    )
}

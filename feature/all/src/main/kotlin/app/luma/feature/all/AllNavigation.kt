package app.luma.feature.all

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import app.luma.core.data.TimelineAnchor
import app.luma.core.data.api.ShareFacts
import app.luma.core.model.MediaAccessLevel
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.MediaSort
import app.luma.core.model.PhotoAction
import app.luma.core.model.PhotoSpace
import app.luma.core.model.TimelineItem
import app.luma.core.model.TimelineLayout
import app.luma.designsystem.component.LumaActionBar
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaRootScaffold
import app.luma.designsystem.component.LumaSearchField
import app.luma.designsystem.component.LumaSelectionTopBar
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.RootPaging
import app.luma.designsystem.component.rememberLumaRootInsets
import app.luma.designsystem.component.rootSwipeGuard
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.gesture.LumaGridDragSelection
import app.luma.designsystem.gesture.LumaGridGestureHandler
import app.luma.designsystem.gesture.lumaGridGestures
import app.luma.designsystem.gesture.lumaGridIndexAt
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.photo.photoActionConfirmBody
import app.luma.designsystem.photo.photoActionConfirmLabel
import app.luma.designsystem.photo.photoActionConfirmTitle
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaMotion
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.all.create.SelectionActionSheet
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.text.NumberFormat
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Navigation 3 key: the root All surface. */
@Serializable data object AllRoute : NavKey

/**
 * The Locked folder. A child task, not a fourth root: it replaces root chrome, has its own door,
 * and reuses the All screen with [GridSurface.Locked].
 */
@Serializable data object LockedRoute : NavKey

/** Resource id used by Macrobenchmark / Baseline Profile journeys. Keep in sync with :benchmark. */
const val ALL_GRID_TEST_TAG: String = "all_grid"

/**
 * All: every accessible photo and video in one stable, date-sectioned timeline (spec 01/02).
 *
 * @param dock the root dock, supplied by `:app`; hidden while selecting (selection replaces root
 *   chrome with batch actions).
 * @param debugTools optional extra controls for the View sheet (debug fixture seeding).
 * @param onOpenRecentlyDeleted opens the shared Recently deleted screen from View options; null
 *   hides the row (the photo-picker task has no library chrome).
 */
@Composable
fun AllScreen(
    onOpenMedia: (MediaId) -> Unit,
    modifier: Modifier = Modifier,
    dock: @Composable () -> Unit = {},
    debugTools: (@Composable ColumnScope.() -> Unit)? = null,
    viewModel: AllViewModel = metroViewModel(),
    picker: AllPhotoPicker? = null,
    onOpenMediaWithSort: ((MediaId, MediaSort) -> Unit)? = null,
    onFirstGrid: ((AllFirstGrid?) -> Unit)? = null,
    firstGridGhost: (Int) -> Boolean = { false },
    onOpenSettings: (() -> Unit)? = null,
    onMoreSettings: (() -> Unit)? = null,
    onOpenRecentlyDeleted: (() -> Unit)? = null,
    /**
     * Opens a selected photo in the viewer with the selection control. Null hides the tile's expand
     * affordance (photo-picker tasks have no viewer).
     */
    onOpenMediaInSelection: ((MediaId) -> Unit)? = null,
    /**
     * Opens the collage editor with an explicit photo set. Null hides the Collage creation on the
     * picker and Locked surfaces, where a collage would need a destination this screen does not
     * own.
     */
    onCreateCollage: ((List<Long>) -> Unit)? = null,
    /**
     * The selection, hoisted so the host can also show it in the viewer above this screen and so it
     * survives a process death with the grid that owns it. Defaults to a fresh saveable instance
     * for previews and tests.
     */
    selection: SelectionState = rememberSaveable(saver = SelectionState.Saver) { SelectionState() },
    /**
     * The photo the closing viewer last showed, plus the photo it was opened at. `:app` sets it the
     * moment the viewer's close animation starts, so the grid can be positioned while the viewer's
     * fade still covers it; All resolves it once and then clears it.
     */
    viewerReturn: ViewerReturnRequest? = null,
    onViewerReturnHandled: () -> Unit = {},
    /**
     * A tap on the already-active All tab. A non-zero token asks this root to animate its list to
     * the top; [onReselectHandled] consumes it. Sheets, dialogs, selection and picker tasks swallow
     * the request (they are not the list's surface) but still consume it.
     */
    reselectToken: Long = 0L,
    onReselectHandled: () -> Unit = {},
    /** The host's All / Folders / Explore swipe; null on picker tasks and non-root hosts. */
    paging: RootPaging? = null,
    /**
     * A tile is about to open the viewer: warm its preview decode (one shot, off Main) so it can
     * land during the open flight. Never called for a selection toggle or a long press, and null on
     * surfaces without a viewer. `:app` supplies it; All only knows the item.
     */
    onPrefetch: ((TimelineItem) -> Unit)? = null,
    /**
     * Host-built access recovery panel (the designed `accessPanelFor` + `AccessRecovery` path).
     * When non-null and no photos are visible, All renders it in the content slot instead of the
     * legacy permission panel. [onResult] hands the observed level back so the timeline refreshes.
     */
    accessPanel:
        (@Composable
        (access: MediaAccessLevel, onResult: (MediaAccessLevel) -> Unit) -> Unit)? =
        null,
    /**
     * True only in debug/benchmark/non-minified builds that carry the synthetic fixture source. The
     * fixture library needs no photo permission, so a seeded build must be able to show it without
     * turning the recovery panel into a wall; the catalog still owns the truth (rows > 0).
     */
    fixtureLibrary: Boolean = false,
    /** The Memories line in the scrolling header; `:app` supplies it only on the root All task. */
    memoriesLine: (@Composable () -> Unit)? = null,
    /**
     * Which media set this screen shows. The same composable, grid, selection, gestures and rail
     * run both; only the copy and the two scope-specific actions differ.
     */
    surface: GridSurface = GridSurface.Library,
    /** Leaves the Locked route. The door's Cancel/Back uses it; null on the library. */
    onExitLocked: (() -> Unit)? = null,
    /** Opens the Locked folder. Library only; null inside Locked. */
    onOpenLocked: (() -> Unit)? = null,
    /**
     * The host's first-use gate: it runs the Locked setup once and then calls [move]. All never
     * decides whether the explainer is due; it only reports the intent. Null runs [move] directly
     * (previews, tests and the picker task).
     */
    beforeMoveToLocked: ((move: () -> Unit) -> Unit)? = null,
    /** Reports a sort change so the host can open the viewer in the same order. */
    onSortChanged: ((MediaSort) -> Unit)? = null,
) {
    val vm = viewModel
    val window = vm.windowFor(surface)
    val grid = rememberLazyGridState()
    val snackbar = remember { LumaSnackbarHostState() }
    val scope = rememberCoroutineScope()
    CollectAllMessages(vm.messages, snackbar, vm::undo)
    AllConsentEffect(vm.consentRequests, vm::onConsentResult)
    // The ViewModel owns the saved density (Settings → Appearance writes the same key); the grid
    // adopts a pinch or sheet choice in the same frame and persists it in the background.
    val columns by vm.columns.collectAsStateWithLifecycle()
    val memory =
        rememberSaveable(saver = ScreenMemory.saver(grid, window, { vm.sort })) { ScreenMemory() }
    LaunchedEffect(vm, surface) { vm.onScreenStart(surface, memory.sort, memory.anchor) }

    // The door closes on process death by construction (the session is in memory) and here for
    // backgrounding or leaving the route. FLAG_SECURE covers the recents snapshot while inside.
    var lockedOpen by remember { mutableStateOf(false) }
    if (surface == GridSurface.Locked) {
        val activity = LocalContext.current.findActivity()
        val lifecycle = LocalLifecycleOwner.current
        DisposableEffect(activity, lifecycle) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) {
                    lockedOpen = false
                    vm.lockVault()
                }
            }
            lifecycle.lifecycle.addObserver(observer)
            onDispose {
                lifecycle.lifecycle.removeObserver(observer)
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                vm.lockVault()
            }
        }
    } else {
        // Entering the library never inherits a previous screen's secure flag.
        val activity = LocalContext.current.findActivity()
        DisposableEffect(activity) {
            onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
        }
    }
    // The viewer's close hand-off: one scroll, while its fade still covers the grid, so the grid is
    // already on the last-read photo when it becomes visible. Never per swipe. The row lands below
    // the status bar with a reveal margin, not flush against it. The same offset is used by the
    // settle-only follow while the viewer covers the grid, so the close flight's tile rect is
    // already the final resting rect (a scroll at close would invalidate that target).
    val windowInsets = rememberLumaRootInsets()
    val returnOffsetPx =
        with(LocalDensity.current) {
            viewerReturnScrollOffset(
                windowInsets.statusBar.roundToPx(),
                // One grid gutter: the row above the settled photo ends exactly at the status-bar
                // edge, so no clipped sliver leaks below the bar and the settled row rests just
                // inside it. A larger margin re-exposes the previous row under the bar.
                LumaTheme.layout.photoGrid.gutter.roundToPx(),
            )
        }
    // The one explicit-reveal pulse: a ring around the photo for about a second after "Show in All"
    // lands it, so the eye knows which tile the jump was for. The holder owns its timer off
    // composition; the tile reads the id through its own derived flag.
    val revealPulse = remember(scope) { RevealPulse(scope) }

    val pinch = remember { PinchState() }
    val controller = remember(grid, window, pinch) { LazyGridController(grid, window, pinch) }
    DisposableEffect(vm, controller) {
        vm.attach(controller)
        onDispose { vm.detach(controller) }
    }
    LifecycleResumeEffect(vm) {
        vm.refreshAccess()
        onPauseOrDispose {}
    }
    val pipeline = vm.thumbnails
    val firstGrid =
        remember(grid, window, pipeline, vm, returnOffsetPx) {
            AllFirstGridState(grid, window, pipeline) { id ->
                vm.followSettled(id, returnOffsetPx)
            }
        }
    DisposableEffect(firstGrid, onFirstGrid) {
        onFirstGrid?.invoke(firstGrid)
        onDispose { onFirstGrid?.invoke(null) }
    }
    LaunchedEffect(firstGrid, onFirstGrid) {
        if (onFirstGrid == null) return@LaunchedEffect
        // Only the first useful viewport is being probed: once every visible tile has pixels, the
        // 5 Hz sampler has nothing left to say and must not keep taking the thumbnail-cache lock
        // on the main thread for the life of the screen.
        do {
            firstGrid.sample(android.os.SystemClock.uptimeMillis())
            if (firstGrid.viewportCompletedAtMs != null) break
            delay(200)
        } while (true)
    }
    LaunchedEffect(grid, pipeline) {
        snapshotFlow { grid.isScrollInProgress || pinch.active }
            .distinctUntilChanged()
            .collect {
                pipeline.setInteracting(it)
                if (!it) vm.onGridIdle()
            }
    }

    val status by vm.status.collectAsStateWithLifecycle()
    val vaultCount by vm.vaultCount.collectAsState()
    val unlockMethod by vm.unlockMethod.collectAsState()
    val collections by vm.collectionOptions.collectAsStateWithLifecycle()
    val layout = window.layout
    SideEffect { selection.total = layout.mediaCount }
    // The sheet closes only after the catalog really holds the collection; closing optimistically
    // would
    // discard the selection before a failure could be explained.
    LaunchedEffect(vm) {
        vm.collectionCreated.collect { created ->
            // A write can finish after the owner has moved to a different selection. Only clear
            // the selection the write actually started from; never wipe a newer one.
            if (selection.changeToken == created.selectionToken) selection.clear()
        }
    }

    // Locked search is a filename filter over the locked set, not the library search surface.
    var lockedQuery by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(lockedQuery) {
        if (surface != GridSurface.Locked) return@LaunchedEffect
        delay(160)
        vm.setVaultQuery(lockedQuery)
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            vm.refreshAccess()
        }
    val requestAccess =
        remember(permissionLauncher) {
            { permissionLauncher.launch(vm.requestedPermissions) }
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

    val locale = LocalLocale.current.platformLocale
    val undated = stringResource(R.string.all_undated)
    val labels = remember(locale, undated) { DateLabels(locale, undated) }
    val revealMissing = stringResource(R.string.all_reveal_missing)
    // One request per viewer close or Details > Show in All. A deliberate reveal waits for the
    // timeline's first answer instead of dropping the request during Loading/Discovering: the All
    // ViewModel may be starting fresh after the viewer was opened from another surface.
    LaunchedEffect(
        viewerReturn,
        vm.ready,
        layout.mediaCount,
        layout.snapshotSeq,
        status.access,
        status.syncing,
        status.discoveryComplete,
        vm.newItemsPending,
    ) {
        val request = viewerReturn ?: return@LaunchedEffect
        if (
            request.revealAlways &&
                (!vm.ready ||
                    (layout.mediaCount == 0 && (status.syncing || !status.discoveryComplete)))
        )
            return@LaunchedEffect
        val applied = vm.revealOnReturn(request, returnOffsetPx)
        if (
            !applied &&
                request.revealAlways &&
                vm.newItemsPending &&
                request.settledId > layout.snapshotSeq
        ) {
            // The photo is newer than the layout All is showing (the viewer was opened from a
            // folder, person or search before All applied its pending inserts). Apply them once,
            // keep the request, and retry when the new snapshot lands. The id test is exact: a
            // photo missing for any other reason never moves an unrelated grid.
            vm.showNewItems()
            return@LaunchedEffect
        }
        if (request.revealAlways) {
            if (applied) {
                revealPulse.show(request.settledId)
            } else {
                snackbar.show(revealMissing)
            }
        }
        onViewerReturnHandled()
    }
    val view = LocalView.current
    val haptics = LumaTheme.haptics
    val motion = LumaTheme.motion
    val photoLabel = stringResource(R.string.all_photo)
    val videoLabel = stringResource(R.string.all_video)
    val currentOpen by rememberUpdatedState(onOpenMedia)
    val currentSortedOpen by rememberUpdatedState(onOpenMediaWithSort)
    val currentPicker by rememberUpdatedState(picker)
    val currentOpenInSelection by rememberUpdatedState(onOpenMediaInSelection)
    val currentPrefetch by rememberUpdatedState(onPrefetch)
    // The one day sweep for this screen: one clock every cell of a taken or dropped day reads in
    // draw, so the day arrives as one motion instead of a pop of independent springs.
    val daySweep = remember { DaySweep() }
    var sweepJob by remember { mutableStateOf<Job?>(null) }
    val inFlightDays = remember { HashMap<Int, Job>() }
    val actions =
        remember(window, selection, pipeline, photoLabel, videoLabel, picker != null) {
            CellActions(
                window = window,
                selection = selection,
                pipeline = pipeline,
                sweep = daySweep,
                onOpen = {
                    val task = currentPicker
                    if (task == null) {
                        // Tap to read: warm the preview before the viewer entry exists, so the
                        // develop can land during the flight. Selection taps never come here.
                        currentPrefetch?.invoke(it)
                        val sortedOpen = currentSortedOpen
                        if (sortedOpen != null) sortedOpen(it.id, vm.sort) else currentOpen(it.id)
                    } else if (it.kind == MediaKind.Image) {
                        if (task.multiple) selection.start(it.id.value)
                        else task.onSelected(listOf(it.id))
                    }
                },
                onToggle = {
                    if (currentPicker != null && it.kind != MediaKind.Image) return@CellActions
                    val nowSelected = !selection.isSelected(it.id.value)
                    selection.set(it.id.value, nowSelected)
                    haptics.perform(
                        view,
                        if (nowSelected) LumaHapticEvent.SelectionOn
                        else LumaHapticEvent.SelectionOff,
                    )
                    selection.exitIfEmpty()
                },
                photoLabel = photoLabel,
                videoLabel = videoLabel,
                // Consume a held press so releasing it cannot accidentally choose a photo.
                onLongClick = if (picker != null) ({}) else null,
                secure = surface == GridSurface.Locked,
                onExpand =
                    if (picker == null) {
                        { item ->
                            currentOpenInSelection?.let { open ->
                                // The viewer keeps selection mode alive whatever happens inside it,
                                // so Back lands on a grid that is still selecting.
                                selection.makeSticky()
                                currentPrefetch?.invoke(item)
                                open(item.id)
                            }
                        }
                    } else null,
            )
        }

    var showViewOptions by rememberSaveable { mutableStateOf(false) }
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    // A confirmation is transient and pinned to the exact ids it described when it opened: process
    // recreation keeps the selection, not a dialog the user had not confirmed.
    var pendingTrash by remember { mutableStateOf<PendingTrash?>(null) }
    var pendingLockedDelete by remember { mutableStateOf<LongArray?>(null) }
    var pendingLockedMoveOut by remember { mutableStateOf<LongArray?>(null) }
    var shareRequest by remember { mutableStateOf<ShareRequest?>(null) }
    var returnTarget by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    // ---- The day pivot (research: "the day closes") ------------------------------------------
    // The header under selection is the handle for its day. Taking it resolves that day's ids
    // against the layout the header was under, adds them in one change, and sweeps the rings down
    // from the header; dropping it removes exactly those ids and sweeps them back up. The
    // selection model is untouched: holds are ids in the one id set.
    val onToggleDay: (Int) -> Unit = { dayIndex ->
        val current = window.layout
        if (dayIndex in 0 until current.dayCount) {
            val day = current.day(dayIndex)
            val held = selection.holdFor(day)
            if (held != null) {
                val changed =
                    changedOrdinals(
                        held.startOrdinal,
                        held.ids,
                        selection::isSelected,
                        want = false,
                    )
                val windowStart = held.sweepStart(current)
                selection.releaseHold(held)
                inFlightDays.remove(dayIndex)?.cancel()
                haptics.perform(view, LumaHapticEvent.SelectionOff)
                if (windowStart != null) {
                    sweepJob?.cancel()
                    daySweep.begin(
                        windowStart,
                        held.ids.size,
                        columns,
                        changed,
                        rise = false,
                    )
                    sweepJob = launchSweep(scope, daySweep, motion)
                }
                // Same rule as a tapped tile: a selection that empties leaves the mode.
                selection.exitIfEmpty()
            } else if (!selection.allSelected) {
                // A second tap while the day is still resolving means "never mind".
                val pending = inFlightDays.remove(dayIndex)
                if (pending != null && pending.isActive) {
                    pending.cancel()
                    // A cold second press may have opened the mode with nothing in it yet.
                    selection.exitIfEmpty()
                } else {
                    // The cold-grid long press opens the mode immediately, so Back and the close
                    // control are live while the day resolves. A no-op while already selecting.
                    selection.begin()
                    inFlightDays[dayIndex] = scope.launch {
                        // Resident ids need no query at all; that is the ordinary case,
                        // because the header is on screen with its photos.
                        val ids = vm.dayIdsNow(current, dayIndex) ?: vm.dayIds(current, dayIndex)
                        // The mode ended or the grid moved on since the tap: this answer is
                        // for a surface the user is no longer looking at.
                        if (!selection.active) return@launch
                        if (window.layout !== current) {
                            selection.exitIfEmpty()
                            return@launch
                        }
                        if (ids.isEmpty()) {
                            selection.exitIfEmpty()
                            return@launch
                        }
                        val start = current.mediaStart(dayIndex)
                        val changed =
                            changedOrdinals(start, ids, selection::isSelected, want = true)
                        selection.hold(
                            DayHold(
                                day = day,
                                startOrdinal = start,
                                ids = ids,
                                snapshotSeq = current.snapshotSeq,
                            )
                        )
                        haptics.perform(view, LumaHapticEvent.SelectionOn)
                        sweepJob?.cancel()
                        daySweep.begin(start, ids.size, columns, changed, rise = true)
                        sweepJob = launchSweep(scope, daySweep, motion)
                    }
                }
            }
        }
    }

    // Leaving selection mode (Back, the cross, the last photo): a take still in flight must not
    // paint rings onto photos that are no longer selected, so it stops. A *drop* is allowed to
    // finish — it is drawing the selection away from a day that is already gone, which is exactly
    // the moment the day lets go. A day still resolving never lands.
    LaunchedEffect(selection.active) {
        if (!selection.active) {
            if (daySweep.rising) {
                sweepJob?.cancel()
                daySweep.cancel()
            }
            inFlightDays.values.forEach(Job::cancel)
            inFlightDays.clear()
        }
    }

    BackHandler(enabled = selection.active && picker == null) { selection.clear() }
    BackHandler(enabled = picker != null) { picker?.onCancel?.invoke() }
    // A selection that empties (or is cancelled) can never leave a stale confirmation behind.
    LaunchedEffect(selection.active) {
        if (!selection.active) pendingTrash = null
    }
    // Reselect: animate to the top, but never move a list under a sheet, dialog, picker or batch
    // selection. The token is consumed either way, so it cannot fire later on a different surface.
    LaunchedEffect(reselectToken) {
        if (reselectToken == 0L) return@LaunchedEffect
        val blocked =
            picker != null ||
                selection.active ||
                showViewOptions ||
                showDatePicker ||
                pendingTrash != null
        if (!blocked) grid.animateScrollToItem(0)
        onReselectHandled()
    }

    // Geometry: cell size from the grid width, recomputed only on rotation or density change.
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    var gridWidth by remember { mutableIntStateOf(0) }
    val cellPx =
        remember(gridWidth, columns, density) {
            with(density) {
                if (gridWidth == 0) 0
                else
                    ((gridWidth - 2 * OUTER_INSET.toPx() - (columns - 1) * GUTTER.toPx()) / columns)
                        .roundToInt()
            }
        }
    val gestures =
        remember(grid, window, selection, pinch, view, haptics, scope) {
            AllGestureHandler(grid, window, selection, pinch, view, haptics, scope) {
                next,
                anchorIndex,
                anchorTop ->
                vm.setColumns(next)
                grid.requestScrollToItem(anchorIndex, -anchorTop)
            }
        }
    SideEffect {
        gestures.layout = layout
        gestures.columns = columns
        gestures.gridWidth = gridWidth
        gestures.density = density.density
    }
    // The gesture node is remembered for the screen's life; only its callbacks change, so a
    // selection update mid-drag can never restart the pointer recognizer.
    val gestureHandler = remember { LumaGridGestureHandler() }
    // Keep the tile under the finger until a long-press range has settled.
    var selectingByDrag by remember { mutableStateOf(false) }
    gestureHandler.onLongPress = { index ->
        val entering = !selection.active
        gestures.onLongPress(index).also { selectingByDrag = entering && it }
    }
    gestureHandler.onDragSelect = gestures::onDragSelect
    gestureHandler.onDragSelectEnd = {
        gestures.onDragSelectEnd()
        selectingByDrag = false
    }
    gestureHandler.onPinchStart = gestures::onPinchStart
    gestureHandler.onPinch = gestures::onPinch
    gestureHandler.onPinchEnd = gestures::onPinchEnd
    // One modifier chain for the life of the screen: recompositions never rebuild gesture nodes.
    val gridModifier =
        remember(grid, gestureHandler, pinch, picker != null) {
            Modifier.fillMaxSize()
                .onSizeChanged { gridWidth = it.width }
                .graphicsLayer {
                    scaleX = pinch.scale
                    scaleY = pinch.scale
                    transformOrigin = pinch.origin
                }
                .then(
                    if (picker == null) {
                        Modifier.lumaGridGestures(grid, gestureHandler)
                    } else Modifier
                )
        }

    val mode by
        remember(vm, surface) {
            derivedStateOf {
                if (surface == GridSurface.Locked) {
                    when {
                        !vm.ready || !vm.densityLoaded -> ContentMode.Loading
                        window.layout.mediaCount > 0 -> ContentMode.Grid
                        else -> ContentMode.Empty
                    }
                } else {
                    when {
                        // Density is a stored fact: the grid must not lay out at a guess and
                        // reflow.
                        !vm.ready || !vm.densityLoaded -> ContentMode.Loading
                        window.layout.mediaCount > 0 -> ContentMode.Grid
                        status.access == MediaAccessLevel.None -> ContentMode.Permission
                        status.syncing || !status.discoveryComplete -> ContentMode.Discovering
                        else -> ContentMode.Empty
                    }
                }
            }
        }

    // Root chrome: the dock, its clearance and every window inset come from LumaRootScaffold. A
    // selection or the photo picker replaces the dock with its action bar; the top bar is a Column
    // sibling above the grid, so the first row can never slide under it.
    // Root swipe gate: no picker task, no batch selection, no sheet/dialog; a grid drag or fling
    // already owns the pointer (the recognizer locks vertical), and the dock is the visual bridge.
    var gridPress by remember { mutableStateOf(0L) }
    var selectionClearance by remember { mutableStateOf(0.dp) }
    val pagingEnabled =
        picker == null &&
            !selection.active &&
            !showViewOptions &&
            !showDatePicker &&
            pendingTrash == null
    // Keep the grid bridge alive for viewer returns while local sheets own input.
    SideEffect { firstGrid.invitationAllowed.value = pagingEnabled && surface == GridSurface.Library }
    LumaRootScaffold(
        modifier = modifier,
        dock = dock,
        dockVisible = surface == GridSurface.Library && picker == null && !selection.active,
        snackbar = snackbar,
        // Only an explicit root switch owns the body arrival; child returns stay at rest.
        // All has no local body scope to animate.
        arrivalKey = null,
        swipe =
            if (surface == GridSurface.Library)
                paging?.swipe(pagingEnabled, grid.isScrollInProgress || pinch.active)
            else null,
        overlays = {
            ViewOptionsSheet(
                visible = showViewOptions,
                columns = columns,
                sort = vm.sort,
                onColumns = { next ->
                    val anchorIndex = grid.firstVisibleItemIndex
                    vm.setColumns(next)
                    grid.requestScrollToItem(anchorIndex)
                },
                onSort = { next ->
                    vm.selectSort(next)
                    onSortChanged?.invoke(next)
                },
                onDismiss = { showViewOptions = false },
                debugTools = debugTools,
                onMoreSettings =
                    onMoreSettings?.let { navigate ->
                        {
                            showViewOptions = false
                            navigate()
                        }
                    },
                onOpenRecentlyDeleted =
                    onOpenRecentlyDeleted
                        ?.takeIf { surface == GridSurface.Library }
                        ?.let { navigate ->
                            {
                                showViewOptions = false
                                navigate()
                            }
                        },
                recentlyDeletedCount = vm.trashCount,
                onOpenLocked =
                    onOpenLocked
                        ?.takeIf { surface == GridSurface.Library }
                        ?.let { navigate ->
                            {
                                showViewOptions = false
                                navigate()
                            }
                        },
                lockedCount = vm.vaultCount,
            )
            DatePickerSheet(
                visible = showDatePicker,
                layout = layout,
                labels = labels,
                onPick = { dayIndex ->
                    showDatePicker = false
                    returnTarget = grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset
                    grid.requestScrollToItem(
                        AllViewModel.FIRST_TIMELINE_INDEX + layout.headerIndex(dayIndex)
                    )
                },
                onDismiss = { showDatePicker = false },
            )
            BackHandler(enabled = showViewOptions || showDatePicker) {
                showViewOptions = false
                showDatePicker = false
            }
        },
    ) { rootInsets ->
        if (surface == GridSurface.Locked && !lockedOpen) {
            VaultDoor(
                count = vaultCount,
                method = unlockMethod,
                onUnlocked = {
                    lockedOpen = true
                    vm.onVaultUnlocked()
                },
                onExit = { onExitLocked?.invoke() },
            )
            return@LumaRootScaffold
        }
        val clearance = if (picker == null && selection.active) selectionClearance else 0.dp
        val contentPadding = remember(rootInsets, clearance) {
            rootInsets.copy(
                contentBottom = maxOf(rootInsets.contentBottom, rootInsets.navigationBar + clearance)
            ).contentPadding(OUTER_INSET)
        }
        val hostPanel = accessPanel
        // A None grant takes precedence over stale catalog rows: revocation while running must
        // show the recovery panel, not photos the app can no longer read. Partial only takes over
        // when nothing is selected (PartialNone); partial-with-photos keeps the grid.
        val showHostPanel =
            surface == GridSurface.Library &&
                vm.ready &&
                hostPanel != null &&
                when (status.access) {
                    // A fixture build may show its seeded synthetic rows without photo permission.
                    // With no rows it still falls through to the recovery panel.
                    MediaAccessLevel.None -> !(fixtureLibrary && window.layout.mediaCount > 0)
                    MediaAccessLevel.Partial -> window.layout.mediaCount == 0
                    MediaAccessLevel.Full -> false
                }
        when {
            showHostPanel ->
                androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                    if (picker == null)
                        AllTitle(
                            mediaCount = 0,
                            access = status.access,
                            onViewOptions = { showViewOptions = true },
                            onChooseMore = requestAccess,
                            onOpenSettings = onOpenSettings.takeUnless { selection.active },
                        )
                    Box(Modifier.weight(1f)) {
                        hostPanel?.invoke(status.access) { vm.refreshAccess() }
                    }
                }
            else ->
                when (mode) {
                    ContentMode.Loading,
                    ContentMode.Permission ->
                        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                            if (picker == null)
                                AllTitle(
                                    mediaCount = 0,
                                    access = status.access,
                                    onViewOptions = { showViewOptions = true },
                                    onChooseMore = requestAccess,
                                    onOpenSettings = onOpenSettings.takeUnless { selection.active },
                                )
                            if (mode == ContentMode.Permission)
                                Box(Modifier.weight(1f)) {
                                    PermissionPanel(
                                        onAllow = requestAccess,
                                        onSettings = openSettings,
                                    )
                                }
                            else {
                                // No catalog geometry exists yet. Show its contact-sheet shape
                                // immediately; the first-run handoff still owns its overlay above
                                // this screen and only receives real tiles through AllFirstGrid.
                                Box(
                                    Modifier.weight(1f)
                                        .fillMaxWidth()
                                        .padding(
                                            start = rootInsets.start,
                                            end = rootInsets.end,
                                            bottom = rootInsets.contentBottom,
                                        )
                                        .testTag("all_loading_grid")
                                ) {
                                    DiscoveringPlaceholder(columns)
                                }
                            }
                        }
                    else -> {
                        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                            // Child chrome laid out above content, never over it.
                            if (picker != null) {
                                LumaSelectionTopBar(
                                    title =
                                        if (picker.multiple)
                                            pluralStringResource(
                                                R.plurals.all_selected_count,
                                                selection.count,
                                                selection.count,
                                            )
                                        else stringResource(R.string.all_pick_photo),
                                    onClose = picker.onCancel,
                                    closeContentDescription =
                                        stringResource(R.string.all_cancel_selection),
                                )
                            } else if (surface == GridSurface.Locked) {
                                LockedTopBar(
                                    count = vaultCount,
                                    query = lockedQuery,
                                    onQuery = { lockedQuery = it },
                                    onExit = { onExitLocked?.invoke() },
                                )
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                TimelineGrid(
                                    layout = layout,
                                    state = grid,
                                    columns = columns,
                                    cellPx = cellPx,
                                    actions = actions,
                                    labels = labels,
                                    contentPadding = contentPadding,
                                    // Only the plain library grid runs under the status bar; the
                                    // picker, selection and Locked bars sit above this viewport.
                                    startInset =
                                        if (
                                            picker != null ||
                                                selection.active ||
                                                surface == GridSurface.Locked
                                        )
                                            0.dp
                                        else rootInsets.statusBar,
                                    // The date rail is the library's position indicator. The
                                    // picker, and a set too small for the rail, take the quiet
                                    // thumb instead. One position owner per viewport.
                                    showScrollIndicator =
                                        picker != null || layout.itemCount < MIN_ITEMS_FOR_RAIL,
                                    modifier =
                                        gridModifier
                                            .then(
                                                Modifier.onGloballyPositioned {
                                                    firstGrid.rootOffset = it.positionInRoot()
                                                    // Item offsets exclude the grid's content
                                                    // padding; the flight needs the real tile.
                                                    firstGrid.contentStart =
                                                        Offset(
                                                            with(density) {
                                                                contentPadding
                                                                    .calculateLeftPadding(
                                                                        layoutDirection
                                                                    )
                                                                    .toPx()
                                                            },
                                                            with(density) {
                                                                contentPadding
                                                                    .calculateTopPadding()
                                                                    .toPx()
                                                            },
                                                        )
                                                    firstGrid.revealTopPx =
                                                        -returnOffsetPx.toFloat()
                                                    firstGrid.cellPx = cellPx
                                                }
                                            )
                                            .pointerInput(firstGrid) {
                                                awaitPointerEventScope {
                                                    while (true) {
                                                        val event = awaitPointerEvent(
                                                            androidx.compose.ui.input.pointer
                                                                .PointerEventPass
                                                                .Initial
                                                        )
                                                        if (selection.active && event.changes.any { it.pressed && !it.previousPressed }) {
                                                            gridPress++
                                                        }
                                                        firstGrid.touchTime =
                                                            android.os.SystemClock.uptimeMillis()
                                                    }
                                                }
                                            },
                                    ghost = firstGridGhost,
                                    // The viewer's hole by media id, read here as well as in the
                                    // tile's draw so clearing it always redraws the tile.
                                    hiddenMediaId = firstGrid.hiddenMediaId,
                                    // The photo a deliberate "Show in All" just landed on wears one
                                    // quiet ring while the eye finds it; every other cell ignores
                                    // it.
                                    revealMediaId = revealPulse.mediaId,
                                    // The date header is the batch handle while selecting.
                                    onToggleDay = if (picker == null) onToggleDay else null,
                                    // The title item stays at index 0 so timeline indices never
                                    // shift; the
                                    // chrome above already consumes the bar's space.
                                    title = {
                                        if (surface == GridSurface.Locked) {
                                            if (mode == ContentMode.Empty) {
                                                LockedEmpty(
                                                    searching = lockedQuery.isNotBlank(),
                                                    onExit = { onExitLocked?.invoke() },
                                                )
                                            }
                                        } else if (picker == null && selection.active && !selectingByDrag) {
                                            Spacer(Modifier.height(rootInsets.statusBar + LumaTheme.layout.childAppBarHeight))
                                        } else if (picker == null) {
                                            // During a range gesture the shelf is inert but keeps its measured size.
                                            Box(
                                                Modifier.graphicsLayer {
                                                        alpha = if (selection.active) 0f else 1f
                                                    }
                                                    // The photographic header is not a paging
                                                    // surface: a horizontal drag that begins on the
                                                    // title, the Memories shelf or the gap between
                                                    // them belongs to that region, not to All ↔
                                                    // Folders ↔ Explore.
                                                    .rootSwipeGuard()
                                                    .then(
                                                        if (selection.active) {
                                                            Modifier.pointerInput(Unit) {
                                                                    detectTapGestures {}
                                                                }
                                                                .clearAndSetSemantics {}
                                                        } else Modifier
                                                    )
                                            ) {
                                                TitleBlock(
                                                    vm = vm,
                                                    layout = layout,
                                                    onViewOptions = { showViewOptions = true },
                                                    onChooseMore = requestAccess,
                                                    onOpenSettings =
                                                        onOpenSettings.takeUnless {
                                                            selection.active
                                                        },
                                                    columns = columns,
                                                    showDiscovery = mode,
                                                    memoriesLine = memoriesLine,
                                                )
                                            }
                                        }
                                    },
                                )
                                if (mode == ContentMode.Grid && picker == null) {
                                    if (!selection.active) {
                                        PrefetchEffect(
                                            grid,
                                            window,
                                            pipeline,
                                            columns,
                                            cellPx,
                                            secure = surface == GridSurface.Locked,
                                        )
                                        // The compact form of the day header: it takes over only
                                        // once the real header has scrolled away, stays while the
                                        // date is off screen, and opens the picker.
                                        val datePillShown =
                                            remember(grid, layout, density) {
                                                val headerGonePx =
                                                    with(density) { 28.dp.roundToPx() }
                                                derivedStateOf {
                                                    val first = grid.firstVisibleItemIndex
                                                    if (first <= 0) return@derivedStateOf false
                                                    val index =
                                                        first - AllViewModel.FIRST_TIMELINE_INDEX
                                                    if (index < 0 || index >= layout.itemCount)
                                                        return@derivedStateOf false
                                                    if (!layout.isHeader(index)) true
                                                    else
                                                        grid.firstVisibleItemScrollOffset >
                                                            headerGonePx
                                                }
                                            }
                                        val datePillText =
                                            remember(layout, labels) {
                                                derivedStateOf {
                                                    if (layout.itemCount == 0) ""
                                                    else
                                                        labels.day(
                                                            dayAt(
                                                                layout,
                                                                grid.firstVisibleItemIndex,
                                                            )
                                                        )
                                                }
                                            }
                                        FloatingDatePill(
                                            text = { datePillText.value },
                                            shown = {
                                                datePillShown.value &&
                                                    !vm.newItemsPending &&
                                                    !pinch.active
                                            },
                                            onClick = { showDatePicker = true },
                                            modifier =
                                                Modifier.align(Alignment.TopCenter)
                                                    .statusBarsPadding()
                                                    .padding(top = 8.dp),
                                        )
                                        DensityReadout(
                                            columns = { pinch.previewColumns },
                                            shown = { pinch.active },
                                            modifier =
                                                Modifier.align(Alignment.TopCenter)
                                                    .statusBarsPadding()
                                                    .padding(top = 8.dp),
                                        )
                                    }
                                    // While a day is held the rail is the one place the
                                    // selection is expressed in the library's own coordinates:
                                    // it marks the day's interval and stops being a scrubber.
                                    val heldSpans = heldDaySpans(layout, selection)
                                    if (!selection.active || heldSpans.isNotEmpty()) {
                                        DateRail(
                                            layout = layout,
                                            grid = grid,
                                            labels = labels,
                                            pipeline = pipeline,
                                            columns = columns,
                                            heldSpans = heldSpans,
                                            scrubbable = !selection.active,
                                            onDeepJump = { index, offset ->
                                                returnTarget = index to offset
                                            },
                                            onOpenDatePicker = { showDatePicker = true },
                                            modifier =
                                                Modifier.statusBarsPadding()
                                                    .padding(
                                                        top = 96.dp,
                                                        bottom = rootInsets.contentBottom,
                                                    ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
        }

        // Selection chrome floats over the grid instead of taking a row above it. The grid keeps
        // its exact viewport and scroll offset, so opening selection can never move the photo
        // under the finger or turn a still press into a range.
        if (picker == null && selection.active) {
            LumaSelectionTopBar(
                // The count lives in the bottom sheet's own header, next to the actions it applies
                // to. Repeating it here would give the screen two sources for one fact.
                title = stringResource(R.string.all_selection_mode),
                onClose = selection::clear,
                closeContentDescription = stringResource(R.string.all_cancel_selection),
                modifier =
                    Modifier.align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(LumaTheme.colors.canvas)
                        // The bar floats over the grid: make its whole footprint a hit target
                        // so a tap between its controls cannot reach a photo underneath.
                        .pointerInput(Unit) { detectTapGestures {} },
                actions = {
                    Box(Modifier.padding(end = 8.dp)) {
                        LumaLinkButton(
                            stringResource(
                                if (selection.allSelected) R.string.all_deselect_all
                                else R.string.all_select_all
                            ),
                            onClick = {
                                if (selection.allSelected) selection.clear()
                                else selection.selectAll()
                            },
                        )
                    }
                },
            )
        }

        if (vm.newItemsPending && !selection.active && picker == null) {
            FloatingAction(
                text = stringResource(R.string.all_new_items),
                onClick = vm::showNewItems,
                modifier =
                    Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp),
            )
        }
        // The two bottom overlays never stack: the actionable snackbar wins while it is up.
        ReturnPillWhenIdle(
            snackbar = snackbar,
            target = returnTarget,
            onReturn = { (index, offset) ->
                returnTarget = null
                grid.requestScrollToItem(index, offset)
            },
            onExpire = { returnTarget = null },
            modifier =
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = rootInsets.contentBottom + 8.dp),
        )

        if (picker != null) {
            PickerChrome(picker, selection)
        } else if (selection.active) {
            SelectionActionSheet(
                gridPress = gridPress,
                onPeekHeight = { px -> selectionClearance = with(density) { px.toDp() } },
                selection = selection,
                space =
                    if (surface == GridSurface.Locked) PhotoSpace.Locked else PhotoSpace.Library,
                collections = collections,
                collectionBusy = vm.collectionBusy,
                creationsAllowed = surface == GridSurface.Library,
                collageAvailable = onCreateCollage != null,
                resolvePhotos = vm::collagePhotos,
                // The always-available way into the selection viewer, independent of cell density.
                // Same contract as the tile's expand affordance: the viewer keeps selection mode
                // alive whatever happens inside it, so Back lands on a grid still selecting.
                onOpen =
                    if (onOpenMediaInSelection != null) {
                        { id ->
                            selection.makeSticky()
                            currentOpenInSelection?.invoke(MediaId(id))
                        }
                    } else null,
                onShare = {
                    val ids = selection.explicitIds()
                    scope.launch {
                        if (ids.isEmpty()) return@launch
                        shareRequest =
                            ShareRequest(
                                ids = ids,
                                facts = vm.shareFacts(ids),
                                locked = surface == GridSurface.Locked,
                            )
                    }
                },
                onAddToCollection = { collection ->
                    vm.addSelectionToCollection(
                        collection,
                        selection.snapshot(),
                        layout,
                        selection.changeToken,
                    )
                },
                onCreateCollection = { name ->
                    vm.createCollection(name, selection.snapshot(), layout, selection.changeToken)
                },
                onCreateCollage = { ids ->
                    selection.clear()
                    onCreateCollage?.invoke(ids)
                },
                onMoveToLocked =
                    if (surface == GridSurface.Library) {
                        {
                            val ids = selection.explicitIds()
                            // The setup runs before anything leaves the grid, so cancelling it
                            // returns the owner to the same selection with the photo unmoved.
                            val perform = {
                                selection.clear()
                                vm.moveToLocked(ids)
                            }
                            beforeMoveToLocked?.invoke(perform) ?: perform()
                        }
                    } else null,
                onMoveOut =
                    if (surface == GridSurface.Locked) {
                        { pendingLockedMoveOut = selection.explicitIds() }
                    } else null,
                onDelete =
                    if (surface == GridSurface.Locked) {
                        { pendingLockedDelete = selection.explicitIds() }
                    } else null,
                // Pin both the ids and the layout the count came from, so a catalog change behind
                // the dialog can never widen a select-all.
                onTrash = { pendingTrash = PendingTrash(selection.snapshot(), layout) },
                trashEnabled = { !vm.trashing },
                onRetryCollections = vm::retryCollections,
            )
        }

        pendingTrash?.let { pending ->
            val n = pending.selection.count
            if (n <= 0) {
                // The selection emptied before the dialog could act: never leave it armed.
                SideEffect { pendingTrash = null }
            } else {
                PhotoActionConfirmDialog(
                    action = PhotoAction.Delete,
                    space = PhotoSpace.Library,
                    count = n,
                    icon = LumaIcons.Trash,
                    onConfirm = {
                        pendingTrash = null
                        vm.trashSelection(pending.selection, pending.layout)
                        selection.clear()
                    },
                    onDismiss = { pendingTrash = null },
                )
            }
        }

        pendingLockedDelete?.let { ids ->
            if (ids.isEmpty()) {
                SideEffect { pendingLockedDelete = null }
            } else {
                PhotoActionConfirmDialog(
                    action = PhotoAction.Delete,
                    space = PhotoSpace.Locked,
                    count = ids.size,
                    icon = LumaIcons.Trash,
                    onConfirm = {
                        pendingLockedDelete = null
                        vm.deleteFromLocked(ids)
                        selection.clear()
                    },
                    onDismiss = { pendingLockedDelete = null },
                )
            }
        }

        pendingLockedMoveOut?.let { ids ->
            if (ids.isEmpty()) {
                SideEffect { pendingLockedMoveOut = null }
            } else {
                PhotoActionConfirmDialog(
                    action = PhotoAction.MoveOutOfLocked,
                    space = PhotoSpace.Locked,
                    count = ids.size,
                    icon = LumaIcons.FolderFilled,
                    onConfirm = {
                        pendingLockedMoveOut = null
                        vm.moveOutOfLocked(ids)
                        selection.clear()
                    },
                    onDismiss = { pendingLockedMoveOut = null },
                )
            }
        }

        shareRequest?.let { request ->
            ShareReceiptSheet(
                visible = true,
                facts = request.facts,
                thumbnails = pipeline,
                locked = request.locked,
                onConfirm = {
                    shareRequest = null
                    scope.launch {
                        if (request.locked) {
                            context.shareFiles(vm.prepareLockedShare(request.ids))
                        } else {
                            val uris = vm.shareUris(request.ids)
                            if (uris.isNotEmpty()) context.share(uris)
                        }
                    }
                },
                onDismiss = { shareRequest = null },
            )
        }
    }
}

/**
 * Picker actions read only explicit IDs; the root selection and batch actions are never exposed.
 * The cancel bar is laid out above the grid by [LumaRootScaffold]; only the confirm action floats.
 */
@Composable
private fun BoxScope.PickerChrome(picker: AllPhotoPicker, selection: SelectionState) {
    if (picker.multiple) {
        LumaActionBar(
            modifier =
                Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
        ) {
            LumaButton(
                text = stringResource(R.string.all_use_photos),
                onClick = { picker.onSelected(selection.explicitIds().map(::MediaId)) },
                enabled = selection.count > 0,
            )
        }
    }
}

/** The exact selection and timeline snapshot the Trash dialog described when it opened. */
private class PendingTrash(val selection: SelectionSnapshot, val layout: TimelineLayout)

/** The pre-chooser receipt: what would leave, and whether it leaves Locked's protection. */
private class ShareRequest(
    val ids: LongArray,
    val facts: ShareFacts,
    val locked: Boolean,
)

private enum class ContentMode {
    Loading,
    Permission,
    Discovering,
    Empty,
    Grid,
}

@Composable
private fun TitleBlock(
    vm: AllViewModel,
    layout: TimelineLayout,
    onViewOptions: () -> Unit,
    onChooseMore: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    columns: Int,
    showDiscovery: ContentMode,
    memoriesLine: (@Composable () -> Unit)? = null,
) {
    val status by vm.status.collectAsStateWithLifecycle()
    androidx.compose.foundation.layout.Column {
        AllTitle(
            mediaCount = layout.mediaCount,
            access = status.access,
            onViewOptions = onViewOptions,
            onChooseMore = onChooseMore,
            onOpenSettings = onOpenSettings,
        )
        memoriesLine?.invoke()
        when (showDiscovery) {
            ContentMode.Discovering -> DiscoveringPlaceholder(columns)
            ContentMode.Empty ->
                EmptyPanel(limited = status.access == MediaAccessLevel.Partial, onChooseMore)
            else -> Unit
        }
    }
}

/**
 * The Locked header, always above the grid (a search field that scrolls away would make the
 * in-folder search undiscoverable). Back is the door out; the count is the catalog's own.
 */
@Composable
private fun LockedTopBar(
    count: Int,
    query: String,
    onQuery: (String) -> Unit,
    onExit: () -> Unit,
) {
    val numbers = remember { NumberFormat.getIntegerInstance() }
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaIconButton(
                icon = LumaIcons.ArrowBack,
                contentDescription = stringResource(R.string.all_cancel),
                onClick = onExit,
            )
            LumaText(
                stringResource(R.string.all_locked),
                style = LumaTheme.typography.display,
                modifier = Modifier.weight(1f),
            )
            LumaText(
                if (count > 0)
                    pluralStringResource(
                        R.plurals.all_locked_count,
                        count,
                        numbers.format(count),
                    )
                else stringResource(R.string.all_locked_empty_title),
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
            )
        }
        LumaSearchField(
            value = query,
            onValueChange = onQuery,
            placeholder = stringResource(R.string.all_locked_search),
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(8.dp))
    }
}

/** Empty Locked is not "no photos": it teaches the one move that fills it. */
@Composable
private fun LockedEmpty(searching: Boolean, onExit: () -> Unit) {
    LumaStatePanel(
        kind = app.luma.designsystem.component.LumaStateKind.Empty,
        title =
            stringResource(
                if (searching) R.string.all_locked_search_empty else R.string.all_locked_empty_title
            ),
        body = if (searching) null else stringResource(R.string.all_locked_empty_body),
        material = app.luma.designsystem.component.LumaStateMaterial.None,
        modifier = Modifier.fillMaxWidth(),
        action =
            if (searching) null
            else {
                {
                    LumaButton(
                        text = stringResource(R.string.all_locked_choose),
                        onClick = onExit,
                        style = LumaButtonStyle.Secondary,
                    )
                }
            },
    )
}

private fun android.content.Context.findActivity(): Activity? {
    var current: android.content.Context? = this
    while (current is android.content.ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

/** The shared confirmation for a destructive or scope-changing photo action. */
@Composable
private fun PhotoActionConfirmDialog(
    action: PhotoAction,
    space: PhotoSpace,
    count: Int,
    icon: ImageVector,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = photoActionConfirmTitle(action, space, count) ?: return
    LumaDialog(
        title = title,
        body = photoActionConfirmBody(action, space),
        confirmLabel = photoActionConfirmLabel(action, space).orEmpty(),
        dismissLabel = stringResource(app.luma.designsystem.R.string.photo_action_cancel),
        icon = icon,
        destructive = action == PhotoAction.Delete,
        onConfirm = onConfirm,
        onDismissRequest = onDismiss,
    )
}

/**
 * Shows [ReturnPill] only while no snackbar is up. The read lives in this leaf so the snackbar
 * coming and going does not recompose the grid chrome.
 */
@Composable
private fun ReturnPillWhenIdle(
    snackbar: LumaSnackbarHostState,
    target: Pair<Int, Int>?,
    onReturn: (Pair<Int, Int>) -> Unit,
    onExpire: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (snackbar.current == null) {
        ReturnPill(target = target, onReturn = onReturn, onExpire = onExpire, modifier = modifier)
    }
}

/** "Back to where you were" after a deep date jump; disappears after a few seconds. */
@Composable
private fun ReturnPill(
    target: Pair<Int, Int>?,
    onReturn: (Pair<Int, Int>) -> Unit,
    onExpire: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (target == null) return
    LaunchedEffect(target) {
        delay(RETURN_VISIBLE_MILLIS)
        onExpire()
    }
    FloatingAction(
        text = stringResource(R.string.all_back_to_where),
        onClick = { onReturn(target) },
        modifier = modifier,
    )
}

/** Private share copies become one-shot readable FileProvider URIs. */
private fun android.content.Context.shareFiles(paths: List<String>) {
    val uris = paths.mapNotNull { path ->
        runCatching {
            androidx.core.content.FileProvider.getUriForFile(
                    this,
                    "$packageName.reference",
                    java.io.File(path),
                )
                .toString()
        }
            .getOrNull()
    }
    if (uris.isNotEmpty()) share(uris)
}

private fun android.content.Context.share(uris: List<String>) {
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

/**
 * Runs the one sweep clock: [LumaDurations.SELECTION] of shared progress, which every cell of the
 * day reads in draw. Reduced motion has no sweep at all — the day changes state and each tile keeps
 * the short fade it always has — so nothing travels and nothing is slower.
 */
private fun launchSweep(scope: CoroutineScope, sweep: DaySweep, motion: LumaMotion): Job? {
    if (motion.reduced) {
        sweep.finish()
        return null
    }
    return scope.launch {
        animate(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = tween(LumaDurations.SELECTION, easing = LumaEasing.Standard),
        ) { value, _ ->
            sweep.progress = value
        }
        sweep.finish()
    }
}

/** Bridges the ViewModel to the grid's scroll state (see [GridController]). */
private class LazyGridController(
    private val grid: LazyGridState,
    private val window: TimelineWindow,
    private val pinch: PinchState,
) : GridController {
    override fun anchor(): GridAnchor? = currentAnchor(grid, window)

    override fun isInteracting(): Boolean = grid.isScrollInProgress || pinch.active

    override fun headerOffsetPx(): Int =
        if (grid.firstVisibleItemIndex == 0) grid.firstVisibleItemScrollOffset else 0

    override fun isAtTop(): Boolean =
        grid.firstVisibleItemIndex <= AllViewModel.FIRST_TIMELINE_INDEX &&
            grid.firstVisibleItemScrollOffset < 8

    override fun scrollTo(gridIndex: Int, offsetPx: Int) =
        grid.requestScrollToItem(gridIndex, offsetPx)
}

/** The media item at (or right after) the first visible grid row, as a sort-independent anchor. */
internal fun currentAnchor(grid: LazyGridState, window: TimelineWindow): GridAnchor? {
    val layout = window.layout
    if (layout.mediaCount == 0) return null
    val first = grid.firstVisibleItemIndex - AllViewModel.FIRST_TIMELINE_INDEX
    if (first < 0) return null
    val index = first.coerceAtMost(layout.itemCount - 1)
    var ordinal = layout.mediaOrdinalAt(index)
    if (ordinal < 0) ordinal = layout.mediaStart(layout.dayIndexAtItem(index))
    val item: TimelineItem = window.peek(ordinal) ?: return null
    return GridAnchor(
        TimelineAnchor(item.id.value, item.day, item.sortKey),
        offsetPx = grid.firstVisibleItemScrollOffset,
    )
}

/**
 * What survives process death: the sort and the photo the user was looking at. The anchor is
 * computed at save time from the live grid, so nothing is written while scrolling.
 */
@Stable
private class ScreenMemory(val sort: MediaSort? = null, val anchor: GridAnchor? = null) {
    companion object {
        fun saver(grid: LazyGridState, window: TimelineWindow, sort: () -> MediaSort) =
            Saver<ScreenMemory, LongArray>(
                save = {
                    val a = currentAnchor(grid, window)
                    if (a == null) longArrayOf(sort().ordinal.toLong())
                    else
                        longArrayOf(
                            sort().ordinal.toLong(),
                            a.anchor.mediaId,
                            a.anchor.day.toLong(),
                            a.anchor.sortKey,
                            a.offsetPx.toLong(),
                        )
                },
                restore = { v ->
                    ScreenMemory(
                        sort = MediaSort.entries.getOrNull(v[0].toInt()),
                        anchor =
                            if (v.size < 5) null
                            else GridAnchor(TimelineAnchor(v[1], v[2].toInt(), v[3]), v[4].toInt()),
                    )
                },
            )
    }
}

/** Live pinch transform, read only in the grid's graphicsLayer. */
@Stable
internal class PinchState {
    var scale by mutableFloatStateOf(1f)
    var origin by mutableStateOf(TransformOrigin.Center)
    /** True between pinch start and end; read only by the density readout. */
    var active by mutableStateOf(false)
    /** The stop the grid is actually on. Changes only when a commit lands. */
    var previewColumns by mutableIntStateOf(DEFAULT_COLUMNS)
}

/**
 * Drag-to-select and pinch-to-density. Selection works on ids from the resident window (cells under
 * a finger are always loaded). Pinch zooms the grid layer continuously and commits a new column
 * count at thresholds, re-anchoring the photo under the fingers; the layer then eases back to 1
 * from the equivalent scale, so the change reads as one continuous zoom.
 */
private class AllGestureHandler(
    private val grid: LazyGridState,
    private val window: TimelineWindow,
    private val selection: SelectionState,
    private val pinch: PinchState,
    private val view: android.view.View,
    private val haptics: app.luma.designsystem.theme.LumaHaptics,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val commitColumns: (columns: Int, anchorIndex: Int, anchorTop: Int) -> Unit,
) {
    var layout: TimelineLayout = TimelineLayout.Empty
    var columns = DEFAULT_COLUMNS
    var gridWidth = 0
    var density = 1f

    private val drag =
        LumaGridDragSelection().apply {
            idAt = { index ->
                val ordinal = ordinalAt(index)
                if (ordinal < 0) null else window.peek(ordinal)?.id?.value
            }
            isSelected = selection::isSelected
            setSelected = selection::set
            onBegin = { id ->
                haptics.perform(view, LumaHapticEvent.SelectionStart)
                // A cold press enters the mode; on a live selection the range logic owns the
                // toggles so the anchor is not selected twice.
                if (!selection.active) selection.start(id)
            }
            onEnd = { if (selection.count == 0) selection.clear() }
        }

    private var accumulated = 1f
    private var committed = 1f

    private fun ordinalAt(gridIndex: Int): Int {
        val i = gridIndex - AllViewModel.FIRST_TIMELINE_INDEX
        if (i < 0 || i >= layout.itemCount) return -1
        return layout.mediaOrdinalAt(i)
    }

    fun onLongPress(index: Int): Boolean = drag.begin(index)

    fun onDragSelect(index: Int) = drag.move(index)

    fun onDragSelectEnd() = drag.end()

    fun onPinchStart(centroid: Offset) {
        accumulated = 1f
        committed = 1f
        pinch.previewColumns = columns
        pinch.active = true
        setOrigin(centroid)
    }

    fun onPinch(zoom: Float, centroid: Offset) {
        accumulated *= zoom
        setOrigin(centroid)
        val visual = accumulated / committed
        val i = DENSITIES.indexOf(columns)
        when {
            visual > COMMIT_RATIO && i > 0 -> commit(DENSITIES[i - 1], centroid)
            visual < 1f / COMMIT_RATIO && i in 0 until DENSITIES.size - 1 ->
                commit(DENSITIES[i + 1], centroid)
        }
        pinch.scale = (accumulated / committed).coerceIn(MIN_SCALE, MAX_SCALE)
    }

    fun onPinchEnd() {
        pinch.active = false
        val from = pinch.scale
        if (from == 1f) return
        // Ease the layer back to rest (transform only; nothing re-lays out).
        scope.launch { animate(from, 1f) { v, _ -> pinch.scale = v } }
    }

    private fun setOrigin(centroid: Offset) {
        val w = grid.layoutInfo.viewportSize.width.coerceAtLeast(1)
        val h = grid.layoutInfo.viewportSize.height.coerceAtLeast(1)
        pinch.origin = TransformOrigin(centroid.x / w, centroid.y / h)
    }

    private fun commit(next: Int, centroid: Offset) {
        val old = columns
        val hit = lumaGridIndexAt(grid, centroid)
        val info = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.index == hit }
        if (info != null && gridWidth > 0) {
            val inset = 8f * density
            val gutter = 4f * density
            val newSize = (gridWidth - 2 * inset - (next - 1) * gutter) / next
            val fy = (centroid.y - info.offset.y) / info.size.height.coerceAtLeast(1)
            val newTop = centroid.y - fy * newSize
            commitColumns(next, info.index, newTop.roundToInt())
        } else {
            commitColumns(next, grid.firstVisibleItemIndex, 0)
        }
        columns = next
        committed *= old.toFloat() / next
        // One quiet tick per stop, the same grammar as the rail's detents. The readout names the
        // stop in the product's own words; the tick confirms it without becoming a notification.
        pinch.previewColumns = next
        haptics.perform(view, LumaHapticEvent.Detent)
    }
}

private const val COMMIT_RATIO = 1.22f
private const val MIN_SCALE = 0.6f
private const val MAX_SCALE = 1.7f
private const val RETURN_VISIBLE_MILLIS = 6_000L

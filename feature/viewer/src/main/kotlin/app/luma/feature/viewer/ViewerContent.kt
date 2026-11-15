package app.luma.feature.viewer

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.flowWithLifecycle
import app.luma.core.data.api.CollectionsRepository
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.NormPoint
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.chrome.ViewerActionColumn
import app.luma.feature.viewer.chrome.ViewerBottomBar
import app.luma.feature.viewer.chrome.ViewerBottomScrim
import app.luma.feature.viewer.chrome.ViewerCornerCaption
import app.luma.feature.viewer.chrome.ViewerFloatingActions
import app.luma.feature.viewer.chrome.ViewerSelectionPill
import app.luma.feature.viewer.chrome.ViewerTopBar
import app.luma.feature.viewer.chrome.ViewerTopScrim
import app.luma.feature.viewer.cutout.CutoutActionBar
import app.luma.feature.viewer.cutout.CutoutActions
import app.luma.feature.viewer.cutout.CutoutCollectionSheet
import app.luma.feature.viewer.cutout.CutoutContour
import app.luma.feature.viewer.cutout.CutoutController
import app.luma.feature.viewer.cutout.CutoutHintController
import app.luma.feature.viewer.cutout.CutoutHintGlow
import app.luma.feature.viewer.cutout.CutoutHintPhase
import app.luma.feature.viewer.cutout.CutoutHintUi
import app.luma.feature.viewer.cutout.CutoutPhase
import app.luma.feature.viewer.cutout.CutoutRender
import app.luma.feature.viewer.cutout.CutoutUi
import app.luma.feature.viewer.details.DetailsActions
import app.luma.feature.viewer.details.MediaDetails
import app.luma.feature.viewer.details.ViewerDetailsLayer
import app.luma.feature.viewer.details.ViewerDetailsPane
import app.luma.feature.viewer.details.ViewerDetailsProgress
import app.luma.feature.viewer.details.ViewerDetailsSource
import app.luma.feature.viewer.image.ViewerImageLoader
import app.luma.feature.viewer.image.ViewerPhoto
import app.luma.feature.viewer.pager.ViewerPageGestureHandler
import app.luma.feature.viewer.pager.ViewerPagerAnchor
import app.luma.feature.viewer.pager.ViewerWindow
import app.luma.feature.viewer.pager.viewerPageGestures
import app.luma.feature.viewer.text.TextSelectionController
import app.luma.feature.viewer.text.TextSelectionOverlay
import app.luma.feature.viewer.text.TextUi
import app.luma.feature.viewer.transition.ViewerFlight
import app.luma.feature.viewer.transition.ViewerHole
import app.luma.feature.viewer.transition.ViewerMotion
import app.luma.feature.viewer.transition.ViewerPhase
import app.luma.feature.viewer.transition.ViewerReturnTarget
import app.luma.feature.viewer.video.ViewerPlayer
import app.luma.feature.viewer.video.ViewerVideoControls
import app.luma.feature.viewer.video.ViewerVideoSurface
import app.luma.feature.viewer.video.rememberViewerPlayer
import app.luma.feature.viewer.zoom.ViewerZoomState
import app.luma.feature.viewer.zoom.fitRect
import app.luma.feature.viewer.zoom.orientedWidth
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Discrete viewer layouts (adaptive-layouts.md "Viewer"); the continuous size never recomposes. */
enum class ViewerLayout {
    /** Phone portrait and Medium: mock 09, details as the Story sheet. */
    Portrait,
    /** Phone landscape: action column on the end edge, Info as a side pane. */
    Landscape,
    /** Expanded and wider: floating action pill, Info as a 360dp pushing side pane. */
    Expanded;

    val usesPane: Boolean
        get() = this != Portrait

    companion object {
        fun of(widthDp: Float, heightDp: Float): ViewerLayout =
            when {
                widthDp >= 840f -> Expanded
                widthDp > heightDp && heightDp < 480f -> Landscape
                else -> Portrait
            }
    }
}

/**
 * The viewer, stateless over its data: a keyed pager of full-screen media with zoom, drag to
 * dismiss, the lens open/close, chrome, actions, details (sheet or side pane) and predictive back.
 *
 * Phase discipline (CLAUDE.md): gesture and animation values live in [ViewerMotion],
 * [ViewerZoomState], [ViewerDetailsProgress] and the pane's [Animatable] and are read only in
 * layout or graphicsLayer lambdas. This composable recomposes when the window, the settled page,
 * the favourite flag or a coarse state (chrome shown, details open, phase, layout class) changes;
 * never per frame.
 *
 * [onNavigate] carries every hand-off out of the viewer (editor, person, folder...). [onBack] lets
 * the viewer own Back (predictive back, close animation); it is called after the close lands.
 * [returnTarget] is the grid's tile bounds by id for the shared-element open and close; without it
 * the viewer fades in and out.
 */
@Composable
fun ViewerContent(
    window: ViewerWindow,
    initialId: MediaId,
    favourite: Boolean,
    images: ViewerImageLoader,
    detailsSource: ViewerDetailsSource,
    onPageSettled: (MediaId) -> Unit,
    onToggleFavourite: () -> Unit,
    onNavigate: (ViewerDestination) -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    returnTarget: ViewerReturnTarget? = null,
    /**
     * The close animation is starting (before the canvas fades). The host uses it to put the grid
     * it is covering into its final position, so the return never shows a jump.
     */
    onCloseStarted: (moveGrid: Boolean) -> Unit = {},
    startWithDetails: Boolean = false,
    animateOpen: Boolean = true,
    detailsActions: DetailsActions = DetailsActions.None,
    onOpenAiSetup: () -> Unit = {},
    snackbar: LumaSnackbarHostState = remember { LumaSnackbarHostState() },
    layoutOverride: ViewerLayout? = null,
    selecting: Boolean = false,
    selection: ViewerSelection? = null,
    /** Subject cutout state machine (ViewModel-owned). Null in previews: the gesture is inert. */
    cutout: CutoutController? = null,
    /** The automatic-subject hint (ViewModel-owned). Null in previews: no glow, no inference. */
    hint: CutoutHintController? = null,
    /** Collection repository for the cutout's "Add to collection" sheet. */
    collections: CollectionsRepository? = null,
) {
    val density = LocalDensity.current
    val reduced = LumaTheme.motion.reduced
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val context = LocalContext.current
    val haptics = LumaTheme.haptics
    val motion = remember { ViewerMotion(density.density, reduced, scope) }
    // What the grid under the viewer is asked for: hide a tile only for a real flight, follow a
    // settled page once, nothing after the close. Pure and unit tested (ViewerFlightTest).
    val flight = remember(reduced) { ViewerFlight(reduced) }
    // One holder for the shared-element hole. It is cleared when the close lands and when the
    // viewer entry is disposed by any route, so a tile can never stay hidden.
    val hole = remember(returnTarget) { ViewerHole(returnTarget) }
    DisposableEffect(hole) { onDispose { hole.clear() } }
    val details = remember {
        ViewerDetailsProgress(ViewerDetailsProgress.TRAVEL_DP * density.density, reduced)
    }
    val zooms = remember { HashMap<Long, ViewerZoomState>() }
    val pagerState =
        rememberPagerState(initialPage = window.indexOf(initialId).coerceAtLeast(0)) {
            window.size
        }
    var viewport by remember { mutableStateOf(Size.Zero) }
    var currentId by remember { mutableStateOf(initialId) }
    var moreOpen by remember { mutableStateOf(false) }
    var paneOpen by remember { mutableStateOf(false) }
    val currentBack by rememberUpdatedState(onBack)
    val currentCloseStarted by rememberUpdatedState(onCloseStarted)
    val currentSettled by rememberUpdatedState(onPageSettled)
    val currentWindow by rememberUpdatedState(window)
    // True while the pager is being moved by us. Plain field on purpose: it is read and written on
    // the main thread only, and it must not recompose anything.
    val reanchoring = remember { booleanArrayOf(false) }
    val player = rememberViewerPlayer()
    val cutoutState =
        remember(cutout) {
            cutout?.state ?: kotlinx.coroutines.flow.MutableStateFlow(CutoutUi())
        }
    val cutoutUi by cutoutState.collectAsStateWithLifecycle(CutoutUi())
    val hintState =
        remember(hint) {
            hint?.ui ?: kotlinx.coroutines.flow.MutableStateFlow(CutoutHintUi())
        }
    val hintUi by hintState.collectAsStateWithLifecycle(CutoutHintUi())
    val textController = remember { TextSelectionController(scope) }
    val textUi by textController.state.collectAsStateWithLifecycle(TextUi.Idle)
    var collectionOpen by remember { mutableStateOf(false) }
    // One file-side action at a time: a double tap must not write two PNGs or open two choosers.
    var cutoutBusy by remember { mutableStateOf(false) }
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    // The carried photo lifts by 2% when a mask lands; read only in graphicsLayer, snapped under
    // reduced motion. The photo stays opaque: no wash, no dim.
    val lift = remember { Animatable(1f) }
    LaunchedEffect(cutoutUi.phase) {
        val target = if (cutoutUi.phase == CutoutPhase.Ready) 1.02f else 1f
        if (reduced) lift.snapTo(target)
        else lift.animateTo(target, spring(Spring.DampingRatioNoBouncy, ViewerMotion.CARRY))
    }
    val cutoutActive =
        cutoutUi.phase == CutoutPhase.Working ||
            cutoutUi.phase == CutoutPhase.Ready ||
            cutoutUi.phase == CutoutPhase.Failed
    val textActive = textUi !is TextUi.Idle

    DisposableEffect(cutout, view) {
        cutout?.onDetected = { haptics.perform(view, LumaHapticEvent.Detent) }
        onDispose { cutout?.onDetected = null }
    }
    // The hint's residency hold lives exactly as long as this viewer.
    DisposableEffect(hint) {
        hint?.onViewerEnter()
        onDispose { hint?.onViewerExit() }
    }
    // A hint is quiet: never on a zoomed/paging page, never over details, never while a
    // selection is being made. The controller re-checks on its own before asking the runtime.
    LaunchedEffect(hint, details.isOpen, paneOpen, selecting, motion.phase, pagerState.isScrollInProgress) {
        val open = details.isOpen || paneOpen
        hint?.hintsAllowed =
            !open && !selecting && motion.phase == ViewerPhase.Open && !pagerState.isScrollInProgress
        if (open || selecting || motion.phase != ViewerPhase.Open) hint?.cancel()
    }
    // Details › Text › Select text. The overlay reads the same source, then the sheet gets out of
    // the way so the boxes sit on the photo.
    LaunchedEffect(detailsActions, detailsSource) {
        detailsActions.textSelectionRequests().collect { id ->
            val item = currentWindow.items.firstOrNull { it.id == id } ?: return@collect
            if (paneOpen) paneOpen = false else details.snapTo(0f)
            textController.open(item, detailsSource)
        }
    }
    // A page drag ends any cutout or text overlay; both are about the photo under them.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.isScrollInProgress }
            .collect { scrolling ->
                if (scrolling) {
                    cutout?.dismiss()
                    hint?.cancel()
                    textController.close()
                }
            }
    }
    // Layout class from the window: derived, so a resize inside one class emits nothing.
    val windowInfo = LocalWindowInfo.current
    val windowLayout by
        remember(windowInfo, density) {
            derivedStateOf {
                val s = windowInfo.containerSize
                if (s.width <= 0 || s.height <= 0) ViewerLayout.Portrait
                else ViewerLayout.of(s.width / density.density, s.height / density.density)
            }
        }
    val viewerLayout = layoutOverride ?: windowLayout

    val current: MediaItem? =
        window.items.getOrNull(window.indexOf(currentId))
            ?: ViewerPagerAnchor.replacement(window, pagerState.currentPage)

    LaunchedEffect(current?.id, motion.phase) {
        if (motion.phase == ViewerPhase.Open) current?.let { hint?.onSettled(it) }
    }

    // The first successful lift retires the hint for the whole library.
    LaunchedEffect(cutoutUi.phase) {
        if (cutoutUi.phase == CutoutPhase.Ready) hint?.onLifted()
    }

    motion.onClosed = {
        hole.clear()
        currentBack?.invoke()
    }
    motion.onClosing = { moveGrid -> currentCloseStarted(moveGrid) }
    motion.onArmedChanged = { armed ->
        if (armed) haptics.perform(view, LumaHapticEvent.ScrubEnter)
    }

    fun openInfo() {
        if (viewerLayout.usesPane) paneOpen = true else scope.launch { details.open() }
    }

    fun toggleInfo() {
        if (viewerLayout.usesPane) paneOpen = !paneOpen
        else scope.launch { if (details.isOpen) details.close() else details.open() }
    }

    /**
     * Keep the pager on the anchored media id.
     *
     * The window is not static: it starts as the opened item and grows in front of it (newer items
     * are prepended) and is trimmed behind it, which moves the anchor's *index* without moving the
     * pager. So a window change re-anchors by id before anything can be adopted; a page the user
     * settled on adopts a new anchor. Those two rules, and nothing else, decide what is on screen.
     */
    LaunchedEffect(pagerState) {
        var lastWindow: ViewerWindow? = null
        var first = true
        snapshotFlow {
            Triple(currentWindow, pagerState.settledPage, pagerState.isScrollInProgress)
        }
            .collect { (window, page, scrolling) ->
                // A drag owns the page until it settles; re-anchoring under the finger would fight
                // it, and so would any grid work (the settle at the end is the only report).
                if (!ViewerPagerAnchor.mayFollow(scrolling)) return@collect
                val windowChanged = window !== lastWindow
                lastWindow = window
                val anchored = window.indexOf(currentId)
                if (anchored < 0) {
                    // The anchor left the collection (deleted, access revoked): adopt the neighbour
                    // that took its place and let the host follow it.
                    val next = ViewerPagerAnchor.replacement(window, page) ?: return@collect
                    first = false
                    if (next.id == currentId) return@collect
                    zooms[currentId.value]?.reset(null, animated = false)
                    cutout?.dismiss()
                    hint?.cancel()
                    textController.close()
                    currentId = next.id
                    currentSettled(next.id)
                    flight.onSettle(next.id.value)?.let { returnTarget?.ensureVisible(it) }
                    hint?.onSettled(next)
                    return@collect
                }
                if (windowChanged) {
                    val target =
                        ViewerPagerAnchor.pageFor(window, currentId, pagerState.currentPage)
                    if (target != null) {
                        reanchoring[0] = true
                        try {
                            pagerState.scrollToPage(target)
                        } finally {
                            reanchoring[0] = false
                        }
                        first = false
                        return@collect
                    }
                }
                val adopt =
                    ViewerPagerAnchor.mayAdopt(
                        settledPage = page,
                        anchoredPage = anchored,
                        reanchoring = reanchoring[0],
                        firstObservation = first,
                    )
                first = false
                if (!adopt) return@collect
                val item = window.items.getOrNull(page) ?: return@collect
                zooms[currentId.value]?.reset(null, animated = false)
                if (item.id != currentId) {
                    cutout?.dismiss()
                    hint?.cancel()
                    textController.close()
                }
                currentId = item.id
                currentSettled(item.id)
                // One follow per settled page: the grid brings this tile into its laid-out window
                // while it is covered, so the close flight has a rect to land on. Never per drag.
                flight.onSettle(item.id.value)?.let { returnTarget?.ensureVisible(it) }
                hint?.onSettled(item)
            }
    }
    // The open: grow from the tile in the frame the viewport is known.
    LaunchedEffect(viewport) {
        if (viewport == Size.Zero) return@LaunchedEffect
        motion.setViewport(viewport.width, viewport.height)
        if (motion.phase != ViewerPhase.Opening) return@LaunchedEffect
        val item = current ?: return@LaunchedEffect
        if (!animateOpen) {
            motion.snapOpen()
        } else {
            val tile = returnTarget?.boundsOf(item.id.value)
            // The hole exists only for a flight: with no rect (or reduced motion) the viewer fades
            // and the tile must stay drawn.
            hole.show(flight.onOpen(item.id.value, tile))
            motion.open(tile, with(density) { TILE_CORNER.toPx() }, fitRect(viewport, item))
        }
        if (startWithDetails) {
            if (viewerLayout.usesPane) paneOpen = true else details.snapTo(1f)
        }
    }
    // Rotating with details open keeps it open in the other form (sheet <-> pane).
    LaunchedEffect(viewerLayout) {
        if (viewerLayout.usesPane && details.isOpen) {
            details.snapTo(0f)
            paneOpen = true
        } else if (!viewerLayout.usesPane && paneOpen) {
            paneOpen = false
            details.snapTo(1f)
        }
    }
    // Immersive viewing: system bars follow the chrome, and their icons follow the viewer's theme.
    ViewerSystemBars(hidden = !motion.chromeShown && motion.phase == ViewerPhase.Open)

    val detailsOpen = details.isOpen || paneOpen
    val detailsEngaged = details.isEngaged
    val interactive by remember {
        derivedStateOf {
            motion.chromeShown && motion.phase == ViewerPhase.Open && details.value < 0.4f
        }
    }

    fun landingTarget(item: MediaItem): Rect? {
        val atRest = item.id == initialId || returnTarget?.isAtRest(item.id.value) == true
        return if (atRest) returnTarget?.boundsOf(item.id.value) else null
    }

    fun prepareHole(item: MediaItem, target: Rect?) {
        // A null target is a fade: clear any hole from the open, never leave a blank tile.
        if (target != null) hole.show(flight.onClose(item.id.value, target)) else hole.clear()
    }

    fun close() {
        if (textActive) return textController.close()
        if (cutoutActive) {
            hint?.cancel()
            return cutout?.dismiss() ?: Unit
        }
        val item = current ?: return currentBack?.invoke() ?: Unit
        val fit = fitRect(viewport, item)
        // Land on the tile only when it is already at the return's resting line (or this is the
        // photo the viewer opened at). Otherwise hide nothing, fade, and let the host position the
        // grid with the reveal margin: a flight to a stale rect would land on the wrong row.
        val target = landingTarget(item)
        prepareHole(item, target)
        motion.close(
            fit = fit,
            zoom = zooms[item.id.value],
            target = target,
            moveGrid = target == null,
        )
    }

    PredictiveBackHandler(
        enabled =
            onBack != null && motion.phase != ViewerPhase.Closing && !cutoutActive && !textActive
    ) { events ->
        val closingPane = paneOpen
        val closingDetails = !closingPane && details.isOpen
        try {
            events.collect { e ->
                when {
                    closingPane -> Unit
                    // The print previews growing back toward fit.
                    closingDetails -> details.snapTo(1f - 0.35f * e.progress)
                    else ->
                        motion.backProgress(e.progress, e.swipeEdge == BackEventCompat.EDGE_LEFT)
                }
            }
            when {
                closingPane -> paneOpen = false
                closingDetails -> details.close()
                else -> close()
            }
        } catch (e: CancellationException) {
            when {
                closingPane -> Unit
                closingDetails -> scope.launch { details.open() }
                else -> motion.backCancelled()
            }
            throw e
        }
    }

    // The overlay owns Back while it is up; the viewer's own back (and its predictive animation)
    // resumes as soon as it is gone. This is composed after the predictive handler on purpose.
    BackHandler(enabled = cutoutActive || textActive) {
        when {
            textActive -> textController.close()
            else -> {
                hint?.cancel()
                cutout?.dismiss()
            }
        }
    }

    // Side pane: slides with translationX (240ms, opacity-free); the photo re-fits once.
    val paneShift = remember { Animatable(0f) }
    LaunchedEffect(paneOpen) {
        paneShift.animateTo(
            if (paneOpen) 1f else 0f,
            tween(if (reduced) 0 else PANE_MS, easing = LumaEasing.Standard),
        )
    }
    val paneComposed by remember {
        derivedStateOf { paneShift.value > 0f || paneShift.targetValue > 0f }
    }
    val paneWidth = if (viewerLayout == ViewerLayout.Expanded) PANE_EXPANDED else PANE_LANDSCAPE
    val paneWidthPx = with(density) { paneWidth.roundToPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Box(
        modifier
            .fillMaxSize()
            // Keyboard model (adaptive-layouts.md 8.3): the handler sits above the focus target.
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val item = current
                when (e.key) {
                    Key.DirectionLeft,
                    Key.DirectionRight -> {
                        if (detailsOpen && !viewerLayout.usesPane) return@onKeyEvent false
                        val forward = (e.key == Key.DirectionRight) != rtl
                        val target = pagerState.currentPage + if (forward) 1 else -1
                        if (target in 0 until pagerState.pageCount)
                            scope.launch { pagerState.animateScrollToPage(target) }
                        true
                    }
                    Key.F -> {
                        onToggleFavourite()
                        true
                    }
                    Key.S -> {
                        // Same verb as the pill; only meaningful in a selection context.
                        if (selecting && selection != null && item != null) {
                            val now = selection.toggle(item.id.value)
                            haptics.perform(
                                view,
                                if (now) LumaHapticEvent.ToggleOn else LumaHapticEvent.ToggleOff,
                            )
                        }
                        selecting && selection != null
                    }
                    Key.E -> {
                        item?.let {
                            when (it.kind) {
                                MediaKind.Image -> onNavigate(ViewerDestination.Editor(it.id))
                                MediaKind.Video -> onNavigate(ViewerDestination.VideoEditor(it.id))
                            }
                        }
                        true
                    }
                    Key.I -> {
                        toggleInfo()
                        true
                    }
                    Key.Escape -> {
                        when {
                            moreOpen -> moreOpen = false
                            paneOpen -> paneOpen = false
                            details.isOpen -> scope.launch { details.close() }
                            onBack != null -> close()
                        }
                        true
                    }
                    else -> false
                }
            }
            .focusRequester(focus)
            .focusable()
    ) {
        // Photo area: the whole window, or the window minus the pane while it is open.
        Box(
            Modifier.layout { measurable, constraints ->
                    val w =
                        if (paneOpen && viewerLayout.usesPane)
                            (constraints.maxWidth - paneWidthPx).coerceAtLeast(0)
                        else constraints.maxWidth
                    val placeable = measurable.measure(Constraints.fixed(w, constraints.maxHeight))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.placeRelative(0, 0)
                    }
                }
                .onSizeChanged { viewport = Size(it.width.toFloat(), it.height.toFloat()) }
        ) {
            // The canvas: fades with p, the dismiss drag and predictive back, revealing the grid.
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { alpha = motion.canvasAlpha() }
                    .background(LumaTheme.colors.canvas)
            )
            if (viewport != Size.Zero) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    key = { window.items[it].id.value },
                    beyondViewportPageCount = 1,
                    pageSpacing = 16.dp,
                    userScrollEnabled = !details.isOpen && motion.phase == ViewerPhase.Open,
                    flingBehavior =
                        PagerDefaults.flingBehavior(
                            pagerState,
                            snapAnimationSpec =
                                spring(Spring.DampingRatioNoBouncy, ViewerMotion.CARRY),
                        ),
                ) { page ->
                    val item = window.items[page]
                    val isCurrent = page == pagerState.settledPage
                    ViewerPage(
                        item = item,
                        isCurrent = isCurrent,
                        viewport = viewport,
                        images = images,
                        player = player,
                        motion = motion,
                        details = details,
                        detailsGesture = !viewerLayout.usesPane,
                        pagerState = pagerState,
                        zooms = zooms,
                        scope = scope,
                        canDismiss = onBack != null,
                        onOpenInfo = { openInfo() },
                        cutoutUi = if (cutoutUi.cutout?.mediaId == item.id) cutoutUi else null,
                        lift = { lift.value },
                        hintUi = if (isCurrent) hintUi else null,
                        onCutoutPoint = { point ->
                            if (cutout != null && !details.isOpen && !paneOpen && !selecting) {
                                hint?.pressInside(point)
                                cutout.request(item, point)
                            }
                        },
                        onPhotoDown = { point -> hint?.onPointerDown(point) },
                        onPhotoUp = { hint?.onPointerUp() },
                        onHintPassComplete = { hint?.onPassComplete() },
                        onDismiss = { vx, vy, zoom ->
                            // Only a committed dismiss runs this: the flight target and its hole
                            // are decided here, exactly as on Back (same rect, same target).
                            motion.endDrag(vx, vy, fitRect(viewport, item), zoom) {
                                val target = landingTarget(item)
                                prepareHole(item, target)
                                target
                            }
                        },
                    )
                }
            }

            // Cutout scrim: a tap anywhere outside the action bar cancels. It is above the pager
            // and below the bar, so paging and zoom are paused while the subject is lifted.
            if (cutoutActive && current != null && !details.isOpen && !paneOpen) {
                Box(
                    Modifier.matchParentSize().pointerInput(cutoutUi.generation) {
                        detectTapGestures(onTap = { cutout?.dismiss() })
                    }
                )
            }

            if (detailsEngaged && current != null && !viewerLayout.usesPane) {
                DetailsHost(
                    current,
                    detailsSource,
                    onGone = { scope.launch { details.close() } },
                ) { loaded ->
                    ViewerDetailsLayer(
                        item = current,
                        details = loaded,
                        progress = details,
                        photo = { m -> ViewerPhoto(current, images, null, true, m) },
                        onRequestClose = { scope.launch { details.close() } },
                        actions = detailsActions,
                        onNavigate = onNavigate,
                        onOpenAiSetup = onOpenAiSetup,
                    )
                }
            }

            if (current != null) {
                val chromeAlpha = remember { { motion.chromeAlpha(details.value) } }
                val context = LocalContext.current
                val title = remember(current.id, current.sortTimeMillis) { formatTitle(current) }
                // Images open the recipe editor; videos open the trim/mute/export editor.
                val canEdit = current.kind == MediaKind.Image || current.kind == MediaKind.Video
                // Actions resolve the photo at the moment they run, from the same id the pager is
                // anchored to. Sharing or editing after a swipe must never use the photo that was
                // on screen when the bar was composed.
                val currentItem by rememberUpdatedState(current)
                val onShare = {
                    share(context, currentItem)
                    Unit
                }
                val onEdit = {
                    when (currentItem.kind) {
                        MediaKind.Video -> onNavigate(ViewerDestination.VideoEditor(currentItem.id))
                        else -> onNavigate(ViewerDestination.Editor(currentItem.id))
                    }
                }
                val onFavourite = {
                    haptics.perform(
                        view,
                        if (favourite) LumaHapticEvent.ToggleOff else LumaHapticEvent.ToggleOn,
                    )
                    onToggleFavourite()
                }
                val videoControls: @Composable () -> Unit = {
                    if (current.kind == MediaKind.Video) {
                        // Hidden chrome stops the rail's frame loop (and the 4 Hz time label).
                        ViewerVideoControls(
                            player,
                            current,
                            Modifier.fillMaxWidth(),
                            visible = interactive,
                        )
                    }
                }
                // A constant, theme-owned fade under the chrome: the date/Back and the action bar
                // stay legible on white skies, documents and panoramas in both viewer themes. It
                // rides the chrome alpha, so hiding chrome hides the scrim with it.
                ViewerTopScrim(chromeAlpha, Modifier.align(Alignment.TopCenter))
                ViewerBottomScrim(
                    if (cutoutActive) ({ 0f }) else chromeAlpha,
                    Modifier.align(Alignment.BottomCenter),
                )
                when (viewerLayout) {
                    ViewerLayout.Portrait -> {
                        ViewerTopBar(
                            title = title,
                            subtitle = null,
                            alpha = chromeAlpha,
                            interactive = interactive,
                            onBack = { close() },
                            onTitleClick = { openInfo() },
                            onMore = { moreOpen = true },
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                        if (!cutoutActive) {
                            ViewerBottomBar(
                                favourite = favourite,
                                alpha = chromeAlpha,
                                interactive = interactive,
                                canEdit = canEdit,
                                onShare = onShare,
                                onEdit = onEdit,
                                onFavourite = onFavourite,
                                onMore = { moreOpen = true },
                                modifier = Modifier.align(Alignment.BottomCenter),
                                above = videoControls,
                            )
                        }
                    }
                    ViewerLayout.Landscape -> {
                        // Back top-start; the date bottom-start; actions down the end edge.
                        ViewerTopBar(
                            title = "",
                            subtitle = null,
                            alpha = chromeAlpha,
                            interactive = interactive,
                            onBack = { close() },
                            onTitleClick = { openInfo() },
                            onMore = { moreOpen = true },
                            modifier = Modifier.align(Alignment.TopStart).padding(end = 64.dp),
                            showMore = false,
                        )
                        Column(
                            Modifier.align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(end = 64.dp)
                        ) {
                            Box(Modifier.graphicsLayer { alpha = chromeAlpha() }) {
                                videoControls()
                            }
                            ViewerCornerCaption(
                                title = title,
                                alpha = chromeAlpha,
                                interactive = interactive,
                                onClick = { openInfo() },
                            )
                        }
                        if (!cutoutActive) {
                            ViewerActionColumn(
                                favourite = favourite,
                                alpha = chromeAlpha,
                                interactive = interactive,
                                canEdit = canEdit,
                                onShare = onShare,
                                onEdit = onEdit,
                                onFavourite = onFavourite,
                                onInfo = { toggleInfo() },
                                onMore = { moreOpen = true },
                                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                            )
                        }
                    }
                    ViewerLayout.Expanded -> {
                        ViewerTopBar(
                            title = title,
                            subtitle = null,
                            alpha = chromeAlpha,
                            interactive = interactive,
                            onBack = { close() },
                            onTitleClick = { toggleInfo() },
                            onMore = { moreOpen = true },
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                        if (!cutoutActive) {
                            ViewerFloatingActions(
                                favourite = favourite,
                                alpha = chromeAlpha,
                                interactive = interactive,
                                canEdit = canEdit,
                                onShare = onShare,
                                onEdit = onEdit,
                                onFavourite = onFavourite,
                                onInfo = { toggleInfo() },
                                onMore = { moreOpen = true },
                                modifier = Modifier.align(Alignment.BottomCenter),
                                above = videoControls,
                            )
                        }
                    }
                }
            }

            // Selection context (opened from a selected tile's expand affordance): the control
            // follows the current photo and never depends on the selection being non-empty.
            if (selecting && selection != null && current != null) {
                val item = current
                ViewerSelectionPill(
                    selected = selection.isSelected(item.id.value),
                    onToggle = {
                        val now = selection.toggle(item.id.value)
                        haptics.perform(
                            view,
                            if (now) LumaHapticEvent.ToggleOn else LumaHapticEvent.ToggleOff,
                        )
                    },
                    modifier =
                        Modifier.align(Alignment.TopStart)
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .padding(start = 12.dp, top = 72.dp),
                )
            }
        }

        // Info side pane (landscape, Expanded): pushes the photo, slides in from the end edge.
        if (paneComposed && current != null && viewerLayout.usesPane) {
            DetailsHost(current, detailsSource, onGone = { paneOpen = false }) { loaded ->
                ViewerDetailsPane(
                    item = current,
                    details = loaded,
                    photo = { m -> ViewerPhoto(current, images, null, false, m) },
                    onRequestClose = { paneOpen = false },
                    actions = detailsActions,
                    onNavigate = onNavigate,
                    onOpenAiSetup = onOpenAiSetup,
                    modifier =
                        Modifier.align(Alignment.CenterEnd).width(paneWidth).graphicsLayer {
                            val hidden = (1f - paneShift.value) * size.width
                            translationX = if (rtl) -hidden else hidden
                        },
                )
            }
        }

        // Cutout actions: above the pager, below the details and More surfaces. The photo is not
        // dimmed here; the small bar is the intent.
        if (current != null && cutoutActive) {
            val item = current
            cutout?.let { controller ->
                val render: suspend () -> android.graphics.Bitmap? = {
                    val cut = cutoutUi.cutout
                    if (cut == null) null else CutoutRender.render(cut, item, images)
                }
                val runFileAction: (suspend () -> Unit) -> Unit = { action ->
                    if (!cutoutBusy) {
                        cutoutBusy = true
                        scope.launch {
                            try {
                                action()
                            } finally {
                                cutoutBusy = false
                            }
                        }
                    }
                }
                CutoutActionBar(
                    ui = cutoutUi,
                    item = item,
                    onCopy = {
                        runFileAction {
                            val bitmap = render() ?: return@runFileAction
                            val file = CutoutActions.stage(context, item, bitmap)
                            bitmap.recycle()
                            if (file != null && CutoutActions.copy(context, file)) {
                                snackbar.show(context.getString(R.string.cutout_copied))
                            } else {
                                snackbar.show(context.getString(R.string.cutout_copy_failed))
                            }
                        }
                    },
                    onShare = {
                        runFileAction {
                            val bitmap = render() ?: return@runFileAction
                            val file = CutoutActions.stage(context, item, bitmap)
                            bitmap.recycle()
                            if (
                                file == null ||
                                    !CutoutActions.share(
                                        context,
                                        file,
                                        context.getString(R.string.cutout_share_chooser),
                                    )
                            ) {
                                snackbar.show(context.getString(R.string.cutout_failed))
                            }
                        }
                    },
                    onSave = {
                        runFileAction {
                            val bitmap = render() ?: return@runFileAction
                            val saved =
                                CutoutActions.saveToPictures(
                                    context,
                                    bitmap,
                                    CutoutRender.fileName(item, item.revision),
                                )
                            bitmap.recycle()
                            snackbar.show(
                                context.getString(
                                    if (saved) R.string.cutout_saved
                                    else R.string.cutout_save_failed
                                )
                            )
                        }
                    },
                    onCollection = { collectionOpen = true },
                    onEdit = {
                        controller.dismiss()
                        onNavigate(ViewerDestination.Editor(item.id))
                    },
                    onCancel = { controller.dismiss() },
                    modifier =
                        Modifier.align(Alignment.BottomCenter)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(bottom = 20.dp),
                )
            }
        }

        if (current != null) {
            CutoutCollectionSheet(
                visible = collectionOpen,
                item = current,
                collections = collections,
                onDismiss = { collectionOpen = false },
                onAdded = { name ->
                    scope.launch {
                        snackbar.show(context.getString(R.string.cutout_collection_added, name))
                    }
                },
                onFailed = {
                    scope.launch {
                        snackbar.show(context.getString(R.string.cutout_collection_failed))
                    }
                },
            )
        }

        if (current != null && textActive) {
            TextSelectionOverlay(
                ui = textUi,
                item = current,
                zoom = zooms[current.id.value],
                viewport = viewport,
                onTapLine = textController::tapLine,
                onDragHandle = { start, line ->
                    if (start) textController.dragStart(line) else textController.dragEnd(line)
                },
                onSelectAll = textController::selectAll,
                onCopy = {
                    val text = textController.copyText()
                    if (text.isNotBlank()) {
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Text", text))
                        scope.launch {
                            snackbar.show(context.getString(R.string.text_select_copied))
                        }
                    }
                },
                onSearch = {
                    val query = textController.query()
                    if (query.isNotBlank()) {
                        textController.close()
                        onNavigate(ViewerDestination.SearchText(query))
                    }
                },
                onClose = { textController.close() },
            )
        }

        if (current != null) {
            MoreSheet(
                visible = moreOpen,
                item = current,
                onDismiss = { moreOpen = false },
                onDetails = {
                    moreOpen = false
                    openInfo()
                },
                onSelectText = {
                    moreOpen = false
                    detailsActions.selectText(current.id)
                },
            )
            // Above the details sheet, the pane and More, so an Undo from a details action is
            // reachable for the shared host's full undo window
            // (LumaDurations.SNACKBAR_UNDO_VISIBLE, stretched to the accessibility timeout); it
            // still clears the navigation inset.
            LumaSnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter)
                    // Gesture handle as well as the bar: immersive viewing reports 0 for the bar.
                    .windowInsetsPadding(
                        WindowInsets.navigationBars.union(WindowInsets.mandatorySystemGestures)
                    )
                    .padding(bottom = if (viewerLayout == ViewerLayout.Portrait) 88.dp else 16.dp),
            )
        }
    }
}

/**
 * Collects [source] for [item] in the smallest scope that reads it: only the details layer
 * recomposes when a new snapshot lands. Null (the item is gone or no longer visible) closes it.
 */
@Composable
private fun DetailsHost(
    item: MediaItem,
    source: ViewerDetailsSource,
    onGone: () -> Unit,
    content: @Composable (MediaDetails?) -> Unit,
) {
    var loaded by remember(item.id) { mutableStateOf<MediaDetails?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val gone by rememberUpdatedState(onGone)
    LaunchedEffect(item.id, item.revision, source, lifecycle) {
        source.observe(item).flowWithLifecycle(lifecycle).collect { d ->
            if (d == null) gone() else loaded = d
        }
    }
    content(loaded)
}

@Composable
private fun ViewerPage(
    item: MediaItem,
    isCurrent: Boolean,
    viewport: Size,
    images: ViewerImageLoader,
    player: ViewerPlayer,
    motion: ViewerMotion,
    details: ViewerDetailsProgress,
    detailsGesture: Boolean,
    pagerState: PagerState,
    zooms: HashMap<Long, ViewerZoomState>,
    scope: CoroutineScope,
    canDismiss: Boolean,
    onOpenInfo: () -> Unit,
    cutoutUi: CutoutUi?,
    lift: () -> Float,
    hintUi: CutoutHintUi?,
    onCutoutPoint: (NormPoint) -> Unit,
    onPhotoDown: (NormPoint?) -> Unit,
    onPhotoUp: () -> Unit,
    onHintPassComplete: () -> Unit,
    onDismiss: (vx: Float, vy: Float, zoom: ViewerZoomState?) -> Unit,
) {
    val reduced = LumaTheme.motion.reduced
    val isVideo = item.kind == MediaKind.Video
    val zoom = remember(item.id) { ViewerZoomState(reduced) }
    DisposableEffect(item.id) {
        zooms[item.id.value] = zoom
        onDispose { if (zooms[item.id.value] === zoom) zooms.remove(item.id.value) }
    }
    val fit =
        remember(viewport, item.widthPx, item.heightPx, item.orientationDegrees) {
            fitRect(viewport, item)
        }
    // The ladder is sized from the display's long side, which is not the fit long side: for a
    // landscape photo the fit long side is the screen's *short* side.
    val displayLongPx = remember(viewport) { maxOf(viewport.width, viewport.height).roundToInt() }
    zoom.setGeometry(
        viewport.width,
        viewport.height,
        fit.left,
        fit.top,
        fit.width,
        fit.height,
        item.orientedWidth,
    )
    val decay = rememberSplineBasedDecay<Float>()
    val currentFlag by rememberUpdatedState(isCurrent)
    val detailsFlag by rememberUpdatedState(detailsGesture)
    val dismiss by rememberUpdatedState(onDismiss)
    val handler =
        remember(item.id) {
            object : ViewerPageGestureHandler {
                override fun onDown() {
                    zoom.stop()
                    if (details.isEngaged) scope.launch { details.stop() }
                }

                override fun isZoomed() = !isVideo && zoom.isZoomed

                override fun canPanX(dx: Float) = zoom.canPanX(dx)

                override fun canDismiss() =
                    canDismiss && currentFlag && !pagerState.isScrollInProgress

                override fun canOpenDetails() =
                    detailsFlag && currentFlag && motion.phase == ViewerPhase.Open

                override fun onTransformStart() {
                    if (!isVideo) zoom.beginGesture()
                }

                override fun onTransform(centroid: Offset, pan: Offset, zoomChange: Float) {
                    if (!isVideo) zoom.onGesture(centroid.x, centroid.y, pan.x, pan.y, zoomChange)
                }

                override fun onTransformEnd(centroid: Offset, velocity: Offset) {
                    if (!isVideo)
                        zoom.endGesture(
                            scope,
                            centroid.x,
                            centroid.y,
                            velocity.x,
                            velocity.y,
                            decay,
                        )
                }

                override fun onDismissStart(at: Offset) = motion.beginDrag(at.x, at.y)

                override fun onDismissDrag(delta: Offset, velocity: Float) {
                    motion.dragBy(delta.x, delta.y)
                    motion.reportVelocity(velocity)
                }

                override fun onDismissEnd(velocity: Offset) =
                    dismiss(velocity.x, velocity.y, if (isVideo) null else zoom)

                override fun onDetailsDragStart() {
                    scope.launch { details.stop() }
                }

                override fun onDetailsDrag(dy: Float) {
                    scope.launch { details.dragBy(dy) }
                }

                override fun onDetailsDragEnd(vy: Float) {
                    scope.launch {
                        details.settle(vy, ViewerDetailsProgress.FLING_DP_PER_SEC * motion.density)
                    }
                }
            }
        }

    val description =
        stringResource(
            if (isVideo) R.string.viewer_video_description else R.string.viewer_photo_description,
            remember(item.id, item.sortTimeMillis) { formatTitle(item) },
        )
    val actionNext = stringResource(R.string.viewer_action_next)
    val actionPrevious = stringResource(R.string.viewer_action_previous)
    val actionFit = stringResource(R.string.viewer_action_fit)
    val actionZoomIn = stringResource(R.string.viewer_action_zoom_in)
    val actionDetails = stringResource(R.string.viewer_action_show_details)
    val actionChrome = stringResource(R.string.viewer_action_toggle_chrome)
    val zoomed = zoom.isZoomed
    val zoomedLabel = stringResource(R.string.viewer_zoomed)
    val openInfo by rememberUpdatedState(onOpenInfo)
    val cutoutPoint by rememberUpdatedState(onCutoutPoint)
    val photoDown by rememberUpdatedState(onPhotoDown)
    val photoUp by rememberUpdatedState(onPhotoUp)

    Box(
        Modifier.fillMaxSize()
            .viewerPageGestures(handler)
            .pointerInput(item.id) {
                detectTapGestures(
                    onPress = { offset ->
                        val out = FloatArray(2)
                        photoDown(
                            if (zoom.imagePoint(offset.x, offset.y, out))
                                NormPoint(out[0], out[1])
                            else null
                        )
                        tryAwaitRelease()
                        photoUp()
                    },
                    onTap = { motion.toggleChrome() },
                    onDoubleTap = { if (!isVideo) zoom.doubleTap(scope, it.x, it.y) },
                    onLongPress = { offset ->
                        // Long-press is a cutout prompt only on a settled, unzoomed-by-gesture,
                        // fully open page. detectTapGestures cancels on touch slop, and the pager
                        // check keeps a page drag from turning into a prompt.
                        if (
                            !isVideo &&
                                currentFlag &&
                                !pagerState.isScrollInProgress &&
                                motion.phase == ViewerPhase.Open
                        ) {
                            val out = FloatArray(2)
                            if (zoom.imagePoint(offset.x, offset.y, out)) {
                                cutoutPoint(NormPoint(out[0], out[1]))
                            }
                        }
                    },
                )
            }
            .semantics {
                contentDescription = description
                if (zoomed) stateDescription = zoomedLabel
                customActions = buildList {
                    // Next/previous keep details open (viewer-details.md section 3).
                    if (pagerState.currentPage + 1 < pagerState.pageCount)
                        add(
                            CustomAccessibilityAction(actionNext) {
                                scope.launch {
                                    pagerState.animateScrollToPage(pagerState.currentPage + 1)
                                }
                                true
                            }
                        )
                    if (pagerState.currentPage > 0)
                        add(
                            CustomAccessibilityAction(actionPrevious) {
                                scope.launch {
                                    pagerState.animateScrollToPage(pagerState.currentPage - 1)
                                }
                                true
                            }
                        )
                    if (!isVideo) {
                        if (zoomed)
                            add(
                                CustomAccessibilityAction(actionFit) {
                                    zoom.reset(scope, animated = true)
                                    true
                                }
                            )
                        add(
                            CustomAccessibilityAction(actionZoomIn) {
                                zoom.zoomStep(scope, 2f)
                                true
                            }
                        )
                    }
                    add(
                        CustomAccessibilityAction(actionDetails) {
                            openInfo()
                            true
                        }
                    )
                    add(
                        CustomAccessibilityAction(actionChrome) {
                            motion.toggleChrome()
                            true
                        }
                    )
                }
            }
    ) {
        val box =
            Modifier.fitBox(fit).graphicsLayer {
                if (isCurrent) {
                    motion.applyPhoto(this, fit, if (isVideo) null else zoom, lift())
                    // Details draws the print from the same pixels; hide ours while it is engaged.
                    if (details.value > 0f) alpha = 0f
                }
            }
        // The photo and its contour share one transform: fit, zoom, pan, orientation, dismiss and
        // the 1.02 carry lift. The photo itself stays opaque.
        Box(box) {
            if (isVideo) {
                ViewerVideoSurface(
                    item,
                    player,
                    images,
                    active = isCurrent,
                    modifier = Modifier.matchParentSize(),
                )
            } else {
                ViewerPhoto(
                    item,
                    images,
                    zoom,
                    active = isCurrent,
                    modifier = Modifier.matchParentSize(),
                    displayLongPx = displayLongPx,
                )
            }
            val hintState = hintUi
            if (isCurrent && hintState != null && hintState.contour.isNotEmpty()) {
                CutoutHintGlow(
                    contour = hintState.contour,
                    pass = hintState.pass,
                    visible = hintState.phase == CutoutHintPhase.Glowing,
                    crossFade = hintState.crossFade,
                    zoom = zoom,
                    reducedMotion = reduced,
                    onPassComplete = onHintPassComplete,
                    modifier = Modifier.matchParentSize(),
                )
            }
            val cut = cutoutUi?.cutout
            if (isCurrent && cut != null) {
                CutoutContour(
                    cutout = cut,
                    zoom = zoom,
                    // The Ready edge fades in over 120 ms: when it replaces the hint's glow this is
                    // the cross-fade, and elsewhere it is a quiet state change, never a snap.
                    fadeInMillis = 120,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
    }
}

/** Sizes and places the child exactly at [fit] (px, no dp rounding). */
private fun Modifier.fitBox(fit: Rect): Modifier = layout { measurable, constraints ->
    val w = fit.width.roundToInt().coerceAtLeast(1)
    val h = fit.height.roundToInt().coerceAtLeast(1)
    val placeable = measurable.measure(Constraints.fixed(w, h))
    layout(constraints.maxWidth, constraints.maxHeight) {
        // Absolute placement: the fit rect is already in screen coordinates (RTL included).
        placeable.place(fit.left.roundToInt(), fit.top.roundToInt())
    }
}

@Composable
private fun MoreSheet(
    visible: Boolean,
    item: MediaItem,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onSelectText: () -> Unit,
) {
    val context = LocalContext.current
    Box(Modifier.fillMaxSize()) {
        LumaBottomSheet(
            visible = visible,
            onDismissRequest = onDismiss,
            title = stringResource(R.string.viewer_more),
        ) {
            Column(Modifier.padding(bottom = 16.dp)) {
                LumaListRow(
                    stringResource(R.string.viewer_details),
                    leading = { LumaIcon(LumaIcons.Info, null) },
                    onClick = onDetails,
                )
                LumaListRow(
                    stringResource(R.string.viewer_open_with),
                    leading = { LumaIcon(LumaIcons.Link, null) },
                    onClick = {
                        onDismiss()
                        startExternal(context, Intent(Intent.ACTION_VIEW), item)
                    },
                )
                if (item.kind == MediaKind.Image) {
                    LumaListRow(
                        stringResource(R.string.viewer_set_as),
                        leading = { LumaIcon(LumaIcons.Image, null) },
                        onClick = {
                            onDismiss()
                            startExternal(context, Intent(Intent.ACTION_ATTACH_DATA), item)
                        },
                    )
                }
                // TODO(more): document tools, compare burst, slideshow and file actions
                //  (spec 09 "More") arrive with their features; listed disabled so the menu's
                //  shape is stable.
                val later = stringResource(R.string.viewer_coming_later)
                LumaListRow(
                    stringResource(R.string.viewer_slideshow),
                    supporting = later,
                    leading = { LumaIcon(LumaIcons.Play, null) },
                    enabled = false,
                )
                if (item.kind == MediaKind.Image) {
                    LumaListRow(
                        stringResource(R.string.details_select_text),
                        leading = { LumaIcon(LumaIcons.TextSelect, null) },
                        onClick = onSelectText,
                    )
                }
            }
        }
    }
}

/**
 * Immersive viewing plus the viewer's own bar appearance.
 *
 * The viewer is dark by default (Umber night) whatever the app theme, so the status/navigation bar
 * icons must be light while it is showing; a light app theme would otherwise leave dark icons on
 * the black viewer. The appearance is applied only while the viewer entry is RESUMED and the values
 * captured before the viewer touched them are restored on pause or dispose — so a pushed screen
 * (Settings over the viewer) gets the app's own appearance back, and predictive back or
 * drag-to-dismiss keeps the light icons until the close lands. This is viewer-local on purpose: no
 * other screen inherits it.
 */
@Composable
private fun ViewerSystemBars(hidden: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    val dark = LumaTheme.colors.isDark
    val window = remember(view) { (view.context as? Activity)?.window }
    val controller =
        remember(window, view) { window?.let { WindowCompat.getInsetsController(it, view) } }
    // Captured once, before the viewer changes anything, so exit restores the app's own appearance.
    val previous =
        remember(controller) {
            controller?.let { it.isAppearanceLightStatusBars to it.isAppearanceLightNavigationBars }
        }
    val resumed =
        LocalLifecycleOwner.current.lifecycle
            .currentStateAsState()
            .value
            .isAtLeast(Lifecycle.State.RESUMED)
    // SideEffect re-applies when the viewer theme or lifecycle changes.
    SideEffect {
        val c = controller ?: return@SideEffect
        if (resumed) {
            c.isAppearanceLightStatusBars = !dark
            c.isAppearanceLightNavigationBars = !dark
        } else {
            previous?.let { (status, navigation) ->
                c.isAppearanceLightStatusBars = status
                c.isAppearanceLightNavigationBars = navigation
            }
        }
    }
    DisposableEffect(controller) {
        onDispose {
            val c = controller ?: return@onDispose
            previous?.let { (status, navigation) ->
                c.isAppearanceLightStatusBars = status
                c.isAppearanceLightNavigationBars = navigation
            }
            c.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(hidden, controller, resumed) {
        val c = controller
        if (c != null && resumed) {
            c.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (hidden) c.hide(WindowInsetsCompat.Type.systemBars())
            else c.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (hidden && c != null && resumed) c.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/**
 * Plain share of the original file through the system sheet.
 *
 * TODO(private-share): honour the per-photo "Remove location from shared copies" (and the Settings
 *   default) by sharing an ExportService copy with location removed (spec 11); until then the
 *   system share sends the original file.
 */
private fun share(context: android.content.Context, item: MediaItem) {
    val send =
        Intent(Intent.ACTION_SEND)
            .setType(item.mimeType)
            .putExtra(Intent.EXTRA_STREAM, Uri.parse(item.uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching {
        context.startActivity(
            Intent.createChooser(send, context.getString(R.string.viewer_share_chooser))
        )
    }
}

private fun startExternal(context: android.content.Context, intent: Intent, item: MediaItem) {
    intent
        .setDataAndType(Uri.parse(item.uri), item.mimeType)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val started = runCatching { context.startActivity(Intent.createChooser(intent, null)) }
    if (started.isFailure) {
        Toast.makeText(context, R.string.viewer_no_app, Toast.LENGTH_SHORT).show()
    }
}

private val TITLE_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

/** "24 Aug 2026" in the device zone; details explains the source and zone. */
internal fun formatTitle(item: MediaItem): String =
    TITLE_FORMAT.format(Instant.ofEpochMilli(item.sortTimeMillis).atZone(ZoneId.systemDefault()))

private val TILE_CORNER = 4.dp
private val PANE_EXPANDED = 360.dp
private val PANE_LANDSCAPE = 320.dp
private const val PANE_MS = 240

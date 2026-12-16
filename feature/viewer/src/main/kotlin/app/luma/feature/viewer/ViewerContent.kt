package app.luma.feature.viewer

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.State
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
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
import app.luma.core.common.automation.AutomationTag
import app.luma.core.data.api.CollectionsRepository
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.NormPoint
import app.luma.core.model.PhotoAction
import app.luma.core.model.PhotoActionOffer
import app.luma.core.model.PhotoActions
import app.luma.core.model.PhotoSpace
import app.luma.core.model.PhotoSurface
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.foundation.AutomationAction
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.photo.photoActionConfirmBody
import app.luma.designsystem.photo.photoActionConfirmLabel
import app.luma.designsystem.photo.photoActionConfirmTitle
import app.luma.designsystem.photo.photoActionIcon
import app.luma.designsystem.photo.photoActionLabel
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.chrome.VIEWER_ROOT_TAG
import app.luma.feature.viewer.chrome.ViewerActionColumn
import app.luma.feature.viewer.chrome.ViewerBottomBar
import app.luma.feature.viewer.chrome.ViewerBottomScrim
import app.luma.feature.viewer.chrome.ViewerColorWindow
import app.luma.feature.viewer.chrome.ViewerCornerCaption
import app.luma.feature.viewer.chrome.ViewerFloatingActions
import app.luma.feature.viewer.chrome.ViewerSelectionPill
import app.luma.feature.viewer.chrome.ViewerTopBar
import app.luma.feature.viewer.chrome.ViewerTopScrim
import app.luma.feature.viewer.cutout.CutoutActionBar
import app.luma.feature.viewer.cutout.CutoutActions
import app.luma.feature.viewer.cutout.CutoutAnchor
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
import app.luma.feature.viewer.details.catalogDetails
import app.luma.feature.viewer.image.ViewerColorFacts
import app.luma.feature.viewer.image.ViewerColorMode
import app.luma.feature.viewer.image.ViewerColorPolicy
import app.luma.feature.viewer.image.ViewerImageLoader
import app.luma.feature.viewer.image.ViewerPhoto
import app.luma.feature.viewer.pager.ViewerPageGestureHandler
import app.luma.feature.viewer.pager.ViewerPagerAnchor
import app.luma.feature.viewer.pager.ViewerWindow
import app.luma.feature.viewer.pager.viewerPageGestures
import app.luma.feature.viewer.text.TextCopyResult
import app.luma.feature.viewer.text.TextFailure
import app.luma.feature.viewer.text.TextGeometry
import app.luma.feature.viewer.text.TextPresence
import app.luma.feature.viewer.text.TextSelectionController
import app.luma.feature.viewer.text.TextSelectionNotice
import app.luma.feature.viewer.text.TextSelectionOverlay
import app.luma.feature.viewer.text.TextUi
import app.luma.feature.viewer.text.ViewerTextSource
import app.luma.feature.viewer.transition.ViewerFlight
import app.luma.feature.viewer.transition.ViewerHole
import app.luma.feature.viewer.transition.ViewerMotion
import app.luma.feature.viewer.transition.ViewerPhase
import app.luma.feature.viewer.transition.ViewerReturnTarget
import app.luma.feature.viewer.transition.openingOrigin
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
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
    /** The committed OCR row only, for long-press-to-copy. Null hides the text affordances. */
    textSource: ViewerTextSource? = null,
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
    /** Cutouts failed because their pack never arrived: open Settings › Models over the photo. */
    onOpenModels: () -> Unit = {},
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
    /** Library or Locked. The same action provider projects the More sheet for either. */
    space: PhotoSpace = PhotoSpace.Library,
    /** The photo was confirmed for trash / permanent delete. The ViewModel performs the write. */
    onDelete: (MediaId) -> Unit = {},
    /** The photo was confirmed for Move to Locked (the host runs the setup gate first). */
    onMoveToLocked: (MediaId) -> Unit = {},
    /** The photo was confirmed for Move out of Locked. */
    onMoveOutOfLocked: (MediaId) -> Unit = {},
    /** Search by this photo (image-to-image) from the viewer. */
    onFindSimilar: (MediaId) -> Unit = {},
    /**
     * Share the photo on screen. Null keeps the viewer's plain original-file share; the host
     * supplies it to route a Locked photo through the private share copy.
     */
    onShare: ((MediaItem) -> Unit)? = null,
    /** Captured by the host when the tile is tapped. Return flights still ask for live bounds. */
    openingBounds: Rect? = null,
) {
    val density = LocalDensity.current
    val reduced = LumaTheme.motion.reduced
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptics = LumaTheme.haptics
    val motion = remember { ViewerMotion(density.density, reduced, scope) }
    // What the grid under the viewer is asked for: hide a tile only for a real flight, follow a
    // settled page once, nothing after the close. Pure and unit tested (ViewerFlightTest).
    val flight = remember(reduced) { ViewerFlight(reduced) }
    // One holder for the shared-element hole. It is cleared when the close lands and when the
    // viewer entry is disposed by any route, so a tile can never stay hidden.
    val hole = remember(returnTarget) { ViewerHole(returnTarget) }
    // A tile to hide once this page has actually drawn its first flight frame. Hiding it at
    // `open()` let the grid apply a draw-only hole one frame before the viewer had pixels, which
    // read as the photo blinking at the tap on a cold page.
    var pendingHide by remember { mutableStateOf<Long?>(null) }
    DisposableEffect(hole) {
        onDispose {
            pendingHide = null
            hole.clear()
        }
    }
    val details = remember {
        ViewerDetailsProgress(ViewerDetailsProgress.TRAVEL_DP * density.density, reduced)
    }
    val zooms = remember { HashMap<Long, ViewerZoomState>() }
    val pagerState =
        rememberPagerState(initialPage = window.indexOf(initialId).coerceAtLeast(0)) {
            window.size
        }
    // The page the user opened. It stays current for the whole opening flight even while the pager
    // reports an unsettled/orphaned page (see the pager lambda).
    val openingPage = remember(window, initialId) { window.indexOf(initialId).coerceAtLeast(0) }
    // The window already knows its size before the first layout. Seeding the viewport from it lets
    // the opening flight start in the very first composition instead of waiting one frame for
    // onSizeChanged; the authoritative measure still overwrites it below.
    val windowInfo = LocalWindowInfo.current
    var viewport by
        remember(windowInfo) {
            val s = windowInfo.containerSize
            mutableStateOf(
                if (s.width > 0 && s.height > 0) Size(s.width.toFloat(), s.height.toFloat())
                else Size.Zero
            )
        }
    var currentId by remember { mutableStateOf(initialId) }
    var moreOpen by remember { mutableStateOf(false) }
    var pendingConfirm by remember { mutableStateOf<PhotoAction?>(null) }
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
    val textState = textController.state.collectAsStateWithLifecycle(TextUi.Idle)
    val textPresence by textController.presence.collectAsStateWithLifecycle(TextPresence.Unknown)
    var collectionOpen by remember { mutableStateOf(false) }
    var cutoutExpanded by remember { mutableStateOf(false) }
    // The card's measured size feeds its own anchor; one measurement per Ready state, never per
    // frame. It keeps the subject attachment correct at 2× type and in RTL.
    var cutoutCardSize by remember { mutableStateOf(Size.Zero) }
    // One file-side action at a time: a double tap must not write two PNGs or open two choosers.
    var cutoutBusy by remember { mutableStateOf(false) }
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    // Traceable clipboard metadata: where the characters came from and which revision was read.
    val copyExtras: (MediaItem) -> PersistableBundle = { item ->
        PersistableBundle().apply {
            putString(TEXT_EXTRA_SOURCE, item.uri)
            putLong(TEXT_EXTRA_MEDIA_ID, item.id.value)
            putLong(TEXT_EXTRA_REVISION, item.revision)
            putInt(TEXT_EXTRA_LINES, textController.lineCount())
            if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    textController.isSensitive()
            ) {
                // A clipboard preview may mask card numbers, emails and phone numbers.
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
    }
    // The carried photo lifts by 2% when a mask lands; read only in graphicsLayer, snapped under
    // reduced motion. The photo stays opaque: no wash, no dim.
    val lift = remember { Animatable(1f) }
    LaunchedEffect(cutoutUi.phase) {
        val target = if (cutoutUi.phase == CutoutPhase.Ready) 1.02f else 1f
        if (reduced) lift.snapTo(target)
        else lift.animateTo(target, spring(Spring.DampingRatioNoBouncy, ViewerMotion.CARRY))
    }
    // The subject card arrives after the reveal, not before it: it fades and lifts 8 dp into its
    // anchor. Both values are read in graphicsLayer, so no layout is animated.
    val actionsAlpha = remember { Animatable(0f) }
    LaunchedEffect(cutoutUi.phase, cutoutUi.generation) {
        if (cutoutUi.phase == CutoutPhase.Ready) {
            actionsAlpha.snapTo(0f)
            actionsAlpha.animateTo(
                1f,
                tween(
                    durationMillis = if (reduced) 120 else 200,
                    delayMillis = if (reduced) 0 else 60,
                ),
            )
        } else {
            actionsAlpha.snapTo(0f)
            cutoutExpanded = false
            cutoutCardSize = Size.Zero
        }
    }
    // A refusal is visible but not modal: it never catches the photo's gestures or blocks paging.
    val cutoutBlocking = cutoutUi.phase == CutoutPhase.Ready || cutoutUi.phase == CutoutPhase.Failed
    val cutoutVisible =
        cutoutBlocking ||
            cutoutUi.phase == CutoutPhase.Waiting ||
            cutoutUi.phase == CutoutPhase.Working
    val textActive by remember { derivedStateOf { textState.value !is TextUi.Idle } }

    fun textReadyFor(item: MediaItem): Boolean {
        val ready = textPresence as? TextPresence.Ready ?: return false
        return ready.itemId == item.id && ready.revision == item.revision
    }

    DisposableEffect(cutout, view) {
        cutout?.onDetected = { haptics.perform(view, LumaHapticEvent.Detent) }
        onDispose { cutout?.onDetected = null }
    }
    // The same tick the cutout gives when a mask lands, at the moment a word is taken.
    DisposableEffect(textController, view) {
        textController.onSelect = { haptics.perform(view, LumaHapticEvent.Detent) }
        onDispose {
            textController.onSelect = null
            textController.release()
        }
    }
    // The viewer bounds hint work. Only a cold inference holds the matte lease.
    DisposableEffect(hint) {
        hint?.onViewerEnter()
        onDispose { hint?.onViewerExit() }
    }
    // A hint is quiet: never on a zoomed/paging page, never over details, never while a
    // selection or a text selection is being made. The controller re-checks on its own before
    // asking the runtime.
    LaunchedEffect(
        hint,
        details.isOpen,
        paneOpen,
        selecting,
        motion.phase,
        pagerState.isScrollInProgress,
        textActive,
        reduced,
    ) {
        val open = details.isOpen || paneOpen
        hint?.hintsAllowed =
            !open &&
                !selecting &&
                !textActive &&
                !reduced &&
                motion.phase == ViewerPhase.Open &&
                !pagerState.isScrollInProgress
        if (open || selecting || textActive || reduced || motion.phase != ViewerPhase.Open) {
            hint?.cancel()
        }
    }
    // Details › Text › Select text. The overlay reads the same source, then the sheet gets out of
    // the way so the boxes sit on the photo.
    LaunchedEffect(detailsActions, textSource) {
        detailsActions.textSelectionRequests().collect { id ->
            val item = currentWindow.items.firstOrNull { it.id == id } ?: return@collect
            if (paneOpen) paneOpen = false else details.snapTo(0f)
            // One overlay at a time: a cutout bar and a text bar would share the bottom edge.
            cutout?.dismiss()
            textController.open(item, textSource)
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

    // --- colour mode and the HDR reveal -------------------------------------------------------
    //
    // Google Photos chooses the window state per displayed photo (`ScreenColorModeMixin`): HDR
    // when the bitmap has a gain map and the display exposes an HDR/SDR ratio, wide gamut for a
    // P3 photo, default otherwise. The reveal token is the media id itself, passed to the page
    // that is current in this composition: no state write and no effect frame can lag behind the
    // settled page and flash the incoming photo at full rendition before the ramp starts.
    var colorFacts by remember { mutableStateOf<ViewerColorFacts?>(null) }
    val hdrDisplay =
        remember(view) {
            Build.VERSION.SDK_INT >= 34 && view.display?.isHdrSdrRatioAvailable == true
        }
    val colorMode =
        ViewerColorPolicy.modeFor(
            // A video is its own HDR path (Media3); the still photo's facts must not leak into it.
            facts = if (current?.kind == MediaKind.Video) null else colorFacts,
            hdrDisplay = hdrDisplay,
            sdk = Build.VERSION.SDK_INT,
        )
    // The open flight and the close flight are SDR: the grid, the tile and the canvas around the
    // photo are SDR surfaces, and flipping the whole window under them would dim the transition.
    // HDR arrives when the photo has settled, which is also when its reveal would have started in
    // Google Photos (the reveal is tied to the settled 1-up page, not the open animation).
    val windowMode = if (motion.phase == ViewerPhase.Open) colorMode else ViewerColorMode.Default
    ViewerColorWindow(
        mode = windowMode,
        // A large SDR sheet or pane beside an HDR photo is the exact mixed scene the platform
        // blog warns about; constrain the boost while it is up, then hand the headroom back to
        // the photo.
        headroom = if (details.isOpen || paneOpen) DETAILS_HEADROOM else 0f,
    )

    // Actions resolve the photo at the moment they run, never the one a sheet was composed with.
    // A swipe behind an open More sheet therefore acts on the photo on screen.
    val currentItem by rememberUpdatedState(current)
    val canSelectText = current?.let(::textReadyFor) == true
    val actionOffers =
        remember(current?.id, current?.kind, space, canSelectText) {
            current
                ?.let {
                    PhotoActions.offers(PhotoSurface.Viewer, space, it.kind, canSelectText)
                }
                .orEmpty()
        }
    val defaultShare: (MediaItem) -> Unit = { share(context, it) }
    val shareCurrent = onShare ?: defaultShare

    fun perform(action: PhotoAction, sheetItem: MediaItem? = null) {
        // The pager's settled photo wins over the sheet's snapshot: a swipe behind an open sheet
        // must act on what is on screen now. A snapshot that has already left the window is never
        // a valid target.
        val item = currentItem ?: sheetItem?.takeIf { window.indexOf(it.id) >= 0 } ?: return
        when (action) {
            PhotoAction.Share -> shareCurrent(item)
            PhotoAction.Edit ->
                when (item.kind) {
                    MediaKind.Video -> onNavigate(ViewerDestination.VideoEditor(item.id))
                    else -> onNavigate(ViewerDestination.Editor(item.id))
                }
            PhotoAction.AddToCollection -> collectionOpen = true
            PhotoAction.FindSimilar -> onFindSimilar(item.id)
            PhotoAction.SelectText -> detailsActions.selectText(item.id)
            PhotoAction.MoveToLocked -> onMoveToLocked(item.id)
            PhotoAction.MoveOutOfLocked -> pendingConfirm = PhotoAction.MoveOutOfLocked
            PhotoAction.Delete -> pendingConfirm = PhotoAction.Delete
        }
    }

    LaunchedEffect(current?.id, motion.phase) {
        if (motion.phase == ViewerPhase.Open) current?.let { hint?.onSettled(it) }
    }

    // The first successful lift retires the hint for the whole library.
    LaunchedEffect(cutoutUi.phase) {
        if (cutoutUi.phase == CutoutPhase.Ready) hint?.onLifted()
    }
    // One indexed read per settled photo: the long-press needs the stored words synchronously and
    // TalkBack needs to know whether there is text at all. Cancelled on the next page.
    LaunchedEffect(current?.id, current?.revision, textSource) {
        val item = current
        if (item == null || textSource == null) textController.release()
        else textController.follow(item, textSource)
    }

    motion.onClosed = {
        pendingHide = null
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
            // The tap-time rect is authoritative for the open; only ask the grid when no capture
            // survived. The close still asks for the live tile.
            val live = if (openingBounds == null) returnTarget?.boundsOf(item.id.value) else null
            val tile = openingOrigin(live, openingBounds)
            // The hole exists only for a flight: with no rect (or reduced motion) the viewer fades
            // and the tile must stay drawn. The tile is not hidden here: the grid can apply a
            // draw-only change a frame before this page's photo has pixels, which showed as a
            // one-frame hole (the tap "flash"). It is hidden from the first frame that actually
            // draws the flight, so the two always overlap by one identical frame instead.
            pendingHide = if (tile == null) null else flight.onOpen(item.id.value, tile)
            if (tile == null) hole.clear()
            motion.open(
                tile,
                with(density) { TILE_CORNER.toPx() },
                fitRect(viewport, item),
            )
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
        // A null target is a fade: clear any hole from the open, never leave a blank tile. A close
        // carries a visible photo at both ends, so its tile can be hidden immediately.
        pendingHide = null
        if (target != null) hole.show(flight.onClose(item.id.value, target)) else hole.clear()
    }

    /**
     * Make [item] the viewer's photo before its dismiss commits. A swipe can be dismissed while the
     * pager is still landing that page: the anchor, the "last read" id and the grid's reveal target
     * must all name the photo the finger pulled down, not the one it replaced.
     */
    fun adoptForDismiss(item: MediaItem) {
        if (item.id == currentId) return
        zooms[currentId.value]?.reset(null, animated = false)
        cutout?.dismiss()
        hint?.cancel()
        textController.close()
        currentId = item.id
        currentSettled(item.id)
        flight.onSettle(item.id.value)?.let { returnTarget?.ensureVisible(it) }
        hint?.onSettled(item)
    }

    fun close() {
        if (textActive) return textController.close()
        if (cutoutVisible) {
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
            onBack != null && motion.phase != ViewerPhase.Closing && !cutoutVisible && !textActive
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
    BackHandler(enabled = cutoutVisible || textActive) {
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
            // Resource-id handle for device journeys; independent of surface, copy and chrome
            // state.
            .testTag(
                VIEWER_ROOT_TAG
            ) // Keyboard model (adaptive-layouts.md 8.3): the handler sits above the focus target.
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
        // Gesture-only verbs exposed as first-class agent actions (no visible control of their
        // own).
        AutomationAction(
            id = AutomationTag.VIEWER_NEXT,
            label = "Next photo",
            enabled = pagerState.currentPage + 1 < pagerState.pageCount,
        ) {
            val target = pagerState.currentPage + 1
            if (target < pagerState.pageCount)
                scope.launch { pagerState.animateScrollToPage(target) }
        }
        AutomationAction(
            id = AutomationTag.VIEWER_PREVIOUS,
            label = "Previous photo",
            enabled = pagerState.currentPage > 0,
        ) {
            val target = pagerState.currentPage - 1
            if (target >= 0) scope.launch { pagerState.animateScrollToPage(target) }
        }
        AutomationAction(
            id = AutomationTag.VIEWER_DETAILS,
            label = "Photo details",
            onClick = { openInfo() },
        )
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
                    // The active photo owns the opening frame. Neighbour pages arrive after the
                    // flight, rather than composing and starting extra decodes as blocks load.
                    beyondViewportPageCount = if (motion.phase == ViewerPhase.Open) 1 else 0,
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
                    // The opened page is the current page for the whole opening, even if the pager
                    // has not settled on it yet. A window that grows under the viewer (prepend, a
                    // late page count) made `settledPage` report page 0 for a frame while the
                    // opened page was 24: that page then skipped `applyPhoto` and drew with the
                    // identity transform - the full-screen flash before the zoom.
                    val opening = motion.phase == ViewerPhase.Opening
                    // Do not paint or decode an orphaned index while the keyed pager reanchors
                    // after a prepend. Only the tapped photo can own this flight and its hole.
                    if (opening && page != openingPage) return@HorizontalPager
                    val isCurrent =
                        if (opening) page == openingPage else page == pagerState.settledPage
                    ViewerPage(
                        item = item,
                        page = page,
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
                        // The phase drives the press reveal even before a mask exists; a Ready
                        // cutout is only handed to the page whose media it belongs to.
                        cutoutUi =
                            if (
                                isCurrent &&
                                    (cutoutUi.phase != CutoutPhase.Ready ||
                                        cutoutUi.cutout?.mediaId == item.id)
                            )
                                cutoutUi
                            else null,
                        lift = { lift.value },
                        textActive = textActive,
                        canSelectText = textReadyFor(item),
                        onSelectTextAction = { textController.open(item, textSource) },
                        // One long-press grammar: a glowing hint resolves first (its own
                        // press-inside hold or exit), then text takes the word, then the cutout.
                        onLongPress = { point ->
                            if (
                                !details.isOpen &&
                                    !paneOpen &&
                                    !selecting &&
                                    motion.phase == ViewerPhase.Open
                            ) {
                                hint?.pressInside(point)
                                textController.resolveLongPress(item, point, textSource) {
                                    cutout?.request(item, point)
                                }
                            }
                        },
                        // Hide the grid's tile only once the page that owns it has pixels to
                        // replace it with. Keyed by the id, not by "current": an opening can hand
                        // the pager a settled page before this page draws, and a neighbour must
                        // never take the hole.
                        onPageDrawn = {
                            val id = pendingHide
                            if (id != null && item.id.value == id) {
                                hole.show(id)
                                pendingHide = null
                            }
                        },
                        revealEpoch =
                            if (
                                isCurrent &&
                                    colorMode == ViewerColorMode.Hdr &&
                                    motion.phase == ViewerPhase.Open
                            )
                                item.id.value
                            else 0L,
                        onColorFacts = { colorFacts = it },
                        onDragText = textController::extendTo,
                        onTapText = { point -> textController.tap(point) },
                        onDoubleTapText = { point ->
                            // Double-tap on the chosen words widens (word -> line -> paragraph);
                            // anywhere else it is still the viewer's zoom.
                            if (textController.isInside(point)) textController.widen()
                            else {
                                textController.close()
                                false
                            }
                        },
                        onDismissText = textController::close,
                        hintUi = if (isCurrent) hintUi else null,
                        onPhotoDown = { point -> hint?.onPointerDown(point) },
                        onPhotoUp = { hint?.onPointerUp() },
                        onHintPassComplete = { hint?.onPassComplete() },
                        onDismissBegin = { adoptForDismiss(item) },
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
            if (cutoutBlocking && current != null && !details.isOpen && !paneOpen) {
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
                        inLibrary = space == PhotoSpace.Library,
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
                val onShare = {
                    currentItem?.let(shareCurrent)
                    Unit
                }
                val onEdit = {
                    currentItem?.let { item ->
                        when (item.kind) {
                            MediaKind.Video -> onNavigate(ViewerDestination.VideoEditor(item.id))
                            else -> onNavigate(ViewerDestination.Editor(item.id))
                        }
                    }
                    Unit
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
                ViewerTopScrim(
                    if (textActive) ({ 0f }) else chromeAlpha,
                    Modifier.align(Alignment.TopCenter),
                )
                ViewerBottomScrim(
                    if (cutoutVisible || textActive) ({ 0f }) else chromeAlpha,
                    Modifier.align(Alignment.BottomCenter),
                )
                when (viewerLayout) {
                    ViewerLayout.Portrait -> {
                        if (!textActive) {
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
                        }
                        if (!cutoutVisible && !textActive) {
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
                        if (!textActive) {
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
                        }
                        if (!cutoutVisible && !textActive) {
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
                        if (!textActive) {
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
                        }
                        if (!cutoutVisible && !textActive) {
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
            if (selecting && selection != null && current != null && !textActive) {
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
                    inLibrary = space == PhotoSpace.Library,
                    modifier =
                        Modifier.align(Alignment.CenterEnd).width(paneWidth).graphicsLayer {
                            val hidden = (1f - paneShift.value) * size.width
                            translationX = if (rtl) -hidden else hidden
                        },
                )
            }
        }

        // Cutout actions: the card belongs to the subject, so it is anchored to the mask's own
        // box, not to the bottom edge. A refusal is a quiet line at the bottom that never blocks
        // the photo; a failure keeps its dismissible row. The photo is never dimmed.
        if (
            current != null &&
                cutoutVisible &&
                (cutoutUi.phase != CutoutPhase.Ready || cutoutUi.cutout?.mediaId == current.id)
        ) {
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
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                snackbar.show(resources.getString(R.string.cutout_failed))
                            } finally {
                                cutoutBusy = false
                            }
                        }
                    }
                }
                val cut = cutoutUi.cutout
                val subjectCard =
                    cutoutUi.phase == CutoutPhase.Ready && cut != null && viewport != Size.Zero
                val cardModifier =
                    if (subjectCard) {
                        val fit = fitRect(viewport, item)
                        val pageZoom = zooms[item.id.value]
                        val cardWidth =
                            cutoutCardSize.width.takeIf { it > 0f }
                                ?: with(density) { 264.dp.toPx() }
                        val cardHeight =
                            cutoutCardSize.height.takeIf { it > 0f }
                                ?: with(density) { (if (cutoutExpanded) 128.dp else 68.dp).toPx() }
                        val margin = with(density) { 12.dp.toPx() }
                        val gap = with(density) { 10.dp.toPx() }
                        // The card appears at a state transition, never per frame; the zoom is
                        // frozen while the cutout owns the gesture, so reading it here is safe.
                        val anchor =
                            remember(
                                cutoutUi.generation,
                                fit,
                                cutoutExpanded,
                                cutoutCardSize,
                                viewport,
                            ) {
                                CutoutAnchor.forSubject(
                                    fitLeft = fit.left,
                                    fitTop = fit.top,
                                    fitWidth = fit.width,
                                    fitHeight = fit.height,
                                    bbox = cut.bbox,
                                    scale = pageZoom?.scale ?: 1f,
                                    offsetX = pageZoom?.offsetX ?: 0f,
                                    offsetY = pageZoom?.offsetY ?: 0f,
                                    viewportWidth = viewport.width,
                                    viewportHeight = viewport.height,
                                    cardWidth = cardWidth,
                                    cardHeight = cardHeight,
                                    margin = margin,
                                    gap = gap,
                                )
                            }
                        Modifier.align(Alignment.TopStart)
                            .offset {
                                IntOffset(anchor.x.roundToInt(), anchor.y.roundToInt())
                            }
                            .graphicsLayer {
                                alpha = actionsAlpha.value
                                translationY = (1f - actionsAlpha.value) * 8.dp.toPx()
                            }
                            .onSizeChanged {
                                cutoutCardSize = Size(it.width.toFloat(), it.height.toFloat())
                            }
                    } else {
                        Modifier.align(Alignment.BottomCenter)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(bottom = 20.dp)
                    }
                CutoutActionBar(
                    ui = cutoutUi,
                    expanded = cutoutExpanded,
                    busy = { cutoutBusy },
                    onToggleExpanded = { cutoutExpanded = !cutoutExpanded },
                    onCopyPhoto = {
                        runFileAction {
                            if (!CutoutActions.copyPhoto(context, item)) {
                                // No content URI on this source: copy a bounded, opaque preview
                                // rather than claim a photo that was never handed over.
                                val bitmap = CutoutRender.photo(item, images)
                                val file =
                                    if (bitmap != null) {
                                        CutoutActions.stage(context, item, bitmap)
                                    } else {
                                        null
                                    }
                                bitmap?.recycle()
                                if (file == null || !CutoutActions.copyPhoto(context, file)) {
                                    snackbar.show(
                                        resources.getString(R.string.cutout_copy_photo_failed)
                                    )
                                    return@runFileAction
                                }
                            }
                            snackbar.show(resources.getString(R.string.cutout_copied_photo))
                        }
                    },
                    onCopySticker = {
                        runFileAction {
                            val bitmap = render()
                            if (bitmap == null) {
                                snackbar.show(
                                    resources.getString(R.string.cutout_copy_sticker_failed)
                                )
                                return@runFileAction
                            }
                            val file = CutoutActions.stage(context, item, bitmap)
                            bitmap.recycle()
                            if (file != null && CutoutActions.copySticker(context, file)) {
                                snackbar.show(resources.getString(R.string.cutout_copied_sticker))
                            } else {
                                snackbar.show(
                                    resources.getString(R.string.cutout_copy_sticker_failed)
                                )
                            }
                        }
                    },
                    onShare = {
                        runFileAction {
                            val bitmap = render()
                            if (bitmap == null) {
                                snackbar.show(resources.getString(R.string.cutout_failed))
                                return@runFileAction
                            }
                            val file = CutoutActions.stage(context, item, bitmap)
                            bitmap.recycle()
                            if (
                                file == null ||
                                    !CutoutActions.share(
                                        context,
                                        file,
                                        resources.getString(R.string.cutout_share_chooser),
                                    )
                            ) {
                                snackbar.show(resources.getString(R.string.cutout_failed))
                            }
                        }
                    },
                    onSave = {
                        runFileAction {
                            val bitmap = render()
                            if (bitmap == null) {
                                snackbar.show(resources.getString(R.string.cutout_save_failed))
                                return@runFileAction
                            }
                            val saved =
                                CutoutActions.saveToPictures(
                                    context,
                                    bitmap,
                                    CutoutRender.fileName(item, item.revision),
                                )
                            bitmap.recycle()
                            snackbar.show(
                                resources.getString(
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
                    onOpenModels = {
                        controller.dismiss()
                        onOpenModels()
                    },
                    modifier = cardModifier,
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
                        snackbar.show(resources.getString(R.string.cutout_collection_added, name))
                    }
                },
                onFailed = {
                    scope.launch {
                        snackbar.show(resources.getString(R.string.cutout_collection_failed))
                    }
                },
            )
        }

        if (current != null) {
            TextSelectionHost(
                state = textState,
                item = current,
                zoom = zooms[current.id.value],
                viewport = viewport,
                onCopy = {
                    val text = textController.copyText()
                    when {
                        text.isBlank() -> TextCopyResult.Empty
                        clipboard == null -> TextCopyResult.Failed
                        else ->
                            try {
                                // The label names the photo, and the extras carry the source,
                                // revision and line count so a paste can be traced back. Not every
                                // target reads extras; the label always survives.
                                val clip =
                                    ClipData.newPlainText(
                                        resources.getString(
                                            R.string.text_copy_label,
                                            current.displayName,
                                        ),
                                        text,
                                    )
                                clip.description.extras = copyExtras(current)
                                clipboard.setPrimaryClip(clip)
                                haptics.perform(view, LumaHapticEvent.Confirm)
                                TextCopyResult.Copied
                            } catch (_: Exception) {
                                TextCopyResult.Failed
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
                onSelectAll = textController::selectAll,
                onWiden = { textController.widen() },
                onStepLine = { textController.stepLine(it) },
                onHandleDrag = textController::dragHandle,
            )
        }

        if (current != null) {
            MoreSheet(
                visible = moreOpen,
                item = current,
                space = space,
                actions = actionOffers,
                onDismiss = { moreOpen = false },
                onDetails = {
                    moreOpen = false
                    openInfo()
                },
                onAction = { action, item ->
                    moreOpen = false
                    perform(action, item)
                },
            )
            // The one confirmation for both delete consequences and for leaving Locked. The copy
            // and the consequence come from the shared provider, never from this screen.
            val confirm = pendingConfirm
            if (confirm != null) {
                val title = photoActionConfirmTitle(confirm, space, 1)
                if (title != null) {
                    val item = currentItem
                    LumaDialog(
                        title = title,
                        body = photoActionConfirmBody(confirm, space),
                        confirmLabel = photoActionConfirmLabel(confirm, space).orEmpty(),
                        dismissLabel =
                            stringResource(app.luma.designsystem.R.string.photo_action_cancel),
                        icon = photoActionIcon(confirm, space),
                        destructive = confirm == PhotoAction.Delete,
                        onConfirm = {
                            pendingConfirm = null
                            if (item != null) {
                                when (confirm) {
                                    PhotoAction.Delete -> onDelete(item.id)
                                    PhotoAction.MoveOutOfLocked -> onMoveOutOfLocked(item.id)
                                    else -> Unit
                                }
                            }
                        },
                        onDismissRequest = { pendingConfirm = null },
                    )
                } else {
                    SideEffect { pendingConfirm = null }
                }
            }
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
    var loaded by
        remember(item, source) {
            val zone = java.time.ZoneId.systemDefault()
            mutableStateOf(catalogDetails(item, zone, java.time.LocalDate.now(zone)))
        }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val gone by rememberUpdatedState(onGone)
    LaunchedEffect(item, source, lifecycle) {
        source.observe(item).flowWithLifecycle(lifecycle).collect { d ->
            if (d == null) gone() else loaded = d
        }
    }
    content(loaded)
}

@Composable
private fun ViewerPage(
    item: MediaItem,
    /** The pager page this composition is, for arbitration against [PagerState.currentPage]. */
    page: Int,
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
    textActive: Boolean,
    canSelectText: Boolean,
    onSelectTextAction: () -> Unit,
    /** One long press: the hint resolves, then text, then the cutout (the caller arbitrates). */
    onLongPress: (NormPoint) -> Unit,
    onDragText: (NormPoint) -> Unit,
    onTapText: (NormPoint) -> Boolean,
    onDoubleTapText: (NormPoint) -> Boolean,
    onDismissText: () -> Unit,
    hintUi: CutoutHintUi?,
    onPhotoDown: (NormPoint?) -> Unit,
    onPhotoUp: () -> Unit,
    onHintPassComplete: () -> Unit,
    /** The finger has pulled this photo down: make it the viewer's anchor before it commits. */
    onDismissBegin: () -> Unit,
    onDismiss: (vx: Float, vy: Float, zoom: ViewerZoomState?) -> Unit,
    /** The page drew a frame; the viewer hides the opening tile only from this point on. */
    onPageDrawn: () -> Unit,
    /** 0 = no reveal; the media id asks this page to ramp its gain map. */
    revealEpoch: Long,
    /** The active page's gain-map/wide-gamut facts once it has framed pixels. */
    onColorFacts: (ViewerColorFacts) -> Unit,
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
    val textOpen by rememberUpdatedState(textActive)
    val longPress by rememberUpdatedState(onLongPress)
    val textDrag by rememberUpdatedState(onDragText)
    val textTap by rememberUpdatedState(onTapText)
    val textDoubleTap by rememberUpdatedState(onDoubleTapText)
    val dismissText by rememberUpdatedState(onDismissText)
    val textAction by rememberUpdatedState(onSelectTextAction)
    // A long press owns the rest of its gesture; this keeps detectTapGestures from also firing a
    // tap on the up (it returns the up before checking consumption).
    val longPressGuard = remember { booleanArrayOf(false) }
    val normOut = remember { FloatArray(2) }

    fun normAt(x: Float, y: Float): NormPoint? =
        TextGeometry.screenToNorm(
            x,
            y,
            fit.left,
            fit.top,
            fit.width,
            fit.height,
            if (isVideo) 1f else zoom.scale,
            if (isVideo) 0f else zoom.offsetX,
            if (isVideo) 0f else zoom.offsetY,
            normOut,
        )

    // Android's recognised long-press commits the request. Releasing after recognition
    // must not cancel a cold model load or gate the action card on animation progress.
    val reveal = remember(item.id) { Animatable(0f) }
    val veil = remember(item.id) { Animatable(0f) }
    val completion = remember(item.id) { Animatable(0f) }
    LaunchedEffect(cutoutUi?.phase, cutoutUi?.generation, reduced) {
        when (cutoutUi?.phase) {
            CutoutPhase.Working -> {
                completion.snapTo(0f)
                reveal.snapTo(0f)
                if (reduced) veil.snapTo(0.45f) else veil.animateTo(1f, tween(100))
            }
            CutoutPhase.Ready -> {
                if (reduced) {
                    veil.snapTo(0f)
                    reveal.snapTo(1f)
                    completion.snapTo(1f)
                } else {
                    launch { veil.animateTo(0f, tween(83)) }
                    launch { reveal.animateTo(1f, tween(CONTOUR_MS, easing = LumaEasing.Standard)) }
                    completion.snapTo(0f)
                    completion.animateTo(
                        1f,
                        tween(520, easing = androidx.compose.animation.core.LinearEasing),
                    )
                }
            }
            else -> {
                if (reduced) {
                    veil.snapTo(0f)
                    reveal.snapTo(0f)
                    completion.snapTo(0f)
                } else {
                    launch { reveal.animateTo(0f, tween(RELEASE_MS)) }
                    completion.snapTo(0f)
                    veil.animateTo(0f, tween(240, easing = LumaEasing.Standard))
                }
            }
        }
    }

    // Which page's layer carries the dismiss transform and may start one. A page turn can still be
    // landing when the next gesture begins: then the page closest to the snap position (the one
    // under the finger, more than half on screen) is the photo being dismissed, not the index the
    // pager has settled on. Read from the pointer loop and the draw lambda, never per frame.
    fun ownsMotion(): Boolean =
        when {
            motion.phase == ViewerPhase.Opening -> currentFlag
            pagerState.isScrollInProgress -> page == pagerState.currentPage
            else -> currentFlag
        }

    val handler =
        remember(item.id) {
            object : ViewerPageGestureHandler {
                override fun onDown() {
                    zoom.stop()
                    if (details.isEngaged) scope.launch { details.stop() }
                }

                override fun isZoomed() = !isVideo && zoom.isZoomed

                override fun canPanX(dx: Float) = zoom.canPanX(dx)

                override fun canDismiss() = canDismiss && ownsMotion()

                override fun canOpenDetails() =
                    detailsFlag && currentFlag && motion.phase == ViewerPhase.Open

                override fun isPagerSettling() = pagerState.isScrollInProgress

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

                override fun onDismissStart(at: Offset) {
                    // The selection is drawn in screen space; a dismiss drag would leave it behind
                    // the moving photo. Close it, then let the drag own the frame.
                    dismissText()
                    // The photo leaving the viewer is this page's, even if the pager is still
                    // landing it: adopt it now so the close lands on the right tile.
                    onDismissBegin()
                    motion.beginDrag(at.x, at.y, item.id.value)
                }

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
    val actionSelectText = stringResource(R.string.viewer_action_select_text)
    val zoomed = zoom.isZoomed
    val zoomedLabel = stringResource(R.string.viewer_zoomed)
    val openInfo by rememberUpdatedState(onOpenInfo)
    val photoDown by rememberUpdatedState(onPhotoDown)
    val photoUp by rememberUpdatedState(onPhotoUp)

    Box(
        Modifier.fillMaxSize()
            .viewerPageGestures(handler)
            .pointerInput(item.id) {
                detectTapGestures(
                    // The hint tracks the pointer itself: inside its contour it holds for the
                    // long-press it taught, elsewhere the gesture wins.
                    onPress = { offset ->
                        val out = FloatArray(2)
                        photoDown(
                            if (zoom.imagePoint(offset.x, offset.y, out)) NormPoint(out[0], out[1])
                            else null
                        )
                        tryAwaitRelease()
                        photoUp()
                    },
                    onTap = { offset ->
                        // A long press consumed this gesture; never let its up toggle chrome.
                        if (longPressGuard[0]) return@detectTapGestures
                        if (textOpen) {
                            // Inside keeps the selection, outside dismisses. Always consumed.
                            textTap(normAt(offset.x, offset.y) ?: NormPoint(-1f, -1f))
                        } else {
                            motion.toggleChrome()
                        }
                    },
                    onDoubleTap = { offset ->
                        if (textOpen) {
                            val point = normAt(offset.x, offset.y)
                            // On the chosen words a double-tap widens the selection; anywhere
                            // else it is still the viewer's zoom.
                            if (point != null && textDoubleTap(point)) return@detectTapGestures
                        }
                        if (!isVideo) zoom.doubleTap(scope, offset.x, offset.y)
                    },
                )
            }
            .pointerInput(item.id) {
                // Long-press owns tap-then-drag: word under the finger, then extend by word.
                // The platform timeout is read, never hard-coded; touch slop or a second finger
                // cancels into the page's existing pinch/pan/dismiss arbitration.
                val slopPx = viewConfiguration.touchSlop
                val timeout = viewConfiguration.longPressTimeoutMillis
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    longPressGuard[0] = false
                    var movedX = 0f
                    var movedY = 0f
                    var last = down.position
                    // null means the platform long-press timeout elapsed; false means the gesture
                    // became a drag, a lift or a second finger before the threshold.
                    val endedEarly =
                        withTimeoutOrNull(timeout) {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) return@withTimeoutOrNull true
                                if (event.changes.count { it.pressed } > 1)
                                    return@withTimeoutOrNull true
                                movedX += change.position.x - last.x
                                movedY += change.position.y - last.y
                                last = change.position
                                if (abs(movedX) > slopPx || abs(movedY) > slopPx)
                                    return@withTimeoutOrNull true
                            }
                            @Suppress("UNREACHABLE_CODE") false
                        }
                    if (endedEarly != null) return@awaitEachGesture
                    // Even an ineligible long press owns the rest of its gesture: it must not turn
                    // into a tap or a drag, which is what detectTapGestures guaranteed before.
                    longPressGuard[0] = true
                    if (
                        !isVideo &&
                            currentFlag &&
                            !pagerState.isScrollInProgress &&
                            motion.phase == ViewerPhase.Open
                    ) {
                        val point = normAt(down.position.x, down.position.y)
                        if (point != null) {
                            // The platform long-press threshold is the commitment point.
                            // Inference and its feedback continue after the finger lifts.
                            longPress(point)
                        }
                    }
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null) {
                            break
                        }
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        // The controller ignores a move that stays on the same word, so this is
                        // not a recomposition per frame.
                        if (textOpen) {
                            normAt(change.position.x, change.position.y)?.let { textDrag(it) }
                        }
                        change.consume()
                    }
                }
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
                    // Only offered when a committed read with word boxes exists for this photo: no
                    // affordance that opens an empty surface, and no hidden interactive layer.
                    if (canSelectText && !isVideo) {
                        add(
                            CustomAccessibilityAction(actionSelectText) {
                                textAction()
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
                // The photo being dragged owns the transform even while the pager is still landing
                // it; without that, a drag that starts mid-turn moved the outgoing photo instead.
                if (motion.ownsPhoto(item.id.value, isCurrent)) {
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
                    onDrawn = onPageDrawn,
                    onColorFacts = onColorFacts,
                    revealEpoch = revealEpoch,
                )
            }
            if (!reduced && isCurrent) {
                app.luma.feature.viewer.cutout.CutoutBreeze(
                    point = cutoutUi?.point,
                    dwell = { veil.value },
                    completion = { completion.value },
                    modifier = Modifier.matchParentSize(),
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
            val cut = cutoutUi?.cutout?.takeIf { it.mediaId == item.id }
            if (isCurrent && cut != null) {
                CutoutContour(
                    cutout = cut,
                    zoom = zoom,
                    // The Ready edge fades in over 120 ms and is revealed bottom-up with the
                    // press: the line arrives with the air, never whole before it.
                    fadeInMillis = if (reduced) 0 else 120,
                    pulse = { completion.value },
                    reveal = { reveal.value },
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

/**
 * Reads the text state in the smallest scope that needs it: a word drag recomposes this host and
 * its overlay only, never the pager, chrome or viewer motion.
 */
@Composable
private fun TextSelectionHost(
    state: State<TextUi>,
    item: MediaItem,
    zoom: ViewerZoomState?,
    viewport: Size,
    onCopy: () -> TextCopyResult,
    onSearch: () -> Unit,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onWiden: () -> Unit,
    onStepLine: (Int) -> Unit,
    onHandleDrag: (start: Boolean, point: NormPoint) -> Unit,
) {
    when (val ui = state.value) {
        is TextUi.Lines ->
            TextSelectionOverlay(
                ui = ui,
                item = item,
                zoom = zoom,
                viewport = viewport,
                onCopy = onCopy,
                onSearch = onSearch,
                onClose = onClose,
                onSelectAll = onSelectAll,
                onWiden = onWiden,
                onStepLine = onStepLine,
                onHandleDrag = onHandleDrag,
            )
        is TextUi.Loading ->
            TextSelectionNotice(
                message = stringResource(R.string.text_select_title),
                onClose = onClose,
            )
        is TextUi.Unavailable ->
            TextSelectionNotice(message = textFailureText(ui.reason), onClose = onClose)
        TextUi.Idle -> Unit
    }
}

@Composable
internal fun MoreSheet(
    visible: Boolean,
    item: MediaItem,
    space: PhotoSpace,
    actions: List<PhotoActionOffer>,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onAction: (PhotoAction, MediaItem) -> Unit,
) {
    val context = LocalContext.current
    val library = space == PhotoSpace.Library
    val delete = actions.firstOrNull { it.action == PhotoAction.Delete }
    val compact = LocalDensity.current.fontScale <= 1.25f
    val shortcuts = actions.filter { it.action == PhotoAction.Share || it.action == PhotoAction.Edit }
    val remaining = actions.filter { it != delete && it !in shortcuts }
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 8.dp)) {
            val summary = remember(item.id, item.revision, item.sizeBytes, item.widthPx, item.heightPx, context) {
                listOfNotNull(
                    if (item.widthPx > 0 && item.heightPx > 0) "${item.widthPx} × ${item.heightPx}" else null,
                    if (item.sizeBytes > 0) android.text.format.Formatter.formatShortFileSize(context, item.sizeBytes) else null,
                ).joinToString("  ·  ")
            }
            LumaListRow(
                title = stringResource(R.string.viewer_details),
                supporting = summary.takeIf { it.isNotEmpty() },
                leading = { LumaIcon(LumaIcons.Info, null) },
                showChevron = true,
                onClick = onDetails,
            )
            if (compact && shortcuts.isNotEmpty()) {
                androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    shortcuts.forEach { offer ->
                        app.luma.designsystem.component.LumaToolbarAction(
                            photoActionIcon(offer.action, space),
                            photoActionLabel(offer.action, space),
                            onClick = { onAction(offer.action, item) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            app.luma.designsystem.component.LumaDivider(inset = 16.dp)
            val rows = if (compact) remaining else shortcuts + remaining
            rows.forEach { offer ->
                LumaListRow(
                    photoActionLabel(offer.action, space),
                    leading = { LumaIcon(photoActionIcon(offer.action, space), null) },
                    onClick = { onAction(offer.action, item) },
                )
            }
            // Only the library may grant the actual URI to another app. Locked has its own share path.
            if (library) {
                app.luma.designsystem.component.LumaDivider(inset = 16.dp)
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
            }
            if (delete != null) {
                app.luma.designsystem.component.LumaDivider(inset = 16.dp)
                LumaListRow(
                    photoActionLabel(delete.action, space),
                    leading = { LumaIcon(photoActionIcon(delete.action, space), null, tint = LumaTheme.colors.error) },
                    onClick = { onAction(delete.action, item) },
                )
            }
        }
    }
}

/**
 * Headroom while a large SDR sheet (Details) covers an HDR photo. Android's guidance for a mixed
 * SDR/HDR scene is about 2x; a full-screen photo alone gets the system default.
 */
private const val DETAILS_HEADROOM = 2f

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
internal fun share(context: android.content.Context, item: MediaItem) {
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

// The cutout reveal. These are the design targets for the one bold moment; every one is a guess
// until measured on a device at 1x (the Pixel 9 benchmark build), and the task record says so.
private const val RELEASE_MS = 180
private const val CONTOUR_MS = 260

/** Past this point the press is committed: release no longer settles it back. */

/** Why the text surface cannot show boxes, in the same words the details sheet uses. */
@Composable
private fun textFailureText(reason: TextFailure): String =
    stringResource(
        when (reason) {
            TextFailure.NoText -> R.string.text_select_none
            TextFailure.NotRead -> R.string.text_select_not_read
            TextFailure.NoBoxes -> R.string.text_select_no_boxes
            TextFailure.Video -> R.string.text_select_video
            TextFailure.Document -> R.string.text_select_document
            TextFailure.OutOfScope -> R.string.cutout_out_of_scope
            TextFailure.Failed -> R.string.cutout_failed
        }
    )

/** Clipboard metadata keys: where the characters came from, and which revision was read. */
private const val TEXT_EXTRA_SOURCE = "app.luma.text.sourceUri"
private const val TEXT_EXTRA_MEDIA_ID = "app.luma.text.mediaId"
private const val TEXT_EXTRA_REVISION = "app.luma.text.revision"
private const val TEXT_EXTRA_LINES = "app.luma.text.lines"

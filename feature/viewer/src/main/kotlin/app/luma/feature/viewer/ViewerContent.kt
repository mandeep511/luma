package app.luma.feature.viewer

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.chrome.ViewerBottomBar
import app.luma.feature.viewer.chrome.ViewerTopBar
import app.luma.feature.viewer.details.MediaDetails
import app.luma.feature.viewer.details.ViewerDetailsLayer
import app.luma.feature.viewer.details.ViewerDetailsProgress
import app.luma.feature.viewer.details.ViewerDetailsSource
import app.luma.feature.viewer.image.ViewerImageLoader
import app.luma.feature.viewer.image.ViewerPhoto
import app.luma.feature.viewer.pager.ViewerPageGestureHandler
import app.luma.feature.viewer.pager.ViewerWindow
import app.luma.feature.viewer.pager.viewerPageGestures
import app.luma.feature.viewer.transition.ViewerMotion
import app.luma.feature.viewer.transition.ViewerPhase
import app.luma.feature.viewer.transition.ViewerReturnTarget
import app.luma.feature.viewer.video.ViewerPlayer
import app.luma.feature.viewer.video.ViewerVideoControls
import app.luma.feature.viewer.video.ViewerVideoSurface
import app.luma.feature.viewer.video.rememberViewerPlayer
import app.luma.feature.viewer.zoom.ViewerZoomState
import app.luma.feature.viewer.zoom.fitRect
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The viewer, stateless over its data: a keyed pager of full-screen media with zoom, drag to
 * dismiss, the lens open/close, chrome, actions, details and predictive back.
 *
 * Phase discipline (CLAUDE.md): gesture and animation values live in [ViewerMotion],
 * [ViewerZoomState] and [ViewerDetailsProgress] and are read only in graphicsLayer lambdas. This
 * composable recomposes when the window, the settled page, the favourite flag or a coarse state
 * (chrome shown, details open, phase) changes; never per frame.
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
    onEdit: (MediaId) -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    returnTarget: ViewerReturnTarget? = null,
    startWithDetails: Boolean = false,
    animateOpen: Boolean = true,
) {
    val density = LocalDensity.current
    val reduced = LumaTheme.motion.reduced
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val haptics = LumaTheme.haptics
    val motion = remember { ViewerMotion(density.density, reduced, scope) }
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
    val currentBack by rememberUpdatedState(onBack)
    val currentSettled by rememberUpdatedState(onPageSettled)
    val player = rememberViewerPlayer()

    val current: MediaItem? =
        window.items.getOrNull(window.indexOf(currentId))
            ?: window.items.getOrNull(pagerState.settledPage)

    motion.onClosed = {
        returnTarget?.setHidden(null)
        currentBack?.invoke()
    }
    motion.onArmedChanged = { armed ->
        if (armed) haptics.perform(view, LumaHapticEvent.ScrubEnter)
    }

    // Keep the pager on the current photo when the window grows in front of it or is trimmed.
    LaunchedEffect(window) {
        val i = window.indexOf(currentId)
        if (i >= 0 && i != pagerState.currentPage && !pagerState.isScrollInProgress) {
            pagerState.scrollToPage(i)
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .collect { page ->
                val item = window.items.getOrNull(page) ?: return@collect
                if (item.id != currentId) {
                    zooms[currentId.value]?.reset(null, animated = false)
                    currentId = item.id
                }
                currentSettled(item.id)
                returnTarget?.ensureVisible(item.id.value)
                returnTarget?.setHidden(item.id.value)
            }
    }
    // The open: grow from the tile in the frame the viewport is known.
    LaunchedEffect(viewport) {
        if (viewport == Size.Zero || motion.phase != ViewerPhase.Opening) return@LaunchedEffect
        motion.setViewport(viewport.width, viewport.height)
        val item = current ?: return@LaunchedEffect
        if (!animateOpen) {
            motion.snapOpen()
        } else {
            returnTarget?.setHidden(item.id.value)
            motion.open(
                returnTarget?.boundsOf(item.id.value),
                with(density) { TILE_CORNER.toPx() },
                fitRect(viewport, item),
            )
        }
        if (startWithDetails) details.snapTo(1f)
    }
    // Immersive viewing: system bars follow the chrome.
    ImmersiveSystemBars(hidden = !motion.chromeShown && motion.phase == ViewerPhase.Open)

    val detailsOpen = details.isOpen
    val detailsEngaged = details.isEngaged
    val interactive by remember {
        derivedStateOf {
            motion.chromeShown && motion.phase == ViewerPhase.Open && details.value < 0.4f
        }
    }

    fun close() {
        val item = current ?: return currentBack?.invoke() ?: Unit
        val fit = fitRect(viewport, item)
        motion.close(
            fit = fit,
            zoom = zooms[item.id.value],
            target = returnTarget?.boundsOf(item.id.value),
        )
    }

    PredictiveBackHandler(enabled = onBack != null && motion.phase != ViewerPhase.Closing) { events
        ->
        val closingDetails = details.isOpen
        try {
            events.collect { e ->
                if (closingDetails) {
                    // The print previews growing back toward fit.
                    details.snapTo(1f - 0.35f * e.progress)
                } else {
                    motion.backProgress(e.progress, e.swipeEdge == BackEventCompat.EDGE_LEFT)
                }
            }
            if (closingDetails) details.close() else close()
        } catch (e: CancellationException) {
            if (closingDetails) scope.launch { details.open() } else motion.backCancelled()
            throw e
        }
    }

    Box(
        modifier.fillMaxSize().onSizeChanged {
            viewport = Size(it.width.toFloat(), it.height.toFloat())
        }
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
                userScrollEnabled = !detailsOpen && motion.phase == ViewerPhase.Open,
                flingBehavior =
                    PagerDefaults.flingBehavior(
                        pagerState,
                        snapAnimationSpec = spring(Spring.DampingRatioNoBouncy, ViewerMotion.CARRY),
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
                    pagerState = pagerState,
                    zooms = zooms,
                    scope = scope,
                    canDismiss = onBack != null,
                    onDismiss = { vx, vy, zoom ->
                        motion.endDrag(vx, vy, fitRect(viewport, item), zoom) {
                            returnTarget?.boundsOf(item.id.value)
                        }
                    },
                )
            }
        }

        if (detailsEngaged && current != null) {
            val loaded: MediaDetails? by
                produceState<MediaDetails?>(null, current.id) {
                    value = detailsSource.details(current)
                }
            ViewerDetailsLayer(
                item = current,
                details = loaded,
                progress = details,
                photo = { m -> ViewerPhoto(current, images, null, true, m) },
                onRequestClose = { scope.launch { details.close() } },
            )
        }

        if (current != null) {
            val chromeAlpha = remember { { motion.chromeAlpha(details.value) } }
            ViewerTopBar(
                title = remember(current.id, current.sortTimeMillis) { formatTitle(current) },
                subtitle = null,
                alpha = chromeAlpha,
                interactive = interactive,
                onBack = { close() },
                onTitleClick = { scope.launch { details.open() } },
                onMore = { moreOpen = true },
                modifier = Modifier.align(Alignment.TopCenter),
            )
            val context = LocalContext.current
            ViewerBottomBar(
                favourite = favourite,
                alpha = chromeAlpha,
                interactive = interactive,
                canEdit = current.kind == MediaKind.Image,
                onShare = { share(context, current) },
                onEdit = { onEdit(current.id) },
                onFavourite = {
                    haptics.perform(
                        view,
                        if (favourite) LumaHapticEvent.ToggleOff else LumaHapticEvent.ToggleOn,
                    )
                    onToggleFavourite()
                },
                onMore = { moreOpen = true },
                modifier = Modifier.align(Alignment.BottomCenter),
                above = {
                    if (current.kind == MediaKind.Video) {
                        ViewerVideoControls(player, current, Modifier.fillMaxWidth())
                    }
                },
            )
            MoreSheet(
                visible = moreOpen,
                item = current,
                onDismiss = { moreOpen = false },
                onDetails = {
                    moreOpen = false
                    scope.launch { details.open() }
                },
            )
        }
    }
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
    pagerState: PagerState,
    zooms: HashMap<Long, ViewerZoomState>,
    scope: CoroutineScope,
    canDismiss: Boolean,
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
    zoom.setGeometry(
        viewport.width,
        viewport.height,
        fit.left,
        fit.top,
        fit.width,
        fit.height,
        item.widthPx.coerceAtLeast(item.heightPx),
    )
    val decay = rememberSplineBasedDecay<Float>()
    val currentFlag by rememberUpdatedState(isCurrent)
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

                override fun canOpenDetails() = currentFlag && motion.phase == ViewerPhase.Open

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

    Box(
        Modifier.fillMaxSize()
            .viewerPageGestures(handler)
            .pointerInput(item.id) {
                detectTapGestures(
                    onTap = { motion.toggleChrome() },
                    onDoubleTap = { if (!isVideo) zoom.doubleTap(scope, it.x, it.y) },
                )
            }
            .semantics {
                contentDescription = description
                if (zoomed) stateDescription = zoomedLabel
                customActions = buildList {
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
                            scope.launch { details.open() }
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
                    motion.applyPhoto(this, fit, if (isVideo) null else zoom)
                    // Details draws the print from the same pixels; hide ours while it is engaged.
                    if (details.value > 0f) alpha = 0f
                }
            }
        if (isVideo) {
            ViewerVideoSurface(item, player, images, active = isCurrent, modifier = box)
        } else {
            ViewerPhoto(item, images, zoom, active = isCurrent, modifier = box)
        }
    }
}

/** Sizes and places the child exactly at [fit] (px, no dp rounding). */
private fun Modifier.fitBox(fit: Rect): Modifier = layout { measurable, constraints ->
    val w = fit.width.toInt().coerceAtLeast(1)
    val h = fit.height.toInt().coerceAtLeast(1)
    val placeable = measurable.measure(Constraints.fixed(w, h))
    layout(constraints.maxWidth, constraints.maxHeight) {
        placeable.place(fit.left.toInt(), fit.top.toInt())
    }
}

@Composable
private fun MoreSheet(
    visible: Boolean,
    item: MediaItem,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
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
                val later = stringResource(R.string.viewer_coming_later)
                LumaListRow(
                    stringResource(R.string.viewer_slideshow),
                    supporting = later,
                    leading = { LumaIcon(LumaIcons.Play, null) },
                    enabled = false,
                )
                LumaListRow(
                    stringResource(R.string.viewer_copy_text),
                    supporting = later,
                    leading = { LumaIcon(LumaIcons.Markup, null) },
                    enabled = false,
                )
            }
        }
    }
}

@Composable
private fun ImmersiveSystemBars(hidden: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    DisposableEffect(hidden) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (hidden) controller.hide(WindowInsetsCompat.Type.systemBars())
            else controller.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (hidden && window != null) {
                WindowCompat.getInsetsController(window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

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

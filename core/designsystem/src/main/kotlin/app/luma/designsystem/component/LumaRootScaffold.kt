package app.luma.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import app.luma.designsystem.foundation.LocalRootPageInteracting
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import app.luma.designsystem.foundation.PageArrivalRequest
import app.luma.designsystem.foundation.PageArrivalViewport
import app.luma.designsystem.foundation.LocalPageArrivalViewport
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaWindow
import app.luma.designsystem.foundation.lumaPageArrival
import app.luma.designsystem.theme.LumaTheme

/**
 * Window geometry for a root screen whose chrome floats above edge-to-edge content.
 *
 * [start] and [end] are the safe-drawing insets (display cutout, or a side navigation bar in
 * landscape); [statusBar] is the top system-bar inset (read by a scrolling grid's return/reselect
 * maths so it rests below the bar); [navigationBar] is the bottom gesture/three-button inset;
 * [contentBottom] is [navigationBar] plus the floating dock's clearance, or just [navigationBar]
 * when the dock is a start-edge rail. Screens add their own grid inset with [contentPadding];
 * nobody reads `WindowInsets.navigationBars` or hardcodes the dock's clearance themselves.
 */
@Immutable
data class LumaRootInsets(
    val start: Dp,
    val end: Dp,
    val statusBar: Dp,
    val navigationBar: Dp,
    val contentBottom: Dp,
) {
    /**
     * Padding for a scrolling content area: the screen's own [inset] plus the safe horizontal
     * insets, and a bottom that always clears the dock (or only the navigation bar in rail mode).
     */
    fun contentPadding(inset: Dp, top: Dp = 0.dp): PaddingValues =
        PaddingValues(
            start = inset + start,
            end = inset + end,
            top = top,
            bottom = contentBottom,
        )
}

/** Measures [LumaRootInsets] once per inset/window change; never per-screen magic numbers. */
@Composable
fun rememberLumaRootInsets(): LumaRootInsets {
    val horizontalDock = LumaWindow.info.dockOrientation == LumaDockOrientation.Horizontal
    val direction = LocalLayoutDirection.current
    val density = LocalDensity.current
    // Horizontal cutout/side-navigation insets plus the bottom navigation bar. The status-bar top
    // inset belongs to the screen's own header, never to the content padding.
    val safe =
        WindowInsets.safeDrawing.only(
            WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
        )
    val padding = safe.asPaddingValues()
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navigationBar = with(density) { safe.getBottom(this).toDp() }
    val dockClearance =
        if (horizontalDock) LumaTheme.layout.dock.contentClearance else 0.dp
    return LumaRootInsets(
        start = padding.calculateStartPadding(direction),
        end = padding.calculateEndPadding(direction),
        statusBar = statusBar,
        navigationBar = navigationBar,
        contentBottom = navigationBar + dockClearance,
    )
}

/**
 * Chrome shared by every root screen with a floating dock (All, Folders): an edge-to-edge content
 * area, the dock and its AI Search circle placed 12dp above the system navigation inset, then the
 * snackbar above the dock and [overlays] (sheets, dialogs) above everything.
 *
 * This is the only place that knows where the dock is and how much room it needs. Content receives
 * [LumaRootInsets] and pads itself with [LumaRootInsets.contentPadding]; a floating control uses
 * [LumaRootInsets.contentBottom] from the bottom edge. The dock is not drawn when the window uses
 * the start-edge rail (:app draws that), nor when [dockVisible] is false because selection or the
 * photo picker replaced root chrome.
 *
 * Screens without a dock use [LumaScaffold] (child tasks) or stay deliberately edge-to-edge
 * (viewer, editor). Neither should apply status-bar padding by hand.
 */
@Composable
fun LumaRootScaffold(
    modifier: Modifier = Modifier,
    dock: @Composable () -> Unit = {},
    dockVisible: Boolean = true,
    snackbar: LumaSnackbarHostState? = null,
    /**
     * The root-level All / Folders / Explore swipe, when this screen is a root that may hand the
     * gesture to the host. Null disables it (child tasks, pickers, selection, sheets). The gesture
     * itself is gated by [RootPageGesture]; see `LumaRootPaging.kt`.
     */
    swipe: RootSwipe? = null,
    overlays: @Composable BoxScope.() -> Unit = {},
    /** Local body scope, such as Folders / Collections. Initial composition never animates. */
    arrivalKey: Any? = null,
    content: @Composable BoxScope.(LumaRootInsets) -> Unit,
) {
    val insets = rememberLumaRootInsets()
    val viewport = remember { PageArrivalViewport() }
    val scrolling = rememberUpdatedState(swipe?.scrolling == true)
    val interacting = remember { { scrolling.value } }
    val events = remember { RootArrivalScope() }
    val rootRequest = swipe?.arrivalRequest
    val request = remember(rootRequest, arrivalKey) { events.next(rootRequest, arrivalKey) }
    val horizontalDock = LumaWindow.info.dockOrientation == LumaDockOrientation.Horizontal
    val dockSpec = LumaTheme.layout.dock
    val dockInsets =
        Modifier.windowInsetsPadding(
            WindowInsets.safeDrawing.only(
                WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
            )
        )
    // A snackbar must ride above the keyboard too; union avoids counting the navigation bar twice.
    val snackbarInsets =
        Modifier.windowInsetsPadding(
            WindowInsets.safeDrawing
                .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                .union(WindowInsets.ime)
        )
    Box(
        modifier
            .fillMaxSize()
            .then(if (swipe == null) Modifier else Modifier.rootPageSwipe(swipe))
            .background(LumaTheme.colors.canvas)
    ) {
        CompositionLocalProvider(
            LocalPageArrivalViewport provides viewport,
            LocalRootPageInteracting provides interacting,
        ) {
            Box(
                Modifier.fillMaxSize()
                    .onGloballyPositioned { viewport.top = it.positionInRoot().y }
                    .lumaPageArrival(request) { viewport.headerBottom - viewport.top }
            ) { content(insets) }
        }
        // Root grids may scroll under the status bar; the fade makes that deliberate instead of a
        // hard cut through the header. It is canvas-coloured, so it is invisible while the header
        // rests below the bar and only shows the content dissolving into the surface as it passes.
        StatusBarFade()
        if (horizontalDock && dockVisible) {
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .then(dockInsets)
                    .padding(bottom = dockSpec.bottomOffset)
            ) {
                dock()
            }
        }
        if (snackbar != null) {
            LumaSnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter)
                    .then(snackbarInsets)
                    .padding(bottom = if (horizontalDock) dockSpec.contentClearance else 16.dp),
            )
        }
        overlays()
    }
}

/** Chooses the event, rather than composition lifetime, that owns this body's arrival. */
private class RootArrivalScope {
    private var initialized = false
    private var root: PageArrivalRequest? = null
    private var scope: Any? = null

    fun next(request: PageArrivalRequest?, scopeKey: Any?): PageArrivalRequest? {
        val result = when {
            !initialized || root !== request -> request
            scope != scopeKey -> PageArrivalRequest()
            else -> null
        }
        initialized = true
        root = request
        scope = scopeKey
        return result
    }
}

/**
 * A quiet canvas fade over the status-bar strip for root grids that scroll under it. The gradient
 * is the surface's own colour, never a new overlay: at rest the header sits below the bar and the
 * fade is invisible; while scrolling, content dissolves into the canvas instead of being cut by the
 * system icons. Same idea as the viewer's chrome scrim, at root volume.
 */
@Composable
private fun BoxScope.StatusBarFade() {
    val canvas = LumaTheme.colors.canvas
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(
        Modifier.align(Alignment.TopCenter)
            .fillMaxWidth()
            .height(statusBar + 14.dp)
            .background(
                Brush.verticalGradient(
                    0f to canvas,
                    0.62f to canvas.copy(alpha = 0.72f),
                    1f to Color.Transparent,
                )
            )
    )
}

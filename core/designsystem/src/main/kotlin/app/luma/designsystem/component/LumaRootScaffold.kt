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
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaWindow
import app.luma.designsystem.theme.LumaTheme

/**
 * Window geometry for a root screen whose chrome floats above edge-to-edge content.
 *
 * [start] and [end] are the safe-drawing insets (display cutout, or a side navigation bar in
 * landscape); [navigationBar] is the bottom gesture/three-button inset; [contentBottom] is
 * [navigationBar] plus the floating dock's clearance, or just [navigationBar] when the dock is a
 * start-edge rail. Screens add their own grid inset with [contentPadding]; nobody reads
 * `WindowInsets.navigationBars` or hardcodes the dock's clearance themselves.
 */
@Immutable
data class LumaRootInsets(
    val start: Dp,
    val end: Dp,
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
    val navigationBar = with(density) { safe.getBottom(this).toDp() }
    val dockClearance =
        if (horizontalDock) LumaTheme.layout.dock.contentClearance else 0.dp
    return LumaRootInsets(
        start = padding.calculateStartPadding(direction),
        end = padding.calculateEndPadding(direction),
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
    overlays: @Composable BoxScope.() -> Unit = {},
    content: @Composable BoxScope.(LumaRootInsets) -> Unit,
) {
    val insets = rememberLumaRootInsets()
    val horizontalDock = LumaWindow.info.dockOrientation == LumaDockOrientation.Horizontal
    val dockSpec = LumaTheme.layout.dock
    val dockInsets =
        Modifier.windowInsetsPadding(
            WindowInsets.safeDrawing.only(
                WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
            )
        )
    Box(modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        content(insets)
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
                    .then(dockInsets)
                    .padding(bottom = if (horizontalDock) dockSpec.contentClearance else 16.dp),
            )
        }
        overlays()
    }
}

package app.luma.feature.viewer.chrome

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.luma.feature.viewer.image.ViewerColorMode

/**
 * Applies the viewer's colour mode to the Activity window.
 *
 * This is the Luma translation of Google Photos' `ScreenColorModeMixin` (`yny`), reduced to
 * the part a single-Activity Compose app needs:
 *
 * - **API 35+** writes `LayoutParams.colorMode` and `desiredHdrHeadroom` in one transaction,
 *   exactly as Google does, so the mode and the headroom never disagree for a frame. `0f` means
 *   "let the system choose", which is what Photos asks for on entering HDR.
 * - **API 34** uses `Window.setColorMode`. Google additionally nudges the decor alpha by
 *   0.01 % for 100 ms to force a colour-mode redraw on Android 14; our reveal invalidates the
 *   photo for 1.5 s anyway, and reduced motion invalidates once explicitly below, so the nudge
 *   is not needed and its full-window alpha animation is not worth carrying.
 * - **Below 34** HDR is not rendered by the platform, so an HDR request degrades to the
 *   wide-gamut window (the P3 half of the same effect).
 *
 * The previous window state is captured once and restored on pause, on dispose and when the
 * viewer leaves. That matters: an HDR window makes surrounding SDR chrome *perceptually*
 * dimmer, and the grid behind the viewer must never inherit it.
 */
@Composable
internal fun ViewerColorWindow(mode: ViewerColorMode, headroom: Float) {
    val view = LocalView.current
    if (view.isInEditMode) return
    val context = LocalContext.current
    val window = remember(context) { context.findActivity()?.window }
    if (window == null) return

    // Captured before this entry changes anything, so a push over the viewer or a close restores
    // whatever the app itself chose.
    val previous = remember(window) { WindowColorState.of(window) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val resumed by lifecycle.currentStateAsState()

    LaunchedEffect(window, resumed, mode, headroom) {
        if (resumed.isAtLeast(Lifecycle.State.RESUMED)) {
            window.applyViewerColor(mode, headroom)
        } else {
            window.restoreColor(previous)
        }
    }
    DisposableEffect(window) {
        onDispose { window.restoreColor(previous) }
    }
}

private class WindowColorState(val colorMode: Int, val headroom: Float) {
    companion object {
        fun of(window: Window): WindowColorState {
            val attributes = window.attributes
            return WindowColorState(
                colorMode = attributes.colorMode,
                // The headroom attribute exists from API 35; reading it below that would throw.
                headroom = if (Build.VERSION.SDK_INT >= 35) attributes.desiredHdrHeadroom else 0f,
            )
        }
    }
}

private fun Window.applyViewerColor(mode: ViewerColorMode, headroom: Float) {
    val colorMode =
        when (mode) {
            ViewerColorMode.Hdr ->
                if (Build.VERSION.SDK_INT >= 34) ActivityInfo.COLOR_MODE_HDR
                else ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
            ViewerColorMode.WideGamut -> ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
            ViewerColorMode.Default -> ActivityInfo.COLOR_MODE_DEFAULT
        }
    if (Build.VERSION.SDK_INT >= 35) {
        val attributes = attributes
        attributes.colorMode = colorMode
        // 0 = system default. Google Photos uses the same value when it enters HDR; a hard cap
        // here would be our taste imposed on a photo we did not shoot.
        attributes.desiredHdrHeadroom = headroom
        this.attributes = attributes
    } else {
        this.colorMode = colorMode
        if (colorMode == ActivityInfo.COLOR_MODE_HDR) decorView.invalidate()
    }
}

private fun Window.restoreColor(previous: WindowColorState) {
    if (Build.VERSION.SDK_INT >= 35) {
        val attributes = attributes
        attributes.colorMode = previous.colorMode
        attributes.desiredHdrHeadroom = previous.headroom
        this.attributes = attributes
    } else {
        colorMode = previous.colorMode
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

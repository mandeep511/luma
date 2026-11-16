package app.luma.feature.viewer

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import app.luma.core.model.MediaId
import app.luma.core.model.ViewerOrigin
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarResult
import app.luma.designsystem.component.LumaSnackbarTone
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.transition.ViewerReturnTarget
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.serialization.Serializable

/**
 * Navigation 3 key for this feature. Ids are raw longs so the key stays trivially serializable.
 * [details] opens with the details sheet up (`gallery://viewer/{id}/details`).
 */
@Serializable
data class ViewerRoute(
    val mediaId: Long,
    val details: Boolean = false,
    @Serializable(with = ViewerOriginSerializer::class)
    val origin: ViewerOrigin = ViewerOrigin.All(),
    /**
     * Opened from a selected tile's expand affordance: the viewer keeps the selection control for
     * its whole life, even when nothing is selected, and Back returns to the grid still in
     * selection mode.
     */
    val selecting: Boolean = false,
) : NavKey

/**
 * Full-screen viewer: opens from the grid tile's cached thumbnail, refines progressively, pages
 * through the collection, and flies home to the tile on close.
 *
 * Navigation out of the feature is a callback; `:app` owns the back stack. [onNavigate] receives
 * every hand-off ([ViewerDestination.Editor] for Edit, person, folder...). Pass [onBack] to let the
 * viewer own Back (predictive back, close animation); it is called after the close lands. Pass
 * [returnTarget] (the grid's tile bounds by id) for the shared-element open and close; without it
 * the viewer fades in and out. [onCurrentChanged] reports the settled photo, so the caller can
 * restore the grid to it (continuity) even without a return target. [onCloseStarted] fires when the
 * close animation begins (still covering the grid), which is when that restore must be applied.
 * [onOpenAiSetup] opens the AI understanding setup and must return to this same Viewer entry (the
 * photo is not reset).
 */
@Composable
fun ViewerScreen(
    mediaId: MediaId,
    onNavigate: (ViewerDestination) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    returnTarget: ViewerReturnTarget? = null,
    openDetails: Boolean = false,
    onCurrentChanged: (MediaId) -> Unit = {},
    onCloseStarted: (moveGrid: Boolean) -> Unit = {},
    onOpenAiSetup: () -> Unit = {},
    viewModel: ViewerViewModel = metroViewModel(),
    origin: ViewerOrigin = ViewerOrigin.All(),
    /** Opened from the grid's expand affordance: show the Select / Deselect control. */
    selecting: Boolean = false,
    /** The host's selection, wired to [selecting]; null hides the control (e.g. picker tasks). */
    selection: ViewerSelection? = null,
    /**
     * The current photo left the collection while the viewer was open (prune it from selection).
     */
    onMediaGone: (MediaId) -> Unit = {},
    /**
     * The host's first-use gate for a Move to Locked. It runs the setup once, then calls [move];
     * moving out of Locked never asks for setup. Null runs the move directly (previews, tests).
     */
    beforeVaultMove: ((move: () -> Unit) -> Unit)? = null,
) {
    val pager = viewModel.pager
    LaunchedEffect(mediaId, origin) { pager.start(mediaId, origin) }
    val gone by rememberUpdatedState(onMediaGone)
    DisposableEffect(pager) {
        pager.onItemGone = { gone(it) }
        onDispose { pager.onItemGone = null }
    }
    val snackbar = remember { LumaSnackbarHostState() }
    val resources = LocalContext.current.resources
    val openAiSetup by rememberUpdatedState(onOpenAiSetup)
    LaunchedEffect(viewModel, resources) {
        viewModel.notices.collect { notice ->
            val needsSetup =
                notice.kind == NoticeKind.NeedsConsent || notice.kind == NoticeKind.NeedsModel
            val result =
                snackbar.show(
                    message = noticeText(resources, notice),
                    actionLabel =
                        when {
                            notice.undo != null -> resources.getString(R.string.viewer_undo)
                            needsSetup -> resources.getString(R.string.viewer_open_ai_settings)
                            else -> null
                        },
                    tone =
                        if (notice.kind == NoticeKind.Failed) LumaSnackbarTone.Error
                        else LumaSnackbarTone.Neutral,
                )
            if (result == LumaSnackbarResult.ActionPerformed) {
                val undo = notice.undo
                if (undo != null) viewModel.undo(undo) else if (needsSetup) openAiSetup()
            }
        }
    }
    val current by rememberUpdatedState(onCurrentChanged)
    val darkBackground by viewModel.darkBackground.collectAsStateWithLifecycle()

    ViewerTheme(dark = darkBackground) {
        val window = pager.window
        // Returning from Settings must land on the photo the user was reading, not the route's
        // opening id; the settled id lives in the ViewModel and survives the push/pop.
        val initialId = pager.currentId ?: mediaId
        when {
            pager.missing ->
                Box(
                    modifier.fillMaxSize().background(LumaTheme.colors.canvas),
                    contentAlignment = Alignment.Center,
                ) {
                    LumaText(
                        stringResource(R.string.viewer_missing),
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            window.size == 0 -> Box(modifier.fillMaxSize())
            else ->
                ViewerContent(
                    window = window,
                    initialId = initialId,
                    favourite = pager.favourite,
                    images = viewModel.images,
                    detailsSource = viewModel.details,
                    textSource = viewModel.text,
                    onPageSettled = { id ->
                        pager.onPageSettled(id)
                        current(id)
                    },
                    onToggleFavourite = pager::toggleFavourite,
                    onNavigate = onNavigate,
                    onBack = onBack,
                    onCloseStarted = onCloseStarted,
                    onOpenAiSetup = onOpenAiSetup,
                    modifier = modifier,
                    returnTarget = returnTarget,
                    startWithDetails = openDetails,
                    detailsActions = viewModel,
                    snackbar = snackbar,
                    selecting = selecting,
                    selection = selection,
                    cutout = viewModel.cutouts,
                    hint = viewModel.hints,
                    collections = viewModel.collections,
                    lockAction =
                        app.luma.feature.viewer.ViewerLockAction(
                            label =
                                if (origin is app.luma.core.model.ViewerOrigin.Locked)
                                    androidx.compose.ui.res.stringResource(
                                        R.string.viewer_move_out_locked
                                    )
                                else
                                    androidx.compose.ui.res.stringResource(
                                        R.string.viewer_move_to_locked
                                    ),
                            perform = { id ->
                                if (origin is app.luma.core.model.ViewerOrigin.Locked)
                                    viewModel.moveOutOfLocked(id)
                                else {
                                    val move = { viewModel.moveToLocked(id) }
                                    beforeVaultMove?.invoke(move) ?: move()
                                }
                            },
                        ),
                )
        }
    }
}

/**
 * Settings › Appearance › Viewer background: "dark" shows the viewer in Umber night whatever the
 * app theme; "theme" follows it. Motion and haptics preferences carry through.
 */
@Composable
private fun ViewerTheme(dark: Boolean, content: @Composable () -> Unit) {
    if (!dark || LumaTheme.colors.isDark) {
        content()
        return
    }
    LumaTheme(
        darkTheme = true,
        reducedMotion = LumaTheme.motion.reduced,
        hapticsEnabled = LumaTheme.haptics.enabled,
        content = content,
    )
}

internal fun noticeText(res: Resources, n: ViewerNotice): String {
    val name = n.name
    return when (n.kind) {
        NoticeKind.EditsReverted -> res.getString(R.string.viewer_notice_reverted)
        NoticeKind.EditsReapplied -> res.getString(R.string.viewer_notice_reapplied)
        NoticeKind.FaceConfirmed ->
            if (name != null) res.getString(R.string.viewer_notice_confirmed, name)
            else res.getString(R.string.viewer_notice_saved)
        NoticeKind.FaceMoved ->
            if (name != null) res.getString(R.string.viewer_notice_moved, name)
            else res.getString(R.string.viewer_notice_moved_unnamed)
        NoticeKind.FaceRemoved ->
            if (name != null) res.getString(R.string.viewer_notice_removed, name)
            else res.getString(R.string.viewer_notice_saved)
        NoticeKind.FaceStranger -> res.getString(R.string.viewer_notice_stranger)
        NoticeKind.NotAFace -> res.getString(R.string.viewer_notice_not_face)
        NoticeKind.PersonNamed -> res.getString(R.string.viewer_notice_named, name.orEmpty())
        NoticeKind.WatermarkSaved -> res.getString(R.string.viewer_notice_watermark)
        NoticeKind.RemovedElsewhere -> res.getString(R.string.viewer_notice_removed_elsewhere)
        NoticeKind.Understood -> res.getString(R.string.viewer_notice_understood)
        NoticeKind.NeedsConsent -> res.getString(R.string.viewer_notice_needs_consent)
        NoticeKind.NeedsModel -> res.getString(R.string.viewer_notice_needs_model)
        NoticeKind.Failed -> res.getString(R.string.viewer_notice_failed)
        NoticeKind.VaultMoveFailed -> res.getString(R.string.viewer_notice_move_failed)
        NoticeKind.MovedToLocked -> res.getString(R.string.viewer_notice_moved_to_locked)
        NoticeKind.MovedOutOfLocked -> res.getString(R.string.viewer_notice_moved_out_locked)
        NoticeKind.VaultNeedsConsent -> res.getString(R.string.viewer_notice_locked_needs_consent)
    }
}

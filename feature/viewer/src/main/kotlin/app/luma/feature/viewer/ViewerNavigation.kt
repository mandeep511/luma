package app.luma.feature.viewer

import android.app.Activity
import android.content.res.Resources
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import app.luma.core.common.LumaError
import app.luma.core.data.action.PhotoConsentRequest
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.PhotoSpace
import app.luma.core.model.ViewerOrigin
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarResult
import app.luma.designsystem.component.LumaSnackbarTone
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.photo.PhotoActionMessage
import app.luma.designsystem.photo.photoActionErrorText
import app.luma.designsystem.photo.photoActionMessage
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.transition.ViewerReturnTarget
import dev.zacsweers.metrox.viewmodel.metroViewModel
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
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
    /** Cutouts failed because their pack never arrived: open Settings › Models over the photo. */
    onOpenModels: () -> Unit = {},
    /** Search by the photo on screen (image-to-image). */
    onFindSimilar: (MediaId) -> Unit = {},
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
    /** The tile at tap time; catalog loading must not move the origin of the opening flight. */
    openingBounds: Rect? = null,
) {
    val pager = viewModel.pager
    LaunchedEffect(mediaId, origin) { pager.start(mediaId, origin) }
    val gone by rememberUpdatedState(onMediaGone)
    DisposableEffect(pager) {
        pager.onItemGone = { gone(it) }
        onDispose { pager.onItemGone = null }
    }
    val snackbar = remember { LumaSnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val locked = origin is ViewerOrigin.Locked
    val space = if (locked) PhotoSpace.Locked else PhotoSpace.Library
    val openAiSetup by rememberUpdatedState(onOpenAiSetup)
    // A viewer delete or Move to Locked can need Android's own dialog. The same handshake the grid
    // uses, launched from here; the runner remembers which photo and which operation it belongs to.
    PhotoConsentEffect(viewModel.consentRequests, viewModel::onConsentResult)
    // The last photo left via a viewer action: close rather than show an empty pager.
    val back by rememberUpdatedState(onBack)
    LaunchedEffect(pager.departed) {
        if (pager.departed) back?.invoke()
    }
    // Locked photos have no readable source URI outside the vault: share the private copy the same
    // way the grid does, never the original file path.
    val shareItem: (MediaItem) -> Unit = { item ->
        if (!locked) {
            share(context, item)
        } else {
            scope.launch {
                val paths = viewModel.lockedSharePaths(item.id)
                val uris = paths.mapNotNull { path ->
                    runCatching {
                        FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.reference",
                                File(path),
                            )
                            .toString()
                    }
                        .getOrNull()
                }
                if (uris.isEmpty()) {
                    snackbar.show(resources.getString(R.string.viewer_notice_failed))
                } else {
                    context.shareLocked(uris, item.mimeType)
                }
            }
        }
    }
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
            pager.departed -> Box(modifier.fillMaxSize())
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
                    onOpenModels = onOpenModels,
                    modifier = modifier,
                    returnTarget = returnTarget,
                    openingBounds = openingBounds,
                    startWithDetails = openDetails,
                    detailsActions = viewModel,
                    snackbar = snackbar,
                    selecting = selecting,
                    selection = selection,
                    cutout = viewModel.cutouts,
                    hint = viewModel.hints,
                    collections = viewModel.collections,
                    space = space,
                    onShare = shareItem,
                    onDelete = viewModel::delete,
                    onMoveOutOfLocked = viewModel::moveOutOfLocked,
                    onFindSimilar = onFindSimilar,
                    onMoveToLocked = { id ->
                        val move = { viewModel.moveToLocked(id) }
                        beforeVaultMove?.invoke(move) ?: move()
                    },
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
        NoticeKind.Failed ->
            n.error?.let { photoActionErrorText(res, it) }
                ?: res.getString(R.string.viewer_notice_failed)
        NoticeKind.VaultMoveFailed ->
            res.getString(
                if (n.error == LumaError.NoSpace) R.string.viewer_notice_move_no_space
                else R.string.viewer_notice_move_failed
            )
        NoticeKind.MovedToLocked ->
            photoActionMessage(res, PhotoActionMessage.MovedToLocked, n.count)
        NoticeKind.MovedOutOfLocked ->
            photoActionMessage(res, PhotoActionMessage.MovedOutOfLocked, n.count)
        NoticeKind.Trashed -> photoActionMessage(res, PhotoActionMessage.Trashed, n.count)
        NoticeKind.DeletedFromLocked ->
            photoActionMessage(res, PhotoActionMessage.DeletedFromLocked, n.count)
        NoticeKind.NothingChanged ->
            photoActionMessage(res, PhotoActionMessage.NothingChanged, n.count)
        NoticeKind.NothingMoved -> photoActionMessage(res, PhotoActionMessage.NothingMoved, n.count)
        NoticeKind.VideosNotMoved ->
            photoActionMessage(res, PhotoActionMessage.VideosNotMoved, n.count)
    }
}

/**
 * Launches the system dialog for each [PhotoConsentRequest] (trash, a vault source delete) and
 * reports the result with the same ticket. One dialog at a time; the runner owns the operation.
 */
@Composable
private fun PhotoConsentEffect(
    requests: Flow<PhotoConsentRequest>,
    onResult: (ticket: Long, granted: Boolean) -> Unit,
) {
    var ticket by rememberSaveable { mutableLongStateOf(-1L) }
    val report by rememberUpdatedState(onResult)
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
            result ->
            val pending = ticket
            ticket = -1L
            if (pending != -1L) report(pending, result.resultCode == Activity.RESULT_OK)
        }
    LaunchedEffect(requests, launcher) {
        requests.collect { request ->
            ticket = request.ticket
            launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
        }
    }
}

/** One-shot readable URIs for the private share copies; the cache is purged when Locked locks. */
private fun android.content.Context.shareLocked(uris: List<String>, mimeType: String) {
    val parsed = uris.map(android.net.Uri::parse)
    if (parsed.isEmpty()) return
    val intent =
        if (parsed.size == 1) {
            android.content
                .Intent(android.content.Intent.ACTION_SEND)
                .putExtra(android.content.Intent.EXTRA_STREAM, parsed[0])
        } else {
            android.content
                .Intent(android.content.Intent.ACTION_SEND_MULTIPLE)
                .putParcelableArrayListExtra(
                    android.content.Intent.EXTRA_STREAM,
                    ArrayList(parsed),
                )
        }
    intent.type = mimeType
    intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(android.content.Intent.createChooser(intent, null))
}

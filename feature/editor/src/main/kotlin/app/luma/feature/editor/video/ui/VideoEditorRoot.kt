package app.luma.feature.editor.video.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaId
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaTool
import app.luma.designsystem.component.LumaToolRail
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.VideoEditorUi
import app.luma.feature.editor.VideoEditorViewModel
import app.luma.feature.editor.VideoExportUi
import app.luma.feature.editor.video.SavedFrame
import app.luma.feature.editor.video.VideoMomentResult
import kotlinx.coroutines.launch

/** Loads the clip and hosts the video trim editor. */
@Composable
internal fun VideoEditorRoot(
    mediaId: MediaId,
    viewModel: VideoEditorViewModel,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val appContext = LocalContext.current.applicationContext
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, viewModel) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) viewModel.cancelSuggestion()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(mediaId, viewModel) {
        viewModel.addCloseable(
            "reelAccess",
            app.luma.feature.editor.video.ReelGrants.open(appContext),
        )
        viewModel.open(mediaId)
    }
    Box(modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        when (val ui = viewModel.ui) {
            VideoEditorUi.Loading -> Unit
            is VideoEditorUi.Failed ->
                LumaStatePanel(
                    kind = LumaStateKind.Error,
                    title = "Can't edit this video",
                    body = ui.message,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    action = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            LumaButton(
                                "Try again",
                                onClick = viewModel::retry,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            LumaButton(
                                "Close",
                                onClick = onExit,
                                style = LumaButtonStyle.Secondary,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    },
                )
            is VideoEditorUi.Ready -> VideoEditorContent(ui, viewModel, onExit)
        }
    }
}

internal enum class VideoSheet {
    None,
    Export,
}

internal enum class VideoPointDialog {
    None,
    In,
    Out,
}

private enum class VideoTool {
    Trim,
    Frame,
    Orient,
    Sound,
    Look,
    Speed,
    Title,
    Captions,
    Reel,
    Motion,
}

@Composable
private fun VideoEditorContent(
    ui: VideoEditorUi.Ready,
    viewModel: VideoEditorViewModel,
    onExit: () -> Unit,
) {
    val info = ui.info
    val session = ui.session
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var previewReel by remember { mutableStateOf(false) }
    var tool by rememberSaveable { mutableIntStateOf(0) }
    if (previewReel) {
        ReelPreview(info, session.history.present) { previewReel = false }
        return
    }
    val player = rememberVideoPlayer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sheet by rememberSaveable { mutableStateOf(VideoSheet.None) }
    var audioOptions by rememberSaveable { mutableStateOf(false) }
    var audioAction by remember { mutableStateOf<ReelAudioAction?>(null) }
    var pointDialog by rememberSaveable { mutableStateOf(VideoPointDialog.None) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var confirmCancelExport by rememberSaveable { mutableStateOf(false) }
    var loopSelection by rememberSaveable { mutableStateOf(true) }
    // A tool carries a dot only when it has a non-default decision. This is the same state-by-
    // exception idea as the photo editor's edited-tool badges: the rail tells you where your edits
    // are without turning every tab into a notification.
    val trimmed by remember(session) { derivedStateOf { !session.edit.isFullClip } }
    val muted by remember(session) { derivedStateOf { session.edit.muted } }
    val rotated by remember(session) { derivedStateOf { session.edit.rotationDelta != 0 } }
    val treatment by remember(session) { derivedStateOf { session.edit.treatment } }
    val tools =
        remember(trimmed, muted, rotated, treatment) {
            listOf(
                LumaTool("Trim", VideoGlyphs.Trim, badge = trimmed),
                LumaTool("Frame", VideoGlyphs.Frame),
                LumaTool(
                    "Crop",
                    LumaIcons.Crop,
                    badge = rotated || treatment.mirror || treatment.crop.ratio != 0f,
                ),
                LumaTool("Sound", VideoGlyphs.Sound, badge = muted || treatment.level != 100),
                LumaTool(
                    "Look",
                    LumaIcons.Filter,
                    badge = treatment.look.ordinal != 0 || treatment.fadeIn || treatment.fadeOut,
                ),
                LumaTool("Speed", VideoGlyphs.Speed, badge = treatment.speed != 1f),
                LumaTool("Text", VideoGlyphs.Text, badge = treatment.title.isNotEmpty()),
                LumaTool("Captions", VideoGlyphs.Captions, badge = treatment.captions.isNotEmpty()),
                LumaTool("Reel", VideoGlyphs.Reel, badge = treatment.reel.active),
                LumaTool("Motion", VideoGlyphs.Motion, badge = treatment.motion.isNotEmpty()),
            )
        }
    val snackbar = remember { LumaSnackbarHostState() }
    val filmstrip =
        remember(viewModel.filmstrip) { viewModel.filmstrip.map { it?.asImageBitmap() } }
    val poster = filmstrip.firstOrNull { it != null }

    LaunchedEffect(loopSelection) { player.loopSelection = loopSelection }
    LaunchedEffect(viewModel) {
        snapshotFlow { viewModel.message }
            .collect { message ->
                if (message != null) {
                    viewModel.messageShown()
                    launch { snackbar.show(message) }
                }
            }
    }
    val exporting by
        remember(viewModel) {
            derivedStateOf { viewModel.export is VideoExportUi.Running }
        }
    // The copy is written by this process. Keep the screen awake for the duration and say so in
    // the sheet; that is the honest version of Google Photos' "keep the app open" export notice.
    val view = LocalView.current
    DisposableEffect(exporting) {
        if (exporting) view.keepScreenOn = true
        onDispose { if (exporting) view.keepScreenOn = false }
    }
    LaunchedEffect(exporting) {
        if (!exporting) confirmCancelExport = false
    }
    LaunchedEffect(ui) {
        if (ui.restoredDraft) snackbar.show("Restored your unsaved video edits")
    }

    fun cancel() {
        when {
            reviewing -> reviewing = false
            viewModel.export is VideoExportUi.Running -> confirmCancelExport = true
            viewModel.hasUnsavedChanges -> confirmDiscard = true
            else -> viewModel.discard(onExit)
        }
    }
    fun applySuggestion(startMs: Long, endMs: Long) {
        player.pause()
        session.applyRange(startMs, endMs)
        player.seekTo(session.edit.startMs)
    }
    fun openSavedFrame(frame: SavedFrame) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(frame.uri, "image/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (_: ActivityNotFoundException) {
            scope.launch {
                snackbar.show("No app can open this photo. The copy is saved in your library.")
            }
        } catch (_: SecurityException) {
            scope.launch {
                snackbar.show(
                    "The photo is saved, but it couldn't be opened. Find it in your library."
                )
            }
        }
    }

    BackHandler(
        enabled =
            !audioOptions && sheet == VideoSheet.None &&
                pointDialog == VideoPointDialog.None &&
                !confirmDiscard &&
                !confirmCancelExport
    ) {
        cancel()
    }

    val topBar: @Composable (Boolean) -> Unit = { insets ->
        VideoTopBar(
            reviewing = reviewing,
            onReview = {
                reviewing = !reviewing
                if (reviewing) viewModel.cancelSuggestion()
            },
            canUndo = session.canUndo,
            canRedo = session.canRedo,
            onCancel = ::cancel,
            onUndo = session::undo,
            onRedo = session::redo,
            insets = insets,
        )
    }
    val suggestion = (viewModel.suggestion as? VideoMomentResult.Found)?.suggestion
    // Derived, not read directly: the save-enabled flag must change only when it flips, never on
    // every handle-drag frame.
    val canSave by
        remember(viewModel, session) {
            derivedStateOf {
                viewModel.hasUnsavedChanges && viewModel.export !is VideoExportUi.Running
            }
        }
    val rail: @Composable (Modifier) -> Unit = { m ->
        VideoTimeline(
            info = info,
            session = session,
            filmstrip = filmstrip,
            filmstripLoading = viewModel.filmstripLoading,
            playheadMs = { player.positionMs },
            suggestion = suggestion,
            onSeek = player::seekTo,
            onTrimStarted = player::beginScrub,
            onTrimFinished = player::finishScrub,
            onUseSuggestion = ::applySuggestion,
            headerAction = {
                // Save copy is the primary action and belongs in the lower half, within reach,
                // where the strip already states what the copy will be. Google puts it at the
                // bottom for the same reason; here it costs no extra height.
                LumaButton(
                    "Save copy",
                    onClick = {
                        player.pause()
                        sheet = VideoSheet.Export
                    },
                    enabled = canSave,
                    size = LumaButtonSize.Compact,
                )
            },
            modifier = m,
        )
    }
    var expanded by rememberSaveable { mutableStateOf(true) }
    val toolRail: @Composable (Boolean) -> Unit = { docked ->
        LumaToolRail(
            tools = tools,
            selectedIndex = tool,
            expanded = if (docked) expanded else null,
            onSelect = {
                expanded = !docked || it != tool || !expanded
                if (!expanded) viewModel.cancelSuggestion()
                if (it != VideoTool.Trim.ordinal) viewModel.cancelSuggestion()
                if (it == VideoTool.Captions.ordinal || it == VideoTool.Reel.ordinal || it == VideoTool.Motion.ordinal) player.pause()
                tool = it
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    val toolContent: @Composable () -> Unit = {
        when (VideoTool.entries[tool.coerceIn(0, VideoTool.entries.size - 1)]) {
            VideoTool.Trim ->
                VideoControls(
                    session = session,
                    loopSelection = loopSelection,
                    onLoopChange = { loopSelection = it },
                    onRequestIn = { pointDialog = VideoPointDialog.In },
                    onRequestOut = { pointDialog = VideoPointDialog.Out },
                    suggestion = viewModel.suggestion,
                    suggestionLoading = viewModel.suggestionLoading,
                    onRequestSuggestion = viewModel::requestSuggestion,
                    onUseSuggestion = ::applySuggestion,
                )
            VideoTool.Frame ->
                Column {
                    if (treatment.changesPicture || treatment.fadeIn || treatment.fadeOut)
                        LumaText(
                            "Frames use the original picture with your rotation. Video effects are excluded.",
                            modifier = Modifier.padding(horizontal = 16.dp),
                            style = LumaTheme.typography.caption,
                        )
                    VideoFramePanel(
                        positionMs = { player.positionMs },
                        saving = viewModel.frameSaving,
                        saved = viewModel.frameSaved,
                        error = viewModel.frameError,
                        onSave = {
                            player.pause()
                            viewModel.saveFrame(player.positionMs)
                        },
                        onViewPhoto = ::openSavedFrame,
                        onDismissReceipt = viewModel::dismissFrameReceipt,
                    )
                }
            VideoTool.Orient ->
                Column {
                    VideoFormatPanel(session, poster)
                    VideoOrientPanel(info, session)
                }
            VideoTool.Sound -> VideoSoundPanel(info, session)
            VideoTool.Look -> VideoLookPanel(session, poster)
            VideoTool.Speed -> VideoSpeedPanel(session)
            VideoTool.Title -> VideoTitlePanel(session)
            VideoTool.Captions -> VideoCaptionsPanel(session) { player.positionMs }
            VideoTool.Motion -> VideoMotionPanel(session, { player.positionMs }, player::seekTo)
            VideoTool.Reel ->
                ReelPanel(
                    session,
                    onAudio = { audioOptions = true },
                    audioAction = audioAction,
                    onAudioHandled = { audioAction = null },
                    onPreview = {
                        player.pause()
                        previewReel = true
                    },
                    onPause = player::pause,
                )
        }
    }

    // Scroll positions belong to tools, not the viewport. Returning from preview,
    // switching tools or rotating must not strand a user back at the first control.
    val toolScrollStates = rememberSaveable(
        saver = androidx.compose.runtime.saveable.listSaver<List<androidx.compose.foundation.ScrollState>, Int>(
            save = { states -> states.map { it.value } },
            restore = { offsets ->
                VideoTool.entries.map { androidx.compose.foundation.ScrollState(offsets.getOrNull(it.ordinal) ?: 0) }
            },
        )
    ) { VideoTool.entries.map { androidx.compose.foundation.ScrollState(0) } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val stageHeight = maxHeight
        val wide = maxWidth > maxHeight && maxWidth >= 560.dp
        // Keep the player node and playback clock alive while reviewing. Removing its
        // siblings rather than replacing the preview avoids a second bind and seek.

        if (wide) {
            val panel = if (maxWidth >= 840.dp) 380.dp else 296.dp
            Row(Modifier.fillMaxSize()) {
                VideoPreview(
                    info = info,
                    session = session,
                    player = player,
                    poster = poster,
                    modifier =
                        Modifier.weight(1f)
                            .fillMaxHeight()
                            .windowInsetsPadding(WindowInsets.statusBars),
                )
                if (!reviewing) LumaSurface(
                    Modifier.width(panel).fillMaxHeight(),
                    color = LumaTheme.colors.surface,
                ) {
                    Column(
                        Modifier.fillMaxSize()
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(bottom = 16.dp)
                    ) {
                        topBar(false)
                        rail(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
                        toolRail(false)
                        val toolsScroll = toolScrollStates[tool.coerceIn(toolScrollStates.indices)]
                        Column(
                            Modifier.fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(toolsScroll)
                                .lumaScrollIndicator(toolsScroll)
                        ) {
                            toolContent()
                        }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                topBar(true)
                VideoPreview(
                    info = info,
                    session = session,
                    player = player,
                    poster = poster,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                        .then(if (reviewing) Modifier.navigationBarsPadding() else Modifier),
                )
                if (!reviewing) LumaSurface(
                    Modifier.fillMaxWidth(),
                    color = LumaTheme.colors.surface,
                ) {
                    Column(
                        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        rail(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp))
                        val toolsScroll = toolScrollStates[tool.coerceIn(toolScrollStates.indices)]
                        if (expanded) Column(
                            Modifier.fillMaxWidth()
                                .height((stageHeight * 0.22f).coerceIn(88.dp, 192.dp))
                                .verticalScroll(toolsScroll)
                                .lumaScrollIndicator(toolsScroll)
                        ) {
                            toolContent()
                        }
                        Spacer(Modifier.height(6.dp))
                        toolRail(true)
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
        if (wide && reviewing) {
            Box(
                Modifier.align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(8.dp)
                    .background(LumaTheme.colors.surface, LumaTheme.shapes.pill)
            ) {
                LumaIconButton(LumaIcons.Close, "Return to editing", onClick = { reviewing = false })
            }
        }
        LumaSnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
        )
    }

    ReelAudioSheet(
        audioOptions = audioOptions,
        trackName = treatment.reel.music?.name,
        onDismiss = { audioOptions = false },
        onAction = {
            audioOptions = false
            audioAction = it
        },
    )
    VideoExportSheet(
        visible = sheet == VideoSheet.Export,
        info = info,
        plan = viewModel.plan,
        planLoading = viewModel.planLoading,
        planError = viewModel.planError,
        state = { viewModel.export },
        onRequestPlan = viewModel::requestPlan,
        onExport = viewModel::exportCopy,
        onCancelExport = { confirmCancelExport = true },
        onViewCopy = { uri ->
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(Uri.parse(uri), "video/*")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                )
            } catch (_: ActivityNotFoundException) {
                scope.launch {
                    snackbar.show("No app can open this video. The copy is saved in your library.")
                }
            } catch (_: SecurityException) {
                scope.launch {
                    snackbar.show(
                        "The copy is saved, but it couldn't be opened. Find it in your library."
                    )
                }
            }
        },
        onDismiss = {
            if (viewModel.export is VideoExportUi.Running) {
                confirmCancelExport = true
            } else {
                viewModel.clearExportResult()
                sheet = VideoSheet.None
            }
        },
    )
    when (pointDialog) {
        VideoPointDialog.In ->
            VideoTrimPointDialog(
                isIn = true,
                currentMs = session.edit.startMs,
                frameStepMs = session.edit.frameStepMs,
                onApply = {
                    player.pause()
                    session.setStart(it)
                    player.seekTo(session.edit.startMs)
                    pointDialog = VideoPointDialog.None
                },
                onDismiss = { pointDialog = VideoPointDialog.None },
            )
        VideoPointDialog.Out ->
            VideoTrimPointDialog(
                isIn = false,
                currentMs = session.edit.endMs,
                frameStepMs = session.edit.frameStepMs,
                onApply = {
                    player.pause()
                    session.setEnd(it)
                    player.seekTo(
                        (session.edit.endMs - session.edit.frameStepMs).coerceAtLeast(
                            session.edit.startMs
                        )
                    )
                    pointDialog = VideoPointDialog.None
                },
                onDismiss = { pointDialog = VideoPointDialog.None },
            )
        VideoPointDialog.None -> Unit
    }
    if (confirmDiscard) {
        LumaDialog(
            title = "Exit video editor?",
            body = "You have unsaved changes. Exiting the editor will discard these changes.",
            confirmLabel = "Discard and exit",
            destructive = true,
            dismissLabel = "Stay in editor",
            onConfirm = {
                confirmDiscard = false
                viewModel.discard(onExit)
            },
            onDismissRequest = { confirmDiscard = false },
        )
    }
    if (confirmCancelExport && exporting) {
        LumaDialog(
            title = "Cancel this export?",
            body = "The partial copy will be removed. Nothing is published.",
            confirmLabel = "Cancel export",
            destructive = true,
            dismissLabel = "Keep exporting",
            onConfirm = {
                confirmCancelExport = false
                if (viewModel.export is VideoExportUi.Running) viewModel.cancelExport()
            },
            onDismissRequest = { confirmCancelExport = false },
        )
    }
}

/** Close / title / undo / redo. Save copy lives in the strip header, within thumb reach. */
@Composable
private fun VideoTopBar(
    reviewing: Boolean,
    onReview: () -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    onCancel: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    insets: Boolean,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (insets) Modifier.windowInsetsPadding(WindowInsets.statusBars) else Modifier)
            .heightIn(min = 52.dp)
            .padding(horizontal = if (insets) 4.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIconButton(
            LumaIcons.Close,
            if (reviewing) "Return to editing" else "Close video editor",
            onClick = onCancel,
        )
        LumaText(
            if (reviewing) "Preview" else "Video",
            style = LumaTheme.typography.headline,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f).semantics { heading() },
            maxLines = 1,
        )
        if (!reviewing) {
            LumaIconButton(LumaIcons.Undo, "Undo", onClick = onUndo, enabled = canUndo)
            LumaIconButton(LumaIcons.Redo, "Redo", onClick = onRedo, enabled = canRedo)
            LumaIconButton(LumaIcons.FitScreen, "Preview without tools", onClick = onReview)
        } else {
            Spacer(Modifier.width(48.dp))
        }
        if (insets) Spacer(Modifier.width(8.dp))
    }
}

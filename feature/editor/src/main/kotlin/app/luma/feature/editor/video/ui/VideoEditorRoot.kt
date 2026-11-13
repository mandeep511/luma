package app.luma.feature.editor.video.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaId
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.VideoEditorUi
import app.luma.feature.editor.VideoEditorViewModel
import app.luma.feature.editor.VideoExportUi

/** Loads the clip and hosts the video trim editor. */
@Composable
internal fun VideoEditorRoot(
    mediaId: MediaId,
    viewModel: VideoEditorViewModel,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(mediaId) { viewModel.open(mediaId) }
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
                        LumaButton("Close", onClick = onExit, style = LumaButtonStyle.Secondary)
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

@Composable
private fun VideoEditorContent(
    ui: VideoEditorUi.Ready,
    viewModel: VideoEditorViewModel,
    onExit: () -> Unit,
) {
    val info = ui.info
    val session = ui.session
    val player = rememberVideoPlayer()
    var sheet by rememberSaveable { mutableStateOf(VideoSheet.None) }
    var pointDialog by rememberSaveable { mutableStateOf(VideoPointDialog.None) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var confirmCancelExport by rememberSaveable { mutableStateOf(false) }
    var loopSelection by rememberSaveable { mutableStateOf(true) }
    val snackbar = remember { LumaSnackbarHostState() }
    val filmstrip = remember(viewModel.filmstrip) { viewModel.filmstrip.map { it?.asImageBitmap() } }
    val poster = filmstrip.firstOrNull { it != null }

    LaunchedEffect(loopSelection) { player.loopSelection = loopSelection }
    LaunchedEffect(viewModel) {
        snapshotFlow { viewModel.export }.collect { e ->
            if (e is VideoExportUi.Done) {
                sheet = VideoSheet.None
                viewModel.clearExportResult()
                snackbar.show("Saved copy · ${e.displayName}")
            }
        }
    }
    LaunchedEffect(viewModel.message) {
        val m = viewModel.message ?: return@LaunchedEffect
        viewModel.messageShown()
        snackbar.show(m)
    }
    LaunchedEffect(ui) {
        if (ui.restoredDraft) snackbar.show("Restored your unsaved trim")
    }

    fun cancel() {
        when {
            viewModel.export is VideoExportUi.Running -> confirmCancelExport = true
            session.hasChanges -> confirmDiscard = true
            else -> viewModel.discard(onExit)
        }
    }
    fun playSelection() {
        val e = session.edit
        player.setRange(e.startMs, e.endMs)
        player.seekTo(e.startMs)
        player.play()
    }
    fun applySuggestion(startMs: Long, endMs: Long) {
        player.pause()
        session.applyRange(startMs, endMs)
        player.seekTo(session.edit.startMs)
    }

    BackHandler(
        enabled =
            sheet == VideoSheet.None &&
                pointDialog == VideoPointDialog.None &&
                !confirmDiscard &&
                !confirmCancelExport
    ) {
        cancel()
    }

    val topBar: @Composable (Boolean) -> Unit = { insets ->
        VideoTopBar(
            onCancel = ::cancel,
            onExport = {
                player.pause()
                sheet = VideoSheet.Export
            },
            insets = insets,
        )
    }
    val rail: @Composable (Modifier) -> Unit = { m ->
        VideoTimeline(
            info = info,
            session = session,
            filmstrip = filmstrip,
            filmstripLoading = viewModel.filmstripLoading,
            playheadMs = { player.positionMs },
            onSeek = player::seekTo,
            onTrimStarted = player::pause,
            modifier = m,
        )
    }
    val controls: @Composable () -> Unit = {
        VideoControls(
            info = info,
            session = session,
            loopSelection = loopSelection,
            onLoopChange = { loopSelection = it },
            onPlaySelection = ::playSelection,
            onRequestIn = { pointDialog = VideoPointDialog.In },
            onRequestOut = { pointDialog = VideoPointDialog.Out },
            suggestion = viewModel.suggestion,
            suggestionLoading = viewModel.suggestionLoading,
            onRequestSuggestion = viewModel::requestSuggestion,
            onUseSuggestion = ::applySuggestion,
        )
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight && maxWidth >= 600.dp
        if (wide) {
            val panel = if (maxWidth >= 840.dp) 380.dp else 320.dp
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
                LumaSurface(
                    Modifier.width(panel).fillMaxHeight(),
                    color = LumaTheme.colors.surface,
                ) {
                    Column(
                        Modifier.fillMaxSize()
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 16.dp)
                    ) {
                        topBar(false)
                        rail(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                        controls()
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
                    modifier = Modifier.weight(0.46f).fillMaxWidth(),
                )
                LumaSurface(
                    Modifier.weight(0.54f).fillMaxWidth(),
                    shape = LumaTheme.shapes.sheet,
                    color = LumaTheme.colors.surface,
                ) {
                    Column(
                        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        rail(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                        Column(
                            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                        ) {
                            controls()
                        }
                    }
                }
            }
        }
        LumaSnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
        )
    }

    VideoExportSheet(
        visible = sheet == VideoSheet.Export,
        info = info,
        plan = viewModel.plan,
        planLoading = viewModel.planLoading,
        planError = viewModel.planError,
        state = { viewModel.export },
        onRequestPlan = viewModel::requestPlan,
        onExport = viewModel::exportCopy,
        onCancelExport = viewModel::cancelExport,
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
                    session.applyRange(it, session.edit.endMs)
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
                    session.applyRange(session.edit.startMs, it)
                    pointDialog = VideoPointDialog.None
                },
                onDismiss = { pointDialog = VideoPointDialog.None },
            )
        VideoPointDialog.None -> Unit
    }
    if (confirmDiscard) {
        LumaDialog(
            title = "Discard this trim?",
            body = "Your in and out points and mute choice will be lost. The original is unchanged.",
            confirmLabel = "Discard",
            destructive = true,
            dismissLabel = "Keep editing",
            onConfirm = {
                confirmDiscard = false
                viewModel.discard(onExit)
            },
            onDismissRequest = { confirmDiscard = false },
        )
    }
    if (confirmCancelExport) {
        LumaDialog(
            title = "Cancel this export?",
            body = "The partial copy will be removed. Nothing is published.",
            confirmLabel = "Cancel export",
            destructive = true,
            dismissLabel = "Keep exporting",
            onConfirm = {
                confirmCancelExport = false
                viewModel.cancelExport()
            },
            onDismissRequest = { confirmCancelExport = false },
        )
    }
}

/** Cancel / serif title / Export, matching the image editor's child chrome. */
@Composable
private fun VideoTopBar(
    onCancel: () -> Unit,
    onExport: () -> Unit,
    insets: Boolean,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (insets) Modifier.windowInsetsPadding(WindowInsets.statusBars) else Modifier)
            .heightIn(min = 64.dp)
            .padding(horizontal = if (insets) 8.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaButton("Cancel", onClick = onCancel, style = LumaButtonStyle.Text)
        LumaText(
            "Trim video",
            style = LumaTheme.typography.headline,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        LumaButton("Export", onClick = onExport, size = LumaButtonSize.Compact)
        if (insets) Spacer(Modifier.width(8.dp))
    }
}

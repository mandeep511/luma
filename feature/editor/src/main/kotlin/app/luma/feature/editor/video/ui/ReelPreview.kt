package app.luma.feature.editor.video.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.ui.compose.PlayerSurface
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaLinearProgress
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.VideoEdit
import app.luma.feature.editor.video.VideoExportRequest
import app.luma.feature.editor.video.VideoSourceInfo
import app.luma.feature.editor.video.videoComposition
import kotlinx.coroutines.delay

/** Entering this screen disposes the source decoder. Leaving releases the entire mix. */
@androidx.annotation.OptIn(
    androidx.media3.common.util.UnstableApi::class,
    androidx.media3.common.util.ExperimentalApi::class,
)
@Composable
internal fun ReelPreview(info: VideoSourceInfo, edit: VideoEdit, close: () -> Unit) {
    BackHandler(onBack = close)
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val t = edit.outputTreatment
    val w = VideoPreviewMath.displayWidth(info.widthPx, info.heightPx, edit.rotationDelta)
    val h = VideoPreviewMath.displayHeight(info.widthPx, info.heightPx, edit.rotationDelta)
    val (width, height) = remember(edit) { t.dimensions(w, h) }
    val total = t.playbackDuration(edit.selectionMs) + t.reel.extraMs
    var player by remember { mutableStateOf<CompositionPlayer?>(null) }
    var failed by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    DisposableEffect(edit, lifecycle) {
        var owner: CompositionPlayer? = null
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) owner?.pause()
        }
        lifecycle.addObserver(observer)
        try {
            val p =
                CompositionPlayer.Builder(context)
                    .setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
                    .build()
            owner = p
            p.addListener(
                object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        failed = true
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        playing = isPlaying
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        buffering = playbackState == Player.STATE_BUFFERING
                        if (playbackState == Player.STATE_ENDED) position = total
                    }
                }
            )
            val request =
                VideoExportRequest(edit.startMs, edit.endMs, edit.muted, edit.rotationDelta, t)
            p.setComposition(
                videoComposition(info.uri, request, info.durationMs, info.hasAudio, width, height)
            )
            player = p
            p.prepare()
            p.play()
        } catch (_: RuntimeException) {
            failed = true
        }
        onDispose {
            lifecycle.removeObserver(observer)
            owner?.release()
        }
    }
    LaunchedEffect(player, playing) {
        val p = player ?: return@LaunchedEffect
        while (playing) {
            position = p.currentPosition.coerceIn(0L, total)
            delay(125)
        }
    }
    val colors = LumaTheme.colors
    Column(Modifier.fillMaxSize().background(colors.canvas).safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LumaIconButton(LumaIcons.Close, "Back to editing", close)
            LumaText("Reel preview", style = LumaTheme.typography.title)
        }
        Box(
            Modifier.fillMaxWidth().weight(1f).background(colors.mediaStage),
            contentAlignment = Alignment.Center,
        ) {
            if (failed)
                LumaText(
                    "Can’t preview this mix. Check that the clips and music are still available.",
                    modifier = Modifier.padding(24.dp),
                    color = colors.onMedia,
                )
            else {
                player?.let {
                    PlayerSurface(
                        player = it,
                        modifier = Modifier.fillMaxSize().mediaFit(width, height),
                    )
                }
                if (buffering) LumaProgressRing(progress = null)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaIconButton(
                if (playing) LumaIcons.Pause else LumaIcons.Play,
                if (playing) "Pause reel" else "Play reel",
                onClick = {
                    player?.let { p ->
                        if (p.playWhenReady && p.playbackState != Player.STATE_ENDED) p.pause()
                        else {
                            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
                            p.play()
                        }
                    }
                },
                enabled = !failed,
            )
            Box(
                Modifier.weight(1f).height(48.dp).pointerInput(player, total) {
                    detectTapGestures { offset ->
                        position = VideoTimelineMath.msFor(offset.x, size.width.toFloat(), total)
                        player?.seekTo(position)
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                LumaLinearProgress(
                    progress = { position.toFloat() / total },
                    contentDescription = "Reel playback",
                )
            }
            LumaText(
                VideoTimelineMath.clock(position) + " / " + VideoTimelineMath.clock(total),
                modifier = Modifier.padding(start = 12.dp),
                style = LumaTheme.typography.bodyNumeric,
            )
        }
    }
}

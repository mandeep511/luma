package app.luma.feature.editor.video.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import app.luma.designsystem.theme.LumaHapticEvent
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaAdjustmentSlider
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.Reel
import app.luma.feature.editor.video.ReelClip
import app.luma.feature.editor.video.ReelGrants
import app.luma.feature.editor.video.ReelMusic
import app.luma.feature.editor.video.VideoEditSession
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val probeDispatcher = Dispatchers.IO.limitedParallelism(1)

private fun probe(context: Context, uri: Uri, music: Boolean): ReelClip {
    require(uri.scheme == "content")
    val resolver = context.contentResolver
    val name =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.take(100)?.trim() else null
        }
    val reader = MediaMetadataRetriever()
    try {
        reader.setDataSource(context, uri)
        val duration =
            requireNotNull(
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            )
        val audio = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
        require(
            if (music) audio
            else reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
        )
        val clip =
            ReelClip(
                uri.toString(),
                name.orEmpty().ifBlank { if (music) "Music" else "Video" },
                duration,
                audio,
            )
        return clip
    } finally {
        reader.release()
    }
}

internal enum class ReelAudioAction { Music, Record, Voice }

@Composable
internal fun ReelPanel(
    session: VideoEditSession,
    onPreview: () -> Unit,
    onPause: () -> Unit,
    onAudio: () -> Unit,
    audioAction: ReelAudioAction?,
    onAudioHandled: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val treatment = session.history.present.treatment
    val reel = treatment.reel
    var selection by rememberSaveable { mutableStateOf(reel.primaryIndex) }
    val selected = selection.coerceIn(0, reel.clips.size)
    val room = reel.clips.size < 11
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun applyReel(next: Reel) {
        onPause()
        session.setTreatment(session.history.present.treatment.copy(reel = next))
    }

    fun importMedia(uri: Uri?, music: Boolean, voice: Boolean = false) {
        if (uri == null || busy) return
        busy = true
        scope.launch {
            try {
                val file =
                    requireNotNull(
                        withTimeoutOrNull(15000) {
                            withContext(probeDispatcher) { probe(context, uri, music) }
                        }
                    )
                withContext(probeDispatcher) { ReelGrants.acquire(context, uri) }
                val current = session.history.present.treatment.reel
                if (music) {
                    val track =
                        ReelMusic(
                            file.uri,
                            file.name,
                            current.music?.level ?: if (voice) 100 else 25,
                            file.durationMs,
                            loop = !voice,
                        )
                    applyReel(current.copy(music = track))
                } else if (current.clips.size < 11) {
                    applyReel(current.copy(clips = current.clips + file))
                    selection = current.clips.size + 1
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error =
                    if (voice) "Save the recording and choose Import voiceover."
                    else
                        "Cannot add that file. Choose a local file at least 0.2 seconds long with lasting read access."
            } finally {
                busy = false
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(OpenDocument()) { importMedia(it, false) }
    val musicPicker = rememberLauncherForActivityResult(OpenDocument()) { importMedia(it, true) }
    val voicePicker =
        rememberLauncherForActivityResult(OpenDocument()) { importMedia(it, true, true) }
    val recorder =
        rememberLauncherForActivityResult(StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val data = result.data
                val uri =
                    data?.data ?: data?.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri
                if (
                    uri == null ||
                        data == null ||
                        data.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION == 0
                ) {
                    error =
                        "To keep the recording in your draft, choose Import voiceover and select the saved file."
                } else {
                    importMedia(uri, true, true)
                }
            }
        }
    fun record() {
        onPause()
        error = null
        try {
            recorder.launch(Intent(MediaStore.Audio.Media.RECORD_SOUND_ACTION))
        } catch (_: android.content.ActivityNotFoundException) {
            error = "No compatible recorder. Choose Import voiceover to use a saved recording."
        } catch (_: SecurityException) {
            error = "Cannot open the recorder. Choose Import voiceover to use a saved recording."
        }
    }
    fun pick(music: Boolean, voice: Boolean = false) {
        onPause()
        error = null
        try {
            if (voice) voicePicker.launch(arrayOf("audio/*"))
            else if (music) musicPicker.launch(arrayOf("audio/*"))
            else videoPicker.launch(arrayOf("video/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            error = "No file picker is available."
        }
    }

    LaunchedEffect(audioAction) {
        val action = audioAction ?: return@LaunchedEffect
        onAudioHandled()
        when (action) {
            ReelAudioAction.Music -> pick(true)
            ReelAudioAction.Record -> record()
            ReelAudioAction.Voice -> pick(true, voice = true)
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReelRow {
            LumaButton(
                if (room) "Add clip" else "12 clips",
                { pick(false) },
                enabled = room && !busy,
                size = LumaButtonSize.Compact,
            )
            Action(if (reel.music == null) "Add audio" else "Audio", !busy) {
                onPause()
                onAudio()
            }
            if (reel.active) Action("Play reel", !busy, onPreview)
        }
        if (busy) Caption("Checking file…")
        error?.let { Caption(it) }
        if (reel.clips.isNotEmpty()) {
            val list = rememberLazyListState()
            val clipKeys =
                remember(reel.clips, reel.primaryIndex) {
                    val occurrences = mutableMapOf<String, Int>()
                    List(reel.clips.size + 1) { index ->
                        val clip = reel.at(index) ?: return@List "main"
                        val cut = "${clip.startMs}:${clip.endMs}:${clip.uri}"
                        val ordinal = occurrences.getOrDefault(cut, 0)
                        occurrences[cut] = ordinal + 1
                        "$ordinal:$cut"
                    }
                }
            val haptics = LumaTheme.haptics
            val view = LocalView.current
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            var lifted by remember(reel) { mutableStateOf<Int?>(null) }
            var destination by remember(reel) { mutableStateOf<Int?>(null) }
            LaunchedEffect(selected, clipKeys) {
                val layout = list.layoutInfo
                val target = layout.visibleItemsInfo.firstOrNull { it.index == selected }
                if (target == null || target.offset < 0 ||
                    target.offset + target.size > layout.viewportEndOffset
                ) {
                    if (layout.totalItemsCount == 0) list.scrollToItem(selected)
                    else list.animateScrollToItem(selected)
                }
            }
            val fullLength = treatment.playbackDuration(session.history.present.selectionMs) + reel.extraMs
            Caption(
                destination?.let { "Move clip ${lifted?.plus(1)} to position ${it + 1}" }
                    ?: "${clipKeys.size} clips · ${VideoTimelineMath.precise(fullLength)} · Hold and drag to reorder"
            )
            LazyRow(
                state = list,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .pointerInput(reel, rtl) {
                        fun hit(x: Float): Int? {
                            val position = if (rtl) size.width - x else x
                            return list.layoutInfo.visibleItemsInfo.firstOrNull {
                                position >= it.offset && position < it.offset + it.size
                            }?.index
                        }
                        // Preview the destination, then commit exactly one reorder on release.
                        detectDragGesturesAfterLongPress(
                            onDragStart = { point ->
                                hit(point.x)?.let {
                                    onPause()
                                    lifted = it
                                    destination = it
                                    haptics.perform(view, LumaHapticEvent.SelectionStart)
                                }
                            },
                            onDragCancel = {
                                lifted = null
                                destination = null
                            },
                            onDragEnd = {
                                val from = lifted
                                val to = destination
                                lifted = null
                                destination = null
                                if (from != null && to != null && from != to) {
                                    applyReel(reel.move(from, to))
                                    selection = to
                                }
                            },
                        ) { change, _ ->
                            if (lifted != null) {
                                val to = hit(change.position.x)
                                if (to != null && to != destination) {
                                    destination = to
                                    haptics.perform(view, LumaHapticEvent.Detent)
                                }
                            }
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    count = clipKeys.size,
                    key = { clipKeys[it] },
                    contentType = { "clip" },
                ) { index ->
                    val clip = reel.at(index)
                    val duration =
                        if (clip == null)
                            treatment.playbackDuration(session.history.present.selectionMs)
                        else clip.endMs - clip.startMs
                    val label = if (clip == null) "Main" else clip.name.take(14)
                    LumaFilterChip(
                        "${index + 1}  $label · ${VideoTimelineMath.precise(duration)}",
                        (destination ?: selected) == index,
                        { selection = index },
                        modifier = Modifier.graphicsLayer {
                            alpha = if (lifted == index && destination != index) 0.55f else 1f
                        },
                    )
                }
            }
            ClipActions(reel, selected, room, ::applyReel) { selection = it }
            ReelRow {
                LumaFilterChip("Cut", !reel.dip, { applyReel(reel.copy(dip = false)) })
                LumaFilterChip("Dip to black", reel.dip, { applyReel(reel.copy(dip = true)) })
            }
        }
        reel.music?.let { track ->
            var showWaveform by remember(track.uri) { mutableStateOf(false) }
            val playback = if (track.loop) "Loops to fit" else "Plays once"
            Caption("${track.name} · ${VideoTimelineMath.precise(track.durationMs)} · $playback")
            var gain by remember(track) { mutableStateOf(track.level) }
            LumaAdjustmentSlider(
                value = { gain.toFloat() },
                onValueChange = { gain = it.roundToInt().coerceIn(1, 100) },
                label = "Track volume",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                valueRange = 1f..100f,
                neutral = if (track.loop) 25f else 100f,
                onValueChangeStarted = onPause,
                onValueChangeFinished = {
                    val current = session.history.present.treatment.reel
                    if (current.music == track && gain != track.level) {
                        applyReel(current.copy(music = track.copy(level = gain)))
                    }
                },
                valueText = { "${it.roundToInt()}%" },
            )
            if (showWaveform) ReelWaveform(track, level = { gain })
            ReelRow {
                LumaFilterChip(
                    "Loop audio",
                    track.loop,
                    {
                        applyReel(reel.copy(music = track.copy(loop = it)))
                    },
                )
                LumaFilterChip("Waveform", showWaveform, { showWaveform = it })
                Action("Remove audio") { applyReel(reel.copy(music = null)) }
            }
            Caption("Adding music or a voiceover replaces this track.")
        }
    }
}

private fun Reel.at(index: Int) =
    when {
        index == primaryIndex -> null
        index < primaryIndex -> clips[index]
        else -> clips[index - 1]
    }

@Composable
private fun ClipActions(
    reel: Reel,
    index: Int,
    room: Boolean,
    update: (Reel) -> Unit,
    select: (Int) -> Unit,
) {
    val clip = reel.at(index)
    var editing by remember(reel, index) { mutableStateOf<String?>(null) }
    fun replace(parts: List<ReelClip>) {
        val position = if (index < reel.primaryIndex) index else index - 1
        val clips = reel.clips.toMutableList()
        clips.removeAt(position)
        clips.addAll(position, parts)
        val shift = if (index < reel.primaryIndex) parts.size - 1 else 0
        update(reel.copy(clips = clips, primaryIndex = reel.primaryIndex + shift))
        select(index + parts.size - 1)
    }
    fun move(to: Int) {
        update(reel.move(index, to))
        select(to)
    }
    ReelRow {
        Action("Earlier", index > 0) { move(index - 1) }
        Action("Later", index < reel.clips.size) { move(index + 1) }
        if (clip != null) {
            Action("Trim") { editing = "Trim" }
            Action("Split", room && clip.endMs - clip.startMs >= 400) { editing = "Split" }
            Action("Duplicate", room) { replace(listOf(clip, clip)) }
            Action("Remove") {
                update(reel.remove(index))
                select(index.coerceAtMost(reel.clips.lastIndex))
            }
        }
    }
    if (clip != null && editing != null) {
        CutDialog(clip, editing == "Split", { editing = null }) {
            editing = null
            replace(it)
        }
    }
}

@Composable
private fun CutDialog(
    clip: ReelClip,
    split: Boolean,
    dismiss: () -> Unit,
    commit: (List<ReelClip>) -> Unit,
) {
    val min = if (split) clip.startMs + 200 else 0L
    val max = if (split) clip.endMs - 200 else clip.durationMs - 200
    var start by rememberSaveable {
        mutableStateOf(VideoTimelineMath.timecode(if (split) (min + max) / 2 else clip.startMs))
    }
    var end by rememberSaveable { mutableStateOf(VideoTimelineMath.timecode(clip.endMs)) }
    val a = VideoTimelineMath.parseTimecode(start) ?: -1
    val b = VideoTimelineMath.parseTimecode(end) ?: -1
    val valid = a in min..max && b in (a + 200)..clip.durationMs
    LumaDialog(
        title = if (split) "Split clip" else "Trim clip",
        confirmLabel = if (split) "Split" else "Apply",
        onDismissRequest = dismiss,
        onConfirm = {
            if (valid)
                commit(
                    if (split) listOf(clip.copy(endMs = a), clip.copy(startMs = a))
                    else listOf(clip.copy(startMs = a, endMs = b))
                )
        },
        body =
            if (split)
                "Split between ${VideoTimelineMath.timecode(min)} and ${VideoTimelineMath.timecode(max)}."
            else
                "Source length ${VideoTimelineMath.timecode(clip.durationMs)}. Keep at least 0.2 seconds.",
        details = {
            LumaTextField(
                start,
                { start = it.take(16) },
                label = if (split) "Split at" else "Start",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                error = if (valid) null else "Check the times against the limits above.",
            )
            if (!split) {
                LumaTextField(
                    end,
                    { end = it.take(16) },
                    label = "End",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            } else if (max > min) {
                LumaAdjustmentSlider(
                    value = { ((a.coerceIn(min, max) - min).toFloat() / (max - min)) },
                    onValueChange = {
                        start =
                            VideoTimelineMath.timecode(
                                min + (it.toDouble() * (max - min)).roundToLong()
                            )
                    },
                    label = "Split point",
                    valueRange = 0f..1f,
                    detentEnabled = false,
                    valueText = { "${(it * 100).roundToInt()}%" },
                )
            }
        },
    )
}

@Composable
private fun ReelRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun Action(text: String, enabled: Boolean = true, click: () -> Unit) {
    LumaButton(
        text,
        click,
        style = LumaButtonStyle.Text,
        size = LumaButtonSize.Compact,
        enabled = enabled,
    )
}

@Composable
private fun Caption(text: String) {
    LumaText(
        text,
        style = LumaTheme.typography.caption,
        color = LumaTheme.colors.contentSecondary,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

/** The editor root provides bounded window constraints, even when the tool panel scrolls. */
@Composable
internal fun ReelAudioSheet(
    audioOptions: Boolean,
    trackName: String?,
    onDismiss: () -> Unit,
    onAction: (ReelAudioAction) -> Unit,
) {
    LumaBottomSheet(
        visible = audioOptions,
        onDismissRequest = onDismiss,
        title = if (trackName == null) "Add audio" else "Replace audio",
    ) {
        trackName?.let { Caption("A new track replaces $it. You can undo this.") }
        LumaListRow(
            title = "Add music",
            supporting = "Loop a track to fit your reel.",
            onClick = {
                onAction(ReelAudioAction.Music)
            },
        )
        LumaListRow(
            title = "Record voiceover",
            supporting = "Open your recorder. Your voice plays once.",
            onClick = {
                onAction(ReelAudioAction.Record)
            },
        )
        LumaListRow(
            title = "Import voiceover",
            supporting = "Use a saved recording without looping.",
            onClick = {
                onAction(ReelAudioAction.Voice)
            },
        )
    }
}

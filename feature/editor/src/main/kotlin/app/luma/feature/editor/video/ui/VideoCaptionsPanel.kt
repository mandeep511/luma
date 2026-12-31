package app.luma.feature.editor.video.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.rememberScrollState
import app.luma.designsystem.component.lumaVerticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.SubtitleError
import app.luma.feature.editor.video.TitlePosition
import app.luma.feature.editor.video.VideoCaption
import app.luma.feature.editor.video.VideoEditSession
import app.luma.feature.editor.video.captionAt
import app.luma.feature.editor.video.readSubtitles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun VideoCaptionsPanel(session: VideoEditSession, positionMs: () -> Long) {
    val edit = session.history.present
    val cues = edit.treatment.captions
    val playhead by rememberUpdatedState(positionMs)
    // A source-clock lookup is logarithmic. A new frame within a cue never invalidates the rail.
    val active by remember(cues, edit.startMs, edit.endMs) {
        derivedStateOf { cues.captionAt(playhead().coerceIn(edit.startMs, edit.endMs - 1)) }
    }
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var pending by remember(session) { mutableStateOf<List<VideoCaption>?>(null) }
    var importing by remember(session) { mutableStateOf(false) }
    var message by remember(session) { mutableStateOf<String?>(null) }
    fun commit(track: List<VideoCaption>) {
        session.setTreatment(session.history.present.treatment.copy(captions = track))
        editing = null
        pending = null
        message = null
    }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null && uri.scheme == "content") {
                importing = true
                message = null
                scope.launch {
                    try {
                        pending =
                            withContext(Dispatchers.IO) {
                                checkNotNull(resolver.openInputStream(uri)).use {
                                    readSubtitles(it, edit.durationMs)
                                }
                            }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: SubtitleError) {
                        message = failure.message
                    } catch (_: Exception) {
                        message = "Couldn’t read this file. Choose a UTF-8 SRT file."
                    } finally {
                        importing = false
                    }
                }
            }
        }
    Column(Modifier.padding(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LumaButton(
                if (active == null) "Caption here" else "Edit current caption",
                onClick = {
                    editing = positionMs().coerceIn(edit.startMs, edit.endMs - 1)
                },
                enabled = !importing,
            )
            LumaButton(
                "Import SRT",
                onClick = {
                    try {
                        picker.launch(arrayOf("*/*"))
                    } catch (_: android.content.ActivityNotFoundException) {
                        message = "No file picker is available."
                    }
                },
                style = LumaButtonStyle.Text,
                loading = importing,
            )
        }
        LumaText(
            message
                ?: if (cues.isEmpty()) "Captions appear in the saved copy."
                else "${cues.size} on the source timeline · Tap a line to edit",
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
        )
        if (cues.isNotEmpty()) {
            val list = rememberLazyListState()
            LaunchedEffect(active?.startMs, editing) {
                val cue = active ?: return@LaunchedEffect
                if (editing != null || list.isScrollInProgress) return@LaunchedEffect
                val index = cues.binarySearchBy(cue.startMs) { it.startMs }
                if (index < 0) return@LaunchedEffect
                val layout = list.layoutInfo
                val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
                if (item == null || item.offset < 0 || item.offset + item.size > layout.viewportEndOffset) {
                    list.animateScrollToItem(index)
                }
            }
            LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(cues, key = { it.startMs }, contentType = { "caption" }) { cue ->
                    LumaFilterChip(
                        "${VideoTimelineMath.precise(cue.startMs)}  ${cue.text.replace('\n', ' ').take(26)}",
                        selected = (editing ?: active?.startMs) == cue.startMs,
                        onSelectedChange = { editing = cue.startMs },
                        enabled = !importing,
                    )
                }
            }
        }
    }
    pending?.let { track ->
        LumaDialog(
            title = if (cues.isEmpty()) "Import captions?" else "Replace captions?",
            body =
                "${track.size} timed captions will use the original video’s clock. You can undo this change.",
            confirmLabel = if (cues.isEmpty()) "Import" else "Replace",
            onConfirm = { commit(track) },
            onDismissRequest = { pending = null },
        )
    }
    editing?.let { time ->
        val entryPosition = rememberSaveable(time) { positionMs().coerceIn(edit.startMs, edit.endMs) }
        val original = cues.captionAt(time)
        val end =
            original?.endMs
                ?: minOf(
                    time + 3000,
                    edit.endMs,
                    cues.firstOrNull { it.startMs > time }?.startMs ?: edit.endMs,
                )
        CaptionDialog(
            original,
            entryPosition,
            time,
            end,
            edit.durationMs,
            cues,
            onDismiss = { editing = null },
            onSave = { replacement ->
                val track = cues.toMutableList()
                if (original != null) track.remove(original)
                if (replacement != null) track.add(replacement)
                commit(track.sortedBy { it.startMs })
            },
        )
    }
}

@Composable
private fun CaptionDialog(
    original: VideoCaption?,
    anchor: Long,
    time: Long,
    end: Long,
    duration: Long,
    cues: List<VideoCaption>,
    onDismiss: () -> Unit,
    onSave: (VideoCaption?) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(original?.text.orEmpty()) }
    var startText by rememberSaveable {
        mutableStateOf(VideoTimelineMath.timecode(original?.startMs ?: time))
    }
    var endText by rememberSaveable { mutableStateOf(VideoTimelineMath.timecode(end)) }
    var position by rememberSaveable { mutableStateOf(original?.position ?: TitlePosition.Lower) }
    var fade by rememberSaveable { mutableStateOf(original?.fade ?: false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    LumaDialog(
        title = if (original == null) "Add caption" else "Edit caption",
        confirmLabel = "Done",
        onDismissRequest = onDismiss,
        onConfirm = {
            val from = VideoTimelineMath.parseTimecode(startText)
            val to = VideoTimelineMath.parseTimecode(endText)
            error =
                when {
                    text.isBlank() -> "Enter a caption."
                    from == null || to == null || to <= from || to > duration ->
                        "Use increasing times up to ${VideoTimelineMath.timecode(duration)}."
                    cues.any { it != original && it.startMs < to && from < it.endMs } ->
                        "This overlaps another caption. Adjust the times."
                    original == null && cues.size >= VideoCaption.MaxCount ->
                        "Remove a caption before adding another."
                    else -> {
                        onSave(VideoCaption(text.trim(), from, to, position, fade))
                        null
                    }
                }
        },
        details = {
            error?.let { LumaText(it, style = LumaTheme.typography.caption) }
            BoxWithConstraints {
                // Reserve room for the dialog buttons when the keyboard reduces the viewport.
                val available = (maxHeight - 84.dp).coerceIn(56.dp, 300.dp)
                Column(
                    Modifier.fillMaxWidth()
                        .heightIn(max = available)
                        .lumaVerticalScroll(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LumaTextField(
                        text,
                        { if (it.length <= VideoCaption.MaxLength) text = it },
                        label = "Caption",
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth(),
                        helper = "${text.length} / ${VideoCaption.MaxLength}",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LumaTextField(
                            startText,
                            { startText = it.take(16) },
                            "Start",
                            Modifier.weight(1f),
                        )
                        LumaTextField(
                            endText,
                            { endText = it.take(16) },
                            "End",
                            Modifier.weight(1f),
                        )
                    }
                    if (original != null) {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            LumaButton(
                                "Start here",
                                {
                                    startText = VideoTimelineMath.timecode(anchor)
                                    error = null
                                },
                                enabled = anchor < (VideoTimelineMath.parseTimecode(endText) ?: 0L),
                                style = LumaButtonStyle.Text,
                            )
                            LumaButton(
                                "End here",
                                {
                                    endText = VideoTimelineMath.timecode(anchor)
                                    error = null
                                },
                                enabled = anchor > (VideoTimelineMath.parseTimecode(startText) ?: duration),
                                style = LumaButtonStyle.Text,
                            )
                            LumaText(
                                VideoTimelineMath.timecode(anchor),
                                style = LumaTheme.typography.caption,
                                modifier = Modifier.align(androidx.compose.ui.Alignment.CenterVertically),
                            )
                        }
                    }
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TitlePosition.entries.forEach {
                            LumaFilterChip(it.name, it == position, { _ -> position = it })
                        }
                    }
                    LumaSwitchRow("Fade in and out", fade, { fade = it })
                    if (original != null) {
                        LumaButton("Remove caption", { onSave(null) }, style = LumaButtonStyle.Text)
                    }
                }
            }
        },
    )
}

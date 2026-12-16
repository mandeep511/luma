package app.luma.feature.editor.video.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.ClipCrop
import app.luma.feature.editor.video.ClipLook
import app.luma.feature.editor.video.TitlePosition
import app.luma.feature.editor.video.VideoEditSession
import app.luma.feature.editor.video.VideoTreatment

@Composable
private fun <T> Choices(values: List<T>, selected: T, label: (T) -> String, choose: (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(16.dp, 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        values.forEach { value ->
            LumaFilterChip(label(value), selected == value, { choose(value) })
        }
    }
}

@Composable
internal fun VideoFormatPanel(session: VideoEditSession) {
    val t = session.history.present.treatment
    Choices(
        ClipCrop.entries,
        t.crop,
        {
            when (it) {
                ClipCrop.Original -> "Original"
                ClipCrop.Reel -> "Reel 9:16"
                ClipCrop.Square -> "Square 1:1"
                ClipCrop.Wide -> "Wide 16:9"
            }
        },
    ) {
        session.setTreatment(t.copy(crop = it))
    }
    LumaSwitchRow(
        "Mirror",
        t.mirror,
        { session.setTreatment(t.copy(mirror = it)) },
        modifier = Modifier.padding(horizontal = 16.dp),
        supporting = "Flip left and right",
    )
}

@Composable
internal fun VideoLookPanel(session: VideoEditSession) {
    val t = session.history.present.treatment
    Column {
        Choices(ClipLook.entries, t.look, { it.name }) { session.setTreatment(t.copy(look = it)) }
        LumaSwitchRow(
            "Fade in from black",
            t.fadeIn,
            { session.setTreatment(t.copy(fadeIn = it)) },
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        LumaSwitchRow(
            "Fade out to black",
            t.fadeOut,
            { session.setTreatment(t.copy(fadeOut = it)) },
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
internal fun VideoLevelPanel(session: VideoEditSession) {
    val t = session.history.present.treatment
    Choices(listOf(10, 25, 50, 75, 100), t.level, { "$it%" }) {
        session.setTreatment(t.copy(level = it))
    }
}

@Composable
internal fun VideoSpeedPanel(session: VideoEditSession) {
    val edit = session.history.present
    val t = edit.treatment
    Column {
        Choices(VideoTreatment.speeds, t.speed, { "${it.toString().removeSuffix(".0")}×" }) {
            session.setTreatment(t.copy(speed = it))
        }
        LumaText(
            "${VideoTimelineMath.precise(t.playbackDuration(edit.selectionMs))} after speed change",
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
internal fun VideoTitlePanel(session: VideoEditSession) {
    val t = session.history.present.treatment
    var dialog by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable(t.title) { mutableStateOf(t.title) }
    Column(Modifier.padding(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LumaText(t.title.ifEmpty { "Add a title across the selected clip" }, maxLines = 2)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LumaButton(
                if (t.title.isEmpty()) "Add text" else "Edit text",
                onClick = {
                    text = t.title
                    dialog = true
                },
            )
            if (t.title.isNotEmpty())
                LumaButton(
                    "Remove",
                    onClick = {
                        session.setTreatment(t.withTitle(""))
                    },
                    style = LumaButtonStyle.Text,
                )
        }
    }
    if (t.title.isNotEmpty()) {
        Choices(TitlePosition.entries, t.titlePosition, { it.name }) {
            session.setTreatment(t.copy(titlePosition = it))
        }
    }
    if (dialog)
        LumaDialog(
            title = "Video title",
            confirmLabel = "Done",
            onDismissRequest = { dialog = false },
            onConfirm = {
                session.setTreatment(t.withTitle(text))
                dialog = false
            },
            details = {
                LumaTextField(
                    text,
                    { if (it.length <= 40) text = it.replace('\n', ' ') },
                    label = "Text",
                    helper = "${text.length} / 40",
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
}

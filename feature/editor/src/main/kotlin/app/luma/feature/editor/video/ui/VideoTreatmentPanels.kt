package app.luma.feature.editor.video.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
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

/** Draw the cached filmstrip image directly. No bitmap copies or frame fetches per option. */
@Composable
private fun <T> PictureChoices(
    poster: ImageBitmap?,
    values: List<T>,
    selected: T,
    label: (T) -> String,
    aspect: (T) -> Float,
    choose: (T) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        val minimum = 68.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val cell = ((maxWidth - 24.dp) / values.size).coerceAtLeast(minimum)
        Row(
            Modifier.horizontalScroll(rememberScrollState()).selectableGroup()
                .padding(horizontal = 12.dp)
        ) {
            values.forEach { value ->
                val active = selected == value
                val ratio = aspect(value).coerceIn(.45f, 2.4f)
                val tint = if (active) LumaTheme.colors.accent else LumaTheme.colors.contentSecondary
                val corners = RoundedCornerShape(5.dp)
                val filter = remember(value) {
                    when (value) {
                        ClipLook.Warm -> ColorFilter.colorMatrix(
                            ColorMatrix().apply { setToScale(1.08f, 1f, .90f, 1f) }
                        )
                        ClipLook.Cool -> ColorFilter.colorMatrix(
                            ColorMatrix().apply { setToScale(.91f, 1f, 1.08f, 1f) }
                        )
                        ClipLook.Mono -> ColorFilter.colorMatrix(
                            ColorMatrix().apply { setToSaturation(0f) }
                        )
                        else -> null
                    }
                }
                Column(
                    Modifier.width(cell).clip(LumaTheme.shapes.card)
                        .selectable(active, role = Role.RadioButton, onClick = { choose(value) })
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(
                                width = (48.dp * ratio).coerceAtMost(60.dp),
                                height = (60.dp / ratio).coerceAtMost(48.dp),
                            ).clip(corners).border(if (active) 2.dp else 1.dp, tint, corners)
                        ) {
                            if (poster != null) Image(
                                bitmap = poster,
                                contentDescription = null,
                                modifier = Modifier.matchParentSize(),
                                colorFilter = filter,
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                    LumaText(label(value), style = LumaTheme.typography.controlSmall, color = tint)
                }
            }
        }
    }
}

@Composable
internal fun VideoFormatPanel(session: VideoEditSession, poster: ImageBitmap? = null) {
    val t = session.history.present.treatment
    PictureChoices(
        poster, ClipCrop.entries, t.crop,
        label = {
            when (it) {
                ClipCrop.Original -> "Original"
                ClipCrop.Reel -> "9:16"
                ClipCrop.Square -> "1:1"
                ClipCrop.Wide -> "16:9"
            }
        },
        aspect = { crop ->
            if (crop.ratio > 0f) crop.ratio
            else if (poster != null) poster.width.toFloat() / poster.height else 1.25f
        },
    ) { session.setTreatment(t.copy(crop = it)) }
    LumaSwitchRow(
        "Mirror",
        t.mirror,
        { session.setTreatment(t.copy(mirror = it)) },
        modifier = Modifier.padding(horizontal = 16.dp),
        supporting = "Flip left and right",
    )
}

@Composable
internal fun VideoLookPanel(session: VideoEditSession, poster: ImageBitmap? = null) {
    val t = session.history.present.treatment
    Column {
        PictureChoices(poster, ClipLook.entries, t.look, { it.name }, { 1.25f }) {
            session.setTreatment(t.copy(look = it))
        }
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

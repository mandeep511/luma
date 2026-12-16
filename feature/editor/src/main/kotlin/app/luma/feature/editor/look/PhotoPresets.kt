package app.luma.feature.editor.look

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.EditorSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PhotoPresets(session: EditorSession) {
    var open by rememberSaveable(session) { mutableStateOf(false) }
    LumaButton(
        text = "My presets",
        onClick = { open = true },
        style = LumaButtonStyle.Text,
        size = LumaButtonSize.Compact,
    )
    if (open) PresetDialog(session) { open = false }
}

@Composable
private fun PresetDialog(session: EditorSession, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { PhotoPresetStore { context.filesDir } }
    val scope = rememberCoroutineScope()
    val values = session.history.present.recipe.adjustments
    var presets by remember { mutableStateOf<List<PhotoPreset>?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<PhotoPreset?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun request(failure: String, operation: suspend () -> List<PhotoPreset>) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                presets = operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = failure
            } finally {
                busy = false
            }
        }
    }

    fun load() = request("Couldn’t open your presets.") { store.read() }
    LaunchedEffect(store) { load() }

    Dialog(onDismissRequest = close) {
        LumaSurface(shape = LumaTheme.shapes.dialog, color = LumaTheme.colors.surfaceOverlay) {
            Column(
                Modifier.fillMaxWidth()
                    .semantics { paneTitle = "My presets" }
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LumaText(
                        "My presets",
                        Modifier.weight(1f),
                        style = LumaTheme.typography.headline,
                    )
                    LumaButton("Done", close, style = LumaButtonStyle.Text)
                }
                error?.let { LumaText(it, color = LumaTheme.colors.error) }
                val list = presets
                if (list == null) {
                    if (error == null) LumaText("Loading presets…")
                    else LumaButton("Try again", ::load)
                    return@Column
                }
                when {
                    list.size >= MaxPhotoPresets -> LumaText("Delete a preset to save another.")
                    values.isNeutral ->
                        LumaText("Choose a look or adjust this photo to save a preset.")
                    else -> {
                        val trimmed = name.trim()
                        val problem =
                            when {
                                trimmed.length > 32 -> "Use up to 32 characters."
                                trimmed.any { it.isISOControl() } -> "Use a single line."
                                list.any { it.name.equals(trimmed, true) } -> "Name already used."
                                else -> null
                            }
                        LumaTextField(
                            name,
                            { name = it },
                            label = "Preset name",
                            helper = "Saves adjustments only",
                            error = problem,
                            enabled = !busy,
                            notchColor = LumaTheme.colors.surfaceOverlay,
                        )
                        LumaButton(
                            "Save preset",
                            onClick = {
                                request("Couldn’t save this preset. Try again.") {
                                    store.save(PhotoPreset(trimmed, values)).also { name = "" }
                                }
                            },
                            enabled = !busy && problem == null && trimmed.isNotEmpty(),
                        )
                    }
                }
                for (preset in list) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LumaSurface(
                            onClick = {
                                preset.applyTo(session)
                                close()
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            color = LumaTheme.colors.surfaceOverlay,
                            enabled = !busy,
                        ) {
                            LumaText(
                                preset.name,
                                modifier = Modifier.align(Alignment.CenterStart),
                                style = LumaTheme.typography.controlSmall,
                            )
                        }
                        LumaIconButton(
                            LumaIcons.Trash,
                            "Delete preset ${preset.name}",
                            onClick = { deleting = preset },
                            enabled = !busy,
                        )
                    }
                }
            }
        }
    }
    deleting?.let { preset ->
        LumaDialog(
            title = "Delete “${preset.name}”?",
            body = "Photos and current edits will stay as they are.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = {
                deleting = null
                request("Couldn’t delete this preset. Try again.") { store.delete(preset) }
            },
            onDismissRequest = { deleting = null },
        )
    }
}

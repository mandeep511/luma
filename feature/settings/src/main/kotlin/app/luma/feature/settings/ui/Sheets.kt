package app.luma.feature.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingKey
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaLabelChip
import app.luma.designsystem.component.LumaRadio
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.SettingsController

/** Radio sheet for choice rows: option, description, "Default" tag on the default option. */
fun <T> SettingsController.choiceSheet(d: SettingDescriptor, key: SettingKey<T>) {
    showSheet(d.label) { dismiss ->
        val current by state(key)
        val currentToken = key.encode(current)
        d.options.forEach { option ->
            val selected = option.token == currentToken
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .selectable(selected, role = Role.RadioButton) {
                        set(key, key.decode(option.token))
                        dismiss()
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LumaRadio(selected = selected, onClick = null)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LumaText(option.label, style = LumaTheme.typography.controlRegular)
                        if (option.token == key.defaultToken) {
                            Spacer(Modifier.width(8.dp))
                            LumaLabelChip("Default")
                        }
                    }
                    option.description?.let {
                        LumaText(
                            it,
                            style = LumaTheme.typography.body,
                            color = LumaTheme.colors.contentSecondary,
                        )
                    }
                }
            }
        }
        d.why?.let { SettingsFootnote(it) }
    }
}

/** Text entry sheet (collector address, provider name). */
fun SettingsController.textSheet(
    title: String,
    initial: String,
    label: String,
    helper: String? = null,
    secret: Boolean = false,
    onSave: (String) -> Unit,
) {
    showSheet(title) { dismiss ->
        var value by remember { mutableStateOf(initial) }
        Column(
            Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LumaTextField(
                value = value,
                onValueChange = { value = it },
                label = label,
                helper = helper,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LumaButton("Cancel", dismiss, style = LumaButtonStyle.Secondary)
                LumaButton(
                    "Save",
                    {
                        onSave(value.trim())
                        dismiss()
                    },
                )
            }
        }
    }
}

@Composable
fun ResetSheetContent(
    now: String,
    default: String,
    why: String?,
    isDefault: Boolean,
    onReset: () -> Unit,
) {
    Column(
        Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LumaText(
            "Now $now · default $default",
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        why?.let { LumaText(it, style = LumaTheme.typography.body) }
        LumaButton(
            text = if (isDefault) "Already the default" else "Reset to default · Back to $default",
            onClick = onReset,
            enabled = !isDefault,
            style = LumaButtonStyle.Secondary,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Sheet, dialog and snackbar hosts for the whole Settings task. */
@Composable
fun SettingsOverlays(c: SettingsController) {
    val current = c.sheet
    // Keep the last sheet composed while it animates out, so it does not blank first.
    var shown by remember { mutableStateOf(current) }
    if (current != null) shown = current
    val sheet = shown
    LumaBottomSheet(
        visible = current != null,
        onDismissRequest = c::dismissSheet,
        title = sheet?.title,
    ) {
        sheet?.content?.invoke(this, c::dismissSheet)
        Spacer(Modifier.navigationBarsPadding().heightIn(min = 16.dp))
    }
    c.dialog?.let { d ->
        LumaDialog(
            title = d.title,
            body = d.body,
            confirmLabel = d.confirmLabel,
            destructive = d.destructive,
            onConfirm = {
                c.dismissDialog()
                d.onConfirm()
            },
            onDismissRequest = c::dismissDialog,
            details = d.details,
        )
    }
    // The host must be a full-size Box: a fillMaxWidth-only wrapper is placed at the parent's
    // top-start, which put every Settings message (About's Labs taps included) over the status bar.
    Box(Modifier.fillMaxSize()) {
        LumaSnackbarHost(
            c.snackbar,
            Modifier.align(Alignment.BottomCenter)
                // Union, not sum: the keyboard already covers the navigation bar.
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(bottom = 72.dp),
        )
    }
}

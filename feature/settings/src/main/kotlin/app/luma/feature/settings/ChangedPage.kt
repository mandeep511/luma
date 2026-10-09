package app.luma.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingKey
import app.luma.core.preferences.SettingsRegistry
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.search.SettingsSearchIndex
import app.luma.feature.settings.ui.state
import kotlinx.coroutines.launch

/** Changed settings page (section 3.3): path, label, "Now … · default …", Reset; Reset all. */
internal val changedPageBodies: Map<String, PageBody> =
    mapOf("changed" to { _, c, _ -> ChangedBody(c) })

@Composable
private fun ChangedBody(c: SettingsController) {
    val changed by c.env.store.changed.collectAsState()
    val rows =
        remember(changed) {
            SettingsRegistry.descriptors.filter { it.id in changed && it.key != null }
        }
    Column {
        if (rows.isEmpty()) {
            LumaText(
                "Everything is how Gallery set it up.",
                Modifier.padding(16.dp),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
        }
        rows.forEach { d -> key(d.id) { ChangedRow(d, c) } }
        if (rows.size > 1) {
            LumaButton(
                "Reset all ${rows.size}",
                onClick = { confirmResetAll(c, rows.size) },
                style = LumaButtonStyle.Secondary,
                modifier = Modifier.padding(16.dp).fillMaxWidth(),
            )
        }
    }
}

fun confirmResetAll(c: SettingsController, n: Int) {
    c.confirm(
        title = "Reset $n settings?",
        body =
            "$n changed settings go back to how Gallery set them up. Photos, folders, people, " +
                "providers and your reference stay.",
        confirmLabel = "Reset all",
    ) {
        c.scope.launch { c.env.store.resetAll() }
    }
}

@Composable
private fun ChangedRow(d: SettingDescriptor, c: SettingsController) {
    @Suppress("UNCHECKED_CAST") val key = d.key as SettingKey<Any?>
    val value = c.state(key)
    val path = remember(d.id) { SettingsSearchIndex.pathOf(d.page) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            LumaText(
                path,
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
            )
            LumaText(d.label, style = LumaTheme.typography.controlRegular)
            LumaText(
                "Now ${SettingsCopy.valueLabel(d, key, value.value)} · default " +
                    SettingsCopy.valueLabel(d, key, key.default),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
        }
        Spacer(Modifier.width(12.dp))
        LumaButton(
            "Reset",
            onClick = {
                c.resetWithUndo(key, d.label, SettingsCopy.valueLabel(d, key, key.default))
            },
            style = LumaButtonStyle.Text,
            size = LumaButtonSize.Compact,
        )
    }
}

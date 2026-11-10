package app.luma.feature.settings.privacy

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.core.preferences.SecretIds
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.PageBody
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.ui.CheckSequence
import app.luma.feature.settings.ui.CheckSequenceState
import app.luma.feature.settings.ui.CheckStatus
import app.luma.feature.settings.ui.CommandRow
import app.luma.feature.settings.ui.CustomRow
import app.luma.feature.settings.ui.SecretTextField
import app.luma.feature.settings.ui.SettingRow
import app.luma.feature.settings.ui.changedState
import app.luma.feature.settings.ui.state
import app.luma.feature.settings.ui.subtitleState
import app.luma.feature.settings.ui.textSheet
import app.luma.feature.settings.wardrobe.AddressClass
import app.luma.feature.settings.wardrobe.NetworkPolicy
import kotlinx.coroutines.launch

/** Custom rows for Privacy & data and the collector page, by registry id. */
internal val privacyRows: Map<String, CustomRow> =
    mapOf<String, CustomRow>(
        "privacy.promise" to { _, _, _ -> PromiseHeader() },
        "privacy.diagnostics" to { d, c, a -> DiagnosticsLevelRow(d, c, a) },
        "privacy.export_file" to
            { d, c, a ->
                CommandRow(d, c, a, onClick = { c.env.privacy.exportDiagnostics() })
            },
        "privacy.delete_diagnostics" to
            { d, c, a ->
                CommandRow(
                    d,
                    c,
                    a,
                    onClick = {
                        c.confirm(
                            title = "Delete diagnostics data?",
                            body =
                                "Speed and error numbers recorded on this phone are deleted. Nothing else changes.",
                            confirmLabel = "Delete diagnostics",
                        ) {
                            c.scope.launch {
                                c.env.privacy.deleteDiagnostics()
                                c.message("Diagnostics data deleted")
                            }
                        }
                    },
                )
            },
        "privacy.clear_searches" to
            { d, c, a ->
                CommandRow(
                    d,
                    c,
                    a,
                    onClick = {
                        c.scope.launch {
                            c.env.privacy.clearRecentSearches()
                            c.message("Recent searches cleared")
                        }
                    },
                )
            },
        "privacy.storage" to { _, c, _ -> StorageSummaryRow(c) },
        "collector.endpoint" to { d, c, _ -> CollectorEndpointRow(d, c) },
        "collector.headers" to { d, c, _ -> CollectorHeadersRow(d, c) },
        "collector.test" to { d, c, _ -> CollectorTestRow(d, c) },
        "collector.reset_id" to
            { d, c, a ->
                CommandRow(
                    d,
                    c,
                    a,
                    onClick = {
                        c.confirm(
                            title = "Reset install ID?",
                            body = "Diagnostics from this phone start under a new anonymous ID.",
                            confirmLabel = "Reset ID",
                            destructive = false,
                        ) {
                            c.scope.launch {
                                c.env.privacy.resetInstallId()
                                c.message("Install ID reset")
                            }
                        }
                    },
                )
            },
        "collector.remove" to
            { d, c, a ->
                CommandRow(
                    d,
                    c,
                    a,
                    onClick = {
                        c.confirm(
                            title = "Stop sending and remove?",
                            body =
                                "Gallery stops sending diagnostics and forgets the address and headers.",
                            confirmLabel = "Stop and remove",
                        ) {
                            c.removeCollector()
                        }
                    },
                )
            },
    ) + storageRows

/** Custom page bodies, by page id. */
internal val privacyPageBodies: Map<String, PageBody> = storagePageBodies

private fun SettingsController.removeCollector() {
    scope.launch {
        env.store.reset(SettingKeys.CollectorEndpoint)
        env.secrets.remove(SecretIds.CollectorHeaders)
        env.privacy.removeCollector()
        message("Collector removed")
    }
}

/** `LumaPromiseHeader`: the plain-language list of everything that can go online. */
@Composable
private fun PromiseHeader() {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        LumaText("Your photos stay on this phone.", style = LumaTheme.typography.section)
        LumaText(
            "Gallery goes online only for three things you start yourself:",
            Modifier.padding(top = 4.dp, bottom = 8.dp),
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        PromiseLine(LumaIcons.Sparkle, "Previews you ask for", "Sent to the provider you choose")
        PromiseLine(LumaIcons.Download, "Models you download", "They never send anything back")
        PromiseLine(LumaIcons.Link, "Diagnostics to your own collector", "Only if you set one up")
    }
}

@Composable
private fun PromiseLine(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIconWell(icon, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            LumaText(title, style = LumaTheme.typography.controlRegular)
            LumaText(
                body,
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
        }
    }
}

private val LevelDescriptions =
    mapOf(
        "off" to "Nothing is recorded",
        "basic" to "Speed, crashes and errors",
        "full" to "Everything Basic has, plus detail that finds slow screens",
    )

/** Segmented Off / Basic / Full with the selected level described under the control. */
@Composable
private fun DiagnosticsLevelRow(d: SettingDescriptor, c: SettingsController, arg: String?) {
    val level by c.state(SettingKeys.PrivacyDiagnostics)
    val changed = c.changedState(SettingKeys.PrivacyDiagnostics, d)
    val labels = remember { d.options.map { it.label } }
    SettingRow(
        d.label,
        subtitle = c.subtitleState(d, arg),
        changed = changed,
        role = null,
        below = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LumaSegmentedControl(
                    labels = labels,
                    selectedIndex = d.options.indexOfFirst { it.token == level }.coerceAtLeast(0),
                    onSelect = { i -> c.set(SettingKeys.PrivacyDiagnostics, d.options[i].token) },
                    modifier = Modifier.fillMaxWidth(),
                )
                LumaText(
                    LevelDescriptions[level] ?: "",
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
        },
    )
}

@Composable
private fun CollectorEndpointRow(d: SettingDescriptor, c: SettingsController) {
    val endpoint by c.state(SettingKeys.CollectorEndpoint)
    SettingRow(
        d.label,
        staticSubtitle = endpoint.ifEmpty { "Not set" },
        onClick = {
            c.textSheet(
                title = d.label,
                initial = endpoint,
                label = "Address",
                helper = "OTLP over HTTP. Gallery sends to /v1/metrics and /v1/logs.",
            ) { v ->
                c.saveCollectorAddress(v)
            }
        },
    )
}

private fun SettingsController.saveCollectorAddress(address: String) {
    if (address.isEmpty()) {
        set(SettingKeys.CollectorEndpoint, "")
        return
    }
    when (val cls = NetworkPolicy.classify(address)) {
        AddressClass.Https,
        AddressClass.Localhost -> set(SettingKeys.CollectorEndpoint, address)
        AddressClass.Lan ->
            confirm(
                title = "Use a server on your network?",
                body =
                    "This is a server on your network. It isn't encrypted, so anyone on the same " +
                        "Wi-Fi could see the numbers sent. Gallery asks once.",
                confirmLabel = "It's mine. Use it",
                destructive = false,
            ) {
                set(SettingKeys.CollectorEndpoint, address)
            }
        else -> message(NetworkPolicy.error(cls) ?: "Enter an address that starts with https://")
    }
}

@Composable
private fun CollectorHeadersRow(d: SettingDescriptor, c: SettingsController) {
    val hint by remember { c.env.secrets.hint(SecretIds.CollectorHeaders) }.collectAsState(null)
    SettingRow(
        d.label,
        staticSubtitle = hint ?: "Not set",
        onClick = {
            c.showSheet(d.label) { dismiss ->
                var value by remember { mutableStateOf("") }
                var show by remember { mutableStateOf(false) }
                Column(
                    Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    SecretTextField(
                        value,
                        { value = it },
                        "Headers",
                        show = show,
                        onToggleShow = { show = !show },
                        helper = "For example a bearer token. Stored encrypted.",
                        notchColor = LumaTheme.colors.surfaceOverlay,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        LumaButton("Cancel", dismiss, style = LumaButtonStyle.Secondary)
                        LumaButton(
                            "Save",
                            {
                                val v = value.trim()
                                value = ""
                                dismiss()
                                c.scope.launch {
                                    if (v.isEmpty())
                                        c.env.secrets.remove(SecretIds.CollectorHeaders)
                                    else c.env.secrets.put(SecretIds.CollectorHeaders, v)
                                }
                            },
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun CollectorTestRow(d: SettingDescriptor, c: SettingsController) {
    val endpoint by c.state(SettingKeys.CollectorEndpoint)
    val check = remember {
        CheckSequenceState(listOf("Reaching the collector", "Sending an empty batch", "Ready"))
    }
    SettingRow(
        d.label,
        staticSubtitle = "Nothing is sent before this passes.",
        role = null,
        below = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (check.passed != null || check.running) CheckSequence(check)
                LumaButton(
                    when (check.passed) {
                        null -> "Test connection"
                        true -> "Test again"
                        false -> "Try again"
                    },
                    {
                        c.scope.launch {
                            check.reset()
                            check.running = true
                            check.steps[0].status = CheckStatus.Running
                            val report = c.env.privacy.testCollector()
                            report.steps.forEachIndexed { i, r ->
                                val s = check.steps.getOrNull(i) ?: return@forEachIndexed
                                if (r.status == CheckStatus.Pending) return@forEachIndexed
                                s.status = r.status
                                s.text = r.text
                                s.detail = r.detail
                            }
                            check.running = false
                            check.passed = report.passed
                        }
                    },
                    style = LumaButtonStyle.Secondary,
                    enabled = endpoint.isNotEmpty() && !check.running,
                    loading = check.running,
                )
            }
        },
    )
}

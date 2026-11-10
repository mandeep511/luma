package app.luma.feature.settings.wardrobe

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.model.ApiFormat
import app.luma.core.preferences.SecretIds
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.resetProvider
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaLabelChip
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaSwitch
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.PageBody
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.SettingsCopy
import app.luma.feature.settings.ui.CheckSequence
import app.luma.feature.settings.ui.CheckSequenceState
import app.luma.feature.settings.ui.CustomRow
import app.luma.feature.settings.ui.SecretTextField
import app.luma.feature.settings.ui.SettingRow
import app.luma.feature.settings.ui.SwitchSettingRow
import app.luma.feature.settings.ui.textSheet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Page title of a provider's detail page: its name (the row flow, so a rename shows at once). */
internal fun providerTitle(c: SettingsController, providerId: String): Flow<String> =
    c.env.wardrobe.providers
        .map { l -> l.firstOrNull { it.id == providerId }?.name ?: "Provider" }
        .distinctUntilChanged()

@Composable
private fun providerState(c: SettingsController, id: String?): State<ProviderRow?> {
    val providers = c.env.wardrobe.providers.collectAsStateWithLifecycle()
    return remember(providers, id) {
        derivedStateOf(structuralEqualityPolicy()) { providers.value.firstOrNull { it.id == id } }
    }
}

private fun ProviderRow.isPreset(): Boolean =
    format != ApiFormat.OpenAiCompatible || address == presetAddress(format)

/** Own-server settings are shown only for a custom OpenAI-compatible server. */
private fun ProviderRow.isOwnServer(): Boolean = format == ApiFormat.OpenAiCompatible && !isPreset()

@Composable
private fun ProviderGate(
    c: SettingsController,
    arg: String?,
    show: (ProviderRow) -> Boolean = { true },
    content: @Composable (ProviderRow) -> Unit,
) {
    val row by providerState(c, arg)
    val r = row ?: return
    if (show(r)) content(r)
}

internal val providerRows: Map<String, CustomRow> =
    mapOf<String, CustomRow>(
        "provider.name" to
            { d, c, a ->
                ProviderGate(c, a, show = { !it.isPreset() }) { r ->
                    SettingRow(
                        d.label,
                        staticSubtitle = r.name,
                        onClick = {
                            c.textSheet("Name", r.name, "Name") { v ->
                                if (v.isNotEmpty()) c.saveProvider(r.toDraft().copy(name = v))
                            }
                        },
                    )
                }
            },
        "provider.base_url" to { d, c, a -> ProviderGate(c, a) { r -> AddressRow(d, c, r) } },
        "provider.cleartext_ok" to
            { d, c, a ->
                ProviderGate(c, a, show = { it.lan }) { SwitchSettingRow(d, c, a) }
            },
        "provider.trust_ca" to
            { d, c, a ->
                ProviderGate(c, a, show = { it.isOwnServer() }) { SwitchSettingRow(d, c, a) }
            },
        "provider.api_key" to { d, c, a -> ProviderGate(c, a) { r -> ApiKeyRow(d, c, r) } },
        "provider.test" to { d, c, a -> ProviderGate(c, a) { r -> TestRow(d, c, r) } },
        "provider.model" to { d, c, a -> ProviderGate(c, a) { r -> ModelRow(d, c, r) } },
        "provider.edits" to
            { d, c, a ->
                ProviderGate(c, a, show = { it.isOwnServer() }) { SwitchSettingRow(d, c, a) }
            },
        "provider.several" to
            { d, c, a ->
                ProviderGate(c, a, show = { it.isOwnServer() }) { SwitchSettingRow(d, c, a) }
            },
        "provider.monthly_cap" to { d, c, a -> ProviderGate(c, a) { r -> CapRow(d, c, r) } },
        "provider.enabled" to
            { d, c, a ->
                ProviderGate(c, a) { r ->
                    SettingRow(
                        d.label,
                        role = androidx.compose.ui.semantics.Role.Switch,
                        onClick = { c.saveProvider(r.toDraft().copy(enabled = !r.enabled)) },
                        trailing = {
                            LumaSwitch(
                                r.enabled,
                                { c.saveProvider(r.toDraft().copy(enabled = it)) },
                            )
                        },
                    )
                }
            },
        "provider.remove" to
            { d, c, a ->
                ProviderGate(c, a) { r ->
                    SettingRow(
                        d.label,
                        danger = true,
                        onClick = {
                            c.confirm(
                                title = "Remove ${r.name}?",
                                body =
                                    "Gallery deletes its key from this phone. Previews already made stay.",
                                confirmLabel = "Remove provider",
                            ) {
                                c.scope.launch {
                                    c.env.wardrobe.removeProvider(r.id)
                                    c.env.store.resetProvider(r.id)
                                    c.back()
                                    c.message("${r.name} removed")
                                }
                            }
                        },
                    )
                }
            },
    )

private fun SettingsController.saveProvider(draft: ProviderDraft) {
    scope.launch { env.wardrobe.saveProvider(draft) }
}

/** Status dot and line under the title; also handles "that provider was removed". */
internal val providerBody: PageBody = { _, c, arg ->
    val row by providerState(c, arg)
    val r = row
    if (r == null) {
        LaunchedEffect(arg) {
            if (!c.back()) c.replaceWithPath("gen")
            c.message("That provider was removed.")
        }
    } else {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(r.status)
            Spacer(Modifier.width(8.dp))
            LumaText(
                r.statusText,
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
        }
    }
}

@Composable
private fun AddressRow(d: SettingDescriptor, c: SettingsController, r: ProviderRow) {
    val editable = !r.isPreset()
    SettingRow(
        d.label,
        staticSubtitle = r.address,
        role = if (editable) androidx.compose.ui.semantics.Role.Button else null,
        onClick =
            if (editable) {
                {
                    c.textSheet("Address", r.address, "Address") { v ->
                        val cls = NetworkPolicy.classify(v)
                        val err = NetworkPolicy.error(cls)
                        if (err != null || cls == AddressClass.Empty)
                            c.message(err ?: "Enter an address")
                        else c.saveProvider(r.toDraft().copy(address = v))
                    }
                }
            } else null,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LumaIcon(
                    LumaIcons.Lock,
                    null,
                    size = 18.dp,
                    tint = LumaTheme.colors.contentSecondary,
                )
                Spacer(Modifier.width(4.dp))
                LumaText(
                    if (r.encrypted) "Encrypted" else "Not encrypted",
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
        },
    )
}

@Composable
private fun ApiKeyRow(d: SettingDescriptor, c: SettingsController, r: ProviderRow) {
    val hint by
        remember(r.id) { c.env.secrets.hint(SecretIds.providerApiKey(r.id)) }.collectAsState(null)
    val open = { c.openKeySheet(r) }
    SettingRow(
        d.label,
        staticSubtitle = hint ?: "Not set",
        onClick = open,
        trailing = { LumaLinkButton(if (hint == null) "Add" else "Replace", open) },
        below =
            if (r.keyProblem != null) {
                {
                    LumaText(
                        r.keyProblem,
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.error,
                    )
                }
            } else null,
    )
}

private fun SettingsController.openKeySheet(r: ProviderRow) {
    showSheet("API key for ${r.name}") { dismiss ->
        var value by remember { mutableStateOf("") }
        var show by remember { mutableStateOf(false) }
        Column(
            Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SecretTextField(
                value,
                { value = it },
                "API key",
                show = show,
                onToggleShow = { show = !show },
                helper = "Stored encrypted on this phone. Never in backups or logs.",
                notchColor = LumaTheme.colors.surfaceOverlay,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LumaButton("Cancel", dismiss, style = LumaButtonStyle.Secondary)
                LumaButton(
                    "Save key",
                    {
                        val k = value.trim()
                        value = ""
                        dismiss()
                        scope.launch {
                            env.wardrobe.setApiKey(r.id, k)
                            message("Key saved. Test the connection to check it.")
                        }
                    },
                    enabled = value.isNotBlank(),
                )
            }
        }
    }
}

@Composable
private fun TestRow(d: SettingDescriptor, c: SettingsController, r: ProviderRow) {
    val check =
        remember(r.id) { CheckSequenceState(listOf("Reach", "Key", "Account", "Capability")) }
    SettingRow(
        d.label,
        staticSubtitle = (r.checkedLabel?.let { "$it. " } ?: "") + "Never generates an image.",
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
                    { c.scope.launch { c.probe(r.id, check, r.address) } },
                    style = LumaButtonStyle.Secondary,
                    loading = check.running,
                )
            }
        },
    )
}

@Composable
private fun ModelRow(d: SettingDescriptor, c: SettingsController, r: ProviderRow) {
    SettingRow(
        d.label,
        staticSubtitle = r.model ?: "The provider's recommendation",
        onClick = { c.openModelSheet(r) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
private fun SettingsController.openModelSheet(r: ProviderRow) {
    showSheet("Model") { dismiss ->
        val models by
            produceState<List<ModelOption>?>(null, r.id) { value = env.wardrobe.models(r.id) }
        var edits by remember { mutableStateOf(false) }
        var several by remember { mutableStateOf(false) }
        var cheapest by remember { mutableStateOf(false) }
        val list = models
        Column(
            Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LumaFilterChip("Edits images", edits, { edits = it })
                LumaFilterChip("Several images", several, { several = it })
                LumaFilterChip("Cheapest first", cheapest, { cheapest = it })
            }
            if (list == null) {
                LumaText(
                    "Loading models…",
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
            } else {
                val shown =
                    list
                        .filter { (!edits || it.editsImages) && (!several || it.severalImages) }
                        .let { l -> if (cheapest) l.sortedBy { it.price ?: "~" } else l }
                if (shown.isEmpty()) {
                    LumaText(
                        "No model matches.",
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                    )
                }
                shown.forEach { m ->
                    key(m.id) {
                        val enabled = !m.textOnly
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).lumaClickable(
                                enabled = enabled
                            ) {
                                saveProvider(r.toDraft().copy(model = m.id))
                                dismiss()
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                LumaText(
                                    m.name,
                                    style = LumaTheme.typography.controlRegular,
                                    color =
                                        if (enabled) LumaTheme.colors.content
                                        else LumaTheme.colors.contentSecondary,
                                )
                                val sub =
                                    if (m.textOnly) "Can't use your clothes, only words"
                                    else listOfNotNull(m.price, m.timeLabel).joinToString(" · ")
                                if (sub.isNotEmpty()) {
                                    LumaText(
                                        sub,
                                        style = LumaTheme.typography.body,
                                        color = LumaTheme.colors.contentSecondary,
                                    )
                                }
                            }
                            if (m.recommended) LumaLabelChip("Recommended for outfit previews")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CapRow(d: SettingDescriptor, c: SettingsController, r: ProviderRow) {
    val overall by c.observe(app.luma.core.preferences.SettingKeys.GenMonthlyCap).collectAsState()
    SettingRow(
        d.label,
        staticSubtitle =
            r.capCents?.let { SettingsCopy.money(it) }
                ?: "Uses your overall limit (${SettingsCopy.money(overall)})",
        onClick = {
            c.showSheet("Limit for ${r.name}") { dismiss ->
                MoneySheetContent(
                    initial = r.capCents,
                    presets = SpendPresets.MonthlyCap,
                    defaultCents = null,
                    step = 100,
                    allowNone = true,
                    startAt = SpendPresets.OfferedCap,
                    onSave = {
                        c.saveProvider(r.toDraft().copy(capCents = it))
                        dismiss()
                    },
                    onCancel = dismiss,
                )
            }
        },
    )
}

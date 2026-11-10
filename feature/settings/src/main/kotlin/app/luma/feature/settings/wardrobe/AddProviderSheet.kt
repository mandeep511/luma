package app.luma.feature.settings.wardrobe

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.luma.core.model.ApiFormat
import app.luma.core.preferences.ProviderKeys
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaCheckbox
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.ui.CheckSequence
import app.luma.feature.settings.ui.CheckSequenceState
import app.luma.feature.settings.ui.CheckStatus
import app.luma.feature.settings.ui.SecretTextField
import kotlinx.coroutines.launch

/** Formats shown as tabs, in order (docs section 2.5). OpenRouter is the default. */
val ProviderFormats = listOf(ApiFormat.OpenAiCompatible, ApiFormat.OpenRouter, ApiFormat.Gemini)

fun formatLabel(f: ApiFormat): String =
    when (f) {
        ApiFormat.OpenAiCompatible -> "OpenAI-compatible"
        ApiFormat.OpenRouter -> "OpenRouter"
        ApiFormat.Gemini -> "Gemini"
        ApiFormat.OnDevice -> "This phone"
    }

/** Schema note and link per format. */
class SchemaNote(val text: String, val linkLabel: String, val url: String)

fun schemaNote(f: ApiFormat): SchemaNote =
    when (f) {
        ApiFormat.OpenAiCompatible ->
            SchemaNote(
                "Your server should accept POST /images/generations and POST /images/edits " +
                    "(multipart image[]) and return b64_json.",
                "OpenAI Images guide",
                "https://platform.openai.com/docs/guides/image-generation",
            )
        ApiFormat.OpenRouter ->
            SchemaNote(
                "Uses the OpenRouter Images API. Gallery checks which inputs each model accepts " +
                    "before sending anything.",
                "OpenRouter image docs",
                "https://openrouter.ai/docs/features/multimodal/image-generation",
            )
        else ->
            SchemaNote(
                "Uses Gemini's generateContent with images sent inline. Up to 14 references, " +
                    "depending on the model.",
                "Gemini image generation",
                "https://ai.google.dev/gemini-api/docs/image-generation",
            )
    }

internal fun presetAddress(f: ApiFormat): String =
    when (f) {
        ApiFormat.OpenAiCompatible -> "https://api.openai.com/v1"
        ApiFormat.OpenRouter -> "https://openrouter.ai/api/v1"
        else -> "https://generativelanguage.googleapis.com"
    }

private fun presetName(f: ApiFormat): String =
    when (f) {
        ApiFormat.OpenAiCompatible -> "OpenAI"
        ApiFormat.OpenRouter -> "OpenRouter"
        else -> "Gemini"
    }

/** Everything the sheet edits, one field per state so typing recomposes only that field. */
@Stable
class AddProviderState {
    var format by mutableStateOf(ApiFormat.OpenRouter)

    /** OpenAI-compatible only: "My own server" instead of OpenAI itself. */
    var own by mutableStateOf(false)
    var name by mutableStateOf("")
    var address by mutableStateOf("")
    var key by mutableStateOf("")
    var showKey by mutableStateOf(false)
    var edits by mutableStateOf(false)
    var several by mutableStateOf(false)
    var lanConfirmed by mutableStateOf(false)
    var added = false
    var draftId: String? = null

    val check = CheckSequenceState(listOf("Reach", "Key", "Account", "Capability"))

    val isPreset: Boolean
        get() = format != ApiFormat.OpenAiCompatible || !own

    val effectiveAddress: String
        get() = if (isPreset) presetAddress(format) else address.trim()

    val effectiveName: String
        get() = if (isPreset) presetName(format) else name.trim()

    val addressClass: AddressClass
        get() = NetworkPolicy.classify(effectiveAddress)

    /** Test needs a valid address, the one-time LAN confirmation, and a key unless optional. */
    val canTest: Boolean
        get() {
            val cls = addressClass
            val addressOk =
                cls == AddressClass.Https ||
                    cls == AddressClass.Localhost ||
                    (cls == AddressClass.Lan && lanConfirmed)
            val keyOk = key.isNotBlank() || NetworkPolicy.keyOptional(cls)
            val nameOk = isPreset || name.isNotBlank()
            return addressOk && keyOk && nameOk && !check.running
        }

    val canAdd: Boolean
        get() = check.passed == true && !check.running

    fun invalidate() {
        if (!check.running) check.reset()
    }

    fun draft(enabled: Boolean) =
        ProviderDraft(draftId, effectiveName, format, effectiveAddress, enabled = enabled)
}

/** Runs "Test connection": saves a disabled draft, stores the key, then probes. */
fun SettingsController.runProviderTest(st: AddProviderState) {
    scope.launch {
        val w = env.wardrobe
        st.check.reset()
        st.check.running = true
        val id = w.saveProvider(st.draft(enabled = false))
        st.draftId = id
        persistFlags(id, st)
        if (st.key.isNotBlank()) w.setApiKey(id, st.key)
        probe(id, st.check, st.effectiveAddress)
    }
}

/**
 * Probes provider [id] and fills [check] in place: step 1 reads "Reaching host…" while the probe
 * runs, then every step takes its result (rows are created once and only their fields change).
 */
suspend fun SettingsController.probe(id: String, check: CheckSequenceState, address: String) {
    val w = env.wardrobe
    check.reset()
    check.running = true
    check.steps[0].status = CheckStatus.Running
    check.steps[0].text = "Reaching ${NetworkPolicy.hostOf(address)}…"
    val report = w.test(id)
    report.steps.forEachIndexed { i, r ->
        val step = check.steps[i]
        if (r.status == CheckStatus.Pending) {
            step.status = CheckStatus.Pending
            return@forEachIndexed
        }
        step.status = r.status
        step.text = r.text
        step.detail = r.detail
        step.actionLabel = r.actionLabel
        step.onAction = r.actionUrl?.let { url -> { w.openUrl(url) } }
    }
    check.running = false
    check.passed = report.passed
}

/**
 * Per-provider switches the generation service reads from settings (not part of ProviderConfig).
 */
suspend fun SettingsController.persistFlags(id: String, st: AddProviderState) {
    env.store.set(ProviderKeys.of(id, SettingKeys.ProviderEdits), st.edits)
    env.store.set(ProviderKeys.of(id, SettingKeys.ProviderSeveral), st.several)
    env.store.set(
        ProviderKeys.of(id, SettingKeys.ProviderCleartextOk),
        st.addressClass == AddressClass.Lan && st.lanConfirmed,
    )
}

/**
 * Opens the Add provider sheet. A draft made by Test is removed again if the sheet is dismissed.
 */
fun SettingsController.openAddProvider() {
    val st = AddProviderState()
    showSheet("Add provider") { _ ->
        AddProviderContent(st, this@openAddProvider)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddProviderContent(st: AddProviderState, c: SettingsController) {
    DisposableEffect(Unit) {
        onDispose {
            val id = st.draftId
            if (!st.added && id != null) c.scope.launch { c.env.wardrobe.removeProvider(id) }
        }
    }
    val colors = LumaTheme.colors
    Column(
        Modifier.heightIn(max = 560.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LumaSegmentedControl(
            labels = ProviderFormats.map(::formatLabel),
            selectedIndex = ProviderFormats.indexOf(st.format),
            onSelect = {
                st.format = ProviderFormats[it]
                st.invalidate()
            },
            modifier = Modifier.fillMaxWidth(),
        )
        val note = schemaNote(st.format)
        Column(
            Modifier.fillMaxWidth()
                .background(
                    colors.accentContainer,
                    androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                )
                .padding(12.dp)
        ) {
            LumaText(note.text, style = LumaTheme.typography.body, color = colors.content)
            LumaLinkButton(note.linkLabel + " ↗", { c.env.wardrobe.openUrl(note.url) })
        }
        if (st.format == ApiFormat.OpenAiCompatible) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LumaFilterChip(
                    "OpenAI",
                    !st.own,
                    {
                        st.own = false
                        st.invalidate()
                    },
                )
                LumaFilterChip(
                    "My own server",
                    st.own,
                    {
                        st.own = true
                        st.invalidate()
                    },
                )
            }
        }
        if (!st.isPreset) {
            LumaTextField(
                st.name,
                {
                    st.name = it
                    st.invalidate()
                },
                "Name",
                Modifier.fillMaxWidth(),
                notchColor = colors.surfaceOverlay,
            )
        }
        val cls = st.addressClass
        LumaTextField(
            value = st.effectiveAddress,
            onValueChange = {
                st.address = it
                st.invalidate()
            },
            label = "Address",
            modifier = Modifier.fillMaxWidth(),
            enabled = !st.isPreset,
            helper = NetworkPolicy.help(cls),
            error = if (st.isPreset) null else NetworkPolicy.error(cls),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            notchColor = colors.surfaceOverlay,
        )
        if (cls == AddressClass.Lan) LanConfirmation(st)
        SecretTextField(
            value = st.key,
            onValueChange = {
                st.key = it
                st.invalidate()
            },
            label = if (NetworkPolicy.keyOptional(cls)) "API key (optional)" else "API key",
            show = st.showKey,
            onToggleShow = { st.showKey = !st.showKey },
            helper = "Stored encrypted on this phone. Never in backups or logs.",
            modifier = Modifier.fillMaxWidth(),
            notchColor = colors.surfaceOverlay,
        )
        if (!st.isPreset) {
            CheckLine("Server edits images", st.edits) { st.edits = it }
            CheckLine("Accepts several images · Outfits need it", st.several) { st.several = it }
        }
        CheckSequence(st.check)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LumaButton(
                testLabel(st),
                { c.runProviderTest(st) },
                style = LumaButtonStyle.Secondary,
                enabled = st.canTest,
                loading = st.check.running,
            )
            LumaButton(
                "Add provider",
                {
                    c.scope.launch {
                        val id = c.env.wardrobe.saveProvider(st.draft(enabled = true))
                        st.draftId = id
                        c.persistFlags(id, st)
                        st.added = true
                        c.dismissSheet()
                        c.offerSpendLimitOnce()
                    }
                },
                enabled = st.canAdd,
            )
        }
    }
}

private fun testLabel(st: AddProviderState): String =
    when (st.check.passed) {
        null -> "Test connection"
        true -> "Test again"
        false -> "Try again"
    }

@Composable
private fun CheckLine(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LumaCheckbox(checked, onChange)
        LumaText(label, style = LumaTheme.typography.controlRegular)
    }
}

@Composable
private fun LanConfirmation(st: AddProviderState) {
    val colors = LumaTheme.colors
    Column(
        Modifier.fillMaxWidth()
            .background(
                colors.accentContainer,
                androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            )
            .padding(12.dp)
    ) {
        LumaText(
            "This is a server on your network. It isn't encrypted, so anyone on the same Wi-Fi " +
                "could see what's sent. Gallery asks once.",
            style = LumaTheme.typography.body,
            color = colors.content,
        )
        CheckLine("It's mine. Use it without encryption.", st.lanConfirmed) {
            st.lanConfirmed = it
            st.invalidate()
        }
    }
}

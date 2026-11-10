package app.luma.feature.settings.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.IndexingFacts
import app.luma.feature.settings.PageBody
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.SettingsCopy
import app.luma.feature.settings.ui.CommandRow
import app.luma.feature.settings.ui.CustomRow
import app.luma.feature.settings.ui.SettingRow
import app.luma.feature.settings.ui.changedState
import app.luma.feature.settings.ui.state
import app.luma.feature.settings.ui.subtitleState
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Custom rows for the AI & search pages, by registry id. */
internal val aiRows: Map<String, CustomRow> =
    mapOf<String, CustomRow>(
        "ai.status" to { _, c, _ -> ReadinessHeader(c) },
        "ai.battery_floor" to { d, c, _ -> BatteryThresholdRow(d.label, c) },
        "ai.finish_now" to { d, c, a -> FinishNowRow(d, c, a) },
        "ai.this_is_me" to { d, c, a -> ThisIsMeRow(d, c, a) },
        "ai.hidden_people" to
            { d, c, a ->
                CommandRow(d, c, a, onClick = { c.env.ai.openHiddenPeople() }, chevron = true)
            },
        "ai.delete_faces" to { d, c, a -> DeleteFacesRow(d, c, a) },
        "ai.models_list" to { _, c, _ -> ModelsList(c) },
    )

/** Custom page bodies, by page id. */
internal val aiPageBodies: Map<String, PageBody> = emptyMap()

// ---- Readiness header -------------------------------------------------------------------------

/**
 * `LumaReadinessHeader`: 56dp ring plus a state sentence. The ring reads progress in draw only; the
 * three text leaves read the sampled facts themselves, so nothing above them recomposes.
 */
@OptIn(FlowPreview::class)
private fun sampledIndexing(c: SettingsController, periodMillis: Long): StateFlow<IndexingFacts> =
    c.env.facts.indexing
        .sample(periodMillis)
        .distinctUntilChanged()
        .stateIn(c.scope, SharingStarted.WhileSubscribed(), c.env.facts.indexing.value)

@Composable
private fun ReadinessHeader(c: SettingsController) {
    val facts = remember(c) { sampledIndexing(c, 250) }.collectAsStateWithLifecycle()
    val enabled = c.state(SettingKeys.AiUnderstandEnabled)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaProgressRing(
            progress = {
                val f = facts.value
                if (!enabled.value || f.total <= 0) 0f else f.done.toFloat() / f.total
            },
            size = 56.dp,
            strokeWidth = 4.dp,
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
            ReadyTitle(enabled)
            DoneCount(enabled, facts)
            StateLine(enabled, facts)
        }
    }
}

@Composable
private fun ReadyTitle(enabled: State<Boolean>) {
    LumaText(
        if (enabled.value) "Search is ready" else "Photo understanding is off",
        style = LumaTheme.typography.section,
    )
}

@Composable
private fun DoneCount(enabled: State<Boolean>, facts: State<IndexingFacts>) {
    if (!enabled.value) return
    val f = facts.value
    LumaText(
        "${SettingsCopy.count(f.done)} of ${SettingsCopy.count(f.total)} photos understood",
        style = LumaTheme.typography.bodyNumeric,
        color = LumaTheme.colors.contentSecondary,
    )
}

@Composable
private fun StateLine(enabled: State<Boolean>, facts: State<IndexingFacts>) {
    if (!enabled.value) return
    val f = facts.value
    val text =
        when {
            f.left == 0 -> "Every photo is understood"
            f.waitingForCharger -> "${SettingsCopy.count(f.left)} left · waiting for a charger"
            else -> "${SettingsCopy.count(f.left)} left · working when you're not using Gallery"
        }
    LumaText(
        text,
        style = LumaTheme.typography.bodyNumeric,
        color = LumaTheme.colors.contentSecondary,
    )
}

// ---- Battery ----------------------------------------------------------------------------------

@OptIn(FlowPreview::class)
@Composable
private fun BatteryThresholdRow(label: String, c: SettingsController) {
    val floor by c.state(SettingKeys.AiBatteryFloor)
    val chargingOnly by c.state(SettingKeys.AiChargingOnly)
    // Sampled at 1 Hz and de-duplicated: the control recomposes on coarse changes only.
    val facts by remember(c) { sampledIndexing(c, 1_000) }.collectAsStateWithLifecycle()
    val state =
        remember(floor, chargingOnly, facts) {
            BatteryState(
                committed = floor,
                chargingOnly = chargingOnly,
                firstPassDone = facts.firstPassDone,
                batteryPercent = facts.batteryPercent,
                charging = facts.charging,
                photosLeft = facts.left,
                minutesLeft = facts.minutesLeft,
            )
        }
    BatteryThreshold(label, state, onCommit = { c.set(SettingKeys.AiBatteryFloor, it) })
}

@Composable
private fun FinishNowRow(
    d: app.luma.core.preferences.SettingDescriptor,
    c: SettingsController,
    arg: String?,
) {
    CommandRow(
        d,
        c,
        arg,
        onClick = {
            c.scope.launch {
                if (!c.env.ai.finishNow())
                    c.message("Finish now needs a charger. Plug in and try again.")
                else c.message("Finishing now. Progress shows in your notifications.")
            }
        },
        chevron = true,
    )
}

// ---- People -----------------------------------------------------------------------------------

@Composable
private fun ThisIsMeRow(
    d: app.luma.core.preferences.SettingDescriptor,
    c: SettingsController,
    arg: String?,
) {
    val changed = c.changedState(SettingKeys.AiThisIsMe, d)
    SettingRow(
        d.label,
        subtitle = c.subtitleState(d, arg),
        changed = changed,
        onClick = {
            val people = c.env.ai.people.value
            c.showSheet(d.label) { dismiss ->
                val current by c.state(SettingKeys.AiThisIsMe)
                PersonChoice("Not chosen", current == null) {
                    c.set(SettingKeys.AiThisIsMe, null)
                    dismiss()
                }
                people.forEach { p ->
                    key(p.id) {
                        PersonChoice(p.name, current == p.name) {
                            c.set(SettingKeys.AiThisIsMe, p.name)
                            dismiss()
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun PersonChoice(name: String, selected: Boolean, onPick: () -> Unit) {
    app.luma.designsystem.component.LumaListRow(
        title = name,
        onClick = onPick,
        trailing = {
            if (selected) {
                app.luma.designsystem.foundation.LumaIcon(
                    app.luma.designsystem.icons.LumaIcons.Check,
                    "Selected",
                    tint = LumaTheme.colors.accent,
                )
            }
        },
    )
}

@Composable
private fun DeleteFacesRow(
    d: app.luma.core.preferences.SettingDescriptor,
    c: SettingsController,
    arg: String?,
) {
    CommandRow(
        d,
        c,
        arg,
        onClick = {
            c.confirm(
                title = "Delete face data?",
                body =
                    "Face groups and names are removed from this phone. Your photos stay, and " +
                        "face grouping stays off until you turn it on again.",
                confirmLabel = "Delete face data",
            ) {
                c.scope.launch {
                    c.env.ai.deleteFaceData()
                    c.set(SettingKeys.AiFaces, false)
                    c.message("Face data deleted")
                }
            }
        },
    )
}

// ---- Models -----------------------------------------------------------------------------------

@Composable
private fun ModelsList(c: SettingsController) {
    val models by c.env.ai.models.collectAsState()
    Column {
        models.forEach { m ->
            key(m.id) {
                SettingRow(
                    m.name,
                    staticSubtitle = m.role,
                    role = null,
                    trailing = {
                        when (m.state) {
                            ModelState.Ready ->
                                LumaText(
                                    SettingsCopy.bytes(m.sizeBytes),
                                    style = LumaTheme.typography.bodyNumeric,
                                    color = LumaTheme.colors.contentSecondary,
                                )
                            ModelState.Downloading ->
                                app.luma.designsystem.component.LumaProgressRing(
                                    progress = { m.progress },
                                    size = 24.dp,
                                )
                            ModelState.NotDownloaded ->
                                LumaText(
                                    "Not downloaded",
                                    style = LumaTheme.typography.caption,
                                    color = LumaTheme.colors.contentSecondary,
                                )
                        }
                    },
                )
            }
        }
        if (models.any { it.state == ModelState.NotDownloaded }) {
            Spacer(Modifier.height(8.dp))
            LumaButton(
                "Download missing models",
                onClick = { c.env.ai.downloadMissingModels() },
                style = LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

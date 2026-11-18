package app.luma.feature.settings.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaLinkButton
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
import app.luma.feature.settings.ui.SettingsFootnote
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
                CommandRow(
                    d,
                    c,
                    a,
                    onClick = {
                        when (val r = c.env.ai.openHiddenPeople()) {
                            HiddenPeopleResult.Opened -> Unit
                            is HiddenPeopleResult.Unavailable -> c.message(r.reason)
                        }
                    },
                )
            },
        "ai.delete_faces" to { d, c, a -> DeleteFacesRow(d, c, a) },
        "ai.models_list" to { _, c, _ -> ModelsList(c) },
    )

/** Custom page bodies, by page id. */
internal val aiPageBodies: Map<String, PageBody> = emptyMap()

// ---- Truth leaves -----------------------------------------------------------------------------

/** Header title. Consent, a missing model and empty coverage are three different states. */
fun readinessTitle(enabled: Boolean, f: IndexingFacts): String =
    when {
        !enabled -> "Photo understanding is off"
        !f.searchModelOnDisk -> "Search model isn't on this phone"
        !f.hasCoverage -> "Nothing searchable yet"
        else -> "Search is ready"
    }

/** "12,000 of 48,522 photos searchable"; null when there is no coverage to count. */
fun readinessCount(f: IndexingFacts): String? =
    if (!f.hasCoverage) null
    else "${SettingsCopy.count(f.done)} of ${SettingsCopy.count(f.total)} photos searchable"

/** The third line: what is happening, or the specific reason it is not. */
fun readinessStateLine(
    f: IndexingFacts,
    chargingOnly: Boolean = false,
    batteryFloor: Int = 50,
): String? =
    when {
        !f.searchModelOnDisk -> "It downloads on Wi-Fi, or when you allow mobile data."
        !f.hasCoverage ->
            "Understanding ${SettingsCopy.progressClause(f, chargingOnly, batteryFloor)}."
        f.left == 0 -> "Every photo is searchable"
        else ->
            "${SettingsCopy.count(f.left)} left · " +
                SettingsCopy.progressClause(f, chargingOnly, batteryFloor)
    }

/** 0..1 ring progress; zero until there is a model and real Visual coverage. */
fun readinessProgress(enabled: Boolean, f: IndexingFacts): Float =
    if (!enabled || !f.searchModelOnDisk || !f.hasCoverage) 0f
    else (f.done.toFloat() / f.total).coerceIn(0f, 1f)

// ---- Readiness header -------------------------------------------------------------------------

/**
 * `LumaReadinessHeader`: 56dp ring plus a state sentence. The ring reads progress in draw only; the
 * three text leaves read the sampled facts themselves, so nothing above them recomposes. The link
 * makes model management reachable from the exact card that reports a missing model.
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
    val chargingOnly by c.state(SettingKeys.AiChargingOnly)
    val batteryFloor by c.state(SettingKeys.AiBatteryFloor)
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        LumaProgressRing(
            progress = { readinessProgress(enabled.value, facts.value) },
            size = 56.dp,
            strokeWidth = 4.dp,
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
            ReadyTitle(enabled, facts)
            DoneCount(enabled, facts)
            StateLine(enabled, facts, chargingOnly, batteryFloor)
            LumaLinkButton(
                "Models on this phone",
                onClick = { c.open("ai.models") },
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun ReadyTitle(enabled: State<Boolean>, facts: State<IndexingFacts>) {
    LumaText(
        readinessTitle(enabled.value, facts.value),
        style = LumaTheme.typography.section,
    )
}

@Composable
private fun DoneCount(enabled: State<Boolean>, facts: State<IndexingFacts>) {
    if (!enabled.value) return
    val text = readinessCount(facts.value) ?: return
    LumaText(
        text,
        style = LumaTheme.typography.bodyNumeric,
        color = LumaTheme.colors.contentSecondary,
    )
}

@Composable
private fun StateLine(
    enabled: State<Boolean>,
    facts: State<IndexingFacts>,
    chargingOnly: Boolean,
    batteryFloor: Int,
) {
    if (!enabled.value) return
    val text = readinessStateLine(facts.value, chargingOnly, batteryFloor) ?: return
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
    val understanding by c.state(SettingKeys.AiUnderstandEnabled)
    // Sampled at 1 Hz and de-duplicated: the control recomposes on coarse changes only.
    val facts by remember(c) { sampledIndexing(c, 1_000) }.collectAsStateWithLifecycle()
    val state =
        remember(floor, chargingOnly, understanding, facts) {
            BatteryState(
                committed = floor,
                chargingOnly = chargingOnly,
                firstPassDone = facts.firstPassDone,
                batteryPercent = facts.batteryPercent,
                charging = facts.charging,
                photosLeft = facts.left,
                minutesLeft = facts.minutesLeft,
                hasCoverage = facts.hasCoverage,
                enabled = understanding,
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
    val context = LocalContext.current
    val askNotifications = rememberNotificationPermission()
    CommandRow(
        d,
        c,
        arg,
        onClick = {
            // Ask only after the work actually starts: a charger/consent refusal must not show a
            // notification dialog for an action that cannot run. Declining still starts the work;
            // only the away-from-app progress indicator is unavailable.
            c.scope.launch {
                when (val r = c.env.ai.finishNow()) {
                    FinishNowResult.Started ->
                        askNotifications { allowed ->
                            if (allowed) c.message("Finishing now. Keep the phone plugged in.")
                            else
                                c.message(
                                    "Finishing now. Notifications are off, so progress shows only " +
                                        "while Gallery is open. The work keeps going either way.",
                                    actionLabel = "Settings",
                                    onAction = { openAppNotificationSettings(context) },
                                )
                        }
                    FinishNowResult.NeedsCharger ->
                        c.message("Finish now needs the charger. Plug in, then try again.")
                    FinishNowResult.ConsentOff -> c.message("Turn on Understand my photos first.")
                    is FinishNowResult.Failed ->
                        c.message(
                            "Couldn't start finishing now." + (r.reason?.let { " $it" } ?: "")
                        )
                }
            }
        },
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
    // Identity is the person id, from the same People directory that draws the "You" badge.
    val me by c.env.ai.me.collectAsStateWithLifecycle()
    SettingRow(
        d.label,
        subtitle = c.subtitleState(d, arg),
        changed = changed,
        onClick = {
            val people = c.env.ai.people.value
            c.showSheet(d.label) { dismiss ->
                val current = me?.id
                PersonChoice("Not chosen", current == null) {
                    c.set(SettingKeys.AiThisIsMe, null)
                    c.scope.launch { c.env.ai.setMe(null) }
                    dismiss()
                }
                if (people.isEmpty()) {
                    SettingsFootnote(
                        "No people yet. Turn on face grouping to group people you know.",
                        Modifier.padding(horizontal = 16.dp),
                    )
                }
                people.forEach { p ->
                    key(p.id) {
                        PersonChoice(p.name, current == p.id) {
                            c.set(SettingKeys.AiThisIsMe, p.id)
                            c.scope.launch { c.env.ai.setMe(p.id) }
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
                    when (val r = c.env.ai.deleteFaceData()) {
                        DeleteFaceDataResult.Deleted -> {
                            c.set(SettingKeys.AiFaces, false)
                            c.message("Face data deleted")
                        }
                        is DeleteFaceDataResult.Failed ->
                            c.message(
                                "Couldn't delete face data." +
                                    (r.reason?.let { " $it" } ?: " Your photos are unchanged.")
                            )
                    }
                }
            }
        },
    )
}

// ---- Models -----------------------------------------------------------------------------------

@OptIn(FlowPreview::class)
private fun sampledModels(c: SettingsController) =
    c.env.ai.models.sample(250).distinctUntilChanged()

@Composable
private fun ModelsList(c: SettingsController) {
    val models by
        remember(c) { sampledModels(c) }.collectAsStateWithLifecycle(c.env.ai.models.value)
    Column {
        val rows = models
        if (rows == null) {
            // Nothing until the disk probe answers: a zero or "not downloaded" here would be a lie.
            SettingsFootnote(
                "Checking which models are on this phone",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        } else {
            rows.forEach { m ->
                key(m.id) {
                    ModelItem(m, c)
                }
            }
        }
        SettingsFootnote(
            "Downloads use Wi-Fi unless you allow mobile data. Search downloads its own pack " +
                "when understanding is on.",
            Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun ModelItem(m: ModelRow, c: SettingsController) {
    val detail = m.detail
    SettingRow(
        m.name,
        staticSubtitle = m.role,
        role = null,
        trailing = { ModelTrailing(m) },
        below = {
            Column {
                if (detail != null) {
                    SettingsFootnote(detail, error = m.state == ModelState.Failed)
                }
                SettingsFootnote(modelBytesLine(m))
                // The one condition the user can fix in place gets the fix, right here: the
                // storage page, opened over Settings without losing the Models stack.
                if (m.state == ModelState.WaitingSpace) {
                    LumaLinkButton(
                        "Free up space",
                        onClick = { c.open("storage") },
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (m.actions.isNotEmpty()) ModelActionRow(m, c)
            }
        },
    )
}

@Composable
private fun ModelActionRow(m: ModelRow, c: SettingsController) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        m.actions.forEach { action ->
            key(action) {
                LumaButton(
                    actionLabel(action),
                    onClick = { requestAction(m, action, c) },
                    style = LumaButtonStyle.Text,
                    size = LumaButtonSize.Compact,
                )
            }
        }
    }
}

private fun requestAction(m: ModelRow, action: ModelAction, c: SettingsController) {
    when (action) {
        ModelAction.Remove ->
            c.confirm(
                title = "Remove ${m.name}?",
                body =
                    "Its files are deleted from this phone. Features that need it pause until it " +
                        "is downloaded again.",
                confirmLabel = "Remove",
            ) {
                runAction(m, action, c)
            }
        ModelAction.Reinstall ->
            c.confirm(
                title = "Reinstall ${m.name}?",
                body =
                    "The current files are deleted, then downloaded again. " +
                        "This also clears a damaged copy.",
                confirmLabel = "Reinstall",
            ) {
                runAction(m, action, c)
            }
        else -> runAction(m, action, c)
    }
}

private fun runAction(m: ModelRow, action: ModelAction, c: SettingsController) {
    c.scope.launch {
        val result = c.env.ai.modelAction(m.id, action)
        c.message(actionMessage(m, action, result))
    }
}

@Composable
private fun ModelTrailing(m: ModelRow) {
    val secondary = LumaTheme.colors.contentSecondary
    when (m.state) {
        ModelState.Downloading ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                LumaProgressRing(progress = { m.progress }, size = 24.dp)
                Spacer(Modifier.width(8.dp))
                LumaText(
                    "${(m.progress * 100).toInt()}%",
                    style = LumaTheme.typography.bodyNumeric,
                    color = secondary,
                )
            }
        ModelState.Verifying ->
            LumaText(
                "Checking…",
                style = LumaTheme.typography.caption,
                color = secondary,
            )
        ModelState.Failed ->
            LumaText("Failed", style = LumaTheme.typography.caption, color = LumaTheme.colors.error)
        ModelState.WaitingSpace ->
            LumaText(
                "Waiting for space",
                style = LumaTheme.typography.caption,
                color = secondary,
            )
        else ->
            LumaText(
                when (m.state) {
                    ModelState.Downloaded -> "On this phone"
                    ModelState.Loaded -> "In memory"
                    ModelState.Queued -> "Queued"
                    ModelState.Retrying -> "Trying again"
                    ModelState.UpdateAvailable -> "Update ready"
                    ModelState.Unavailable -> "Unavailable"
                    else -> "Not downloaded"
                },
                style = LumaTheme.typography.caption,
                color = secondary,
            )
    }
}

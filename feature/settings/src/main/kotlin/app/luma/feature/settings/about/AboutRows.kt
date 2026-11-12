package app.luma.feature.settings.about

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.core.preferences.InternalKeys
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.PageBody
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.confirmResetAll
import app.luma.feature.settings.ui.CommandRow
import app.luma.feature.settings.ui.CustomRow
import app.luma.feature.settings.ui.LinkSettingRow
import app.luma.feature.settings.ui.SettingRow

/** Custom rows for About and Labs, by registry id. */
internal val aboutRows: Map<String, CustomRow> =
    mapOf<String, CustomRow>(
        "about.version" to { d, c, _ -> VersionRow(d.label, c) },
        "about.labs" to
            { d, c, _ ->
                val on by c.labsEnabled.collectAsState()
                if (on) LinkSettingRow(d, c)
            },
        "about.reset_all" to
            { d, c, a ->
                CommandRow(
                    d,
                    c,
                    a,
                    subtitleOverride = "Photos, folders, people, providers and your reference stay",
                    onClick = {
                        val n = c.env.store.changed.value.size
                        if (n == 0) c.message("Everything is how Gallery set it up.")
                        else confirmResetAll(c, n)
                    },
                )
            },
        "labs.diagnostics" to
            { d, c, a ->
                CommandRow(
                    d,
                    c,
                    a,
                    onClick = { c.env.about.openDiagnostics() },
                    enabled = false,
                    subtitleOverride = "Not available yet",
                )
            },
        "labs.hide" to
            { d, c, a ->
                CommandRow(
                    d,
                    c,
                    a,
                    onClick = {
                        c.set(InternalKeys.LabsEnabled, false)
                        c.back()
                        c.message("Labs hidden")
                    },
                )
            },
    )

/** Custom page bodies, by page id. */
internal val aboutPageBodies: Map<String, PageBody> =
    mapOf("about.licenses" to { _, c, _ -> LicensesBody(c) })

/** Seven quick taps open Labs; taps 3 to 6 count down, the seventh says where it went. */
@Composable
private fun VersionRow(label: String, c: SettingsController) {
    val counter = remember { TapCounter() }
    SettingRow(
        label,
        staticSubtitle = c.env.about.buildLabel,
        onClick = {
            val remaining = counter.tap(System.currentTimeMillis())
            when {
                remaining == 0 ->
                    if (c.labsEnabled.value) c.message("Labs is already on. You'll find it below.")
                    else {
                        c.set(InternalKeys.LabsEnabled, true)
                        c.message("Labs is on. You'll find it below.")
                    }
                remaining <= 4 && !c.labsEnabled.value ->
                    c.message("$remaining more tap${if (remaining == 1) "" else "s"} to open Labs")
            }
        },
    )
}

@Composable
private fun LicensesBody(c: SettingsController) {
    Column(Modifier.padding(bottom = 8.dp)) {
        c.env.about.licenses.forEach { l ->
            key(l.name) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    LumaText(l.name, style = LumaTheme.typography.controlRegular)
                    LumaText(
                        listOfNotNull(l.license, l.note).joinToString(" · "),
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                    )
                }
            }
        }
    }
}

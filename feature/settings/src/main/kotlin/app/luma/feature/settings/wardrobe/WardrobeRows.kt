package app.luma.feature.settings.wardrobe

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSwitch
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.PageBody
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.ui.CommandRow
import app.luma.feature.settings.ui.CustomRow
import app.luma.feature.settings.ui.SettingRow
import app.luma.feature.settings.ui.SwitchSettingRow
import app.luma.feature.settings.ui.changedState
import app.luma.feature.settings.ui.state
import kotlinx.coroutines.flow.map

/** Custom rows for the Wardrobe pages, by registry id. */
internal val wardrobeRows: Map<String, CustomRow> =
    mapOf<String, CustomRow>(
        "gen.where" to { _, c, _ -> RouteSummary(c) },
        "gen.prefer_remote" to { d, c, a -> PreferRemoteRow(d, c, a) },
        "gen.providers" to { _, c, _ -> ProviderListBlock(c) },
        "gen.add_provider" to { d, c, _ ->
            SettingRow(d.label, leadingIcon = LumaIcons.Plus, onClick = { c.openAddProvider() })
        },
        "gen.spend" to { _, c, _ -> SpendBlock(c) },
        "gen.disclosure" to { d, c, a ->
            CommandRow(d, c, a, onClick = { c.openDisclosureSheet() }, chevron = true)
        },
        "gen.activity_list" to { _, c, _ -> ActivityList(c) },
        "wardrobe.person" to { d, c, a -> WhoseWardrobeRow(d, c) },
    ) + providerRows + referenceRows

/** Custom page bodies, by page id. */
internal val wardrobePageBodies: Map<String, PageBody> =
    mapOf("gen" to { _, c, _ -> GenOffNote(c) }, "provider" to providerBody)

/** "gen" collapses to its master switch when AI previews are off. */
@Composable
fun wardrobePageCollapsed(pageId: String, c: SettingsController): Boolean =
    when (pageId) {
        "gen" -> !c.state(SettingKeys.GenEnabled).value
        "reference" -> !hasReference(c.env.wardrobe.references.collectAsState().value)
        else -> false
    }

@Composable
private fun GenOffNote(c: SettingsController) {
    val on by c.state(SettingKeys.GenEnabled)
    if (on) return
    LumaText(
        "AI previews are off. Collages, cutouts and the rest of Wardrobe still work. Your " +
            "providers and limits are kept.",
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        style = LumaTheme.typography.body,
        color = LumaTheme.colors.contentSecondary,
    )
}

@Composable
private fun PreferRemoteRow(d: SettingDescriptor, c: SettingsController, arg: String?) {
    if (c.env.wardrobe.onDeviceEligible) {
        SwitchSettingRow(d, c, arg)
    } else {
        SettingRow(
            d.label,
            staticSubtitle =
                "This phone can't make previews itself (needs 12 GB of memory), so online " +
                    "providers are used.",
            enabled = false,
            role = Role.Switch,
            trailing = { LumaSwitch(checked = true, onCheckedChange = null, enabled = false) },
        )
    }
}

@Composable
private fun ActivityList(c: SettingsController) {
    val rows by c.env.wardrobe.activity.collectAsState()
    Column {
        if (rows.isEmpty()) {
            SettingRow("", staticSubtitle = "No previews yet this month.", role = null)
        }
        rows.forEach { r ->
            key(r.id) {
                LumaListRow(
                    title = r.providerName + " · " + r.whenLabel,
                    supporting = r.what,
                    trailing = {
                        LumaText(
                            r.costLabel,
                            style = LumaTheme.typography.bodyNumeric,
                            color = LumaTheme.colors.contentSecondary,
                        )
                    },
                )
            }
        }
    }
}

private const val PHOTOS_ONLY = "photos"

@Composable
private fun WhoseWardrobeRow(d: SettingDescriptor, c: SettingsController) {
    val changed = c.changedState(SettingKeys.WardrobePerson, d)
    val subtitle =
        remember {
            c.observe(SettingKeys.WardrobePerson).map {
                when (it) {
                    null -> "Not set"
                    PHOTOS_ONLY -> "Chosen photos only"
                    else -> it
                }
            }
        }
            .collectAsState("Not set")
    SettingRow(
        d.label,
        subtitle = subtitle,
        changed = changed,
        onClick = {
            val people = c.env.ai.people.value
            c.showSheet(d.label) { dismiss ->
                val current = c.observe(SettingKeys.WardrobePerson).value
                people.forEach { p ->
                    key(p.id) {
                        PickRow(p.name, current == p.name) {
                            c.set(SettingKeys.WardrobePerson, p.name)
                            dismiss()
                        }
                    }
                }
                PickRow("Chosen photos only", current == PHOTOS_ONLY) {
                    c.set(SettingKeys.WardrobePerson, PHOTOS_ONLY)
                    dismiss()
                }
                PickRow("Not set", current == null) {
                    c.set(SettingKeys.WardrobePerson, null)
                    dismiss()
                }
            }
        },
    )
}

@Composable
private fun PickRow(title: String, selected: Boolean, onPick: () -> Unit) {
    LumaListRow(
        title = title,
        onClick = onPick,
        trailing = {
            if (selected) LumaIcon(LumaIcons.Check, "Selected", tint = LumaTheme.colors.accent)
        },
    )
}

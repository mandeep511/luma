package app.luma.feature.settings.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingKey
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaSnackbarResult
import app.luma.designsystem.icons.LumaIcons
import app.luma.feature.settings.SettingsController
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

/** Separates the display label from the stored id in a list entry: `label<RS>id`. */
const val ENTRY_SEPARATOR: Char = '\u001E'

/** Display label of a stored list entry (`library.connected_folders` and friends). */
fun entryLabel(entry: String): String = entry.substringBefore(ENTRY_SEPARATOR)

/** Builds a stored entry from its parts. */
fun entryOf(label: String, id: String): String = "$label$ENTRY_SEPARATOR$id"

/**
 * Removes [entry] from a list setting and offers Undo ("{label} removed · Undo"). Removal from
 * these lists is reversible, so there is no dialog.
 */
fun SettingsController.removeFromList(
    key: SettingKey<ImmutableList<String>>,
    entry: String,
    removedLabel: String = entryLabel(entry),
) {
    val before = observe(key).value
    scope.launch {
        env.store.set(key, before.filter { it != entry }.toImmutableList())
        val r = snackbar.show("$removedLabel removed", actionLabel = "Undo")
        if (r == LumaSnackbarResult.ActionPerformed) env.store.set(key, before)
    }
}

/**
 * A removable list stored in one list setting (`LumaRemovableRow`, docs section 4): one row per
 * entry with a 48dp remove button, or a single quiet line when empty. The list is one lazy item
 * (these lists stay short), and each entry row has a stable key.
 */
@Composable
fun EntryListRow(
    d: SettingDescriptor,
    c: SettingsController,
    setting: SettingKey<ImmutableList<String>>,
    emptyText: String,
    removeVerb: String = "Remove",
) {
    val entries by c.state(setting)
    Column {
        if (entries.isEmpty()) {
            SettingRow("", staticSubtitle = emptyText, role = null)
        } else {
            entries.forEach { entry ->
                key(entry) {
                    val label = entryLabel(entry)
                    SettingRow(
                        label,
                        role = null,
                        trailing = {
                            LumaIconButton(
                                LumaIcons.Close,
                                "$removeVerb $label",
                                { c.removeFromList(setting, entry) },
                            )
                        },
                    )
                }
            }
        }
    }
}

/** A tappable row that runs a command: [link] shows a trailing "Name ↗" button, else a chevron. */
@Composable
fun CommandRow(
    d: SettingDescriptor,
    c: SettingsController,
    arg: String?,
    onClick: () -> Unit,
    link: String? = null,
    chevron: Boolean = false,
    enabled: Boolean = true,
    subtitleOverride: String? = null,
) {
    SettingRow(
        d.label,
        subtitle =
            if (subtitleOverride == null && d.unavailable == null) c.subtitleState(d, arg) else null,
        staticSubtitle = subtitleOverride ?: d.unavailable ?: d.subtitle,
        enabled = enabled && d.unavailable == null,
        danger = d.type == app.luma.core.preferences.SettingType.Danger,
        onClick = onClick,
        trailing =
            when {
                link != null -> ({ LumaLinkButton("$link ↗", onClick) })
                chevron -> ({ SettingChevron() })
                else -> null
            },
    )
}

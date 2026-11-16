package app.luma.feature.settings.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.preferences.ProviderKeys
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingKey
import app.luma.core.preferences.SettingType
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.component.LumaSwitch
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.SettingsCopy
import kotlinx.coroutines.flow.map

/** Custom row content for one registry id (blocks, battery, providers...). */
typealias CustomRow =
    @Composable (d: SettingDescriptor, c: SettingsController, arg: String?) -> Unit

/** The stored key for [d] on this page; per-provider templates are completed with [arg]. */
@Suppress("UNCHECKED_CAST")
fun <T> SettingDescriptor.keyFor(arg: String?): SettingKey<T>? {
    val k = key as SettingKey<T>? ?: return null
    return if (perProvider && arg != null) ProviderKeys.of(arg, k) else k
}

/** Collects one key as Compose state (the row's only subscription). */
@Composable
fun <T> SettingsController.state(key: SettingKey<T>): State<T> =
    remember(key) { observe(key) }.collectAsStateWithLifecycle()

@Composable
fun SettingsController.changedState(key: SettingKey<*>?, d: SettingDescriptor): State<Boolean> {
    if (key == null || !d.countsAsChanged) return NoChange
    return remember(key) { env.store.isChanged(key) }.collectAsStateWithLifecycle()
}

/** Subtitle state: dynamic flow, else the current option label for sheet rows, else static. */
@Composable
fun SettingsController.subtitleState(d: SettingDescriptor, arg: String?): State<String?>? {
    if (d.dynamicSubtitle || d.id in SettingsCopy.liveIds) {
        val flow = remember(d.id) { SettingsCopy.dynamicSubtitle(d, this) } ?: return null
        return flow.collectAsState(null)
    }
    val key = d.keyFor<Any?>(arg)
    if (
        key != null &&
            d.subtitle == null &&
            d.type in setOf(SettingType.Choice, SettingType.Money, SettingType.Text)
    ) {
        return remember(key) { observe(key).map { SettingsCopy.valueLabel(d, key, it) } }
            .collectAsState(SettingsCopy.valueLabel(d, key, key.default))
    }
    return null
}

/** Long-press: reset sheet for counted settings (section 3.3). */
fun <T> SettingsController.resetSheet(d: SettingDescriptor, key: SettingKey<T>) {
    val def = SettingsCopy.valueLabel(d, key, key.default)
    showSheet(d.label) { dismiss ->
        val current by state(key)
        val changed = remember(key) { env.store.isChanged(key) }.collectAsStateWithLifecycle()
        ResetSheetContent(
            now = SettingsCopy.valueLabel(d, key, current),
            default = def,
            why = d.why,
            isDefault = !changed.value,
            onReset = {
                dismiss()
                resetWithUndo(key, d.label, def)
            },
        )
    }
}

/** Renders a standard row for any registry type; blocks without a custom row render nothing. */
@Composable
fun StandardSettingRow(d: SettingDescriptor, c: SettingsController, arg: String?) {
    when (d.type) {
        SettingType.Switch -> SwitchSettingRow(d, c, arg)
        SettingType.Segmented,
        SettingType.Grid -> SegmentedSettingRow(d, c, arg)
        SettingType.Choice,
        SettingType.Battery -> ChoiceSettingRow(d, c, arg)
        SettingType.Money,
        SettingType.Text,
        SettingType.Secret,
        SettingType.List -> ValueSettingRow(d, c, arg)
        SettingType.Link -> LinkSettingRow(d, c)
        SettingType.Action,
        SettingType.Danger -> ActionSettingRow(d, c, arg)
        SettingType.System ->
            SettingRow(
                d.label,
                subtitle = c.subtitleState(d, null),
                staticSubtitle = d.subtitle,
                onClick = { c.performAction(d) },
                trailing = {
                    LumaLinkButton((d.actionLabel ?: "Open") + " ↗", { c.performAction(d) })
                },
            )
        SettingType.Info ->
            // Info rows are facts too (free space, counts): the registry string is a mock, so the
            // live subtitle always wins and a not-yet-measured value shows nothing.
            SettingRow(
                d.label,
                subtitle = c.subtitleState(d, arg),
                staticSubtitle = d.subtitle,
                onClick = null,
                role = null,
            )
        SettingType.Block -> Unit
    }
}

@Composable
fun SwitchSettingRow(
    d: SettingDescriptor,
    c: SettingsController,
    arg: String?,
    enabled: Boolean = d.unavailable == null,
    subtitleOverride: String? = null,
) {
    val key = d.keyFor<Boolean>(arg) ?: return
    val checked = c.state(key)
    val changed = c.changedState(key, d)
    SettingRow(
        d.label,
        subtitle =
            if (subtitleOverride == null && d.unavailable == null) c.subtitleState(d, arg)
            else null,
        staticSubtitle = subtitleOverride ?: d.unavailable ?: d.subtitle,
        changed = changed,
        enabled = enabled,
        role = Role.Switch,
        onClick = { c.set(key, !checked.value) },
        onLongClick = if (d.countsAsChanged) ({ c.resetSheet(d, key) }) else null,
        trailing = {
            LumaSwitch(
                checked = checked.value,
                onCheckedChange = { c.set(key, it) },
                enabled = enabled,
            )
        },
    )
}

@Composable
fun SegmentedSettingRow(d: SettingDescriptor, c: SettingsController, arg: String?) {
    val key = d.keyFor<Any?>(arg) ?: return
    val value = c.state(key)
    val changed = c.changedState(key, d)
    val labels = remember(d.id) { d.options.map { it.label } }
    SettingRow(
        d.label,
        subtitle = c.subtitleState(d, arg),
        staticSubtitle = d.subtitle,
        changed = changed,
        onClick = null,
        onLongClick = if (d.countsAsChanged) ({ c.resetSheet(d, key) }) else null,
        below = {
            val index = d.options.indexOfFirst { it.token == key.encode(value.value) }
            LumaSegmentedControl(
                labels = labels,
                selectedIndex = index.coerceAtLeast(0),
                onSelect = { i -> c.set(key, key.decode(d.options[i].token)) },
                modifier = Modifier.fillMaxWidth(),
            )
        },
    )
}

@Composable
fun ChoiceSettingRow(d: SettingDescriptor, c: SettingsController, arg: String?) {
    val key = d.keyFor<Any?>(arg) ?: return
    val changed = c.changedState(key, d)
    SettingRow(
        d.label,
        subtitle = c.subtitleState(d, arg),
        staticSubtitle = d.subtitle,
        changed = changed,
        enabled = d.unavailable == null,
        onClick = { c.choiceSheet(d, key) },
        onLongClick = if (d.countsAsChanged) ({ c.resetSheet(d, key) }) else null,
    )
}

@Composable
fun ValueSettingRow(d: SettingDescriptor, c: SettingsController, arg: String?) {
    val key = d.keyFor<Any?>(arg)
    val changed = c.changedState(key, d)
    SettingRow(
        d.label,
        subtitle = c.subtitleState(d, arg),
        staticSubtitle = d.subtitle,
        changed = changed,
        onClick = { c.performAction(d) },
        onLongClick = if (key != null && d.countsAsChanged) ({ c.resetSheet(d, key) }) else null,
    )
}

@Composable
fun LinkSettingRow(d: SettingDescriptor, c: SettingsController) {
    val target = d.link ?: return
    val changed = remember(target) { c.pageChanged(target) }.collectAsState()
    SettingRow(
        d.label,
        subtitle = c.subtitleState(d, null),
        staticSubtitle = d.subtitle,
        changed = changed,
        onClick = { c.open(target, highlight = d.linkTarget) },
        trailing = { SettingChevron() },
    )
}

@Composable
fun ActionSettingRow(d: SettingDescriptor, c: SettingsController, arg: String? = null) {
    SettingRow(
        d.label,
        subtitle = c.subtitleState(d, arg),
        staticSubtitle = d.subtitle,
        danger = d.type == SettingType.Danger,
        onClick = {
            if (d.type == SettingType.Danger) {
                c.confirm(
                    title = d.label + "?",
                    body = d.subtitle,
                    confirmLabel = d.label,
                    onConfirm = { c.performAction(d) },
                )
            } else c.performAction(d)
        },
    )
}

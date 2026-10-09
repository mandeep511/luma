package app.luma.core.preferences

import kotlinx.collections.immutable.ImmutableList

/** Row/control type. Mirrors the `t` field of registry.js. */
enum class SettingType(val stored: Boolean) {
    Switch(true),
    Segmented(true),
    Choice(true),
    Money(true),
    Text(true),
    Secret(true),
    List(true),
    Battery(true),
    Grid(true),
    Link(false),
    Action(false),
    Danger(false),
    Info(false),
    Block(false),
    System(false),
}

/** One option of a segmented/choice/grid/battery/money setting. [token] is the stored token. */
class SettingOption(val token: String, val label: String, val description: String? = null)

/**
 * Everything the UI and search need about one registry entry. Deeply immutable.
 *
 * @property page id of the page that shows the row ([SettingsPage.id]).
 * @property anchor row id the setting lives inside when it is drawn by a block (for example
 *   `gen.ask_above` inside `gen.spend`); deep links scroll to the anchor.
 * @property dynamicSubtitle the subtitle depends on the value or app state and is produced by the
 *   feature (registry.js `sub` was a function); [subtitle] is then null.
 * @property countsAsChanged false for personal data and consent (§3.3), which are never "changed
 *   from default" and never reset.
 */
class SettingDescriptor(
    val id: String,
    val label: String,
    val type: SettingType,
    val page: String,
    val anchor: String?,
    val subtitle: String?,
    val dynamicSubtitle: Boolean,
    val options: ImmutableList<SettingOption>,
    val synonyms: ImmutableList<String>,
    val deepLinkedFrom: ImmutableList<String>,
    val why: String?,
    val link: String?,
    val linkTarget: String?,
    val unavailable: String?,
    val hidden: Boolean,
    val perProvider: Boolean,
    val countsAsChanged: Boolean,
    val actionLabel: String?,
    val key: SettingKey<*>?,
) {
    val stored: Boolean
        get() = type.stored

    fun option(token: String): SettingOption? = options.firstOrNull { it.token == token }

    override fun toString(): String = "SettingDescriptor($id)"
}

class SettingsSection(
    val title: String,
    val keys: ImmutableList<String>,
    val footnote: String? = null,
    /** "Fine-tuning": collapsed by default (`LumaMoreSection`). */
    val collapsible: Boolean = false,
)

class SettingsPage(
    val id: String,
    val title: String,
    val parent: String?,
    val icon: String?,
    val lead: String?,
    val sections: ImmutableList<SettingsSection>,
)

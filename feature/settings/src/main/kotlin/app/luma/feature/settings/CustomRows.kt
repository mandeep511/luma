package app.luma.feature.settings

import androidx.compose.runtime.Composable
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingsPage
import app.luma.feature.settings.about.aboutPageBodies
import app.luma.feature.settings.about.aboutRows
import app.luma.feature.settings.ai.aiPageBodies
import app.luma.feature.settings.ai.aiRows
import app.luma.feature.settings.appearance.appearanceRows
import app.luma.feature.settings.library.libraryPageBodies
import app.luma.feature.settings.library.libraryRows
import app.luma.feature.settings.privacy.privacyPageBodies
import app.luma.feature.settings.privacy.privacyRows
import app.luma.feature.settings.ui.CustomRow
import app.luma.feature.settings.ui.StandardSettingRow
import app.luma.feature.settings.wardrobe.providerTitle
import app.luma.feature.settings.wardrobe.wardrobePageBodies
import app.luma.feature.settings.wardrobe.wardrobeRows
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Whole-page content placed after the page header (pages registry.js builds dynamically). */
typealias PageBody = @Composable (page: SettingsPage, c: SettingsController, arg: String?) -> Unit

/**
 * Registry id -> custom row. Each domain package owns its own map; standard rows cover the rest.
 * Maps are built once (top-level vals), so lookups never allocate during composition.
 */
object CustomRows {
    private val rows: Map<String, CustomRow> =
        appearanceRows + libraryRows + aiRows + wardrobeRows + privacyRows + aboutRows

    val pageBodies: Map<String, PageBody> =
        libraryPageBodies +
            aiPageBodies +
            wardrobePageBodies +
            privacyPageBodies +
            aboutPageBodies +
            changedPageBodies

    fun contentType(d: SettingDescriptor): Any = if (d.id in rows) d.id else d.type

    @Composable
    fun Row(d: SettingDescriptor, c: SettingsController, arg: String?) {
        val custom = rows[d.id]
        if (custom != null) custom(d, c, arg) else StandardSettingRow(d, c, arg)
    }

    fun pageTitle(page: SettingsPage, arg: String?, c: SettingsController): Flow<String> =
        if (page.id == "provider" && arg != null) providerTitle(c, arg) else flowOf(page.title)
}

package app.luma.feature.settings.wardrobe

import app.luma.feature.settings.PageBody
import app.luma.feature.settings.ui.CustomRow

/** Custom rows for the wardrobe pages, by registry id. */
internal val wardrobeRows: Map<String, CustomRow> = emptyMap()

/** Custom page bodies, by page id. */
internal val wardrobePageBodies: Map<String, PageBody> = emptyMap()

/** App-bar/page title of a provider's detail page. */
internal fun providerTitle(
    c: app.luma.feature.settings.SettingsController,
    providerId: String,
): kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.flowOf(providerId)

package app.luma.feature.settings

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** Settings root. [highlightKey] deep-links to a single setting row (see docs/design/settings.md). */
@Serializable data class SettingsRoute(val highlightKey: String? = null) : NavKey

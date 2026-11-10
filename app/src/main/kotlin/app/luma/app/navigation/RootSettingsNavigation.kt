package app.luma.app.navigation

import androidx.navigation3.runtime.NavKey
import app.luma.feature.settings.SettingsRoute

/** Keep the caller alive; ignore stale/rapid activations after its Settings entry was pushed. */
internal fun MutableList<NavKey>.openRootSettings(
    caller: NavKey,
    from: String,
    highlightKey: String? = null,
) {
    if (lastOrNull() != caller) return
    add(SettingsRoute(highlightKey = highlightKey, from = from))
}

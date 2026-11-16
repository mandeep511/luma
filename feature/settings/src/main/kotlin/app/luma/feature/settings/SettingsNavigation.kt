package app.luma.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavKey
import app.luma.core.preferences.SettingsRegistry
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.ui.RootPage
import app.luma.feature.settings.ui.SettingsChildPage
import app.luma.feature.settings.ui.SettingsOverlays
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.serialization.Serializable

/**
 * Settings. [highlightKey] deep-links to one setting row (docs/design/settings.md section 1.5): its
 * page opens directly, the row is centred and highlighted, and [from] names the caller for the
 * "Back to {from}" pill. In-app only; never exported as a URL scheme.
 */
@Serializable
data class SettingsRoute(
    val highlightKey: String? = null,
    val from: String? = null,
    /**
     * `settingId=token` applied before the page opens (section 1.5.6), for example
     * `ai.charging_only=true`.
     */
    val applyChange: String? = null,
) : NavKey

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class SettingsViewModel(factory: SettingsEnvironmentFactory) : ViewModel() {
    // `:app` binds the real facts/AI/storage/About factory; wardrobe and library commands still
    // resolve to their feature defaults.
    val env = factory.create(viewModelScope)
    private var controller: SettingsController? = null

    fun controller(route: SettingsRoute): SettingsController =
        controller
            ?: SettingsController(env, viewModelScope, route.initialDestination(), route.from)
                .also { c ->
                    controller = c
                    val change = route.applyChange
                    if (change != null && '=' in change) {
                        c.applyDeepLinkChange(
                            change.substringBefore('='),
                            change.substringAfter('='),
                        )
                    }
                }
}

/** First page for a route: the setting's own page (ancestors are not stacked), or the root. */
fun SettingsRoute.initialDestination(): SettingsDestination {
    val id = highlightKey ?: return SettingsDestination("root")
    val d = SettingsRegistry.resolve(id) ?: return SettingsDestination("root")
    val arg = app.luma.core.preferences.ProviderKeys.parse(id)?.first
    return SettingsDestination(d.page, arg, d.anchor ?: d.id)
}

@Composable
fun SettingsScreen(
    route: SettingsRoute,
    onBack: () -> Unit,
    viewModel: SettingsViewModel = metroViewModel(),
    /**
     * Host-owned Library commands. `:app` passes real navigation and system intents; null keeps the
     * environment-port fakes for previews and existing callers.
     */
    library: SettingsLibraryActions? = null,
) {
    val controller = viewModel.controller(route)
    if (library != null) controller.library = library
    // Android's permission can change while Settings is backgrounded (the app-settings round trip).
    LifecycleResumeEffect(library) {
        (library ?: controller.library).refreshPhotoAccess()
        // Free space and attached volumes change outside the app too; never keep the old number.
        controller.refreshDeviceFacts()
        onPauseOrDispose {}
    }
    SettingsContent(controller, onBack)
}

/** Stateless entry used by the screen and by screenshot tests. */
@Composable
fun SettingsContent(c: SettingsController, onLeave: () -> Unit) {
    BackHandler { if (!c.back()) onLeave() }
    val holder = rememberSaveableStateHolder()
    val slide = with(LocalDensity.current) { 40.dp.roundToPx() }
    val reduced = LumaTheme.motion.reduced
    Box(Modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        AnimatedContent(
            targetState = c.current,
            contentKey = { it.pageId + "/" + it.arg },
            transitionSpec = {
                val forward = c.forward
                if (reduced) fadeIn(tween(120)) togetherWith fadeOut(tween(120))
                else {
                    val dir = if (forward) 1 else -1
                    (slideInHorizontally(tween(240)) { dir * slide } +
                        fadeIn(tween(240))) togetherWith
                        (slideOutHorizontally(tween(240)) { -dir * slide } + fadeOut(tween(160)))
                }
            },
            label = "settings-page",
        ) { dest ->
            holder.SaveableStateProvider(dest.pageId + "/" + dest.arg) {
                val leave = { if (!c.back()) onLeave() }
                if (dest.pageId == "root") RootPage(c, onLeave)
                else SettingsChildPage(c, dest, leave)
            }
        }
        SettingsOverlays(c)
    }
}

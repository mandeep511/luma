package app.luma.feature.wardrobe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavKey
import app.luma.core.model.MediaId
import app.luma.core.model.OutfitId
import app.luma.core.model.ReferenceSlot
import app.luma.core.model.WardrobeItemId
import app.luma.feature.wardrobe.capsule.CapsuleController
import app.luma.feature.wardrobe.capsule.TripCapsuleContent
import app.luma.feature.wardrobe.data.WardrobeEnvironment
import app.luma.feature.wardrobe.item.ItemDetailContent
import app.luma.feature.wardrobe.item.ItemDetailController
import app.luma.feature.wardrobe.items.ItemsContent
import app.luma.feature.wardrobe.items.ItemsController
import app.luma.feature.wardrobe.outfit.BuilderController
import app.luma.feature.wardrobe.outfit.OutfitBuilderContent
import app.luma.feature.wardrobe.outfit.SavedOutfitContent
import app.luma.feature.wardrobe.outfit.SavedOutfitController
import app.luma.feature.wardrobe.reference.ReferencePickerContent
import app.luma.feature.wardrobe.reference.ReferencePickerController
import app.luma.feature.wardrobe.review.ReviewContent
import app.luma.feature.wardrobe.review.ReviewController
import app.luma.feature.wardrobe.setup.SetupContent
import app.luma.feature.wardrobe.setup.SetupController
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.Serializable

// Navigation 3 keys. Ids are raw longs so every key stays trivially serializable; `:app` owns the
// back stack and pushes these through [WardrobeNavigator.navigate]. Every screen here is a child
// task: no root dock (spec screens 12 to 23).

/** Wardrobe home: Items / Outfits (screen 14). Opens on the empty state until set up. */
@Serializable data object WardrobeRoute : NavKey

/** Whose clothes and which photos (screen 12). */
@Serializable data object WardrobeSetupRoute : NavKey

/** Candidate tray, one at a time (screen 13). */
@Serializable data object WardrobeReviewRoute : NavKey

/** Item detail (screen 15). */
@Serializable data class WardrobeItemRoute(val itemId: Long) : NavKey

/** Outfit builder (screen 16): a new outfit seeded with [itemIds], or editing [outfitId]. */
@Serializable
data class OutfitBuilderRoute(val outfitId: Long? = null, val itemIds: List<Long> = emptyList()) :
    NavKey

/** Saved outfit (screen 17) and its AI preview (screen 20) when [showPreview]. */
@Serializable data class OutfitRoute(val outfitId: Long, val showPreview: Boolean = false) : NavKey

/**
 * Reference picker (screen 22). [slot] is a [ReferenceSlot] name to fill first (null = the first
 * empty slot); [camera] opens the framing card straight away (Retake).
 */
@Serializable
data class ReferencePickerRoute(val slot: String? = null, val camera: Boolean = false) : NavKey

/** Trip capsule and packing view over chosen outfits. */
@Serializable data class TripCapsuleRoute(val outfitIds: List<Long>) : NavKey

/**
 * Every way out of a wardrobe screen. `:app` builds one per back stack; [openSettings] takes a
 * settings highlight key ("wardrobe.reference", "gen.queue_network") and maps it to
 * `SettingsRoute(highlightKey = key, from = "Wardrobe")`.
 */
@Stable
class WardrobeNavigator(
    val navigate: (NavKey) -> Unit,
    val back: () -> Unit,
    val openMedia: (MediaId) -> Unit,
    val openSettings: (String) -> Unit,
    val openUrl: (String) -> Unit = {},
) {
    fun item(id: WardrobeItemId) = navigate(WardrobeItemRoute(id.value))

    fun outfit(id: OutfitId, preview: Boolean = false) = navigate(OutfitRoute(id.value, preview))

    fun builder(items: List<WardrobeItemId> = emptyList(), outfit: OutfitId? = null) =
        navigate(OutfitBuilderRoute(outfit?.value, items.map { it.value }))

    fun picker(slot: ReferenceSlot? = null, camera: Boolean = false) =
        navigate(ReferencePickerRoute(slot?.name, camera))
}

/**
 * One per back-stack entry (each entry has its own ViewModelStore). Holds the entry's screen state
 * holder, created once for the route, so it survives configuration changes.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class WardrobeViewModel(val env: WardrobeEnvironment) : ViewModel() {
    private var holder: Any? = null

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> holder(create: (WardrobeEnvironment, CoroutineScope) -> T): T =
        (holder as T?) ?: create(env, viewModelScope).also { holder = it }
}

@Composable
private fun rememberNavigator(
    onNavigate: (NavKey) -> Unit,
    onBack: () -> Unit,
    onOpenMedia: (MediaId) -> Unit,
    onOpenSettings: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
): WardrobeNavigator =
    remember(onNavigate, onBack, onOpenMedia, onOpenSettings, onOpenUrl) {
        WardrobeNavigator(onNavigate, onBack, onOpenMedia, onOpenSettings, onOpenUrl)
    }

/**
 * Wardrobe home (screen 14). The defaults keep the existing `WardrobeScreen(onOpenMedia)` call in
 * `:app` compiling until the wiring in WIRING.md lands.
 */
@Composable
fun WardrobeScreen(
    onOpenMedia: (MediaId) -> Unit,
    modifier: Modifier = Modifier,
    onNavigate: (NavKey) -> Unit = {},
    onBack: () -> Unit = {},
    onOpenSettings: (String) -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
    viewModel: WardrobeViewModel = metroViewModel(),
) {
    val nav = rememberNavigator(onNavigate, onBack, onOpenMedia, onOpenSettings, onOpenUrl)
    ItemsContent(viewModel.holder(::ItemsController), nav, modifier)
}

@Composable
fun WardrobeSetupScreen(nav: WardrobeNavigator, viewModel: WardrobeViewModel = metroViewModel()) {
    SetupContent(viewModel.holder(::SetupController), nav)
}

@Composable
fun WardrobeReviewScreen(nav: WardrobeNavigator, viewModel: WardrobeViewModel = metroViewModel()) {
    ReviewContent(viewModel.holder(::ReviewController), nav)
}

@Composable
fun WardrobeItemScreen(
    route: WardrobeItemRoute,
    nav: WardrobeNavigator,
    viewModel: WardrobeViewModel = metroViewModel(),
) {
    val c = viewModel.holder { env, scope ->
        ItemDetailController(env, scope, WardrobeItemId(route.itemId))
    }
    ItemDetailContent(c, nav)
}

@Composable
fun OutfitBuilderScreen(
    route: OutfitBuilderRoute,
    nav: WardrobeNavigator,
    viewModel: WardrobeViewModel = metroViewModel(),
) {
    val c = viewModel.holder { env, scope ->
        BuilderController(
            env,
            scope,
            route.outfitId?.let(::OutfitId),
            route.itemIds.map(::WardrobeItemId),
        )
    }
    OutfitBuilderContent(c, nav)
}

@Composable
fun OutfitScreen(
    route: OutfitRoute,
    nav: WardrobeNavigator,
    viewModel: WardrobeViewModel = metroViewModel(),
) {
    val c = viewModel.holder { env, scope ->
        SavedOutfitController(env, scope, OutfitId(route.outfitId), route.showPreview)
    }
    SavedOutfitContent(c, nav)
}

@Composable
fun ReferencePickerScreen(
    route: ReferencePickerRoute,
    nav: WardrobeNavigator,
    viewModel: WardrobeViewModel = metroViewModel(),
) {
    val c = viewModel.holder { env, scope ->
        ReferencePickerController(
            env,
            scope,
            route.slot?.let { s -> ReferenceSlot.entries.firstOrNull { it.name == s } },
        )
    }
    ReferencePickerContent(c, nav, openCameraFirst = route.camera)
}

@Composable
fun TripCapsuleScreen(
    route: TripCapsuleRoute,
    nav: WardrobeNavigator,
    viewModel: WardrobeViewModel = metroViewModel(),
) {
    val c = viewModel.holder { env, scope ->
        CapsuleController(env, scope, route.outfitIds.map(::OutfitId))
    }
    TripCapsuleContent(c, nav)
}

package app.luma.feature.wardrobe

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.ReferenceSlot
import app.luma.core.model.WardrobeItemId
import app.luma.designsystem.theme.LumaFonts
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.wardrobe.capsule.CapsuleController
import app.luma.feature.wardrobe.capsule.TripCapsuleContent
import app.luma.feature.wardrobe.data.fake.InMemoryWardrobeEnvironment
import app.luma.feature.wardrobe.data.fake.WardrobeSamples
import app.luma.feature.wardrobe.item.ItemDetailContent
import app.luma.feature.wardrobe.item.ItemDetailController
import app.luma.feature.wardrobe.items.ItemsContent
import app.luma.feature.wardrobe.items.ItemsController
import app.luma.feature.wardrobe.items.WardrobeTab
import app.luma.feature.wardrobe.outfit.BuilderController
import app.luma.feature.wardrobe.outfit.OutfitBuilderContent
import app.luma.feature.wardrobe.outfit.OutfitTab
import app.luma.feature.wardrobe.outfit.SavedOutfitContent
import app.luma.feature.wardrobe.outfit.SavedOutfitController
import app.luma.feature.wardrobe.reference.ReferencePickerContent
import app.luma.feature.wardrobe.reference.ReferencePickerController
import app.luma.feature.wardrobe.review.ReviewContent
import app.luma.feature.wardrobe.review.ReviewController
import app.luma.feature.wardrobe.setup.SetupContent
import app.luma.feature.wardrobe.setup.SetupController
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import app.luma.feature.wardrobe.ui.SwatchWardrobeImages
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pixel 9 class phone: 412 x 915dp at 2.625 (420dpi). */
private const val PHONE = "w412dp-h915dp-port-420dpi"
private const val SNAPSHOTS = "src/test/snapshots"

private val NoNav = WardrobeNavigator(navigate = {}, back = {}, openMedia = {}, openSettings = {})

private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

/** One composition per test, many captures; paused clock so sheets and reveals settle. */
private class Shots(private val rule: ComposeContentTestRule) {
    private class Shot(val id: Int, val dark: Boolean, val content: @Composable () -> Unit)

    private val current = mutableStateOf<Shot?>(null)
    private var started = false
    private var n = 0

    fun take(
        name: String,
        dark: Boolean = false,
        settle: Long = 1_500,
        content: @Composable () -> Unit,
    ) {
        if (!started) {
            started = true
            rule.mainClock.autoAdvance = false
            rule.setContent {
                val s = current.value ?: return@setContent
                key(s.id) {
                    LumaTheme(
                        darkTheme = s.dark,
                        reducedMotion = false,
                        fonts = LumaFonts.Bundled,
                    ) {
                        CompositionLocalProvider(
                            LocalWardrobeImages provides SwatchWardrobeImages
                        ) {
                            Box(Modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
                                s.content()
                            }
                        }
                    }
                }
            }
        }
        rule.runOnUiThread {
            current.value = Shot(n++, dark, content)
            Snapshot.sendApplyNotifications()
        }
        rule.mainClock.advanceTimeBy(settle)
        captureScreenRoboImage("$SNAPSHOTS/$name.png")
    }
}

private val Themes = listOf(false to "light", true to "dark")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class WardrobeScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun items() {
        val shots = Shots(rule)
        for ((dark, t) in Themes) {
            val c = ItemsController(InMemoryWardrobeEnvironment.sample(candidates = false), scope())
            shots.take("wardrobe_14_items_$t", dark) { ItemsContent(c, NoNav) }
        }
        val selecting = ItemsController(InMemoryWardrobeEnvironment.sample(), scope())
        selecting.startSelection(WardrobeSamples.LinenShirt)
        selecting.toggle(WardrobeSamples.BlueJeans)
        shots.take("wardrobe_14_items_selecting_light") { ItemsContent(selecting, NoNav) }
        val outfits = ItemsController(InMemoryWardrobeEnvironment.sample(), scope())
        outfits.selectTab(WardrobeTab.Outfits)
        shots.take("wardrobe_14_outfits_light") { ItemsContent(outfits, NoNav) }
        val empty = InMemoryWardrobeEnvironment.sample(candidates = false)
        kotlinx.coroutines.runBlocking {
            WardrobeSamples.items.forEach { empty.wardrobeFake.delete(it.id) }
        }
        shots.take("wardrobe_14_empty_light") {
            ItemsContent(ItemsController(empty, scope()), NoNav)
        }
    }

    @Test
    fun setupAndReview() {
        val shots = Shots(rule)
        for ((dark, t) in Themes) {
            val env = InMemoryWardrobeEnvironment.sample(candidates = false, reference = null)
            val c = SetupController(env, scope())
            c.choosePerson(WardrobeSamples.Asha)
            shots.take("wardrobe_12_setup_$t", dark) { SetupContent(c, NoNav) }
        }
        val manual = InMemoryWardrobeEnvironment.sample(candidates = false, reference = null)
        manual.peopleFake.consentState.value = FaceGroupingConsent.Declined
        shots.take("wardrobe_12_setup_manual_light") {
            SetupContent(SetupController(manual, scope()), NoNav)
        }
        for ((dark, t) in Themes) {
            val c = ReviewController(InMemoryWardrobeEnvironment.sample(), scope())
            shots.take("wardrobe_13_review_$t", dark) { ReviewContent(c, NoNav) }
        }
        val same = ReviewController(InMemoryWardrobeEnvironment.sample(), scope())
        same.sameAsOpen = true
        shots.take("wardrobe_13_review_same_item_light") { ReviewContent(same, NoNav) }
    }

    @Test
    fun itemDetail() {
        val shots = Shots(rule)
        for ((dark, t) in Themes) {
            val c =
                ItemDetailController(
                    InMemoryWardrobeEnvironment.sample(),
                    scope(),
                    WardrobeSamples.LinenShirt,
                )
            shots.take("wardrobe_15_item_$t", dark) { ItemDetailContent(c, NoNav) }
        }
        val studio =
            ItemDetailController(
                InMemoryWardrobeEnvironment.sample(),
                scope(),
                WardrobeSamples.LinenShirt,
            )
        studio.show(app.luma.feature.wardrobe.item.Representation.Studio)
        shots.take("wardrobe_15_item_studio_light") { ItemDetailContent(studio, NoNav) }
    }

    @Test
    fun builder() {
        val shots = Shots(rule)
        val seed =
            listOf(WardrobeSamples.LinenShirt, WardrobeSamples.BlueJeans, WardrobeSamples.Sandals)
        for ((dark, t) in Themes) {
            val c = BuilderController(InMemoryWardrobeEnvironment.sample(), scope(), null, seed)
            c.select(WardrobeSamples.BlueJeans)
            shots.take("wardrobe_16_builder_$t", dark) { OutfitBuilderContent(c, NoNav) }
        }
        val off = InMemoryWardrobeEnvironment.sample()
        off.prefs.enabled.value = false
        shots.take("wardrobe_16_builder_generation_off_light") {
            OutfitBuilderContent(BuilderController(off, scope(), null, seed), NoNav)
        }
        val add = BuilderController(InMemoryWardrobeEnvironment.sample(), scope(), null, seed)
        add.addOpen = true
        shots.take("wardrobe_16_builder_add_light") { OutfitBuilderContent(add, NoNav) }
    }

    @Test
    fun savedOutfitAndGeneration() {
        val shots = Shots(rule)
        for ((dark, t) in Themes) {
            val c =
                SavedOutfitController(
                    InMemoryWardrobeEnvironment.sample(),
                    scope(),
                    WardrobeSamples.BeachEvening,
                    false,
                )
            shots.take("wardrobe_17_outfit_$t", dark) { SavedOutfitContent(c, NoNav) }
        }
        // Screen 19: generation choice, reference included.
        for ((dark, t) in Themes) {
            val c =
                SavedOutfitController(
                    InMemoryWardrobeEnvironment.sample(),
                    scope(),
                    WardrobeSamples.BeachEvening,
                    false,
                )
            c.generation.openChoice()
            shots.take("wardrobe_19_choice_$t", dark) { SavedOutfitContent(c, NoNav) }
        }
        val none =
            SavedOutfitController(
                InMemoryWardrobeEnvironment.sample(reference = null),
                scope(),
                WardrobeSamples.BeachEvening,
                false,
            )
        none.generation.openChoice()
        shots.take("wardrobe_19_choice_no_reference_light") { SavedOutfitContent(none, NoNav) }
        val unsupportedEnv = InMemoryWardrobeEnvironment.sample()
        unsupportedEnv.generationFake.openRouterMaxRefs = 3
        val unsupported =
            SavedOutfitController(unsupportedEnv, scope(), WardrobeSamples.BeachEvening, false)
        unsupported.generation.openChoice()
        shots.take("wardrobe_19_choice_unsupported_light") {
            SavedOutfitContent(unsupported, NoNav)
        }
        val disclosure =
            SavedOutfitController(
                InMemoryWardrobeEnvironment.sample(),
                scope(),
                WardrobeSamples.BeachEvening,
                false,
            )
        disclosure.generation.openChoice()
        disclosure.generation.proceed()
        shots.take("wardrobe_19_disclosure_light") { SavedOutfitContent(disclosure, NoNav) }
        // Screen 20: the finished preview.
        for ((dark, t) in Themes) {
            val c =
                SavedOutfitController(
                    InMemoryWardrobeEnvironment.sample(),
                    scope(),
                    WardrobeSamples.BeachEvening,
                    false,
                )
            c.generation.openChoice()
            c.generation.proceed()
            c.generation.proceed()
            c.selectTab(OutfitTab.AiPreview)
            shots.take("wardrobe_20_preview_$t", dark, settle = 2_000) {
                SavedOutfitContent(c, NoNav)
            }
        }
        val retry =
            SavedOutfitController(
                InMemoryWardrobeEnvironment.sample(),
                scope(),
                WardrobeSamples.BeachEvening,
                false,
            )
        retry.generation.openChoice()
        retry.generation.proceed()
        retry.generation.proceed()
        retry.generation.openRetry()
        shots.take("wardrobe_20_retry_light") { SavedOutfitContent(retry, NoNav) }
        val offline = InMemoryWardrobeEnvironment.sample()
        offline.generationFake.offline = true
        val queued = SavedOutfitController(offline, scope(), WardrobeSamples.BeachEvening, false)
        queued.generation.openChoice()
        shots.take("wardrobe_19_choice_offline_light") { SavedOutfitContent(queued, NoNav) }
    }

    @Test
    fun referencePickerAndCapsule() {
        val shots = Shots(rule)
        for ((dark, t) in Themes) {
            val c =
                ReferencePickerController(
                    InMemoryWardrobeEnvironment.sample(reference = null),
                    scope(),
                    null,
                )
            shots.take("wardrobe_22_picker_$t", dark) { ReferencePickerContent(c, NoNav) }
        }
        val dim =
            InMemoryWardrobeEnvironment.sample(
                reference = WardrobeSamples.reference.copy(checks = WardrobeSamples.dimChecks)
            )
        shots.take("wardrobe_22_picker_fix_light") {
            ReferencePickerContent(
                ReferencePickerController(dim, scope(), ReferenceSlot.Face),
                NoNav,
            )
        }
        val noConsent = InMemoryWardrobeEnvironment.sample(reference = null)
        noConsent.peopleFake.consentState.value = FaceGroupingConsent.Declined
        shots.take("wardrobe_22_picker_no_consent_light") {
            ReferencePickerContent(ReferencePickerController(noConsent, scope(), null), NoNav)
        }
        val framing =
            ReferencePickerController(
                InMemoryWardrobeEnvironment.sample(reference = null),
                scope(),
                null,
            )
        framing.openFraming()
        shots.take("wardrobe_22_framing_light") { ReferencePickerContent(framing, NoNav) }
        for ((dark, t) in Themes) {
            val c =
                CapsuleController(
                    InMemoryWardrobeEnvironment.sample(),
                    scope(),
                    WardrobeSamples.outfits.map { it.id },
                )
            c.togglePacked(WardrobeItemId(2))
            shots.take("wardrobe_capsule_$t", dark) { TripCapsuleContent(c, NoNav) }
        }
    }
}

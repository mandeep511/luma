package app.luma.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.luma.core.preferences.InternalKeys
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.theme.LumaFonts
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.privacy.FakePrivacyEnvironment
import app.luma.feature.settings.wardrobe.FakeWardrobeEnvironment
import app.luma.feature.settings.wardrobe.openAddProvider
import app.luma.feature.settings.wardrobe.openCapSheet
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun page(id: String, arg: String? = null, highlight: String? = null) =
    SettingsDestination(id, arg, highlight)

/** Every room and child page, light and dark. Recorded with `recordRoborazziDebug`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class PagesScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shoot(
        name: String,
        dest: SettingsDestination,
        env: SettingsEnvironment = testEnvironment(),
        prep: (SettingsController) -> Unit = {},
    ) {
        val shots = SettingsSnapshotter(rule)
        for ((dark, suffix) in Themes) {
            val c = testController(env, dest)
            prep(c)
            shots.screen("settings_${name}_$suffix", dark, settleMillis = 800) {
                SettingsContent(c) {}
            }
        }
    }

    @Test
    fun appearance() =
        shoot(
            "appearance",
            page("appearance"),
            testEnvironment(mapOf("appearance.theme" to "dark")),
        )

    @Test fun library() = shoot("library", page("library"))

    @Test fun editing() = shoot("editing", page("editing"))

    @Test fun aiPage() = shoot("ai", page("ai"))

    @Test fun aiFineTuning() = shoot("ai_fine_tuning", page("ai", highlight = "ai.model_downloads"))

    @Test fun photoUnderstanding() = shoot("understanding", page("ai.understanding"))

    @Test
    fun batteryDisabledWhenChargingOnly() =
        shoot(
            "understanding_charging_only",
            page("ai.understanding"),
            testEnvironment(mapOf("ai.charging_only" to "true")),
        )

    @Test
    fun batteryHigh() =
        shoot(
            "understanding_90",
            page("ai.understanding"),
            testEnvironment(mapOf("ai.battery_floor" to "90")),
        )

    @Test fun people() = shoot("people", page("ai.people"))

    @Test fun models() = shoot("models", page("ai.models"))

    /**
     * Nothing until the disk probe answers: never "0 B" or "Not downloaded" for an installed pack.
     */
    @Test
    fun modelsSayCheckingUntilTheDiskProbeAnswers() {
        val ai = app.luma.feature.settings.ai.FakeAiEnvironment()
        ai.models.value = null
        val c = testController(testEnvironment(ai = ai), page("ai.models"))
        rule.setContent {
            LumaTheme { SettingsContent(c) {} }
        }
        rule.onNodeWithText("Checking which models are on this phone").assertIsDisplayed()
        rule.onNodeWithText("Not downloaded", substring = true).assertDoesNotExist()
    }

    @Test fun wardrobe() = shoot("wardrobe", page("wardrobe"))

    @Test fun generation() = shoot("generation", page("gen"))

    @Test
    fun generationOff() =
        shoot("generation_off", page("gen"), testEnvironment(mapOf("gen.enabled" to "false")))

    @Test
    fun generationNoProviders() =
        shoot(
            "generation_empty",
            page("gen"),
            testEnvironment().withWardrobe(FakeWardrobeEnvironment(providers = emptyList())),
        )

    @Test fun addProviderSheet() = shoot("add_provider", page("gen")) { it.openAddProvider() }

    @Test fun capOffer() = shoot("cap_offer", page("gen")) { it.openCapSheet(offer = true) }

    @Test fun providerDetail() = shoot("provider", page("provider", "openrouter"))

    @Test
    fun providerKeyRejected() =
        shoot(
            "provider_key_rejected",
            page("provider", "openrouter", "provider.api_key"),
            testEnvironment()
                .withWardrobe(
                    FakeWardrobeEnvironment(
                        providers =
                            listOf(
                                FakeWardrobeEnvironment.SampleOpenRouter.copy(
                                    keyProblem =
                                        "OpenRouter rejected this key at 14:02. Replace it, then test again.",
                                    statusText = "Key rejected · tap to fix",
                                )
                            )
                    )
                ),
        )

    @Test fun referencePhoto() = shoot("reference", page("reference"))

    @Test
    fun referenceEmpty() =
        shoot(
            "reference_empty",
            page("reference"),
            testEnvironment()
                .withWardrobe(
                    FakeWardrobeEnvironment(
                        references =
                            FakeWardrobeEnvironment.SampleReferences.map {
                                it.copy(present = false)
                            }
                    )
                ),
        )

    @Test fun activity() = shoot("activity", page("gen.activity"))

    @Test fun privacy() = shoot("privacy", page("privacy"))

    @Test fun collector() = shoot("collector", page("privacy.collector"))

    @Test fun storage() = shoot("storage", page("storage"))

    @Test
    fun storageMeasuring() =
        shoot(
            "storage_measuring",
            page("storage"),
            testEnvironment().withPrivacy(FakePrivacyEnvironment(measuring = true)),
        )

    @Test fun about() = shoot("about", page("about"), testEnvironment(mapOf()))

    @Test fun licenses() = shoot("licenses", page("about.licenses"))

    @Test
    fun changed() =
        shoot(
            "changed",
            page("changed"),
            testEnvironment(mapOf("appearance.theme" to "dark", "share.size" to "large")),
        )
}

private fun SettingsEnvironment.withWardrobe(w: FakeWardrobeEnvironment) =
    SettingsEnvironment(store, secrets, facts, library, ai, w, privacy, about)

private fun SettingsEnvironment.withPrivacy(p: FakePrivacyEnvironment) =
    SettingsEnvironment(store, secrets, facts, library, ai, wardrobe, p, about)

/** Behaviour on the real composition: taps write to the store, the Labs unlock, resets. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class SettingsBehaviourTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun tappingASwitchRowWritesOnlyThatKey() {
        val env = testEnvironment()
        val c = testController(env, page("appearance"))
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true, fonts = LumaFonts.System) {
                SettingsContent(c) {}
            }
        }
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Haptics"))
        rule.onNodeWithText("Haptics").performClick()
        rule.waitForIdle()
        assertEquals(false, env.store.observe(SettingKeys.AppearanceHaptics).value)
        assertEquals(3, env.store.observe(SettingKeys.AppearanceGridColumns).value)
        assertEquals(setOf("appearance.haptics"), env.store.changed.value)
    }

    @Test
    fun sevenTapsOnVersionUnlockLabs() {
        val env = testEnvironment()
        val c = testController(env, page("about"))
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true, fonts = LumaFonts.System) {
                SettingsContent(c) {}
            }
        }
        repeat(7) { rule.onNodeWithText("Version").performClick() }
        rule.waitForIdle()
        assertTrue(env.store.observe(InternalKeys.LabsEnabled).value)
    }

    @Test
    fun deepLinkChangeAppliesWithUndoSnackbar() {
        val env = testEnvironment()
        val c = testController(env, page("ai.understanding", highlight = "ai.charging_only"))
        c.applyDeepLinkChange("ai.charging_only", "true")
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true, fonts = LumaFonts.System) {
                SettingsContent(c) {}
            }
        }
        rule.waitForIdle()
        assertEquals(true, env.store.observe(SettingKeys.AiChargingOnly).value)
        rule.onNodeWithText("Now works only while charging").assertExists()
    }

    @Test
    fun resetAllLeavesPersonalData() = runBlocking {
        val env = testEnvironment()
        env.store.set(SettingKeys.AppearanceTheme, "dark")
        env.store.set(SettingKeys.AiFaces, true)
        env.store.resetAll()
        assertEquals("system", env.store.observe(SettingKeys.AppearanceTheme).value)
        assertEquals(true, env.store.observe(SettingKeys.AiFaces).value)
    }
}

package app.luma.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import app.luma.core.preferences.InMemorySecretStore
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SourceSettingsStore
import app.luma.designsystem.theme.LumaFonts
import app.luma.designsystem.theme.LumaTheme
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Pixel 9 class phone: 412 x 915dp at 2.625 (420dpi). */
const val PHONE = "w412dp-h915dp-port-420dpi"

const val SNAPSHOTS = "src/test/snapshots"

/** A fresh in-memory environment (fakes everywhere), optionally seeded with stored tokens. */
fun testEnvironment(
    seed: Map<String, String> = emptyMap(),
    ai: app.luma.feature.settings.ai.AiEnvironment =
        app.luma.feature.settings.ai.FakeAiEnvironment(),
    privacy: app.luma.feature.settings.privacy.PrivacyEnvironment =
        app.luma.feature.settings.privacy.FakePrivacyEnvironment(),
): SettingsEnvironment {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    return SettingsEnvironment(
        SourceSettingsStore(InMemorySettingsSource(seed), scope),
        InMemorySecretStore(),
        ai = ai,
        privacy = privacy,
    )
}

fun testController(
    env: SettingsEnvironment = testEnvironment(),
    initial: SettingsDestination = SettingsDestination("root"),
    from: String? = null,
): SettingsController =
    SettingsController(env, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), initial, from)

/**
 * One composition per test class, many captures (pattern from :core:designsystem Snapshots.kt). The
 * clock is paused, so animations settle deterministically by [settleMillis].
 */
class SettingsSnapshotter(private val rule: ComposeContentTestRule) {
    private class Shot(val id: Int, val dark: Boolean, val content: @Composable () -> Unit)

    private val current = mutableStateOf<Shot?>(null)
    private var started = false
    private var counter = 0

    fun screen(
        name: String,
        dark: Boolean = false,
        settleMillis: Long = 1_500,
        content: @Composable () -> Unit,
    ) {
        if (!started) {
            started = true
            rule.mainClock.autoAdvance = false
            rule.setContent {
                val shot = current.value ?: return@setContent
                key(shot.id) {
                    LumaTheme(
                        darkTheme = shot.dark,
                        reducedMotion = false,
                        fonts = LumaFonts.Bundled,
                    ) {
                        Box(Modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
                            shot.content()
                        }
                    }
                }
            }
        }
        rule.runOnUiThread {
            current.value = Shot(counter++, dark, content)
            Snapshot.sendApplyNotifications()
        }
        rule.mainClock.advanceTimeBy(settleMillis)
        captureScreenRoboImage("$SNAPSHOTS/$name.png")
    }

    /** Advances the paused clock (after driving state from a test). */
    fun advance(ms: Long) = rule.mainClock.advanceTimeBy(ms)
}

val Themes = listOf(false to "light", true to "dark")

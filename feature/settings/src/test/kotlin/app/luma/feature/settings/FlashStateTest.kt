package app.luma.feature.settings

import app.luma.core.preferences.SettingsRegistry
import app.luma.feature.settings.ai.FakeAiEnvironment
import app.luma.feature.settings.privacy.FakePrivacyEnvironment
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A value that is not measured yet says so. It must never flash a zero that actually means
 * "unknown" (0 B of a model that is installed, "0 searches" before the count is read).
 */
class FlashStateTest {
    @Test
    fun modelsSubtitleWaitsForTheDiskProbe() = runBlocking {
        val ai = FakeAiEnvironment()
        ai.models.value = null
        val c = testController(testEnvironment(ai = ai))
        val d = requireNotNull(SettingsRegistry.resolve("ai.models"))
        assertEquals(
            "Checking which models are on this phone",
            SettingsCopy.dynamicSubtitle(d, c)?.first(),
        )
    }

    @Test
    fun recentSearchesWaitForTheCount() = runBlocking {
        val privacy = FakePrivacyEnvironment()
        privacy.recentSearchCount.value = null
        val c = testController(testEnvironment(privacy = privacy))
        val d = requireNotNull(SettingsRegistry.resolve("privacy.clear_searches"))
        assertEquals("Checking recent searches", SettingsCopy.dynamicSubtitle(d, c)?.first())
    }

    @Test
    fun aMeasuredZeroStillReadsAsZero() = runBlocking {
        val privacy = FakePrivacyEnvironment()
        privacy.recentSearchCount.value = 0
        val c = testController(testEnvironment(privacy = privacy))
        val d = requireNotNull(SettingsRegistry.resolve("privacy.clear_searches"))
        assertEquals("0 searches", SettingsCopy.dynamicSubtitle(d, c)?.first())
    }
}

package app.luma.feature.wardrobe

import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SourceSettingsStore
import app.luma.feature.wardrobe.data.SettingsWardrobePrefs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReferenceSetupPersistenceTest {
    @Test
    fun skipSurvivesRecreatingPreferencesAndCanBeCleared() = runTest {
        val source = InMemorySettingsSource()
        val original =
            SettingsWardrobePrefs(SourceSettingsStore(source, backgroundScope), backgroundScope)
        runCurrent()
        assertFalse(original.referenceSetupSkipped.value)
        original.setReferenceSetupSkipped(true)
        runCurrent()
        val recreated =
            SettingsWardrobePrefs(SourceSettingsStore(source, backgroundScope), backgroundScope)
        runCurrent()
        assertTrue(recreated.referenceSetupSkipped.value)
        recreated.setReferenceSetupSkipped(false)
        runCurrent()
        assertFalse(original.referenceSetupSkipped.value)
        val afterClear =
            SettingsWardrobePrefs(SourceSettingsStore(source, backgroundScope), backgroundScope)
        runCurrent()
        assertFalse(afterClear.referenceSetupSkipped.value)
    }
}

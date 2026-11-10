package app.luma.core.preferences

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthoritativeSettingsReadTest {
    @Test
    fun readReturnsPersistedWriteBeforeAnExistingUiCacheHasDeliveredIt() = runTest {
        val store = SourceSettingsStore(InMemorySettingsSource(), backgroundScope)
        val cache = store.observe(SettingKeys.AiUnderstandEnabled)
        runCurrent()
        assertFalse(cache.value)
        store.set(SettingKeys.AiUnderstandEnabled, true)
        assertFalse("The independent UI cache has not run yet", cache.value)
        assertTrue(store.read(SettingKeys.AiUnderstandEnabled))
        store.set(SettingKeys.AiUnderstandEnabled, false)
        assertFalse(store.read(SettingKeys.AiUnderstandEnabled))
    }
}

package app.luma.core.vault

import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SourceSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultSetupStoreTest {
    /**
     * The unconfined test dispatcher is the point: the store's state flows must reflect a write by
     * the time [VaultSetupStore.complete] returns, because the door reads them on the next frame.
     */
    private fun TestScope.store() =
        VaultSetupStore(
            SourceSettingsStore(
                InMemorySettingsSource(),
                CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
            )
        )

    @Test
    fun setupIsNotCompleteUntilAProvedChoiceIsRecorded() = runTest {
        val store = store()
        assertFalse(store.completed.value)
        assertEquals(VaultUnlockMethod.BiometricOrScreenLock, store.method())

        store.complete(VaultUnlockMethod.ScreenLockOnly)

        assertTrue(store.completed.value)
        assertEquals(VaultUnlockMethod.ScreenLockOnly, store.method())
    }

    @Test
    fun resetBringsTheExplainerBackForTheNextMove() = runTest {
        val store = store()
        store.complete(VaultUnlockMethod.BiometricOrScreenLock)
        store.reset()
        assertFalse(store.completed.value)
        assertEquals(VaultUnlockMethod.BiometricOrScreenLock, store.method())
    }
}

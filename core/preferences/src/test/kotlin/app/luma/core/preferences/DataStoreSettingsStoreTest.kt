package app.luma.core.preferences

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DataStoreSettingsStoreTest {
    private val dir: File = createTempDirectory("luma-settings").toFile()
    private val scopes = mutableListOf<CoroutineScope>()

    private fun newStore(): SettingsStore {
        val io = CoroutineScope(SupervisorJob() + Dispatchers.IO).also(scopes::add)
        val ds = PreferenceDataStoreFactory.create(scope = io) { File(dir, "s.preferences_pb") }
        return SourceSettingsStore(DataStoreSettingsSource(ds), io)
    }

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        dir.deleteRecursively()
    }

    private fun <T> SettingsStore.await(key: SettingKey<T>, value: T) = runBlocking {
        withTimeout(5_000) { observe(key).first { it == value } }
    }

    @Test
    fun roundTripAcrossInstances() = runBlocking {
        val a = newStore()
        a.awaitLoaded()
        a.set(SettingKeys.AppearanceGridColumns, 4)
        a.set(SettingKeys.AppearanceHaptics, false)
        a.set(SettingKeys.GenMonthlyCap, 500)
        a.set(SettingKeys.AiThisIsMe, "Asha")
        a.set(SettingKeys.EditPinnedRatios, persistentListOf("4:5", "16:9"))
        a.await(SettingKeys.EditPinnedRatios, persistentListOf("4:5", "16:9"))
        scopes.forEach { it.cancel() }
        scopes.clear()

        val b = newStore()
        b.awaitLoaded()
        b.await(SettingKeys.AppearanceGridColumns, 4)
        assertEquals(false, b.observe(SettingKeys.AppearanceHaptics).value)
        assertEquals(500, b.observe(SettingKeys.GenMonthlyCap).value)
        assertEquals("Asha", b.observe(SettingKeys.AiThisIsMe).value)
        assertEquals(listOf("4:5", "16:9"), b.observe(SettingKeys.EditPinnedRatios).value)
        assertNull(b.observe(SettingKeys.WardrobePerson).value)
    }

    @Test
    fun changedAndReset() = runBlocking {
        val s = newStore()
        s.awaitLoaded()
        assertFalse(s.isChanged(SettingKeys.AppearanceTheme).value)
        s.set(SettingKeys.AppearanceTheme, "dark")
        s.set(SettingKeys.AiFaces, true) // consent: not counted
        withTimeout(5_000) { s.changed.first { "appearance.theme" in it } }
        assertTrue(s.isChanged(SettingKeys.AppearanceTheme).value)
        assertEquals(setOf("appearance.theme"), s.changed.value)

        s.reset(SettingKeys.AppearanceTheme)
        s.await(SettingKeys.AppearanceTheme, "system")
        // Setting the default value is the same as absent.
        s.set(SettingKeys.LibraryTrashDays, 7)
        s.set(SettingKeys.LibraryTrashDays, 30)
        withTimeout(5_000) { s.changed.first { it.isEmpty() } }

        s.set(SettingKeys.AppearanceMotion, "reduced")
        s.set(SettingKeys.ShareSize, "large")
        withTimeout(5_000) { s.changed.first { it.size == 2 } }
        s.resetAll()
        withTimeout(5_000) { s.changed.first { it.isEmpty() } }
        assertEquals(true, s.observe(SettingKeys.AiFaces).value) // personal data stays
    }

    @Test
    fun perKeyFlowsAreNarrow() = runBlocking {
        val s = newStore()
        s.awaitLoaded()
        val haptics = s.observe(SettingKeys.AppearanceHaptics)
        val seen = mutableListOf<Boolean>()
        val job = launch(Dispatchers.Unconfined) { haptics.collect { seen += it } }
        s.set(SettingKeys.AppearanceGridColumns, 5)
        s.await(SettingKeys.AppearanceGridColumns, 5)
        s.set(SettingKeys.AppearanceHaptics, false)
        s.await(SettingKeys.AppearanceHaptics, false)
        job.cancel()
        assertEquals(listOf(true, false), seen)
    }

    @Test
    fun invalidValuesAreRejected() = runBlocking {
        val s = newStore()
        val r = runCatching { s.set(SettingKeys.AiBatteryFloor, 15) }
        assertTrue(r.isFailure)
    }
}

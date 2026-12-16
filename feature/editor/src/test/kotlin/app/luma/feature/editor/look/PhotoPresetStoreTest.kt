package app.luma.feature.editor.look

import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.recipe.AdjustParam
import app.luma.feature.editor.recipe.Adjustments
import app.luma.feature.editor.recipe.EditHistory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PhotoPresetStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val values = Adjustments.Neutral.with(AdjustParam.Exposure, -0.4f)
    private val dusk = PhotoPreset("Dusk", values)

    private fun open() = PhotoPresetStore { folder.root }

    @Test
    fun reopeningPreservesNewestFirstAndDeletion() = runBlocking {
        val mist = PhotoPreset("Mist", values.with(AdjustParam.Shadows, 0.7f))
        open().save(dusk)
        open().save(mist)
        assertEquals(listOf(mist, dusk), open().read())
        open().delete(dusk)
        assertEquals(listOf(mist), open().read())
    }

    @Test
    fun duplicatesAndOverflowCannotReplaceOrEvictExistingPresets() = runBlocking {
        val store = open()
        store.save(dusk)
        assertTrue(runCatching { store.save(dusk.copy(name = "DUSK")) }.isFailure)
        repeat(MaxPhotoPresets - 1) { store.save(dusk.copy(name = "Look $it")) }
        val full = store.read()
        assertTrue(runCatching { store.save(dusk.copy(name = "Extra")) }.isFailure)
        assertEquals(full, open().read())
        assertEquals(dusk, full.last())
    }

    @Test
    fun damagedCollectionIsNeverSilentlyOverwritten() = runBlocking {
        open().save(dusk)
        val file = folder.root.listFiles()!!.single()
        file.writeText("[{")
        assertTrue(runCatching { open().save(dusk.copy(name = "New")) }.isFailure)
        assertEquals("[{", file.readText())
    }

    @Test
    fun applyingReplacesOnlyAdjustmentsAndUndoesInOneStep() {
        val session = EditorSession(400, 300, EditHistory())
        session.flip()
        session.applyAdjustments(Adjustments.Neutral.with(AdjustParam.Contrast, 0.5f))
        val previous = session.history.present.recipe
        session.comparing = true
        dusk.applyTo(session)
        assertFalse(session.comparing)
        assertEquals(previous.copy(adjustments = values), session.history.present.recipe)
        session.undo()
        assertEquals(previous, session.history.present.recipe)
    }
}

package app.luma.feature.wardrobe

import app.luma.core.common.Outcome
import app.luma.core.data.api.WardrobeRepository
import app.luma.core.model.OutfitId
import app.luma.core.model.OutfitPiece
import app.luma.feature.wardrobe.data.WardrobeEnvironment
import app.luma.feature.wardrobe.data.fake.InMemoryWardrobeEnvironment
import app.luma.feature.wardrobe.data.fake.WardrobeSamples
import app.luma.feature.wardrobe.outfit.BuilderController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BuilderSaveTest {
    @Test fun renameMarksSavedOutfitDirtyAndUpdatesPreviewSubject() = runTest {
        val env = InMemoryWardrobeEnvironment.sample()
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        try {
            val c = BuilderController(env, scope, WardrobeSamples.BeachEvening, emptyList())
            assertFalse(c.dirty)
            c.name = "Evening edit"
            assertTrue(c.dirty)
            assertEquals("Evening edit", c.generation.subject.title)
        } finally { scope.cancel() }
    }

    @Test fun editsDuringSaveRemainUnsavedAndKeepBuilderOpen() = runTest {
        val sample = InMemoryWardrobeEnvironment.sample()
        val completion = CompletableDeferred<Unit>()
        var savedName: String? = null
        var savedPieces: List<OutfitPiece>? = null
        val repository = object : WardrobeRepository by sample.wardrobe {
            override suspend fun saveOutfit(id: OutfitId?, name: String, pieces: List<OutfitPiece>): Outcome<OutfitId> {
                savedName = name
                savedPieces = pieces
                completion.await()
                return sample.wardrobe.saveOutfit(id, name, pieces)
            }
        }
        val env = object : WardrobeEnvironment by sample { override val wardrobe = repository }
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        try {
            val c = BuilderController(env, scope, null, listOf(WardrobeSamples.LinenShirt, WardrobeSamples.BlueJeans))
            c.name = "First version"
            var navigated = false
            c.save { navigated = true }
            c.remove(WardrobeSamples.BlueJeans)
            c.name = "Second version"
            completion.complete(Unit)
            assertEquals("First version", savedName)
            assertEquals(2, savedPieces!!.size)
            assertTrue(c.dirty)
            assertFalse(c.saving)
            assertFalse(navigated)
            assertNotNull(c.outfitId)
            assertEquals("Second version", c.generation.subject.title)
        } finally { scope.cancel() }
    }
}

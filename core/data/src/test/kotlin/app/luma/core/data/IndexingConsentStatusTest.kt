package app.luma.core.data

import app.luma.core.data.indexing.MlIndexingStatusSource
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.RuntimeSnapshot
import app.luma.core.data.ml.SpaceProgress
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.people.PeopleConsent
import app.luma.core.database.model.KvEntity
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.WaitReason
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SourceSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IndexingConsentStatusTest {
    @Test
    fun declinedFacesDoesNotTurnConsentedVisualUnderstandingOff() = runBlocking {
        withStatus(understanding = true, faces = FaceGroupingConsent.Declined) { source, _, _ ->
            val status = source.awaitStatus()
            assertEquals(null, status.waitingFor)
            assertEquals(understandingSpaces, status.spaces.map { it.space })
            assertEquals(0, status.searchable)
            assertEquals(0, status.percent)
        }
    }

    @Test
    fun unansweredFacesDoesNotTurnConsentedVisualUnderstandingOff() = runBlocking {
        withStatus(understanding = true, faces = null) { source, _, _ ->
            val status = source.awaitStatus()
            assertEquals(null, status.waitingFor)
            assertEquals(understandingSpaces, status.spaces.map { it.space })
        }
    }

    @Test
    fun grantedFacesAreIncludedSeparatelyFromUnderstanding() = runBlocking {
        withStatus(understanding = true, faces = FaceGroupingConsent.Granted) { source, _, _ ->
            val status = source.awaitStatus()
            assertEquals(null, status.waitingFor)
            assertEquals(
                listOf(
                    IndexSpace.Visual,
                    IndexSpace.Text,
                    IndexSpace.Faces,
                    IndexSpace.Objects,
                    IndexSpace.Provenance,
                ),
                status.spaces.map { it.space },
            )
        }
    }

    @Test
    fun disabledUnderstandingWithoutFacesWaitsForConsent() = runBlocking {
        for (faces in listOf(null, FaceGroupingConsent.Declined)) {
            withStatus(understanding = false, faces = faces) { source, _, _ ->
                val status = source.awaitStatus()
                assertEquals(WaitReason.Consent, status.waitingFor)
                assertTrue(status.spaces.isEmpty())
                assertEquals(0, status.searchable)
                assertEquals(0, status.percent)
            }
        }
    }

    @Test
    fun disabledUnderstandingKeepsGrantedFacesActive() = runBlocking {
        withStatus(understanding = false, faces = FaceGroupingConsent.Granted) { source, _, _ ->
            val status = source.awaitStatus()
            assertEquals(null, status.waitingFor)
            assertEquals(listOf(IndexSpace.Faces), status.spaces.map { it.space })
        }
    }

    @Test
    fun finishedPassWithSkipsDoesNotInventSearchablePhotos() = runBlocking {
        val ml =
            object : MlGateway by UnavailableMlGateway() {
                override fun coverage(space: IndexSpace) =
                    flowOf(SpaceProgress(0, 1, pending = 0, scheduled = true))
            }
        withStatus(true, FaceGroupingConsent.Declined, ml, seedVector = false) { source, _, _ ->
            val status = source.awaitStatus { it.spaces.size == 4 && it.spaces.all { row -> row.pending == 0 } }
            assertEquals(IndexingPhase.Complete, status.phase)
            assertEquals(0, status.searchable)
            assertEquals(0, status.percent)
        }
    }

    @Test
    fun declinedFacesDoNotBlockCompletedUnderstandingCounts() = runBlocking {
        val ml =
            object : MlGateway by UnavailableMlGateway() {
                override fun coverage(space: IndexSpace) =
                    flowOf(SpaceProgress(if (space == IndexSpace.Faces) 0 else 1, 1))
            }
        withStatus(true, FaceGroupingConsent.Declined, ml, seedVector = true) { source, _, _ ->
            val status = source.awaitStatus {
                it.spaces.size == 4 && it.spaces.all { row -> row.done == 1 }
            }
            assertEquals(IndexingPhase.Complete, status.phase)
            assertEquals(null, status.waitingFor)
            assertEquals(1, status.searchable)
            assertEquals(100, status.percent)
        }
    }

    @Test
    fun facesOnlyCompletionRetainsFacesCountsWithoutDisabledVisualCoverage() = runBlocking {
        val ml =
            object : MlGateway by UnavailableMlGateway() {
                override fun coverage(space: IndexSpace) =
                    flowOf(SpaceProgress(if (space == IndexSpace.Faces) 1 else 0, 1))
            }
        withStatus(false, FaceGroupingConsent.Granted, ml, seedVector = true) { source, _, _ ->
            val status = source.awaitStatus { it.spaces.singleOrNull()?.done == 1 }
            assertEquals(listOf(IndexSpace.Faces), status.spaces.map { it.space })
            assertEquals(IndexingPhase.Complete, status.phase)
            assertEquals(null, status.waitingFor)
            assertEquals(1, status.searchable)
            assertEquals(100, status.percent)
        }
    }

    @Test
    fun aVectorDropWhileRunningReadsAsARecheckNotABackwardsJump() = runBlocking {
        val ml =
            object : MlGateway by UnavailableMlGateway() {
                override val runtime = flowOf(RuntimeSnapshot(IndexingPhase.Running, null, null))
            }
        withStatus(true, FaceGroupingConsent.Declined, ml, seedVector = true) { source, _, catalog
            ->
            val first = source.awaitStatus { it.searchable == 1 }
            assertFalse(first.progress.rechecking)
            // A space rollback: a new model becomes active with no rows yet, so the searchable
            // count falls while the visible-photo total stays exactly the same.
            catalog.db
                .searchDao()
                .upsertSpace(
                    app.luma.core.database.model.VectorSpaceEntity(
                        space = "image",
                        model = "rolled-back-model",
                        dims = 256,
                        scales = ByteArray(256 * 4),
                        active = true,
                    )
                )
            catalog.db.searchDao().deactivateOtherModels("image", "rolled-back-model")
            val after = source.awaitStatus { it.searchable == 0 }
            assertTrue("a drop with an unchanged total is a re-check", after.progress.rechecking)
            assertEquals(1, after.total)
        }
    }

    @Test
    fun explicitRuntimeWaitReasonsRemainAuthoritative() = runBlocking {
        val snapshots =
            MutableStateFlow(RuntimeSnapshot(IndexingPhase.Waiting, WaitReason.Model, 7))
        val ml =
            object : MlGateway by UnavailableMlGateway() {
                override val runtime = snapshots
            }
        withStatus(false, FaceGroupingConsent.Declined, ml) { source, _, _ ->
            for (reason in WaitReason.entries) {
                snapshots.value = RuntimeSnapshot(IndexingPhase.Waiting, reason, 7)
                val status = source.awaitStatus { it.waitingFor == reason }
                assertEquals(IndexingPhase.Waiting, status.phase)
                assertEquals(7, status.etaMinutes)
            }
        }
    }

    @Test
    fun userPauseIsNotReplacedWithConsentOrCharger() = runBlocking {
        val ml =
            object : MlGateway by UnavailableMlGateway() {
                override val runtime = flowOf(RuntimeSnapshot(IndexingPhase.Paused, null, null))
            }
        withStatus(false, FaceGroupingConsent.Declined, ml) { source, _, _ ->
            val status = source.awaitStatus { it.phase == IndexingPhase.Paused }
            assertEquals(IndexingPhase.Paused, status.phase)
            assertEquals(null, status.waitingFor)
        }
    }

    @Test
    fun settingsAndFacesChangesUpdateTheSameStatusSource() = runBlocking {
        withStatus(false, FaceGroupingConsent.Declined) { source, settings, catalog ->
            assertEquals(WaitReason.Consent, source.awaitStatus().waitingFor)
            settings.set(SettingKeys.AiUnderstandEnabled, true)
            val enabled = source.awaitStatus {
                it.spaces.map { row -> row.space } == understandingSpaces
            }
            assertEquals(null, enabled.waitingFor)
            catalog.db
                .searchDao()
                .putKv(KvEntity(PeopleConsent.KEY, FaceGroupingConsent.Granted.name))
            source.awaitStatus { it.spaces.size == 5 }
            settings.set(SettingKeys.AiUnderstandEnabled, false)
            val facesOnly = source.awaitStatus {
                it.spaces.map { row -> row.space } == listOf(IndexSpace.Faces)
            }
            assertEquals(null, facesOnly.waitingFor)
            catalog.db
                .searchDao()
                .putKv(KvEntity(PeopleConsent.KEY, FaceGroupingConsent.Declined.name))
            val disabled = source.awaitStatus { it.spaces.isEmpty() }
            assertEquals(WaitReason.Consent, disabled.waitingFor)
        }
    }

    private suspend fun withStatus(
        understanding: Boolean,
        faces: FaceGroupingConsent?,
        ml: MlGateway = UnavailableMlGateway(),
        seedVector: Boolean = false,
        block: suspend (MlIndexingStatusSource, SourceSettingsStore, TestCatalog) -> Unit,
    ) {
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                catalog.seed(1)
                if (seedVector) catalog.seedActiveVector()
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                settings.set(SettingKeys.AiUnderstandEnabled, understanding)
                withTimeout(10_000) {
                    settings.observe(SettingKeys.AiUnderstandEnabled).first { it == understanding }
                }
                if (faces != null) {
                    catalog.db.searchDao().putKv(KvEntity(PeopleConsent.KEY, faces.name))
                }
                val source = MlIndexingStatusSource(catalog.db, ml, settings, scope, Dispatchers.IO)
                block(source, settings, catalog)
            } finally {
                job.cancelAndJoin()
            }
        }
    }

    private suspend fun MlIndexingStatusSource.awaitStatus(
        predicate: (IndexingStatus) -> Boolean = { true }
    ): IndexingStatus =
        withTimeout(10_000) {
            status.first { it.total == 1 && it.phase != IndexingPhase.Idle && predicate(it) }
        }

    private companion object {
        val understandingSpaces =
            listOf(IndexSpace.Visual, IndexSpace.Text, IndexSpace.Objects, IndexSpace.Provenance)
    }
}

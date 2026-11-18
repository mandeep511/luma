package app.luma.app.settings

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.futures.SettableFuture
import androidx.work.testing.WorkManagerTestInitHelper
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.work.ModelDownloadWorker
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SourceSettingsStore
import app.luma.feature.settings.ai.SearchWorkPhase
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The health pass (16 Nov ormbg incident): a failed-for-space download re-arms when the condition
 * clears, nothing retried while the condition persists, consent stays authoritative, and two passes
 * can never produce a second worker.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PackHealthTest {
    @get:Rule val temporary = TemporaryFolder()

    // ---- the pure decision ------------------------------------------------------------measured--

    private fun facts(
        phase: SearchWorkPhase = SearchWorkPhase.Failed,
        wanted: Boolean = true,
        verified: Boolean = false,
        updatePending: Boolean = false,
        attempt: Int = 1,
        recordIsShadow: Boolean = false,
        spaceSufficient: Boolean = true,
    ) =
        PackHealthFacts(
            packId = "editing",
            wanted = wanted,
            verified = verified,
            updatePending = updatePending,
            phase = phase,
            attempt = attempt,
            recordIsShadow = recordIsShadow,
            spaceSufficient = spaceSufficient,
            spaceNeededBytes = 176_240_148L,
        )

    @Test
    fun spaceFailureStaysDownWhileSpaceIsShortAndArmsTheMomentItClears() {
        val short = facts(spaceSufficient = false)
        assertEquals(PackHealAction.Leave, packHealAction(short))
        val cleared = facts(spaceSufficient = true)
        assertEquals(
            PackHealAction.Arm(shadow = false, resetBackoff = false),
            packHealAction(cleared),
        )
    }

    @Test
    fun nothingIsRetriedWhileTheConditionPersists() {
        // Backoff-waiting (attempt already counted) with no room: the row states the condition;
        // the pass does not touch the record.
        val inBackoff =
            facts(
                phase = SearchWorkPhase.Enqueued,
                attempt = 3,
                spaceSufficient = false,
            )
        assertEquals(PackHealAction.Leave, packHealAction(inBackoff))
    }

    @Test
    fun backoffResetsOnceTheConditionThatEarnedItHasCleared() {
        val cleared = facts(phase = SearchWorkPhase.Enqueued, attempt = 3)
        assertEquals(
            PackHealAction.Arm(shadow = false, resetBackoff = true),
            packHealAction(cleared),
        )
    }

    @Test
    fun networkIsAConstraintWorkManagerReEvaluatesNotOursToReset() {
        assertEquals(
            PackHealAction.Leave,
            packHealAction(facts(phase = SearchWorkPhase.Blocked)),
        )
    }

    @Test
    fun consentOffArmsNothing() {
        for (phase in SearchWorkPhase.entries) {
            assertEquals(
                "consent is the gate for every phase: $phase",
                PackHealAction.Leave,
                packHealAction(facts(phase = phase, wanted = false)),
            )
        }
    }

    @Test
    fun aCancellationIsAWithdrawalOnlyAConsentTapReArms() {
        assertEquals(
            PackHealAction.Leave,
            packHealAction(facts(phase = SearchWorkPhase.Cancelled)),
        )
    }

    @Test
    fun verifiedAndInFlightRecordsAreLeftAlone() {
        assertEquals(PackHealAction.Leave, packHealAction(facts(verified = true)))
        assertEquals(
            PackHealAction.Leave,
            packHealAction(facts(phase = SearchWorkPhase.Running)),
        )
        // About to run on its own; touching it would only reset progress.
        assertEquals(
            PackHealAction.Leave,
            packHealAction(facts(phase = SearchWorkPhase.Enqueued, attempt = 0)),
        )
    }

    @Test
    fun anUpdateRidesOwnershipButNeverRisksTheWorkingModel() {
        assertEquals(
            PackHealAction.Arm(shadow = true, resetBackoff = false),
            packHealAction(facts(phase = SearchWorkPhase.Missing, updatePending = true)),
        )
        assertEquals(
            PackHealAction.Arm(shadow = true, resetBackoff = false),
            packHealAction(facts(recordIsShadow = true)),
        )
    }

    // ---- the pass over real WorkManager ----------------------------------------measured--

    /**
     * The incident, as it stood on the phone: the editing pack's old revision live (a stale `.ok`
     * marker), ormbg never arrived, the download record long dead. Two passes with room to spare
     * arm exactly one shadow worker — and consent-off search is never armed at all.
     */
    @Test
    fun twoPassesArmOneShadowWorkerForAnOwnedPackAndNeverArmUnconsentedSearch() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val factory =
            object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters,
                ): ListenableWorker =
                    object : ListenableWorker(appContext, workerParameters) {
                        override fun startWork() = SettableFuture.create<Result>()
                    }
            }
        // Re-initializable per test: the plain singleton would leak across Robolectric classes.
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setWorkerFactory(factory).build(),
        )
        val manager = WorkManager.getInstance(context)
        val root = temporary.newFolder("models")
        // Old-revision ownership evidence: the marker names a hash that is not the pin.
        val editing = File(root, ModelCatalog.EditingPack.id)
        editing.mkdirs()
        val ormbg = ModelCatalog.Ormbg
        File(editing, ormbg.name).writeText("old bytes")
        File(editing, ormbg.name + ".ok").writeText("0123456789abcdef")

        val store =
            SourceSettingsStore(
                InMemorySettingsSource(),
                CoroutineScope(Dispatchers.Unconfined),
            )
        val health =
            PackHealth(
                settings = store,
                files = DiskModelPackFiles(root),
                queue = app.luma.app.ai.WorkManagerSearchDownload(context, manager),
                liveRoot = root,
                workManager = { manager },
                freeBytes = { _ -> Long.MAX_VALUE },
            )
        try {
            assertEquals(listOf(ModelCatalog.EditingPack.id), health.pass())

            fun active(packId: String) =
                manager
                    .getWorkInfosForUniqueWork(ModelDownloadWorker.uniqueWork(packId))
                    .get()
                    .filter { !it.state.isFinished }

            val armed = active(ModelCatalog.EditingPack.id)
            assertEquals(1, armed.size)
            assertTrue(ModelDownloadWorker.TAG_SHADOW in armed.single().tags)

            // The same facts again: idempotent by decision (Enqueued, about to run) and by
            // unique-work KEEP. One worker, never a second copy.
            assertEquals(emptyList<String>(), health.pass())
            assertEquals(armed.single().id, active(ModelCatalog.EditingPack.id).single().id)

            // Understanding is off (default store): the search pack is never armed by the pass.
            assertTrue(active(ModelCatalog.SearchPack.id).isEmpty())
        } finally {
            manager.cancelAllWork().result.get()
        }
    }

    @Test
    fun thePassReadsTheSameConsentGateTheCoordinatorOwns() = runBlocking {
        // The search pack heals too, but only through its own consent gate: the same persisted
        // key the setup coordinator reads, mirrored — never a second policy.
        val context = RuntimeEnvironment.getApplication()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder()
                .setWorkerFactory(
                    object : WorkerFactory() {
                        override fun createWorker(
                            appContext: Context,
                            workerClassName: String,
                            workerParameters: WorkerParameters,
                        ): ListenableWorker =
                            object : ListenableWorker(appContext, workerParameters) {
                                override fun startWork() = SettableFuture.create<Result>()
                            }
                    }
                )
                .build(),
        )
        val manager = WorkManager.getInstance(context)
        val root = temporary.newFolder("models")
        val store =
            SourceSettingsStore(InMemorySettingsSource(), CoroutineScope(Dispatchers.Unconfined))
        store.set(SettingKeys.AiUnderstandEnabled, true)
        val health =
            PackHealth(
                settings = store,
                files = DiskModelPackFiles(root),
                queue = app.luma.app.ai.WorkManagerSearchDownload(context, manager),
                liveRoot = root,
                workManager = { manager },
                freeBytes = { _ -> Long.MAX_VALUE },
            )
        try {
            assertTrue(ModelCatalog.SearchPack.id in health.pass())
            val search =
                manager
                    .getWorkInfosForUniqueWork(
                        ModelDownloadWorker.uniqueWork(ModelCatalog.SearchPack.id)
                    )
                    .get()
                    .filter { !it.state.isFinished }
            assertEquals(1, search.size)
            // The default network policy is Wi-Fi-only, exactly as a consent tap would.
            assertEquals(
                androidx.work.NetworkType.UNMETERED,
                search.single().constraints.requiredNetworkType,
            )
        } finally {
            manager.cancelAllWork().result.get()
        }
    }
}

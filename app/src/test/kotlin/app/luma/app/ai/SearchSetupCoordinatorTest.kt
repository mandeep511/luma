package app.luma.app.ai

import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SourceSettingsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/**
 * Exercises consent effects against real persisted preferences and an external durable transport.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchSetupCoordinatorTest {
    private fun TestScope.applicationScope() =
        CoroutineScope(
            backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job])
        )

    @Test
    fun acceptedConsentQueuesEvenWhileIndexingIsSuspended() = runTest {
        val appScope = applicationScope()
        val settings = SourceSettingsStore(InMemorySettingsSource(), appScope)
        val transport = UniqueSearchTransport()
        val indexingStarted = CompletableDeferred<Unit>()
        val setup =
            SearchSetupCoordinator(
                settings,
                transport,
                {
                    indexingStarted.complete(Unit)
                    awaitCancellation()
                },
                appScope,
            )
        setup.start()
        setup.setSearchConsent(true, false)
        runCurrent()
        assertTrue(transport.active)
        assertEquals(false, transport.allowMobile)
        assertTrue(indexingStarted.isCompleted)
    }

    @Test
    fun indexingFailureDoesNotLoseQueuedDownloadOrAcknowledgement() = runTest {
        val appScope = applicationScope()
        val settings = SourceSettingsStore(InMemorySettingsSource(), appScope)
        val transport = UniqueSearchTransport()
        val setup =
            SearchSetupCoordinator(
                settings,
                transport,
                {
                    throw IllegalStateException("catalog unavailable")
                },
                appScope,
            )
        setup.start()
        setup.setSearchConsent(true, false)
        runCurrent()
        assertTrue(transport.active)
        assertTrue(settings.observe(SettingKeys.AiUnderstandEnabled).value)
    }

    @Test
    fun loadedEnabledPreferenceRecoversAfterProcessRestartWithoutDuplicateActiveWork() = runTest {
        val disk = InMemorySettingsSource()
        val transport = UniqueSearchTransport()
        val firstScope = applicationScope()
        val firstStore = SourceSettingsStore(disk, firstScope)
        val first = SearchSetupCoordinator(firstStore, transport, {}, firstScope)
        first.start()
        first.setSearchConsent(true, true)
        runCurrent()
        firstScope.cancel()
        val restoredScope = applicationScope()
        val restored =
            SearchSetupCoordinator(
                SourceSettingsStore(disk, restoredScope),
                transport,
                {},
                restoredScope,
            )
        restored.start()
        restored.start()
        runCurrent()
        assertTrue(transport.active)
        assertEquals(true, transport.allowMobile)
        assertEquals(1, transport.createdWork)
    }

    @Test
    fun defaultOffAndExplicitDenialNeverQueueDownload() = runTest {
        val appScope = applicationScope()
        val settings = SourceSettingsStore(InMemorySettingsSource(), appScope)
        val transport = UniqueSearchTransport()
        val setup = SearchSetupCoordinator(settings, transport, {}, appScope)
        setup.start()
        runCurrent()
        setup.setSearchConsent(false, false)
        runCurrent()
        assertFalse(transport.active)
        assertEquals(0, transport.createdWork)
    }

    @Test
    fun revocationCancelsAndRestartCannotRequeue() = runTest {
        val disk = InMemorySettingsSource()
        val transport = UniqueSearchTransport()
        val firstScope = applicationScope()
        val settings = SourceSettingsStore(disk, firstScope)
        val setup = SearchSetupCoordinator(settings, transport, {}, firstScope)
        setup.start()
        setup.setSearchConsent(true, false)
        setup.setSearchConsent(false, false)
        runCurrent()
        assertFalse(transport.active)
        val creationsAtRevocation = transport.createdWork
        firstScope.cancel()
        val restoredScope = applicationScope()
        SearchSetupCoordinator(
                SourceSettingsStore(disk, restoredScope),
                transport,
                {},
                restoredScope,
            )
            .start()
        runCurrent()
        assertFalse(transport.active)
        assertEquals(creationsAtRevocation, transport.createdWork)
    }

    @Test
    fun navigationCancellationDoesNotCancelAcceptedPersistenceOrEnqueue() = runTest {
        val appScope = applicationScope()
        val settings = SourceSettingsStore(InMemorySettingsSource(), appScope)
        val transport = UniqueSearchTransport().apply { acknowledgement = CompletableDeferred() }
        val setup = SearchSetupCoordinator(settings, transport, {}, appScope)
        setup.start()
        val navigationCall = async { setup.setSearchConsent(true, true) }
        runCurrent()
        assertTrue(settings.observe(SettingKeys.AiUnderstandEnabled).value)
        assertTrue(transport.enqueueEntered.isCompleted)
        assertFalse(navigationCall.isCompleted)
        navigationCall.cancel()
        transport.acknowledgement!!.complete(Unit)
        runCurrent()
        assertTrue(transport.active)
        assertEquals(true, transport.allowMobile)
    }

    @Test
    fun consentAcknowledgementWaitsForDurableTransportAcceptance() = runTest {
        val appScope = applicationScope()
        val settings = SourceSettingsStore(InMemorySettingsSource(), appScope)
        val transport = UniqueSearchTransport().apply { acknowledgement = CompletableDeferred() }
        val setup = SearchSetupCoordinator(settings, transport, {}, appScope)
        setup.start()
        val acceptance = async { setup.setSearchConsent(true, false) }
        runCurrent()
        assertFalse(acceptance.isCompleted)
        assertFalse(transport.active)
        transport.acknowledgement!!.complete(Unit)
        acceptance.await()
        assertTrue(transport.active)
    }

    @Test
    fun externalSettingsDisableCancelsAndPolicyChangeUsesExplicitMobilePermission() = runTest {
        val appScope = applicationScope()
        val settings = SourceSettingsStore(InMemorySettingsSource(), appScope)
        val transport = UniqueSearchTransport()
        val setup = SearchSetupCoordinator(settings, transport, {}, appScope)
        setup.start()
        setup.setSearchConsent(true, false)
        assertEquals(false, transport.allowMobile)
        settings.set(SettingKeys.AiModelDownloads, "any")
        runCurrent()
        assertEquals(true, transport.allowMobile)
        settings.set(SettingKeys.AiUnderstandEnabled, false)
        runCurrent()
        assertFalse(transport.active)
    }

    @Test
    fun revocationDuringSuspendedEnqueueSettlesCancelledWithoutStaleReenqueue() = runTest {
        val appScope = applicationScope()
        val settings = SourceSettingsStore(InMemorySettingsSource(), appScope)
        val transport = UniqueSearchTransport().apply { acknowledgement = CompletableDeferred() }
        val setup = SearchSetupCoordinator(settings, transport, {}, appScope)
        setup.start()
        val acceptance = async { runCatching { setup.setSearchConsent(true, false) } }
        runCurrent()
        settings.set(SettingKeys.AiUnderstandEnabled, false)
        runCurrent()
        transport.acknowledgement!!.complete(Unit)
        assertTrue(acceptance.await().isFailure)
        runCurrent()
        assertFalse(transport.active)
        val count = transport.createdWork
        setup.reconcile()
        runCurrent()
        assertFalse(transport.active)
        assertEquals(count, transport.createdWork)
    }

    @Test
    fun policyChangedDuringEnqueueSettlesOnLatestPersistedRule() = runTest {
        val appScope = applicationScope()
        val settings = SourceSettingsStore(InMemorySettingsSource(), appScope)
        val transport = UniqueSearchTransport().apply { acknowledgement = CompletableDeferred() }
        val setup = SearchSetupCoordinator(settings, transport, {}, appScope)
        setup.start()
        val acceptance = async { setup.setSearchConsent(true, false) }
        runCurrent()
        settings.set(SettingKeys.AiModelDownloads, "any")
        runCurrent()
        transport.acknowledgement!!.complete(Unit)
        acceptance.await()
        runCurrent()
        assertTrue(transport.active)
        assertEquals(true, transport.allowMobile)
        settings.set(SettingKeys.AiModelDownloads, "wifi")
        runCurrent()
        assertEquals(false, transport.allowMobile)
    }

    @Test
    fun restoredSettingsAreLoadedBeforeAnyCancellationOrEnqueue() = runTest {
        val appScope = applicationScope()
        val loaded = CompletableDeferred<Unit>()
        val disk =
            InMemorySettingsSource(
                mapOf(
                    SettingKeys.AiUnderstandEnabled.id to "true",
                    SettingKeys.AiModelDownloads.id to "any",
                )
            )
        val delayed =
            object : app.luma.core.preferences.SettingsSource {
                override val data =
                    kotlinx.coroutines.flow.flow {
                        loaded.await()
                        emitAll(disk.data)
                    }

                override suspend fun edit(block: (MutableMap<String, String?>) -> Unit) =
                    disk.edit(block)
            }
        val transport = UniqueSearchTransport().apply { active = true }
        val setup =
            SearchSetupCoordinator(SourceSettingsStore(delayed, appScope), transport, {}, appScope)
        setup.start()
        runCurrent()
        assertTrue(transport.active)
        assertEquals(0, transport.cancellations)
        assertFalse(transport.enqueueEntered.isCompleted)
        loaded.complete(Unit)
        runCurrent()
        assertTrue(transport.active)
        assertEquals(true, transport.allowMobile)
        assertEquals(0, transport.cancellations)
    }

    @Test
    fun restoredRecoveryDoesNotOverrideSettingsRevocationOrNetworkPolicy() = runTest {
        val appScope = applicationScope()
        val settings = SourceSettingsStore(InMemorySettingsSource(), appScope)
        val transport = UniqueSearchTransport()
        val setup = SearchSetupCoordinator(settings, transport, {}, appScope)
        setup.start()
        setup.setSearchConsent(true, true)
        runCurrent()
        setup.reconcile()
        assertEquals(true, transport.allowMobile)
        settings.set(SettingKeys.AiUnderstandEnabled, false)
        runCurrent()
        setup.reconcile()
        assertFalse(transport.active)
        assertFalse(settings.observe(SettingKeys.AiUnderstandEnabled).value)
    }

    @Test
    fun recoveryUsesPersistedConsentEvenWhenPrecreatedUiFlowsAreStillDefaultOff() = runTest {
        val appScope = applicationScope()
        val disk =
            InMemorySettingsSource(
                mapOf(
                    SettingKeys.AiUnderstandEnabled.id to "true",
                    SettingKeys.AiModelDownloads.id to "any",
                )
            )
        val real = SourceSettingsStore(disk, appScope)
        val delayedUi =
            object : app.luma.core.preferences.SettingsStore by real {
                override fun <T> observe(
                    key: app.luma.core.preferences.SettingKey<T>
                ): kotlinx.coroutines.flow.StateFlow<T> =
                    kotlinx.coroutines.flow.MutableStateFlow(key.decode(null))
            }
        val transport = UniqueSearchTransport()
        val setup = SearchSetupCoordinator(delayedUi, transport, {}, appScope)
        setup.start()
        runCurrent()
        assertTrue(transport.active)
        assertEquals(true, transport.allowMobile)
        setup.setSearchConsent(false, false)
        runCurrent()
        assertFalse(transport.active)
    }

    @Test
    fun revocationBetweenAuthoritativeReadsCannotReenqueueRevokedConsent() = runTest {
        val appScope = applicationScope()
        val disk = InMemorySettingsSource(mapOf(SettingKeys.AiUnderstandEnabled.id to "true"))
        val real = SourceSettingsStore(disk, appScope)
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        var first = true
        val interruptedRead =
            object : app.luma.core.preferences.SettingsStore by real {
                override suspend fun <T> read(key: app.luma.core.preferences.SettingKey<T>): T {
                    if (key.id == SettingKeys.AiModelDownloads.id && first) {
                        first = false
                        entered.complete(Unit)
                        proceed.await()
                    }
                    return real.read(key)
                }
            }
        val transport = UniqueSearchTransport()
        SearchSetupCoordinator(interruptedRead, transport, {}, appScope).start()
        runCurrent()
        assertTrue(entered.isCompleted)
        real.set(SettingKeys.AiUnderstandEnabled, false)
        proceed.complete(Unit)
        runCurrent()
        assertFalse(transport.active)
        assertEquals(0, transport.createdWork)
    }

    @Test
    fun explicitRevocationPersistsEvenWhileOlderEnqueueAcknowledgementIsSuspended() = runTest {
        val appScope = applicationScope()
        val settings = SourceSettingsStore(InMemorySettingsSource(), appScope)
        val transport = UniqueSearchTransport().apply { acknowledgement = CompletableDeferred() }
        val setup = SearchSetupCoordinator(settings, transport, {}, appScope)
        setup.start()
        val acceptance = async { runCatching { setup.setSearchConsent(true, false) } }
        runCurrent()
        val revoke = async { setup.setSearchConsent(false, false) }
        runCurrent()
        try {
            assertFalse(settings.read(SettingKeys.AiUnderstandEnabled))
        } finally {
            transport.acknowledgement!!.complete(Unit)
        }
        assertTrue(acceptance.await().isFailure)
        revoke.await()
        runCurrent()
        assertFalse(transport.active)
    }

    /** External WorkManager substitute: records durable unique work, not coordinator internals. */
    private class UniqueSearchTransport : SearchDownloadTransport {
        var active = false
        var allowMobile: Boolean? = null
        var createdWork = 0
        var cancellations = 0
        var acknowledgement: CompletableDeferred<Unit>? = null
        val enqueueEntered = CompletableDeferred<Unit>()

        override suspend fun ensureQueued(allowMobileData: Boolean) {
            enqueueEntered.complete(Unit)
            acknowledgement?.await()
            if (!active) createdWork++
            active = true
            allowMobile = allowMobileData
        }

        override suspend fun cancel() {
            cancellations++
            active = false
        }
    }
}

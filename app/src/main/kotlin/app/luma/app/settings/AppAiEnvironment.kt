package app.luma.app.settings

import app.luma.app.ai.SearchSetupCoordinator
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.IndexingControl
import app.luma.core.data.api.PeopleRepository
import app.luma.core.ml.api.Ml
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.PersonId
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import app.luma.feature.settings.SearchConsentPort
import app.luma.feature.settings.ai.AiEnvironment
import app.luma.feature.settings.ai.DeleteFaceDataResult
import app.luma.feature.settings.ai.FinishNowResult
import app.luma.feature.settings.ai.HiddenPeopleResult
import app.luma.feature.settings.ai.ModelAction
import app.luma.feature.settings.ai.ModelActionResult
import app.luma.feature.settings.ai.PersonOption
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Settings' real AI actions.
 *
 * - Models come from [ModelPackMonitor] (catalog inventory + verified disk + each pack's unique
 *   WorkManager job + runtime residency), never from a canned list.
 * - People come from [PeopleRepository]; an empty result stays empty.
 * - Finish now checks authoritative consent and the actual charger before dispatching the
 *   foreground index. Starting the service is not the same as finishing inference, and the copy
 *   says so.
 * - Face deletion surfaces the repository's failure instead of claiming success.
 * - Model actions are explicit: nothing is downloaded unless the user taps
 *   Download/Update/Reinstall. The search pack keeps following understanding consent, because its
 *   setup coordinator owns that queue and would cancel a download made while understanding is off.
 */
class AppAiEnvironment(
    private val settings: SettingsStore,
    private val peopleRepository: PeopleRepository,
    private val control: IndexingControl,
    private val monitor: ModelPackMonitor,
    private val ml: Ml,
    private val coordinator: SearchSetupCoordinator,
    scope: CoroutineScope,
) : AiEnvironment {
    override val models = monitor.rows

    override val people =
        peopleRepository
            .observePeople()
            .map { list ->
                list
                    .map { person ->
                        PersonOption(
                            person.id.value.toString(),
                            person.name?.takeIf { name -> name.isNotBlank() } ?: "Unnamed",
                        )
                    }
                    .toImmutableList()
            }
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                emptyList<PersonOption>().toImmutableList(),
            )

    override val me =
        peopleRepository
            .observeMe()
            .map { person ->
                person?.let {
                    PersonOption(
                        it.id.value.toString(),
                        it.name?.takeIf { name -> name.isNotBlank() } ?: "Unnamed",
                    )
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, null)

    override suspend fun setMe(id: String?): Boolean =
        peopleRepository.setMe(id?.toLongOrNull()?.let(::PersonId)) is Outcome.Success

    override suspend fun finishNow(): FinishNowResult {
        val consent = settings.read(SettingKeys.AiUnderstandEnabled)
        val runtime = ml.state.value
        monitor.refresh()
        if (!consent) return FinishNowResult.ConsentOff
        if (!runtime.connected) {
            return FinishNowResult.Failed(
                "Gallery's AI runtime isn't connected yet. Try again in a moment."
            )
        }
        if (!runtime.charging) return FinishNowResult.NeedsCharger
        if (!monitor.verified.value) {
            return FinishNowResult.Failed("The search model isn't on this phone yet.")
        }
        return when (val result = control.finishNow()) {
            is Outcome.Success -> FinishNowResult.Started
            is Outcome.Failure -> FinishNowResult.Failed(message(result.error))
        }
    }

    override suspend fun deleteFaceData(): DeleteFaceDataResult =
        when (
            val result = peopleRepository.setConsent(FaceGroupingConsent.Declined, purge = true)
        ) {
            is Outcome.Success -> DeleteFaceDataResult.Deleted
            is Outcome.Failure -> DeleteFaceDataResult.Failed(message(result.error))
        }

    override fun openHiddenPeople(): HiddenPeopleResult =
        // The People screen owns this list; Settings has no safe route to it yet, so it explains
        // rather than pretending to open a counter.
        HiddenPeopleResult.Unavailable(
            "Hidden people are managed in People. Open People from Explore to review them."
        )

    override suspend fun modelAction(id: String, action: ModelAction): ModelActionResult {
        if (
            id == ModelCatalog.SearchPack.id &&
                action in DOWNLOAD_ACTIONS &&
                !settings.read(SettingKeys.AiUnderstandEnabled)
        ) {
            return ModelActionResult.ConsentOff
        }
        val allowMetered = settings.read(SettingKeys.AiModelDownloads) == "any"
        val result = monitor.modelAction(id, action, allowMetered)
        // Search downloads and a successful repair must also wake indexing. The coordinator keeps
        // authoritative consent and its unique-work policy; it never turns another pack's action
        // into a search download.
        val wakeSearch =
            id == ModelCatalog.SearchPack.id &&
                (result == ModelActionResult.Started || result == ModelActionResult.Verified(true))
        if (wakeSearch) {
            try {
                coordinator.reconcile()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The work is already committed; a later reconcile or app start retries indexing.
            }
        }
        return result
    }

    private fun message(error: LumaError): String =
        when (error) {
            LumaError.AccessRevoked -> "Access was revoked."
            LumaError.SourceUnavailable -> "The library is unavailable right now."
            LumaError.NotFound -> "That data is no longer here."
            LumaError.NoSpace -> "There isn't enough free space."
            is LumaError.Io -> error.message?.takeIf { it.isNotBlank() } ?: "Storage failed."
        }

    private companion object {
        val DOWNLOAD_ACTIONS =
            setOf(
                ModelAction.Download,
                ModelAction.Retry,
                ModelAction.Update,
                ModelAction.Reinstall,
            )
    }
}

/** Routes Settings consent through the application's coordinator and awaits its acknowledgement. */
class CoordinatorSearchConsent(private val coordinator: SearchSetupCoordinator) :
    SearchConsentPort {
    override suspend fun setSearchConsent(enabled: Boolean, allowMobileData: Boolean) =
        coordinator.setSearchConsent(enabled, allowMobileData)
}

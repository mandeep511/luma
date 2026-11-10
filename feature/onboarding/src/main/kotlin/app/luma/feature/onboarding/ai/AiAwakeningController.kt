package app.luma.feature.onboarding.ai

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.feature.onboarding.OnboardingStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/** What is on screen of the consent flow. One value; written only on person-driven steps. */
enum class AiStage {
    Hidden,

    /** The callout anchored to the Search circle (first-run.md 8.1). */
    Invitation,

    /** Sheet 1 of 2 (8.2). */
    SearchSheet,

    /** Sheet 2 of 2 (8.3). */
    FaceSheet,
}

/** One-shot messages for the host's snackbar (copy lives in strings_ai.xml). */
enum class AiMessage {
    /** onb_ai_not_now_snackbar: "Turn it on anytime from Search." */
    TurnOnAnytime,

    /** onb_ai_snack_queued */
    Queued,

    /** Search consent was saved, but durable setup could not be acknowledged. */
    SetupFailed,

    /** onb_ai_snack_wifi */
    WaitsForWifi,

    /** onb_ai_snack_offline */
    WaitsForOnline,

    /** onb_ai_snack_space */
    WaitsForRoom,
}

/** Which sheet 1 variant applies right now (8.2 variants). Pure. */
fun consentVariantOf(env: IndexEnvironment): SearchConsentVariant =
    when {
        env.freeMb > 0 && env.freeMb < env.packMb + IndexProgress.SPACE_MARGIN_MB ->
            SearchConsentVariant.LowStorage
        !env.online -> SearchConsentVariant.Offline
        !env.unmetered -> SearchConsentVariant.MobileData
        else -> SearchConsentVariant.OnWifi
    }

/** Which snackbar follows the last sheet (8.3). Pure. */
fun messageAfterConsent(
    env: IndexEnvironment,
    allowMobileData: Boolean,
    whenRoom: Boolean,
): AiMessage =
    when {
        whenRoom || consentVariantOf(env) == SearchConsentVariant.LowStorage ->
            AiMessage.WaitsForRoom
        !env.online -> AiMessage.WaitsForOnline
        !env.unmetered && !allowMobileData -> AiMessage.WaitsForWifi
        else -> AiMessage.Queued
    }

/**
 * The AI awakening's consent flow (first-run.md 8): invitation, sheet 1, sheet 2, and what each
 * answer writes. Gestures never wait for it: every answer updates [stage] immediately and the sink
 * call runs on [scope] (main-safe suspend calls).
 *
 * Search consent and face consent are separate answers with equal weight. Back and scrim on sheet 2
 * are not an answer (faces stay off, nothing recorded as declined).
 */
@Stable
class AiAwakeningController(
    private val store: OnboardingStore,
    private val sink: AiConsentSink,
    private val scope: CoroutineScope,
    private val environment: () -> IndexEnvironment,
) {
    var stage: AiStage by mutableStateOf(AiStage.Hidden)
        private set

    /** Variant of sheet 1, fixed when it opens (the sheet doesn't reshuffle while it's up). */
    var searchVariant: SearchConsentVariant by mutableStateOf(SearchConsentVariant.OnWifi)
        private set

    private val messageFlow = MutableSharedFlow<AiMessage>(extraBufferCapacity = 4)

    /** Collect in the snackbar host. */
    val messages: SharedFlow<AiMessage> = messageFlow.asSharedFlow()

    private var searchAcceptance: Deferred<Result<Unit>>? = null
    private var gaveUp = false
    private var allowMobileData = false

    /** True once the callout was shown (or consent was answered) on this install. */
    fun inviteShown(): Boolean =
        store.prefs.value?.let { it.aiInviteShown || it.searchConsent != null } ?: true

    /** The invitation timing gave up for this session. */
    fun markGaveUp() {
        gaveUp = true
    }

    val canInvite: Boolean
        get() = !gaveUp && stage == AiStage.Hidden && !inviteShown()

    fun showInvitation() {
        if (!canInvite) return
        store.update { it.copy(aiInviteShown = true) }
        stage = AiStage.Invitation
    }

    /** Not now on the callout: the snackbar, and it never returns. */
    fun invitationNotNow() {
        if (stage != AiStage.Invitation) return
        stage = AiStage.Hidden
        messageFlow.tryEmit(AiMessage.TurnOnAnytime)
    }

    /** The callout was ignored (the person navigated away): Not now without the snackbar. */
    fun invitationIgnored() {
        if (stage == AiStage.Invitation) stage = AiStage.Hidden
    }

    /** Set up on the callout, or "Turn on describe to find" on Search's coverage line. */
    fun openSearchSheet() {
        searchVariant = consentVariantOf(environment())
        allowMobileData = false
        searchAcceptance = null
        store.update { it.copy(aiInviteShown = true) }
        stage = AiStage.SearchSheet
    }

    /** Not now on sheet 1 (also scrim and Back). */
    fun searchNotNow() {
        if (stage != AiStage.SearchSheet) return
        stage = AiStage.Hidden
        store.update { it.copy(searchConsent = false) }
        scope.launch { sink.setSearchConsent(enabled = false, allowMobileData = false) }
        messageFlow.tryEmit(AiMessage.TurnOnAnytime)
    }

    /**
     * Turn on (any variant, including "waits for Wi-Fi" and "when there's room"), or Turn on and
     * use mobile data. Search consent is recorded now; sheet 2 follows.
     */
    fun searchTurnOn(useMobileData: Boolean = false) {
        if (stage != AiStage.SearchSheet) return
        allowMobileData = useMobileData
        store.update { it.copy(searchConsent = true) }
        searchAcceptance = scope.async {
            try {
                sink.setSearchConsent(enabled = true, allowMobileData = useMobileData)
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        stage = AiStage.FaceSheet
    }

    /** One of the two equal answers on sheet 2. */
    fun faceAnswer(granted: Boolean) {
        if (stage != AiStage.FaceSheet) return
        store.update { it.copy(faceConsent = granted) }
        scope.launch { sink.setFaceConsent(granted) }
        finishConsent()
    }

    /** Scrim or Back on sheet 2: not an answer. Faces stay off and nothing is recorded. */
    fun faceDismissed() {
        if (stage != AiStage.FaceSheet) return
        finishConsent()
    }

    private fun finishConsent() {
        stage = AiStage.Hidden
        val whenRoom = searchVariant == SearchConsentVariant.LowStorage
        val acceptance = searchAcceptance
        val mobile = allowMobileData
        scope.launch {
            val accepted = acceptance?.await()
            messageFlow.emit(
                if (accepted?.isSuccess == true)
                    messageAfterConsent(environment(), mobile, whenRoom)
                else AiMessage.SetupFailed
            )
        }
    }

    /**
     * Reinstall with restored consents (12): after the grant, understanding resumes under them with
     * no sheets. Does nothing when Start fresh cleared them.
     */
    fun resumeRestoredConsents() {
        val prefs = store.prefs.value ?: return
        if (prefs.searchConsent != true) return
        store.update { it.copy(aiInviteShown = true) }
        scope.launch {
            try {
                sink.resumeSearchConsent()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                messageFlow.emit(AiMessage.SetupFailed)
            }
        }
        scope.launch { sink.setFaceConsent(prefs.faceConsent == true) }
    }

    /** First run ended with no yes; the runtime stays off until asked. */
    fun firstRunEndedUnasked() {
        if (store.prefs.value?.searchConsent == null) scope.launch { sink.keepOffUntilAsked() }
    }
}

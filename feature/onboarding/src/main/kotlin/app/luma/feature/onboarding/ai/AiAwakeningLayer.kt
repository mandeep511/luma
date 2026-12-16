package app.luma.feature.onboarding.ai

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarTone
import app.luma.feature.onboarding.OnboardingStore
import app.luma.feature.onboarding.R
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.sample

/**
 * The dock search circle's awakening ring plus its accessibility node, in one modifier. Pass it as
 * `LumaRootDock(searchModifier = ...)`. [state] is read only in draw and semantics (see
 * [aiAwakeningRing], [aiRingSemantics]); the dock never recomposes for progress.
 */
fun Modifier.aiSearchRing(state: () -> AiRingState, onSearch: () -> Unit): Modifier =
    aiRingSemantics(state, onSearch).aiAwakeningRing(state)

/**
 * Samples [source] at 4 Hz, maps it to the ring and returns a reader for [aiSearchRing]. The
 * returned lambda reads a `State`, so calling it inside draw or semantics subscribes only there;
 * the composable that calls [rememberAiRingState] recomposes never (it doesn't read the value).
 */
@Composable
fun rememberAiRingState(source: IndexProgressSource): () -> AiRingState {
    val flow = remember(source) { source.progress.ringStates() }
    val initial = remember(source) { ringStateOf(source.progress.value) }
    val state = flow.collectAsState(initial)
    return remember(state) { { state.value } }
}

@Immutable
private data class PillState(
    val moment: Moment,
    val readyCount: Int,
    val total: Int,
    val people: Int?,
)

/**
 * The AI awakening's overlay on All (first-run.md 8, 9.3, 9.5): the invitation callout, the two
 * consent sheets and the ready and done pills. Place it directly above All and the dock, filling
 * the screen; it draws nothing and consumes no touches while idle.
 *
 * Performance: this composable reads [AiAwakeningController.stage] and a pill state, both of which
 * change only on person-driven steps or once-only moments. Progress is never read in composition:
 * the pills sample it at 4 Hz in a `LaunchedEffect` and write one value twice per install.
 *
 * @param signals the grid's live activity (viewport completion time, last touch, scroll, visible
 *   photo count). Read only inside the invitation's polling loop, never in composition. Use
 *   [SystemClock.uptimeMillis] for every time in it.
 * @param inviteEnabled true once All shows the first grid with access (not on the welcome, not on
 *   an access panel). Flipping it off cancels a pending invitation.
 * @param calloutBottom distance from the screen bottom to the callout body's bottom edge: dock top
 *   plus 24dp (104dp at the 412 x 915dp reference).
 * @param pillBottom distance from the screen bottom to the pills (same 104dp).
 * @param peopleCount the people found so far, for the Done pill; read once, at that moment.
 * @param onOpenSearch the pills' action (open the Search root and focus the field).
 * @param onFreeUpSpace launch `Settings.ACTION_INTERNAL_STORAGE_SETTINGS` or
 *   `StorageManager.ACTION_MANAGE_STORAGE`.
 */
@OptIn(FlowPreview::class)
@Composable
fun AiAwakeningLayer(
    controller: AiAwakeningController,
    progress: IndexProgressSource,
    environment: IndexEnvironmentSource,
    store: OnboardingStore,
    signals: () -> InviteSignals,
    inviteEnabled: Boolean,
    onOpenSearch: () -> Unit,
    onPrivacy: () -> Unit,
    onFreeUpSpace: () -> Unit,
    modifier: Modifier = Modifier,
    calloutBottom: Dp = 104.dp,
    pillBottom: Dp = 104.dp,
    pointerFromEnd: Dp = InvitationCalloutDefaults.PointerFromEnd,
    batteryThresholdPercent: Int = 50,
    peopleCount: () -> Int = { 0 },
) {
    // One suspend loop writes one boolean (first-run.md 16.2): the 2.4 s timer is not composition.
    LaunchedEffect(controller, inviteEnabled) {
        if (!inviteEnabled || !controller.canInvite) return@LaunchedEffect
        val decision =
            awaitInviteDecision(
                now = SystemClock::uptimeMillis,
                signals = {
                    val s = signals()
                    s.copy(sheetOpen = s.sheetOpen || controller.stage != AiStage.Hidden)
                },
                shownOnThisInstall = controller.inviteShown(),
            )
        when (decision) {
            InviteDecision.Show -> controller.showInvitation()
            InviteDecision.GiveUp -> controller.markGaveUp()
            InviteDecision.Wait,
            InviteDecision.Never -> Unit
        }
    }
    // Navigating away from All while the callout is up counts as Not now, without the snackbar.
    DisposableEffect(controller) { onDispose { controller.invitationIgnored() } }

    // Ready and Done: each delivered once per install, then persisted.
    var pill by remember { mutableStateOf<PillState?>(null) }
    LaunchedEffect(progress, store) {
        progress.progress.sample(AI_RING_SAMPLE).collect { p ->
            val prefs = store.prefs.value ?: return@collect
            val moment = nextMoment(p, prefs.readyDelivered, prefs.doneDelivered)
            if (moment == Moment.None) return@collect
            store.update {
                if (moment == Moment.Done) it.copy(readyDelivered = true, doneDelivered = true)
                else it.copy(readyDelivered = true)
            }
            pill =
                PillState(
                    moment = moment,
                    readyCount = readyAt(p.accessible),
                    total = p.accessible,
                    people = if (prefs.faceConsent == true) peopleCount() else null,
                )
        }
    }

    val stage = controller.stage
    Box(modifier.fillMaxSize()) {
        if (inviteEnabled && stage == AiStage.Invitation) {
            InvitationCallout(
                onNotNow = controller::invitationNotNow,
                onSetUp = controller::openSearchSheet,
                modifier =
                    Modifier.align(Alignment.BottomEnd)
                        .padding(end = InvitationCalloutDefaults.EndMargin, bottom = calloutBottom),
                pointerFromEnd = pointerFromEnd,
            )
        }

        // Sized once per opening: the sheet doesn't reshuffle while the person reads it.
        val env = remember(stage) { environment.environment.value }
        SearchConsentSheet(
            visible = stage == AiStage.SearchSheet,
            variant = controller.searchVariant,
            onTurnOn = { controller.searchTurnOn(useMobileData = false) },
            onNotNow = controller::searchNotNow,
            packMb = env.packMb,
            freeMb = env.freeMb,
            batteryThresholdPercent = batteryThresholdPercent,
            onUseMobileData = { controller.searchTurnOn(useMobileData = true) },
            onFreeUpSpace = onFreeUpSpace,
            onPrivacy = onPrivacy,
        )
        FaceConsentSheet(
            visible = stage == AiStage.FaceSheet,
            onDontUseFaces = { controller.faceAnswer(granted = false) },
            onTurnOnFaceGroups = { controller.faceAnswer(granted = true) },
            onDismissRequest = controller::faceDismissed,
        )

        val shown = pill
        if (shown != null && stage == AiStage.Hidden) {
            val pillModifier = Modifier.align(Alignment.BottomCenter).padding(bottom = pillBottom)
            when (shown.moment) {
                Moment.Ready ->
                    SearchReadyPill(
                        readyCount = shown.readyCount,
                        onTryIt = {
                            pill = null
                            onOpenSearch()
                        },
                        modifier = pillModifier,
                        onTimeout = { pill = null },
                    )
                Moment.Done ->
                    SearchDonePill(
                        total = shown.total,
                        people = shown.people,
                        onSearch = {
                            pill = null
                            onOpenSearch()
                        },
                        modifier = pillModifier,
                        onTimeout = { pill = null },
                    )
                Moment.None -> Unit
            }
        }
        AiConsentFeedback(
            controller,
            Modifier.align(Alignment.BottomCenter).padding(bottom = pillBottom),
        )
    }
}

/** Consumes each acknowledged event once; screen recreation never replays a past snackbar. */
@Composable
internal fun AiConsentFeedback(controller: AiAwakeningController, modifier: Modifier = Modifier) {
    val host = remember { LumaSnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(controller, resources) {
        controller.messages.collect { message ->
            val text =
                when (message) {
                    AiMessage.TurnOnAnytime -> R.string.onb_ai_not_now_snackbar
                    AiMessage.Queued -> R.string.onb_ai_snack_queued
                    AiMessage.SetupFailed -> R.string.onb_ai_snack_setup_failed
                    AiMessage.WaitsForWifi -> R.string.onb_ai_snack_wifi
                    AiMessage.WaitsForOnline -> R.string.onb_ai_snack_offline
                    AiMessage.WaitsForRoom -> R.string.onb_ai_snack_space
                }
            host.show(
                resources.getString(text),
                tone =
                    if (message == AiMessage.SetupFailed) LumaSnackbarTone.Error
                    else LumaSnackbarTone.Neutral,
            )
        }
    }
    LumaSnackbarHost(host, modifier.navigationBarsPadding())
}

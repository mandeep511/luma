package app.luma.feature.wardrobe.generation

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.common.Outcome
import app.luma.core.model.ApiFormat
import app.luma.core.model.GenCandidate
import app.luma.core.model.GenError
import app.luma.core.model.GenEvent
import app.luma.core.model.GenPlan
import app.luma.core.model.GenerationResult
import app.luma.core.model.ProviderId
import app.luma.core.model.ReferencePhoto
import app.luma.designsystem.component.LumaReferenceStatus
import app.luma.feature.wardrobe.WardrobeFormat
import app.luma.feature.wardrobe.data.QueuedPreview
import app.luma.feature.wardrobe.data.WardrobeEnvironment
import app.luma.feature.wardrobe.reference.ReferenceUi
import app.luma.feature.wardrobe.reference.referenceUi
import app.luma.feature.wardrobe.ui.WardrobeMessage
import app.luma.feature.wardrobe.ui.WardrobeMessages
import kotlin.math.abs
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** One row of the method list (spec screen 19, generation-providers.md 4.2). */
@Immutable
data class MethodOption(
    val candidate: GenCandidate,
    val title: String,
    /**
     * Status as a second line: "OpenRouter · about $0.04 · ~20 s", "Unavailable on this device".
     */
    val supporting: String,
    /** Selectable (provider available for this request without the reference question). */
    val enabled: Boolean,
    val local: Boolean,
    /** Online provider while offline: disabled, but the request can be queued. */
    val offline: Boolean,
    /** Takes the garments but not garments plus the reference. */
    val referenceUnsupported: Boolean,
)

enum class SheetStep {
    Hidden,
    /** Generation choice (screen 19). */
    Choice,
    /** The one-time detailed disclosure for this provider and input class. */
    Disclosure,
    /** Estimate above the ask threshold, or the monthly cap would be crossed. */
    Cost,
    /** Retry (screen 20): same settings or a different method, with the reference row. */
    Retry,
}

enum class RunPhase {
    Waiting,
    Sending,
    Working,
}

/** A way out of a failed or interrupted run (generation-providers.md 4.2 matrix). */
@Immutable
sealed interface Recovery {
    val label: String

    data object TryAgain : Recovery {
        override val label = "Try again"
    }

    data object UseThisPhone : Recovery {
        override val label = "Use this phone instead"
    }

    data object WaitForConnection : Recovery {
        override val label = "Wait for connection"
    }

    data class TryProvider(val candidate: GenCandidate) : Recovery {
        override val label = "Try ${candidate.providerName}"
    }

    data object TryWithoutReference : Recovery {
        override val label = "Try without reference"
    }

    data object ChooseAnotherMethod : Recovery {
        override val label = "Use another provider"
    }

    /** Handled by the screen (back to the builder). */
    data object EditSelection : Recovery {
        override val label = "Edit selection"
    }

    /** Handled by the screen (settings deep link). */
    data class OpenSettings(val key: String, override val label: String) : Recovery

    /** Handled by the screen (external browser). */
    data class OpenUrl(val url: String, override val label: String) : Recovery

    data object Dismiss : Recovery {
        override val label = "Not now"
    }
}

@Immutable
sealed interface RunState {
    data object Idle : RunState

    data class Running(
        val providerName: String,
        /** "Sending 3 cutouts and your reference to OpenRouter" (4.7). */
        val indicator: String,
        val sendingReference: Boolean,
        val phase: RunPhase,
        /** Past 20 s: "Still working. This can take a minute." */
        val slow: Boolean,
        /** Partial image from a streaming provider; shown soft under the collage. */
        val partialKey: String?,
    ) : RunState

    data class Done(val result: GenerationResult) : RunState

    data class Failed(val message: String, val actions: ImmutableList<Recovery>) : RunState
}

/**
 * Generation for one subject (an outfit or a single item): the choice sheet, the one-time
 * disclosure, the cost ask, the run and its recovery. One per screen; the include choice is
 * remembered for that outfit's retries.
 *
 * Performance: progress is a float state read in draw only ([progress]); everything else changes a
 * few times per run. The service emits at most 4 Hz and writes below a 1% step are dropped. Nothing
 * here blocks: every service call is main-safe.
 */
@Stable
class GenerationController(
    private val env: WardrobeEnvironment,
    private val scope: CoroutineScope,
    subject: GenSubject,
    val messages: WardrobeMessages = WardrobeMessages(),
) {
    var subject: GenSubject by mutableStateOf(subject)
        private set

    var references: List<ReferencePhoto> by mutableStateOf(emptyList())
        private set

    /** Include the reference in this request ("Show it on you"). */
    var include: Boolean by mutableStateOf(false)
        private set

    private var includeTouched = false

    var sheet: SheetStep by mutableStateOf(SheetStep.Hidden)
        private set

    var options: ImmutableList<MethodOption> by mutableStateOf(persistentListOf())
        private set

    var selected: ProviderId? by mutableStateOf(null)
        private set

    var planning: Boolean by mutableStateOf(false)
        private set

    /** None of the configured models takes garments plus the reference. */
    var noReferenceModel: Boolean by mutableStateOf(false)
        private set

    var run: RunState by mutableStateOf(RunState.Idle)
        private set

    /** False after "Dismiss (continue in background)"; the job keeps running. */
    var progressVisible: Boolean by mutableStateOf(true)
        private set

    private val fraction = mutableFloatStateOf(0f)

    /** 0..1, read it in draw ([androidx.compose.ui.graphics.graphicsLayer] or a progress bar). */
    val progress: () -> Float = { fraction.floatValue }

    var indeterminate: Boolean by mutableStateOf(true)
        private set

    var stage: String? by mutableStateOf(null)
        private set

    /** This subject's queued preview, if any ("Preview queued · waits for Wi-Fi"). */
    var queued: QueuedPreview? by mutableStateOf(null)
        private set

    private var formats: Map<ProviderId, ApiFormat> = emptyMap()
    private var lastPlan: GenPlan? = null
    private var lastCandidate: GenCandidate? = null
    private var override: GenCandidate? = null
    private var job: Job? = null
    private var planJob: Job? = null

    private val referenceDerived = derivedStateOf {
        val r = run
        val sending = r is RunState.Running && r.sendingReference && r.phase != RunPhase.Working
        val unsupported = include && selectedOption?.referenceUnsupported == true
        referenceUi(
            references,
            env.nowMillis(),
            env.prefs.referenceUpdateAfterMonths.value,
            sending = sending,
            unsupported = unsupported,
        )
    }

    /** Chip and sheet state for this request. */
    val reference: ReferenceUi
        get() = referenceDerived.value

    val selectedOption: MethodOption?
        get() = options.firstOrNull { it.candidate.provider == selected }

    /** The reference actually goes with this request. */
    val sendsReference: Boolean
        get() = include && reference.usable && selectedOption?.referenceUnsupported != true

    val resultLabel: String
        get() = GenerationRequests.resultLabel(subject, sendsReference)

    val uploadSummary: String
        get() {
            val o = selectedOption
            return GenerationRequests.uploadSummary(
                subject.items.count { it.cover != null },
                sendsReference,
                o?.candidate?.providerName,
                local = o?.local == true,
            )
        }

    /** Generate (or queue) is possible with the current choices. */
    val canProceed: Boolean
        get() {
            val o = selectedOption ?: return false
            if (planning) return false
            if (include && reference.usable && o.referenceUnsupported) return false
            return o.enabled || o.offline
        }

    /**
     * "Queue for when I'm online" replaces "Generate preview" while the chosen provider is offline.
     */
    val queues: Boolean
        get() = selectedOption?.offline == true

    init {
        scope.launch {
            env.references.observeReferences().collect { list ->
                references = list
                if (!includeTouched) {
                    include =
                        env.prefs.includeReferenceByDefault.value &&
                            referenceUi(
                                    list,
                                    env.nowMillis(),
                                    env.prefs.referenceUpdateAfterMonths.value,
                                )
                                .usable
                }
                if (sheet != SheetStep.Hidden) replan()
            }
        }
        scope.launch {
            env.queue.observe().collect { list ->
                val s = this@GenerationController.subject
                queued = list.firstOrNull {
                    if (s is GenSubject.Outfit && s.id != null) it.outfitId == s.id
                    else it.title == s.title
                }
            }
        }
    }

    fun updateSubject(s: GenSubject) {
        if (s == subject) return
        subject = s
        if (sheet != SheetStep.Hidden) replan()
    }

    fun openChoice() {
        override = null
        sheet = SheetStep.Choice
        replan()
    }

    fun openRetry() {
        sheet = SheetStep.Retry
        replan()
    }

    fun dismissSheet() {
        sheet = SheetStep.Hidden
    }

    fun updateInclude(value: Boolean) {
        if (value == include) return
        include = value
        includeTouched = true
        replan()
    }

    fun select(provider: ProviderId) {
        override = null
        selected = provider
    }

    /** "Choose another model": the next method that takes garments plus the reference. */
    fun chooseAnotherModel() {
        val next = options.firstOrNull { it.enabled && !it.referenceUnsupported }
        if (next != null) {
            selected = next.candidate.provider
            noReferenceModel = false
        } else {
            noReferenceModel = true
        }
    }

    /** "Make a flat-lay instead": leaves the reference out of this request, deliberately. */
    fun makeWithoutReference() = updateInclude(false)

    private fun replan() {
        planJob?.cancel()
        planJob = scope.launch {
            planning = true
            if (formats.isEmpty()) {
                formats = env.generation.observeProviders().first().associate { it.id to it.format }
            }
            val s = subject
            val refs = references
            val without = env.generation.plan(GenerationRequests.build(s, refs, false))
            val withRef =
                if (include && reference.usable)
                    env.generation.plan(GenerationRequests.build(s, refs, true))
                else null
            lastPlan = withRef ?: without
            options = buildOptions(without, withRef)
            noReferenceModel = false
            val current = selected
            if (
                current == null || options.none { it.candidate.provider == current && it.enabled }
            ) {
                selected =
                    (options.firstOrNull { it.enabled } ?: options.firstOrNull { it.offline })
                        ?.candidate
                        ?.provider
            }
            planning = false
        }
    }

    private fun buildOptions(without: GenPlan, withRef: GenPlan?): ImmutableList<MethodOption> {
        var firstRemote = true
        return (withRef ?: without)
            .candidates
            .map { c ->
                val base = without.candidates.firstOrNull { it.provider == c.provider } ?: c
                val local =
                    formats[c.provider] == ApiFormat.OnDevice || GenerationRequests.isLocal(c)
                val offline = !local && GenerationRequests.isOffline(base)
                val refUnsupported =
                    withRef != null && c.blockedReason != null && base.blockedReason == null
                val title =
                    when {
                        local -> "On this phone"
                        firstRemote -> "Use online generation".also { firstRemote = false }
                        else -> "Online with ${c.providerName}"
                    }
                val e = c.estimate
                val time = WardrobeFormat.duration(e.secondsMin, e.secondsMax)
                val supporting =
                    when {
                        local && base.blockedReason != null -> "Unavailable on this device"
                        offline -> "You're offline"
                        base.blockedReason != null -> base.blockedReason!!
                        refUnsupported -> "This model can't use a reference"
                        local ->
                            listOfNotNull("Free", time?.let { "$it, uses battery" })
                                .joinToString(" · ")
                        else ->
                            listOfNotNull(
                                    c.providerName,
                                    WardrobeFormat.estimate(e.costMin, e.costMax),
                                    time,
                                )
                                .joinToString(" · ")
                    }
                MethodOption(
                    candidate = c,
                    title = title,
                    supporting = supporting,
                    enabled = base.blockedReason == null && !offline,
                    local = local,
                    offline = offline,
                    referenceUnsupported = refUnsupported,
                )
            }
            .toImmutableList()
    }

    private fun chosen(): GenCandidate? = override ?: selectedOption?.candidate

    /** Primary action of the sheet: steps through disclosure and cost, then runs or queues. */
    fun proceed() {
        if (!canProceed && override == null) return
        val c = chosen() ?: return
        when (sheet) {
            SheetStep.Choice,
            SheetStep.Retry,
            SheetStep.Hidden ->
                when {
                    c.disclosure.needsConfirmation -> sheet = SheetStep.Disclosure
                    c.needsCostConfirmation -> sheet = SheetStep.Cost
                    else -> launchOrQueue(c)
                }
            SheetStep.Disclosure ->
                scope.launch {
                    when (val r = env.generation.confirmDisclosure(c)) {
                        is Outcome.Success ->
                            if (c.needsCostConfirmation) sheet = SheetStep.Cost
                            else launchOrQueue(c)
                        is Outcome.Failure -> {
                            sheet = SheetStep.Choice
                            messages.post("Couldn't save your choice. Try again.")
                        }
                    }
                }
            SheetStep.Cost -> launchOrQueue(c)
        }
    }

    /**
     * "Same settings (new variation)": a new seed bypasses the cache; asks cost again if billed.
     */
    fun retrySame() {
        val plan = lastPlan ?: return
        val c = lastCandidate ?: chosen() ?: return
        scope.launch {
            val request =
                GenerationRequests.build(
                    subject,
                    references,
                    plan.request.includesReference,
                    seed = env.nowMillis(),
                )
            val fresh = env.generation.plan(request)
            val next = fresh.candidates.firstOrNull { it.provider == c.provider } ?: return@launch
            lastPlan = fresh
            override = next
            sheet = SheetStep.Hidden
            when {
                next.disclosure.needsConfirmation -> sheet = SheetStep.Disclosure
                next.needsCostConfirmation -> sheet = SheetStep.Cost
                else -> start(fresh, next)
            }
        }
    }

    private fun launchOrQueue(c: GenCandidate) {
        val plan = lastPlan ?: return
        if (
            GenerationRequests.isOffline(c) || selectedOption?.offline == true && override == null
        ) {
            enqueue(plan, c)
        } else {
            start(plan, c)
        }
    }

    private fun enqueue(plan: GenPlan, c: GenCandidate) {
        sheet = SheetStep.Hidden
        run = RunState.Idle
        scope.launch {
            when (env.queue.enqueue(subject.title, plan, c)) {
                is Outcome.Success ->
                    messages.post(
                        WardrobeMessage(
                            text =
                                if (env.prefs.queueOnWifiOnly.value)
                                    "Preview queued · waits for Wi-Fi"
                                else "Preview queued · sends when you're online",
                            actionLabel = "Change",
                            settingsKey = "gen.queue_network",
                        )
                    )
                is Outcome.Failure -> messages.post("Couldn't queue this preview.")
            }
        }
    }

    fun cancelQueued() {
        val q = queued ?: return
        scope.launch { env.queue.cancel(q.id) }
    }

    private fun start(plan: GenPlan, c: GenCandidate) {
        sheet = SheetStep.Hidden
        job?.cancel()
        lastPlan = plan
        lastCandidate = c
        override = null
        fraction.floatValue = 0f
        indeterminate = true
        stage = null
        progressVisible = true
        val sendsRef = plan.request.includesReference
        val cutouts =
            plan.request.inputs.size -
                plan.request.inputs.count { it is app.luma.core.model.GenInput.Reference }
        run =
            RunState.Running(
                providerName = c.providerName,
                indicator =
                    if (formats[c.provider] == ApiFormat.OnDevice) "Making it on this phone"
                    else GenerationRequests.indicator(cutouts, sendsRef, c.providerName),
                sendingReference = sendsRef,
                phase = RunPhase.Waiting,
                slow = false,
                partialKey = null,
            )
        job = scope.launch {
            val slow = launch {
                delay(SLOW_MILLIS)
                (run as? RunState.Running)?.let { run = it.copy(slow = true) }
            }
            try {
                env.generation.generate(plan, c).collect { e -> onEvent(e, plan, c) }
            } finally {
                slow.cancel()
            }
        }
    }

    private fun setFraction(f: Float) {
        val v = f.coerceIn(0f, 1f)
        if (abs(v - fraction.floatValue) >= 0.01f || v == 1f) fraction.floatValue = v
    }

    private fun phase(p: RunPhase) {
        val r = run as? RunState.Running ?: return
        if (r.phase != p) run = r.copy(phase = p)
    }

    private fun onEvent(e: GenEvent, plan: GenPlan, c: GenCandidate) {
        when (e) {
            is GenEvent.Queued -> phase(RunPhase.Waiting)
            is GenEvent.Uploading -> {
                phase(RunPhase.Sending)
                val f = e.progress.fraction
                if (f != null) {
                    indeterminate = false
                    setFraction(f * UPLOAD_SHARE)
                }
            }
            is GenEvent.Working -> {
                phase(RunPhase.Working)
                val f = e.fraction
                if (f != null) {
                    if (indeterminate) indeterminate = false
                    setFraction(UPLOAD_SHARE + (1f - UPLOAD_SHARE) * f)
                }
                if (e.stage != stage) stage = e.stage
            }
            is GenEvent.Preview -> {
                val r = run as? RunState.Running ?: return
                if (r.partialKey != e.imageKey) run = r.copy(partialKey = e.imageKey)
            }
            is GenEvent.FallbackSuggested -> {
                run =
                    RunState.Failed(
                        message(e.error, c),
                        persistentListOf(
                            Recovery.TryProvider(e.next),
                            Recovery.TryAgain,
                            Recovery.Dismiss,
                        ),
                    )
                job?.cancel()
            }
            is GenEvent.Done -> {
                setFraction(1f)
                run = RunState.Done(e.result)
                if (!progressVisible) {
                    progressVisible = true
                    messages.post(WardrobeMessage("Your ${subject.title} preview is ready"))
                }
            }
            is GenEvent.Failed ->
                run =
                    if (e.error == GenError.Cancelled) RunState.Idle
                    else
                        RunState.Failed(
                            message(e.error, c),
                            recoveries(e.error, e.retryable, plan, c),
                        )
        }
    }

    private fun message(error: GenError, c: GenCandidate): String {
        val name = c.providerName
        return when (error) {
            GenError.Offline -> "Connection lost."
            is GenError.Timeout -> "$name didn't respond."
            GenError.AuthFailed -> "$name rejected the key."
            is GenError.NeedsVerification -> error.hint
            is GenError.NoCredit -> "$name balance is too low."
            is GenError.RateLimited -> "$name is busy right now."
            is GenError.ContentRefused -> "This provider declined this image set."
            is GenError.Unsupported -> "Pick a model that accepts several images."
            is GenError.BadResponse,
            is GenError.Server -> "$name didn't respond."
            GenError.SpendCapReached -> "You've reached your monthly limit."
            GenError.Cancelled -> "Cancelled."
        }
    }

    private fun recoveries(
        error: GenError,
        retryable: Boolean,
        plan: GenPlan,
        c: GenCandidate,
    ): ImmutableList<Recovery> {
        val phone = options.firstOrNull { it.local && it.enabled }
        val next = options.firstOrNull {
            !it.local &&
                it.enabled &&
                it.candidate.provider != c.provider &&
                !(plan.request.includesReference && it.referenceUnsupported)
        }
        val list = buildList {
            when (error) {
                GenError.Offline -> {
                    if (phone != null) add(Recovery.UseThisPhone)
                    add(Recovery.TryAgain)
                    add(Recovery.WaitForConnection)
                }
                is GenError.Timeout,
                is GenError.BadResponse,
                is GenError.Server -> {
                    next?.let { add(Recovery.TryProvider(it.candidate)) }
                    if (phone != null) add(Recovery.UseThisPhone)
                    if (retryable || error is GenError.Timeout) add(Recovery.TryAgain)
                }
                GenError.AuthFailed,
                is GenError.NeedsVerification ->
                    add(Recovery.OpenSettings("gen.providers", "Open provider settings"))
                is GenError.NoCredit -> {
                    error.topUpUrl?.let { add(Recovery.OpenUrl(it, "Open ${c.providerName}")) }
                    add(Recovery.ChooseAnotherMethod)
                }
                is GenError.RateLimited -> add(Recovery.TryAgain)
                is GenError.ContentRefused -> {
                    if (plan.request.includesReference) add(Recovery.TryWithoutReference)
                    if (subject is GenSubject.Outfit) add(Recovery.EditSelection)
                }
                is GenError.Unsupported -> add(Recovery.ChooseAnotherMethod)
                GenError.SpendCapReached ->
                    add(Recovery.OpenSettings("gen.monthly_cap", "Change limit"))
                GenError.Cancelled -> Unit
            }
            add(Recovery.Dismiss)
        }
        return list.toImmutableList()
    }

    /**
     * Runs a recovery the controller owns; screen-owned ones (settings, URL, edit) return false.
     */
    fun perform(r: Recovery): Boolean {
        when (r) {
            Recovery.TryAgain -> {
                val plan = lastPlan ?: return true
                val c = lastCandidate ?: return true
                start(plan, c)
            }
            Recovery.UseThisPhone -> {
                val phone = options.firstOrNull { it.local && it.enabled } ?: return true
                selected = phone.candidate.provider
                override = null
                run = RunState.Idle
                proceed()
            }
            Recovery.WaitForConnection -> {
                val plan = lastPlan ?: return true
                val c = lastCandidate ?: return true
                enqueue(plan, c)
            }
            is Recovery.TryProvider -> {
                selected = r.candidate.provider
                override = r.candidate
                run = RunState.Idle
                proceed()
            }
            Recovery.TryWithoutReference -> {
                run = RunState.Idle
                updateInclude(false)
                sheet = SheetStep.Choice
            }
            Recovery.ChooseAnotherMethod -> {
                run = RunState.Idle
                openChoice()
            }
            Recovery.Dismiss -> run = RunState.Idle
            Recovery.EditSelection,
            is Recovery.OpenSettings,
            is Recovery.OpenUrl -> return false
        }
        return true
    }

    /** Cancel keeps the collage and the selection; the provider may still charge (OpenAI-kind). */
    fun cancel() {
        val c = lastCandidate
        job?.cancel()
        job = null
        run = RunState.Idle
        val note =
            if (c != null && formats[c.provider] == ApiFormat.OpenAiCompatible)
                "Cancelled. The provider may still charge."
            else "Cancelled"
        messages.post(note)
    }

    /** "Dismiss": the run continues; a quiet notice arrives when it is ready. */
    fun hideProgress() {
        progressVisible = false
    }

    /** Back to the collage after a result (Collage tab or "Done"). */
    fun clearResult() {
        if (run is RunState.Done || run is RunState.Failed) run = RunState.Idle
    }

    fun saveToLibrary(result: GenerationResult) {
        scope.launch {
            when (env.generation.saveToLibrary(result.renderKey)) {
                is Outcome.Success -> messages.post("Saved to your library")
                is Outcome.Failure -> messages.post("Couldn't save the preview.")
            }
        }
    }

    /** "Remove reference" from the sheet: short Undo; the file is purged after the snackbar. */
    fun removeReference(photo: ReferencePhoto) {
        app.luma.feature.wardrobe.reference.ReferenceActions(env, scope, messages).remove(photo)
    }

    /** The reference sheet's state for display only (sending makes it read-only). */
    val referenceReadOnly: Boolean
        get() = reference.status == LumaReferenceStatus.Sending

    private companion object {
        const val SLOW_MILLIS = 20_000L
        const val UPLOAD_SHARE = 0.2f
    }
}

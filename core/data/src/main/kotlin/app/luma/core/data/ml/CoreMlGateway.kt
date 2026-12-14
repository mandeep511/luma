package app.luma.core.data.ml

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import app.luma.core.data.analysis.AnalysisPaging
import app.luma.core.data.cutout.CutoutAvailabilityPolicy
import app.luma.core.data.cutout.CutoutGeometry
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.BulkItem
import app.luma.core.ml.api.BulkOrigin
import app.luma.core.ml.api.BulkPlan
import app.luma.core.ml.api.DetectKind
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.HintLease
import app.luma.core.ml.api.ImageVectorPage
import app.luma.core.ml.api.Ml
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.ModelPresence
import app.luma.core.ml.api.Priority
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.api.SupersessionKey
import app.luma.core.ml.api.UnavailableReason
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.models.SlotIds
import app.luma.core.ml.space.FileSpaceJournal
import app.luma.core.ml.space.SpaceState
import app.luma.core.ml.space.VectorSpaceStore
import app.luma.core.model.IndexSpace
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.NormPoint
import app.luma.core.model.NormRect
import app.luma.core.model.SearchUnavailable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Main-safe data adapter for the real ML process API. Repository requests are consent-gated;
 * catalog plans are bounded to 256 assets and runtime status is coarse. Region/garment vectors and
 * durable result streams await corresponding runtime contracts.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
open class CoreMlGateway(
    private val ml: Ml,
    private val control: app.luma.core.ml.api.MlControl,
    private val context: android.content.Context,
    private val dao: app.luma.core.database.dao.MediaDao,
    private val search: app.luma.core.database.dao.SearchDao,
    private val refs: app.luma.core.ml.client.AssetRefResolver,
    private val settings: app.luma.core.preferences.SettingsStore,
    @app.luma.core.common.ApplicationScope private val scope: kotlinx.coroutines.CoroutineScope,
) : MlGateway {
    /**
     * The lease of the last SearchLikely warm. `Ml.hint`'s default lease is short (3 s); a cold
     * engine init has been measured at ~1.7 s on CPU after a focus warm, but a cold GPU path can
     * take much longer, and cancelling the load halfway is exactly the "never embeds" failure.
     */
    private val indexingCommands = OptimisticIndexingCommands(scope)
    private val catalogReconcileMutex = kotlinx.coroutines.sync.Mutex()

    private val searchWarmLock = Any()
    private var searchWarm: HintLease? = null
    private var searchWarmUntilNanos = 0L

    /**
     * The space publication record, written by the `:ml` process under `noBackupFilesDir`. Both
     * processes share the file, so the catalog side reads the same durable boundary instead of
     * carrying a second copy of "which space is live". Reads are cached for one second: a query
     * asks on every semantic phase, and the record changes at most a few times per migration.
     */
    private val spaceJournal = FileSpaceJournal.under(context.noBackupFilesDir)

    @Volatile private var cachedSpace: SemanticSpace = SemanticSpace.Unknown

    @Volatile private var cachedSpaceAtNanos: Long = 0L

    @Volatile private var spaceRead: Boolean = false

    init {
        scope.launch {
            settings.awaitLoaded()
            var previous: app.luma.core.ml.api.IndexPolicy? = null
            var previousReadText: Boolean? = null
            val power =
                combine(
                    settings.observe(app.luma.core.preferences.SettingKeys.AiBatteryFloor),
                    settings.observe(app.luma.core.preferences.SettingKeys.AiChargingOnly),
                    settings.observe(app.luma.core.preferences.SettingKeys.AiAnticipate),
                    settings.observe(app.luma.core.preferences.SettingKeys.AiKeepGoingAway),
                ) { battery, charging, anticipate, background ->
                    app.luma.core.ml.api.IndexPolicy(
                        battery,
                        charging,
                        anticipate,
                        backgroundEnabled = background,
                    )
                }
            val consent =
                combine(
                    settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled),
                    settings.observe(app.luma.core.preferences.SettingKeys.AiFaces),
                    settings.observe(app.luma.core.preferences.SettingKeys.AiReadText),
                ) { understanding, faces, readText ->
                    Triple(understanding, faces, readText)
                }
            combine(power, consent) { policy, enabled ->
                    // Read-text is not part of IndexPolicy, but a change must re-open the plan so
                    // the runtime seeds (or stops seeding) the OCR roots.
                    policy.copy(
                        understandingEnabled = enabled.first,
                        facesEnabled = enabled.second,
                    ) to enabled.third
                }
                .distinctUntilChanged()
                .collectLatest { (policy, readText) ->
                    val prior = previous
                    val priorReadText = previousReadText
                    previous = policy
                    previousReadText = readText
                    // Arm durable work before touching the runtime. Planning walks the whole
                    // library over binder, and when that call was slow or the `:ml` process was
                    // frozen, this collector never reached schedule() — so background indexing
                    // was not scheduled at all and the queue sat still until the app reopened.
                    if (policy.understandingEnabled) {
                        app.luma.core.ml.work.IndexScheduler.schedule(
                            context,
                            ml.state.value.firstIndexDone,
                            policy,
                        )
                    } else {
                        // Consent off cancels the drain *and* its watchdog: a delayed successor or
                        // a periodic re-arm would otherwise keep waking `:ml` for work the user
                        // switched off.
                        app.luma.core.ml.work.IndexScheduler.stop(context)
                    }
                    runCatching { control.setIndexPolicy(policy) }
                    if (policy.understandingEnabled) {
                        if (
                            prior?.understandingEnabled != true ||
                                (policy.facesEnabled && prior?.facesEnabled != true) ||
                                (readText && priorReadText != true)
                        )
                            kotlinx.coroutines.withTimeoutOrNull(PLAN_TIMEOUT_MS) {
                                enqueueLibraryIndex()
                            }
                    }
                }
        }
    }

    private suspend fun currentPolicy(): app.luma.core.ml.api.IndexPolicy {
        settings.awaitLoaded()
        return app.luma.core.ml.api.IndexPolicy(
            batteryThresholdPercent =
                settings.observe(app.luma.core.preferences.SettingKeys.AiBatteryFloor).value,
            onlyWhileCharging =
                settings.observe(app.luma.core.preferences.SettingKeys.AiChargingOnly).value,
            speculationEnabled =
                settings.observe(app.luma.core.preferences.SettingKeys.AiAnticipate).value,
            understandingEnabled =
                settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled).value,
            facesEnabled = settings.observe(app.luma.core.preferences.SettingKeys.AiFaces).value,
            backgroundEnabled =
                settings.observe(app.luma.core.preferences.SettingKeys.AiKeepGoingAway).value,
        )
    }

    override fun semanticSearchEnabled(): Boolean =
        settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled).value

    override suspend fun embedText(text: String, supersede: String?): Embedding {
        if (!settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled).value)
            return Embedding.Unavailable(SearchUnavailable.IndexNotStarted)
        if (!semanticSpace().readable) {
            // Only an unknown or unreadable space is unrankable. A rebuild keeps answering from the
            // active space: the query encoder is pinned to that space's backend, so `Rebuilding`
            // does not black out search for the length of a drain.
            return Embedding.Unavailable(SearchUnavailable.Rebuilding)
        }
        // The runtime client has no deadline of its own. A cold `:ml` that is still replaying its
        // ledger, or an admission that never resolves, must surface as contention rather than
        // hanging the caller (a debug probe ANR'd for 60 s with no line in the log).
        val r: MlResult<app.luma.core.ml.api.Vector> =
            withTimeoutOrNull(ENCODE_BOUND_MS) {
                ml.run(
                    MlTask.EmbedText(text, dims = DIMS),
                    priority = Priority.Interactive,
                    supersede = supersede?.let(::SupersessionKey),
                )
            }
                ?: run {
                    android.util.Log.i(
                        "LumaSearch",
                        "text encode bounded out after ${ENCODE_BOUND_MS}ms",
                    )
                    return Embedding.Unavailable(SearchUnavailable.RuntimeBusy)
                }
        return when (r) {
            is MlResult.Ok -> Embedding.Ok(r.value.toFloatArray(), MODEL_TEXT)
            is MlResult.Unavailable ->
                Embedding.Unavailable(
                    when (r.reason) {
                        UnavailableReason.Restarting -> {
                            android.util.Log.i(
                                "LumaSearch",
                                "text encode unavailable=Restarting (contention)",
                            )
                            SearchUnavailable.Restarting
                        }
                        UnavailableReason.Throttled -> {
                            android.util.Log.i(
                                "LumaSearch",
                                "text encode unavailable=Throttled (contention)",
                            )
                            SearchUnavailable.Throttled
                        }
                        UnavailableReason.Superseded -> {
                            android.util.Log.i(
                                "LumaSearch",
                                "text encode unavailable=Superseded (contention)",
                            )
                            SearchUnavailable.RuntimeBusy
                        }
                        // Withheld on purpose: the corpus is being rebuilt (or paused), so no
                        // query may be ranked against it.
                        UnavailableReason.Rebuilding -> SearchUnavailable.Rebuilding
                        UnavailableReason.DeviceUnsupported -> SearchUnavailable.DeviceUnsupported
                        UnavailableReason.Disabled -> SearchUnavailable.IndexNotStarted
                        UnavailableReason.ModelAbsent,
                        UnavailableReason.ModelDownloading -> SearchUnavailable.ModelMissing
                        else -> {
                            android.util.Log.i(
                                "LumaSearch",
                                "text encode unavailable=${r.reason}",
                            )
                            SearchUnavailable.ModelMissing
                        }
                    }
                )
            is MlResult.Failed -> {
                // A runtime failure is not contention. Log the cause the `:ml` process sent
                // (class and message) and say so honestly instead of "busy".
                android.util.Log.w(
                    "LumaSearch",
                    "text encode failed code=${r.error.code}: ${r.error.message}",
                )
                Embedding.Unavailable(SearchUnavailable.RuntimeError)
            }
        }
    }

    override suspend fun embedRegion(
        mediaId: MediaId,
        region: NormBox?,
        supersede: String?,
    ): Embedding {
        if (!settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled).value)
            return Embedding.Unavailable(SearchUnavailable.IndexNotStarted)
        // Same fail-closed space rule as a text query: a vector produced in another space is never
        // ranked against the stored corpus.
        if (!semanticSpace().readable) return Embedding.Unavailable(SearchUnavailable.Rebuilding)
        val r: MlResult<app.luma.core.ml.api.Vector> =
            try {
                withTimeoutOrNull(ENCODE_BOUND_MS) {
                    ml.run(
                        MlTask.EmbedImage(
                            asset = AssetId(mediaId.value),
                            region = region?.toNormRect(),
                            dims = DIMS,
                        ),
                        priority = Priority.Interactive,
                        supersede = supersede?.let(::SupersessionKey),
                    )
                }
                    ?: run {
                        android.util.Log.i(
                            "LumaSearch",
                            "image encode bounded out after ${ENCODE_BOUND_MS}ms",
                        )
                        return Embedding.Unavailable(SearchUnavailable.RuntimeBusy)
                    }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                android.util.Log.e(
                    "LumaSearch",
                    "image encode threw type=${t.javaClass.simpleName}",
                )
                return Embedding.Unavailable(SearchUnavailable.RuntimeFailure)
            }
        return when (r) {
            is MlResult.Ok -> Embedding.Ok(r.value.toFloatArray(), MODEL_TEXT)
            is MlResult.Unavailable ->
                Embedding.Unavailable(
                    when (r.reason) {
                        UnavailableReason.Restarting -> SearchUnavailable.Restarting
                        UnavailableReason.Throttled -> SearchUnavailable.Throttled
                        UnavailableReason.Superseded -> SearchUnavailable.RuntimeBusy
                        UnavailableReason.Rebuilding -> SearchUnavailable.Rebuilding
                        UnavailableReason.OutOfScope,
                        UnavailableReason.NotIndexed -> SearchUnavailable.ReferenceUnavailable
                        UnavailableReason.DeviceUnsupported,
                        UnavailableReason.NotSupported -> SearchUnavailable.DeviceUnsupported
                        UnavailableReason.Disabled -> SearchUnavailable.IndexNotStarted
                        UnavailableReason.ModelAbsent,
                        UnavailableReason.ModelDownloading -> SearchUnavailable.ModelMissing
                    }
                )
            is MlResult.Failed -> {
                android.util.Log.w(
                    "LumaSearch",
                    "image encode failed code=${r.error.code}: ${r.error.message}",
                )
                Embedding.Unavailable(SearchUnavailable.RuntimeError)
            }
        }
    }

    /**
     * SearchLikely is a residency hint, not a task: it raises P(use) for the text encoder and
     * starts the load. The lease is kept (and renewed while Search stays open) so the load is not
     * cancelled by a 3 s expiry in the middle of a cold engine init; closing/renewing is the only
     * thing that ends a hinted load early.
     */
    override fun hintSearchLikely() = warmTextEncoder()

    override fun warmTextEncoder() {
        if (!settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled).value)
            return
        // A warm that opens an engine the query cannot use is a 24 s GPU open for nothing.
        if (semanticSpace().state != SemanticSpaceState.Active) return
        synchronized(searchWarmLock) {
            val now = System.nanoTime()
            val live = searchWarm
            if (live != null && now < searchWarmUntilNanos) {
                // A second focus event while Search is open must not start a second climb.
                runCatching { live.renew(SEARCH_WARM_TTL) }
            } else {
                runCatching { live?.close() }
                searchWarm = ml.hint(Hint.SearchLikely, SEARCH_WARM_TTL)
            }
            searchWarmUntilNanos = now + SEARCH_WARM_TTL.inWholeNanoseconds
        }
    }

    override fun textEncoderState(): TextEncoderState {
        if (!settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled).value)
            return TextEncoderState.Missing
        val state = ml.state.value
        // A disconnected runtime is restarting, not loading: let the encode report that reason
        // (RuntimeBusy is reserved for exactly this kind of genuine contention).
        if (!state.connected) return TextEncoderState.Missing
        val residency =
            state.residency.firstOrNull { it.slot == SEMANTIC_SLOT }
                // Connected but no published snapshot yet: loading is the honest state.
                ?: return TextEncoderState.Preparing
        return when {
            // "Ready" means this query can encode now. The engine is open from Prepared onwards;
            // Hot only adds the warm-up, and demanding that last step made a tight memory budget
            // (another model pinned above Mapped) starve every query even though the encoder
            // worked.
            residency.level.ordinal >= ResidencyLevel.Prepared.ordinal -> TextEncoderState.Ready
            residency.level == ResidencyLevel.Absent -> TextEncoderState.Missing
            else -> TextEncoderState.Preparing
        }
    }

    /**
     * The durable space publication record. Fail closed: an unreadable record is [Rebuilding],
     * never "active with an unknown space" — that would let a query rank against whatever is warm.
     */
    override fun semanticSpace(): SemanticSpace {
        val now = System.nanoTime()
        if (spaceRead && now - cachedSpaceAtNanos < SPACE_CACHE_NANOS) return cachedSpace
        val next =
            try {
                val record = spaceJournal.read()
                if (record == null) {
                    // No record yet (fresh install, or a runtime that predates the space model).
                    SemanticSpace.Unknown
                } else {
                    SemanticSpace(
                        state =
                            if (record.state == SpaceState.Active) SemanticSpaceState.Active
                            else SemanticSpaceState.Rebuilding,
                        storeId = VectorSpaceStore.id(record.writeSpace),
                        token =
                            "${record.state}|${record.active.marker()}|" +
                                record.writeSpace.marker(),
                    )
                }
            } catch (t: Throwable) {
                android.util.Log.w("LumaSpace", "space record unreadable; refusing semantics", t)
                SemanticSpace(SemanticSpaceState.Rebuilding, null, "unreadable", readable = false)
            }
        cachedSpace = next
        cachedSpaceAtNanos = now
        spaceRead = true
        return next
    }

    override fun semanticSpaceUpdates(): Flow<SemanticSpace> =
        kotlinx.coroutines.flow
            .flow {
                while (true) {
                    emit(semanticSpace())
                    kotlinx.coroutines.delay(SPACE_POLL_MILLIS)
                }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    /**
     * One photo, one Visual item, viewport (C1) origin. Consent and verified model presence are
     * checked first; the faces switch is deliberately not consulted, so whole-image understanding
     * stays independent of People. [UnderstandImageResult.Accepted] is a queue fact only.
     */
    override suspend fun understandImage(mediaId: MediaId): UnderstandImageResult {

        // Authoritative read: the UI cache may still hold the value from before a Settings change.
        if (!settings.read(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled))
            return UnderstandImageResult.ConsentOff
        if (!verifiedSearchPack()) return UnderstandImageResult.ModelMissing
        if (!ml.state.value.connected) return UnderstandImageResult.RuntimeUnavailable
        val row =
            withContext(Dispatchers.IO) { dao.byId(mediaId.value) }
                ?: return UnderstandImageResult.OutOfScope
        if (row.accessible != 1 || row.hidden != 0 || row.kind != 0)
            return UnderstandImageResult.OutOfScope
        val ref =
            refs.resolve(listOf(AssetId(mediaId.value))).firstOrNull()
                ?: return UnderstandImageResult.OutOfScope
        return try {
            ml.enqueueBulk(
                BulkPlan(
                    items = listOf(BulkItem(ref, 0)),
                    spaces = setOf(IndexSpace.Visual),
                    origin = BulkOrigin.Viewport,
                )
            )
            UnderstandImageResult.Accepted
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            UnderstandImageResult.Failed
        }
    }

    /**
     * Committed identity in `kv_state` (`model:revision`) for the row's current revision. A marker
     * from an older revision is not evidence for this photo, and hidden/deleted rows never count.
     */
    override fun observeImageIndexed(mediaId: MediaId): Flow<Boolean> {
        val key = MlResultsBridge.identityKey(mediaId.value)
        return search
            .observeKv(key)
            .map { identity ->
                if (identity == null) false
                else {
                    val row = dao.byId(mediaId.value)
                    // The identity is written with the space's store id, so a vector from a space
                    // that is no longer active does not count as "indexed" for this photo.
                    val storeId =
                        semanticSpace().storeId ?: app.luma.core.ml.api.ImageVectorPage.MODEL
                    row != null &&
                        row.accessible == 1 &&
                        row.hidden == 0 &&
                        row.kind == 0 &&
                        identity == "$storeId:${row.revision}"
                }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)
    }

    /** Disk evidence only: a complete `.part` is not a verified pack. Runs off the main thread. */
    protected open suspend fun verifiedSearchPack(): Boolean =
        withContext(Dispatchers.IO) {
            ModelPackManager(File(context.filesDir, "models")).isVerified(ModelCatalog.SearchPack)
        }

    override suspend fun readPhotoText(
        mediaId: MediaId,
        revision: Long,
    ): app.luma.core.model.CommittedText? =
        withContext(Dispatchers.IO) {
            settings.awaitLoaded()
            fun allowed() =
                settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled).value &&
                    settings.observe(app.luma.core.preferences.SettingKeys.AiReadText).value
            suspend fun current(): Boolean =
                dao.byId(mediaId.value)?.let {
                    it.accessible == 1 && it.hidden == 0 && it.kind == 0 && it.revision == revision
                } == true
            if (!allowed() || !current()) return@withContext null
            val result =
                ml.run(
                    MlTask.Ocr(AssetId(mediaId.value), emptySet()),
                    priority = Priority.Interactive,
                    deadline = 3.seconds,
                    supersede = SupersessionKey("viewer.ocr"),
                )
            if (result !is MlResult.Ok || !result.value.complete || !allowed() || !current())
                return@withContext null
            val lines =
                result.value.blocks.map {
                    app.luma.core.model.OcrLine(it.text, it.box, it.confidence)
                }
            app.luma.core.model.CommittedText(lines.joinToString("\n") { it.text }, null, lines)
        }

    override fun setAppVisible(visible: Boolean) {
        control.signal(app.luma.core.ml.api.UiSignal.AppVisible(visible))
        // The user can choose to work only while Gallery is open. A hidden worker ends that
        // window as paused, so returning must re-arm it without clearing the explicit Pause.
        if (
            visible &&
                !settings.observe(app.luma.core.preferences.SettingKeys.AiKeepGoingAway).value
        ) {
            resumeBackgroundIndexing()
        }
    }

    override fun setScreenOn(on: Boolean) {
        control.signal(app.luma.core.ml.api.UiSignal.ScreenOn(on))
    }

    override fun signal(signal: app.luma.core.ml.api.UiSignal) {
        control.signal(signal)
    }

    override fun resumeBackgroundIndexing() {
        scope.launch {
            val policy = currentPolicy()
            if (policy.understandingEnabled) {
                app.luma.core.ml.work.IndexScheduler.schedule(
                    context,
                    ml.state.value.firstIndexDone,
                    policy,
                )
            }
        }
    }

    override suspend fun detectFaces(mediaId: MediaId): List<FaceDetection>? =
        if (!settings.observe(app.luma.core.preferences.SettingKeys.AiFaces).value) null
        else
            when (
                val r =
                    ml.run(
                        MlTask.Detect(AssetId(mediaId.value), DetectKind.Faces),
                        priority = Priority.Visible,
                    )
            ) {
                is MlResult.Ok ->
                    r.value.map { d ->
                        FaceDetection(
                            box = NormBox(d.box.left, d.box.top, d.box.right, d.box.bottom),
                            quality = d.score,
                            sizePx = 0,
                            frontal = true,
                            sharp = true,
                            occluded = false,
                            embedding = null,
                        )
                    }
                else -> null
            }

    override suspend fun detectGarments(
        mediaId: MediaId,
        visible: Boolean,
    ): List<GarmentDetection>? =
        if (!settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled).value) null
        else
            when (
                val r =
                    ml.run(
                        MlTask.Detect(AssetId(mediaId.value), DetectKind.Garments),
                        priority = if (visible) Priority.Visible else Priority.Bulk,
                    )
            ) {
                is MlResult.Ok ->
                    r.value.map { d ->
                        GarmentDetection(
                            box = NormBox(d.box.left, d.box.top, d.box.right, d.box.bottom),
                            category = d.label,
                            score = d.score,
                            wearerFaceBox = null,
                            vector = null,
                        )
                    }
                else -> null
            }

    override suspend fun embedGarment(mediaId: MediaId, box: NormBox): FloatArray? = null

    /**
     * The facts the owner meets as "too warm / not enough battery / the model isn't here", read
     * before anything is queued. Measured only: a thermal status at/above SEVERE or a battery below
     * the user's floor refuses — the 10-second forecast is **not** a gate, because a C0 query is
     * served at the same forecast and the scheduler preempts the drain for the cutout too, so a
     * forecast-only refusal would be a different answer to the same conditions. A phone with no
     * cutout model on it says *that* instead: both cutout slots registered and Absent is measured
     * proof the pack never arrived, named before any runtime roundtrip can mislabel it as
     * contention or a cancelled job. Unknown readings are [Ready]; refusing on a reading we could
     * not take would be a worse lie than trying.
     */
    override suspend fun cutoutAvailability(): CutoutAvailability =
        withContext(Dispatchers.Default) {
            val state = ml.state.value
            if (state.connected) {
                // Measured residency only. Both cutout slots registered and Absent means the pack
                // never arrived; anything less certain (disconnected, only one slot published)
                // stays Ready and lets the runtime's own ModelMissing answer speak.
                val cutoutSlots = state.residency.filter { it.slot in CUTOUT_SLOTS }
                if (
                    cutoutSlots.size == CUTOUT_SLOTS.size &&
                        cutoutSlots.all { it.level == ResidencyLevel.Absent }
                ) {
                    return@withContext CutoutAvailability.ModelMissing
                }
            }
            val power = context.getSystemService(PowerManager::class.java)
            val status = runCatching { power?.currentThermalStatus }.getOrNull()
            val percent = batteryPercent()
            val floor = settings.observe(app.luma.core.preferences.SettingKeys.AiBatteryFloor).value
            CutoutAvailabilityPolicy.decide(
                thermalStatus = status,
                batteryPercent = percent,
                floorPercent = floor,
                severeThermalStatus = PowerManager.THERMAL_STATUS_SEVERE,
            )
        }

    /** Sticky battery broadcast; cheap, no receiver registration, null when unavailable. */
    private fun batteryPercent(): Int? {
        val intent =
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return null
        return (level * 100 / scale).coerceIn(0, 100)
    }

    override fun holdMatteWarm(): AutoCloseable? {
        val state = ml.state.value
        if (!state.connected) return null
        // One model at a time beside the embedder: warming the 176 MB matte while a query engine is
        // resident either evicts it or doubles the working set. The affordance simply does not
        // appear; the explicit long-press may still load it because the user asked.
        val semantic = state.residency.firstOrNull { it.slot == SEMANTIC_SLOT }
        if (semantic != null && semantic.level.ordinal > ResidencyLevel.Mapped.ordinal) return null
        return runCatching { ml.hint(Hint.MatteLikely, MATTE_HINT_TTL) }.getOrNull()
    }

    /**
     * Interactive cutout. Catalog scope and bounds are checked off the main thread, then exactly
     * one encoder prepare and one prompt (or one automatic matte). The alpha is copied out of the
     * read-only mask buffer on IO and the bbox/coverage are measured there; nothing scans a mask on
     * the UI thread.
     *
     * No consent gate: this is a direct, on-device action on a photo the user is looking at, and
     * the original file is untouched. Model presence is still authoritative: a missing pack is
     * [SubjectCutoutFailure.ModelMissing], never a fabricated mask.
     */
    override suspend fun segmentSubject(
        mediaId: MediaId,
        point: NormPoint?,
        supersedeKey: String?,
    ): SubjectCutoutResult {
        if (!ml.state.value.connected)
            return SubjectCutoutResult.Failure(SubjectCutoutFailure.RuntimeUnavailable)
        val row =
            withContext(Dispatchers.IO) { dao.byId(mediaId.value) }
                ?: return SubjectCutoutResult.Failure(SubjectCutoutFailure.OutOfScope)
        if (row.accessible != 1 || row.hidden != 0)
            return SubjectCutoutResult.Failure(SubjectCutoutFailure.OutOfScope)
        if (row.kind != 0) return SubjectCutoutResult.Failure(SubjectCutoutFailure.Video)
        if (row.widthPx <= 0 || row.heightPx <= 0)
            return SubjectCutoutResult.Failure(SubjectCutoutFailure.OutOfScope)
        if (row.widthPx.toLong() * row.heightPx > MAX_CUTOUT_SOURCE_PIXELS)
            return SubjectCutoutResult.Failure(SubjectCutoutFailure.TooLarge)
        val key = supersedeKey?.let(::SupersessionKey)
        val asset = AssetId(mediaId.value)
        val mask: app.luma.core.ml.api.Mask?
        val source: SubjectCutoutSource
        if (point == null) {
            source = SubjectCutoutSource.Automatic
            mask =
                when (
                    val r =
                        ml.run(
                            MlTask.SubjectMatte(asset),
                            // C1: the automatic matte is "visible work one gesture away", not a
                            // user-waiting C0 job. A long-press preempts it; the hint gives up at
                            // its own 2 s cutoff and never stalls the viewer.
                            priority = Priority.Visible,
                            deadline = CUTOUT_DEADLINE,
                        )
                ) {
                    is MlResult.Ok -> r.value
                    is MlResult.Unavailable -> return unavailable(r.reason)
                    is MlResult.Failed ->
                        return SubjectCutoutResult.Failure(SubjectCutoutFailure.Failed)
                }
        } else {
            source = SubjectCutoutSource.Point
            val prepare =
                when (
                    val r =
                        ml.run(
                            MlTask.SegmentPrepare(asset),
                            priority = Priority.Interactive,
                            deadline = CUTOUT_DEADLINE,
                            supersede = key,
                        )
                ) {
                    is MlResult.Ok -> r.value
                    is MlResult.Unavailable -> return unavailable(r.reason)
                    is MlResult.Failed ->
                        return SubjectCutoutResult.Failure(SubjectCutoutFailure.Failed)
                }
            mask =
                when (
                    val r =
                        ml.run(
                            MlTask.SegmentPoint(
                                prepare,
                                listOf(
                                    app.luma.core.ml.api.Prompt.Point(
                                        point.x.coerceIn(0f, 1f),
                                        point.y.coerceIn(0f, 1f),
                                        positive = true,
                                    )
                                ),
                            ),
                            priority = Priority.Interactive,
                            deadline = CUTOUT_DEADLINE,
                            supersede = key,
                        )
                ) {
                    is MlResult.Ok -> r.value
                    is MlResult.Unavailable ->
                        return when (r.reason) {
                            UnavailableReason.NotIndexed ->
                                SubjectCutoutResult.Failure(SubjectCutoutFailure.SessionLost)
                            else -> unavailable(r.reason)
                        }
                    is MlResult.Failed ->
                        return SubjectCutoutResult.Failure(SubjectCutoutFailure.Failed)
                }
        }
        return withContext(Dispatchers.Default) {
            val width = mask.width
            val height = mask.height
            if (width <= 0 || height <= 0 || width * height > MAX_MASK_PIXELS)
                return@withContext SubjectCutoutResult.Failure(SubjectCutoutFailure.TooLarge)
            val alpha = ByteArray(width * height)
            mask.alpha.duplicate().get(alpha)
            val coverage = CutoutGeometry.coverage(alpha, width, height)
            val bbox = CutoutGeometry.boundingBox(alpha, width, height)
            if (
                bbox == null ||
                    coverage < MIN_SUBJECT_COVERAGE ||
                    coverage > MAX_SUBJECT_COVERAGE ||
                    bbox.width * bbox.height < MIN_SUBJECT_BBOX_AREA
            )
                return@withContext SubjectCutoutResult.Failure(SubjectCutoutFailure.NoSubject)
            if (point != null && !CutoutGeometry.contains(alpha, width, height, point))
                return@withContext SubjectCutoutResult.Failure(SubjectCutoutFailure.NoSubject)
            SubjectCutoutResult.Ok(
                mediaId = mediaId,
                revision = row.revision,
                width = width,
                height = height,
                alpha = alpha,
                bbox = bbox,
                contour = CutoutGeometry.contour(alpha, width, height),
                coverage = coverage,
                score = mask.score,
                // No slot on this build reports a calibrated confidence. The suggestion path checks
                // this flag, so a hardcoded 1f matte score is never presented as certainty.
                calibrated = false,
                source = source,
            )
        }
    }

    private fun unavailable(reason: UnavailableReason): SubjectCutoutResult =
        SubjectCutoutResult.Failure(
            when (reason) {
                UnavailableReason.ModelAbsent,
                UnavailableReason.ModelDownloading,
                UnavailableReason.NotSupported -> SubjectCutoutFailure.ModelMissing
                UnavailableReason.OutOfScope -> SubjectCutoutFailure.OutOfScope
                UnavailableReason.DeviceUnsupported,
                UnavailableReason.Restarting,
                UnavailableReason.Disabled -> SubjectCutoutFailure.RuntimeUnavailable
                UnavailableReason.Throttled -> SubjectCutoutFailure.Throttled
                UnavailableReason.Superseded -> SubjectCutoutFailure.Cancelled
                UnavailableReason.NotIndexed -> SubjectCutoutFailure.SessionLost
                UnavailableReason.Rebuilding -> SubjectCutoutFailure.RuntimeUnavailable
            }
        )

    override fun coverage(space: IndexSpace): Flow<SpaceProgress> =
        ml.coverage(space)
            .map {
                SpaceProgress(
                    done = it.done,
                    pending = if (it.total > 0) it.pending else null,
                    scheduled = it.complete && it.pending == 0,
                    total = it.total,
                    modelMissing =
                        when (it.model) {
                            ModelPresence.Missing -> true
                            ModelPresence.OnDisk -> false
                            ModelPresence.Unknown -> null
                        },
                )
            }
            .distinctUntilChanged()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun imageVectorUpdates(): Flow<List<VectorUpdate>> =
        kotlinx.coroutines.flow
            .flow {
                settings.awaitLoaded()
                emitAll(
                    settings
                        .observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled)
                        .flatMapLatest { enabled ->
                            if (!enabled) kotlinx.coroutines.flow.emptyFlow()
                            else
                                kotlinx.coroutines.flow.flow {
                                    var cursor = app.luma.core.ml.api.ImageVectorCursor()
                                    // Binder traffic is a battery/lifecycle cost: Android killed
                                    // this app for
                                    // "excessive binder traffic during cached" when this loop
                                    // drained pages as
                                    // fast as the runtime produced them. Idle backs off to 10 s; a
                                    // delivered
                                    // page still yields briefly so the service is never hammered.
                                    var idleMs = 1_000L
                                    while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                                        // A WorkManager window permits quiet background delivery.
                                        // Between windows a cached process must leave Binder alone.
                                        app.luma.core.ml.work.IndexResultAccess.awaitReadable()
                                        val page = ml.imageVectorPage(cursor)
                                        if (page == null || page.cursor == cursor) {
                                            kotlinx.coroutines.delay(idleMs)
                                            idleMs = (idleMs * 2).coerceAtMost(10_000L)
                                            continue
                                        }
                                        idleMs = 1_000L
                                        check(
                                            page.cursor.sequence > cursor.sequence ||
                                                (page.cursor.sequence == cursor.sequence &&
                                                    page.cursor.asset > cursor.asset)
                                        )
                                        check(
                                            page.records.size <=
                                                app.luma.core.ml.api.ImageVectorPage.MAX_RECORDS
                                        )
                                        if (
                                            !settings
                                                .observe(
                                                    app.luma.core.preferences.SettingKeys
                                                        .AiUnderstandEnabled
                                                )
                                                .value
                                        )
                                            break
                                        if (
                                            app.luma.core.ml.api.ImageVectorPage.isSupportedStoreId(
                                                page.model
                                            ) && page.records.isNotEmpty()
                                        )
                                            emit(
                                                page.records.map {
                                                    VectorUpdate(
                                                        MediaId(it.asset.value),
                                                        page.model,
                                                        it.vector,
                                                        it.revision,
                                                    )
                                                }
                                            )
                                        // Process/consent restart replays from zero, so a transport
                                        // handoff is never an acknowledgement.
                                        cursor = page.cursor
                                        // Never drain a backlog as fast as the runtime can produce
                                        // it: that
                                        // burst is what Android called "excessive binder traffic
                                        // during cached".
                                        kotlinx.coroutines.delay(
                                            when {
                                                !app.luma.core.ml.work.IndexResultAccess.visible ->
                                                    1_000L
                                                page.records.isEmpty() -> 500L
                                                else -> 150L
                                            }
                                        )
                                    }
                                }
                        }
                )
            }
            .flowOn(kotlinx.coroutines.Dispatchers.IO)
            .buffer(0)

    /**
     * OCR results the runtime committed. Gated by the same master consent as indexing plus the
     * "Read text in photos" setting; when either turns off the collector ends and nothing new is
     * written (existing text is kept, it is the user's own data).
     *
     * TODO(policy): `AiTextLanguages` has no script mapping in the page contract yet, so it is not
     *   applied here. Do not pretend partial language support.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun ocrUpdates(): Flow<List<OcrUpdate>> =
        kotlinx.coroutines.flow
            .flow {
                settings.awaitLoaded()
                emitAll(
                    combine(
                            settings.observe(
                                app.luma.core.preferences.SettingKeys.AiUnderstandEnabled
                            ),
                            settings.observe(app.luma.core.preferences.SettingKeys.AiReadText),
                        ) { understanding, readText ->
                            understanding && readText
                        }
                        .flatMapLatest { enabled ->
                            if (!enabled) kotlinx.coroutines.flow.emptyFlow()
                            else AnalysisPaging.ocr { cursor -> ml.ocrPage(cursor) }
                        }
                )
            }
            .flowOn(kotlinx.coroutines.Dispatchers.IO)
            .buffer(0)

    /**
     * Object labels the runtime committed. Objects are part of the one understanding consent (there
     * is no separate object switch); a consent change restarts the cursor, and replay is
     * idempotent.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun objectUpdates(): Flow<List<app.luma.core.model.ObjectRecord>> =
        kotlinx.coroutines.flow
            .flow {
                settings.awaitLoaded()
                emitAll(
                    settings
                        .observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled)
                        .flatMapLatest { enabled ->
                            if (!enabled) kotlinx.coroutines.flow.emptyFlow()
                            else AnalysisPaging.objects { cursor -> ml.objectPage(cursor) }
                        }
                )
            }
            .flowOn(kotlinx.coroutines.Dispatchers.IO)
            .buffer(0)

    /**
     * Face observations the runtime committed. Face grouping has its own consent; the cursor
     * restarts when either understanding or face grouping changes, and replay is idempotent.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun faceUpdates(): Flow<List<FaceAnalysis>> =
        kotlinx.coroutines.flow
            .flow {
                settings.awaitLoaded()
                emitAll(
                    kotlinx.coroutines.flow
                        .combine(
                            settings.observe(
                                app.luma.core.preferences.SettingKeys.AiUnderstandEnabled
                            ),
                            settings.observe(app.luma.core.preferences.SettingKeys.AiFaces),
                        ) { understanding, faces ->
                            understanding && faces
                        }
                        .flatMapLatest { enabled ->
                            if (!enabled) kotlinx.coroutines.flow.emptyFlow()
                            else AnalysisPaging.faces { cursor -> ml.facePage(cursor) }
                        }
                )
            }
            .flowOn(kotlinx.coroutines.Dispatchers.IO)
            .buffer(0)

    override suspend fun reconcileFaceEvidence(catalogFaceEvidenceEmpty: Boolean): Boolean =
        control.reconcileFaceEvidence(catalogFaceEvidenceEmpty)

    // Coarse phase changes only; numeric coverage is collected by leaf UI.
    override val runtime: Flow<RuntimeSnapshot> =
        ml.state
            .map { state ->
                RuntimeSnapshot(
                    phase =
                        if (state.bulkPhase == app.luma.core.ml.api.BulkPhase.Paused)
                            app.luma.core.model.IndexingPhase.Paused
                        else if (state.finishingNow) app.luma.core.model.IndexingPhase.FinishingNow
                        else
                            when (state.bulkPhase) {
                                app.luma.core.ml.api.BulkPhase.Idle ->
                                    app.luma.core.model.IndexingPhase.Idle
                                app.luma.core.ml.api.BulkPhase.Running ->
                                    app.luma.core.model.IndexingPhase.Running
                                app.luma.core.ml.api.BulkPhase.Waiting ->
                                    app.luma.core.model.IndexingPhase.Waiting
                                app.luma.core.ml.api.BulkPhase.Paused ->
                                    app.luma.core.model.IndexingPhase.Paused
                                app.luma.core.ml.api.BulkPhase.Complete ->
                                    app.luma.core.model.IndexingPhase.Complete
                            },
                    waitingFor = state.waitingFor,
                    etaMinutes = null,
                    charging = if (state.connected) state.charging else null,
                    onlyWhileCharging = state.onlyWhileCharging,
                    firstIndexDone = state.firstIndexDone,
                )
            }
            .combine(indexingCommands.paused) { observed, desired ->
                when (desired) {
                    true ->
                        observed.copy(
                            phase = app.luma.core.model.IndexingPhase.Paused,
                            waitingFor = null,
                        )
                    false ->
                        if (observed.phase == app.luma.core.model.IndexingPhase.Paused)
                            observed.copy(
                                phase = app.luma.core.model.IndexingPhase.Running,
                                waitingFor = null,
                            )
                        else observed
                    null -> observed
                }
            }
            .distinctUntilChanged()

    override suspend fun enqueueLibraryIndex() =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            control.setIndexPolicy(currentPolicy())
            if (!settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled).value)
                return@withContext
            catalogReconcileMutex.lock()
            try {
                val reconciled =
                    RuntimeCatalogReconciler.run(
                        page = { after, size ->
                            control.assetIdsAfter(after, size)?.map { it.value }
                        },
                        visible = { ids -> dao.visibleRows(ids).mapTo(HashSet()) { it.id } },
                        forget = { ids -> control.forget(ids.map(::AssetId)) },
                        betweenPages = { kotlinx.coroutines.delay(PLAN_PAGE_DELAY_MS) },
                    )
                android.util.Log.i(
                    "LumaIndex",
                    "catalog reconcile checked=${reconciled.checked} " +
                        "forgotten=${reconciled.forgotten} complete=${reconciled.complete}",
                )
            } finally {
                catalogReconcileMutex.unlock()
            }
            var afterId = 0L
            while (true) {
                if (
                    !settings
                        .observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled)
                        .value
                )
                    break
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val ids = dao.indexableIdsPage(afterId, PLAN_PAGE)
                if (ids.isEmpty()) break
                enqueuePage(ids.map(::MediaId))
                afterId = ids.last()
                // Android punishes a cached app for "excessive binder traffic" (it killed both
                // processes mid-index). A whole-library plan is ~45 pages; pacing it keeps the
                // call rate low enough to look like normal IPC instead of a burst.
                kotlinx.coroutines.delay(PLAN_PAGE_DELAY_MS)
            }
        }

    override suspend fun enqueueChangedMedia(ids: List<MediaId>) {
        if (ids.isEmpty()) return
        catalogReconcileMutex.lock()
        try {
            for (page in ids.chunked(PLAN_PAGE)) {
                val visibleIds = dao.visibleRows(page.map { it.value }).mapTo(HashSet()) { it.id }
                val removed = page.filter { it.value !in visibleIds }
                if (removed.isNotEmpty()) control.forget(removed.map { AssetId(it.value) })
            }
        } finally {
            catalogReconcileMutex.unlock()
        }
        val policy = currentPolicy()
        if (!policy.understandingEnabled) return
        control.setIndexPolicy(policy)
        for (page in ids.chunked(PLAN_PAGE)) {
            // A new photo in a folder the user turned out of AI scope stays in the library but is
            // not queued. The indexing plan uses the same predicate, so it cannot come back in.
            val indexable =
                withContext(kotlinx.coroutines.Dispatchers.IO) {
                    dao.indexableIds(page.map { it.value }).toHashSet()
                }
            if (indexable.isEmpty()) continue
            enqueuePage(page.filter { it.value in indexable })
        }
        app.luma.core.ml.work.IndexScheduler.schedule(
            context,
            ml.state.value.firstIndexDone,
            policy,
        )
    }

    private suspend fun enqueuePage(ids: List<MediaId>) {
        val assets = refs.resolve(ids)
        ml.enqueueBulk(
            app.luma.core.ml.api.BulkPlan(
                items = assets.map { app.luma.core.ml.api.BulkItem(it, 0) },
                spaces =
                    buildSet {
                        add(IndexSpace.Visual)
                        add(IndexSpace.Objects)
                        // The runtime only seeds DAG roots for spaces named here, so OCR is
                        // produced only while the user allows reading text in photos.
                        if (
                            settings.observe(app.luma.core.preferences.SettingKeys.AiReadText).value
                        )
                            add(IndexSpace.Text)
                        if (settings.observe(app.luma.core.preferences.SettingKeys.AiFaces).value)
                            add(IndexSpace.Faces)
                    },
                origin =
                    if (ml.state.value.firstIndexDone) app.luma.core.ml.api.BulkOrigin.Incremental
                    else app.luma.core.ml.api.BulkOrigin.FirstIndex,
            )
        )
    }

    override suspend fun finishNow(): Boolean =
        indexingCommands.request(false) {
            if (!settings.read(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled))
                return@request false
            val wasPaused =
                indexingCommands.acknowledged == true ||
                    ml.state.value.bulkPhase == app.luma.core.ml.api.BulkPhase.Paused
            control.setBulkPaused(false)
            try {
                app.luma.core.ml.service.FinishNowService.start(context)
            } catch (failure: Exception) {
                control.setBulkPaused(wasPaused)
                throw failure
            }
            true
        }

    override suspend fun pause(): Boolean =
        indexingCommands.request(true) {
            control.setBulkPaused(true)
            true
        }

    override suspend fun resume(): Boolean =
        indexingCommands.request(false) {
            if (!settings.read(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled))
                return@request false
            val policy = currentPolicy()
            control.setBulkPaused(false)
            // Existing durable work resumes first. Never walk the entire library before unpausing.
            app.luma.core.ml.work.IndexScheduler.schedule(
                context,
                ml.state.value.firstIndexDone,
                policy,
            )
            true
        }

    /** Center/size for the runtime, which encodes crops by centre and extent. */
    private fun NormBox.toNormRect(): NormRect =
        NormRect(
            cx = (left + right) / 2f,
            cy = (top + bottom) / 2f,
            w = width,
            h = height,
        )

    private companion object {
        const val DIMS = 256
        const val MODEL_TEXT = app.luma.core.ml.api.ImageVectorPage.MODEL

        /**
         * The publication record is a small file; one second is far below any human-relevant lag.
         */
        const val SPACE_CACHE_NANOS = 1_000_000_000L
        const val SPACE_POLL_MILLIS = 2_000L

        /**
         * A whole-library plan is ~45 paced binder pages; never let one slow plan stall the chain.
         */
        const val PLAN_TIMEOUT_MS = 180_000L

        /**
         * Backstop for one interactive encode. It must outlast both the one in-flight bulk item a
         * query can be queued behind (measured ~9 s) and a cold model load (measured up to ~20 s
         * when the first attempt is interrupted). The previous 8 s bound guaranteed a timeout and
         * a retry loop on a cold `shirt`; the search controller keeps its 65 s hard window, so this
         * lets the first load finish exactly once instead of restarting it.
         */
        const val ENCODE_BOUND_MS = 60_000L

        /** How long a SearchLikely warm stays open. Covers a cold CPU load with room to spare. */
        val SEARCH_WARM_TTL: kotlin.time.Duration = 30.seconds

        /**
         * The matte hint's ceiling. The viewer's explicit `close` ends the intent; this bounds a
         * close that never ran (process death, a killed activity) so 176 MB cannot be pinned.
         */
        val MATTE_HINT_TTL: kotlin.time.Duration = 90.seconds

        /** Residency is published per slot; this is the encoder a text query embeds with. */
        val SEMANTIC_SLOT = SlotIds.Semantic.value

        /**
         * The slots an interactive point cutout can run on: EdgeTAM (encoder+decoder) or the
         * MediaPipe low-end segmenter. Every slot descriptor is registered with the residency
         * manager even when its pack is missing, so a measured `Absent` for both is proof the
         * cutout pack never arrived — the one fact the gesture needs before it promises anything.
         */
        val CUTOUT_SLOTS = listOf(SlotIds.SegEncoder.value, SlotIds.SegLowEnd.value)

        /** Bigger pages halve the binder call count; the delay keeps the rate civil. */
        const val PLAN_PAGE = 512
        const val PLAN_PAGE_DELAY_MS = 150L

        /**
         * A cutout is one interactive job, but encoder prepare can pay a cold model load. Eight
         * seconds is long enough for the first tap on a cold pack and short enough to fail
         * honestly.
         */
        val CUTOUT_DEADLINE: kotlin.time.Duration = 8.seconds

        /** Above this a decoded still is not cut out: the viewer says so instead of OOM-ing. */
        const val MAX_CUTOUT_SOURCE_PIXELS = 60_000_000L

        /** Defensive cap for an upsample; the shipped decoder is 1024 x 1024. */
        const val MAX_MASK_PIXELS = 4_194_304

        /** Below this, a mask is stray speckle rather than a subject. */
        const val MIN_SUBJECT_COVERAGE = 0.0015f

        /** Above this, the model selected the frame, not an object. */
        const val MAX_SUBJECT_COVERAGE = 0.97f

        /** A subject smaller than a fiftieth of the frame in either axis is not liftable. */
        const val MIN_SUBJECT_BBOX_AREA = 0.0008f
    }
}

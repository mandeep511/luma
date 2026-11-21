package app.luma.core.ml.client

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.BulkPlan
import app.luma.core.ml.api.Coverage
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.HintLease
import app.luma.core.ml.api.IndexPolicy
import app.luma.core.ml.api.Ml
import app.luma.core.ml.api.MlControl
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.Partial
import app.luma.core.ml.api.Priority
import app.luma.core.ml.api.RuntimeState
import app.luma.core.ml.api.SupersessionKey
import app.luma.core.ml.api.UiSignal
import app.luma.core.ml.api.UnavailableReason
import app.luma.core.ml.ipc.IMlCallback
import app.luma.core.ml.ipc.IMlService
import app.luma.core.ml.ipc.IMlStatusListener
import app.luma.core.ml.ipc.SharedPayload
import app.luma.core.ml.service.MlService
import app.luma.core.ml.wire.Wire
import app.luma.core.model.AnalysisCursor
import app.luma.core.model.FacePage
import app.luma.core.model.IndexSpace
import app.luma.core.model.ObjectPage
import app.luma.core.model.OcrPage
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Ml + MlControl in one handle (what DI hands out). */
interface MlConnection : Ml, MlControl

/**
 * Resolves catalog ids to the refs the `:ml` process needs to read media itself. Implemented by
 * :core:data over the catalog; main-safe.
 */
fun interface AssetRefResolver {
    suspend fun resolve(ids: List<AssetId>): List<AssetRef>

    companion object {
        val None: AssetRefResolver = AssetRefResolver { emptyList() }
    }
}

/**
 * UI-process client of the `:ml` service (section 12). Every call is main-safe: binder transactions
 * run on [io] or on a single ordered signal thread, never the caller's thread.
 *
 * Binder death: in-flight requests complete with `Unavailable(Restarting)` (streams end with the
 * same), state drops to disconnected, and the client rebinds with exponential backoff. On reconnect
 * it re-sends visibility, policy, pause and any open bulk windows; durable work resumes from the
 * ledger inside `:ml`.
 */
class MlClient(
    private val context: Context,
    private val resolver: AssetRefResolver,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : MlConnection {
    @Volatile private var service: IMlService? = null
    private val connected = MutableStateFlow<IMlService?>(null)
    private val seq = AtomicLong(Random.nextLong(1L shl 40) shl 20)
    private val pending = ConcurrentHashMap<Long, Pending>()
    private val signalThread: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "luma-ml-client").apply { isDaemon = true }
        }
    @Volatile private var bound = false
    private var backoffMs = 250L

    // Replayed on reconnect.
    @Volatile private var lastVisible: Boolean? = null
    @Volatile private var lastScreenOn: Boolean? = null
    @Volatile private var policy: IndexPolicy? = null
    @Volatile private var paused: Boolean? = null
    private val windows =
        ConcurrentHashMap<Long, Pair<BulkContext, Long>>() // client token -> (ctx, server token)
    private val hints = ConcurrentHashMap<Long, Pair<ByteArray, Long>>()

    private val stateFlow = MutableStateFlow(RuntimeState.Disconnected)
    private val coverageFlows =
        IndexSpace.entries.associateWith { MutableStateFlow(Coverage.empty(it)) }

    // Frame activity is coalesced to <= 10 Hz with a trailing update (section 4.1).
    @Volatile private var lastFrameSentAt = 0L
    @Volatile private var pendingFrame = 0L
    @Volatile private var frameFlushScheduled = false

    private sealed interface Pending {
        class Single(val result: CompletableDeferred<MlResult<Any?>>) : Pending

        class Stream(val channel: Channel<Partial<Any?>>) : Pending
    }

    private val callback =
        object : IMlCallback.Stub() {
            override fun onPartial(requestId: Long, payload: Bundle) {
                val p = pending[requestId] as? Pending.Stream ?: return
                p.channel.trySend(SharedPayload.unpack(payload, Wire::decodePartial))
            }

            override fun onResult(requestId: Long, payload: Bundle) {
                val r = SharedPayload.unpack(payload, Wire::decodeResult)
                when (val p = pending.remove(requestId)) {
                    is Pending.Single -> p.result.complete(r)
                    is Pending.Stream -> {
                        p.channel.trySend(
                            when (r) {
                                is MlResult.Ok ->
                                    Partial.Value(
                                        r.value,
                                        Int.MAX_VALUE,
                                        isFinal = true,
                                        degraded = r.degraded,
                                    )
                                is MlResult.Unavailable -> Partial.Unavailable(r.reason)
                                is MlResult.Failed -> Partial.Failed(r.error)
                            }
                        )
                        p.channel.close()
                    }
                    null -> Unit
                }
            }
        }

    private val status =
        object : IMlStatusListener.Stub() {
            override fun onState(state: ByteArray) {
                val s = Wire.decodeState(ByteBuffer.wrap(state))
                if (stateFlow.value != s) stateFlow.value = s
            }

            override fun onCoverage(coverage: ByteArray) {
                val c = Wire.decodeCoverage(ByteBuffer.wrap(coverage))
                val f = coverageFlows.getValue(c.space)
                if (f.value != c) f.value = c
            }
        }

    private val deathRecipient = IBinder.DeathRecipient { onDisconnected() }

    private val connection =
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder) {
                val svc = IMlService.Stub.asInterface(binder)
                signalThread.execute {
                    try {
                        if (svc.protocolVersion() != Wire.VERSION) {
                            // A stale `:ml` from before an update: let it die and rebind.
                            context.unbindService(this)
                            bound = false
                            scheduleRebind()
                            return@execute
                        }
                        binder.linkToDeath(deathRecipient, 0)
                        svc.registerStatus(status)
                        replay(svc)
                        backoffMs = 250
                        service = svc
                        connected.value = svc
                    } catch (e: RemoteException) {
                        onDisconnected()
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) = onDisconnected()

            override fun onBindingDied(name: ComponentName?) {
                onDisconnected()
                runCatching { context.unbindService(this) }
                bound = false
                scheduleRebind()
            }
        }

    /** Binds idempotently. Inference inherits the importance of the active UI or work host. */
    fun connect() {
        if (bound) return
        bound =
            context.bindService(
                Intent(context, MlService::class.java),
                connection,
                // Native inference must inherit its active UI, worker or foreground-service host.
                Context.BIND_AUTO_CREATE,
            )
    }

    fun disconnect() {
        if (!bound) return
        runCatching { service?.unregisterStatus(status) }
        runCatching { context.unbindService(connection) }
        bound = false
        onDisconnected()
        signalThread.shutdown()
    }

    private fun onDisconnected() {
        service = null
        connected.value = null
        stateFlow.value = RuntimeState.Disconnected
        val failed = UnavailableReason.Restarting
        for (id in pending.keys.toList()) {
            when (val p = pending.remove(id)) {
                is Pending.Single -> p.result.complete(MlResult.Unavailable(failed))
                is Pending.Stream -> {
                    p.channel.trySend(Partial.Unavailable(failed))
                    p.channel.close()
                }
                null -> Unit
            }
        }
    }

    private fun scheduleRebind() {
        val delay = backoffMs
        backoffMs = (backoffMs * 2).coerceAtMost(8_000)
        signalThread.schedule({ connect() }, delay, TimeUnit.MILLISECONDS)
    }

    private fun replay(svc: IMlService) {
        lastVisible?.let { svc.signal(Wire.encodeSignal(UiSignal.AppVisible(it))) }
        lastScreenOn?.let { svc.signal(Wire.encodeSignal(UiSignal.ScreenOn(it))) }
        policy?.let { svc.setIndexPolicy(Wire.encodePolicy(it)) }
        paused?.let { svc.setBulkPaused(it) }
        for ((clientToken, w) in windows) windows[clientToken] =
            w.first to svc.openBulkWindow(w.first.ordinal)
        for ((leaseId, h) in hints) svc.hint(leaseId, h.first, h.second)
    }

    private suspend fun awaitService(): IMlService? {
        service?.let {
            return it
        }
        connect()
        return withTimeoutOrNull(CONNECT_TIMEOUT_MS) { connected.first { it != null } }
    }

    // ------------------------------------------------------------------ Ml

    @Suppress("UNCHECKED_CAST")
    override suspend fun <R> run(
        task: MlTask<R>,
        priority: Priority,
        deadline: Duration?,
        supersede: SupersessionKey?,
    ): MlResult<R> =
        withContext(io) {
            val svc =
                awaitService()
                    ?: return@withContext MlResult.Unavailable(UnavailableReason.Restarting)
            val id = seq.incrementAndGet()
            val result = CompletableDeferred<MlResult<Any?>>()
            pending[id] = Pending.Single(result)
            val deadlineNanos =
                deadline?.let { System.nanoTime() + it.inWholeNanoseconds } ?: Long.MAX_VALUE
            if (!send(svc, id, task, priority, deadlineNanos, supersede, stream = false)) {
                pending.remove(id)
                return@withContext MlResult.Unavailable(UnavailableReason.Restarting)
            }
            try {
                result.await() as MlResult<R>
            } catch (e: CancellationException) {
                pending.remove(id)
                runCatching { svc.cancel(id) }
                throw e
            }
        }

    @Suppress("UNCHECKED_CAST")
    override fun <R> stream(
        task: MlTask<R>,
        priority: Priority,
        supersede: SupersessionKey?,
    ): Flow<Partial<R>> = channelFlow {
        val svc = awaitService()
        if (svc == null) {
            send(Partial.Unavailable(UnavailableReason.Restarting))
            return@channelFlow
        }
        val id = seq.incrementAndGet()
        val ch = Channel<Partial<Any?>>(Channel.UNLIMITED)
        pending[id] = Pending.Stream(ch)
        if (!send(svc, id, task, priority, Long.MAX_VALUE, supersede, stream = true)) {
            pending.remove(id)
            send(Partial.Unavailable(UnavailableReason.Restarting))
            return@channelFlow
        }
        try {
            for (p in ch) send(p as Partial<R>)
        } finally {
            if (pending.remove(id) != null) runCatching { svc.cancel(id) }
        }
    }
        .flowOn(io)

    private suspend fun send(
        svc: IMlService,
        id: Long,
        task: MlTask<*>,
        priority: Priority,
        deadlineNanos: Long,
        supersede: SupersessionKey?,
        stream: Boolean,
    ): Boolean {
        val ids = Wire.assetsOf(task)
        val refs = if (ids.isEmpty()) emptyList() else resolver.resolve(ids)
        val bytes =
            Wire.encodeRequest(Wire.Request(task, priority, deadlineNanos, supersede, stream, refs))
        return try {
            SharedPayload.pack(bytes).use { svc.submit(id, it.bundle, callback) }
            true
        } catch (e: RemoteException) {
            false
        }
    }

    override fun hint(hint: Hint, ttl: Duration): HintLease {
        val leaseId = seq.incrementAndGet()
        val bytes = Wire.encodeHint(hint)
        val ttlMs = ttl.inWholeMilliseconds
        hints[leaseId] = bytes to ttlMs
        signalThread.execute { runCatching { service?.hint(leaseId, bytes, ttlMs) } }
        // The server lease expires on its own; forget ours at the same time.
        signalThread.schedule({ hints.remove(leaseId) }, ttlMs, TimeUnit.MILLISECONDS)
        return object : HintLease {
            override fun renew(ttl: Duration) {
                val ms = ttl.inWholeMilliseconds
                hints[leaseId] = bytes to ms
                signalThread.execute { runCatching { service?.renewHint(leaseId, ms) } }
            }

            override fun close() {
                hints.remove(leaseId)
                signalThread.execute { runCatching { service?.closeHint(leaseId) } }
            }
        }
    }

    override suspend fun enqueueBulk(plan: BulkPlan) {
        withContext(io) {
            val bytes = Wire.encodePlan(plan)
            repeat(2) {
                val svc = awaitService() ?: return@repeat
                try {
                    SharedPayload.pack(bytes).use { svc.enqueueBulk(it.bundle) }
                    return@withContext
                } catch (e: RemoteException) {
                    // `:ml` died mid-call: retry once after reconnect.
                }
            }
        }
    }

    override fun coverage(space: IndexSpace): StateFlow<Coverage> =
        coverageFlows.getValue(space).asStateFlow()

    override suspend fun imageVectorPage(
        after: app.luma.core.ml.api.ImageVectorCursor
    ): app.luma.core.ml.api.ImageVectorPage? =
        call(null) { service ->
            service.imageVectorPage(after.sequence, after.asset)?.let { bytes ->
                Wire.decodeImageVectorPage(java.nio.ByteBuffer.wrap(bytes))
            }
        }

    override suspend fun ocrPage(after: AnalysisCursor): OcrPage? =
        call(null) { service ->
            service.ocrPage(after.sequence, after.assetId)?.let { bytes ->
                Wire.decodeOcrPage(ByteBuffer.wrap(bytes))
            }
        }

    override suspend fun objectPage(after: AnalysisCursor): ObjectPage? =
        call(null) { service ->
            service.objectPage(after.sequence, after.assetId)?.let { bytes ->
                Wire.decodeObjectPage(ByteBuffer.wrap(bytes))
            }
        }

    override suspend fun facePage(after: AnalysisCursor): FacePage? =
        call(null) { service ->
            service.facePage(after.sequence, after.assetId)?.let { bytes ->
                Wire.decodeFacePage(ByteBuffer.wrap(bytes))
            }
        }

    override val state: StateFlow<RuntimeState> = stateFlow.asStateFlow()

    // ------------------------------------------------------------------ MlControl

    override fun signal(signal: UiSignal) {
        when (signal) {
            is UiSignal.AppVisible -> lastVisible = signal.visible
            is UiSignal.ScreenOn -> lastScreenOn = signal.on
            is UiSignal.FrameActivity -> {
                coalesceFrame(signal.lastFrameNanos)
                return
            }
            else -> Unit
        }
        signalThread.execute { runCatching { service?.signal(Wire.encodeSignal(signal)) } }
    }

    private fun coalesceFrame(at: Long) {
        pendingFrame = at
        if (at - lastFrameSentAt >= FRAME_INTERVAL_NANOS) {
            lastFrameSentAt = at
            signalThread.execute {
                runCatching { service?.signal(Wire.encodeSignal(UiSignal.FrameActivity(at))) }
            }
        } else if (!frameFlushScheduled) {
            frameFlushScheduled = true
            signalThread.schedule(
                {
                    frameFlushScheduled = false
                    val f = pendingFrame
                    lastFrameSentAt = f
                    runCatching { service?.signal(Wire.encodeSignal(UiSignal.FrameActivity(f))) }
                },
                FRAME_INTERVAL_NANOS,
                TimeUnit.NANOSECONDS,
            )
        }
    }

    private suspend fun <T> call(default: T, block: (IMlService) -> T): T =
        withContext(io) {
            val svc = awaitService() ?: return@withContext default
            try {
                block(svc)
            } catch (e: RemoteException) {
                default
            }
        }

    override suspend fun assetIdsAfter(after: Long, limit: Int): List<AssetId>? =
        call(null) { it.assetIdsAfter(after, limit).map(::AssetId) }

    override suspend fun forget(assets: List<AssetId>) {
        check(
            call(false) {
                it.forget(Wire.encodeAssets(assets))
                true
            }
        ) {
            "ML runtime did not acknowledge catalog removal"
        }
    }

    override suspend fun setHidden(assets: List<AssetId>, hidden: Boolean) {
        call(Unit) { it.setHidden(Wire.encodeAssets(assets), hidden) }
    }

    override suspend fun setBulkPaused(paused: Boolean) {
        val previous = this.paused
        this.paused = paused
        val acknowledged =
            call(false) {
                it.setBulkPaused(paused)
                true
            }
        if (!acknowledged) {
            this.paused = previous
            throw IllegalStateException("Indexing runtime unavailable")
        }
        // The server persists acknowledged intent. Replay only an unacknowledged command;
        // an old client value must not undo a newer notification pause after reconnect.
        if (this.paused == paused) this.paused = null
    }

    override suspend fun setIndexPolicy(policy: IndexPolicy) {
        this.policy = policy
        call(Unit) { it.setIndexPolicy(Wire.encodePolicy(policy)) }
    }

    override suspend fun reconcileFaceEvidence(catalogFaceEvidenceEmpty: Boolean): Boolean =
        call(false) { it.reconcileFaceEvidence(catalogFaceEvidenceEmpty) }

    override suspend fun openBulkWindow(context: BulkContext): Long {
        val clientToken = seq.incrementAndGet()
        val serverToken = call(-1L) { it.openBulkWindow(context.ordinal) }
        // -1 is `call`'s default when `:ml` is missing: no window exists, and a caller must not
        // mistake an optimistic local snapshot for a live runtime (that read as "complete").
        if (serverToken < 0) return -1L
        windows[clientToken] = context to serverToken
        return clientToken
    }

    override suspend fun closeBulkWindow(token: Long) {
        val w = windows.remove(token) ?: return
        call(Unit) { it.closeBulkWindow(w.second) }
    }

    /** Tell `:ml` a model pack changed on disk (download worker). */
    suspend fun refreshModels() {
        call(Unit) { it.refreshModels() }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 3_000L
        const val FRAME_INTERVAL_NANOS = 100_000_000L
    }
}

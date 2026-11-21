package app.luma.core.ml.service

import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteCallbackList
import android.os.RemoteException
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.HintLease
import app.luma.core.ml.api.MlError
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.Partial
import app.luma.core.ml.ipc.IMlCallback
import app.luma.core.ml.ipc.IMlService
import app.luma.core.ml.ipc.IMlStatusListener
import app.luma.core.ml.ipc.SharedPayload
import app.luma.core.ml.scheduler.SystemSignal
import app.luma.core.ml.scheduler.TrimLevel
import app.luma.core.ml.wire.Wire
import app.luma.core.model.IndexSpace
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Bound service in the `:ml` process (manifest: `android:process=":ml"`). */
class MlService : Service() {
    private val host: MlHost
        get() = MlHost.get(applicationContext)

    override fun onBind(intent: Intent): IBinder = MlBinder.get(host)

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val trim =
            if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) TrimLevel.Background
            else TrimLevel.UiHidden
        host.runtime.onSystem(SystemSignal.Trim(trim))
    }
}

/**
 * The AIDL implementation. Requests become runtime jobs in the host scope; cancellation and client
 * death cancel them (a dead callback throws on delivery). Results always go back through
 * [SharedPayload], so a 1 MB mask never touches the Binder buffer.
 */
class MlBinder private constructor(private val host: MlHost) : IMlService.Stub() {
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val hints = ConcurrentHashMap<Long, HintLease>()
    private val listeners = RemoteCallbackList<IMlStatusListener>()

    init {
        host.scope.launch {
            host.runtime.state.collect { s ->
                val bytes = Wire.encodeState(s)
                broadcast { it.onState(bytes) }
            }
        }
        for (space in IndexSpace.entries) {
            host.scope.launch {
                host.runtime.coverage(space).collect { c ->
                    val bytes = Wire.encodeCoverage(c)
                    broadcast { it.onCoverage(bytes) }
                }
            }
        }
    }

    @Synchronized
    private fun broadcast(block: (IMlStatusListener) -> Unit) {
        val n = listeners.beginBroadcast()
        try {
            for (i in 0 until n) runCatching { block(listeners.getBroadcastItem(i)) }
        } finally {
            listeners.finishBroadcast()
        }
    }

    override fun protocolVersion(): Int = Wire.VERSION

    override fun imageVectorPage(afterSeq: Long, afterAsset: Long): ByteArray? =
        runBlocking(Dispatchers.IO) {
            host
                .imageVectorPage(app.luma.core.ml.api.ImageVectorCursor(afterSeq, afterAsset))
                ?.let(Wire::encodeImageVectorPage)
        }

    override fun ocrPage(afterSeq: Long, afterAsset: Long): ByteArray? =
        runBlocking(Dispatchers.IO) {
            host
                .ocrPage(app.luma.core.model.AnalysisCursor(afterSeq, afterAsset))
                ?.let(Wire::encodeOcrPage)
        }

    override fun objectPage(afterSeq: Long, afterAsset: Long): ByteArray? =
        runBlocking(Dispatchers.IO) {
            host
                .objectPage(app.luma.core.model.AnalysisCursor(afterSeq, afterAsset))
                ?.let(Wire::encodeObjectPage)
        }

    override fun facePage(afterSeq: Long, afterAsset: Long): ByteArray? =
        runBlocking(Dispatchers.IO) {
            host
                .facePage(app.luma.core.model.AnalysisCursor(afterSeq, afterAsset))
                ?.let(Wire::encodeFacePage)
        }

    override fun submit(requestId: Long, request: Bundle, callback: IMlCallback) {
        val req =
            try {
                SharedPayload.unpack(request, Wire::decodeRequest)
            } catch (t: Throwable) {
                deliver(
                    callback,
                    requestId,
                    MlResult.Failed(MlError(MlError.Code.Internal, "bad request")),
                )
                return
            }
        host.refs.put(req.refs)
        val job =
            host.scope.launch {
                host.ready.await()
                try {
                    if (req.stream) {
                        host.runtime.stream(req.task, req.priority, req.supersede).collect { p ->
                            when (p) {
                                is Partial.Value ->
                                    if (p.isFinal)
                                        deliver(
                                            callback,
                                            requestId,
                                            MlResult.Ok(p.value, p.degraded),
                                        )
                                    else partial(callback, requestId, p)
                                is Partial.Unavailable ->
                                    deliver(callback, requestId, MlResult.Unavailable(p.reason))
                                is Partial.Failed ->
                                    deliver(callback, requestId, MlResult.Failed(p.error))
                            }
                        }
                    } else {
                        val deadline =
                            if (req.deadlineNanos == Long.MAX_VALUE) null
                            else
                                (req.deadlineNanos - System.nanoTime()).coerceAtLeast(0).nanoseconds
                        val r = host.runtime.run(req.task, req.priority, deadline, req.supersede)
                        deliver(callback, requestId, r)
                    }
                } catch (e: RemoteException) {
                    // Client died: nothing to deliver to.
                } finally {
                    jobs.remove(requestId)
                }
            }
        jobs[requestId] = job
        job.invokeOnCompletion { jobs.remove(requestId) }
    }

    private fun deliver(callback: IMlCallback, id: Long, result: MlResult<*>) {
        SharedPayload.pack(Wire.encodeResult(result)).use { callback.onResult(id, it.bundle) }
    }

    private fun partial(callback: IMlCallback, id: Long, p: Partial<*>) {
        SharedPayload.pack(Wire.encodePartial(p)).use { callback.onPartial(id, it.bundle) }
    }

    override fun cancel(requestId: Long) {
        jobs.remove(requestId)?.cancel()
    }

    override fun hint(leaseId: Long, hint: ByteArray, ttlMillis: Long) {
        val h: Hint = Wire.decodeHint(java.nio.ByteBuffer.wrap(hint))
        hints[leaseId] = host.runtime.hint(h, ttlMillis.milliseconds)
    }

    override fun renewHint(leaseId: Long, ttlMillis: Long) {
        hints[leaseId]?.renew(ttlMillis.milliseconds)
    }

    override fun closeHint(leaseId: Long) {
        hints.remove(leaseId)?.close()
    }

    override fun signal(signal: ByteArray) {
        host.runtime.signal(Wire.decodeSignal(java.nio.ByteBuffer.wrap(signal)))
    }

    override fun enqueueBulk(plan: Bundle) {
        val p = SharedPayload.unpack(plan, Wire::decodePlan)
        runBlocking(Dispatchers.IO) {
            host.ready.await()
            host.runtime.enqueueBulk(p)
        }
    }

    override fun assetIdsAfter(after: Long, limit: Int): LongArray =
        runBlocking(Dispatchers.IO) {
            host.ready.await()
            host.runtime.assetIdsAfter(after, limit).map { it.value }.toLongArray()
        }

    override fun forget(assets: LongArray) {
        runBlocking(Dispatchers.IO) {
            host.ready.await()
            host.runtime.forget(Wire.decodeAssets(assets))
        }
    }

    override fun setHidden(assets: LongArray, hidden: Boolean) {
        runBlocking(Dispatchers.IO) {
            host.ready.await()
            host.runtime.setHidden(Wire.decodeAssets(assets), hidden)
        }
    }

    override fun setBulkPaused(paused: Boolean) {
        runBlocking { host.runtime.setBulkPaused(paused) }
    }

    override fun setIndexPolicy(policy: ByteArray) {
        runBlocking(Dispatchers.IO) {
            host.ready.await()
            host.runtime.setIndexPolicy(Wire.decodePolicy(java.nio.ByteBuffer.wrap(policy)))
        }
    }

    override fun openBulkWindow(context: Int): Long = runBlocking {
        host.runtime.openBulkWindow(Wire.bulkContext(context))
    }

    override fun closeBulkWindow(token: Long) {
        runBlocking { host.runtime.closeBulkWindow(token) }
    }

    override fun reconcileFaceEvidence(catalogFaceEvidenceEmpty: Boolean): Boolean =
        runBlocking(Dispatchers.IO) {
            host.reconcileFaceEvidence(catalogFaceEvidenceEmpty)
        }

    override fun refreshModels() {
        host.refreshModels()
    }

    override fun registerStatus(listener: IMlStatusListener) {
        listeners.register(listener)
        runCatching {
            listener.onState(Wire.encodeState(host.runtime.state.value))
            for (space in IndexSpace.entries) listener.onCoverage(
                Wire.encodeCoverage(host.runtime.coverage(space).value)
            )
        }
    }

    override fun unregisterStatus(listener: IMlStatusListener) {
        listeners.unregister(listener)
    }

    companion object {
        @Volatile private var instance: MlBinder? = null

        fun get(host: MlHost): MlBinder =
            instance ?: synchronized(this) { instance ?: MlBinder(host).also { instance = it } }
    }
}

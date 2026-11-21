package app.luma.core.ml.client

import android.content.Context
import app.luma.core.ml.api.AssetId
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
import app.luma.core.ml.service.MlHost
import app.luma.core.ml.wire.Wire
import app.luma.core.model.AnalysisCursor
import app.luma.core.model.FacePage
import app.luma.core.model.IndexSpace
import app.luma.core.model.ObjectPage
import app.luma.core.model.OcrPage
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow

/**
 * Process mode (decision D1): `:ml` separate process by default; single-process is a debug /
 * fallback switch (benchmarks, tests, a device where the second process misbehaves).
 */
object MlProcessMode {
    private const val PREFS = "luma_ml_mode"
    private const val KEY = "in_process"

    fun inProcess(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    /** Takes effect on next app start. */
    fun setInProcess(context: Context, value: Boolean) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, value)
            .apply()
    }
}

/**
 * DI. Requires an [AssetRefResolver] binding (implemented by :core:data over the catalog). Nothing
 * connects at graph creation: the binding is created on first use.
 */
@BindingContainer
@ContributesTo(AppScope::class)
object MlProviders {
    @Provides
    @SingleIn(AppScope::class)
    fun provideMlConnection(context: Context, resolver: AssetRefResolver): MlConnection =
        if (MlProcessMode.inProcess(context)) LocalMlConnection(MlHost.get(context), resolver)
        else MlClient(context, resolver).also { it.connect() }

    @Provides fun provideMl(connection: MlConnection): Ml = connection

    @Provides fun provideMlControl(connection: MlConnection): MlControl = connection
}

/** Single-process fallback: the same runtime behind a direct call instead of Binder. */
class LocalMlConnection(private val host: MlHost, private val resolver: AssetRefResolver) :
    MlConnection {
    private val rt = host.runtime

    private suspend fun prefill(task: MlTask<*>) {
        val ids = Wire.assetsOf(task)
        if (ids.isNotEmpty()) host.refs.put(resolver.resolve(ids))
        host.ready.await()
    }

    override suspend fun <R> run(
        task: MlTask<R>,
        priority: Priority,
        deadline: Duration?,
        supersede: SupersessionKey?,
    ): MlResult<R> {
        prefill(task)
        return rt.run(task, priority, deadline, supersede)
    }

    override fun <R> stream(
        task: MlTask<R>,
        priority: Priority,
        supersede: SupersessionKey?,
    ): Flow<Partial<R>> = flow {
        prefill(task)
        rt.stream(task, priority, supersede).collect { emit(it) }
    }

    override fun hint(hint: Hint, ttl: Duration): HintLease = rt.hint(hint, ttl)

    override suspend fun enqueueBulk(plan: BulkPlan) {
        host.ready.await()
        rt.enqueueBulk(plan)
    }

    override fun coverage(space: IndexSpace): StateFlow<Coverage> = rt.coverage(space)

    override suspend fun imageVectorPage(
        after: app.luma.core.ml.api.ImageVectorCursor
    ): app.luma.core.ml.api.ImageVectorPage? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            host.imageVectorPage(after)
        }

    override suspend fun ocrPage(after: AnalysisCursor): OcrPage? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { host.ocrPage(after) }

    override suspend fun objectPage(after: AnalysisCursor): ObjectPage? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { host.objectPage(after) }

    override suspend fun facePage(after: AnalysisCursor): FacePage? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { host.facePage(after) }

    override val state: StateFlow<RuntimeState>
        get() = rt.state

    override fun signal(signal: UiSignal) = rt.signal(signal)

    override suspend fun assetIdsAfter(after: Long, limit: Int): List<AssetId> {
        host.ready.await()
        return rt.assetIdsAfter(after, limit)
    }

    override suspend fun forget(assets: List<AssetId>) = rt.forget(assets)

    override suspend fun setHidden(assets: List<AssetId>, hidden: Boolean) =
        rt.setHidden(assets, hidden)

    override suspend fun setBulkPaused(paused: Boolean) = rt.setBulkPaused(paused)

    override suspend fun setIndexPolicy(policy: IndexPolicy) {
        host.ready.await()
        rt.setIndexPolicy(policy)
    }

    override suspend fun reconcileFaceEvidence(catalogFaceEvidenceEmpty: Boolean): Boolean =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            host.reconcileFaceEvidence(catalogFaceEvidenceEmpty)
        }

    override suspend fun openBulkWindow(context: BulkContext): Long = rt.openBulkWindow(context)

    override suspend fun closeBulkWindow(token: Long) = rt.closeBulkWindow(token)
}

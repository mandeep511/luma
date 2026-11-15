package app.luma.core.data.ml

import android.content.Context
import app.luma.core.database.dao.MediaDao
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
import app.luma.core.ml.api.UnavailableReason
import app.luma.core.ml.client.AssetRefResolver
import app.luma.core.model.IndexSpace
import app.luma.core.preferences.SettingsStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/** A [CoreMlGateway] whose pack-presence check is injectable. */
internal class TestGateway(
    ml: Ml,
    control: MlControl,
    context: Context,
    dao: MediaDao,
    search: app.luma.core.database.dao.SearchDao,
    refs: AssetRefResolver,
    settings: SettingsStore,
    scope: CoroutineScope,
    private val packPresent: Boolean,
) : CoreMlGateway(ml, control, context, dao, search, refs, settings, scope) {
    protected override suspend fun verifiedSearchPack(): Boolean = packPresent
}

/** A runtime double that records plans and hints; [result] is what every task answers. */
internal class FakeMl : Ml, MlControl {
    val plans = CopyOnWriteArrayList<BulkPlan>()
    val hints = CopyOnWriteArrayList<Hint>()
    val renewals = AtomicInteger()
    override val state = MutableStateFlow(RuntimeState.Disconnected.copy(connected = true))

    /** What [run] answers; tests set this to a failure, a throttle or a value. */
    var result: MlResult<*> = MlResult.Unavailable(UnavailableReason.ModelAbsent)

    @Suppress("UNCHECKED_CAST")
    override suspend fun <R> run(
        task: MlTask<R>,
        priority: Priority,
        deadline: Duration?,
        supersede: SupersessionKey?,
    ): MlResult<R> = result as MlResult<R>

    override fun <R> stream(
        task: MlTask<R>,
        priority: Priority,
        supersede: SupersessionKey?,
    ): Flow<Partial<R>> = emptyFlow()

    override fun hint(hint: Hint, ttl: Duration): HintLease {
        hints += hint
        return object : HintLease {
            override fun renew(ttl: Duration) {
                renewals.incrementAndGet()
            }

            override fun close() = Unit
        }
    }

    override suspend fun enqueueBulk(plan: BulkPlan) {
        plans += plan
    }

    override fun coverage(space: IndexSpace): StateFlow<Coverage> =
        MutableStateFlow(Coverage.empty(space))

    override fun signal(signal: UiSignal) = Unit

    override suspend fun forget(assets: List<AssetId>) = Unit

    override suspend fun setHidden(assets: List<AssetId>, hidden: Boolean) = Unit

    override suspend fun setBulkPaused(paused: Boolean) = Unit

    override suspend fun setIndexPolicy(policy: IndexPolicy) = Unit

    override suspend fun openBulkWindow(context: BulkContext): Long = 0L

    override suspend fun closeBulkWindow(token: Long) = Unit
}

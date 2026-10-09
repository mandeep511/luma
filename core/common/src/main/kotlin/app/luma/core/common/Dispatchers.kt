package app.luma.core.common

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

public enum class LumaDispatcher {
    /** CPU-bound work (sorting, layout math, diffing). */
    Default,
    /** Blocking IO: database, ContentResolver, file reads. */
    IO,
}

/** Inject dispatchers instead of referencing [Dispatchers] directly, so tests can swap them. */
@Qualifier public annotation class Dispatcher(val dispatcher: LumaDispatcher)

/** Process-lifetime scope for work that must outlive a screen (sync, cache writes). */
@Qualifier public annotation class ApplicationScope

@BindingContainer
@ContributesTo(AppScope::class)
public object DispatchersProviders {
    @Provides
    @Dispatcher(LumaDispatcher.Default)
    public fun provideDefaultDispatcher(): CoroutineDispatcher = Dispatchers.Default

    @Provides
    @Dispatcher(LumaDispatcher.IO)
    public fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    @SingleIn(AppScope::class)
    @ApplicationScope
    public fun provideApplicationScope(
        @Dispatcher(LumaDispatcher.Default) dispatcher: CoroutineDispatcher
    ): CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher)
}

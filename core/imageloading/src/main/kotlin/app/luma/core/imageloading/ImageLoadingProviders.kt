package app.luma.core.imageloading

import android.app.ActivityManager
import android.content.Context
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

@BindingContainer
@ContributesTo(AppScope::class)
object ImageLoadingProviders {
    @Provides
    fun provideCacheBudgets(context: Context): CacheBudgets {
        val am = context.getSystemService(ActivityManager::class.java)
        return CacheBudgets.forDevice(
            memoryClassMb = am?.memoryClass ?: 192,
            isLowRam = am?.isLowRamDevice ?: true,
        )
    }

    /** Created on first use (first cell), never at startup. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideThumbnailPipeline(
        context: Context,
        budgets: CacheBudgets,
        @ApplicationScope scope: CoroutineScope,
        @Dispatcher(LumaDispatcher.IO) io: CoroutineDispatcher,
    ): ThumbnailPipeline =
        LumaThumbnailPipeline(
            decoder = PlatformThumbnailDecoder(context, BitmapPool(maxBytes = 8L * 1024 * 1024)),
            disk = ThumbnailDiskCache(File(context.cacheDir, "thumbs"), budgets.diskCacheBytes),
            budgets = budgets,
            // Decode work runs on IO threads; the scheduler (not the dispatcher) bounds it.
            scope = CoroutineScope(scope.coroutineContext + io),
            writer = io.limitedParallelism(1),
        )
}

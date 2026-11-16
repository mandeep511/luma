package app.luma.core.data.storage

import android.content.Context
import android.os.StatFs
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.api.DeviceStorage
import app.luma.core.data.api.DeviceStorageSource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The internal data volume, measured with `StatFs` off the main thread.
 *
 * `filesDir` is the volume the library writes to: on Android, `/data` and `/storage/emulated/0`
 * share it, so its free bytes are the room a new photo actually has. Measuring anything else (a
 * per-app quota, an SD card, or a value captured at process start) would answer a different
 * question than the one the screen asks.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
public class InternalDeviceStorage(
    context: Context,
    @ApplicationScope scope: CoroutineScope,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : DeviceStorageSource {
    private val appContext = context.applicationContext
    private val state = MutableStateFlow<DeviceStorage?>(null)

    override val storage: StateFlow<DeviceStorage?> = state.asStateFlow()

    init {
        scope.launch { refresh() }
    }

    override suspend fun refresh() {
        state.value =
            withContext(io) {
                runCatching {
                    val stat = StatFs(appContext.filesDir.path)
                    DeviceStorage(stat.availableBytes, stat.totalBytes)
                }
                    .getOrNull()
            }
    }
}

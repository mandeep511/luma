package app.luma.core.data.api

import kotlinx.coroutines.flow.StateFlow

/**
 * Free and total bytes on the volume the library writes to: the device's internal storage.
 *
 * [freeBytes] answers "can I add more photos", not "how much does Gallery use" (that is the Storage
 * & cache measurement, a different fact with its own copy). Both are labelled.
 */
public data class DeviceStorage(val freeBytes: Long, val totalBytes: Long)

/**
 * The one owner of "how much room is left on this device". Sources and Settings → Library read the
 * same flow, so two screens can never report two numbers for one volume.
 *
 * Unlike the cold flows in this package, this is a hot [StateFlow]: it survives screen changes and
 * is re-measured on [refresh] (screen resume, after a write), never on a timer. A syscall is never
 * run on the main thread.
 */
public interface DeviceStorageSource {
    /** Null until the first measurement, or when the volume cannot be read. Never a stand-in 0. */
    public val storage: StateFlow<DeviceStorage?>

    /** Re-measures the volume. Main-safe; callers use it on resume and after a write. */
    public suspend fun refresh()
}

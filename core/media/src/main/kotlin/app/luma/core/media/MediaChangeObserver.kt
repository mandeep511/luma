package app.luma.core.media

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/**
 * Change signals from sources (ContentObserver for MediaStore, mount broadcasts for volumes).
 * Bursts (camera burst, bulk import, mass delete) arrive as many raw events; the flow is conflated
 * and consumers debounce, so they collapse into one incremental sync, never a rescan per event.
 */
interface MediaChangeObserver {
    val changes: Flow<MediaChange>
}

sealed interface MediaChange {
    /** Rows changed on [volume] (null = unknown volume). Run incremental sync from the token. */
    data class Dirty(val volume: String?) : MediaChange

    /** A volume was attached or detached (SD card). Detached = unavailable, not deleted. */
    data object VolumesChanged : MediaChange
}

@Inject
@ContributesBinding(AppScope::class)
class MediaStoreChangeObserver(private val context: Context) : MediaChangeObserver {
    override val changes: Flow<MediaChange> = callbackFlow {
        // Null handler: callbacks arrive on a binder thread (trySend is thread-safe), so a
        // bulk import never posts thousands of messages to the main looper.
        val observer =
            object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    // content://media/<volume>/...; the second path segment is unused.
                    trySend(MediaChange.Dirty(uri?.pathSegments?.firstOrNull()))
                }
            }
        val resolver = context.contentResolver
        resolver.registerContentObserver(MEDIA_ROOT, true, observer)

        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    trySend(MediaChange.VolumesChanged)
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_MEDIA_MOUNTED)
                addAction(Intent.ACTION_MEDIA_UNMOUNTED)
                addAction(Intent.ACTION_MEDIA_EJECT)
                addAction(Intent.ACTION_MEDIA_REMOVED)
                addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
                addDataScheme("file")
            }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    // Mount broadcasts are protected system broadcasts; nothing else may send them.
                    context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(receiver, filter)
                }

        awaitClose {
            resolver.unregisterContentObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }
        .conflate()

    private companion object {
        val MEDIA_ROOT: Uri = Uri.parse("content://${MediaStore.AUTHORITY}")
    }
}

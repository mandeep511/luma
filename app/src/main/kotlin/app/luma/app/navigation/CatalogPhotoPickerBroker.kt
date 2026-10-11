package app.luma.app.navigation

import app.luma.core.data.CatalogPhotoPicker
import app.luma.core.model.MediaId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CatalogPhotoPickRequest(val token: Long, val multiple: Boolean)

/** One app-owned, cancellable task; catalog IDs never become raw device MediaStore IDs. */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogPhotoPickerBroker : CatalogPhotoPicker {
    private data class Pending(
        val request: CatalogPhotoPickRequest,
        val result: CompletableDeferred<List<MediaId>?>,
    )

    private val lock = Any()
    private var nextToken = 0L
    private var pending: Pending? = null
    private val current = MutableStateFlow<CatalogPhotoPickRequest?>(null)
    val request: StateFlow<CatalogPhotoPickRequest?> = current.asStateFlow()

    override suspend fun pickPhotos(multiple: Boolean): List<MediaId>? {
        val task =
            synchronized(lock) {
                // A second caller cannot steal the first caller's selection or navigation entry.
                if (pending != null) return null
                Pending(CatalogPhotoPickRequest(++nextToken, multiple), CompletableDeferred())
                    .also {
                        pending = it
                        current.value = it.request
                    }
            }
        return try {
            task.result.await()
        } finally {
            synchronized(lock) {
                if (pending === task) {
                    pending = null
                    current.value = null
                }
            }
        }
    }

    fun complete(token: Long, ids: List<MediaId>): Boolean {
        val chosen = ids.distinct()
        if (chosen.isEmpty()) return false
        return synchronized(lock) {
            val task = pending ?: return false
            if (task.request.token != token || (!task.request.multiple && chosen.size != 1)) {
                return false
            }
            resolve(task, chosen)
            true
        }
    }

    fun cancel(token: Long): Boolean =
        synchronized(lock) {
            val task = pending ?: return false
            if (task.request.token != token) return false
            resolve(task, null)
            true
        }

    /** Called only while holding [lock]; clear the host before resuming its original task. */
    private fun resolve(task: Pending, ids: List<MediaId>?) {
        pending = null
        current.value = null
        task.result.complete(ids)
    }
}

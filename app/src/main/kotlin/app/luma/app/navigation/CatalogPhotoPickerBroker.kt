package app.luma.app.navigation

import app.luma.core.data.CatalogPhotoPicker
import app.luma.core.data.CatalogPhotoSelectionValidator
import app.luma.core.model.MediaId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CatalogPhotoPickRequest(val token: Long, val multiple: Boolean)

/** One app-owned, cancellable task; catalog IDs never become raw device MediaStore IDs. */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogPhotoPickerBroker(private val validator: CatalogPhotoSelectionValidator) :
    CatalogPhotoPicker {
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

    suspend fun complete(token: Long, ids: List<MediaId>): Boolean {
        val chosen = ids.distinct()
        val task =
            synchronized(lock) {
                val active = pending ?: return false
                if (
                    active.request.token != token ||
                        chosen.isEmpty() ||
                        (!active.request.multiple && chosen.size != 1)
                ) {
                    return false
                }
                active
            }
        // Room may suspend: Back and caller cancellation must remain able to clear this task.
        val validated =
            try {
                currentCoroutineContext().ensureActive()
                validator.validPhotos(chosen).also { currentCoroutineContext().ensureActive() }
            } catch (cancelled: CancellationException) {
                synchronized(lock) {
                    if (pending === task) resolve(task, null)
                }
                throw cancelled
            } catch (_: Exception) {
                // An unavailable catalog cannot authorize returning any selected photo.
                emptyList()
            }
        return synchronized(lock) {
            if (pending !== task || task.request.token != token) return false
            // Fail closed for revoked IDs or malformed validator output; never substitute a subset.
            resolve(task, chosen.takeIf { validated == chosen })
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

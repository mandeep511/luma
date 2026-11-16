package app.luma.app.ai

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.luma.core.data.api.IndexingStatusSource
import app.luma.core.ml.service.IndexProgressFeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Publishes the one [app.luma.core.model.IndexProgress] to the notification surfaces while Gallery
 * is not visible.
 *
 * The background worker and the keeper service run in this process but have no catalog access, so
 * they cannot count active-space vectors themselves. This relay is the bridge: it collects the same
 * model Settings and Search render and hands it to [IndexProgressFeed]. It runs only while the app
 * is hidden (or in a worker-only process), so the notification is the only surface paying for the
 * count and a visible app never keeps it warm.
 */
internal class IndexProgressRelay(
    private val source: IndexingStatusSource,
    private val scope: CoroutineScope,
) {
    private var job: Job? = null

    fun start() {
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = stop()

                override fun onStop(owner: LifecycleOwner) = publish()
            }
        )
        // A worker-only process (WorkManager restart, reboot) never dispatches ON_START/ON_STOP.
        // Publish from the start so the notification still gets the number the UI would show.
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) publish()
    }

    private fun publish() {
        if (job != null) return
        job = scope.launch {
            source.status.collect { IndexProgressFeed.publish(it.progress) }
        }
    }

    private fun stop() {
        job?.cancel()
        job = null
        // Gallery is visible again: its own surfaces carry progress, and a stale number must never
        // outlive the surface that showed it.
        IndexProgressFeed.clear()
    }
}

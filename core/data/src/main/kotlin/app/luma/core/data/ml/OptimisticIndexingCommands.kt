package app.luma.core.data.ml

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Latest tap wins immediately; native acknowledgements remain ordered and errors roll back. */
internal class OptimisticIndexingCommands(private val scope: CoroutineScope) {
    val paused = MutableStateFlow<Boolean?>(null)
    @Volatile
    var acknowledged: Boolean? = null
        private set

    private val stateLock = Any()
    private val sequence = AtomicLong()
    private val mutex = Mutex()

    suspend fun request(target: Boolean, apply: suspend () -> Boolean): Boolean {
        val ticket =
            synchronized(stateLock) {
                sequence.incrementAndGet().also { paused.value = target }
            }
        try {
            return mutex.withLock {
                if (ticket != sequence.get()) return@withLock true
                val accepted = withTimeoutOrNull(5_000) { apply() } == true
                if (!accepted) clear(ticket)
                else {
                    acknowledged = target
                    scope.launch {
                        // Let the coarse acknowledged runtime snapshot catch up without a flash.
                        delay(1_000)
                        clear(ticket)
                    }
                }
                accepted
            }
        } catch (cancelled: CancellationException) {
            clear(ticket)
            throw cancelled
        } catch (_: Exception) {
            clear(ticket)
            return false
        }
    }

    private fun clear(ticket: Long) {
        synchronized(stateLock) {
            if (ticket == sequence.get()) paused.value = null
        }
    }
}

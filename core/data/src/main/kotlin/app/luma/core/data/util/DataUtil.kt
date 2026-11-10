package app.luma.core.data.util

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.model.UndoToken
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transform

/** Wall clock, injectable so tests control time. */
fun interface Clock {
    fun now(): Long
}

@Inject
@ContributesBinding(AppScope::class)
class SystemClock : Clock {
    override fun now(): Long = System.currentTimeMillis()
}

/**
 * Process-lifetime registry of reversible operations. Each repository registers the inverse of what
 * it just committed and hands the token to the UI; `undo` takes it back exactly once. Tokens are
 * owner-scoped (a trash token cannot undo a collection change) and bounded: the oldest entries
 * expire first, after which `undo` reports `NotFound` as the contract says.
 */
@Inject
@SingleIn(AppScope::class)
class UndoRegistry {
    private class Entry(
        val owner: String,
        val action: suspend () -> Unit,
        val onExpire: (() -> Unit)?,
    )

    private val seq = AtomicLong(1)
    private val lock = Any()
    private val entries = LinkedHashMap<Long, Entry>(32, 0.75f, false)

    /**
     * Registers [action] as the inverse of an operation owned by [owner]. [onExpire] runs when the
     * token is evicted without being used (for example a deferred purge); never on the main thread
     * by contract of the callers (they only do cheap bookkeeping there).
     */
    fun register(
        owner: String,
        onExpire: (() -> Unit)? = null,
        action: suspend () -> Unit,
    ): UndoToken {
        val token = seq.getAndIncrement()
        var evicted: Entry? = null
        synchronized(lock) {
            entries[token] = Entry(owner, action, onExpire)
            if (entries.size > MAX_ENTRIES) {
                val oldest = entries.keys.first()
                evicted = entries.remove(oldest)
            }
        }
        evicted?.onExpire?.invoke()
        return UndoToken(token)
    }

    /** Removes and returns the inverse, or null when unknown, expired or owned by someone else. */
    fun take(owner: String, token: UndoToken): (suspend () -> Unit)? =
        synchronized(lock) {
            val e = entries[token.value] ?: return null
            if (e.owner != owner) return null
            entries.remove(token.value)
            e.action
        }

    /** Drops [token] without running it (the operation became permanent). */
    fun discard(token: UndoToken) {
        synchronized(lock) { entries.remove(token.value) }
    }

    /** Runs the inverse registered under [token] for [owner]. */
    suspend fun undo(owner: String, token: UndoToken): Outcome<Unit> {
        val action = take(owner, token) ?: return Outcome.Failure(LumaError.NotFound)
        return guarded { action() }
    }

    private companion object {
        const val MAX_ENTRIES = 64
    }
}

/**
 * Emits the first value at once, then at most one value per [periodMillis], always the latest
 * (trailing values are never lost). For live counters and streaming results.
 */
fun <T> Flow<T>.throttleLatest(periodMillis: Long): Flow<T> =
    conflate().transform {
        emit(it)
        delay(periodMillis)
    }

/**
 * Runs [block] mapping expected platform failures to [LumaError]; cancellation always propagates.
 * Unexpected bugs (programming errors) still throw.
 */
suspend inline fun <T> guarded(crossinline block: suspend () -> T): Outcome<T> =
    try {
        Outcome.Success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: java.io.IOException) {
        Outcome.Failure(LumaError.Io(e.message))
    } catch (_: SecurityException) {
        Outcome.Failure(LumaError.AccessRevoked)
    } catch (e: android.database.SQLException) {
        // The bundled driver's androidx.sqlite.SQLiteException is this type on Android.
        Outcome.Failure(LumaError.Io(e.message))
    }

/** SQLite bind-variable budget per statement (999 on old builds; stay well below). */
const val MAX_BIND: Int = 900

/** Splits [ids] into bind-safe chunks without copying when it already fits. */
fun <T> List<T>.bindChunks(): List<List<T>> =
    if (size <= MAX_BIND) listOf(this) else chunked(MAX_BIND)

fun success(): Outcome<Unit> = Outcome.Success(Unit)

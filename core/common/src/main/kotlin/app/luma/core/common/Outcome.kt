package app.luma.core.common

import kotlin.coroutines.cancellation.CancellationException

/**
 * Result of an operation that can fail in an expected, user-explainable way. Unexpected bugs still
 * throw. Cancellation is never wrapped: it must propagate.
 */
public sealed interface Outcome<out T> {
    public data class Success<out T>(val value: T) : Outcome<T>

    public data class Failure(val error: LumaError) : Outcome<Nothing>
}

/** Expected failures. Each maps to a recoverable UI state at the smallest affected scope. */
public sealed interface LumaError {
    /** Grant reduced or revoked. Scope changed; the media is not deleted. */
    public data object AccessRevoked : LumaError

    /** Volume detached (e.g. SD card removed) or provider offline. */
    public data object SourceUnavailable : LumaError

    public data object NotFound : LumaError

    public data object NoSpace : LumaError

    public data class Io(val message: String?) : LumaError
}

public inline fun <T, R> Outcome<T>.map(transform: (T) -> R): Outcome<R> =
    when (this) {
        is Outcome.Success -> Outcome.Success(transform(value))
        is Outcome.Failure -> this
    }

/** Runs [block], mapping IO failures to [LumaError.Io] while letting cancellation propagate. */
public inline fun <T> outcomeOf(block: () -> T): Outcome<T> =
    try {
        Outcome.Success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: java.io.IOException) {
        Outcome.Failure(LumaError.Io(e.message))
    }

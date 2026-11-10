package app.luma.core.data.generation

import app.luma.core.model.ApiFormat
import app.luma.core.model.GenError
import kotlin.random.Random

/**
 * Retry rules (generation-providers.md section 2.4). Pure, so the matrix is unit-tested.
 *
 * - Retry only connect timeouts, offline-before-upload, `429` (honouring `Retry-After`) and `5xx`.
 * - Never retry `AuthFailed`, `NoCredit`, `NeedsVerification`, `ContentRefused`, `Unsupported`,
 *   `BadResponse` (the body arrived: a retry could bill twice) or `SpendCapReached`.
 * - A failure after the upload completed is not retried silently (it may have been billed), except
 *   on OpenRouter, whose failed generations are documented as not billed: one automatic retry.
 * - Exponential backoff with full jitter: caps 2 s, 6 s, 18 s; at most [MAX_ATTEMPTS] attempts.
 */
object GenerationRetryPolicy {
    const val MAX_ATTEMPTS: Int = 3

    /** Router job deadline (section 2.4). */
    const val JOB_DEADLINE_MILLIS: Long = 5 * 60_000L

    /** "Still working. This can take a minute." after this long (section 4.2). */
    const val STILL_WORKING_AFTER_MILLIS: Long = 20_000L

    private val BACKOFF_CAPS_MILLIS = longArrayOf(2_000L, 6_000L, 18_000L)

    /** Longest `Retry-After` we wait for automatically; longer ones end the attempt. */
    const val MAX_RETRY_AFTER_MILLIS: Long = 60_000L

    /**
     * Whether attempt number [attempt] (1-based, the one that just failed) may be retried
     * automatically.
     */
    fun shouldRetry(
        error: GenError,
        uploadCompleted: Boolean,
        format: ApiFormat,
        attempt: Int,
    ): Boolean {
        if (attempt >= MAX_ATTEMPTS) return false
        val afterUpload = uploadCompleted || (error is GenError.Timeout && error.afterUpload)
        return when (error) {
            // A read timeout after the upload may have been billed: only OpenRouter (failed
            // generations are not billed) gets one automatic retry; others offer "Try again".
            is GenError.Timeout ->
                if (afterUpload) format == ApiFormat.OpenRouter && attempt == 1 else true
            // Connection lost mid-upload: nothing was generated yet only if the body never left.
            GenError.Offline -> !afterUpload || (format == ApiFormat.OpenRouter && attempt == 1)
            is GenError.RateLimited -> (error.retryAfterMillis ?: 0L) <= MAX_RETRY_AFTER_MILLIS
            // The server answered with an error status, no image: retried with backoff.
            is GenError.Server -> true
            GenError.AuthFailed,
            GenError.Cancelled,
            GenError.SpendCapReached,
            is GenError.NoCredit,
            is GenError.NeedsVerification,
            is GenError.ContentRefused,
            is GenError.Unsupported,
            is GenError.BadResponse -> false
        }
    }

    /** Whether the error is worth offering a manual "Try again" for. */
    fun isRetryable(error: GenError): Boolean =
        when (error) {
            GenError.Offline,
            is GenError.Timeout,
            is GenError.RateLimited,
            is GenError.Server,
            is GenError.BadResponse -> true
            GenError.AuthFailed,
            GenError.Cancelled,
            GenError.SpendCapReached,
            is GenError.NoCredit,
            is GenError.NeedsVerification,
            is GenError.ContentRefused,
            is GenError.Unsupported -> false
        }

    /**
     * Whether a different provider may be suggested after [error]. Refusals never route around a
     * safety filter (section 3.5); a cancelled or capped job is the user's decision.
     */
    fun allowsFallback(error: GenError): Boolean =
        when (error) {
            is GenError.ContentRefused,
            GenError.Cancelled,
            GenError.SpendCapReached -> false
            else -> true
        }

    /**
     * Delay before attempt [attempt] + 1, full jitter in `[0, cap]`, or `Retry-After` when given.
     */
    fun backoffMillis(error: GenError, attempt: Int, random: Random = Random.Default): Long {
        if (error is GenError.RateLimited) {
            val after = error.retryAfterMillis
            if (after != null) return after.coerceIn(0L, MAX_RETRY_AFTER_MILLIS)
        }
        val cap = BACKOFF_CAPS_MILLIS[(attempt - 1).coerceIn(0, BACKOFF_CAPS_MILLIS.lastIndex)]
        return random.nextLong(cap + 1)
    }
}

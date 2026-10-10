package app.luma.core.generation_remote

import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.cancellableBlocking
import app.luma.core.data.generation.ImageHeaders
import app.luma.core.data.generation.RemoteEndpoint
import app.luma.core.model.ApiFormat
import app.luma.core.model.GenError
import app.luma.core.model.NetworkClass
import app.luma.core.model.Progress
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer

/** A completed HTTP exchange with a size-capped body. */
internal class HttpReply(val code: Int, val headers: Headers, val body: ByteArray) {
    val isSuccessful: Boolean
        get() = code in 200..299

    fun text(): String = body.decodeToString()
}

internal sealed interface HttpOutcome {
    class Reply(val reply: HttpReply, val uploadCompleted: Boolean) : HttpOutcome

    class Failure(val error: GenError, val uploadCompleted: Boolean) : HttpOutcome
}

/**
 * Shared OkHttp setup (section 2.4): connect 10 s, write 60 s, read per provider (120 s default,
 * 300 s max), call timeout 300 s, no silent connection retries (a re-sent upload could bill twice),
 * no automatic redirects. One connection pool for every provider; per-endpoint clients only add the
 * cleartext policy and DNS guard. No logging interceptor at all: keys and images never reach
 * logcat, in any build.
 */
@SingleIn(AppScope::class)
@Inject
class RemoteHttp(@Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher) {
    private val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(DEFAULT_READ_SECONDS, TimeUnit.SECONDS)
            .callTimeout(MAX_READ_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val clients = ConcurrentHashMap<String, OkHttpClient>()

    internal fun clientFor(
        endpoint: RemoteEndpoint,
        readSeconds: Long = DEFAULT_READ_SECONDS,
    ): OkHttpClient {
        val cleartext = endpoint.baseUrl.startsWith("http://", ignoreCase = true)
        val confirmed = endpoint.cleartextConfirmed || endpoint.network == NetworkClass.Localhost
        val cacheKey = "${endpoint.providerId.value}|$cleartext|$confirmed|$readSeconds"
        return clients.getOrPut(cacheKey) {
            val dns = PolicyDns(cleartextEndpoint = cleartext)
            base
                .newBuilder()
                .readTimeout(readSeconds.coerceIn(10, MAX_READ_SECONDS), TimeUnit.SECONDS)
                .dns(dns)
                .addInterceptor(CleartextPolicyInterceptor(lanConfirmed = confirmed, dns = dns))
                .addInterceptor(SameHostRedirectInterceptor())
                .build()
        }
    }

    /**
     * Executes on IO; cancelling the coroutine cancels the call (closes the socket). Network
     * exceptions are classified into the closed [GenError] set; cancellation always propagates.
     */
    internal suspend fun execute(
        client: OkHttpClient,
        request: Request,
        upload: CountingRequestBody? = null,
        maxBodyBytes: Long = MAX_RESPONSE_BYTES,
    ): HttpOutcome =
        withContext(io) {
            val call = client.newCall(request)
            try {
                val reply =
                    cancellableBlocking(onCancel = call::cancel) {
                        call.execute().use { resp ->
                            HttpReply(resp.code, resp.headers, readCapped(resp.body, maxBodyBytes))
                        }
                    }
                HttpOutcome.Reply(reply, upload?.completed ?: false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                // The blocking helper cancels its watcher (and the finished call) on every
                // exit. That cleanup flag cannot distinguish a policy failure from cancellation.
                currentCoroutineContext().ensureActive()
                HttpOutcome.Failure(
                    classify(e, upload?.completed ?: false),
                    upload?.completed ?: false,
                )
            }
        }

    /** Downloads a result `url` under the same host and scheme rules, size-capped (section 3.2). */
    internal suspend fun download(
        client: OkHttpClient,
        endpoint: RemoteEndpoint,
        url: String,
    ): HttpOutcome {
        val target = url.toHttpUrlOrNull()
        val baseUrl = endpoint.baseUrl.toHttpUrlOrNull()
        if (target == null || baseUrl == null || !sameOrigin(target, baseUrl)) {
            return HttpOutcome.Failure(
                GenError.BadResponse("Result link points to another address"),
                true,
            )
        }
        return when (
            val out =
                execute(
                    client,
                    Request.Builder().url(target).get().build(),
                    null,
                    MAX_DOWNLOAD_BYTES,
                )
        ) {
            is HttpOutcome.Failure -> HttpOutcome.Failure(out.error, true)
            is HttpOutcome.Reply -> HttpOutcome.Reply(out.reply, true)
        }
    }

    private fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.host == b.host && (a.scheme == b.scheme || (b.scheme == "http" && a.scheme == "https"))

    companion object {
        const val DEFAULT_READ_SECONDS: Long = 120
        const val MAX_READ_SECONDS: Long = 300
        /** Base64 of a large PNG plus JSON framing. */
        const val MAX_RESPONSE_BYTES: Long = 64L * 1024 * 1024
        const val MAX_DOWNLOAD_BYTES: Long = 30L * 1024 * 1024

        internal fun classify(e: IOException, uploadCompleted: Boolean): GenError =
            when (e) {
                is CleartextBlockedException ->
                    GenError.Unsupported(
                        "Unencrypted connections are allowed only to your own network"
                    )
                is RedirectBlockedException ->
                    GenError.BadResponse("The server redirected to another address")
                is ResponseTooLargeException -> GenError.BadResponse("The response was too large")
                is SocketTimeoutException -> GenError.Timeout(afterUpload = uploadCompleted)
                is UnknownHostException,
                is ConnectException,
                is NoRouteToHostException -> GenError.Offline
                is SSLException -> GenError.BadResponse("Certificate problem")
                // Connection reset / stream closed: treated like a lost connection.
                else -> GenError.Offline
            }

        private fun readCapped(body: ResponseBody, max: Long): ByteArray {
            val declared = body.contentLength()
            if (declared > max) throw ResponseTooLargeException()
            val source = body.source()
            val buffer = Buffer()
            while (true) {
                val read = source.read(buffer, 64 * 1024)
                if (read == -1L) break
                if (buffer.size > max) throw ResponseTooLargeException()
            }
            return buffer.readByteArray()
        }

        /** `Retry-After` in seconds (HTTP-date form is ignored: treated as unknown). */
        internal fun retryAfterMillis(headers: Headers): Long? =
            headers["Retry-After"]?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.times(1000)

        /**
         * Maps an error status to the closed [GenError] set (section 2.2). Refusals are never
         * retried or routed to another provider.
         */
        internal fun mapHttpError(
            format: ApiFormat,
            providerLabel: String,
            reply: HttpReply,
        ): GenError {
            val code = reply.code
            val text = reply.body.decodeToString().take(8_000).lowercase()
            val refusal = REFUSAL_MARKERS.any { it in text }
            return when {
                code == 401 -> GenError.AuthFailed
                code == 403 && ("verif" in text) ->
                    GenError.NeedsVerification(
                        "Verify your organization in the provider's dashboard"
                    )
                code == 403 && refusal -> GenError.ContentRefused(providerLabel)
                code == 403 -> GenError.AuthFailed
                code == 402 -> GenError.NoCredit(topUpUrl(format))
                code == 429 && ("insufficient_quota" in text || "billing" in text) ->
                    GenError.NoCredit(topUpUrl(format))
                code == 429 -> GenError.RateLimited(retryAfterMillis(reply.headers))
                format == ApiFormat.Gemini &&
                    ("api key not valid" in text || "api_key_invalid" in text) ->
                    GenError.AuthFailed
                code in 400..499 && refusal -> GenError.ContentRefused(providerLabel)
                code == 404 -> GenError.Unsupported("This address doesn't offer this feature")
                code == 413 -> GenError.Unsupported("The images are too large for this server")
                code in 400..499 -> GenError.Unsupported("The server rejected this request")
                code >= 500 -> GenError.Server(code)
                else -> GenError.BadResponse("Unexpected answer from the server")
            }
        }

        private val REFUSAL_MARKERS =
            listOf(
                "content_policy",
                "content policy",
                "moderation",
                "safety system",
                "safety_violation",
                "prohibited_content",
                "image_safety",
                "violat",
            )

        internal fun topUpUrl(format: ApiFormat): String? =
            when (format) {
                ApiFormat.OpenRouter -> "https://openrouter.ai/settings/credits"
                ApiFormat.OpenAiCompatible -> null
                ApiFormat.Gemini -> "https://aistudio.google.com/"
                ApiFormat.OnDevice -> null
            }

        /** Decodes base64 image bytes and validates them as an image of sane size. */
        internal fun decodeImage(base64: String): ByteArray? {
            val bytes =
                try {
                    java.util.Base64.getMimeDecoder().decode(base64.substringAfter("base64,"))
                } catch (e: IllegalArgumentException) {
                    return null
                }
            return bytes.takeIf { isSaneImage(it) }
        }

        /** Magic bytes and header size check; guards decompression bombs (<= 100 MP). */
        internal fun isSaneImage(bytes: ByteArray): Boolean {
            val info = ImageHeaders.read(bytes) ?: return false
            return info.widthPx.toLong() * info.heightPx <= 100_000_000L
        }

        /** Provider-embedded C2PA (JUMBF `c2pa` label) is detected and left as returned (DG7). */
        internal fun containsC2pa(bytes: ByteArray): Boolean {
            val needle =
                byteArrayOf(
                    'c'.code.toByte(),
                    '2'.code.toByte(),
                    'p'.code.toByte(),
                    'a'.code.toByte(),
                )
            val limit = minOf(bytes.size - needle.size, 512 * 1024)
            var i = 0
            while (i <= limit) {
                if (
                    bytes[i] == needle[0] &&
                        bytes[i + 1] == needle[1] &&
                        bytes[i + 2] == needle[2] &&
                        bytes[i + 3] == needle[3]
                ) {
                    return true
                }
                i++
            }
            return false
        }
    }
}

internal class ResponseTooLargeException : IOException("Response too large")

/**
 * Wraps a request body to report upload progress, throttled to at most ~4 Hz plus a final call, and
 * to record whether the body was fully written (a failure after that may have been billed).
 */
internal class CountingRequestBody(
    private val delegate: RequestBody,
    private val onProgress: (Progress) -> Unit,
) : RequestBody() {
    @Volatile
    var completed: Boolean = false
        private set

    override fun contentType(): MediaType? = delegate.contentType()

    override fun contentLength(): Long = delegate.contentLength()

    override fun isOneShot(): Boolean = true

    override fun writeTo(sink: BufferedSink) {
        val total = contentLength().takeIf { it > 0 }
        var written = 0L
        var lastEmit = 0L
        val counting =
            object : ForwardingSink(sink) {
                override fun write(source: Buffer, byteCount: Long) {
                    super.write(source, byteCount)
                    written += byteCount
                    val now = System.nanoTime()
                    if (now - lastEmit >= THROTTLE_NANOS) {
                        lastEmit = now
                        onProgress(Progress(written, total))
                    }
                }
            }
        val buffered = counting.buffer()
        delegate.writeTo(buffered)
        buffered.flush()
        completed = true
        onProgress(Progress(written, total ?: written))
    }

    private companion object {
        const val THROTTLE_NANOS = 250_000_000L
    }
}

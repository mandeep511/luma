package app.luma.core.generation_remote

import app.luma.core.data.generation.HostClassifier
import app.luma.core.data.generation.HostClassifier.HostClass
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/** A request the cleartext policy refused. Never retried; mapped to a calm "not allowed" state. */
class CleartextBlockedException(message: String) : IOException(message)

/** A redirect the policy refused (other host, or https -> http). */
class RedirectBlockedException(message: String) : IOException(message)

/**
 * The sole gate for unencrypted traffic (section 3.2; the platform config permits cleartext because
 * static rules can't list user-entered LAN addresses):
 * - `https://` anywhere: allowed (system trust store).
 * - `http://` to localhost: allowed.
 * - `http://` to a LAN address: allowed only after the one-time per-provider confirmation.
 * - `http://` to anything public, including a hostname that resolves to a public address: refused.
 */
class CleartextPolicyInterceptor(
    private val lanConfirmed: Boolean,
    private val dns: Dns = Dns.SYSTEM,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        check(url)
        return chain.proceed(chain.request())
    }

    fun check(url: HttpUrl) {
        if (url.isHttps) return
        when (classOf(url.host)) {
            HostClass.Localhost -> Unit
            HostClass.Lan ->
                if (!lanConfirmed) {
                    throw CleartextBlockedException(
                        "Unencrypted server on your network not confirmed"
                    )
                }
            HostClass.Public ->
                throw CleartextBlockedException("Unencrypted connection to a public address")
        }
    }

    /**
     * Literal or `.local`/localhost names classify directly; other names by their resolved
     * addresses.
     */
    private fun classOf(host: String): HostClass {
        val direct = HostClassifier.classify(host)
        if (direct != HostClass.Public || HostClassifier.isLiteralAddress(host)) return direct
        val addresses =
            try {
                dns.lookup(host)
            } catch (e: UnknownHostException) {
                throw e
            }
        return PolicyDns.classOfAll(addresses)
    }
}

/**
 * DNS guard for cleartext endpoints: when the endpoint is `http://`, every resolved address must be
 * localhost or LAN, so a name cannot be re-pointed at a public host between check and connect.
 */
class PolicyDns(private val cleartextEndpoint: Boolean, private val delegate: Dns = Dns.SYSTEM) :
    Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = delegate.lookup(hostname)
        if (!cleartextEndpoint) return addresses
        val allowed = addresses.filter { classOf(it) != HostClass.Public }
        if (allowed.isEmpty()) throw UnknownHostException("$hostname has no local address")
        return allowed
    }

    companion object {
        fun classOf(address: InetAddress): HostClass {
            if (address.isLoopbackAddress) return HostClass.Localhost
            if (address.isSiteLocalAddress || address.isLinkLocalAddress) return HostClass.Lan
            return HostClassifier.classify(address.hostAddress ?: return HostClass.Public)
        }

        /** The weakest class among [addresses]: any public address makes the name public. */
        fun classOfAll(addresses: List<InetAddress>): HostClass {
            if (addresses.isEmpty()) return HostClass.Public
            var result = HostClass.Localhost
            for (a in addresses) {
                when (classOf(a)) {
                    HostClass.Public -> return HostClass.Public
                    HostClass.Lan -> result = HostClass.Lan
                    HostClass.Localhost -> Unit
                }
            }
            return result
        }
    }
}

/**
 * Redirects (section 3.2): same scheme, host and port only, GET/HEAD only, at most [MAX] hops.
 * OkHttp's own redirect following is off on every client, so `Authorization` never crosses hosts
 * and https never downgrades to http.
 */
class SameHostRedirectInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        var response = chain.proceed(request)
        var hops = 0
        while (response.isRedirect && hops < MAX) {
            val location = response.header("Location") ?: return response
            val target = request.url.resolve(location) ?: return response
            if (
                target.scheme != request.url.scheme ||
                    target.host != request.url.host ||
                    target.port != request.url.port
            ) {
                response.close()
                throw RedirectBlockedException("Redirect to another address refused")
            }
            if (request.method != "GET" && request.method != "HEAD") return response
            response.close()
            request = request.newBuilder().url(target).build()
            response = chain.proceed(request)
            hops++
        }
        return response
    }

    private companion object {
        const val MAX = 3
    }
}

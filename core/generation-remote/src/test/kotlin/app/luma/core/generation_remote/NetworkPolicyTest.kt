package app.luma.core.generation_remote

import app.luma.core.data.generation.RemoteEndpoint
import app.luma.core.data.generation.RemoteResult
import app.luma.core.model.ApiFormat
import app.luma.core.model.GenError
import app.luma.core.model.NetworkClass
import app.luma.core.model.ProviderId
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkPolicyTest {
    private fun dns(vararg ips: String) = Dns { _ -> ips.map { InetAddress.getByName(it) } }

    @Test
    fun httpsAlwaysPasses() {
        CleartextPolicyInterceptor(lanConfirmed = false).check("https://api.openai.com/v1/models".toHttpUrl())
    }

    @Test
    fun httpToPublicAddressIsRefused() {
        val policy = CleartextPolicyInterceptor(lanConfirmed = true)
        assertThrows(CleartextBlockedException::class.java) { policy.check("http://8.8.8.8/v1/images/edits".toHttpUrl()) }
    }

    @Test
    fun httpToNameResolvingPubliclyIsRefused() {
        val policy = CleartextPolicyInterceptor(lanConfirmed = true, dns = dns("93.184.216.34"))
        assertThrows(CleartextBlockedException::class.java) { policy.check("http://example.com/v1".toHttpUrl()) }
    }

    @Test
    fun httpToLanNeedsConfirmation() {
        val url = "http://192.168.1.20:8080/v1/images/generations".toHttpUrl()
        assertThrows(CleartextBlockedException::class.java) { CleartextPolicyInterceptor(lanConfirmed = false).check(url) }
        CleartextPolicyInterceptor(lanConfirmed = true).check(url)
        CleartextPolicyInterceptor(lanConfirmed = true).check("http://100.101.102.103/v1".toHttpUrl()) // Tailscale
        CleartextPolicyInterceptor(lanConfirmed = true, dns = dns("10.0.0.5")).check("http://homeserver/v1".toHttpUrl())
    }

    @Test
    fun httpToLocalhostPassesWithoutConfirmation() {
        CleartextPolicyInterceptor(lanConfirmed = false).check("http://localhost:11434/v1".toHttpUrl())
        CleartextPolicyInterceptor(lanConfirmed = false).check("http://127.0.0.1:8080/v1".toHttpUrl())
    }

    @Test
    fun policyDnsDropsPublicAddressesForCleartextEndpoints() {
        val guard = PolicyDns(cleartextEndpoint = true, delegate = dns("192.168.1.9", "93.184.216.34"))
        assertEquals(listOf(InetAddress.getByName("192.168.1.9")), guard.lookup("nas.local"))
        val publicOnly = PolicyDns(cleartextEndpoint = true, delegate = dns("93.184.216.34"))
        assertThrows(java.net.UnknownHostException::class.java) { publicOnly.lookup("evil.example") }
    }

    @Test
    fun blockedCleartextBecomesUnsupportedNotRetried() = runTest {
        val http = RemoteHttp(Dispatchers.IO)
        val ep =
            RemoteEndpoint(ProviderId("p"), ApiFormat.OpenAiCompatible, "http://8.8.8.8/v1", NetworkClass.PublicHttps, null, true)
        val r = OpenAiCompatibleImages(http).listModels(ep) as RemoteResult.Err
        assertTrue(r.error is GenError.Unsupported)
    }

    @Test
    fun crossHostRedirectIsRefused() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://elsewhere.example/v1/models"))
            val ep =
                RemoteEndpoint(
                    ProviderId("p"),
                    ApiFormat.OpenAiCompatible,
                    server.url("/v1").toString().trimEnd('/'),
                    NetworkClass.Localhost,
                    null,
                    true,
                )
            val r = OpenAiCompatibleImages(RemoteHttp(Dispatchers.IO)).listModels(ep) as RemoteResult.Err
            assertTrue(r.error is GenError.BadResponse)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}

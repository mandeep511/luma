package app.luma.core.generation_remote

import app.luma.core.data.generation.CapabilityOverrides
import app.luma.core.data.generation.RemoteEndpoint
import app.luma.core.data.generation.RemoteGenCall
import app.luma.core.data.generation.RemoteResult
import app.luma.core.data.generation.Secret
import app.luma.core.model.ApiFormat
import app.luma.core.model.GenError
import app.luma.core.model.GenFeature
import app.luma.core.model.GenSize
import app.luma.core.model.ModelId
import app.luma.core.model.NetworkClass
import app.luma.core.model.ProviderId
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AdaptersTest {
    private lateinit var server: MockWebServer
    private val http = RemoteHttp(Dispatchers.IO)
    private val png = SyntheticImages.redSquare(64)
    private val pngB64 = Base64.getEncoder().encodeToString(png)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun endpoint(format: ApiFormat, path: String, key: String? = "sk-test") =
        RemoteEndpoint(
            providerId = ProviderId("test-${format.name}"),
            format = format,
            baseUrl = server.url(path).toString().trimEnd('/'),
            network = NetworkClass.Localhost,
            apiKey = key?.let(::Secret),
            cleartextConfirmed = true,
        )

    private fun call(images: Int) =
        RemoteGenCall(
            feature = GenFeature.OutfitPreview,
            prompt = "Arrange as a studio flat-lay",
            images = emptyList(),
            size = GenSize(1024, 1024),
            count = 1,
            seed = null,
            maxEdge = 1024,
        ) to List(images) { SanitizedImage(png, "image/png", 64, 64) }

    private fun json(body: String, code: Int = 200) =
        MockResponse()
            .setResponseCode(code)
            .setHeader("Content-Type", "application/json")
            .setBody(body)

    // --- OpenAI-compatible ---

    @Test
    fun openAiEditsSendsRepeatedImagePartsAsMultipart() = runTest {
        server.enqueue(json("""{"data":[{"b64_json":"$pngB64"}]}"""))
        val (c, imgs) = call(3)
        val result =
            OpenAiCompatibleImages(http).generate(
                endpoint(ApiFormat.OpenAiCompatible, "/v1"),
                ModelId("gpt-image-2"),
                c,
                imgs,
            ) {}

        val req = server.takeRequest()
        assertEquals("/v1/images/edits", req.path)
        assertEquals("Bearer sk-test", req.getHeader("Authorization"))
        assertTrue(req.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        val body = req.body.readUtf8()
        assertEquals(3, Regex("name=\"image\\[]\"").findAll(body).count())
        assertTrue("name=\"model\"" in body)
        assertTrue("image_1.png" in body)
        assertFalse("response_format" in body)
        val ok = result as RemoteResult.Ok
        assertEquals(64, ok.value.widthPx)
        assertEquals("image/png", ok.value.mimeType)
    }

    @Test
    fun openAiTextOnlyUsesGenerationsJson() = runTest {
        server.enqueue(json("""{"data":[{"b64_json":"$pngB64"}]}"""))
        val (c, imgs) = call(0)
        OpenAiCompatibleImages(http).generate(
            endpoint(ApiFormat.OpenAiCompatible, "/v1"),
            ModelId("m"),
            c,
            imgs,
        ) {}
        val req = server.takeRequest()
        assertEquals("/v1/images/generations", req.path)
        val body = req.body.readUtf8()
        assertTrue("\"prompt\"" in body)
        assertTrue("\"size\":\"1024x1024\"" in body)
        assertFalse("response_format" in body)
    }

    @Test
    fun keylessLanServerSendsNoAuthorization() = runTest {
        server.enqueue(json("""{"data":[{"id":"flux-kontext"}]}"""))
        val r =
            OpenAiCompatibleImages(http)
                .listModels(endpoint(ApiFormat.OpenAiCompatible, "/v1", key = null))
        assertEquals(null, server.takeRequest().getHeader("Authorization"))
        assertEquals("flux-kontext", (r as RemoteResult.Ok).value.single().id.value)
    }

    @Test
    fun customServerNeverAssumesMultiReference() {
        val adapter = OpenAiCompatibleImages(http)
        val ep = endpoint(ApiFormat.OpenAiCompatible, "/v1")
        assertEquals(
            0,
            adapter.capabilities(ep, ModelId("x"), null, CapabilityOverrides()).maxReferenceImages,
        )
        assertEquals(
            1,
            adapter
                .capabilities(ep, ModelId("x"), null, CapabilityOverrides(editsDeclared = true))
                .maxReferenceImages,
        )
        assertEquals(
            OpenAiCompatibleImages.CUSTOM_MULTI_REFERENCES,
            adapter
                .capabilities(
                    ep,
                    ModelId("x"),
                    null,
                    CapabilityOverrides(editsDeclared = true, severalDeclared = true),
                )
                .maxReferenceImages,
        )
    }

    @Test
    fun errorStatusesMapToClosedSet() = runTest {
        val adapter = OpenAiCompatibleImages(http)
        val ep = endpoint(ApiFormat.OpenAiCompatible, "/v1")
        val (c, imgs) = call(1)

        server.enqueue(json("""{"error":{"message":"bad key"}}""", 401))
        assertEquals(
            GenError.AuthFailed,
            (adapter.generate(ep, ModelId("m"), c, imgs) {} as RemoteResult.Err).error,
        )

        server.enqueue(json("""{"error":{}}""", 429).setHeader("Retry-After", "7"))
        assertEquals(
            GenError.RateLimited(7_000),
            (adapter.generate(ep, ModelId("m"), c, imgs) {} as RemoteResult.Err).error,
        )

        server.enqueue(json("""{"error":{"code":"insufficient_quota"}}""", 429))
        assertTrue(
            (adapter.generate(ep, ModelId("m"), c, imgs) {} as RemoteResult.Err).error
                is GenError.NoCredit
        )

        server.enqueue(json("""{"error":{"code":"content_policy_violation"}}""", 400))
        assertTrue(
            (adapter.generate(ep, ModelId("m"), c, imgs) {} as RemoteResult.Err).error
                is GenError.ContentRefused
        )

        server.enqueue(json("""{"error":"boom"}""", 503))
        val server5xx = adapter.generate(ep, ModelId("m"), c, imgs) {} as RemoteResult.Err
        assertEquals(GenError.Server(503), server5xx.error)
        assertTrue(server5xx.uploadCompleted)

        server.enqueue(json("""{"data":[{"b64_json":"bm90IGFuIGltYWdl"}]}"""))
        assertTrue(
            (adapter.generate(ep, ModelId("m"), c, imgs) {} as RemoteResult.Err).error
                is GenError.BadResponse
        )
    }

    @Test
    fun uploadProgressEndsWithCompleteTotal() = runTest {
        server.enqueue(json("""{"data":[{"b64_json":"$pngB64"}]}"""))
        val (c, imgs) = call(2)
        val seen = ArrayList<app.luma.core.model.Progress>()
        OpenAiCompatibleImages(http).generate(
            endpoint(ApiFormat.OpenAiCompatible, "/v1"),
            ModelId("m"),
            c,
            imgs,
        ) {
            seen += it
        }
        val last = seen.last()
        assertNotNull(last.total)
        assertEquals(last.total, last.done)
    }

    // --- OpenRouter ---

    @Test
    fun openRouterSendsInputReferencesAndReadsCost() = runTest {
        server.enqueue(
            json(
                """{"data":[{"id":"google/gemini-2.5-flash-image","name":"Flash Image",
                   "supported_parameters":["input_references","aspect_ratio"],"pricing":{"image_output":"0.039"}}]}"""
            )
        )
        server.enqueue(
            json(
                """{"data":[{"b64_json":"$pngB64","media_type":"image/png"}],"usage":{"cost":0.04}}"""
            )
        )
        val adapter = OpenRouterImages(http)
        val ep = endpoint(ApiFormat.OpenRouter, "/api/v1")

        val models = (adapter.listModels(ep) as RemoteResult.Ok).value
        assertEquals("/api/v1/images/models", server.takeRequest().path)
        val model = models.single()
        assertTrue(model.capabilities.imageEdit)
        assertEquals(OpenRouterImages.DEFAULT_MAX_REFERENCES, model.capabilities.maxReferenceImages)
        assertEquals(39_000L, model.pricePerImage?.micros)

        val (c, imgs) = call(2)
        val r = adapter.generate(ep, model.id, c, imgs) {} as RemoteResult.Ok
        val req = server.takeRequest()
        assertEquals("/api/v1/images", req.path)
        assertEquals("Gallery", req.getHeader("X-Title"))
        val body = req.body.readUtf8()
        assertEquals(2, Regex("data:image/png;base64,").findAll(body).count())
        assertTrue("\"aspect_ratio\":\"1:1\"" in body)
        assertEquals(40_000L, r.value.costMicrosUsd)
    }

    @Test
    fun openRouterKeyBalanceAndNoCredit() = runTest {
        server.enqueue(json("""{"data":{"limit":5.0,"limit_remaining":2.31,"usage":2.69}}"""))
        val adapter = OpenRouterImages(http)
        val ep = endpoint(ApiFormat.OpenRouter, "/api/v1")
        val account = (adapter.account(ep) as RemoteResult.Ok).value
        assertEquals("/api/v1/key", server.takeRequest().path)
        assertEquals(2_310_000L, account?.remainingMicrosUsd)

        server.enqueue(json("""{"error":{"message":"Insufficient credits"}}""", 402))
        val (c, imgs) = call(1)
        val err = adapter.generate(ep, ModelId("m"), c, imgs) {} as RemoteResult.Err
        assertEquals(GenError.NoCredit("https://openrouter.ai/settings/credits"), err.error)
    }

    // --- Gemini ---

    @Test
    fun geminiSendsInlinePartsWithHeaderKey() = runTest {
        server.enqueue(
            json(
                """{"candidates":[{"content":{"parts":[{"text":"here"},
                   {"inlineData":{"mimeType":"image/png","data":"$pngB64"}}]},"finishReason":"STOP"}]}"""
            )
        )
        val (c, imgs) = call(3)
        val r =
            GeminiNativeImages(http).generate(
                endpoint(ApiFormat.Gemini, "/v1beta"),
                ModelId("gemini-3.1-flash-image"),
                c,
                imgs,
            ) {} as RemoteResult.Ok
        val req = server.takeRequest()
        assertEquals("/v1beta/models/gemini-3.1-flash-image:generateContent", req.path)
        assertEquals("sk-test", req.getHeader("x-goog-api-key"))
        assertEquals(null, req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertEquals(3, Regex("\"inlineData\"").findAll(body).count())
        assertTrue("\"text\":\"Arrange as a studio flat-lay\"" in body)
        assertTrue(r.value.providerSignals == true) // SynthID documented, recorded, never stripped
    }

    @Test
    fun geminiBlockedPromptIsRefusal() = runTest {
        server.enqueue(json("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        val (c, imgs) = call(1)
        val err =
            GeminiNativeImages(http).generate(
                endpoint(ApiFormat.Gemini, "/v1beta"),
                ModelId("gemini-3-pro-image"),
                c,
                imgs,
            ) {} as RemoteResult.Err
        assertTrue(err.error is GenError.ContentRefused)
    }

    @Test
    fun geminiReferenceLimits() {
        val adapter = GeminiNativeImages(http)
        val ep = endpoint(ApiFormat.Gemini, "/v1beta")
        assertEquals(
            14,
            adapter
                .capabilities(ep, ModelId("gemini-3.1-flash-image"), null, CapabilityOverrides())
                .maxReferenceImages,
        )
        assertEquals(
            9,
            adapter
                .capabilities(ep, ModelId("gemini-3-pro-image"), null, CapabilityOverrides())
                .maxReferenceImages,
        )
    }
}

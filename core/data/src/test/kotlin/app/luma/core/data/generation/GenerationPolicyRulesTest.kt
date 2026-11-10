package app.luma.core.data.generation

import app.luma.core.model.ApiFormat
import app.luma.core.model.CutoutRef
import app.luma.core.model.GenError
import app.luma.core.model.GenFeature
import app.luma.core.model.GenInput
import app.luma.core.model.GenSize
import app.luma.core.model.GenerationRequest
import app.luma.core.model.MediaId
import app.luma.core.model.ModelId
import app.luma.core.model.NetworkClass
import app.luma.core.model.NormBox
import app.luma.core.model.OutfitId
import app.luma.core.model.ReferencePhotoId
import app.luma.core.model.WardrobeItemId
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationRetryPolicyTest {
    private val p = GenerationRetryPolicy

    @Test
    fun neverRetriesAuthCreditRefusalOrUnsupported() {
        for (e in
            listOf(
                GenError.AuthFailed,
                GenError.NoCredit(null),
                GenError.ContentRefused("x"),
                GenError.Unsupported("y"),
                GenError.NeedsVerification("z"),
                GenError.BadResponse("b"),
            )) {
            assertFalse(
                e.toString(),
                p.shouldRetry(
                    e,
                    uploadCompleted = false,
                    format = ApiFormat.OpenAiCompatible,
                    attempt = 1,
                ),
            )
        }
    }

    @Test
    fun readTimeoutAfterUploadIsNotRetriedSilentlyExceptOpenRouterOnce() {
        val t = GenError.Timeout(afterUpload = true)
        assertFalse(p.shouldRetry(t, true, ApiFormat.OpenAiCompatible, 1))
        assertFalse(p.shouldRetry(t, true, ApiFormat.Gemini, 1))
        assertTrue(p.shouldRetry(t, true, ApiFormat.OpenRouter, 1))
        assertFalse(p.shouldRetry(t, true, ApiFormat.OpenRouter, 2))
    }

    @Test
    fun connectTimeoutServerErrorsAndRateLimitsRetryUpToThreeAttempts() {
        assertTrue(p.shouldRetry(GenError.Timeout(false), false, ApiFormat.OpenAiCompatible, 1))
        assertTrue(p.shouldRetry(GenError.Server(503), true, ApiFormat.OpenAiCompatible, 2))
        assertFalse(p.shouldRetry(GenError.Server(503), true, ApiFormat.OpenAiCompatible, 3))
        assertTrue(p.shouldRetry(GenError.RateLimited(5_000), false, ApiFormat.Gemini, 1))
        assertFalse(p.shouldRetry(GenError.RateLimited(10 * 60_000), false, ApiFormat.Gemini, 1))
    }

    @Test
    fun backoffUsesFullJitterUnderCapsAndHonoursRetryAfter() {
        val r = Random(42)
        repeat(50) {
            assertTrue(p.backoffMillis(GenError.Server(500), 1, r) in 0..2_000)
            assertTrue(p.backoffMillis(GenError.Server(500), 2, r) in 0..6_000)
            assertTrue(p.backoffMillis(GenError.Server(500), 3, r) in 0..18_000)
        }
        assertEquals(7_000, p.backoffMillis(GenError.RateLimited(7_000), 1, r))
    }

    @Test
    fun refusalNeverFallsBack() {
        assertFalse(p.allowsFallback(GenError.ContentRefused("OpenRouter")))
        assertTrue(p.allowsFallback(GenError.Server(502)))
    }
}

class SpendRulesTest {
    private val quarter = 250_000L
    private val five = 5_000_000L

    @Test
    fun asksAboveThreshold() {
        assertEquals(
            SpendDecision.Ok,
            SpendRules.decide(40_000, quarter, null, 0, null, 0, free = false),
        )
        assertEquals(
            SpendDecision.Ask,
            SpendRules.decide(300_000, quarter, null, 0, null, 0, free = false),
        )
    }

    @Test
    fun monthlyCapReached() {
        assertEquals(
            SpendDecision.CapReached,
            SpendRules.decide(40_000, quarter, five, five, null, 0, free = false),
        )
        assertEquals(
            SpendDecision.CapReached,
            SpendRules.decide(40_000, quarter, five, five - 10_000, null, 0, free = false),
        )
        assertEquals(
            SpendDecision.Ok,
            SpendRules.decide(40_000, quarter, five, 1_000_000, null, 0, free = false),
        )
    }

    @Test
    fun providerCapApplies() {
        assertEquals(
            SpendDecision.CapReached,
            SpendRules.decide(40_000, null, null, 0, 1_000_000, 990_000, free = false),
        )
    }

    @Test
    fun unknownPriceAsksOnlyWhenProtected() {
        assertEquals(
            SpendDecision.Ask,
            SpendRules.decide(null, quarter, null, 0, null, 0, free = false),
        )
        assertEquals(
            SpendDecision.Ok,
            SpendRules.decide(null, null, null, 0, null, 0, free = false),
        )
    }

    @Test
    fun freeServersNeverAsk() {
        assertEquals(
            SpendDecision.Ok,
            SpendRules.decide(null, quarter, five, five, null, 0, free = true),
        )
    }

    @Test
    fun centsToMicros() {
        assertEquals(quarter, GenerationPolicySource.centsToMicros(25))
        assertEquals(five, GenerationPolicySource.centsToMicros(500))
    }
}

class HostClassifierTest {
    private fun c(h: String) = HostClassifier.classify(h)

    @Test
    fun classifies() {
        assertEquals(HostClassifier.HostClass.Localhost, c("localhost"))
        assertEquals(HostClassifier.HostClass.Localhost, c("127.0.0.1"))
        assertEquals(HostClassifier.HostClass.Localhost, c("[::1]"))
        assertEquals(HostClassifier.HostClass.Lan, c("192.168.1.20"))
        assertEquals(HostClassifier.HostClass.Lan, c("10.1.2.3"))
        assertEquals(HostClassifier.HostClass.Lan, c("172.20.0.1"))
        assertEquals(HostClassifier.HostClass.Lan, c("100.64.0.1"))
        assertEquals(HostClassifier.HostClass.Lan, c("nas.local"))
        assertEquals(HostClassifier.HostClass.Lan, c("fd12:3456::1"))
        assertEquals(HostClassifier.HostClass.Public, c("172.32.0.1"))
        assertEquals(HostClassifier.HostClass.Public, c("8.8.8.8"))
        assertEquals(HostClassifier.HostClass.Public, c("api.openai.com"))
        assertEquals(HostClassifier.HostClass.Public, c("2606:4700::1111"))
    }

    @Test
    fun networkClassFromScheme() {
        assertEquals(NetworkClass.LanHttp, HostClassifier.networkClassOf("http", "192.168.1.2"))
        assertEquals(NetworkClass.Localhost, HostClassifier.networkClassOf("http", "localhost"))
        assertEquals(
            NetworkClass.PublicHttps,
            HostClassifier.networkClassOf("https", "openrouter.ai"),
        )
    }

    @Test
    fun urlParts() {
        assertEquals(
            UrlParts("http", "192.168.1.20", 8080),
            UrlParts.parse("http://192.168.1.20:8080/v1"),
        )
        assertEquals(UrlParts("https", "::1", 443), UrlParts.parse("https://[::1]:443/v1"))
        assertEquals("api.openai.com", UrlParts.parse("https://API.openai.com/v1")?.host)
        assertNull(UrlParts.parse("ftp://x"))
    }
}

class RenderKeysAndCompositionTest {
    private fun cutout(item: Long, rev: Long = 1) =
        GenInput.GarmentCutout(
            WardrobeItemId(item),
            CutoutRef("c$item", rev, 800, 1000, MediaId(item * 10), NormBox.Full),
        )

    private fun request(vararg inputs: GenInput, seed: Long? = null) =
        GenerationRequest(
            GenFeature.OutfitOnYou,
            "prompt",
            inputs.toList(),
            GenSize(1024, 1536),
            1,
            seed,
            OutfitId(7),
        )

    private fun key(r: GenerationRequest) =
        RenderKeys.of(r, ApiFormat.OpenRouter, "openrouter.ai", ModelId("m"), 1024)

    @Test
    fun keyChangesWithReferenceRevisionMaskRevisionAndSeed() {
        val base = request(GenInput.Reference(ReferencePhotoId(1), 3), cutout(1), cutout(2))
        assertEquals(key(base), key(base.copy()))
        assertNotEquals(
            key(base),
            key(request(GenInput.Reference(ReferencePhotoId(1), 4), cutout(1), cutout(2))),
        )
        assertNotEquals(
            key(base),
            key(request(GenInput.Reference(ReferencePhotoId(1), 3), cutout(1, rev = 2), cutout(2))),
        )
        assertNotEquals(key(base), key(base.copy(seed = 99)))
        assertNotEquals(key(base), key(request(cutout(1), cutout(2))))
        assertEquals(64, key(base).value.length)
    }

    @Test
    fun composerPutsPersonFirstAndAppliesLadderStepOne() {
        val r =
            request(
                cutout(1),
                GenInput.Reference(ReferencePhotoId(1), 1),
                GenInput.Reference(ReferencePhotoId(2), 1),
                cutout(2),
            )
        val all = InputComposer.compose(r, 10)!!
        assertTrue(all.inputs[0] is GenInput.Reference && all.inputs[1] is GenInput.Reference)
        assertNull(all.compositionNote)

        val reduced = InputComposer.compose(r, 3)!!
        assertEquals(3, reduced.inputs.size)
        assertEquals(ReferencePhotoId(1), (reduced.inputs[0] as GenInput.Reference).reference)
        assertEquals("Used one reference photo", reduced.compositionNote)

        assertNull(InputComposer.compose(r, 2))
    }

    @Test
    fun supersessionKeyUsesOutfit() {
        assertEquals("gen.outfit(7)", SupersessionKey.of(request(cutout(1))).value)
        assertEquals(
            "gen.item(5)",
            SupersessionKey.of(request(cutout(5)).copy(outfitId = null)).value,
        )
    }

    @Test
    fun stateCodecRoundTripsQueuedRequest() {
        val r = request(GenInput.Reference(ReferencePhotoId(1), 3), cutout(1))
        val decoded = GenerationStateCodec.decodeRequest(GenerationStateCodec.encodeRequest(r))
        assertEquals(r, decoded)
    }
}

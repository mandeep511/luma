package app.luma.core.data.search

import app.luma.core.data.TestCatalog
import app.luma.core.data.ml.Embedding
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.TextEncoderState
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.util.Clock
import app.luma.core.database.model.KvEntity
import app.luma.core.model.ImageQuery
import app.luma.core.model.MediaId
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchUnavailable
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Residency is not encode time. A cold encoder load must report a calm transient state and survive
 * the query that found it cold, so the next query encodes inside the deadline instead of restarting
 * the load. Busy stays busy; the vector cache keeps a repeated query off the runtime.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SemanticPreparationTest {
    @Test
    fun gatewayAdmissionTimeoutStillRefinesTheCurrentQueryAutomatically() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val calls = AtomicInteger()
        val encoder =
            object : MlGateway by UnavailableMlGateway() {
                override fun textEncoderState() = TextEncoderState.Ready

                override suspend fun embedText(text: String, supersede: String?): Embedding {
                    if (calls.incrementAndGet() == 1) {
                        delay(2_100)
                        return Embedding.Unavailable(SearchUnavailable.RuntimeBusy)
                    }
                    return Embedding.Ok(queryVector(), "test")
                }
            }
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                val updates =
                    withTimeout(12_000) {
                        engine.semanticUpdates(engine.plan(SearchQuery(text = "shirt"))).toList()
                    }
                assertTrue(updates.any { it.second == SearchUnavailable.RuntimeBusy })
                assertEquals(null, updates.last().second)
                assertEquals(1, updates.last().first.size)
                assertEquals(2, calls.get())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun aNewQueryGetsItsOwnEncodeAfterSharingAnOlderAdmissionWait() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder =
            SimulatedEncoder(loadMs = 0, encodeMs = 3_200, initialState = TextEncoderState.Ready)
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                assertEquals(
                    SearchUnavailable.Preparing,
                    engine.semanticHits(engine.plan(SearchQuery(text = "old query")), false).second,
                )
                val updates =
                    withTimeout(15_000) {
                        engine
                            .semanticUpdates(engine.plan(SearchQuery(text = "new query")))
                            .toList()
                    }
                assertEquals(null, updates.last().second)
                assertEquals(1, updates.last().first.size)
                assertEquals(2, encoder.encodes.get())
                assertEquals(2, encoder.completed.get())
            } finally {
                encoder.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun colourAndGarmentEncodesAlsoSurviveResidentRuntimeContention() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder =
            SimulatedEncoder(loadMs = 0, encodeMs = 2_100, initialState = TextEncoderState.Ready)
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                val updates =
                    withTimeout(15_000) {
                        engine
                            .semanticUpdates(engine.plan(SearchQuery(text = "black shirt")))
                            .toList()
                    }
                assertEquals(null, updates.last().second)
                assertEquals(1, updates.last().first.size)
                assertEquals(
                    "full phrase, colour and garment each encode once",
                    3,
                    encoder.encodes.get(),
                )
                assertEquals(3, encoder.completed.get())
            } finally {
                encoder.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun residentEncoderDelayedByContentionRefinesWithoutCancellingOrEncodingAgain() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder =
            SimulatedEncoder(
                loadMs = 0,
                encodeMs = 3_200,
                initialState = TextEncoderState.Ready,
            )
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                val updates =
                    withTimeout(12_000) {
                        engine.semanticUpdates(engine.plan(SearchQuery(text = "shirt"))).toList()
                    }
                assertEquals(SearchUnavailable.Preparing, updates.first().second)
                assertEquals(null, updates.last().second)
                assertEquals(1, updates.last().first.size)
                assertEquals(
                    "the admitted encode must survive the UI deadline",
                    1,
                    encoder.encodes.get(),
                )
                assertEquals(1, encoder.completed.get())
            } finally {
                encoder.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun coldEncoderPreparesWithoutCancellingTheLoadAndTheNextQuerySucceeds() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder = SimulatedEncoder(loadMs = 3_000, encodeMs = 40)
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val index = index(catalog, scope)
                val engine = SearchEngine(catalog.db, index, encoder, scope, Dispatchers.IO)

                val first = engine.plan(SearchQuery(text = "black tshirt"))
                val startedAt = System.nanoTime()
                val (hits, reason) = engine.semanticHits(first, coarse = false)
                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                assertEquals(SearchUnavailable.Preparing, reason)
                assertTrue("preparing has no semantic hits yet", hits.isEmpty())
                assertTrue(
                    "the final phase must stay bounded, was ${elapsedMs}ms",
                    elapsedMs < 5_000,
                )

                // The load was started on the engine's application scope, not the query's: it
                // finishes after the query already answered. A cancelled warm would never complete.
                withTimeout(15_000) { while (!encoder.ready) delay(20) }
                withTimeout(5_000) { while (encoder.completed.get() == 0) delay(20) }
                assertTrue("the first encode was cancelled", encoder.completed.get() > 0)

                // Same session, hot encoder: a different query encodes inside the 2.5 s budget.
                val second = engine.plan(SearchQuery(text = "blue shirt"))
                val secondAt = System.nanoTime()
                val (secondHits, secondReason) = engine.semanticHits(second, coarse = false)
                val secondMs = (System.nanoTime() - secondAt) / 1_000_000
                assertEquals(null, secondReason)
                assertEquals(1, secondHits.size)
                assertTrue(
                    "second query must fit the deadline, was ${secondMs}ms",
                    secondMs < 2_500,
                )
            } finally {
                encoder.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun disconnectedStartupLoadIsDetachedBeforeTheEncodeDeadline() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder =
            SimulatedEncoder(
                loadMs = 3_000,
                encodeMs = 40,
                initialState = TextEncoderState.Missing,
            )
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                assertEquals(TextEncoderState.Missing, encoder.textEncoderState())
                val first = engine.plan(SearchQuery(text = "sunset"))
                val (hits, reason) = engine.semanticHits(first, coarse = false)
                assertEquals(SearchUnavailable.Preparing, reason)
                assertTrue(hits.isEmpty())
                // Service startup and its cold load must survive the first query's bounded wait.
                withTimeout(10_000) { while (encoder.completed.get() == 0) delay(20) }
                assertEquals(TextEncoderState.Ready, encoder.textEncoderState())
                val started = System.nanoTime()
                val (secondHits, secondReason) =
                    engine.semanticHits(engine.plan(SearchQuery(text = "beach")), coarse = false)
                assertEquals(null, secondReason)
                assertEquals(1, secondHits.size)
                assertTrue(
                    "hot encode fits 2.5s",
                    (System.nanoTime() - started) / 1_000_000 < 2_500,
                )
            } finally {
                encoder.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun aThrottledRuntimeSurfacesItsReasonQuicklyAndLexicalHitsStillLand() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder =
            SimulatedEncoder(loadMs = 0, encodeMs = 0, unavailable = SearchUnavailable.Throttled)
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val row = catalog.db.mediaDao().byId(1) ?: error("missing seed row")
                catalog.db
                    .mediaDao()
                    .update(
                        listOf(
                            row.copy(displayName = "black-tshirt.jpg", relativePath = "Pictures/")
                        )
                    )
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                val plan = engine.plan(SearchQuery(text = "black tshirt"))

                val startedAt = System.nanoTime()
                val (hits, reason) = engine.semanticHits(plan, coarse = false)
                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                assertEquals(SearchUnavailable.Throttled, reason)
                assertTrue(hits.isEmpty())
                assertTrue("throttling must surface at once, was ${elapsedMs}ms", elapsedMs < 1_000)

                // Genuine contention never blocks the literal sources.
                assertTrue(engine.lexicalHits(plan).isNotEmpty())
            } finally {
                encoder.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun repeatedQueriesHitTheVectorCacheAndEncodeOnce() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder = CountingEncoder()
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)

                // A plain phrase (no colour+garment split) encodes once, then only the cache
                // answers.
                engine.semanticHits(engine.plan(SearchQuery(text = "sunset")), coarse = false)
                // Case and surrounding whitespace normalize to the same cache key.
                engine.semanticHits(engine.plan(SearchQuery(text = "Sunset")), coarse = false)
                engine.semanticHits(engine.plan(SearchQuery(text = " sunset ")), coarse = false)

                assertEquals("normalized repeats must never re-encode", 1, encoder.encodes.get())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun failedColdWarmSurfacesItsCauseAndCanRetry() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var failure: SearchUnavailable? = SearchUnavailable.RuntimeFailure
        val encoder =
            object : MlGateway by UnavailableMlGateway() {
                override fun textEncoderState() = TextEncoderState.Preparing

                override suspend fun embedText(text: String, supersede: String?): Embedding {
                    delay(30)
                    return failure?.let { Embedding.Unavailable(it) }
                        ?: Embedding.Ok(queryVector(), "test")
                }
            }
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                val plan = engine.plan(SearchQuery(text = "sunset"))
                val started = System.nanoTime()
                val (hits, reason) = engine.semanticHits(plan, coarse = false)
                assertEquals(SearchUnavailable.RuntimeFailure, reason)
                assertTrue(hits.isEmpty())
                assertTrue(
                    "a failed load is not a 1.8s preparing wait",
                    (System.nanoTime() - started) / 1_000_000 < 1_000,
                )
                failure = null
                val (retryHits, retryReason) = engine.semanticHits(plan, coarse = false)
                assertEquals(null, retryReason)
                assertEquals(1, retryHits.size)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun currentColdQueryRefinesAutomaticallyWhenPreparationCompletes() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder = SimulatedEncoder(loadMs = 2_200, encodeMs = 20)
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                val updates =
                    withTimeout(10_000) {
                        engine.semanticUpdates(engine.plan(SearchQuery(text = "sunset"))).toList()
                    }
                assertEquals(2, updates.size)
                assertEquals(SearchUnavailable.Preparing, updates.first().second)
                assertTrue(updates.first().first.isEmpty())
                assertEquals(null, updates.last().second)
                assertEquals(1, updates.last().first.size)
                assertEquals(
                    "same query completes without a second encode",
                    1,
                    encoder.encodes.get(),
                )
            } finally {
                encoder.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun cancellingPreparationSubscriptionLeavesDetachedLoadAlive() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder = SimulatedEncoder(loadMs = 2_200, encodeMs = 20)
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                val plan = engine.plan(SearchQuery(text = "sunset"))
                val first = engine.semanticUpdates(plan).take(1).toList().single()
                assertEquals(SearchUnavailable.Preparing, first.second)
                withTimeout(10_000) { while (encoder.completed.get() == 0) delay(20) }
                val replay = engine.semanticUpdates(plan).toList()
                assertEquals(1, replay.size)
                assertEquals(null, replay.single().second)
                assertEquals(1, replay.single().first.size)
            } finally {
                encoder.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun latePreparationFailureIsFinalWithoutAnAutomaticRetry() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encodes = AtomicInteger()
        val encoder =
            object : MlGateway by UnavailableMlGateway() {
                override fun textEncoderState() = TextEncoderState.Preparing

                override suspend fun embedText(text: String, supersede: String?): Embedding {
                    encodes.incrementAndGet()
                    delay(2_100)
                    return Embedding.Unavailable(SearchUnavailable.RuntimeFailure)
                }
            }
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                val updates =
                    withTimeout(10_000) {
                        engine.semanticUpdates(engine.plan(SearchQuery(text = "sunset"))).toList()
                    }
                assertEquals(
                    listOf(SearchUnavailable.Preparing, SearchUnavailable.RuntimeFailure),
                    updates.map { it.second },
                )
                assertEquals(1, encodes.get())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun revokedConsentBlocksCachedTextAndStoredImageVectors() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder = CountingEncoder()
        TestCatalog().use { catalog ->
            try {
                census(catalog)
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                val text = engine.plan(SearchQuery(text = "sunset"))
                assertEquals(1, engine.semanticHits(text, coarse = false).first.size)
                encoder.enabled = false
                val cached = engine.semanticHits(text, coarse = false)
                assertEquals(SearchUnavailable.IndexNotStarted, cached.second)
                assertTrue(cached.first.isEmpty())
                val image = engine.plan(SearchQuery(image = ImageQuery(MediaId(1))))
                for (coarse in listOf(true, false)) {
                    val result = engine.semanticHits(image, coarse)
                    assertEquals(SearchUnavailable.IndexNotStarted, result.second)
                    assertTrue(result.first.isEmpty())
                }
                assertEquals(1, encoder.encodes.get())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun anUnindexedExamplePhotoIsEncodedAtQueryTime() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val encoder =
            object : MlGateway by UnavailableMlGateway() {
                var imageEncodes = 0
                    private set

                override fun textEncoderState(): TextEncoderState = TextEncoderState.Ready

                override suspend fun embedRegion(
                    mediaId: MediaId,
                    region: app.luma.core.model.NormBox?,
                    supersede: String?,
                ): Embedding {
                    imageEncodes++
                    assertEquals(MediaId(2), mediaId)
                    assertEquals(null, region)
                    return Embedding.Ok(FloatArray(256) { if (it == 0) 1f else 0f }, "test")
                }
            }
        TestCatalog().use { catalog ->
            try {
                catalog.seed(2)
                val row = catalog.db.mediaDao().byId(1) ?: error("missing seed row")
                catalog.db
                    .searchDao()
                    .putKv(KvEntity("ml.image.identity:1", "test:${row.revision}"))
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                val query = engine.plan(SearchQuery(image = ImageQuery(MediaId(2))))
                val (hits, reason) = engine.semanticHits(query, coarse = false)
                // The source photo has no committed vector; "find similar" must not give up.
                assertEquals(null, reason)
                assertEquals(listOf(1L), hits.map { it.mediaId.value })
                assertEquals(1, encoder.imageEncodes)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun coldUnindexedImageAndRegionCompleteWithoutCancellingStartupOrEncodingTwice() = runBlocking {
        for (region in listOf(null, app.luma.core.model.NormBox(0f, 0f, 0.5f, 0.5f))) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val encodes = AtomicInteger()
            var ready = false
            val encoder =
                object : MlGateway by UnavailableMlGateway() {
                    override fun textEncoderState() =
                        if (ready) TextEncoderState.Ready else TextEncoderState.Missing

                    override suspend fun embedRegion(
                        mediaId: MediaId,
                        region: app.luma.core.model.NormBox?,
                        supersede: String?,
                    ): Embedding {
                        encodes.incrementAndGet()
                        delay(3_000)
                        ready = true
                        return Embedding.Ok(queryVector(), "test")
                    }
                }
            TestCatalog().use { catalog ->
                try {
                    census(catalog, count = 2) // Only media 1 has a committed vector.
                    val engine =
                        SearchEngine(
                            catalog.db,
                            index(catalog, scope),
                            encoder,
                            scope,
                            Dispatchers.IO,
                        )
                    val plan = engine.plan(SearchQuery(image = ImageQuery(MediaId(2), region)))
                    val updates = withTimeout(10_000) { engine.semanticUpdates(plan).toList() }
                    assertEquals(
                        listOf(SearchUnavailable.Preparing, null),
                        updates.map { it.second },
                    )
                    assertEquals(1, encodes.get())
                    assertEquals(listOf(1L), updates.last().first.map { it.mediaId.value })
                } finally {
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun aColdSourceFailureDoesNotPoisonANewerImageQuery() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                census(catalog, count = 3)
                val sources = ArrayList<Long>()
                val encoder =
                    object : MlGateway by UnavailableMlGateway() {
                        override fun textEncoderState() = TextEncoderState.Missing

                        override suspend fun embedRegion(
                            mediaId: MediaId,
                            region: app.luma.core.model.NormBox?,
                            supersede: String?,
                        ): Embedding {
                            sources += mediaId.value
                            if (mediaId.value == 2L) {
                                delay(2_200)
                                return Embedding.Unavailable(SearchUnavailable.ReferenceUnavailable)
                            }
                            return Embedding.Ok(queryVector(), "test")
                        }
                    }
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                assertEquals(
                    SearchUnavailable.Preparing,
                    engine
                        .semanticHits(
                            engine.plan(SearchQuery(image = ImageQuery(MediaId(2)))),
                            false,
                        )
                        .second,
                )
                val updates =
                    engine
                        .semanticUpdates(engine.plan(SearchQuery(image = ImageQuery(MediaId(3)))))
                        .toList()
                assertEquals(null, updates.last().second)
                assertEquals(listOf(1L), updates.last().first.map { it.mediaId.value })
                assertEquals(listOf(2L, 3L), sources)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun revokingAColdImageSourceBeforeCompletionWithholdsItsPreparedVector() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                census(catalog, count = 2)
                val encoder =
                    object : MlGateway by UnavailableMlGateway() {
                        override fun textEncoderState() = TextEncoderState.Missing

                        override suspend fun embedRegion(
                            mediaId: MediaId,
                            region: app.luma.core.model.NormBox?,
                            supersede: String?,
                        ): Embedding {
                            delay(2_200)
                            val row = catalog.db.mediaDao().byId(mediaId.value)!!
                            catalog.db.mediaDao().update(listOf(row.copy(accessible = 0)))
                            return Embedding.Ok(queryVector(), "test")
                        }
                    }
                val engine =
                    SearchEngine(catalog.db, index(catalog, scope), encoder, scope, Dispatchers.IO)
                val updates =
                    engine
                        .semanticUpdates(engine.plan(SearchQuery(image = ImageQuery(MediaId(2)))))
                        .toList()
                assertEquals(SearchUnavailable.ReferenceUnavailable, updates.last().second)
                assertTrue(updates.last().first.isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }

    /** One seeded photo with a committed unit vector, so semantic hits are real. */
    private suspend fun census(catalog: TestCatalog, count: Int = 1) {
        catalog.seed(count)
        val row = catalog.db.mediaDao().byId(1) ?: error("missing seed row")
        catalog.db.searchDao().putKv(KvEntity("ml.image.identity:1", "test:${row.revision}"))
    }

    private suspend fun index(catalog: TestCatalog, scope: CoroutineScope) =
        FlatVectorIndex(
                catalog.db,
                Clock { TestCatalog.NOW },
                scope,
                Dispatchers.IO,
                Dispatchers.Default,
            )
            .apply { put("test", listOf(1L to queryVector())) }

    private fun queryVector() = FloatArray(256) { if (it == 0) 1f else 0f }

    /**
     * A cold text encoder whose first encode pays the load (as the engine sees it when the pack has
     * just been verified). The load runs on this fake's own scope, so a cancelled caller would
     * leave [completed] at zero; that is how the test proves the engine did not cancel it.
     */
    private class SimulatedEncoder(
        private val loadMs: Long,
        private val encodeMs: Long,
        private val unavailable: SearchUnavailable? = null,
        private val initialState: TextEncoderState = TextEncoderState.Preparing,
    ) : MlGateway by UnavailableMlGateway() {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val loadLock = Any()
        private var load: Deferred<Unit>? = null

        @Volatile
        var ready = false
            private set

        val encodes = AtomicInteger()
        val completed = AtomicInteger()

        override fun textEncoderState(): TextEncoderState =
            if (unavailable != null || ready) TextEncoderState.Ready else initialState

        override fun warmTextEncoder() = Unit

        override suspend fun embedText(text: String, supersede: String?): Embedding {
            encodes.incrementAndGet()
            if (unavailable != null) return Embedding.Unavailable(unavailable)
            loadOnce().await()
            delay(encodeMs)
            completed.incrementAndGet()
            return Embedding.Ok(queryVector(), "test")
        }

        private fun loadOnce(): Deferred<Unit> =
            synchronized(loadLock) {
                load
                    ?: scope
                        .async {
                            delay(loadMs)
                            ready = true
                        }
                        .also { load = it }
            }

        fun close() = scope.cancel()

        private fun queryVector() = FloatArray(256) { if (it == 0) 1f else 0f }
    }

    /** An always-hot encoder that refuses to answer twice for the same text. */
    private class CountingEncoder : MlGateway by UnavailableMlGateway() {
        var enabled = true

        override fun semanticSearchEnabled() = enabled

        val encodes = AtomicInteger()

        override fun textEncoderState(): TextEncoderState = TextEncoderState.Ready

        override suspend fun embedText(text: String, supersede: String?): Embedding {
            encodes.incrementAndGet()
            return Embedding.Ok(FloatArray(256) { if (it == 0) 1f else 0f }, "test")
        }
    }
}

package app.luma.core.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.luma.core.data.ml.FaceAnalysis
import app.luma.core.data.ml.FaceDetection
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.people.CatalogPeopleRepository
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.BulkItem
import app.luma.core.ml.ledger.FaceEvidence
import app.luma.core.ml.ledger.MlDatabase
import app.luma.core.ml.ledger.RoomWorkLedger
import app.luma.core.ml.pipeline.BlobStore
import app.luma.core.ml.pipeline.FaceResults
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.Completion
import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.ml.scheduler.NodeOutput
import app.luma.core.ml.scheduler.Seed
import app.luma.core.ml.scheduler.WorkState
import app.luma.core.ml.vector.VectorIndex
import app.luma.core.model.FaceBox
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FaceRecord
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SourceSettingsStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The owner's sequence on the night of 18 November: face data deleted, grouping re-enabled, and
 * nothing ever processed again. The catalog purge worked (`faces = 0`) while the ML ledger's
 * `detect.face` rows still read `Done`, and the ledger treats `Done` as a result no window will
 * re-run — re-seeding adopts it, so no plan could repair the state either.
 *
 * These cases run the **real** purge path ([CatalogPeopleRepository.setConsent] with `purge =
 * true`) and the **real** runtime-side forget ([FaceEvidence] over a Room ledger, the blob store
 * and the face vector index). Only the binder hop is simulated: the gateway fake answers the same
 * three-line predicate `MlHost.reconcileFaceEvidence` applies.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FacePurgeReseedTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun purgeReturnsTheFaceLedgerToTheEvidenceStateAndAReConsentReDetects() = runBlocking {
        fixture { catalog, people, ledger, blobs, faceIndex ->
            people.setConsent(FaceGroupingConsent.Granted)

            // Committed face results: detected, embedded, durable in every store.
            val fps = commitFaceWork(ledger, blobs, faceIndex)
            // And collected: the catalog holds the face evidence.
            people.ingest((1L..3L).map { faceAnalysis(it) })
            assertEquals(3, catalog.db.peopleDao().faceCount())
            assertEquals(1, people.observePeople().first().size)

            // The owner's literal step: delete the old face data.
            people.setConsent(FaceGroupingConsent.Declined, purge = true)

            // The catalog purge worked…
            assertEquals(0, catalog.db.peopleDao().faceCount())
            assertEquals(0, catalog.db.peopleDao().personCount())
            // …and the ledger now tells the truth about the evidence: queued, not done.
            for (fp in fps) {
                val row = ledger.get(fp, AnalysisDag.DETECT_FACES)!!
                assertEquals(WorkState.Queued, row.state)
                assertNull(row.payloadRef)
                assertNull(row.outDigest)
            }
            for (fp in fps) assertNull(ledger.get(fp, AnalysisDag.EMBED_FACES))
            assertFalse(
                "the durable face record must leave with the purge",
                blobs.read(FaceResults.NODE, fps[0]) { it.read() } != null,
            )
            for (asset in 1L..3L) assertFalse(faceIndex.contains(asset))

            // Re-consent, then the window runs: the requeued roots are claimable again.
            people.setConsent(FaceGroupingConsent.Granted)
            val claimed =
                ledger.claim(
                    AnalysisDag.DETECT_FACES,
                    10,
                    leaseUntilMillis = TestCatalog.NOW + 60_000,
                    nowMillis = TestCatalog.NOW,
                )
            // Equal ranks order arbitrarily; the set is the claim.
            assertEquals(fps.toSet(), claimed.map { it.fp }.toSet())

            // The re-detection commits, its dependent is re-seeded, and a fresh collection
            // regrows the catalog's face evidence.
            for (item in claimed) {
                ledger.complete(
                    listOf(
                        Completion(
                            item.fp,
                            AnalysisDag.DETECT_FACES,
                            item.nodeKey,
                            1L,
                            NodeOutput(null, "digest-${item.fp.hex}", mapOf("faces" to 1)).encode(),
                        )
                    )
                )
            }
            people.ingest((1L..3L).map { faceAnalysis(it) })
            assertEquals(3, catalog.db.peopleDao().faceCount())
            assertEquals(1, people.observePeople().first().size)
        }
    }

    @Test
    fun anAlreadyPurgedLedgerHealsAtTheCollectionPointAndOnlyOnce() = runBlocking {
        fixture { _, people, ledger, blobs, faceIndex ->
            people.setConsent(FaceGroupingConsent.Granted)

            // The broken phone: the pre-fix purge emptied the catalog but the runtime kept its
            // results. Nothing the owner taps can restart that state.
            val fps = commitFaceWork(ledger, blobs, faceIndex)
            assertEquals(3, ledger.coverage(AnalysisDag.DETECT_FACES).done)

            // The collection point settles it before the first page could replay it back.
            assertTrue(people.reconcilePurgedFaceEvidence())
            for (fp in fps) {
                assertEquals(WorkState.Queued, ledger.get(fp, AnalysisDag.DETECT_FACES)!!.state)
                assertNull(ledger.get(fp, AnalysisDag.EMBED_FACES))
            }
            assertFalse(blobs.read(FaceResults.NODE, fps[0]) { it.read() } != null)
            for (asset in 1L..3L) assertFalse(faceIndex.contains(asset))

            // Idempotent: there is no Done face row left to forget.
            assertFalse(people.reconcilePurgedFaceEvidence())
        }
    }

    // ---------------------------------------------------------------- harness

    /**
     * The runtime side of the test: a Room ledger, the real blob store and face index in temp
     * directories, and the real [FaceEvidence] behind a gateway that answers the same predicate
     * `MlHost.reconcileFaceEvidence` applies.
     */
    private suspend fun fixture(
        block:
            suspend (
                catalog: TestCatalog,
                people: CatalogPeopleRepository,
                ledger: RoomWorkLedger,
                blobs: BlobStore,
                faceIndex: VectorIndex,
            ) -> Unit
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val mlDb =
            Room.inMemoryDatabaseBuilder<MlDatabase>(RuntimeEnvironment.getApplication())
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        try {
            TestCatalog().use { catalog ->
                catalog.seed(10)
                val ledger = RoomWorkLedger(mlDb)
                val blobs = BlobStore(temp.newFolder("luma-blobs"))
                val faceIndex =
                    VectorIndex(File(temp.newFolder("luma-face-vec"), "face-512"), dims = 64)
                        .apply { recover(0) }
                val evidence = FaceEvidence(ledger, blobs, faceIndex)
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                val people =
                    CatalogPeopleRepository(
                        catalog.db,
                        object : UnavailableMlGateway() {
                            override suspend fun reconcileFaceEvidence(
                                catalogFaceEvidenceEmpty: Boolean
                            ): Boolean {
                                if (!catalogFaceEvidenceEmpty) return false
                                if (ledger.coverage(AnalysisDag.DETECT_FACES).done == 0)
                                    return false
                                evidence.forget()
                                return true
                            }
                        },
                        UndoRegistry(),
                        Clock { TestCatalog.NOW },
                        Dispatchers.IO,
                        settings,
                    )
                block(catalog, people, ledger, blobs, faceIndex)
                faceIndex.close()
            }
        } finally {
            mlDb.close()
            scope.cancel()
        }
    }

    /**
     * Seeds the ledger exactly the way a healthy face drain leaves it: `detect.face` and
     * `face.embed` committed for media 1..3, a durable `face.result` blob per fingerprint and one
     * live identity vector per asset.
     */
    private suspend fun commitFaceWork(
        ledger: RoomWorkLedger,
        blobs: BlobStore,
        faceIndex: VectorIndex,
    ): List<ContentFp> {
        val fps = (1L..3L).map { ContentFp("fp$it") }
        for ((i, fp) in fps.withIndex()) {
            val assetId = i + 1L
            // The real sequence: the plan registers the asset, the fingerprint loop stamps it, and
            // claims and coverage join on that fingerprint.
            ledger.upsertAssets(listOf(planItem(assetId)))
            ledger.setFingerprint(AssetId(assetId), 1, fp)
            ledger.seed(listOf(Seed(fp, AnalysisDag.DETECT_FACES, "det-key", 0)))
            ledger.claim(
                AnalysisDag.DETECT_FACES,
                1,
                leaseUntilMillis = TestCatalog.NOW + 60_000,
                nowMillis = TestCatalog.NOW,
            )
            ledger.complete(
                listOf(
                    Completion(
                        fp,
                        AnalysisDag.DETECT_FACES,
                        "det-key",
                        null,
                        NodeOutput(null, "det-digest-$assetId", mapOf("faces" to 1)).encode(),
                    )
                )
            )
            ledger.seed(listOf(Seed(fp, AnalysisDag.EMBED_FACES, "embed-key", 0)))
            ledger.claim(
                AnalysisDag.EMBED_FACES,
                1,
                leaseUntilMillis = TestCatalog.NOW + 60_000,
                nowMillis = TestCatalog.NOW,
            )
            ledger.complete(
                listOf(
                    Completion(
                        fp,
                        AnalysisDag.EMBED_FACES,
                        "embed-key",
                        1L,
                        "embed-digest-$assetId",
                    )
                )
            )
            FaceResults.write(
                blobs,
                fp,
                FaceRecord(
                    assetId = assetId,
                    revision = 1,
                    faces =
                        listOf(
                            FaceBox(
                                box = NormBox(0.1f, 0.1f, 0.4f, 0.4f),
                                landmarks = emptyList(),
                                quality = 1f,
                                sizePx = 64,
                                frontal = true,
                                sharp = true,
                                occluded = false,
                                embedding = FaceResults.bytesOf(FloatArray(64) { 0.5f }),
                            )
                        ),
                    clusterKeys = listOf(null),
                    version = app.luma.core.model.AnalysisVersions.FacesYuNetArcFaceR50,
                ),
            )
            faceIndex.append(listOf(assetId), FloatArray(64) { 0.5f })
        }
        faceIndex.flush()
        return fps
    }

    /** The plan's registration of one asset, exactly as `enqueueBulk` delivers it. */
    private fun planItem(id: Long) =
        BulkItem(
            AssetRef(
                AssetId(id),
                "content://$id",
                revision = 1,
                sizeBytes = 10,
                modifiedMillis = 0,
                orientationDegrees = 0,
                mimeType = "image/jpeg",
                thumbnailPath = null,
                isScreenshot = false,
                width = 10,
                height = 10,
            ),
            rank = 0,
        )

    // A realistic runtime cluster key: never 0 — Room's autoGenerate sentinel, which would
    // silently renumber the cluster row and detach promotion from the faces that cite it.
    private val CLUSTER = 4_128_763L

    private fun faceAnalysis(media: Long) =
        FaceAnalysis(
            MediaId(media),
            listOf(
                FaceDetection(
                    box = NormBox(0.1f, 0.1f, 0.4f, 0.4f),
                    quality = 1f,
                    sizePx = 64,
                    frontal = true,
                    sharp = true,
                    occluded = false,
                    embedding = ByteArray(512) { 7 },
                )
            ),
            listOf(CLUSTER),
            listOf(false),
        )
}

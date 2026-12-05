package app.luma.core.data

import androidx.room3.useReaderConnection
import app.luma.core.common.Outcome
import app.luma.core.data.sync.SyncStats
import app.luma.core.media.MediaSourceAdapter
import app.luma.core.media.SourceBatch
import app.luma.core.media.SourceCursor
import app.luma.core.media.SyncToken
import app.luma.core.media.date.ExifDateSource
import app.luma.core.media.synthetic.SyntheticMediaSource
import app.luma.core.model.DateSource
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaSort
import app.luma.core.model.Source
import app.luma.core.model.SourceId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Sync diffing, scope-vs-deletion reconciliation, bucket triggers, EXIF backfill. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SourceSyncerTest {
    @Test
    fun sourceRevocationAndDeletionNotifyAllOwnersAfterCommit() = runBlocking {
        val src = listSource(2_100)
        catalog.syncer.fullScan(src, src.id, catalog.zone, true, false)
        val ids = catalog.db.mediaDao().visibleIdsPage(0, 2_500)
        val hidden = ids.first()
        val row = catalog.db.mediaDao().byId(hidden)!!
        catalog.db.mediaDao().update(listOf(row.copy(hidden = 4)))
        val notified = ArrayList<Long>()
        var committed = false
        val syncer =
            app.luma.core.data.sync.SourceSyncer(
                catalog.db,
                ExifDateSource { _, _ -> null },
                System::currentTimeMillis,
                onAnalysisChanged = {
                    assertTrue(committed)
                    notified.addAll(it)
                },
                onCommit = { committed = true },
            )

        assertEquals(2_100, syncer.hideSource(src.id))
        assertEquals(ids.toSet(), notified.toSet())
        assertTrue(catalog.db.mediaDao().visibleIdsPage(0, 500).isEmpty())
        notified.clear()
        assertEquals(0, syncer.hideSource(src.id))
        assertTrue("unchanged revocation is a no-op", notified.isEmpty())

        committed = false
        syncer.deleteSource(src.id)
        assertEquals(ids.toSet(), notified.toSet())
        assertTrue(ids.all { catalog.db.mediaDao().byId(it) == null })
    }

    @Test
    fun changingATrashedRevisionStillInvalidatesItsOldAnalysis() = runBlocking {
        val src = listSource(1)
        catalog.syncer.fullScan(src, src.id, catalog.zone, true, false)
        val id = catalog.db.mediaDao().visibleIdsPage(0, 10).single()
        val row = catalog.db.mediaDao().byId(id)!!
        catalog.db.mediaDao().update(listOf(row.copy(hidden = 4)))
        val notified = ArrayList<Long>()
        val syncer =
            app.luma.core.data.sync.SourceSyncer(
                catalog.db,
                ExifDateSource { _, _ -> null },
                System::currentTimeMillis,
                onAnalysisChanged = { notified.addAll(it) },
                onCommit = {},
            )
        src.items = listOf(src.items.single().copy(revision = 2))
        syncer.fullScan(src, src.id, catalog.zone, true, false)
        assertEquals(listOf(id), notified)
        assertEquals(4, catalog.db.mediaDao().byId(id)!!.hidden)
    }

    @Test
    fun deletedSourceRowsNotifyAnalysisAfterTheirCatalogCommit() = runBlocking {
        val src = listSource(10)
        catalog.syncer.fullScan(src, src.id, catalog.zone, true, false)
        val before = catalog.db.mediaDao().visibleIdsPage(0, 100)
        val notified = ArrayList<Long>()
        val syncer =
            app.luma.core.data.sync.SourceSyncer(
                catalog.db,
                ExifDateSource { _, _ -> null },
                System::currentTimeMillis,
                onAnalysisChanged = { ids ->
                    notified.addAll(ids)
                },
                onCommit = {},
            )
        src.items = src.items.take(5)
        syncer.fullScan(src, src.id, catalog.zone, true, false)
        val remaining = catalog.db.mediaDao().visibleIdsPage(0, 100).toSet()
        assertEquals(before.filter { it !in remaining }.toSet(), notified.toSet())
    }

    private var exifDate: Long? = null
    private val catalog = TestCatalog(exif = ExifDateSource { _, _ -> exifDate })

    @After fun tearDown() = catalog.close()

    /** A mutable source: tests edit [items] between passes. */
    private class ListSource(val id: Long, var items: List<MediaItem>) : MediaSourceAdapter {
        override val source: Source = synthetic(id).source

        override suspend fun scan(cursor: SourceCursor?, limit: Int): Outcome<SourceBatch> {
            val start = cursor?.value?.toInt() ?: 0
            val end = minOf(items.size, start + limit)
            return Outcome.Success(
                SourceBatch(
                    items.subList(start, end),
                    if (end < items.size) SourceCursor("$end") else null,
                )
            )
        }

        override suspend fun syncToken(): SyncToken? = null

        override suspend fun presentKeys(): Outcome<LongArray> =
            Outcome.Success(items.map { it.sourceItemKey.toLong() }.sorted().toLongArray())
    }

    private suspend fun listSource(count: Int): ListSource {
        val id = catalog.addSource()
        val generator = synthetic(id, count)
        return ListSource(id, List(count) { generator.itemAt(it) })
    }

    @Test
    fun rescanningAnUnchangedSourceWritesNothing() = runBlocking {
        val src = listSource(1_200)
        catalog.syncer.fullScan(src, src.id, catalog.zone, true, false, batchSize = 300)
        val commits = catalog.commits.get()
        val stats = catalog.syncer.fullScan(src, src.id, catalog.zone, true, false, batchSize = 300)
        assertEquals(SyncStats(), (stats as Outcome.Success).value)
        assertEquals(commits, catalog.commits.get())
        assertBucketsMatchRows()
    }

    @Test
    fun firstDiscoveryCommitsAsInsertsOnly() = runBlocking {
        val src = listSource(1_000)
        catalog.syncer.fullScan(src, src.id, catalog.zone, true, false, batchSize = 250)
        assertEquals(4, catalog.commits.get())
        assertEquals(0, catalog.mutations.get())
        assertEquals(1_000, catalog.timeline.layout(MediaSort.Taken).mediaCount)
    }

    @Test
    fun aChangedRevisionUpdatesInPlaceAndCountsAsAMutation() = runBlocking {
        val src = listSource(300)
        catalog.syncer.fullScan(src, src.id, catalog.zone, true, false)
        val target = src.items[10]
        val moved =
            target.copy(revision = 2, sortTimeMillis = target.sortTimeMillis - 400L * 86_400_000L)
        src.items = src.items.toMutableList().also { it[10] = moved }
        val stats =
            (catalog.syncer.fullScan(src, src.id, catalog.zone, true, false) as Outcome.Success)
                .value
        assertEquals(1, stats.updated)
        assertTrue(catalog.mutations.get() > 0)
        assertBucketsMatchRows()
    }

    @Test
    fun partialAccessHidesMissingItemsAndFullAccessDeletesThem() = runBlocking {
        val src = listSource(500)
        catalog.syncer.fullScan(src, src.id, catalog.zone, true, false)
        val all = src.items
        // Android 14 "selected photos": the provider now returns only 20 items.
        src.items = all.take(20)
        val partial =
            (catalog.syncer.fullScan(src, src.id, catalog.zone, deleteMissing = false, false)
                    as Outcome.Success)
                .value
        assertEquals(480, partial.hidden)
        assertEquals(20, catalog.timeline.layout(MediaSort.Taken).mediaCount)
        assertEquals(500, rowCount())
        assertBucketsMatchRows()

        // Full access again: hidden rows come back without being re-inserted (ids are kept).
        src.items = all
        val full =
            (catalog.syncer.fullScan(src, src.id, catalog.zone, deleteMissing = true, false)
                    as Outcome.Success)
                .value
        assertEquals(480, full.revived)
        assertEquals(0, full.inserted)
        assertEquals(500, catalog.timeline.layout(MediaSort.Taken).mediaCount)

        // Under full access, an item the provider no longer has is really gone.
        src.items = all.drop(1)
        val deleted =
            (catalog.syncer.fullScan(src, src.id, catalog.zone, deleteMissing = true, false)
                    as Outcome.Success)
                .value
        assertEquals(1, deleted.removed)
        assertEquals(499, rowCount())
        assertBucketsMatchRows()
    }

    @Test
    fun hidingASourceKeepsItsRowsAndEmptiesItsBuckets() = runBlocking {
        val src = listSource(200)
        catalog.syncer.fullScan(src, src.id, catalog.zone, true, false)
        assertEquals(200, catalog.syncer.hideSource(src.id))
        assertEquals(0, catalog.timeline.layout(MediaSort.Added).mediaCount)
        assertEquals(200, rowCount())
        assertBucketsMatchRows()
    }

    @Test
    fun exifBackfillUpgradesFileTimeFallbacksAndMovesTheirBuckets() = runBlocking {
        val src = listSource(600)
        catalog.syncer.fullScan(src, src.id, catalog.zone, true, exifEligible = true)
        val fallbacks =
            src.items.count {
                it.dateSource == DateSource.Modified ||
                    it.dateSource == DateSource.Added ||
                    it.dateSource == DateSource.Unknown
            }
        assertTrue(fallbacks > 0)
        exifDate = TestCatalog.ANCHOR - 3_000L * 86_400_000L // a much older true capture time
        val upgraded = catalog.syncer.backfillExif(catalog.zone)
        val imageFallbacks =
            src.items.count {
                it.kind == app.luma.core.model.MediaKind.Image &&
                    (it.dateSource == DateSource.Modified ||
                        it.dateSource == DateSource.Added ||
                        it.dateSource == DateSource.Unknown)
            }
        assertEquals(imageFallbacks, upgraded)
        // A second pass has nothing left to read.
        assertEquals(0, catalog.syncer.backfillExif(catalog.zone))
        assertBucketsMatchRows()
    }

    @Test
    fun exifBackfillYieldsToFreshMediaAndResumesUnprocessedFiles() = runBlocking {
        val src = listSource(600)
        catalog.syncer.fullScan(src, src.id, catalog.zone, true, exifEligible = true)
        val total =
            src.items.count {
                it.kind == app.luma.core.model.MediaKind.Image &&
                    (it.dateSource == DateSource.Modified ||
                        it.dateSource == DateSource.Added ||
                        it.dateSource == DateSource.Unknown)
            }
        assertTrue(total > 1)
        var reads = 0
        val syncer =
            app.luma.core.data.sync.SourceSyncer(
                catalog.db,
                ExifDateSource { _, _ ->
                    reads++
                    TestCatalog.ANCHOR - 3_000L * 86_400_000L
                },
                { TestCatalog.NOW },
                onCommit = {},
            )
        assertEquals(1, syncer.backfillExif(catalog.zone, shouldContinue = { reads == 0 }))
        assertEquals(1, reads)
        assertEquals(total - 1, syncer.backfillExif(catalog.zone))
        assertEquals(total, reads)
        assertBucketsMatchRows()
    }

    @Test
    fun zoneChangeRestampsDaysAndBucketsFollow() = runBlocking {
        val src = listSource(400)
        catalog.syncer.fullScan(src, src.id, catalog.zone, true, false)
        catalog.syncer.restampDays(src.id, java.time.ZoneId.of("Pacific/Kiritimati")) // UTC+14
        assertBucketsMatchRows()
        assertEquals(400, catalog.timeline.layout(MediaSort.Taken).mediaCount)
    }

    /** The trigger-maintained buckets equal a from-scratch GROUP BY over accessible rows. */
    private suspend fun assertBucketsMatchRows() {
        val truth =
            catalog.db.useReaderConnection { c ->
                c.usePrepared(
                    """
                    SELECT 0, day_taken, COUNT(*) FROM media WHERE accessible = 1 GROUP BY day_taken
                    UNION ALL SELECT 1, day_added, COUNT(*) FROM media WHERE accessible = 1 GROUP BY day_added
                    UNION ALL SELECT 2, day_modified, COUNT(*) FROM media WHERE accessible = 1 GROUP BY day_modified
                    """
                ) { st ->
                    buildSet {
                        while (st.step()) add(
                            Triple(
                                st.getLong(0).toInt(),
                                st.getLong(1).toInt(),
                                st.getLong(2).toInt(),
                            )
                        )
                    }
                }
            }
        val buckets =
            catalog.db.mediaDao().allBuckets().mapTo(HashSet()) {
                Triple(it.sort, it.day, it.count)
            }
        assertEquals(truth, buckets)
    }

    private suspend fun rowCount(): Int =
        catalog.db.useReaderConnection { c ->
            c.usePrepared("SELECT COUNT(*) FROM media") { st ->
                st.step()
                st.getLong(0).toInt()
            }
        }

    private companion object {
        fun synthetic(id: Long, count: Int = 1) =
            SyntheticMediaSource(count, SourceId(id), anchorMillis = TestCatalog.ANCHOR)
    }
}

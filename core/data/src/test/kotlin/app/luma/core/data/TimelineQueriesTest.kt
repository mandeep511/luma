package app.luma.core.data

import androidx.room3.useReaderConnection
import app.luma.core.database.dao.TimelineSql
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineItem
import app.luma.core.model.TimelineLayout
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Keyset paging, day seeks and anchors against a real (bundled) SQLite catalog. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TimelineQueriesTest {
    private val catalog = TestCatalog()

    @After fun tearDown() = catalog.close()

    @Test
    fun keysetWalkOf50kVisitsEveryItemOnceInStrictTimelineOrder() = runBlocking {
        catalog.seed(50_000)
        for (sort in MediaSort.entries) {
            val layout = catalog.timeline.layout(sort)
            assertEquals(50_000, layout.mediaCount)
            val walked = walk(layout, blockSize = 512)
            assertEquals(50_000, walked.size)
            assertEquals(50_000, walked.mapTo(HashSet()) { it.id }.size)
            walked.zipWithNext { a, b -> assertTrue("$sort order", a.isBefore(b)) }
            // Every row sits in the day section the layout puts it in.
            walked.forEachIndexed { ordinal, item ->
                assertEquals(layout.day(layout.dayIndexOfOrdinal(ordinal)), item.day)
            }
        }
    }

    @Test
    fun daySeekBlocksMatchTheKeysetWalkAtAnyDepth() = runBlocking {
        catalog.seed(8_000)
        for (sort in MediaSort.entries) {
            val layout = catalog.timeline.layout(sort)
            val walked = walk(layout, blockSize = 300)
            val random = Random(sort.ordinal)
            repeat(40) {
                val start = random.nextInt(layout.mediaCount)
                val block = catalog.timeline.block(layout, start, 64, previous = null)
                assertTrue(block.consistent)
                val expected = walked.subList(start, minOf(start + 64, walked.size))
                assertEquals(expected.map { it.id }, block.items.map { it.id })
            }
        }
    }

    @Test
    fun anchorsRoundTripToTheirOrdinalForEverySort() = runBlocking {
        catalog.seed(6_000)
        for (sort in MediaSort.entries) {
            val layout = catalog.timeline.layout(sort)
            val walked = walk(layout, blockSize = 1_000)
            val random = Random(42 + sort.ordinal)
            repeat(60) {
                val ordinal = random.nextInt(walked.size)
                val anchor = catalog.timeline.anchorOf(walked[ordinal].id, sort)!!
                assertEquals(ordinal, catalog.timeline.ordinalOf(layout, anchor))
            }
        }
    }

    @Test
    fun anchorOfADeletedItemLandsOnItsSurvivingNeighbour() = runBlocking {
        catalog.seed(2_000)
        val layout = catalog.timeline.layout(MediaSort.Taken)
        val walked = walk(layout, blockSize = 500)
        val victim = walked[700]
        val anchor = catalog.timeline.anchorOf(victim.id, MediaSort.Taken)!!
        catalog.db.mediaDao().deleteByIds(listOf(victim.id.value))
        val after = catalog.timeline.layout(MediaSort.Taken)
        val ordinal = catalog.timeline.ordinalOf(after, anchor)
        val landed = catalog.timeline.block(after, ordinal, 1, null).items.single()
        assertEquals(walked[701].id, landed.id)
    }

    @Test
    fun snapshotHoldsBackRowsIngestedAfterItWasTaken() = runBlocking {
        val source = catalog.seed(3_000)
        val before = catalog.timeline.layout(MediaSort.Taken)
        // A second library arrives (bulk import) after the snapshot.
        val id = catalog.addSource(locator = "import")
        val more =
            app.luma.core.media.synthetic.SyntheticMediaSource(
                500,
                app.luma.core.model.SourceId(id),
                seed = 99,
                anchorMillis = TestCatalog.ANCHOR,
            )
        catalog.syncer.fullScan(more, id, catalog.zone, true, false)
        assertEquals(source.count, before.mediaCount)
        val stale = walk(before, blockSize = 400)
        assertEquals(3_000, stale.size)
        assertTrue(stale.all { it.id.value <= before.snapshotSeq })
        val fresh = catalog.timeline.layout(MediaSort.Taken)
        assertEquals(3_500, fresh.mediaCount)
        assertEquals(3_500, walk(fresh, blockSize = 400).size)
    }

    @Test
    fun blockReportsInconsistencyWhenRowsVanishUnderASnapshot() = runBlocking {
        catalog.seed(1_000)
        val layout = catalog.timeline.layout(MediaSort.Taken)
        val first = catalog.timeline.block(layout, 0, 50, null)
        catalog.db.mediaDao().deleteByIds(first.items.take(3).map { it.id.value })
        assertFalse(catalog.timeline.block(layout, 0, 50, null).consistent)
    }

    @Test
    fun timelineStatementsAreIndexRangeScansWithoutSorting() = runBlocking {
        catalog.seed(2_000)
        for (sort in 0..2) {
            for (kind in listOf("seek", "after", "rank")) {
                val plan = queryPlan(TimelineSql.sqlFor(kind, sort))
                assertTrue(
                    "$kind/$sort uses an index: $plan",
                    plan.contains("USING COVERING INDEX") || plan.contains("USING INDEX"),
                )
                assertFalse(
                    "$kind/$sort sorts in a temp b-tree: $plan",
                    plan.contains("TEMP B-TREE"),
                )
                assertFalse("$kind/$sort scans the table: $plan", plan.contains("SCAN media"))
            }
        }
    }

    @Test
    fun syncMaintenanceQueriesUseIndexesWithoutSorting() = runBlocking {
        catalog.seed(2_000)
        val statements =
            listOf(
                "SELECT id, uri, mime_type FROM media WHERE exif_pending = 1 AND accessible = 1 " +
                    "AND id > 0 ORDER BY id LIMIT 50",
                "SELECT id, source_item_key FROM media WHERE source_id = 1 AND id > 0 ORDER BY id LIMIT 2000",
                "SELECT id, sort_taken, date_added, date_modified FROM media WHERE source_id = 1 " +
                    "AND id > 0 ORDER BY id LIMIT 1000",
            )
        for (sql in statements) {
            val plan = queryPlan(sql)
            assertFalse("sorts: $plan", plan.contains("TEMP B-TREE"))
            assertFalse("scans: $plan", plan.contains("SCAN media"))
        }
    }

    private suspend fun queryPlan(sql: String): String =
        catalog.db.useReaderConnection { connection ->
            connection.usePrepared("EXPLAIN QUERY PLAN $sql") { stmt ->
                buildString {
                    while (stmt.step()) append(stmt.getText(3)).append(" | ")
                }
            }
        }

    private suspend fun walk(layout: TimelineLayout, blockSize: Int): List<TimelineItem> {
        val out = ArrayList<TimelineItem>(layout.mediaCount)
        var previous: TimelineItem? = null
        while (out.size < layout.mediaCount) {
            val block = catalog.timeline.block(layout, out.size, blockSize, previous)
            assertTrue(block.consistent)
            if (block.items.isEmpty()) break
            out += block.items
            previous = block.items.last()
        }
        return out
    }

    private fun TimelineItem.isBefore(other: TimelineItem): Boolean =
        when {
            day != other.day -> day > other.day
            sortKey != other.sortKey -> sortKey > other.sortKey
            else -> id.value > other.id.value
        }
}

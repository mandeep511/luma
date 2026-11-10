package app.luma.feature.folders

import app.luma.core.model.Capabilities
import app.luma.core.model.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure partitioning logic: no Android, no coroutines. */
class FoldersModelsTest {
    private val now = 1_800_000_000_000L

    @Test
    fun pinnedFollowPinOrderAndLeaveTheRest() {
        val state =
            buildFoldersState(
                all =
                    listOf(
                        folderSummary(1, "Camera"),
                        folderSummary(2, "Goa", pinned = true, pinOrder = 2),
                        folderSummary(3, "Screenshots"),
                        folderSummary(4, "Trips", pinned = true, pinOrder = 1),
                    ),
                collections = emptyList(),
                trashCount = 0,
            )
        assertEquals(listOf(4L, 2L), state.pinned.map { it.idValue })
        assertEquals(listOf(1L, 3L), state.folders.map { it.idValue })
        assertEquals(4, state.visibleCount)
        assertTrue(state.loaded)
    }

    @Test
    fun excludedFoldersAreNeverInTheGridButStayInspectable() {
        val state =
            buildFoldersState(
                all =
                    listOf(
                        folderSummary(1, "Camera"),
                        folderSummary(2, "Private", excluded = true),
                    ),
                collections = emptyList(),
                trashCount = 3,
            )
        assertEquals(listOf(1L), state.folders.map { it.idValue })
        assertEquals(listOf(2L), state.excluded.map { it.idValue })
        assertEquals(3, state.trashCount)
        // find() reaches excluded folders too (rename/inspect from the Excluded sheet).
        assertEquals(2L, state.find(2)?.idValue)
    }

    @Test
    fun sameLabelOnDifferentSourcesIsAmbiguousAndGetsPathCaption() {
        val state =
            buildFoldersState(
                all =
                    listOf(
                        folderSummary(1, "Camera", sourceLabel = "Internal"),
                        folderSummary(2, "Camera", sourceId = 2, sourceLabel = "SD card"),
                        folderSummary(3, "Goa"),
                    ),
                collections = emptyList(),
                trashCount = 0,
            )
        assertEquals(setOf(1L, 2L), state.ambiguousIds)
    }

    @Test
    fun customLabelIsTheDisplayNameAndCanDisambiguate() {
        val renamed = folderSummary(1, "Camera", customLabel = "Trip camera")
        val other = folderSummary(2, "Camera")
        assertEquals("Trip camera", renamed.label)
        val state = buildFoldersState(listOf(renamed, other), emptyList(), 0)
        assertTrue(state.ambiguousIds.isEmpty())
    }

    @Test
    fun unavailableAndEmptyFoldersStayListed() {
        val state =
            buildFoldersState(
                all =
                    listOf(
                        folderSummary(
                            1,
                            "Camera",
                            sourceLabel = "SD card",
                            available = false,
                            lastSeen = 5L,
                        ),
                        folderSummary(2, "Receipts", count = 0),
                    ),
                collections = emptyList(),
                trashCount = 0,
            )
        assertEquals(2, state.folders.size)
        assertEquals(1, state.unavailableCount)
    }

    @Test
    fun daysLeftRoundsUpAndNeverShowsNegative() {
        assertEquals(0, daysLeft(now - 1, now))
        assertEquals(1, daysLeft(now + 1, now))
        assertEquals(1, daysLeft(now + DAY_MILLIS, now))
        assertEquals(2, daysLeft(now + DAY_MILLIS + 1, now))
        assertEquals(30, daysLeft(now + 30 * DAY_MILLIS - 1_000L, now))
    }

    @Test
    fun trashGroupsByDaysLeftWithOneHeaderPerGroup() {
        val items =
            listOf(
                trashItem(1, daysLeft = 29, now = now),
                trashItem(2, daysLeft = 29, now = now),
                trashItem(3, daysLeft = 12, now = now),
            )
        val state = buildTrashState(items, now)
        val kinds = state.rows.map { if (it is TrashRow.Header) "H${it.daysLeft}" else "E" }
        assertEquals(listOf("H29", "E", "E", "H12", "E"), kinds)
        assertEquals(3, state.count)
    }

    @Test
    fun sourceRowsGroupFoldersBySourceAndKeepUnavailableAsState() {
        val rows =
            buildSourceRows(
                listOf(
                    folderSummary(1, "Camera", count = 10),
                    folderSummary(2, "Goa", count = 5),
                    folderSummary(
                        3,
                        "Camera",
                        count = 7,
                        sourceId = 2,
                        sourceLabel = "SD card",
                        available = false,
                        lastSeen = 9L,
                        caps = Capabilities.Read + Capabilities.Write,
                        kind = SourceKind.MediaStore,
                    ),
                )
            )
        assertEquals(2, rows.size)
        val internal = rows.first { it.label == "Internal" }
        assertEquals(2, internal.folderCount)
        assertEquals(15, internal.itemCount)
        assertTrue(internal.available)
        assertTrue(internal.hasTrash)
        val sd = rows.first { it.label == "SD card" }
        assertFalse(sd.available)
        assertEquals(7, sd.itemCount)
        assertEquals(9L, sd.lastSeenMillis)
        assertFalse(sd.hasTrash)
        assertTrue(sd.writable)
    }
}

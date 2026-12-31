package app.luma.feature.folders

import app.luma.core.common.LumaError
import app.luma.core.model.Capabilities
import app.luma.core.model.IndexSpace
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchSpaceCoverage
import app.luma.core.model.SourceKind
import app.luma.core.model.UndoToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure partitioning logic: no Android, no coroutines. */
class FoldersModelsTest {
    @Test
    fun coverAndThumbLookupSkipNoticesAndGridSections() {
        val pinned = folderSummary(1, "Camera", pinned = true)
        val other = folderSummary(2, "Trips")
        val state = FoldersUiState(
            loaded = true,
            foldersFailed = true,
            pinned = listOf(pinned),
            folders = listOf(other),
            unavailableCount = 1,
        )
        assertEquals(
            listOf(null, null, null, pinned, null, other, null),
            (0..6).map { state.folderAt(it, sectionTitles = true) },
        )
        assertEquals(
            listOf(null, null, pinned, other, null),
            (0..4).map { state.folderAt(it, sectionTitles = false) },
        )
        val plain = FoldersUiState(loaded = true, folders = listOf(other))
        assertEquals(other, plain.folderAt(0, true))
        assertEquals(other, plain.folderAt(1, true, unavailableSources = 1))
    }

    private val now = 1_800_000_000_000L

    /**
     * "Photo understanding" counts committed Visual vectors from the same coverage Search shows. A
     * runtime ledger at zero must not erase a corpus that already has vectors, and a state that
     * cannot be counted (off, empty, not reported) shows no number instead of zero.
     */
    @Test
    fun understandingCountsCommittedCoverageAndHidesWhatItCannotCount() {
        assertEquals(
            UnderstandingCounts(indexed = 4_200, total = 8_240),
            understandingCounts(
                SearchCoverage(
                    total = 8_240,
                    visualIndexed = 4_200,
                    textIndexed = 0,
                    facesIndexed = 0,
                )
            ),
        )
        assertNull(understandingCounts(null))
        assertNull(understandingCounts(SearchCoverage(0, 0, 0, 0)))
        // Photo understanding off: the headline says so; a "0 of N" beside it would read as
        // failure.
        assertNull(
            understandingCounts(
                SearchCoverage(
                    total = 10,
                    visualIndexed = 0,
                    textIndexed = 0,
                    facesIndexed = 0,
                    spaces =
                        listOf(
                            SearchSpaceCoverage(
                                space = IndexSpace.Visual,
                                total = 10,
                                indexed = 0,
                                consented = false,
                            )
                        ),
                )
            )
        )
    }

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

    // Card captions: the one-line subtitle must fit whole at the default scale and degrade by
    // dropping whole tokens, never by cutting a word (screenshot 21: "30,000 items · Sam…").

    @Test
    fun cardCaptionKeepsTheWholeSourceAtTheDefaultScale() {
        // A large count drops the unit word before it drops the source that disambiguates folders.
        val big =
            fitCaption(
                count = "30,000 items",
                compactCount = "30,000",
                source = compactSourceLabel("Sample library"),
                parent = null,
                nomedia = null,
            )
        assertEquals("30,000 · Sample", big)
        assertTrue(big.length <= FOLDER_CAPTION_BUDGET)
        // A count that fits keeps its unit.
        val small =
            fitCaption(
                count = "438 items",
                compactCount = "438",
                source = compactSourceLabel("Sample library"),
                parent = null,
                nomedia = null,
            )
        assertEquals("438 items · Sample", small)
        assertTrue(small.length <= FOLDER_CAPTION_BUDGET)
    }

    @Test
    fun compactSourceLabelDropsOnlyTheGenericTail() {
        assertEquals("Sample", compactSourceLabel("Sample library"))
        assertEquals("Internal", compactSourceLabel("Internal storage"))
        assertEquals("SD card", compactSourceLabel("SD card"))
        assertEquals("USB drive", compactSourceLabel("USB drive"))
        assertEquals("Google", compactSourceLabel("Google Drive"))
    }

    @Test
    fun overBudgetCaptionsDropWholeTokensInsteadOfCuttingWords() {
        // A long source that still got through compacting: drop it, keep the count.
        assertEquals(
            "30,000",
            fitCaption("30,000 items", "30,000", "A very long source label", null, null),
        )
        // Ambiguous name: storage + place are the identity, so the count gives way before them.
        assertEquals("SD card · DCIM", fitCaption("1,630 items", "1,630", "SD card", "DCIM", null))
        assertEquals(
            "Sample · DCIM",
            fitCaption("30,000 items", "30,000", "Sample", "DCIM", "Hidden by .nomedia"),
        )
        // An ordinary folder keeps the count and drops the source instead.
        assertEquals(
            "30,000 · Sample",
            fitCaption("30,000 items", "30,000", "Sample", null, "Hidden by .nomedia"),
        )
    }

    @Test
    fun finalCutLandsOnAWordBoundaryAndEndsInAnEllipsis() {
        assertEquals("Sample…", truncateAtWord("Sample library", 8))
        assertEquals("30,000 items…", truncateAtWord("30,000 items · Sample", 12))
        // No dangling separator before the ellipsis.
        assertFalse(truncateAtWord("30,000 items · Sample", 12).contains("·…"))
    }

    @Test
    fun captionBudgetScalesWithTheFont() {
        assertEquals(20, folderCaptionBudget(1f))
        assertEquals(15, folderCaptionBudget(1.3f))
        assertEquals(12, folderCaptionBudget(2f))
        assertEquals(24, folderCaptionBudget(0.85f))
    }

    @Test
    fun reversibleMessagesOfferUndoSoTheFullWindowIsUsable() {
        val token = UndoToken(1)
        assertTrue(FolderMessage.Excluded(1, "Camera").isReversible)
        assertTrue(FolderMessage.Trashed(1, token).isReversible)
        assertTrue(FolderMessage.AddedToCollection(1, "Goa", token).isReversible)
        assertTrue(FolderMessage.RemovedFromCollection(1, "Goa", token).isReversible)
        assertTrue(FolderMessage.CollectionDeleted("Goa", token).isReversible)
        assertTrue(FolderMessage.Moved(1, "Camera", copy = false, undoable = true).isReversible)
        assertFalse(FolderMessage.Trashed(1, null).isReversible)
        assertFalse(FolderMessage.Restored(1).isReversible)
        assertFalse(FolderMessage.DeletedForever(1).isReversible)
        assertFalse(FolderMessage.TrashEmptied.isReversible)
        assertFalse(FolderMessage.Moved(1, "Camera", copy = true, undoable = false).isReversible)
        assertFalse(FolderMessage.ConsentDeclined.isReversible)
        assertFalse(FolderMessage.Failed(LumaError.NotFound).isReversible)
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

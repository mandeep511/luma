package app.luma.feature.search.state

import app.luma.core.model.IndexSpace
import app.luma.core.model.PersonId
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchModelState
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.core.model.SearchSpaceCoverage
import app.luma.core.model.SearchUnavailable
import app.luma.core.model.TimeRange
import app.luma.feature.search.hit
import app.luma.feature.search.ui.formatRange
import app.luma.feature.search.ui.petalAlpha
import app.luma.feature.search.ui.smoothstep
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultMergeTest {
    private fun ids(list: List<app.luma.core.model.SearchHit>) = list.map { it.mediaId.value }

    @Test
    fun untouched_takesIncomingOrder() {
        val out = ResultMerge.apply(listOf(hit(1), hit(2)), listOf(hit(2), hit(3)), touched = false)
        assertEquals(listOf(2L, 3L), ids(out.shown))
        assertNull(out.pending)
    }

    @Test
    fun touched_keepsShownSlots_appendsNew_holdsRefinedOrder() {
        val current = listOf(hit(1), hit(2), hit(3))
        val incoming = listOf(hit(3), hit(4), hit(1))
        val out = ResultMerge.apply(current, incoming, touched = true)
        // Nothing shown moves or disappears; new hit 4 appends at the end.
        assertEquals(listOf(1L, 2L, 3L, 4L), ids(out.shown))
        assertEquals(listOf(3L, 4L, 1L), ids(out.pending!!))
    }

    @Test
    fun touched_sameOrder_noPending() {
        val current = listOf(hit(1), hit(2))
        val out = ResultMerge.apply(current, listOf(hit(1, 2f), hit(2, 1f), hit(5)), touched = true)
        assertEquals(listOf(1L, 2L, 5L), ids(out.shown))
        assertNull(out.pending)
        // Refreshed data is taken for slots that stay.
        assertEquals(2f, out.shown[0].score)
    }
}

class ReformulatorTest {
    private val r = Reformulator()

    @Test
    fun dropsPersonThenLeastInformativeTerm() {
        val asha = PersonId(1)
        val q = SearchQuery(text = "red umbrella", scope = SearchScope(people = setOf(asha)))
        val c = r.candidates(q)
        assertEquals(ReformulationKind.DropScope, c[0].kind)
        assertEquals(asha, c[0].droppedPerson)
        assertTrue(c[0].query.scope.people.isEmpty())
        assertEquals(ReformulationKind.DropTerm, c[1].kind)
        assertEquals("umbrella", c[1].query.text)
        assertEquals(ReformulationKind.Synonym, c[2].kind)
        assertEquals("red parasol", c[2].query.text)
    }

    @Test
    fun dateScope_isWidenedInsteadOfDropped() {
        val range = TimeRange(1_000_000_000L, 2_000_000_000L)
        val q = SearchQuery(text = "beach", scope = SearchScope(time = range))
        val c = r.candidates(q)
        assertEquals(ReformulationKind.WidenDate, c[0].kind)
        val widened = c[0].query.scope.time!!
        assertEquals(range.fromMillis!! - Reformulator.MONTH_MILLIS, widened.fromMillis)
        assertEquals(range.toMillis!! + Reformulator.MONTH_MILLIS, widened.toMillis)
    }

    @Test
    fun onlyPersonScope_doesNotBecomeABlankQuery() {
        val q = SearchQuery(scope = SearchScope(people = setOf(PersonId(1))))
        assertTrue(r.candidates(q).isEmpty())
    }

    @Test
    fun stopwordsNeverDropped_singleTermKeepsText() {
        val c = r.candidates(SearchQuery(text = "the beach"))
        assertTrue(c.none { it.kind == ReformulationKind.DropTerm })
        assertEquals("the seaside", c.single().query.text)
    }

    @Test
    fun atMostFour() {
        assertTrue(r.candidates(SearchQuery(text = "red car dog beach")).size <= Reformulator.MAX)
    }
}

class CoverageLineTest {
    @Test
    fun states() {
        assertEquals(CoverageLine.Unknown, CoverageLine.of(SearchCoverage.Empty, null))
        assertEquals(
            CoverageLine.Learning(2140, 8240),
            CoverageLine.of(SearchCoverage(8240, 2140, 8240, 0), null),
        )
        assertEquals(
            CoverageLine.Done(8240),
            CoverageLine.of(SearchCoverage(8240, 8240, 8240, 0), null),
        )
        assertEquals(
            CoverageLine.DescribeUnavailable(SearchUnavailable.ModelMissing),
            CoverageLine.of(SearchCoverage(8240, 0, 8240, 0), SearchUnavailable.ModelMissing),
        )
        // A first encoder load is a calm transient state, not the error line.
        assertEquals(
            CoverageLine.DescribeUnavailable(SearchUnavailable.Preparing),
            CoverageLine.of(SearchCoverage.Empty, SearchUnavailable.Preparing),
        )
    }

    @Test
    fun downloadedModelWithQueuedWorkDoesNotReadAsLearning() {
        val coverage =
            SearchCoverage(
                8240,
                0,
                8240,
                0,
                spaces =
                    listOf(
                        SearchSpaceCoverage(
                            space = IndexSpace.Visual,
                            total = 8240,
                            indexed = 0,
                            queued = 10_225,
                            model = SearchModelState.OnDisk,
                        )
                    ),
            )
        assertEquals(CoverageLine.Queued(10_225, 8240), CoverageLine.of(coverage, null))
    }

    @Test
    fun missingModelReadsAsUnavailableWithoutAResult() {
        val coverage =
            SearchCoverage(
                8240,
                0,
                8240,
                0,
                spaces =
                    listOf(
                        SearchSpaceCoverage(
                            space = IndexSpace.Visual,
                            total = 8240,
                            indexed = 0,
                            model = SearchModelState.Missing,
                        )
                    ),
            )
        assertEquals(
            CoverageLine.DescribeUnavailable(SearchUnavailable.ModelMissing),
            CoverageLine.of(coverage, null),
        )
    }

    @Test
    fun topLineReadsVisualOnly_neverFacesOrText() {
        val coverage =
            SearchCoverage(
                total = 100,
                visualIndexed = 0,
                textIndexed = 100,
                facesIndexed = 100,
                spaces =
                    listOf(
                        SearchSpaceCoverage(IndexSpace.Visual, total = 100, indexed = 0),
                        SearchSpaceCoverage(IndexSpace.Text, total = 100, indexed = 100),
                        SearchSpaceCoverage(IndexSpace.Faces, total = 100, indexed = 100),
                    ),
            )
        assertEquals(CoverageLine.Learning(0, 100), CoverageLine.of(coverage, null))
    }

    @Test
    fun consentOffWinsOverAMissingModel() {
        val coverage =
            SearchCoverage(
                8240,
                0,
                8240,
                0,
                spaces =
                    listOf(
                        SearchSpaceCoverage(
                            space = IndexSpace.Visual,
                            total = 8240,
                            indexed = 0,
                            model = SearchModelState.Missing,
                            consented = false,
                        )
                    ),
            )
        assertEquals(
            CoverageLine.DescribeUnavailable(SearchUnavailable.IndexNotStarted),
            CoverageLine.of(coverage, null),
        )
    }
}

class ResultsEndTest {
    @Test
    fun literalListsMakeNoCoverageClaim() {
        assertEquals(ResultsEnd.None, resultsEnd(CoverageLine.Learning(601, 23_477), false))
        assertEquals(ResultsEnd.None, resultsEnd(CoverageLine.Done(23_477), false))
    }

    @Test
    fun partialIndexStatesWhatWasActuallySearched() {
        assertEquals(
            ResultsEnd.Partial(601, 23_477),
            resultsEnd(CoverageLine.Learning(601, 23_477), true),
        )
    }

    @Test
    fun completeIndexEndsOnRelevance() {
        assertEquals(ResultsEnd.Complete, resultsEnd(CoverageLine.Done(23_477), true))
    }

    @Test
    fun unknownOrUnavailableSaysNothing() {
        assertEquals(ResultsEnd.None, resultsEnd(CoverageLine.Unknown, true))
        assertEquals(
            ResultsEnd.None,
            resultsEnd(CoverageLine.Queued(22_350, 23_477), true),
        )
        assertEquals(
            ResultsEnd.None,
            resultsEnd(CoverageLine.DescribeUnavailable(SearchUnavailable.IndexNotStarted), true),
        )
    }
}

class CoverageRowTest {
    @Test
    fun scanProgressIncludesPhotosWithoutFaces() {
        val row = coverageRow(
            CoverageSpace.People,
            SearchSpaceCoverage(IndexSpace.Faces, total = 100, indexed = 23, checked = 90),
        )
        assertEquals(90, row.checked)
        assertEquals(23, row.indexed)
    }

    private fun coverage(
        visual: SearchSpaceCoverage,
        text: SearchSpaceCoverage,
        people: SearchSpaceCoverage,
    ) =
        SearchCoverage(
            total = 100,
            visualIndexed = visual.indexed,
            textIndexed = text.indexed,
            facesIndexed = people.indexed,
            spaces = listOf(visual, text, people),
        )

    @Test
    fun aggregateFallbackMapsEachSpace() {
        val legacy = SearchCoverage(100, 40, 90, 5)
        assertEquals(40, legacy.space(IndexSpace.Visual).indexed)
        assertEquals(90, legacy.space(IndexSpace.Text).indexed)
        assertEquals(5, legacy.space(IndexSpace.Faces).indexed)
        assertEquals(100, legacy.space(IndexSpace.Visual).total)
    }

    @Test
    fun eachSpaceReadsItsOwnTruth() {
        val rows =
            coverageRows(
                coverage(
                    visual =
                        SearchSpaceCoverage(
                            IndexSpace.Visual,
                            total = 100,
                            indexed = 40,
                            queued = 10,
                            model = SearchModelState.OnDisk,
                        ),
                    text =
                        SearchSpaceCoverage(
                            IndexSpace.Text,
                            total = 100,
                            indexed = 0,
                            skipped = 100,
                            supported = true,
                        ),
                    people =
                        SearchSpaceCoverage(
                            IndexSpace.Faces,
                            total = 100,
                            indexed = 0,
                            model = SearchModelState.Missing,
                            consented = false,
                        ),
                )
            )
        assertEquals(CoverageSpace.Visual, rows[0].space)
        assertEquals(CoverageRowState.Indexing(40, 10), rows[0].state)
        assertEquals(CoverageRowState.Resolved(0), rows[1].state)
        // Consent is honest before any model claim.
        assertEquals(CoverageRowState.ConsentOff, rows[2].state)
        assertEquals(CoverageCopy.PeopleConsentOff, coverageCopy(rows[2]))
    }

    @Test
    fun peopleConsentOnMissingPackReadsModelMissingNotUnsupported() {
        // The runtime removes the face nodes when the pack is absent, so supported=false is the
        // pack, not the build. The emulator walk caught "Not available on this build" here.
        val row =
            coverageRow(
                CoverageSpace.People,
                SearchSpaceCoverage(
                    IndexSpace.Faces,
                    total = 30_000,
                    indexed = 0,
                    model = SearchModelState.Unknown,
                    consented = true,
                    supported = false,
                ),
            )
        assertEquals(CoverageRowState.ModelMissing, row.state)
        assertEquals(CoverageCopy.ModelMissing, coverageCopy(row))
    }

    @Test
    fun textWithoutAnExecutorStillReadsUnsupported() {
        // OCR is the one space that may genuinely not ship; do not relabel it as a download.
        val row =
            coverageRow(
                CoverageSpace.Text,
                SearchSpaceCoverage(
                    IndexSpace.Text,
                    total = 30_000,
                    indexed = 0,
                    model = SearchModelState.Unknown,
                    consented = true,
                    supported = false,
                ),
            )
        assertEquals(CoverageRowState.NotSupported, row.state)
        assertEquals(CoverageCopy.NotSupported, coverageCopy(row))
    }

    @Test
    fun peopleConsentOffWinsOverAMissingPack() {
        val row =
            coverageRow(
                CoverageSpace.People,
                SearchSpaceCoverage(
                    IndexSpace.Faces,
                    total = 30_000,
                    indexed = 0,
                    model = SearchModelState.Unknown,
                    consented = false,
                    supported = false,
                ),
            )
        assertEquals(CoverageRowState.ConsentOff, row.state)
        assertEquals(CoverageCopy.PeopleConsentOff, coverageCopy(row))
    }

    @Test
    fun peopleStatesDistinguishQueuedIndexingAndDone() {
        val queued =
            coverageRow(
                CoverageSpace.People,
                SearchSpaceCoverage(
                    IndexSpace.Faces,
                    total = 30_000,
                    indexed = 0,
                    queued = 12,
                    model = SearchModelState.OnDisk,
                    consented = true,
                ),
            )
        assertEquals(CoverageRowState.Queued(12), queued.state)
        assertEquals(CoverageCopy.Queued, coverageCopy(queued))

        val indexing =
            coverageRow(
                CoverageSpace.People,
                SearchSpaceCoverage(
                    IndexSpace.Faces,
                    total = 30_000,
                    indexed = 4,
                    queued = 12,
                    model = SearchModelState.OnDisk,
                    consented = true,
                ),
            )
        assertEquals(CoverageRowState.Indexing(4, 12), indexing.state)
        assertEquals(CoverageCopy.Indexing, coverageCopy(indexing))

        val done =
            coverageRow(
                CoverageSpace.People,
                SearchSpaceCoverage(
                    IndexSpace.Faces,
                    total = 30_000,
                    indexed = 30_000,
                    model = SearchModelState.OnDisk,
                    consented = true,
                ),
            )
        assertEquals(CoverageRowState.Complete(30_000), done.state)
        assertEquals(CoverageCopy.Complete, coverageCopy(done))
    }

    @Test
    fun modelOnPhoneWithNothingCommittedReadsQueued() {
        val rows =
            coverageRows(
                coverage(
                    visual =
                        SearchSpaceCoverage(
                            IndexSpace.Visual,
                            total = 13_779,
                            indexed = 0,
                            queued = 10_225,
                            model = SearchModelState.OnDisk,
                        ),
                    text = SearchSpaceCoverage(IndexSpace.Text, 13_779, 0, supported = false),
                    people =
                        SearchSpaceCoverage(
                            IndexSpace.Faces,
                            13_779,
                            0,
                            model = SearchModelState.Missing,
                            consented = true,
                        ),
                )
            )
        assertEquals(CoverageRowState.Queued(10_225), rows[0].state)
        assertEquals(CoverageCopy.Queued, coverageCopy(rows[0]))
        assertEquals(CoverageRowState.NotSupported, rows[1].state)
        assertEquals(CoverageCopy.NotSupported, coverageCopy(rows[1]))
        assertEquals(CoverageRowState.ModelMissing, rows[2].state)
        assertEquals(CoverageCopy.ModelMissing, coverageCopy(rows[2]))
    }

    @Test
    fun skipsFromAMissingModelReadResumingNotResolved() {
        val rows =
            coverageRows(
                coverage(
                    visual =
                        SearchSpaceCoverage(
                            IndexSpace.Visual,
                            total = 100,
                            indexed = 0,
                            skipped = 100,
                            skippedForMissingModel = 100,
                            model = SearchModelState.OnDisk,
                        ),
                    text = SearchSpaceCoverage(IndexSpace.Text, 100, 0, supported = true),
                    people =
                        SearchSpaceCoverage(
                            IndexSpace.Faces,
                            100,
                            0,
                            model = SearchModelState.OnDisk,
                        ),
                )
            )
        assertEquals(CoverageRowState.Resuming, rows[0].state)
        assertEquals(CoverageCopy.Resuming, coverageCopy(rows[0]))
    }

    @Test
    fun completeRequiresCommittedResults() {
        val complete =
            coverageRows(
                coverage(
                    visual =
                        SearchSpaceCoverage(
                            IndexSpace.Visual,
                            total = 100,
                            indexed = 100,
                            model = SearchModelState.OnDisk,
                        ),
                    text = SearchSpaceCoverage(IndexSpace.Text, 100, 100),
                    people =
                        SearchSpaceCoverage(
                            IndexSpace.Faces,
                            total = 100,
                            indexed = 100,
                            model = SearchModelState.OnDisk,
                        ),
                )
            )
        assertTrue(complete.all { it.state is CoverageRowState.Complete })
    }

    @Test
    fun failuresAreVisibleAndNeverComplete() {
        val rows =
            coverageRows(
                coverage(
                    visual =
                        SearchSpaceCoverage(
                            IndexSpace.Visual,
                            total = 100,
                            indexed = 0,
                            failed = 7,
                            model = SearchModelState.OnDisk,
                        ),
                    text = SearchSpaceCoverage(IndexSpace.Text, 100, 0, supported = true),
                    people =
                        SearchSpaceCoverage(
                            IndexSpace.Faces,
                            100,
                            0,
                            model = SearchModelState.OnDisk,
                        ),
                )
            )
        assertEquals(CoverageRowState.Failed(7), rows[0].state)
    }

    @Test
    fun eachRowNamesTheMeasureItCounts() {
        // Only Visual may be called searchable/understood; the Text and People rows name the
        // committed evidence they count, never a scan history that can outlive the data.
        assertEquals(CoverageMeasure.PhotosSearchable, coverageMeasure(CoverageSpace.Visual))
        assertEquals(CoverageMeasure.PhotosWithText, coverageMeasure(CoverageSpace.Text))
        assertEquals(CoverageMeasure.PhotosWithFaces, coverageMeasure(CoverageSpace.People))
    }

    @Test
    fun zeroFaceEvidenceNeverClaimsPerPhotoKnowledge() {
        // The owner's re-consent sequence: a settled scan over a faces table emptied by
        // "Delete face data". "The rest have no faces" would claim knowledge about photos whose
        // evidence was deleted; the copy may only say what is on the phone.
        val row =
            coverageRow(
                CoverageSpace.People,
                SearchSpaceCoverage(
                    space = IndexSpace.Faces,
                    total = 100,
                    indexed = 0,
                    skipped = 100,
                    model = SearchModelState.OnDisk,
                    consented = true,
                ),
            )
        assertEquals(CoverageRowState.Resolved(0), row.state)
        assertEquals(CoverageCopy.ResolvedNone, coverageCopy(row))

        // One surviving face row is enough to speak about "the rest" again.
        val partial =
            coverageRow(
                CoverageSpace.People,
                SearchSpaceCoverage(
                    space = IndexSpace.Faces,
                    total = 100,
                    indexed = 12,
                    skipped = 88,
                    model = SearchModelState.OnDisk,
                    consented = true,
                ),
            )
        assertEquals(CoverageCopy.Resolved, coverageCopy(partial))
    }

    @Test
    fun consentOffKeepsTheLiveCountLineHonest() {
        // After "Delete face data" consent is declined and the faces table is empty: the row's
        // state says off, and its count reads the live catalog (zero), never the ledger's `done`.
        val row =
            coverageRow(
                CoverageSpace.People,
                SearchSpaceCoverage(
                    space = IndexSpace.Faces,
                    total = 100,
                    indexed = 0,
                    skipped = 100,
                    consented = false,
                ),
            )
        assertEquals(CoverageRowState.ConsentOff, row.state)
        assertEquals(CoverageCopy.PeopleConsentOff, coverageCopy(row))
        assertEquals(0, row.indexed)
    }
}

class FormattingTest {
    private val utc: ZoneId = ZoneOffset.UTC

    @Test
    fun monthRange_readsAsMonth() {
        val aug = TimeRange(1_785_542_400_000L, 1_785_542_400_000L + 31L * 86_400_000L - 1)
        assertEquals("Aug 2026", formatRange(aug, Locale.UK, utc))
    }

    @Test
    fun presets_areInclusiveDays() {
        val now = 1_785_542_400_000L + 9L * 86_400_000L // 10 Aug 2026
        val month = DatePreset.ThisMonth.range(now, utc)
        assertEquals(1_785_542_400_000L, month.fromMillis)
        assertEquals("Aug 2026", formatRange(month, Locale.UK, utc))
    }

    @Test
    fun petals_dipAndRecover() {
        assertEquals(1f, petalAlpha(0, 0), 1e-4f)
        assertEquals(0.35f, petalAlpha(600, 0), 1e-4f)
        assertEquals(1f, petalAlpha(1200, 0), 1e-4f)
        // Petal 1 lags 150ms.
        assertEquals(1f, petalAlpha(100, 1), 1e-4f)
    }

    @Test
    fun smoothstep_clamps() {
        assertEquals(0f, smoothstep(0.55f, 1f, 0.2f))
        assertEquals(1f, smoothstep(0.55f, 1f, 1f))
    }
}

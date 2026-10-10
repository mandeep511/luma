package app.luma.feature.search.state

import app.luma.core.model.PersonId
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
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

package app.luma.core.data

import app.luma.core.data.search.ScopeSql
import app.luma.core.model.SearchScope
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The AI folder scope is part of every search fragment, without pretending to be a user filter. */
class IndexScopeSqlTest {
    @Test
    fun everySearchFragmentCarriesTheAiScope() {
        val fragment = ScopeSql.build(SearchScope(), "m")
        assertTrue(fragment.sql.contains("ai_indexed = 0"))
        assertTrue(fragment.sql.contains("m.folder_id IS NULL"))
    }

    @Test
    fun theScopeAloneDoesNotForceAFullLibraryFilterBitmap() {
        assertFalse(ScopeSql.hasFilters(SearchScope()))
    }

    @Test
    fun aRealUserFilterStillCountsAsOne() {
        assertTrue(ScopeSql.hasFilters(SearchScope(favoritesOnly = true)))
    }
}

package app.luma.core.data.library

import app.luma.core.data.TestCatalog
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.TimelineItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Person pages join media and faces; an unqualified id used to crash SQLite at prepare time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PersonPageSqlTest {
    @Test
    fun firstAndNextPersonPagesPrepareWithoutAmbiguousColumns() = runBlocking {
        TestCatalog().use { catalog ->
            catalog.seed(2)
            val first = catalog.db.peopleDao().page(PageSql.person(1L, null, 120))
            assertTrue(first.isEmpty())
            val after =
                TimelineItem(
                    id = MediaId(1L),
                    uri = "content://fixture/1",
                    kind = MediaKind.Image,
                    durationMillis = 0L,
                    revision = 1L,
                    orientationDegrees = 0,
                    sortKey = 1L,
                    day = 0,
                )
            val next = catalog.db.peopleDao().page(PageSql.person(1L, after, 120))
            assertTrue(next.isEmpty())
        }
    }
}

package app.luma.core.data

import app.luma.core.model.MediaId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CatalogPhotoSelectionValidatorTest {
    @Test
    fun selectionIsRecheckedForHiddenDeletedInaccessibleAndVideoRows() = runBlocking {
        TestCatalog().use { catalog ->
            catalog.seed(6)
            val dao = catalog.db.mediaDao()
            dao.setHiddenBit(listOf(2L), 2)
            dao.deleteByIds(listOf(3L))
            dao.update(
                listOf(
                    dao.byId(1)!!.copy(kind = 0),
                    dao.byId(6)!!.copy(kind = 0),
                    dao.byId(4)!!.copy(accessible = 0),
                    dao.byId(5)!!.copy(kind = 1),
                )
            )
            val validator = VisibleCatalogPhotoSelectionValidator(dao)
            assertEquals(
                listOf(MediaId(6), MediaId(1)),
                validator.validPhotos(
                    listOf(6, 2, 3, 4, 5, 1, 6, 999).map { MediaId(it.toLong()) }
                ),
            )
        }
    }

    @Test
    fun explicitSelectionsBeyondSqliteBindLimitKeepCallerOrder() = runBlocking {
        TestCatalog().use { catalog ->
            catalog.seed(1200)
            val dao = catalog.db.mediaDao()
            // Synthetic fixtures include videos; use known photo rows only.
            val photos =
                dao.byIds((1L..1200L).toList())
                    .filter { it.kind == 0 }
                    .map { MediaId(it.id) }
                    .reversed()
            assertEquals(photos, VisibleCatalogPhotoSelectionValidator(dao).validPhotos(photos))
        }
    }
}

package app.luma.core.data

import app.luma.core.data.ml.MlResultsBridge
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.ml.VectorUpdate
import app.luma.core.data.people.CatalogPeopleRepository
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.model.MediaId
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SourceSettingsStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImageVectorIngestionTest {
    @Test
    fun hiddenDeletedAndStaleResultsAreExcluded() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(4)
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                settings.set(SettingKeys.AiUnderstandEnabled, true)
                val clock = Clock { TestCatalog.NOW }
                val ml = UnavailableMlGateway()
                val index = FlatVectorIndex(c.db, clock, scope, Dispatchers.IO, Dispatchers.Default)
                val people =
                    CatalogPeopleRepository(
                        c.db,
                        ml,
                        UndoRegistry(),
                        clock,
                        Dispatchers.IO,
                        settings,
                    )
                val bridge =
                    MlResultsBridge(c.db, ml, index, people, clock, scope, Dispatchers.IO, settings)
                val rows = c.db.mediaDao().visibleRows(listOf(1, 2, 3, 4))
                c.db.mediaDao().setHiddenBit(listOf(2L), 2)
                val v = FloatArray(256) { if (it == 0) 1f else 0f }
                bridge.writeImages(
                    listOf(
                        VectorUpdate(
                            MediaId(1),
                            app.luma.core.ml.api.ImageVectorPage.MODEL,
                            v,
                            rows.first { it.id == 1L }.revision,
                        ),
                        VectorUpdate(
                            MediaId(2),
                            app.luma.core.ml.api.ImageVectorPage.MODEL,
                            v,
                            rows.first { it.id == 2L }.revision,
                        ),
                        VectorUpdate(
                            MediaId(3),
                            app.luma.core.ml.api.ImageVectorPage.MODEL,
                            v,
                            -99,
                        ),
                        VectorUpdate(
                            MediaId(999),
                            app.luma.core.ml.api.ImageVectorPage.MODEL,
                            v,
                            0,
                        ),
                    )
                )
                assertEquals(1, c.db.searchDao().observeActiveImageVectorCount().first())
                assertEquals(1L, index.search(v, null, 10).single().mediaId)
                val replay =
                    VectorUpdate(
                        MediaId(1),
                        app.luma.core.ml.api.ImageVectorPage.MODEL,
                        v,
                        rows.first { it.id == 1L }.revision,
                    )
                val firstSeq = c.db.searchDao().maxSeq()
                bridge.writeImages(listOf(replay))
                assertEquals(
                    "Repeated replay must not churn index sequence",
                    firstSeq,
                    c.db.searchDao().maxSeq(),
                )
                val source = c.db.mediaDao().byId(1)!!
                c.db.mediaDao().update(listOf(source.copy(revision = source.revision + 1)))
                assertEquals(0, c.db.searchDao().observeActiveImageVectorCount().first())
                bridge.writeImages(listOf(replay))
                assertEquals(
                    "Old source revision must not replace the new image",
                    firstSeq,
                    c.db.searchDao().maxSeq(),
                )
                val replacement =
                    VectorUpdate(
                        MediaId(1),
                        app.luma.core.ml.api.ImageVectorPage.MODEL,
                        v,
                        source.revision + 1,
                    )
                bridge.writeImages(listOf(replacement))
                assertTrue(
                    "New revision must publish even when pixels quantize identically",
                    c.db.searchDao().maxSeq() > firstSeq,
                )
                val replacementSeq = c.db.searchDao().maxSeq()
                settings.set(SettingKeys.AiUnderstandEnabled, false)
                bridge.writeImages(
                    listOf(
                        VectorUpdate(
                            MediaId(4),
                            app.luma.core.ml.api.ImageVectorPage.MODEL,
                            v,
                            rows.first { it.id == 4L }.revision,
                        )
                    )
                )
                assertEquals(1, c.db.searchDao().observeActiveImageVectorCount().first())
                assertEquals(replacementSeq, c.db.searchDao().maxSeq())
                c.db.mediaDao().deleteByIds(listOf(1L))
                bridge.pruneImageIdentities()
                assertNull(c.db.searchDao().kv(MlResultsBridge.identityKey(1)))
                assertEquals(0, c.db.searchDao().observeActiveImageVectorCount().first())
            } finally {
                scope.cancel()
            }
        }
    }
}

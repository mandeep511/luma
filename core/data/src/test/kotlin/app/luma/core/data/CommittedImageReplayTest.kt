package app.luma.core.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.luma.core.ml.ledger.MlDatabase
import app.luma.core.ml.ledger.MlAssetEntity
import app.luma.core.ml.ledger.WorkItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CommittedImageReplayTest {
    @Test
    fun replayIsBoundedStableAndRejectsUncommittedOldModelsAndRevisions() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MlDatabase>(RuntimeEnvironment.getApplication())
            .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val d = db.ledgerDao()
            d.upsertAssets((1L..6L).map { id -> MlAssetEntity(id, "content://fixture/$id", 10, 100, 0, 0, "image/jpeg", null, false, 10, 10, 0, "fp$id", 0) })
            d.upsertItems((1L..6L).map { id -> WorkItemEntity("fp$id", "embed.image", if (id == 4L) "old-model" else "current", if (id == 3L) 1 else 2, null, 0, 0, 0, if (id <= 2) 5 else id + 5, null, 0, 0) })
            // Source revision changed: its old fingerprint can no longer certify this image.
            d.setFingerprint(5, 10, "new-fp")
            val first = d.committedImagePage("current", -1, -1, 1)
            assertEquals(listOf(1L), first.map { it.assetId })
            val second = d.committedImagePage("current", first.last().sequence, first.last().assetId, 1)
            assertEquals(listOf(2L), second.map { it.assetId })
            val tail = d.committedImagePage("current", second.last().sequence, second.last().assetId, 32)
            assertEquals(listOf(6L), tail.map { it.assetId })
            assertEquals(10L, tail.single().revision)
            assertEquals(first.map { it.assetId }, d.committedImagePage("current", -1, -1, 1).map { it.assetId })
            d.deleteAsset(6)
            assertTrue(d.committedImagePage("current", 5, 2, 32).isEmpty())
        } finally { db.close() }
    }
}

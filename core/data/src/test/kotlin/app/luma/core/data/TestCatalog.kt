package app.luma.core.data

import androidx.room3.Room
import app.luma.core.data.sync.SourceSyncer
import app.luma.core.database.CatalogWrites
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.SourceEntity
import app.luma.core.media.date.ExifDateSource
import app.luma.core.media.synthetic.SyntheticMediaSource
import app.luma.core.model.SourceAccess
import app.luma.core.model.SourceId
import app.luma.core.model.SourceKind
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import org.robolectric.RuntimeEnvironment

/** In-memory catalog on the bundled SQLite driver, configured exactly like the app's. */
internal class TestCatalog(
    exif: ExifDateSource = ExifDateSource { _, _ -> null },
    val zone: ZoneId = ZoneOffset.UTC,
    databaseName: String? = null,
) : AutoCloseable {
    val db: LumaDatabase =
        LumaDatabase.configure(
                if (databaseName == null)
                    Room.inMemoryDatabaseBuilder<LumaDatabase>(RuntimeEnvironment.getApplication())
                else
                    Room.databaseBuilder<LumaDatabase>(
                        RuntimeEnvironment.getApplication(),
                        databaseName,
                    )
            )
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
            .also { CatalogWrites.makeTimeoutsVisible(it) }

    val commits = AtomicLong()
    val mutations = AtomicLong()

    val syncer =
        SourceSyncer(db, exif, clock = { NOW }) { mutation ->
            commits.incrementAndGet()
            if (mutation) mutations.incrementAndGet()
        }

    val timeline = CatalogTimelineRepository(db, Dispatchers.Default)

    suspend fun addSource(kind: SourceKind = SourceKind.Synthetic, locator: String = "fixture") =
        db.sourceDao()
            .insert(
                SourceEntity(
                    kind = kind.ordinal,
                    locator = locator,
                    displayName = locator,
                    access = SourceAccess.Full.ordinal,
                    removable = false,
                    syncVersion = null,
                    syncGeneration = -1,
                    zoneId = zone.id,
                    lastSyncMillis = 0,
                )
            )

    /** Seeds a synthetic library of [count] items and returns it. */
    suspend fun seed(count: Int): SyntheticMediaSource {
        val id = addSource()
        val source = SyntheticMediaSource(count, SourceId(id), anchorMillis = ANCHOR)
        syncer.fullScan(source, id, zone, deleteMissing = true, exifEligible = false, 2_000)
        return source
    }

    /**
     * Publishes one active-space image vector for media 1, so catalog-derived counts (the
     * searchable number every surface shows) are non-zero. The ledger's own `done` is unrelated to
     * it.
     */
    suspend fun seedActiveVector(mediaId: Long = 1) {
        val model = "fixture-model"
        val revision = requireNotNull(db.mediaDao().byId(mediaId)).revision
        db.searchDao().putKv(
            app.luma.core.database.model.KvEntity("ml.image.identity:$mediaId", "$model:$revision")
        )
        db.searchDao()
            .upsertSpace(
                app.luma.core.database.model.VectorSpaceEntity(
                    space = "image",
                    model = model,
                    dims = 256,
                    scales = ByteArray(256 * 4),
                    active = true,
                )
            )
        db.searchDao()
            .upsertVectors(
                listOf(
                    app.luma.core.database.model.MediaVectorEntity(
                        mediaId = mediaId,
                        space = "image",
                        model = model,
                        seq = 1,
                        bits = ByteArray(32),
                        quant = ByteArray(256),
                        updatedAtMillis = NOW,
                    )
                )
            )
    }

    override fun close() = db.close()

    companion object {
        /** 2026-08-24T18:30:00Z, the mock's "24 Aug 2026" evening. */
        const val ANCHOR = 1_787_596_200_000L
        const val NOW = ANCHOR + 86_400_000L
    }
}

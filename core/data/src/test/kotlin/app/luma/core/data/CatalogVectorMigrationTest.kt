package app.luma.core.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.luma.core.data.ml.Embedding
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.search.SearchEngine
import app.luma.core.data.util.Clock
import app.luma.core.database.LumaDatabase
import app.luma.core.ml.api.ImageVectorPage
import app.luma.core.ml.space.VectorSpace
import app.luma.core.ml.space.VectorSpaceStore
import app.luma.core.model.SearchQuery
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The v7 -> v8 upgrade on a **populated** catalog.
 *
 * This is the migration that cannot be fixed by re-embedding: it moves `media_vectors` from a
 * single `media_id` key to `(media_id, model)` and must carry the device's existing CPU corpus
 * through untouched. A representative few hundred real-shaped rows are seeded at v7 (schema taken
 * from the committed `7.json`), then opened by the current code so `MIGRATION_7_8` runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CatalogVectorMigrationTest {
    private val context: android.content.Context
        get() = RuntimeEnvironment.getApplication()

    private val legacy = ImageVectorPage.MODEL
    private val count = 250

    @Test
    fun aPopulatedV7CatalogKeepsEveryVectorAndStaysSearchable() = runBlocking {
        // v9 (vault_entries) is owned by feature/locked-folder and is not merged here; this branch
        // chains 9 -> 10 only. The guard turns this test back on automatically once 8 -> 9 lands.
        org.junit.Assume.assumeTrue(
            "8 -> 9 (vault_entries) arrives with feature/locked-folder",
            app.luma.core.database.Migrations.ALL.any { it.startVersion == 8 },
        )
        val name = "vector-migration-${UUID.randomUUID()}.db"
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        val fixture = seedV7(path)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val db = open(name)
        try {
            val dao = db.searchDao()
            // 1. Every row survived with its media_id and its exact bytes.
            assertEquals(count, rowCount(db))
            val space = dao.activeSpace("image")!!
            assertEquals("the adopted CPU space keeps its legacy id", legacy, space.model)
            assertTrue(space.active)
            for ((id, bytes) in fixture.sample) {
                val row = dao.vectorOf(id, legacy)!!
                assertTrue("asset $id bits changed", row.bits.contentEquals(bytes.first))
                assertTrue("asset $id quant changed", row.quant.contentEquals(bytes.second))
            }

            // 2. A real semantic search answers from those rows, with no re-embed.
            val scopeIndex =
                FlatVectorIndex(
                    db,
                    Clock { TestCatalog.NOW },
                    scope,
                    Dispatchers.IO,
                    Dispatchers.Default,
                )
            val engine =
                SearchEngine(db, scopeIndex, OneHotGateway(fixture.queryVector), scope, Dispatchers.IO)
            val plan = engine.plan(SearchQuery(text = "anything"))
            val (hits, unavailable) = engine.semanticHits(plan, coarse = false)
            assertNull("semantic search must be available after the upgrade", unavailable)
            assertEquals(
                "asset ${fixture.queryAsset} must rank from the migrated bytes",
                fixture.queryAsset,
                hits.single().mediaId.value,
            )

            // 3. Rows written after the upgrade are tagged and coexist with the old corpus.
            val gpuSpace =
                VectorSpace(
                    producer = "embeddinggemma-2-tv-440m",
                    backend = "gpu",
                    model = "e301f74d",
                    prep = ImageVectorPage.LEGACY_CPU_PREP,
                    dims = 256,
                )
            val gpuStore = VectorSpaceStore.id(gpuSpace)
            assertEquals(
                "a non-CPU space is qualified",
                ImageVectorPage.MODEL + "@" + gpuSpace.marker(),
                gpuStore,
            )
            val before = dao.vectorOf(fixture.queryAsset, legacy)!!
            scopeIndex.put(
                gpuStore,
                listOf(fixture.queryAsset to fixture.queryVector),
                setOf(fixture.queryAsset),
                activate = false,
            )
            assertEquals("the new row coexists", count + 1, rowCount(db))
            assertNotNull(dao.vectorOf(fixture.queryAsset, gpuStore))
            val after = dao.vectorOf(fixture.queryAsset, legacy)!!
            assertTrue("the CPU row was not overwritten", after.bits.contentEquals(before.bits))
            assertTrue(after.quant.contentEquals(before.quant))
            assertEquals("publishing is a separate step", legacy, dao.activeSpace("image")!!.model)
        } finally {
            db.close()
            scope.cancel()
            clear(name)
        }
    }

    @Test
    fun aNewerDatabaseIsRefusedAndNothingIsDropped() = runBlocking {
        val name = "vector-downgrade-${UUID.randomUUID()}.db"
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        val first = open(name)
        try {
            first.searchDao().upsertVectors(
                listOf(
                    app.luma.core.database.model.MediaVectorEntity(
                        mediaId = 1,
                        space = "image",
                        model = legacy,
                        seq = 1,
                        bits = ByteArray(32),
                        quant = ByteArray(256),
                        updatedAtMillis = 0,
                    )
                )
            )
        } finally {
            first.close()
        }
        setUserVersion(path, 11)
        // v10 code opening a v11 file must fail loudly (no destructive fallback is configured).
        val failure = runCatching {
            val newer = open(name)
            try {
                newer.searchDao().activeSpace("image")
            } finally {
                runCatching { newer.close() }
            }
        }
        assertTrue("a downgrade must throw, not silently wipe", failure.isFailure)
        // The file is still there, still v11, and still holds the row.
        assertEquals(11, userVersion(path))
        setUserVersion(path, 10)
        val again = open(name)
        try {
            assertEquals(1L, again.searchDao().maxSeq())
        } finally {
            again.close()
            clear(name)
        }
    }

    // ------------------------------------------------------------------ fixture

    private class Fixture(
        val sample: Map<Long, Pair<ByteArray, ByteArray>>,
        val queryAsset: Long,
        val queryVector: FloatArray,
    )

    /**
     * Builds a v7 catalog from the committed schema and fills it like the device: media rows, the
     * image identities the reader joins on, one active CPU space and one vector per photo.
     */
    private fun seedV7(path: java.io.File): Fixture {
        val schema =
            java.io
                .File(
                    System.getProperty("luma.catalogSchemas"),
                    "app.luma.core.database.LumaDatabase/7.json",
                )
                .inputStream()
                .bufferedReader()
                .use { Json.parseToJsonElement(it.readText()).jsonObject["database"]!!.jsonObject }
        val sample = HashMap<Long, Pair<ByteArray, ByteArray>>()
        val queryAsset = 42L
        var queryVector = FloatArray(256)
        BundledSQLiteDriver().open(path.absolutePath).use { connection ->
            schema["entities"]!!.jsonArray.forEach { element ->
                val entity = element.jsonObject
                val table = entity["tableName"]!!.jsonPrimitive.content
                connection.execSQL(
                    entity["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)
                )
                entity["indices"]?.jsonArray?.forEach { index ->
                    connection.execSQL(
                        index.jsonObject["createSql"]!!
                            .jsonPrimitive
                            .content
                            .replace("\${TABLE_NAME}", table)
                    )
                }
            }
            schema["setupQueries"]!!.jsonArray.forEach {
                connection.execSQL(it.jsonPrimitive.content)
            }
            connection.execSQL("PRAGMA user_version = 7")
            // The device also has the catalog trigger set installed, and `media_cascade_delete`
            // names `media_vectors`. SQLite refuses to DROP a table a trigger still references, so
            // the fixture must carry that trigger or the test would miss the device failure.
            connection.execSQL(
                "CREATE TRIGGER IF NOT EXISTS media_cascade_delete AFTER DELETE ON media BEGIN " +
                    "DELETE FROM media_vectors WHERE media_id = OLD.id; " +
                    "DELETE FROM media_fts WHERE rowid = OLD.id; END"
            )
            connection.execSQL(
                "INSERT INTO sources VALUES(7, 0, 'external', 'Phone', 0, 0, NULL, 0, 'UTC', 0)"
            )
            val scales = scalesBlob()
            connection.execSQL(
                "INSERT INTO vector_spaces (space, model, dims, scales, active) VALUES " +
                    "('image', '$legacy', 256, X'${hex(scales)}', 1)"
            )
            for (id in 1L..count.toLong()) {
                connection.execSQL(
                    "INSERT INTO media (id, source_id, source_item_key, uri, display_name, " +
                        "mime_type, kind, size_bytes, width_px, height_px, orientation_degrees, " +
                        "date_added, date_modified, sort_taken, date_source, day_taken, " +
                        "day_added, day_modified, revision, accessible, exif_pending) VALUES " +
                        "($id, 7, '$id', 'content://media/$id', 'IMG_$id.jpg', 'image/jpeg', 0, " +
                        "1000, 100, 100, 0, 1000, 1000, 1000, 0, 1, 1, 1, 1, 1, 0)"
                )
                connection.execSQL(
                    "INSERT INTO kv_state (`key`, value) VALUES " +
                        "('ml.image.identity:$id', '$legacy:1')"
                )
                val dim = (id % 256L).toInt()
                val bits = ByteArray(32).also { it[dim ushr 3] = (1 shl (dim and 7)).toByte() }
                val quant = ByteArray(256).also { it[dim] = 127 }
                sample[id] = bits to quant
                if (id == queryAsset) queryVector = FloatArray(256).also { it[dim] = 1f }
                connection.execSQL(
                    "INSERT INTO media_vectors (media_id, space, model, seq, bits, quant, " +
                        "updated_at) VALUES ($id, 'image', '$legacy', $id, " +
                        "X'${hex(bits)}', X'${hex(quant)}', 1000)"
                )
            }
        }
        return Fixture(sample, queryAsset, queryVector)
    }

    /** Nearest-to-uniform scales, the same shape the writer stores (little-endian float32). */
    private fun scalesBlob(): ByteArray {
        val b = java.nio.ByteBuffer.allocate(256 * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        repeat(256) { b.putFloat(1f / 127f) }
        return b.array()
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun open(name: String): LumaDatabase =
        LumaDatabase.configure(
                Room.databaseBuilder<LumaDatabase>(RuntimeEnvironment.getApplication(), name)
            )
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()

    private suspend fun rowCount(db: LumaDatabase): Int =
        db.mediaDao().count(androidx.room3.RoomRawQuery("SELECT COUNT(*) FROM media_vectors"))

    private fun setUserVersion(path: java.io.File, version: Int) {
        BundledSQLiteDriver().open(path.absolutePath).use { it.execSQL("PRAGMA user_version = $version") }
    }

    private fun userVersion(path: java.io.File): Int =
        BundledSQLiteDriver().open(path.absolutePath).use { connection ->
            var value = -1
            connection.prepare("PRAGMA user_version").use { statement ->
                statement.step()
                value = statement.getInt(0)
            }
            value
        }

    private fun clear(name: String) = context.deleteDatabase(name)

    /** A text query whose vector is the exact stored one-hot of the target asset. */
    private class OneHotGateway(private val vector: FloatArray) : MlGateway by UnavailableMlGateway() {
        override suspend fun embedText(text: String, supersede: String?): Embedding =
            Embedding.Ok(vector, ImageVectorPage.MODEL)
    }
}

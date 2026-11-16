package app.luma.core.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.CutoutHintEntity
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * v9 -> v10 on a populated catalog: the hint table is added, a row round-trips, deleting the photo
 * cascades the row away, and changing the file revision invalidates it. The last two are triggers,
 * not foreign keys, so this is where a body change that was not recreated would fail.
 *
 * The v9 fixture is the **real** `9.json` (vault_entries), authored by `feature/locked-folder` and
 * now part of this tree; this test chains the cutout's 9 -> 10 after that step.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CatalogCutoutHintMigrationTest {
    private val context: android.content.Context
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun aV9CatalogGainsTheHintTableAndItsTriggers() = runBlocking {
        val name = "cutout-hint-${UUID.randomUUID()}.db"
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        seedV9(path)

        val db = open(name)
        try {
            val dao = db.cutoutHintDao()
            assertNull(dao.byKey(1, 3, MODEL))

            val row = hint(1, 3)
            dao.put(row)
            assertEquals(row, dao.byKey(1, 3, MODEL))

            // The row survives a restart as the same small record.
            db.close()
            val again = open(name)
            try {
                assertNotNull(again.cutoutHintDao().byKey(1, 3, MODEL))
                // Deleting the photo cascades the hint row.
                again.mediaDao().deleteByIds(listOf(1))
                assertNull(again.cutoutHintDao().byKey(1, 3, MODEL))
            } finally {
                again.close()
            }
        } finally {
            runCatching { db.close() }
            context.deleteDatabase(name)
        }
    }

    @Test
    fun aNewRevisionDropsTheOldHintRow() = runBlocking {
        val name = "cutout-hint-rev-${UUID.randomUUID()}.db"
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        seedV9(path)
        val db = open(name)
        try {
            db.cutoutHintDao().put(hint(1, 3))
            db.mediaDao().setRevision(1, 4)
            assertNull(
                "a new file revision is a new promise",
                db.cutoutHintDao().byKey(1, 3, MODEL),
            )
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private fun hint(mediaId: Long, revision: Long) =
        CutoutHintEntity(
            mediaId = mediaId,
            revision = revision,
            model = MODEL,
            verdict = "silent:BelowGlowBand",
            features = """{"ambiguous":0.01,"area":0.2}""",
            glowedAt = null,
            createdAt = 1_000L,
        )

    /** Builds the committed v9 shape (vault_entries) and one photo row at user_version 9. */
    private fun seedV9(path: java.io.File) {
        val schema =
            java.io
                .File(
                    System.getProperty("luma.catalogSchemas"),
                    "app.luma.core.database.LumaDatabase/9.json",
                )
                .inputStream()
                .bufferedReader()
                .use { Json.parseToJsonElement(it.readText()).jsonObject["database"]!!.jsonObject }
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
            connection.execSQL("PRAGMA user_version = 9")
            connection.execSQL(
                "INSERT INTO sources VALUES(7, 0, 'external', 'Phone', 0, 0, NULL, 0, 'UTC', 0)"
            )
            connection.execSQL(
                "INSERT INTO media (id, source_id, source_item_key, uri, display_name, " +
                    "mime_type, kind, size_bytes, width_px, height_px, orientation_degrees, " +
                    "date_added, date_modified, sort_taken, date_source, day_taken, " +
                    "day_added, day_modified, revision, accessible, exif_pending) VALUES " +
                    "(1, 7, '1', 'content://media/1', 'IMG_1.jpg', 'image/jpeg', 0, 1000, " +
                    "100, 100, 0, 1000, 1000, 1000, 0, 1, 1, 1, 3, 1, 0)"
            )
        }
    }

    private fun open(name: String): LumaDatabase =
        LumaDatabase.configure(
                Room.databaseBuilder<LumaDatabase>(RuntimeEnvironment.getApplication(), name)
            )
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()

    private companion object {
        const val MODEL = "ormbg@8dfdacc4-rgb-gpu"
    }
}

package app.luma.core.data

import androidx.room3.Room
import androidx.room3.RoomRawQuery
import androidx.room3.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.luma.core.database.LumaDatabase
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Catches upgrades that lose an existing library or fail to install v2 derived-state triggers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CatalogMigrationTest {
    @Test
    fun versionOneLibrarySurvivesUpgradeAndVisibilityChanges() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-${UUID.randomUUID()}.db"
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        val schema =
            java.io
                .File(
                    System.getProperty("luma.catalogSchemas"),
                    "app.luma.core.database.LumaDatabase/1.json",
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
            connection.execSQL("PRAGMA user_version = 1")
            connection.execSQL(
                "INSERT INTO sources VALUES(7, 0, 'external', 'Phone', 0, 0, NULL, 0, 'UTC', 0)"
            )
            connection.execSQL(
                "INSERT INTO folders VALUES(9, 7, 'DCIM/Camera/', 'Camera', 1, 42, 1000)"
            )
            connection.execSQL(
                """INSERT INTO media VALUES(42, 7, '42', 'content://media/42', 'holiday.jpg',
                'DCIM/Camera/', 'image/jpeg', 0, 1024, 100, 100, 0, 1000, 1000, 1000,
                1000, 0, 1, 1, 1, 9, NULL, 1, 1, 0)"""
            )
            connection.execSQL("INSERT INTO date_buckets VALUES(0, 1, 1), (1, 1, 1), (2, 1, 1)")
        }
        val database =
            LumaDatabase.configure(Room.databaseBuilder<LumaDatabase>(context, name))
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        try {
            suspend fun count(sql: String) = database.mediaDao().count(RoomRawQuery(sql))
            assertEquals(
                1,
                count(
                    "SELECT COUNT(*) FROM media WHERE id=42 AND hidden=0 AND display_name='holiday.jpg'"
                ),
            )
            assertEquals(
                1,
                count("SELECT COUNT(*) FROM sources WHERE id=7 AND display_name='Phone'"),
            )
            assertEquals(
                1,
                count("SELECT COUNT(*) FROM folders WHERE id=9 AND has_nomedia=0 AND item_count=1"),
            )
            assertEquals(1, count("SELECT COUNT(*) FROM media_fts WHERE media_fts MATCH 'holiday'"))
            // v12 adds the AI folder scope; every upgraded install gets the column and the new
            // folder-move person trigger, with folders still included by default.
            assertEquals(
                1,
                count(
                    "SELECT COUNT(*) FROM pragma_table_info('folder_prefs') WHERE name='ai_indexed'"
                ),
            )
            assertEquals(
                1,
                count(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type='trigger' " +
                        "AND name='media_people_folder'"
                ),
            )
            // v5 seeds the flashback bucket index from the existing catalog without scanning twice.
            assertEquals(
                1,
                count("SELECT COUNT(*) FROM memory_buckets WHERE kind=1 AND day=1 AND count=1"),
            )
            assertEquals(0, count("SELECT COUNT(*) FROM memory_stories"))
            assertEquals(0, count("SELECT COUNT(*) FROM memory_place_blocks"))
            // The integrated chain reaches v10: the vault's table (8 -> 9) and the cutout hint's
            // table (9 -> 10) both exist on a real v1 device upgrade.
            assertEquals(0, count("SELECT COUNT(*) FROM vault_entries"))
            assertEquals(0, count("SELECT COUNT(*) FROM cutout_hint"))
            assertEquals(
                1,
                count(
                    "SELECT COUNT(*) FROM pragma_table_info('memory_stories') " +
                        "WHERE name='detail_json'"
                ),
            )
            database.useWriterConnection {
                it.usePrepared("UPDATE media SET hidden=1 WHERE id=42") { statement ->
                    statement.step()
                }
            }
            assertEquals(0, count("SELECT COUNT(*) FROM date_buckets"))
            assertEquals(
                1,
                count(
                    "SELECT COUNT(*) FROM folders WHERE id=9 AND item_count=0 AND cover_media_id IS NULL"
                ),
            )
            database.useWriterConnection {
                it.usePrepared("UPDATE media SET hidden=0 WHERE id=42") { statement ->
                    statement.step()
                }
            }
            assertEquals(3, count("SELECT COUNT(*) FROM date_buckets WHERE count=1"))
            assertEquals(
                1,
                count(
                    "SELECT COUNT(*) FROM folders WHERE id=9 AND item_count=1 AND cover_media_id=42"
                ),
            )
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }
}

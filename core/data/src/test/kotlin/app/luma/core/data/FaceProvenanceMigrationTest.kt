package app.luma.core.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.luma.core.database.LumaDatabase
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FaceProvenanceMigrationTest {
    @Test
    fun legacyEvidenceSurvivesMigrationWithoutInventedProvenance() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "fp-${UUID.randomUUID().toString().take(8)}.db"
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        val schema =
            Json.parseToJsonElement(
                    File(
                            System.getProperty("luma.catalogSchemas"),
                            "app.luma.core.database.LumaDatabase/10.json",
                        )
                        .readText()
                )
                .jsonObject["database"]!!
                .jsonObject
        BundledSQLiteDriver().open(path.absolutePath).use { connection ->
            for (element in schema["entities"]!!.jsonArray) {
                val entity = element.jsonObject
                val table = entity["tableName"]!!.jsonPrimitive.content
                connection.execSQL(
                    entity["createSql"]!!.jsonPrimitive.content.replace("${'$'}{TABLE_NAME}", table)
                )
                entity["indices"]?.jsonArray?.forEach { index ->
                    connection.execSQL(
                        index.jsonObject["createSql"]!!
                            .jsonPrimitive
                            .content
                            .replace("${'$'}{TABLE_NAME}", table)
                    )
                }
            }
            schema["setupQueries"]!!.jsonArray.forEach {
                connection.execSQL(it.jsonPrimitive.content)
            }
            connection.execSQL("PRAGMA user_version = 10")
            connection.execSQL(
                "INSERT INTO sources VALUES(7,0,'external','Phone',0,0,NULL,0,'UTC',0)"
            )
            connection.execSQL(
                "INSERT INTO media (id,source_id,source_item_key,uri,display_name,mime_type,kind,size_bytes,width_px,height_px,orientation_degrees,date_added,date_modified,sort_taken,date_source,day_taken,day_added,day_modified,revision,accessible,exif_pending) VALUES (1,7,'1','content://media/1','photo.jpg','image/jpeg',0,100,100,100,0,1000,1000,1000,0,0,0,0,3,1,0)"
            )
            connection.execSQL(
                "INSERT INTO faces (id,media_id,box_l,box_t,box_r,box_b,quality,size_px,frontal,sharp,occluded,person_id,cluster_id,assignment,ambiguous,sort_key,embedding,created_at) VALUES (1,1,0,0,0.2,0.2,0.9,100,1,1,0,NULL,NULL,0,0,1000,X'7F00',1000)"
            )
        }
        val db =
            LumaDatabase.configure(Room.databaseBuilder<LumaDatabase>(context, name))
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        try {
            val face = db.peopleDao().facesIn(1).single()
            assertArrayEquals(byteArrayOf(127, 0), face.embedding)
            assertNull(face.embeddingProducer)
            assertNull(face.embeddingRevision)
            assertEquals(3L, db.mediaDao().byId(1)!!.revision)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}

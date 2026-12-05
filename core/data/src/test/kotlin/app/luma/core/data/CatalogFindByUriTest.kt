package app.luma.core.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.MediaEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The saved-collage "View" action resolves the file by its content URI. MediaStore hands back the
 * volume it inserted into (`external`) while the catalog stores the canonical volume
 * (`external_primary`) for the same file, so a plain equality lookup silently never matched and the
 * action always fell back to another app. This locks both spellings to the same row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CatalogFindByUriTest {
    private val openVault =
        object : app.luma.core.data.api.VaultSession {
            override val isUnlocked: Boolean = true

            override fun unlock() = Unit

            override fun lock() = Unit
        }

    private suspend fun database(): LumaDatabase {
        val context = RuntimeEnvironment.getApplication()
        val name = "find-by-uri-${System.nanoTime()}.db"
        context.deleteDatabase(name)
        return LumaDatabase.configure(Room.databaseBuilder<LumaDatabase>(context, name))
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
    }

    private fun row(uri: String, id: Long = 0L) =
        MediaEntity(
            id = id,
            sourceId = 1L,
            sourceItemKey = "key-$uri",
            uri = uri,
            displayName = "Collage.jpg",
            relativePath = "Pictures/Gallery/",
            mimeType = "image/jpeg",
            kind = 0,
            sizeBytes = 320_513,
            widthPx = 4096,
            heightPx = 4096,
            orientationDegrees = 0,
            dateTakenMillis = 1L,
            dateAddedMillis = 1L,
            dateModifiedMillis = 1L,
            sortTakenMillis = 1L,
            dateSource = 0,
            dayTaken = 0,
            dayAdded = 0,
            dayModified = 0,
            folderId = null,
            durationMillis = null,
            revision = 1,
            accessible = 1,
            exifPending = 0,
            hidden = 0,
        )

    @Test
    fun bothVolumeSpellingsResolveToTheSameRow() = runBlocking {
        val db = database()
        try {
            db.mediaDao()
                .insert(listOf(row("content://media/external_primary/images/media/127", id = 42L)))
            val repository = CatalogMediaRepository(db.mediaDao(), openVault)

            val canonical =
                repository.findByUri("content://media/external_primary/images/media/127")
            // What MediaStore returns from the insert that created the file.
            val asInserted = repository.findByUri("content://media/external/images/media/127")
            assertEquals(42L, canonical?.value)
            assertEquals(canonical, asInserted)
            // Unknown files stay unknown, and a non-media scheme is never guessed.
            assertNull(repository.findByUri("content://media/external/images/media/999"))
            assertNull(repository.findByUri("file:///sdcard/Pictures/Gallery/Collage.jpg"))
        } finally {
            db.close()
        }
    }
}

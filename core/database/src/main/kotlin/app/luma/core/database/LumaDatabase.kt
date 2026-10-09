package app.luma.core.database

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.database.dao.FolderDao
import app.luma.core.database.dao.MediaDao
import app.luma.core.database.model.FolderEntity
import app.luma.core.database.model.MediaEntity
import app.luma.core.database.model.MediaFtsEntity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher

/**
 * The catalog. Holds metadata only; EXIF, edit recipes, OCR, identity vectors and semantic vectors
 * get their own tables/stores so each can be invalidated and purged independently.
 */
@Database(
    entities = [MediaEntity::class, FolderEntity::class, MediaFtsEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class LumaDatabase : RoomDatabase() {
    abstract fun mediaDao(): MediaDao

    abstract fun folderDao(): FolderDao
}

@BindingContainer
@ContributesTo(AppScope::class)
object DatabaseProviders {
    @Provides
    @SingleIn(AppScope::class)
    fun provideLumaDatabase(
        context: Context,
        @Dispatcher(LumaDispatcher.IO) ioDispatcher: CoroutineDispatcher,
    ): LumaDatabase =
        Room.databaseBuilder<LumaDatabase>(context, "luma-catalog.db")
            // Bundled SQLite: same version and FTS5 on every device, independent of the OEM build.
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(ioDispatcher)
            .build()

    @Provides fun provideMediaDao(db: LumaDatabase): MediaDao = db.mediaDao()

    @Provides fun provideFolderDao(db: LumaDatabase): FolderDao = db.folderDao()
}

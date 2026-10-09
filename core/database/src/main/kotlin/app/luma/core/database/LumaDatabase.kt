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
import app.luma.core.database.dao.SourceDao
import app.luma.core.database.model.DateBucketEntity
import app.luma.core.database.model.FolderEntity
import app.luma.core.database.model.MediaEntity
import app.luma.core.database.model.MediaFtsEntity
import app.luma.core.database.model.SourceEntity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher

/**
 * The catalog. Holds metadata only; EXIF, edit recipes, OCR, identity vectors and semantic vectors
 * get their own tables/stores so each can be invalidated and purged independently.
 *
 * Version 1 is still pre-release: its exported schema is edited in place until the first release
 * ships. From then on every change bumps [Database.version] and ships a migration.
 */
@Database(
    entities =
        [
            MediaEntity::class,
            DateBucketEntity::class,
            SourceEntity::class,
            FolderEntity::class,
            MediaFtsEntity::class,
        ],
    version = 1,
    exportSchema = true,
)
abstract class LumaDatabase : RoomDatabase() {
    abstract fun mediaDao(): MediaDao

    abstract fun sourceDao(): SourceDao

    abstract fun folderDao(): FolderDao

    companion object {
        /**
         * Applies the catalog's non-declarative parts (bucket triggers) and the bundled driver.
         * Every builder (app, tests) must go through this so triggers can never be missing.
         */
        fun configure(builder: Builder<LumaDatabase>): Builder<LumaDatabase> =
            builder
                // Bundled SQLite: same version, row values and FTS5 on every device, independent
                // of the OEM build.
                .setDriver(BundledSQLiteDriver())
                .addCallback(CatalogTriggers.callback)
    }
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
        LumaDatabase.configure(Room.databaseBuilder<LumaDatabase>(context, "luma-catalog.db"))
            .setQueryCoroutineContext(ioDispatcher)
            .build()

    @Provides fun provideMediaDao(db: LumaDatabase): MediaDao = db.mediaDao()

    @Provides fun provideSourceDao(db: LumaDatabase): SourceDao = db.sourceDao()

    @Provides fun provideFolderDao(db: LumaDatabase): FolderDao = db.folderDao()
}

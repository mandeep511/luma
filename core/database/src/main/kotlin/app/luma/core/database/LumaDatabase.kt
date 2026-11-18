package app.luma.core.database

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.database.dao.CutoutHintDao
import app.luma.core.database.dao.DetailsDao
import app.luma.core.database.dao.FolderDao
import app.luma.core.database.dao.LibraryDao
import app.luma.core.database.dao.MediaDao
import app.luma.core.database.dao.MemoriesDao
import app.luma.core.database.dao.ObjectDao
import app.luma.core.database.dao.PeopleDao
import app.luma.core.database.dao.SearchDao
import app.luma.core.database.dao.SourceDao
import app.luma.core.database.dao.VaultDao
import app.luma.core.database.dao.WardrobeDao
import app.luma.core.database.model.CollectionEntity
import app.luma.core.database.model.CollectionMemberEntity
import app.luma.core.database.model.CutoutEntity
import app.luma.core.database.model.CutoutHintEntity
import app.luma.core.database.model.DateBucketEntity
import app.luma.core.database.model.EditRecipeEntity
import app.luma.core.database.model.ExploreSpaceEntity
import app.luma.core.database.model.FaceClusterEntity
import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.FavoriteEntity
import app.luma.core.database.model.FolderEntity
import app.luma.core.database.model.FolderPrefsEntity
import app.luma.core.database.model.GarmentObservationEntity
import app.luma.core.database.model.GeneratedRenderEntity
import app.luma.core.database.model.KvEntity
import app.luma.core.database.model.MediaDocumentEntity
import app.luma.core.database.model.MediaEntity
import app.luma.core.database.model.MediaFtsEntity
import app.luma.core.database.model.MediaMetadataEntity
import app.luma.core.database.model.MediaObjectEntity
import app.luma.core.database.model.MediaOverrideEntity
import app.luma.core.database.model.MediaTextEntity
import app.luma.core.database.model.MediaVectorEntity
import app.luma.core.database.model.MemoryBucketEntity
import app.luma.core.database.model.MemoryHiddenRangeEntity
import app.luma.core.database.model.MemoryHiddenRefEntity
import app.luma.core.database.model.MemoryItemEntity
import app.luma.core.database.model.MemoryPersonBlockEntity
import app.luma.core.database.model.MemoryPlaceBlockEntity
import app.luma.core.database.model.MemoryReadItemEntity
import app.luma.core.database.model.MemorySelectionCacheEntity
import app.luma.core.database.model.MemoryStoryEntity
import app.luma.core.database.model.MemoryStoryStateEntity
import app.luma.core.database.model.MemorySubjectEntity
import app.luma.core.database.model.MemorySurfaceLogEntity
import app.luma.core.database.model.MemoryTypePrefEntity
import app.luma.core.database.model.MoveItemEntity
import app.luma.core.database.model.MoveOpEntity
import app.luma.core.database.model.OutfitEntity
import app.luma.core.database.model.OutfitPieceEntity
import app.luma.core.database.model.OutfitPreviewEntity
import app.luma.core.database.model.PersonEntity
import app.luma.core.database.model.ProvenanceEntity
import app.luma.core.database.model.ReferencePhotoEntity
import app.luma.core.database.model.SearchRecentEntity
import app.luma.core.database.model.SourceEntity
import app.luma.core.database.model.TrashEntity
import app.luma.core.database.model.VaultEntryEntity
import app.luma.core.database.model.VectorSpaceEntity
import app.luma.core.database.model.WardrobeItemEntity
import app.luma.core.database.model.WardrobeScanEntity
import app.luma.core.database.model.WardrobeViewEntity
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
 * Every schema change bumps [Database.version] and ships a migration in [Migrations]; exported
 * schemas are committed under `core/database/schemas`.
 */
@Database(
    entities =
        [
            MediaEntity::class,
            DateBucketEntity::class,
            SourceEntity::class,
            FolderEntity::class,
            MediaFtsEntity::class,
            FolderPrefsEntity::class,
            CollectionEntity::class,
            CollectionMemberEntity::class,
            FavoriteEntity::class,
            TrashEntity::class,
            MoveOpEntity::class,
            MoveItemEntity::class,
            MediaMetadataEntity::class,
            MediaOverrideEntity::class,
            EditRecipeEntity::class,
            ProvenanceEntity::class,
            GeneratedRenderEntity::class,
            MediaTextEntity::class,
            MediaObjectEntity::class,
            MediaDocumentEntity::class,
            MediaVectorEntity::class,
            VectorSpaceEntity::class,
            SearchRecentEntity::class,
            ExploreSpaceEntity::class,
            KvEntity::class,
            PersonEntity::class,
            FaceEntity::class,
            FaceClusterEntity::class,
            FaceConstraintEntity::class,
            CutoutEntity::class,
            CutoutHintEntity::class,
            WardrobeItemEntity::class,
            WardrobeViewEntity::class,
            GarmentObservationEntity::class,
            WardrobeScanEntity::class,
            OutfitEntity::class,
            OutfitPieceEntity::class,
            OutfitPreviewEntity::class,
            ReferencePhotoEntity::class,
            MemoryStoryEntity::class,
            MemoryItemEntity::class,
            MemoryReadItemEntity::class,
            MemoryStoryStateEntity::class,
            MemoryHiddenRangeEntity::class,
            MemoryHiddenRefEntity::class,
            MemoryTypePrefEntity::class,
            MemoryPersonBlockEntity::class,
            MemoryPlaceBlockEntity::class,
            MemorySubjectEntity::class,
            MemorySurfaceLogEntity::class,
            MemorySelectionCacheEntity::class,
            MemoryBucketEntity::class,
            VaultEntryEntity::class,
        ],
    version = 11,
    exportSchema = true,
)
abstract class LumaDatabase : RoomDatabase() {
    abstract fun mediaDao(): MediaDao

    abstract fun sourceDao(): SourceDao

    abstract fun folderDao(): FolderDao

    abstract fun libraryDao(): LibraryDao

    abstract fun detailsDao(): DetailsDao

    abstract fun searchDao(): SearchDao

    abstract fun objectDao(): ObjectDao

    abstract fun peopleDao(): PeopleDao

    abstract fun wardrobeDao(): WardrobeDao

    abstract fun memoriesDao(): MemoriesDao

    abstract fun vaultDao(): VaultDao

    abstract fun cutoutHintDao(): CutoutHintDao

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
                .addMigrations(*Migrations.ALL)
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
            .also {
                // Best effort here; the pool is usually created on first use, and every critical
                // write retries the switch until it lands. See CatalogWrites.
                CatalogWrites.makeTimeoutsVisible(it)
            }

    @Provides fun provideMediaDao(db: LumaDatabase): MediaDao = db.mediaDao()

    @Provides fun provideSourceDao(db: LumaDatabase): SourceDao = db.sourceDao()

    @Provides fun provideFolderDao(db: LumaDatabase): FolderDao = db.folderDao()

    @Provides fun provideLibraryDao(db: LumaDatabase): LibraryDao = db.libraryDao()

    @Provides fun provideDetailsDao(db: LumaDatabase): DetailsDao = db.detailsDao()

    @Provides fun provideSearchDao(db: LumaDatabase): SearchDao = db.searchDao()

    @Provides fun provideObjectDao(db: LumaDatabase): ObjectDao = db.objectDao()

    @Provides fun providePeopleDao(db: LumaDatabase): PeopleDao = db.peopleDao()

    @Provides fun provideWardrobeDao(db: LumaDatabase): WardrobeDao = db.wardrobeDao()

    @Provides fun provideMemoriesDao(db: LumaDatabase): MemoriesDao = db.memoriesDao()

    @Provides fun provideVaultDao(db: LumaDatabase): VaultDao = db.vaultDao()

    @Provides fun provideCutoutHintDao(db: LumaDatabase): CutoutHintDao = db.cutoutHintDao()
}

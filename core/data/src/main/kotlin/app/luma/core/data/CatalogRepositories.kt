package app.luma.core.data

import app.luma.core.database.dao.FolderDao
import app.luma.core.database.dao.MediaDao
import app.luma.core.database.model.FolderEntity
import app.luma.core.database.model.MediaEntity
import app.luma.core.model.Folder
import app.luma.core.model.FolderId
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.MediaSort
import app.luma.core.model.SourceId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Inject
@ContributesBinding(AppScope::class)
class CatalogMediaRepository(private val mediaDao: MediaDao) : MediaRepository {
    override fun observeCount(): Flow<Int> = mediaDao.observeCount()

    override suspend fun page(sort: MediaSort, after: MediaCursor?, limit: Int): MediaPage {
        val rows =
            when (sort) {
                MediaSort.Taken ->
                    if (after == null) mediaDao.firstByTaken(limit)
                    else mediaDao.afterByTaken(after.sortKeyMillis, after.id, limit)
                MediaSort.Added ->
                    if (after == null) mediaDao.firstByAdded(limit)
                    else mediaDao.afterByAdded(after.sortKeyMillis, after.id, limit)
                MediaSort.Modified ->
                    if (after == null) mediaDao.firstByModified(limit)
                    else mediaDao.afterByModified(after.sortKeyMillis, after.id, limit)
            }
        val last = rows.lastOrNull()
        val next =
            if (last == null || rows.size < limit) null
            else MediaCursor(last.sortKey(sort), last.id)
        return MediaPage(rows.map(MediaEntity::toModel), next)
    }
}

@Inject
@ContributesBinding(AppScope::class)
class CatalogFolderRepository(private val folderDao: FolderDao) : FolderRepository {
    override fun observeFolders(): Flow<List<Folder>> =
        folderDao.observeAll().map { rows -> rows.map(FolderEntity::toModel) }
}

private fun MediaEntity.sortKey(sort: MediaSort): Long =
    when (sort) {
        MediaSort.Taken -> sortTakenMillis
        MediaSort.Added -> dateAddedMillis
        MediaSort.Modified -> dateModifiedMillis
    }

internal fun MediaEntity.toModel(): MediaItem =
    MediaItem(
        id = MediaId(id),
        sourceId = SourceId(sourceId),
        sourceItemKey = sourceItemKey,
        uri = uri,
        mimeType = mimeType,
        kind = if (kind == 1) MediaKind.Video else MediaKind.Image,
        sizeBytes = sizeBytes,
        widthPx = widthPx,
        heightPx = heightPx,
        orientationDegrees = orientationDegrees,
        dateTakenMillis = dateTakenMillis,
        dateAddedMillis = dateAddedMillis,
        dateModifiedMillis = dateModifiedMillis,
        sortTimeMillis = sortTakenMillis,
        folderId = folderId?.let(::FolderId),
        durationMillis = durationMillis,
        revision = revision,
    )

internal fun FolderEntity.toModel(): Folder =
    Folder(
        id = FolderId(id),
        sourceId = SourceId(sourceId),
        relativePath = relativePath,
        displayName = displayName,
        itemCount = itemCount,
        coverMediaId = coverMediaId?.let(::MediaId),
        latestSortTimeMillis = latestSortTimeMillis,
    )

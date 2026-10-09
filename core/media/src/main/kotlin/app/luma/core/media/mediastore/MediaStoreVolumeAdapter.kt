package app.luma.core.media.mediastore

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.provider.MediaStore
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.common.cancellableBlocking
import app.luma.core.common.traceSection
import app.luma.core.media.MediaStoreSourceAdapter
import app.luma.core.media.SourceBatch
import app.luma.core.media.SourceCursor
import app.luma.core.media.SyncToken
import app.luma.core.media.date.MediaDateResolver
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.Source
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * One MediaStore volume (`external_primary`, an SD card id). Images and videos come from the
 * `Files` collection in one ordered stream, `_id DESC` (newest-added first), paged by keyset on
 * `_id` with a SQL limit, so the provider never builds a cursor window for the whole library and
 * this side never holds more than one batch.
 *
 * Pending and trashed rows are excluded by MediaStore's defaults on Android 10+. Under a partial
 * ("selected photos") grant the same queries return only the selected items; the caller treats the
 * difference as scope, never as deletion.
 */
class MediaStoreVolumeAdapter(
    private val context: Context,
    override val source: Source,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long = System::currentTimeMillis,
) : MediaStoreSourceAdapter {
    private val resolver: ContentResolver = context.contentResolver
    private val volume: String = source.locator
    private val filesUri = MediaStore.Files.getContentUri(volume)
    private val imageBase = MediaStore.Images.Media.getContentUri(volume).toString() + "/"
    private val videoBase = MediaStore.Video.Media.getContentUri(volume).toString() + "/"

    override suspend fun scan(cursor: SourceCursor?, limit: Int): Outcome<SourceBatch> =
        queryBatch(cursor, limit, generationAfter = null)

    override suspend fun changedSince(
        since: SyncToken,
        cursor: SourceCursor?,
        limit: Int,
    ): Outcome<SourceBatch>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || since.generation < 0) return null
        return queryBatch(cursor, limit, generationAfter = since.generation)
    }

    override suspend fun syncToken(): SyncToken? =
        withContext(io) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    SyncToken(
                        volume = volume,
                        version = MediaStore.getVersion(context, volume),
                        generation = MediaStore.getGeneration(context, volume),
                    )
                } else {
                    SyncToken(volume, MediaStore.getVersion(context), generation = -1L)
                }
            } catch (_: IllegalArgumentException) {
                null // volume detached between listing and query
            }
        }

    override suspend fun presentKeys(): Outcome<LongArray> =
        guarded("MediaStore.presentKeys") { signal ->
            val c =
                resolver.query(
                    filesUri,
                    arrayOf(MediaStore.MediaColumns._ID),
                    queryArgs(MEDIA_SELECTION, null, "${MediaStore.MediaColumns._ID} ASC", 0),
                    signal,
                ) ?: return@guarded Outcome.Failure(LumaError.SourceUnavailable)
            c.use {
                var out = LongArray(it.count.coerceAtLeast(16))
                var n = 0
                while (it.moveToNext()) {
                    if (n == out.size) out = out.copyOf(n * 2)
                    out[n++] = it.getLong(0)
                }
                Outcome.Success(out.copyOf(n))
            }
        }

    override suspend fun presentCount(): Outcome<Int> =
        guarded("MediaStore.presentCount") { signal ->
            val c =
                resolver.query(
                    filesUri,
                    arrayOf(MediaStore.MediaColumns._ID),
                    queryArgs(MEDIA_SELECTION, null, "${MediaStore.MediaColumns._ID} ASC", 0),
                    signal,
                ) ?: return@guarded Outcome.Failure(LumaError.SourceUnavailable)
            c.use { Outcome.Success(it.count) }
        }

    private suspend fun queryBatch(
        cursor: SourceCursor?,
        limit: Int,
        generationAfter: Long?,
    ): Outcome<SourceBatch> =
        guarded("MediaStore.scanBatch") { signal ->
            val selection = StringBuilder(MEDIA_SELECTION)
            val selectionArgs = ArrayList<String>(2)
            if (cursor != null) {
                selection.append(" AND ${MediaStore.MediaColumns._ID} < ?")
                selectionArgs += cursor.value
            }
            if (generationAfter != null) {
                selection.append(" AND ${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?")
                selectionArgs += generationAfter.toString()
            }
            val c =
                resolver.query(
                    filesUri,
                    PROJECTION,
                    queryArgs(
                        selection.toString(),
                        selectionArgs.toTypedArray(),
                        "${MediaStore.MediaColumns._ID} DESC",
                        limit,
                    ),
                    signal,
                ) ?: return@guarded Outcome.Failure(LumaError.SourceUnavailable)
            c.use { Outcome.Success(readBatch(it, limit)) }
        }

    private fun readBatch(c: Cursor, limit: Int): SourceBatch {
        val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
        val iType = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
        val iMime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
        val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
        val iPath = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
        val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
        val iWidth = c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
        val iHeight = c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
        val iOrientation = c.getColumnIndexOrThrow(MediaStore.MediaColumns.ORIENTATION)
        val iTaken = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
        val iAdded = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
        val iModified = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
        val iDuration = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)
        val iGeneration =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                c.getColumnIndexOrThrow(MediaStore.MediaColumns.GENERATION_MODIFIED)
            else -1
        val now = clock()
        val items = ArrayList<MediaItem>(c.count.coerceIn(0, limit))
        var lastId = -1L
        while (c.moveToNext()) {
            val id = c.getLong(iId)
            lastId = id
            val video = c.getInt(iType) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
            val taken = if (c.isNull(iTaken)) null else c.getLong(iTaken).takeIf { it > 0 }
            // DATE_ADDED / DATE_MODIFIED are seconds; stored as millis, precision stays seconds.
            val added = c.getLong(iAdded) * 1000L
            val modified = c.getLong(iModified) * 1000L
            val resolved = MediaDateResolver.resolve(taken, null, modified, added, now)
            val size = c.getLong(iSize)
            val revision =
                if (iGeneration >= 0 && !c.isNull(iGeneration)) c.getLong(iGeneration)
                else modified xor (size shl 20)
            items +=
                MediaItem(
                    id = MediaId(0),
                    sourceId = source.id,
                    sourceItemKey = id.toString(),
                    uri = (if (video) videoBase else imageBase) + id,
                    displayName = c.getString(iName).orEmpty(),
                    relativePath = c.getString(iPath),
                    mimeType = c.getString(iMime) ?: if (video) "video/*" else "image/*",
                    kind = if (video) MediaKind.Video else MediaKind.Image,
                    sizeBytes = size,
                    widthPx = c.getInt(iWidth),
                    heightPx = c.getInt(iHeight),
                    orientationDegrees = if (c.isNull(iOrientation)) 0 else c.getInt(iOrientation),
                    dateTakenMillis = taken,
                    dateAddedMillis = added,
                    dateModifiedMillis = modified,
                    sortTimeMillis = resolved.millis,
                    dateSource = resolved.source,
                    folderId = null,
                    durationMillis =
                        if (video && !c.isNull(iDuration)) c.getLong(iDuration) else null,
                    revision = revision,
                )
        }
        val next = if (items.size < limit || lastId < 0) null else SourceCursor(lastId.toString())
        return SourceBatch(items, next)
    }

    /** Maps platform failures to expected, user-explainable outcomes; cancellation propagates. */
    private suspend inline fun <T> guarded(
        label: String,
        crossinline block: (CancellationSignal) -> Outcome<T>,
    ): Outcome<T> =
        withContext(io) {
            val signal = CancellationSignal()
            try {
                cancellableBlocking(onCancel = signal::cancel) {
                    traceSection(label) { block(signal) }
                }
            } catch (e: OperationCanceledException) {
                throw CancellationException("MediaStore query cancelled").apply { initCause(e) }
            } catch (_: SecurityException) {
                Outcome.Failure(LumaError.AccessRevoked)
            } catch (_: IllegalArgumentException) {
                // Unknown volume: the card was removed. Unavailable, not deleted.
                Outcome.Failure(LumaError.SourceUnavailable)
            }
        }

    private fun queryArgs(
        selection: String,
        selectionArgs: Array<String>?,
        sort: String,
        limit: Int,
    ): Bundle =
        Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            if (selectionArgs != null) {
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sort)
                if (limit > 0) putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
            } else {
                // The API 29 provider honours a LIMIT clause appended to the sort order.
                putString(
                    ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                    if (limit > 0) "$sort LIMIT $limit" else sort,
                )
            }
        }

    private companion object {
        val MEDIA_SELECTION =
            "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (" +
                "${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}," +
                "${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"

        val PROJECTION: Array<String> = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.Files.FileColumns.MEDIA_TYPE)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.RELATIVE_PATH)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            add(MediaStore.MediaColumns.ORIENTATION)
            add(MediaStore.MediaColumns.DATE_TAKEN)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.DURATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.MediaColumns.GENERATION_MODIFIED)
            }
        }
            .toTypedArray()
    }
}

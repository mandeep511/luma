package app.luma.core.media.mediastore

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.traceSection
import app.luma.core.media.MediaPaths
import dev.zacsweers.metro.Inject
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Result of a single MediaStore write that may need the user's consent. */
sealed interface StoreWrite {
    data object Done : StoreWrite

    data object NotFound : StoreWrite

    /** The platform wants the user to approve; launch [intentSender] and retry on success. */
    data class NeedsConsent(val intentSender: IntentSender) : StoreWrite

    data class Failed(val message: String?) : StoreWrite
}

/** Dates a MediaStore row reports, read back after an insert or an update. */
data class StoreDates(
    val takenMillis: Long?,
    val addedSeconds: Long?,
    val modifiedSeconds: Long?,
)

/** The fields a vault restore needs from an existing source row. */
data class StoreRow(
    val uri: String,
    val displayName: String,
    val relativePath: String?,
    val sizeBytes: Long,
)

/**
 * Every MediaStore mutation Gallery performs: trash/restore/delete requests, in-place moves, and
 * the pending-row copy protocol (insert `IS_PENDING = 1`, stream bytes, verify, publish). All calls
 * are main-safe (they switch to [io]); none of them launches UI. Consent is returned as an
 * [IntentSender] for the screen to launch.
 */
@Inject
class MediaStoreWriter(
    private val context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val resolver: ContentResolver
        get() = context.contentResolver

    /** System trash (`IS_TRASHED`, `createTrashRequest`) exists from Android 11. */
    val supportsSystemTrash: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** Android 12+ "Media management" special access: write requests resolve without a dialog. */
    fun canManageMedia(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && MediaStore.canManageMedia(context)

    /** Consent for moving [uris] into (or out of, [trashed] = false) the system trash. R+ only. */
    fun trashRequest(uris: List<String>, trashed: Boolean): IntentSender {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
            throw IllegalStateException("system trash needs Android 11")
        return MediaStore.createTrashRequest(resolver, uris.map(Uri::parse), trashed).intentSender
    }

    /** Consent for permanently deleting [uris]. R+ only. */
    fun deleteRequest(uris: List<String>): IntentSender {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
            throw IllegalStateException("delete requests need Android 11")
        return MediaStore.createDeleteRequest(resolver, uris.map(Uri::parse)).intentSender
    }

    /** Consent for modifying [uris] (moves of items other apps own). R+ only. */
    fun writeRequest(uris: List<String>): IntentSender {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
            throw IllegalStateException("write requests need Android 11")
        return MediaStore.createWriteRequest(resolver, uris.map(Uri::parse)).intentSender
    }

    /** Direct IS_TRASHED update; works for items Gallery owns or after a granted write request. */
    suspend fun setTrashed(uri: String, trashed: Boolean): StoreWrite =
        write("MediaStore.setTrashed") {
            if (!supportsSystemTrash) return@write StoreWrite.Failed("no system trash")
            val values =
                ContentValues(1).apply {
                    put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0)
                }
            val n = resolver.update(Uri.parse(uri), values, null, null)
            if (n > 0) StoreWrite.Done else StoreWrite.NotFound
        }

    /** Permanent delete. On Android 10 a foreign item yields [StoreWrite.NeedsConsent]. */
    suspend fun delete(uri: String): StoreWrite =
        write("MediaStore.delete") {
            val n = resolver.delete(Uri.parse(uri), null, null)
            if (n > 0) StoreWrite.Done else StoreWrite.NotFound
        }

    /** Same-volume move: rewrites RELATIVE_PATH (MediaStore moves the file atomically). */
    suspend fun moveInPlace(uri: String, folderPath: String, displayName: String?): StoreWrite =
        write("MediaStore.moveInPlace") {
            val values =
                ContentValues(2).apply {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, MediaPaths.toMediaStore(folderPath))
                    if (displayName != null) put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                }
            val n = resolver.update(Uri.parse(uri), values, null, null)
            if (n > 0) StoreWrite.Done else StoreWrite.NotFound
        }

    /**
     * Inserts an `IS_PENDING = 1` row (invisible to other apps, auto-cleaned by MediaStore if
     * abandoned). Returns its URI, or null when the volume refused the insert.
     *
     * The dates are the original photo's, not "now": a restore that silently re-dates a photo is a
     * data loss the library shows months later. They are applied before the copy is published.
     */
    suspend fun createPending(
        volume: String,
        video: Boolean,
        displayName: String,
        mimeType: String,
        folderPath: String,
        dateTakenMillis: Long? = null,
        dateAddedMillis: Long? = null,
        dateModifiedMillis: Long? = null,
    ): String? =
        withContext(io) {
            traceSection("MediaStore.createPending") {
                val collection =
                    if (video) MediaStore.Video.Media.getContentUri(volume)
                    else MediaStore.Images.Media.getContentUri(volume)
                val values =
                    ContentValues(7).apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                        put(
                            MediaStore.MediaColumns.RELATIVE_PATH,
                            MediaPaths.toMediaStore(folderPath),
                        )
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                        if (dateTakenMillis != null && dateTakenMillis > 0) {
                            put(MediaStore.MediaColumns.DATE_TAKEN, dateTakenMillis)
                        }
                        if (dateAddedMillis != null && dateAddedMillis > 0) {
                            put(MediaStore.MediaColumns.DATE_ADDED, dateAddedMillis / 1_000)
                        }
                        if (dateModifiedMillis != null && dateModifiedMillis > 0) {
                            put(MediaStore.MediaColumns.DATE_MODIFIED, dateModifiedMillis / 1_000)
                        }
                    }
                try {
                    resolver.insert(collection, values)?.toString()
                } catch (_: IllegalArgumentException) {
                    null
                } catch (_: IllegalStateException) {
                    null
                } catch (_: SecurityException) {
                    null
                }
            }
        }

    /**
     * Reads the row at [uri], or null when it is gone or is not a MediaStore content row (a
     * synthetic source or a `file://` URI). Used to decide whether a restore may reuse the source.
     */
    suspend fun row(uri: String): StoreRow? =
        withContext(io) {
            if (Uri.parse(uri).scheme != "content") return@withContext null
            try {
                resolver.query(Uri.parse(uri), ROW_PROJECTION, null, null, null)?.use { c ->
                    if (!c.moveToFirst()) return@withContext null
                    StoreRow(
                        uri = uri,
                        displayName = c.getString(0).orEmpty(),
                        relativePath = if (c.isNull(1)) null else c.getString(1),
                        sizeBytes = c.getLong(2),
                    )
                }
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }

    /**
     * Finds a row with the same name, folder and size, even when its id differs from the one the
     * vault snapshot remembers. A scan that re-added a file after its row was deleted lands here.
     */
    suspend fun findRow(
        volume: String,
        video: Boolean,
        displayName: String,
        folderPath: String,
        sizeBytes: Long,
    ): StoreRow? =
        withContext(io) {
            val collection =
                if (video) MediaStore.Video.Media.getContentUri(volume)
                else MediaStore.Images.Media.getContentUri(volume)
            val where =
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND " +
                    "${MediaStore.MediaColumns.SIZE} = ?"
            val args =
                arrayOf(displayName, MediaPaths.toMediaStore(folderPath), sizeBytes.toString())
            try {
                resolver.query(collection, ROW_PROJECTION, where, args, null)?.use { c ->
                    if (!c.moveToFirst()) return@withContext null
                    StoreRow(
                        uri = ContentUris.withAppendedId(collection, c.getLong(3)).toString(),
                        displayName = c.getString(0).orEmpty(),
                        relativePath = if (c.isNull(1)) null else c.getString(1),
                        sizeBytes = c.getLong(2),
                    )
                }
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }

    /** The dates a row reports right now; null when it is gone. */
    suspend fun dates(uri: String): StoreDates? =
        withContext(io) {
            try {
                resolver
                    .query(
                        Uri.parse(uri),
                        arrayOf(
                            MediaStore.MediaColumns.DATE_TAKEN,
                            MediaStore.MediaColumns.DATE_ADDED,
                            MediaStore.MediaColumns.DATE_MODIFIED,
                        ),
                        null,
                        null,
                        null,
                    )
                    ?.use { c ->
                        if (!c.moveToFirst()) return@withContext null
                        StoreDates(
                            takenMillis = if (c.isNull(0)) null else c.getLong(0),
                            addedSeconds = if (c.isNull(1)) null else c.getLong(1),
                            modifiedSeconds = if (c.isNull(2)) null else c.getLong(2),
                        )
                    }
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }

    /**
     * Writes the dates a row should carry. MediaProvider may ignore `DATE_ADDED`/`DATE_MODIFIED`
     * (they are provider-owned); the caller must re-read to know what actually stuck.
     */
    suspend fun updateDates(
        uri: String,
        takenMillis: Long?,
        addedMillis: Long?,
        modifiedMillis: Long?,
    ): Boolean =
        withContext(io) {
            val values =
                ContentValues(3).apply {
                    if (takenMillis != null && takenMillis > 0) {
                        put(MediaStore.MediaColumns.DATE_TAKEN, takenMillis)
                    }
                    if (addedMillis != null && addedMillis > 0) {
                        put(MediaStore.MediaColumns.DATE_ADDED, addedMillis / 1_000)
                    }
                    if (modifiedMillis != null && modifiedMillis > 0) {
                        put(MediaStore.MediaColumns.DATE_MODIFIED, modifiedMillis / 1_000)
                    }
                }
            if (values.size() == 0) return@withContext true
            try {
                resolver.update(Uri.parse(uri), values, null, null) > 0
            } catch (_: IllegalArgumentException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }

    /**
     * Reuses an existing row for a restore: streams the vault bytes over it, restores the snapshot
     * name, mime, folder and capture date, and clears pending/trash flags. Returns false when the
     * row cannot be written (a foreign item), so the caller can delete it instead of duplicating it.
     */
    suspend fun overwrite(
        uri: String,
        sourceUri: String,
        displayName: String,
        mimeType: String,
        folderPath: String,
        takenMillis: Long?,
        addedMillis: Long?,
        modifiedMillis: Long?,
    ): Boolean =
        withContext(io) {
            try {
                val copied = copyBytes(sourceUri, uri)
                if (copied <= 0) return@withContext false
                val values =
                    ContentValues(8).apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                        put(
                            MediaStore.MediaColumns.RELATIVE_PATH,
                            MediaPaths.toMediaStore(folderPath),
                        )
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            put(MediaStore.MediaColumns.IS_TRASHED, 0)
                        }
                        if (takenMillis != null && takenMillis > 0) {
                            put(MediaStore.MediaColumns.DATE_TAKEN, takenMillis)
                        }
                        if (addedMillis != null && addedMillis > 0) {
                            put(MediaStore.MediaColumns.DATE_ADDED, addedMillis / 1_000)
                        }
                        if (modifiedMillis != null && modifiedMillis > 0) {
                            put(MediaStore.MediaColumns.DATE_MODIFIED, modifiedMillis / 1_000)
                        }
                    }
                resolver.update(Uri.parse(uri), values, null, null) > 0
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            } catch (_: IllegalArgumentException) {
                false
            }
        }

    /** Direct delete, used only to make room for a restore; false when the row is not writable. */
    suspend fun deleteRow(uri: String): Boolean =
        withContext(io) {
            try {
                resolver.delete(Uri.parse(uri), null, null) > 0
            } catch (_: IllegalArgumentException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }

    /**
     * Streams [source] into [dest] in 256 KiB chunks, cancellable between chunks. Returns the
     * number of bytes written. Never touches [source] beyond reading it.
     */
    suspend fun copyBytes(source: String, dest: String): Long =        withContext(io) {
            val buffer = ByteArray(COPY_CHUNK)
            var total = 0L
            val input =
                resolver.openInputStream(Uri.parse(source))
                    ?: throw FileNotFoundException("source unavailable")
            input.use { ins ->
                val output =
                    resolver.openOutputStream(Uri.parse(dest), "w")
                        ?: throw FileNotFoundException("destination unavailable")
                output.use { out ->
                    while (true) {
                        ensureActive()
                        val n = ins.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        total += n
                    }
                    out.flush()
                }
            }
            total
        }

    /** Clears IS_PENDING so the copy becomes a normal, visible item. */
    suspend fun publish(dest: String): Boolean =
        withContext(io) {
            val values = ContentValues(1).apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            try {
                resolver.update(Uri.parse(dest), values, null, null) > 0
            } catch (_: IllegalArgumentException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }

    /** Deletes a row Gallery inserted itself (pending or published); never needs consent. */
    suspend fun discardOwn(dest: String) {
        withContext(io) {
            try {
                resolver.delete(Uri.parse(dest), null, null)
            } catch (_: IllegalArgumentException) {} catch (_: SecurityException) {}
        }
    }

    /** Size in bytes as MediaStore reports it (includes trashed and pending rows), null if gone. */
    suspend fun sizeOf(uri: String): Long? =
        withContext(io) {
            val args =
                Bundle().apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                    }
                }
            try {
                resolver
                    .query(Uri.parse(uri), arrayOf(MediaStore.MediaColumns.SIZE), args, null)
                    ?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }

    /** Lowercased display names among [names] that already exist in [folderPath] on [volume]. */
    suspend fun existingNames(
        volume: String,
        folderPath: String,
        names: Collection<String>,
    ): Set<String> =
        withContext(io) {
            if (names.isEmpty()) return@withContext emptySet()
            val out = HashSet<String>()
            val files = MediaStore.Files.getContentUri(volume)
            for (chunk in names.toList().chunked(NAME_CHUNK)) {
                ensureActive()
                val selection =
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND " +
                        "${MediaStore.MediaColumns.DISPLAY_NAME} IN (" +
                        chunk.joinToString(",") { "?" } +
                        ")"
                val args = arrayOf(MediaPaths.toMediaStore(folderPath)) + chunk.toTypedArray()
                try {
                    resolver
                        .query(
                            files,
                            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                            selection,
                            args,
                            null,
                        )
                        ?.use { c ->
                            while (c.moveToNext()) c.getString(0)?.let { out += it.lowercase() }
                        }
                } catch (_: IllegalArgumentException) {} catch (_: SecurityException) {}
            }
            out
        }

    /** Free bytes on [volume], or null when the platform cannot say (Android 10, detached). */
    suspend fun freeBytes(volume: String): Long? =
        withContext(io) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext null
            try {
                val storage =
                    context.getSystemService(StorageManager::class.java) ?: return@withContext null
                val dir = storage.getStorageVolume(MediaStore.Files.getContentUri(volume)).directory
                dir?.let { StatFs(it.path).availableBytes }
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IllegalStateException) {
                null
            }
        }

    private suspend inline fun write(
        label: String,
        crossinline block: () -> StoreWrite,
    ): StoreWrite =
        withContext(io) {
            traceSection(label) {
                try {
                    block()
                } catch (e: RecoverableSecurityException) {
                    StoreWrite.NeedsConsent(e.userAction.actionIntent.intentSender)
                } catch (e: SecurityException) {
                    StoreWrite.Failed(e.message)
                } catch (_: FileNotFoundException) {
                    StoreWrite.NotFound
                } catch (e: IOException) {
                    StoreWrite.Failed(e.message)
                } catch (_: IllegalArgumentException) {
                    StoreWrite.NotFound
                } catch (e: IllegalStateException) {
                    StoreWrite.Failed(e.message)
                }
            }
        }

    private companion object {
        const val COPY_CHUNK = 256 * 1024
        const val NAME_CHUNK = 400

        val ROW_PROJECTION =
            arrayOf(
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns._ID,
            )
    }
}

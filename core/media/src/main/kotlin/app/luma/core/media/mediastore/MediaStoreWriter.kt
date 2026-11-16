package app.luma.core.media.mediastore

import android.app.RecoverableSecurityException
import android.content.ContentResolver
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
     * Streams [source] into [dest] in 256 KiB chunks, cancellable between chunks. Returns the
     * number of bytes written. Never touches [source] beyond reading it.
     */
    suspend fun copyBytes(source: String, dest: String): Long =
        withContext(io) {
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
    }
}

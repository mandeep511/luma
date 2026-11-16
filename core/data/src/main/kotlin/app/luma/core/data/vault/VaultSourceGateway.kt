package app.luma.core.data.vault

import android.app.RecoverableSecurityException
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.WriteAttempt
import app.luma.core.database.model.VaultEntryEntity
import app.luma.core.media.mediastore.MediaStoreWriter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * The system-facing half of Locked: copy bytes out of a source, delete the source, put bytes back.
 * Separated from the catalog so tests can drive the two-phase protocol without MediaStore.
 */
interface VaultSourceGateway {
    /** Streams [sourceUri] into [target] (which must not exist). Returns bytes written. */
    suspend fun copyToPrivate(sourceUri: String, target: File): Outcome<Long>

    /** Permanent source delete. Consent comes back as [WriteAttempt.NeedsConsent]. */
    suspend fun deleteSource(uri: String, ticket: Long): WriteAttempt<Unit>

    /** Re-creates a library item from the private file, reusing or replacing its source row. */
    suspend fun restoreToLibrary(entry: VaultEntryEntity, file: File): Outcome<LibraryRestore>
}

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidVaultSourceGateway(
    private val context: Context,
    private val writer: MediaStoreWriter,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : VaultSourceGateway {
    private val restorer = VaultRestorer(MediaStoreRestoreStore(writer))
    override suspend fun copyToPrivate(sourceUri: String, target: File): Outcome<Long> =
        withContext(io) {
            try {
                val input =
                    context.contentResolver.openInputStream(Uri.parse(sourceUri))
                        ?: return@withContext Outcome.Failure(LumaError.NotFound)
                input.use { ins ->
                    FileOutputStream(target).use { out ->
                        val buffer = ByteArray(CHUNK)
                        var total = 0L
                        while (true) {
                            ensureActive()
                            val n = ins.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            total += n
                        }
                        out.flush()
                        out.fd.sync()
                        Outcome.Success(total)
                    }
                }
            } catch (e: IOException) {
                target.delete()
                Outcome.Failure(LumaError.Io(e.message))
            } catch (e: SecurityException) {
                target.delete()
                Outcome.Failure(LumaError.AccessRevoked)
            }
        }

    override suspend fun deleteSource(uri: String, ticket: Long): WriteAttempt<Unit> =
        withContext(io) {
            try {
                val n = context.contentResolver.delete(Uri.parse(uri), null, null)
                if (n > 0) WriteAttempt.Completed(Unit)
                else WriteAttempt.Completed(Unit) // already gone is the success state we wanted
            } catch (e: RecoverableSecurityException) {
                WriteAttempt.NeedsConsent(e.userAction.actionIntent.intentSender, ticket)
            } catch (_: SecurityException) {
                // Android 11+ often refuses without a RecoverableSecurityException; create the
                // platform delete request instead of pretending the photo left MediaStore.
                try {
                    WriteAttempt.NeedsConsent(writer.deleteRequest(listOf(uri)), ticket)
                } catch (e: IllegalStateException) {
                    WriteAttempt.Failed(LumaError.Io(e.message))
                } catch (e: SecurityException) {
                    WriteAttempt.Failed(LumaError.AccessRevoked)
                }
            } catch (e: IOException) {
                WriteAttempt.Failed(LumaError.Io(e.message))
            } catch (e: IllegalArgumentException) {
                WriteAttempt.Completed(Unit)
            }
        }

    override suspend fun restoreToLibrary(
        entry: VaultEntryEntity,
        file: File,
    ): Outcome<LibraryRestore> = restorer.restore(entry, file)

    private companion object {
        const val CHUNK = 256 * 1024
    }
}

/**
 * The MediaStore half of a restore. The duplicate rule and the date verification live in
 * [VaultRestorer]; this adapter only performs the row operations it asks for.
 */
private class MediaStoreRestoreStore(private val writer: MediaStoreWriter) : VaultRestoreStore {
    override suspend fun findExact(uri: String): RestoreRow? = writer.row(uri)?.toRestoreRow()

    override suspend fun findSameFile(
        displayName: String,
        folderPath: String,
        sizeBytes: Long,
        video: Boolean,
    ): RestoreRow? =
        writer
            .findRow(
                volume = MediaStore.VOLUME_EXTERNAL_PRIMARY,
                video = video,
                displayName = displayName,
                folderPath = folderPath,
                sizeBytes = sizeBytes,
            )
            ?.toRestoreRow()

    override suspend fun insert(
        entry: VaultEntryEntity,
        file: File,
        effectiveTakenMillis: Long?,
    ): String? {
        val dest =
            writer.createPending(
                volume = MediaStore.VOLUME_EXTERNAL_PRIMARY,
                video = entry.kind == 1,
                displayName = entry.displayName,
                mimeType = entry.mimeType,
                folderPath = folderOf(entry),
                dateTakenMillis = effectiveTakenMillis,
                dateAddedMillis = entry.dateAddedMillis,
                dateModifiedMillis = entry.dateModifiedMillis,
            ) ?: return null
        return try {
            val copied = writer.copyBytes(Uri.fromFile(file).toString(), dest)
            if (copied <= 0) {
                writer.discardOwn(dest)
                return null
            }
            if (!writer.publish(dest)) {
                writer.discardOwn(dest)
                return null
            }
            dest
        } catch (_: IOException) {
            writer.discardOwn(dest)
            null
        } catch (_: SecurityException) {
            writer.discardOwn(dest)
            null
        }
    }

    override suspend fun overwrite(
        row: RestoreRow,
        entry: VaultEntryEntity,
        file: File,
        effectiveTakenMillis: Long?,
    ): Boolean =
        writer.overwrite(
            uri = row.uri,
            sourceUri = Uri.fromFile(file).toString(),
            displayName = entry.displayName,
            mimeType = entry.mimeType,
            folderPath = folderOf(entry),
            takenMillis = effectiveTakenMillis,
            addedMillis = entry.dateAddedMillis,
            modifiedMillis = entry.dateModifiedMillis,
        )

    override suspend fun readDates(uri: String) = writer.dates(uri)

    override suspend fun updateDates(
        uri: String,
        takenMillis: Long?,
        addedMillis: Long?,
        modifiedMillis: Long?,
    ): Boolean = writer.updateDates(uri, takenMillis, addedMillis, modifiedMillis)

    override suspend fun deleteRow(uri: String): Boolean = writer.deleteRow(uri)

    private fun folderOf(entry: VaultEntryEntity): String =
        entry.relativePath?.takeIf { it.isNotBlank() } ?: "Pictures/Luma"
}

private fun app.luma.core.media.mediastore.StoreRow.toRestoreRow(): RestoreRow =
    RestoreRow(uri, displayName, relativePath, sizeBytes)


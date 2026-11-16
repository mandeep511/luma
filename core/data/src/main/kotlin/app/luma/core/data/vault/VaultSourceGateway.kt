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

    /** Re-creates a library item from the private file. Returns the new content URI. */
    suspend fun restoreToLibrary(entry: VaultEntryEntity, file: File): Outcome<String>
}

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidVaultSourceGateway(
    private val context: Context,
    private val writer: MediaStoreWriter,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : VaultSourceGateway {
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
    ): Outcome<String> =
        withContext(io) {
            val folder = entry.relativePath?.takeIf { it.isNotBlank() } ?: "Pictures/Luma"
            // MediaProvider owns DATE_ADDED/DATE_MODIFIED and overwrites them on insert (measured
            // on API 36), but DATE_TAKEN is honoured and the date policy prefers it. Writing the
            // photo's effective date there is what keeps its day across the sync that follows.
            val effectiveTaken =
                entry.dateTakenMillis?.takeIf { it > 0 }
                    ?: entry.sortTakenMillis.takeIf { it > 0 }
            val dest =
                writer.createPending(
                    volume = MediaStore.VOLUME_EXTERNAL_PRIMARY,
                    video = entry.kind == 1,
                    displayName = entry.displayName,
                    mimeType = entry.mimeType,
                    folderPath = folder,
                    dateTakenMillis = effectiveTaken,
                    dateAddedMillis = entry.dateAddedMillis,
                    dateModifiedMillis = entry.dateModifiedMillis,
                ) ?: return@withContext Outcome.Failure(LumaError.NoSpace)
            try {
                val copied = writer.copyBytes(Uri.fromFile(file).toString(), dest)
                if (copied <= 0) {
                    writer.discardOwn(dest)
                    return@withContext Outcome.Failure(LumaError.Io("nothing was written"))
                }
                if (!writer.publish(dest)) {
                    writer.discardOwn(dest)
                    return@withContext Outcome.Failure(LumaError.Io("could not publish the photo"))
                }
                Outcome.Success(dest)
            } catch (e: IOException) {
                writer.discardOwn(dest)
                Outcome.Failure(LumaError.Io(e.message))
            } catch (e: SecurityException) {
                writer.discardOwn(dest)
                Outcome.Failure(LumaError.AccessRevoked)
            }
        }

    private companion object {
        const val CHUNK = 256 * 1024
    }
}

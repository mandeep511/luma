package app.luma.core.data.wardrobe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.room3.withWriteTransaction
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.ReferencePhotoStore
import app.luma.core.data.json.ReferenceChecksCodec
import app.luma.core.data.ml.FaceDetection
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.people.PeopleConsent
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.util.guarded
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.ReferencePhotoEntity
import app.luma.core.media.image.EncodeFormat
import app.luma.core.media.image.ImageRecoder
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.ReferenceCheck
import app.luma.core.model.ReferenceCheckResult
import app.luma.core.model.ReferencePhoto
import app.luma.core.model.ReferencePhotoId
import app.luma.core.model.ReferenceSlot
import app.luma.core.model.ReferenceSuggestion
import app.luma.core.model.UndoToken
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.security.GeneralSecurityException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** AEAD for reference photos; swappable in tests. */
interface ReferenceCipher {
    fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray

    fun decrypt(cipher: ByteArray, associatedData: ByteArray): ByteArray
}

/** Tink AES-256-GCM keyset wrapped by an Android Keystore master key (separate from API keys). */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class TinkReferenceCipher(private val context: Context) : ReferenceCipher {
    private val aead: Aead by lazy {
        AeadConfig.register()
        AndroidKeysetManager.Builder()
            .withSharedPref(context, KEYSET_NAME, PREF_FILE)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    override fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray =
        aead.encrypt(plain, associatedData)

    override fun decrypt(cipher: ByteArray, associatedData: ByteArray): ByteArray =
        aead.decrypt(cipher, associatedData)

    private companion object {
        const val KEYSET_NAME = "luma_reference_keyset"
        const val PREF_FILE = "luma_reference_keyset_prefs"
        const val MASTER_KEY_URI = "android-keystore://luma_reference_master"
    }
}

/**
 * The private reference photos (max three, one per slot). Each import is decoded, cropped,
 * re-encoded as JPEG (long edge ≤ 2048, which drops EXIF/GPS), encrypted with associated data
 * `reference:<id>:<revision>` and written atomically to `noBackupFilesDir/reference/`. The row
 * appears first with checks pending; checks run asynchronously and update it once.
 *
 * Revisions are globally unique (wall-clock based) so generated renders can be traced to the exact
 * reference revision they used ("also delete previews made with it").
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class EncryptedReferencePhotoStore(
    private val context: Context,
    private val db: LumaDatabase,
    private val recoder: ImageRecoder,
    private val cipher: ReferenceCipher,
    private val ml: MlGateway,
    private val undo: UndoRegistry,
    private val clock: Clock,
    @ApplicationScope private val scope: CoroutineScope,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : ReferencePhotoStore {
    private val dao = db.wardrobeDao()

    private val dir: File
        get() = File(context.noBackupFilesDir, "reference").apply { mkdirs() }

    init {
        // Removals whose Undo window passed while the process was gone.
        scope.launch(io) { purgeRemoved(clock.now() - UNDO_WINDOW_MS) }
    }

    override fun observeReferences(): Flow<List<ReferencePhoto>> =
        dao.observeReferences()
            .map { rows -> rows.map { it.toModel() } }
            .distinctUntilChanged()
            .flowOn(io)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeSuggestions(slot: ReferenceSlot): Flow<List<ReferenceSuggestion>> =
        db.searchDao()
            .observeKv(PeopleConsent.KEY)
            .map(PeopleConsent::parse)
            .distinctUntilChanged()
            .flatMapLatest { consent ->
                if (consent != FaceGroupingConsent.Granted) flowOf(emptyList())
                else
                    db.peopleDao().observeMe().map { me ->
                        if (me == null) emptyList() else suggestions(me.id, slot)
                    }
            }
            .distinctUntilChanged()
            .flowOn(io)

    private suspend fun suggestions(
        personId: Long,
        slot: ReferenceSlot,
    ): List<ReferenceSuggestion> {
        val faces = db.peopleDao().facesOf(listOf(personId)).filter { (it.quality ?: 0f) > 0f }
        if (faces.isEmpty()) return emptyList()
        val media = faces.map { it.mediaId }.distinct().take(MAX_CANDIDATES)
        val rows = db.mediaDao().visibleRows(media).associateBy { it.id }
        val fmt = DateTimeFormatter.ofPattern("MMM yyyy", Locale.getDefault())
        return faces
            .filter { it.mediaId in rows }
            .map { f ->
                val h = f.boxBottom - f.boxTop
                val fit =
                    when (slot) {
                        ReferenceSlot.FullBody -> if (h in 0.04f..0.2f) 1f else 0.3f
                        ReferenceSlot.Face -> if (h >= 0.3f) 1f else 0.2f
                        ReferenceSlot.SecondAngle -> if (!f.frontal) 1f else 0.4f
                    }
                f to fit * (f.quality ?: 0f) * (if (f.sharp) 1f else 0.6f)
            }
            .sortedByDescending { it.second }
            .distinctBy { it.first.mediaId }
            .take(MAX_SUGGESTIONS)
            .map { (f, _) ->
                val row = rows.getValue(f.mediaId)
                val parts = ArrayList<String>(4)
                parts +=
                    when (slot) {
                        ReferenceSlot.FullBody -> "Full body"
                        ReferenceSlot.Face -> "Close-up"
                        ReferenceSlot.SecondAngle -> "Another angle"
                    }
                if (f.frontal) parts += "facing camera"
                if (f.sharp) parts += "sharp"
                parts +=
                    fmt.format(
                        Instant.ofEpochMilli(row.sortKey.coerceAtLeast(0))
                            .atZone(ZoneId.systemDefault())
                    )
                ReferenceSuggestion(
                    MediaId(row.id),
                    row.uri,
                    row.revision,
                    slot,
                    parts.joinToString(" · "),
                )
            }
    }

    override suspend fun importFromLibrary(
        mediaId: MediaId,
        slot: ReferenceSlot,
        crop: NormBox?,
    ): Outcome<ReferencePhotoId> =
        withContext(io) {
            val media =
                db.mediaDao().byId(mediaId.value)
                    ?: return@withContext Outcome.Failure(LumaError.NotFound)
            import(media.uri, slot, crop, faceSource = mediaId)
        }

    override suspend fun importCapture(
        captureUri: String,
        slot: ReferenceSlot,
    ): Outcome<ReferencePhotoId> =
        withContext(io) {
            val result = import(captureUri, slot, crop = null, faceSource = null)
            // The capture temp file is app-private; never keep a second unencrypted copy.
            if (captureUri.startsWith("file:") || captureUri.startsWith("/")) {
                runCatching { File(android.net.Uri.parse(captureUri).path ?: captureUri).delete() }
            }
            result
        }

    private suspend fun import(
        uri: String,
        slot: ReferenceSlot,
        crop: NormBox?,
        faceSource: MediaId?,
    ): Outcome<ReferencePhotoId> {
        val image =
            recoder.recode(uri, crop, MAX_EDGE, EncodeFormat.Jpeg, quality = 92)
                ?: return Outcome.Failure(LumaError.Io("could not read the photo"))
        return guarded {
            val now = clock.now()
            val revision = now
            val id = db.withWriteTransaction {
                val replaced = dao.referencesInSlot(slot.ordinal)
                for (r in replaced) dao.updateReference(r.copy(removedAtMillis = now))
                dao.insertReference(
                    ReferencePhotoEntity(
                        slot = slot.ordinal,
                        revision = revision,
                        width = image.widthPx,
                        height = image.heightPx,
                        fileName = "pending",
                        checksJson = null,
                        blocked = false,
                        createdAtMillis = now,
                        updatedAtMillis = now,
                        removedAtMillis = null,
                    )
                )
            }
            val fileName = "$id-$revision.bin"
            writeEncrypted(fileName, image.bytes, ad(id, revision))
            val row = dao.reference(id)!!.copy(fileName = fileName)
            dao.updateReference(row)
            scope.launch(io) { runChecks(row, faceSource) }
            schedulePurge()
            ReferencePhotoId(id)
        }
    }

    override suspend fun recheck(id: ReferencePhotoId): Outcome<Unit> =
        withContext(io) {
            val row =
                dao.reference(id.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            runChecks(row, faceSource = null)
            Outcome.Success(Unit)
        }

    /**
     * Quality checks on device. Resolution always; face and person checks when the photo came from
     * the library and the runtime can detect faces (it reads the original, never these bytes). Only
     * "no person" and unusably small images block; everything else is "Use anyway".
     */
    private suspend fun runChecks(row: ReferencePhotoEntity, faceSource: MediaId?) {
        val checks = ArrayList<ReferenceCheckResult>(4)
        val longEdge = maxOf(row.width, row.height)
        checks +=
            ReferenceCheckResult(
                ReferenceCheck.Resolution,
                longEdge >= GOOD_EDGE,
                if (longEdge >= GOOD_EDGE) null else "Try a sharper, larger photo",
            )
        var blocked = longEdge < MIN_EDGE
        val faces: List<FaceDetection>? = faceSource?.let { ml.detectFaces(it) }
        if (faces != null) {
            checks +=
                ReferenceCheckResult(
                    ReferenceCheck.FaceVisible,
                    faces.isNotEmpty(),
                    if (faces.isEmpty()) "Retake" else null,
                )
            checks +=
                ReferenceCheckResult(
                    ReferenceCheck.SinglePerson,
                    faces.size == 1,
                    if (faces.size > 1) "Crop to you" else null,
                )
            if (ReferenceSlot.entries.getOrNull(row.slot) == ReferenceSlot.FullBody) {
                val small = faces.firstOrNull()?.let { it.box.height < 0.22f } ?: false
                checks +=
                    ReferenceCheckResult(
                        ReferenceCheck.WholeBody,
                        small,
                        if (small) null else "Step back so your whole body is in frame",
                    )
            }
            blocked = blocked || faces.isEmpty()
        }
        val current = dao.reference(row.id) ?: return
        dao.updateReference(
            current.copy(
                checksJson = ReferenceChecksCodec.encode(checks),
                blocked = blocked,
                updatedAtMillis = clock.now(),
            )
        )
    }

    override suspend fun remove(
        id: ReferencePhotoId,
        alsoDeletePreviews: Boolean,
    ): Outcome<UndoToken> =
        withContext(io) {
            val row =
                dao.reference(id.value)?.takeIf { it.removedAtMillis == null }
                    ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                dao.updateReference(row.copy(removedAtMillis = clock.now()))
                if (alsoDeletePreviews) {
                    // Gallery's records of previews made with this revision; render files belong to
                    // the generation service and are deleted by it (IMPLEMENTATION_NOTES.md).
                    val keys = db.detailsDao().rendersWithReference(listOf(row.revision))
                    if (keys.isNotEmpty()) {
                        dao.deletePreviewsByKey(keys)
                        db.detailsDao().deleteGenerated(keys)
                    }
                }
                schedulePurge()
                undo.register(OWNER) {
                    val current =
                        dao.reference(row.id) ?: throw java.io.IOException("already purged")
                    dao.updateReference(current.copy(removedAtMillis = null))
                }
            }
        }

    override suspend fun undoRemove(token: UndoToken): Outcome<Unit> =
        withContext(io) { undo.undo(OWNER, token) }

    override suspend fun openForGeneration(
        id: ReferencePhotoId,
        revision: Long,
    ): Outcome<ByteArray> =
        withContext(io) {
            val row = dao.reference(id.value)
            if (row == null || row.removedAtMillis != null || row.revision != revision) {
                return@withContext Outcome.Failure(LumaError.NotFound)
            }
            try {
                val sealed = File(dir, row.fileName).readBytes()
                Outcome.Success(cipher.decrypt(sealed, ad(row.id, row.revision)))
            } catch (e: java.io.IOException) {
                Outcome.Failure(LumaError.Io(e.message))
            } catch (_: GeneralSecurityException) {
                Outcome.Failure(LumaError.Io("reference photo could not be decrypted"))
            }
        }

    /** UI-only thumbnail; plaintext is cleared and never enters a disk cache. */
    suspend fun openThumbnail(id: ReferencePhotoId, revision: Long): Bitmap? =
        withContext(io) {
            val row = dao.reference(id.value)
            if (row == null || row.removedAtMillis != null || row.revision != revision)
                return@withContext null
            try {
                val file = File(dir, row.fileName)
                if (file.length() !in 1..16L * 1024 * 1024) return@withContext null
                val plain = cipher.decrypt(file.readBytes(), ad(row.id, row.revision))
                try {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(plain, 0, plain.size, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 256) sample *= 2
                    BitmapFactory.decodeByteArray(
                        plain,
                        0,
                        plain.size,
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                } finally {
                    plain.fill(0)
                }
            } catch (_: java.io.IOException) {
                null
            } catch (_: GeneralSecurityException) {
                null
            }
        }

    private fun writeEncrypted(fileName: String, plain: ByteArray, ad: ByteArray) {
        val sealed = cipher.encrypt(plain, ad)
        plain.fill(0)
        val tmp = File(dir, "$fileName.tmp")
        tmp.writeBytes(sealed)
        if (!tmp.renameTo(File(dir, fileName))) {
            tmp.delete()
            throw java.io.IOException("could not store the reference photo")
        }
    }

    private fun schedulePurge() {
        scope.launch(io) {
            delay(UNDO_WINDOW_MS + 500)
            purgeRemoved(clock.now() - UNDO_WINDOW_MS)
        }
    }

    private suspend fun purgeRemoved(before: Long) {
        for (row in dao.removedBefore(before)) {
            File(dir, row.fileName).delete()
            dao.deleteReference(row.id)
        }
    }

    private fun ad(id: Long, revision: Long) = "reference:$id:$revision".encodeToByteArray()

    private fun ReferencePhotoEntity.toModel(): ReferencePhoto {
        val checks = ReferenceChecksCodec.decode(checksJson)
        return ReferencePhoto(
            id = ReferencePhotoId(id),
            slot = ReferenceSlot.entries.getOrElse(slot) { ReferenceSlot.FullBody },
            revision = revision,
            widthPx = width,
            heightPx = height,
            checks = checks,
            blocked = blocked,
            stale =
                clock.now() - updatedAtMillis > STALE_MS ||
                    checks.any { !it.passed && it.check == ReferenceCheck.FaceVisible },
            createdAtMillis = createdAtMillis,
            updatedAtMillis = updatedAtMillis,
        )
    }

    private companion object {
        const val OWNER = "reference"
        const val MAX_EDGE = 2048
        const val GOOD_EDGE = 1024
        const val MIN_EDGE = 512
        const val UNDO_WINDOW_MS = 10_000L
        const val MAX_CANDIDATES = 400
        const val MAX_SUGGESTIONS = 12

        /**
         * Default staleness; TODO(settings): read the user's chosen interval from SettingsStore.
         */
        const val STALE_MS = 180L * 24 * 60 * 60 * 1000
    }
}
